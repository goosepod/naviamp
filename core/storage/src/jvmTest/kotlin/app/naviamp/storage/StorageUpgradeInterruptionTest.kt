package app.naviamp.storage

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import java.nio.file.Path
import java.sql.SQLException
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class StorageUpgradeInterruptionTest {
    @Test fun anUpgradeStoppedAtAnyStatementLeavesTheOldDatabaseAndThenSucceeds() =
        ReleaseSchema.entries.forEach { release ->
            withTempDatabase { file ->
                createReleaseDatabase(file, release)
                val schema = openRaw(file).use(::readSchema)
                val before = openRaw(file).use(::readKeptData)

                stopAtEveryStatement(file) { driver, stop ->
                    assertEquals(release.version, driver.userVersion(), "$release stopped at $stop")
                    assertEquals(schema, readSchema(driver), "$release stopped at $stop")
                    assertEquals(before, readKeptData(driver), "$release stopped at $stop")
                }

                openRaw(file).use {
                    assertEquals(NaviampStorageSchema.version, it.userVersion())
                    assertEquals(before, readKeptData(it), release.name)
                }
            }
        }

    @Test fun aCreationStoppedAtAnyStatementLeavesAnEmptyFileThatTheNextStartCreates() =
        withTempDatabase { file ->
            stopAtEveryStatement(file) { driver, stop ->
                assertEquals(0L, driver.userVersion(), "stopped at $stop")
                assertEquals(emptyList(), readSchema(driver), "stopped at $stop")
            }

            openRaw(file).use {
                assertEquals(NaviampStorageSchema.version, it.userVersion())
                assertEquals(emptyList(), missingKeptStorage(it))
            }
        }

    @Test fun aDiskFillingPartWayReportsTheFailureAndKeepsTheOldDatabase() =
        ReleaseSchema.entries.forEach { release ->
            withTempDatabase { file ->
                createReleaseDatabase(file, release)
                val schema = openRaw(file).use(::readSchema)
                val before = openRaw(file).use(::readKeptData)
                val pages = openRaw(file).use { it.queryLong("PRAGMA page_count") }
                var stoppedAfterASchemaChange = false

                // Every limit from the current size until there is room for the whole upgrade.
                val enough = (pages..pages + MaximumAddedPages).firstOrNull { limit ->
                    // A connection property, because the driver opens a new connection for each transaction.
                    val full = Properties().apply { setProperty("max_page_count", limit.toString()) }
                    lateinit var recording: FailingDriver
                    val failure = runCatching {
                        openRaw(file, full).use { driver ->
                            recording = FailingDriver(driver, failAtStatement = 0)
                            upgradeNaviampStorage(recording)
                        }
                    }.exceptionOrNull() ?: return@firstOrNull true

                    val context = "$release limited to $limit pages"
                    assertTrue("SQLITE_FULL" in failure.stackTraceToString(), failure.stackTraceToString())
                    openRaw(file).use { driver ->
                        assertEquals(release.version, driver.userVersion(), context)
                        assertEquals(schema, readSchema(driver), context)
                        assertEquals(before, readKeptData(driver), context)
                    }
                    if (recording.completed.any { it.trimStart().startsWith("CREATE") || it.trimStart().startsWith("ALTER") }) {
                        stoppedAfterASchemaChange = true
                    }
                    false
                }

                assertNotNull(enough, "$release never upgraded")
                assertTrue(stoppedAfterASchemaChange, "$release never failed part way")
            }
        }

    @Test fun anErrorThatMadeSqliteRollBackByItselfReachesTheCallerAndKeepsTheOldDatabase() =
        withTempDatabase { file ->
            createReleaseDatabase(file, ReleaseSchema.V2_8_0)
            val schema = openRaw(file).use(::readSchema)
            val before = openRaw(file).use(::readKeptData)

            val failure = assertFailsWith<SQLException> {
                openRaw(file).use { driver ->
                    // A conflict part way through, which ends the transaction as a full disk can.
                    val conflicting = FailingDriver(driver, failAtStatement = 5) {
                        it.execute(null, "INSERT OR ROLLBACK INTO media_source SELECT * FROM media_source", 0)
                    }
                    upgradeNaviampStorage(conflicting)
                }
            }

            assertTrue("UNIQUE constraint failed" in failure.message.orEmpty(), failure.stackTraceToString())
            assertTrue(
                failure.suppressedExceptions.any { "no transaction is active" in it.message.orEmpty() },
                failure.stackTraceToString(),
            )
            openRaw(file).use { driver ->
                assertEquals(ReleaseSchema.V2_8_0.version, driver.userVersion())
                assertEquals(schema, readSchema(driver))
                assertEquals(before, readKeptData(driver))
                upgradeNaviampStorage(driver)
                assertEquals(NaviampStorageSchema.version, driver.userVersion())
                assertEquals(before, readKeptData(driver))
            }
        }
}

private const val MaximumAddedPages = 500L

/**
 * Upgrades [file] with a stop at its first statement, then its second, and so on until the upgrade gets
 * through, running [assertUnchanged] after each stop. The last stop must be the one that sets the version.
 */
private fun stopAtEveryStatement(file: Path, assertUnchanged: (SqlDriver, stop: Int) -> Unit) {
    var stop = 1
    var lastStoppedSql: String? = null
    while (true) {
        val failure = runCatching {
            openRaw(file).use { upgradeNaviampStorage(FailingDriver(it, stop)) }
        }.exceptionOrNull() ?: break
        // Any other failure means an earlier stop left something behind.
        lastStoppedSql = assertIs<StoppedUpgrade>(failure, "stop $stop: $failure").sql
        openRaw(file).use { assertUnchanged(it, stop) }
        stop++
    }
    assertEquals("PRAGMA user_version = ${NaviampStorageSchema.version}", assertNotNull(lastStoppedSql))
}

internal class StoppedUpgrade(val sql: String) : RuntimeException("Stopped before: $sql")

/**
 * Fails the [failAtStatement]th statement or query and all after it, or none for 0, running [beforeStop] on the real driver
 * first. Transactions are the real driver's. With [onlyInTransaction] it also fails work outside one.
 */
internal class FailingDriver(
    private val delegate: SqlDriver,
    var failAtStatement: Int,
    private val onlyInTransaction: Boolean = true,
    private val beforeStop: (SqlDriver) -> Unit = {},
) : SqlDriver by delegate {
    private var statements = 0

    /** Statements and queries that ran without failing. */
    val completed = mutableListOf<String>()
    val queried = mutableListOf<String>()

    override fun execute(
        identifier: Int?,
        sql: String,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<Long> {
        stopIfDue(sql)
        return delegate.execute(identifier, sql, parameters, binders).also { completed += sql }
    }

    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> {
        stopIfDue(sql)
        return delegate.executeQuery(identifier, sql, mapper, parameters, binders).also { queried += sql }
    }

    private fun stopIfDue(sql: String) {
        // Outside the transaction the desktop driver would use another connection. Only the first look at
        // the version, which decides whether to open one, may run there.
        check(!onlyInTransaction || sql == "PRAGMA user_version" || delegate.currentTransaction() != null) {
            "Ran outside the upgrade transaction: $sql"
        }
        statements++
        if (failAtStatement == 0 || statements < failAtStatement) return
        if (statements == failAtStatement) beforeStop(delegate)
        throw StoppedUpgrade(sql)
    }
}
