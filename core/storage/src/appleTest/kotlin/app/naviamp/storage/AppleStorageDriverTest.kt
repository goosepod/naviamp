@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package app.naviamp.storage

import app.cash.sqldelight.TransacterImpl
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Real native SQLite effects in an owned temporary directory on both iOS and tvOS. */
class AppleStorageDriverTest {
    @Test
    fun nativeDriverCreatesCanonicalSchemaAndEnforcesForeignKeys() = withDatabaseLocation { location ->
        val driver = NativeStorageDriverFactory(location).createDriver()
        try {
            val database = NaviampStorageDatabase(driver)
            assertEquals(emptyList(), database.naviampStorageQueries.selectMediaSources().executeAsList())
            assertEquals(NaviampStorageSchema.version, driver.readLong("PRAGMA user_version"))
            assertEquals(1L, driver.readLong("PRAGMA foreign_keys"))
        } finally {
            driver.close()
        }
    }

    @Test
    fun nativeDriverReopensCommittedRowsInTheHostSelectedDirectory() = withDatabaseLocation { location ->
        val first = NativeStorageDriverFactory(location).createDriver()
        try {
            first.execute(null, """
                INSERT INTO cached_response(cache_key, provider_id, resource_type, resource_id,
                    payload, created_at_epoch_millis, last_accessed_epoch_millis)
                VALUES ('fixture', 'navidrome', 'test', 'one', '{}', 1, 1)
            """.trimIndent(), 0)
        } finally {
            first.close()
        }
        assertTrue(NSFileManager.defaultManager.fileExistsAtPath("${location.directoryPath}/${location.fileName}"))
        val reopened = NativeStorageDriverFactory(location).createDriver()
        try {
            assertEquals(1L, reopened.readLong("SELECT COUNT(*) FROM cached_response WHERE cache_key='fixture'"))
        } finally {
            reopened.close()
        }
    }

    @Test
    fun emptyReplacementDirectoryRebuildsSchemaAfterSimulatedCachePurge() = withDatabaseLocation { location ->
        NativeStorageDriverFactory(location).createDriver().close()
        val manager = NSFileManager.defaultManager
        assertTrue(manager.removeItemAtPath(location.directoryPath, null))
        assertTrue(manager.createDirectoryAtPath(location.directoryPath, true, null, null))
        val rebuilt = NativeStorageDriverFactory(location).createDriver()
        try {
            assertEquals(emptyList(), NaviampStorageDatabase(rebuilt).naviampStorageQueries.selectMediaSources().executeAsList())
            assertEquals(NaviampStorageSchema.version, rebuilt.readLong("PRAGMA user_version"))
        } finally {
            rebuilt.close()
        }
    }

    @Test
    fun deletingAServerOnAnotherThreadDeletesItsRows() = withServer { driver ->
        onAnotherThread { driver.execute(null, "DELETE FROM media_source", 0) }

        assertEquals(0L, driver.readLong("SELECT COUNT(*) FROM track_lyrics_offset"))
    }

    @Test
    fun readsContinueWhileATransactionIsOpen() = withServer { driver ->
        object : TransacterImpl(driver) {}.transaction {
            driver.execute(null, "UPDATE track_lyrics_offset SET offset_millis = 6", 0)
            assertEquals(5L, onAnotherThread { driver.readLong("SELECT offset_millis FROM track_lyrics_offset") })
        }

        assertEquals(6L, driver.readLong("SELECT offset_millis FROM track_lyrics_offset"))
    }

    @Test
    fun reclaimingSpaceWorksOnAnOpenDatabase() = withServer { driver ->
        driver.execute(null, "INSERT INTO cached_image VALUES ('cover', zeroblob(16777216), 16777216, 1, 1)", 0)
        driver.execute(null, "DELETE FROM cached_image", 0)

        assertTrue(runBlocking { reclaimStorageSpace(driver, NaviampStorageExecutor(Dispatchers.Default)) { true } })

        assertEquals(0L, driver.readLong("PRAGMA freelist_count"))
        // The second column is the size of the write-ahead log in pages.
        assertEquals(0L, driver.executeQuery(null, "PRAGMA wal_checkpoint", { cursor ->
            cursor.next()
            QueryResult.Value(cursor.getLong(1))
        }, 0).value)
        assertEquals(5L, driver.readLong("SELECT offset_millis FROM track_lyrics_offset"))
    }

    /** Opens a database holding one server with one row that belongs to it. */
    private fun withServer(test: (SqlDriver) -> Unit) = withDatabaseLocation { location ->
        val driver = NativeStorageDriverFactory(location).createDriver()
        try {
            driver.execute(null, """
                INSERT INTO media_source(id, provider_id, cache_namespace, display_name, base_url, username,
                    token, salt, created_at_epoch_millis)
                VALUES ('server', 'navidrome', 'server', 'Server', 'https://fixture.invalid', 'user', '', '', 1)
            """.trimIndent(), 0)
            driver.execute(null, "INSERT INTO track_lyrics_offset VALUES ('server', 'track', 5, 1)", 0)
            test(driver)
        } finally {
            driver.close()
        }
    }

    private fun <R> onAnotherThread(block: () -> R): R = runBlocking(Dispatchers.Default) { block() }

    private fun withDatabaseLocation(test: (StorageDatabaseLocation) -> Unit) {
        val path = NSTemporaryDirectory().trimEnd('/') + "/naviamp-590-native-db-" + NSUUID().UUIDString
        val manager = NSFileManager.defaultManager
        check(manager.createDirectoryAtPath(path, true, null, null))
        try {
            test(StorageDatabaseLocation(path))
        } finally {
            check(manager.removeItemAtPath(path, null))
        }
    }

    private fun SqlDriver.readLong(sql: String): Long? = executeQuery(null, sql,
        mapper = { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getLong(0) else null) },
        parameters = 0,
    ).value
}
