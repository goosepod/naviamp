package app.naviamp.android

import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import app.cash.sqldelight.TransacterImpl
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.naviamp.storage.NaviampStorageExecutor
import app.naviamp.storage.StorageDatabaseLocation
import app.naviamp.storage.reclaimStorageSpace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The settings of Android's own connection pool, which only a device has. */
class AndroidStorageConnectionTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var driver: SqlDriver

    @Before
    fun openDatabaseWithAServer() {
        context.deleteDatabase(DatabaseName)
        driver = AndroidStorageDatabaseDriverFactory(context).create(
            StorageDatabaseLocation(checkNotNull(context.getDatabasePath(DatabaseName).parent), DatabaseName),
        )
        driver.execute(
            null,
            "INSERT INTO media_source(id, provider_id, cache_namespace, display_name, base_url, username, token, " +
                "salt, created_at_epoch_millis) " +
                "VALUES ('server', 'navidrome', 'server', 'Server', 'https://fixture.invalid', 'user', '', '', 1)",
            0,
        )
        driver.execute(null, "INSERT INTO track_lyrics_offset VALUES ('server', 'track', 5, 1)", 0)
    }

    @After
    fun deleteDatabase() {
        if (::driver.isInitialized) driver.close()
        context.deleteDatabase(DatabaseName)
    }

    @Test
    fun deletingAServerOnAnotherThreadDeletesItsRows() {
        onAnotherThread { driver.execute(null, "DELETE FROM media_source", 0) }

        assertEquals("0", driver.read("SELECT COUNT(*) FROM track_lyrics_offset"))
    }

    @Test
    fun deletingAServerDoesNotFollowAnAudioSymlinkToAnotherServersFile() {
        val storageContext = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getDatabasePath(name: String) = context.getDatabasePath(DatabaseName)
            override fun openOrCreateDatabase(
                name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?,
            ): SQLiteDatabase = context.openOrCreateDatabase(DatabaseName, mode, factory)

            override fun openOrCreateDatabase(
                name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?, errorHandler: DatabaseErrorHandler?,
            ): SQLiteDatabase = context.openOrCreateDatabase(DatabaseName, mode, factory, errorHandler)
        }
        val folder = Files.createTempDirectory(context.cacheDir.toPath(), "server-audio-test")
        val link = folder.resolve("0123456789abcdef0123456789abcdef.flac")
        val target = folder.resolve("fedcba9876543210fedcba9876543210.flac")
        val bytes = byteArrayOf(1, 2, 3)
        try {
            Files.write(target, bytes)
            Files.createSymbolicLink(link, target.fileName)
            driver.execute(
                null,
                "INSERT INTO media_source(id, provider_id, cache_namespace, display_name, base_url, username, token, " +
                    "salt, created_at_epoch_millis) " +
                    "VALUES ('other', 'navidrome', 'other', 'Other', 'https://other.invalid', 'user', '', '', 1)",
                0,
            )
            driver.execute(
                null,
                "INSERT INTO cached_audio VALUES ('server', 'track', 'original', ?, 3, NULL, 1, 1, 0), " +
                    "('other', 'track', 'original', ?, 3, NULL, 1, 1, 0)",
                2,
            ) {
                bindString(0, link.toString())
                bindString(1, target.toString())
            }

            AndroidStorage(storageContext).use { storage ->
                storage.updateAudioCacheDirectory(folder.toFile())
                assertEquals(setOf("server"), runBlocking { storage.deleteServer("server") })
            }

            assertTrue(Files.isSymbolicLink(link))
            assertContentEquals(bytes, Files.readAllBytes(target))
            assertEquals("other", driver.read("SELECT source_id FROM cached_audio"))
            assertEquals("0", driver.read("SELECT COUNT(*) FROM pending_file"))
        } finally {
            Files.deleteIfExists(link)
            Files.deleteIfExists(target)
            Files.deleteIfExists(folder)
        }
    }

    @Test
    fun readsContinueWhileATransactionIsOpen() {
        assertEquals("wal", driver.read("PRAGMA journal_mode"))

        object : TransacterImpl(driver) {}.transaction {
            driver.execute(null, "UPDATE track_lyrics_offset SET offset_millis = 6", 0)
            assertEquals("5", onAnotherThread { driver.read("SELECT offset_millis FROM track_lyrics_offset") })
        }

        assertEquals("6", driver.read("SELECT offset_millis FROM track_lyrics_offset"))
    }

    @Test
    fun androidFreesPagesByItselfSoReclaimingIsOnlyRecorded() {
        assertEquals("1", driver.read("PRAGMA auto_vacuum"))
        driver.execute(null, "INSERT INTO cached_image VALUES ('cover', zeroblob(16777216), 16777216, 1, 1)", 0)
        driver.execute(null, "DELETE FROM cached_image", 0)
        assertEquals("0", driver.read("PRAGMA freelist_count"))

        assertEquals(true, runBlocking { reclaimStorageSpace(driver, NaviampStorageExecutor(Dispatchers.IO)) { true } })

        assertEquals("done", driver.read("SELECT state FROM storage_conversion"))
        assertEquals("5", driver.read("SELECT offset_millis FROM track_lyrics_offset"))
    }

    private fun <R> onAnotherThread(block: () -> R): R =
        CompletableFuture.supplyAsync(block).get(20, TimeUnit.SECONDS)

    private fun SqlDriver.read(sql: String): String? =
        executeQuery(null, sql, { cursor ->
            QueryResult.Value(if (cursor.next().value) cursor.getString(0) else null)
        }, 0).value

    private companion object {
        const val DatabaseName = "storage-connection-test.db"
    }
}
