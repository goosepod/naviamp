package app.naviamp.storage

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.naviamp.domain.Album
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Clearing the saved library of one server or of all, and what else runs with it. */
class StorageLibraryClearTest {
    @Test fun aLargeLibraryIsNotDeletedRowByRow() = withDatabases { driver ->
        val catalog = catalog(driver)
        catalog.fill("a", tracks = 600)
        catalog.fill("b", tracks = 5)
        val before = driver.queryLong("SELECT total_changes()")

        clear(catalog, "a")

        val changes = driver.queryLong("SELECT total_changes()") - before
        assertTrue(changes < 100, "$changes rows were changed one by one")
        assertEquals(5L, driver.queryLong("SELECT COUNT(*) FROM library_track"))
    }

    @Test fun theTablesAndOtherServersStayAsTheyWere() = withDatabases { driver ->
        val catalog = catalog(driver)
        val tables = driver.definitions()
        // The other server has fewer rows, more, or far more.
        listOf(40 to 5, 40 to 60, 5 to 400).forEach { (cleared, kept) ->
            catalog.fill("a", cleared)
            catalog.fill("b", kept)
            val others = driver.rowsOf("b")

            clear(catalog, "a")

            assertEquals(tables, driver.definitions())
            assertEquals(others, driver.rowsOf("b"))
            assertTrue(driver.rowsOf("a").values.all { it.isEmpty() })
            assertEquals(emptyList(), driver.queryRows("PRAGMA foreign_key_check", 1))
            assertEquals("ok", driver.queryRows("PRAGMA integrity_check", 1).single().single())
            // The credits still go with their track.
            driver.execute(null, "DELETE FROM library_track WHERE source_id = 'b' AND remote_track_id = 'track-1'", 0)
            assertEquals(kept - 1L, driver.queryLong("SELECT COUNT(*) FROM library_track_artist_credit"))
        }

        clear(catalog, null)

        assertEquals(tables, driver.definitions())
        assertTrue(driver.rowsOf("b").values.all { it.isEmpty() })
        catalog.fill("a", 3)
        assertEquals(3L, driver.queryLong("SELECT COUNT(*) FROM library_track"))
    }

    @Test fun aClearThatStopsAnywhereChangesNothingAndCanBeRepeated() = withDatabases { driver ->
        catalog(driver).fill("a", 20)
        catalog(driver).fill("b", 5)
        val tables = driver.definitions()
        val rows = listOf("a", "b").map { driver.rowsOf(it) }
        var statement = 1
        while (true) {
            val stopped = runCatching { clear(catalog(FailingDriver(driver, statement, onlyInTransaction = false)), "a") }
            if (stopped.isSuccess) break
            assertEquals(StoppedUpgrade::class, stopped.exceptionOrNull()!!::class)
            assertEquals(tables, driver.definitions(), "stopped at $statement")
            assertEquals(rows, listOf("a", "b").map { driver.rowsOf(it) }, "stopped at $statement")
            statement++
        }
        assertTrue(statement > 10)
        assertTrue(driver.rowsOf("a").values.all { it.isEmpty() })
        assertEquals(rows.last(), driver.rowsOf("b"))
    }

    @Test fun nothingIsClearedOnTheCallersThread() = withDatabases { driver ->
        val threads = Executors.newSingleThreadExecutor { Thread(it, StorageThread).apply { isDaemon = true } }
        try {
            val used = mutableSetOf<String>()
            fun note() { used += Thread.currentThread().name.substringBefore(" @") }
            val app = catalog(NotingDriver(driver, ::note), threads.asCoroutineDispatcher()) { note(); true }
            val clearings = mapOf<String, suspend () -> Unit>(
                "library" to { app.libraryIndex.clearLibraryData("a") },
                "libraries" to { app.libraryIndex.clearLibraryData(null) },
                "cache" to { app.maintenance.clearCacheData() },
                "downloads" to { app.maintenance.clearDownloadData() },
                "everything" to { app.maintenance.clearAll() },
            )
            clearings.forEach { (name, clear) ->
                catalog(driver).fill("a", 3)
                driver.addFiles()
                used.clear()

                runBlocking { withTimeout(20_000) { clear() } }

                assertEquals(setOf(StorageThread), used.toSet(), name)
            }
            assertEquals(0L, driver.queryLong("SELECT (SELECT COUNT(*) FROM cached_audio) + (SELECT COUNT(*) FROM downloaded_audio) + (SELECT COUNT(*) FROM media_source)"))
        } finally {
            threads.shutdown()
        }
    }

