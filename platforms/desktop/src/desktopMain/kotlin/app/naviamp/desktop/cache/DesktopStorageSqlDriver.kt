package app.naviamp.desktop

import app.cash.sqldelight.Query
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlPreparedStatement
import app.cash.sqldelight.driver.jdbc.JdbcDriver
import app.cash.sqldelight.driver.jdbc.JdbcPreparedStatement
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.util.Properties

/**
 * Keeps connections to a database file open, each configured by [properties]. SQLDelight's own SQLite driver
 * opens one per statement, which is slow and loses settings such as foreign keys.
 *
 * It never waits for a connection: a query run inside another, or beside a transaction, opens one if none is
 * idle. At most [maxIdleConnections] stay open. A connection is reused only after everything on it succeeded;
 * otherwise it is closed, which also rolls back and releases its locks.
 */
internal class DesktopStorageSqlDriver(
    private val url: String,
    private val properties: Properties,
    private val maxIdleConnections: Int = 4,
) : JdbcDriver() {
    /** Also guards [closed] and [openedConnections]. */
    private val idleConnections = ArrayDeque<Connection>()
    private var closed = false
    private val listeners = mutableMapOf<String, MutableSet<Query.Listener>>()

    /** Every connection opened so far, including those closed since. */
    internal var openedConnections = 0
        get() = synchronized(idleConnections) { field }
        private set

    override fun getConnection(): Connection {
        synchronized(idleConnections) {
            check(!closed) { ClosedMessage }
            idleConnections.removeLastOrNull()?.let { return it }
        }
        val connection = DriverManager.getConnection(url, properties)
        val accepted = synchronized(idleConnections) {
            if (!closed) openedConnections++
            !closed
        }
        if (!accepted) {
            connection.close()
            error(ClosedMessage)
        }
        return connection
    }

    override fun closeConnection(connection: Connection) {
        val kept = synchronized(idleConnections) {
            (!closed && idleConnections.size < maxIdleConnections).also { if (it) idleConnections.addLast(connection) }
        }
        if (!kept) connection.close()
    }

    /**
     * Closes the idle connections and refuses new ones. A statement or transaction that is still running on
     * another thread finishes normally, and its connection closes when it does.
     */
    override fun close() {
        val connections = synchronized(idleConnections) {
            closed = true
            idleConnections.toList().also { idleConnections.clear() }
        }
        // One that fails must not keep the others, and the database file, open.
        val failures = connections.mapNotNull { runCatching(it::close).exceptionOrNull() }
        failures.firstOrNull()?.let { first ->
            failures.drop(1).forEach(first::addSuppressed)
            throw first
        }
    }

    override fun Connection.beginTransaction() {
        try {
            autoCommit = false
        } catch (failure: Throwable) {
            // SQLDelight has already made this the thread's transaction and will not end it.
            transaction = null
            closeAfter(failure)
            throw failure
        }
    }

    override fun Connection.endTransaction() {
        try {
            // Commits. Connection.commit() would also begin another transaction.
            autoCommit = true
        } catch (failure: Throwable) {
            closeAfter(failure)
            throw failure
        }
        closeConnection(this)
    }

    /** Closing rolls back, and works even when SQLite has already rolled back by itself. */
    override fun Connection.rollbackTransaction() = this.close()

    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<Long> = withStatement(sql) { statement ->
        QueryResult.Value(JdbcPreparedStatement(statement).apply { binders?.invoke(this) }.execute())
    }

    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> = withStatement(sql) { statement ->
        JdbcPreparedStatement(statement).apply { binders?.invoke(this) }.executeQuery(mapper)
    }

    /** Like [JdbcDriver], except that a connection goes back only after success and with its statement closed. */
    private inline fun <R> withStatement(sql: String, block: (PreparedStatement) -> R): R {
        transaction?.let { return it.connection.prepareStatement(sql).use(block) }
        val connection = getConnection()
        val result = try {
            connection.prepareStatement(sql).use(block)
        } catch (failure: Throwable) {
            connection.closeAfter(failure)
            throw failure
        }
        closeConnection(connection)
        return result
    }

    private fun Connection.closeAfter(failure: Throwable) {
        try {
            this.close()
        } catch (closeFailure: Throwable) {
            failure.addSuppressed(closeFailure)
        }
    }

    override fun addListener(vararg queryKeys: String, listener: Query.Listener) {
        synchronized(listeners) {
            queryKeys.forEach { listeners.getOrPut(it, ::linkedSetOf).add(listener) }
        }
    }

    override fun removeListener(vararg queryKeys: String, listener: Query.Listener) {
        synchronized(listeners) {
            queryKeys.forEach { listeners[it]?.remove(listener) }
        }
    }

    override fun notifyListeners(vararg queryKeys: String) {
        val interested = synchronized(listeners) { queryKeys.flatMapTo(linkedSetOf()) { listeners[it].orEmpty() } }
        interested.forEach(Query.Listener::queryResultsChanged)
    }
}

private const val ClosedMessage = "The database is closed."
