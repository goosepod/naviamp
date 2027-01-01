package app.naviamp.desktop

import app.cash.sqldelight.Query
import app.cash.sqldelight.TransacterImpl
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.naviamp.storage.NaviampStorageExecutor
import app.naviamp.storage.StorageDatabaseLocation
import app.naviamp.storage.reclaimStorageSpace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.SQLException
import java.util.Properties
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DesktopStorageSqlDriverTest {
    private val directory: Path = Files.createTempDirectory("naviamp-desktop-sql-driver")
    private val databaseFile = directory.resolve("core.db")
    private val driver = DesktopStorageDatabaseDriverFactory.create(
        StorageDatabaseLocation(directory.toString(), "core.db"),
    ) as DesktopStorageSqlDriver
    private val transacter = object : TransacterImpl(driver) {}

    @AfterTest
    fun deleteDatabase() {
        driver.close()
        directory.toFile().deleteRecursively()
    }

    @Test
    fun deletingAServerDeletesItsRowsFromEveryThread() {
        listOf("first", "second").forEach { driver.insertServerWithLyricsOffset(it) }

        driver.execute(null, "DELETE FROM media_source WHERE id = 'first'", 0)
        // The open query holds the connection used so far, so the other thread needs another one.
        driver.whileReading {
            onAnotherThread { driver.execute(null, "DELETE FROM media_source WHERE id = 'second'", 0) }
        }

        assertEquals(0L, driver.readLong("SELECT COUNT(*) FROM track_lyrics_offset"))
    }

    @Test
    fun statementsReuseConnections() {
        repeat(200) { driver.readLong("SELECT $it") }

        assertTrue(driver.openedConnections <= 1, "opened ${driver.openedConnections}")
    }

    @Test
    fun aQueryInsideAnotherQueryCompletes() {
        fun nested(depth: Int): Long =
            if (depth == 0) 0L else driver.whileReading { 1L + nested(depth - 1) }

        assertEquals(8L, onAnotherThread { nested(8) })
        assertEquals(8, driver.openedConnections)

        // Four of them stayed open.
        assertEquals(8L, onAnotherThread { nested(8) })
        assertEquals(12, driver.openedConnections)
    }

    @Test
    fun readsContinueWhileATransactionIsOpen() {
        driver.insertServer("server")

        transacter.transaction {
            driver.execute(null, "UPDATE media_source SET display_name = 'new'", 0)
            assertEquals("old", onAnotherThread { driver.readName() })
            assertEquals("new", driver.readName())
        }

        assertEquals("new", onAnotherThread { driver.readName() })
    }

    @Test
    fun aTransactionKeepsItsConnectionAndLeavesNothingBehind() {
        transacter.transaction {
            driver.insertServer("server")
            transacter.transaction { driver.execute(null, "UPDATE media_source SET display_name = 'new'", 0) }
            assertEquals("new", driver.readName())
        }
        assertEquals(1, driver.openedConnections)

        transacter.transaction {
            driver.execute(null, "DELETE FROM media_source", 0)
            rollback()
        }
        assertFailsWith<IllegalStateException> {
            transacter.transaction {
                transacter.transaction { driver.execute(null, "DELETE FROM media_source", 0) }
                error("stop")
            }
        }

        // Neither rolled back transaction still holds the write lock or the deleted row.
        assertEquals("new", driver.readName())
        onAnotherThread { driver.execute(null, "UPDATE media_source SET display_name = 'newer'", 0) }
        assertEquals("newer", driver.readName())
    }

    @Test
    fun aCommitThatFailsReleasesTheDatabase() {
        assertFailsWith<SQLException> {
            transacter.transaction {
                driver.execute(null, "PRAGMA defer_foreign_keys = ON", 0)
                driver.insertLyricsOffset("missing")
            }
        }

        assertEquals(0L, driver.readLong("SELECT COUNT(*) FROM track_lyrics_offset"))
        onAnotherThread { driver.insertServer("server") }
        transacter.transaction { driver.execute(null, "DELETE FROM media_source", 0) }
        assertEquals(0L, driver.readLong("SELECT COUNT(*) FROM media_source"))
    }

    @Test
    fun aTransactionThatCannotStartLeavesTheThreadUsable() {
        val impatient = DesktopStorageSqlDriver(
            "jdbc:sqlite:$databaseFile",
            Properties().apply {
                setProperty("busy_timeout", "1")
                setProperty("transaction_mode", "IMMEDIATE")
            },
        )
        try {
            transacter.transaction {
                driver.insertServer("server")
                assertFailsWith<SQLException> {
                    object : TransacterImpl(impatient) {}.transaction { error("must not run") }
                }
            }

            assertEquals(1L, impatient.readLong("SELECT COUNT(*) FROM media_source"))
            object : TransacterImpl(impatient) {}.transaction {
                impatient.execute(null, "DELETE FROM media_source", 0)
            }
            assertEquals(0L, driver.readLong("SELECT COUNT(*) FROM media_source"))
        } finally {
            impatient.close()
        }
    }

    @Test
    fun aConnectionWhoseStatementFailedIsNotReused() {
        driver.readLong("SELECT 1")
        assertEquals(1, driver.openedConnections)

        assertFailsWith<SQLException> { driver.insertLyricsOffset("missing") }
        assertFailsWith<IllegalStateException> { driver.whileReading { error("stop") } }

        repeat(2) { assertEquals(1L, driver.readLong("SELECT 1")) }
        assertEquals(3, driver.openedConnections)
    }

    @Test
    fun closeReleasesTheDatabaseFile() {
        driver.whileReading { driver.whileReading { } }

        driver.close()

        Files.delete(databaseFile)
        assertFailsWith<IllegalStateException> { driver.readLong("SELECT 1") }
    }

    @Test
    fun closeClosesEveryConnectionAndReportsTheFirstFailure() {
        driver.whileReading { driver.closeConnection(connectionThatFailsToClose("first")) }
        driver.closeConnection(connectionThatFailsToClose("second"))

        val failure = assertFailsWith<SQLException> { driver.close() }

        assertEquals("first", failure.message)
        assertEquals(listOf("second"), failure.suppressedExceptions.map { it.message })
        // The real connection between them is closed too.
        Files.delete(databaseFile)
    }

    @Test
    fun reclaimingSpaceShrinksTheFilesOfAnOpenDatabase() {
        driver.whileReading { driver.whileReading { } }
        driver.insertServer("server")
        driver.execute(null, "INSERT INTO cached_image VALUES ('cover', zeroblob(16777216), 16777216, 1, 1)", 0)
        driver.execute(null, "DELETE FROM cached_image", 0)

        assertTrue(runBlocking { reclaimStorageSpace(driver, NaviampStorageExecutor(Dispatchers.IO)) { true } })

        assertTrue(Files.size(databaseFile) < 4_194_304, "database: ${Files.size(databaseFile)}")
        assertEquals(0L, Files.size(directory.resolve("core.db-wal")))
        assertEquals("old", driver.readName())
    }

    @Test
    fun anOpenReadKeepsItsRowsWhileSpaceIsReclaimed() {
        listOf("first", "second").forEach { driver.insertServer(it) }

        val ids = driver.executeQuery(null, "SELECT id FROM media_source ORDER BY rowid", { cursor ->
            cursor.next()
            val first = cursor.getString(0)
            onAnotherThread { driver.execute(null, "VACUUM", 0) }
            cursor.next()
            QueryResult.Value(listOf(first, cursor.getString(0)))
        }, 0).value

        assertEquals(listOf<String?>("first", "second"), ids)
    }

    @Test
    fun closeLetsOtherThreadsFinishAndThenClosesTheirConnections() {
        val writing = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val writer = CompletableFuture.runAsync {
            transacter.transaction {
                driver.insertServer("server")
                writing.countDown()
                check(closed.await(10, TimeUnit.SECONDS))
                driver.execute(null, "UPDATE media_source SET display_name = 'new'", 0)
            }
        }
        assertTrue(writing.await(10, TimeUnit.SECONDS))

        driver.close()
        closed.countDown()
        writer.get(10, TimeUnit.SECONDS)

        val reopened = DesktopStorageDatabaseDriverFactory.create(
            StorageDatabaseLocation(directory.toString(), "core.db"),
        )
        try {
            assertEquals("new", reopened.readName())
        } finally {
            reopened.close()
        }
        Files.delete(databaseFile)
    }

    @Test
    fun listenersHearAboutTheirTablesUntilRemoved() {
        var changes = 0
        val listener = Query.Listener { changes++ }
        driver.addListener("media_source", "library_track", listener = listener)

        driver.notifyListeners("media_source", "library_track")
        driver.notifyListeners("cached_image")
        assertEquals(1, changes)

        driver.removeListener("media_source", "library_track", listener = listener)
        driver.notifyListeners("media_source")
        assertEquals(1, changes)
    }

    private fun connectionThatFailsToClose(message: String): Connection =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Connection::class.java)) { _, method, _ ->
            check(method.name == "close") { method.name }
            throw SQLException(message)
        } as Connection

    private fun <R> onAnotherThread(block: () -> R): R =
        CompletableFuture.supplyAsync(block).get(20, TimeUnit.SECONDS)

    private fun SqlDriver.readName(): String? = readText("SELECT display_name FROM media_source")

    /** Runs [block] with a query still open on this thread. */
    private fun <R> SqlDriver.whileReading(block: () -> R): R =
        executeQuery(null, "SELECT 1", { cursor ->
            cursor.next()
            QueryResult.Value(block())
        }, 0).value
}

internal fun SqlDriver.readText(sql: String): String? =
    executeQuery(null, sql, { cursor ->
        QueryResult.Value(if (cursor.next().value) cursor.getString(0) else null)
    }, 0).value

internal fun SqlDriver.readLong(sql: String): Long? = readText(sql)?.toLong()

internal fun SqlDriver.insertServer(id: String) {
    execute(
        null,
        "INSERT INTO media_source(id, provider_id, cache_namespace, display_name, base_url, username, token, salt, " +
            "created_at_epoch_millis) VALUES ('$id', 'navidrome', '$id', 'old', 'https://$id.invalid', 'user', '', '', 1)",
        0,
    )
}

/** Stands for any row that belongs to a server. */
internal fun SqlDriver.insertLyricsOffset(serverId: String) {
    execute(null, "INSERT INTO track_lyrics_offset VALUES ('$serverId', 'track', 5, 1)", 0)
}

internal fun SqlDriver.insertServerWithLyricsOffset(id: String) {
    insertServer(id)
    insertLyricsOffset(id)
}