    private fun clear(catalog: StorageCoreRepositoryCatalog, sourceId: String?) =
        runBlocking { withTimeout(20_000) { catalog.libraryIndex.clearLibraryData(sourceId) } }

    /** A new database and an upgraded one, whose columns were added later. */
    private fun withDatabases(test: (SqlDriver) -> Unit) = listOf(null, ReleaseSchema.V2_13_3).forEach { release ->
        withTempDatabase { file ->
            if (release != null) createReleaseDatabase(file, release)
            openRaw(file).use(::initializeNaviampStorageDatabase)
            OneConnectionDriver(file).use { driver ->
                driver.execute(null, "DELETE FROM media_source", 0)
                listOf("a", "b").forEach { driver.addServer(it) }
                test(driver)
            }
        }
    }

    private fun catalog(
        driver: SqlDriver,
        dispatcher: CoroutineDispatcher = InlineDispatcher,
        deleteFile: (String) -> Boolean = { true },
    ) = StorageCoreRepositoryCatalog(
        NaviampStorageDatabase(driver), driver, NaviampStorageExecutor(dispatcher), PassthroughStorageCredentialProtector,
        { 1_000L }, "test.db", cachedAudioFileExists = { true }, downloadedAudioFileExists = { true },
        deleteKnownAudioCacheFile = deleteFile, deleteKnownDownloadFile = deleteFile, audioFolderAvailable = { true },
    )

    private fun StorageCoreRepositoryCatalog.fill(source: String, tracks: Int) {
        libraryIndex.upsertLibraryArtists(source, List(tracks) { Artist(ArtistId("artist-$it"), "Artist $it") })
        libraryIndex.upsertLibraryAlbums(source, List(tracks) { Album(AlbumId("album-$it"), "Album $it", "Artist $it", null, null) })
        libraryIndex.upsertLibraryTracks(source, List(tracks) {
            Track(
                id = TrackId("track-$it"), title = "Track $it", artistName = "Artist $it", artistId = ArtistId("artist-$it"),
                albumId = AlbumId("album-$it"), albumTitle = "Album $it", durationSeconds = it, coverArtId = null, audioInfo = null, replayGain = null,
            )
        })
    }

    private fun SqlDriver.addServer(id: String) = execute(
        null,
        "INSERT OR IGNORE INTO media_source(id, provider_id, cache_namespace, display_name, base_url, username, token, salt, created_at_epoch_millis) " +
            "VALUES ('$id', 'navidrome', '$id', '$id', 'https://$id.invalid', 'u', '', '', 1)",
        0,
    )

    private fun SqlDriver.addFiles() {
        addServer("a")
        execute(null, "INSERT OR REPLACE INTO cached_audio(source_id, remote_track_id, quality_key, file_path, size_bytes, " +
            "created_at_epoch_millis, last_accessed_epoch_millis) VALUES ('a', 't', 'original', '/cache/t', 1, 1, 1)", 0)
        execute(null, "INSERT OR REPLACE INTO downloaded_audio(source_id, remote_track_id, quality_key, file_path, size_bytes, title, artist_name, " +
            "downloaded_at_epoch_millis) VALUES ('a', 't', 'original', '/downloads/t', 1, 'T', 'A', 1)", 0)
    }

    private fun SqlDriver.definitions(): Set<List<String?>> =
        queryRows("SELECT type, name, tbl_name, sql FROM sqlite_master WHERE name <> 'sqlite_sequence'", 4).toSet()

    private fun SqlDriver.rowsOf(source: String): Map<String, Set<List<String?>>> = LibraryTables.associateWith { table ->
        val columns = queryRows("PRAGMA table_info($table)", 2).size
        queryRows("SELECT * FROM $table WHERE source_id = '$source'", columns).toSet()
    }
}

/** Calls [note] on the thread of every statement and query. */
private class NotingDriver(private val delegate: SqlDriver, private val note: () -> Unit) : SqlDriver by delegate {
    override fun execute(identifier: Int?, sql: String, parameters: Int, binders: (SqlPreparedStatement.() -> Unit)?): QueryResult<Long> {
        note()
        return delegate.execute(identifier, sql, parameters, binders)
    }

    override fun <R> executeQuery(
        identifier: Int?,
        sql: String,
        mapper: (SqlCursor) -> QueryResult<R>,
        parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> {
        note()
        return delegate.executeQuery(identifier, sql, mapper, parameters, binders)
    }
}

private const val StorageThread = "storage"
private val LibraryTables = listOf("library_artist", "library_album", "library_track", "library_track_artist_credit")
