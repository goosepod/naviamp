package app.naviamp.desktop

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.naviamp.storage.NaviampStorageSchema
import app.naviamp.storage.StorageDatabaseLocation
import app.naviamp.storage.initializeNaviampStorageDatabase
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import kotlin.io.path.exists
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DesktopStorageDatabaseDriverFactoryTest {
    @Test
    fun createsAConfiguredJdbcDatabaseInTheHostSelectedDirectory() = withDatabaseFile { file ->
        openForApp(file).use { driver ->
            assertEquals(NaviampStorageSchema.version, driver.readLong("PRAGMA user_version"))
            val database = initializeNaviampStorageDatabase(driver)

            assertEquals(0L, database.naviampStorageQueries.storageStats().executeAsOne().media_source_count)
            assertEquals(1L, driver.readLong("PRAGMA foreign_keys"))
            assertEquals(10_000L, driver.readLong("PRAGMA busy_timeout"))
            assertTrue(file.exists())
        }
    }

    @Test
    fun twoStartsAtOnceBothOpenTheUpgradedDatabase() = repeat(5) {
        withDatabaseFile { file ->
            createPreviousVersion(file) { insertServerWithLyricsOffset("server") }

            startTwice(file) { driver ->
                assertEquals(1L, driver.readLong("SELECT COUNT(*) FROM track_lyrics_offset"))
                // The server's hearts and lists, each noted once.
                assertEquals(2L, driver.readLong("SELECT COUNT(*) FROM storage_conversion"))
            }
        }
    }

    @Test
    fun twoStartsAtOnceBothOpenANewDatabase() = repeat(5) {
        withDatabaseFile { file ->
            startTwice(file) { driver -> assertEquals(0L, driver.readLong("SELECT COUNT(*) FROM media_source")) }
        }
    }

    @Test
    fun rowsLeftByDeletedServersDoNotStopAnUpgradeOrLaterWork() = withDatabaseFile { file ->
        createPreviousVersion(file) {
            insertServerWithLyricsOffset("server")
            insertLyricsOffset("deleted")
        }

        openForApp(file).use { driver ->
            val queries = initializeNaviampStorageDatabase(driver).naviampStorageQueries
            assertEquals(1L, driver.readLong("PRAGMA foreign_keys"))
            assertEquals(2L, driver.readLong("SELECT COUNT(*) FROM track_lyrics_offset"))

            queries.transaction { driver.insertServerWithLyricsOffset("added") }
            driver.execute(null, "UPDATE track_lyrics_offset SET offset_millis = 6", 0)
            driver.execute(null, "DELETE FROM media_source WHERE id = 'server'", 0)

            assertEquals(1L, driver.readLong("SELECT COUNT(*) FROM track_lyrics_offset WHERE source_id = 'deleted'"))
            assertEquals(2L, driver.readLong("SELECT COUNT(*) FROM track_lyrics_offset"))
        }
    }

    @Test
    fun anUpgradeRunsWithoutForeignKeys() = withDatabaseFile { file ->
        openForUpgrade("jdbc:sqlite:$file").use { driver ->
            assertEquals(0L, driver.readLong("PRAGMA foreign_keys"), "dropping a table would delete its children")
        }
    }

    @Test
    fun aDatabaseThatCannotBeUpgradedIsReportedAndReleased() = withDatabaseFile { file ->
        openPlain(file).use { it.execute(null, "PRAGMA user_version = ${NaviampStorageSchema.version + 1}", 0) }

        assertFailsWith<IllegalStateException> { openForApp(file) }

        Files.delete(file)
    }

    private fun startTwice(file: Path, check: (SqlDriver) -> Unit) {
        val barrier = CyclicBarrier(2)
        List(2) {
            CompletableFuture.runAsync {
                barrier.await(10, TimeUnit.SECONDS)
                openForApp(file).use { driver ->
                    assertEquals(NaviampStorageSchema.version, driver.readLong("PRAGMA user_version"))
                    check(driver)
                }
            }
        }.forEach { it.get(30, TimeUnit.SECONDS) }
    }

    /** A database as v2.13.3 left it, from the released schema that core:storage tests. Foreign keys are off, as then. */
    private fun createPreviousVersion(file: Path, addRows: SqlDriver.() -> Unit) = openPlain(file).use { driver ->
        assertEquals("wal", driver.readText("PRAGMA journal_mode = WAL"))
        File("../../core/storage/src/jvmTest/resources/upgrade/v2.13.3.sql").readLines()
            .filterNot { it.startsWith("--") }.joinToString("\n")
            .split(';').filter(String::isNotBlank)
            .forEach { driver.execute(null, it, 0) }
        driver.addRows()
        driver.execute(null, "PRAGMA user_version = 34", 0)
    }

    private fun openForApp(file: Path): SqlDriver = DesktopStorageDatabaseDriverFactory.create(
        StorageDatabaseLocation(file.parent.toString(), file.fileName.toString()),
    )

    private fun openPlain(file: Path): SqlDriver = JdbcSqliteDriver("jdbc:sqlite:$file")

    private fun withDatabaseFile(test: (Path) -> Unit) {
        val directory = Files.createTempDirectory("naviamp-desktop-database-test")
        try {
            test(directory.resolve("core.db"))
        } finally {
            directory.toFile().deleteRecursively()
        }
    }
}
