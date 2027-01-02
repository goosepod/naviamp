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
import app.naviamp.domain.cache.ProviderMediaSourceConnection
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Clearing the saved library of one server or of all, also when the server goes or its IDs change, and what else runs with it. */
class StorageLibraryClearTest {
    @Test fun aLargeLibraryIsNotDeletedRowByRow() = forEachRemoval { driver, remove ->
        val catalog = catalog(driver)
        catalog.fill("a", tracks = 600)
        catalog.fill("b", tracks = 5)
        val before = driver.queryLong("SELECT total_changes()")

        remove(catalog)

        val changes = driver.queryLong("SELECT total_changes()") - before
        assertTrue(changes < 100, "$changes rows were changed one by one")
        assertEquals(5L, driver.queryLong("SELECT COUNT(*) FROM library_track"))
    }

    /** Copying the others' rows takes as long as deleting half as many. */
    @Test fun rowsAreDeletedOneByOneWhenTheOthersHaveMoreThanTwiceAsMany() = forEachRemoval { driver, remove ->
        listOf(20 to 40, 20 to 41).forEach { (removed, kept) ->
            driver.addServer("a")
            catalog(driver).fill("a", removed)
            catalog(driver).fill("b", kept)
            val noting = FailingDriver(driver, failAtStatement = 0, onlyInTransaction = false)

            remove(catalog(noting))

            assertEquals(kept == 40, noting.hasRebuiltTracks(), "$removed beside $kept")
        }
    }

    /** A server has one source for each selection of folders. */
    @Test fun allSourcesOfAServerGoTogether() = withDatabases { driver ->
        driver.addServer("a2", url = "a")
        listOf("a", "a2", "b").forEach { catalog(driver).fill(it, 40) }
        val others = driver.rowsOf("b")
        val noting = FailingDriver(driver, failAtStatement = 0)

        delete(catalog(noting), "a")

        assertEquals(1, noting.completed.count { it == "DROP TABLE library_track" })
        assertEquals(listOf(listOf("b")), driver.queryRows("SELECT id FROM media_source", 1))
        assertEquals(others, driver.rowsOf("b"))
        assertEquals(40L, driver.queryLong("SELECT COUNT(*) FROM library_track"))
    }

    /** The next start deletes a server that the recovery file no longer has, for one because the app closed partway. */
    @Test fun aServerMissingInTheRecoveryFileIsNotDeletedRowByRow() = withDatabases { driver ->
        driver.execute(null, "DELETE FROM media_source", 0)
        val recovery = RecoveryFixture()
        val state = recovery.open()
        val (gone, kept) = catalog(driver, recovery = state).let { catalog ->
            listOf(600, 5).map { tracks ->
                catalog.mediaSources.upsertProviderMediaSource(
                    ProviderMediaSourceConnection(displayName = "$tracks", baseUrl = "https://$tracks.invalid", username = "u", token = "t", salt = "s"),
                    "$tracks", "navidrome",
                ).id.also { catalog.fill(it, tracks) }
            }
        }
        state.replaceConnections(state.connections().filter { it.id == kept })
        val others = driver.rowsOf(kept)
        val before = driver.queryLong("SELECT total_changes()")

        catalog(driver, recovery = recovery.open())

        val changes = driver.queryLong("SELECT total_changes()") - before
        assertTrue(changes < 100, "$changes rows were changed one by one")
        assertEquals(others, driver.rowsOf(kept))
        assertTrue(driver.rowsOf(gone).values.all { it.isEmpty() })
        assertEquals(listOf(listOf<String?>(kept)), driver.queryRows("SELECT id FROM media_source", 1))
    }

    /** Written without foreign keys by an earlier version. The clean-up removes them, but may not have run yet. */
    @Test fun rowsLeftBehindByDeletedServersAndTracksDoNotMatter() = forEachRemoval { driver, remove ->
        val leftovers = mapOf(
            "track" to "INSERT INTO library_track(source_id, remote_track_id, title, artist_name, search_title, search_artist_name, " +
                "updated_at_epoch_millis) VALUES ('gone', 'left', 'T', 'A', 't', 'a', 1)",
            "credit" to "INSERT INTO library_track_artist_credit(source_id, remote_track_id, remote_artist_id, artist_name) VALUES ('b', 'left', 'x', 'X')",
        )
        leftovers.forEach { (what, insert) ->
            driver.addServer("a")
            catalog(driver).fill("a", 20)
            catalog(driver).fill("b", 5)
            val others = driver.rowsOf("b")
            driver.execute(null, "PRAGMA foreign_keys=OFF", 0)
            driver.execute(null, insert, 0)
            driver.execute(null, "PRAGMA foreign_keys=ON", 0)
            assertEquals(1, driver.queryRows("PRAGMA foreign_key_check", 1).size, what)

            remove(catalog(driver))

            assertEquals(others, driver.rowsOf("b"), what)
            assertTrue(driver.rowsOf("a").values.all { it.isEmpty() }, what)
            assertEquals(emptyList(), driver.queryRows("PRAGMA foreign_key_check", 1), what)
        }
    }

    @Test fun theTablesAndOtherServersStayAsTheyWere() = forEachRemoval { driver, remove ->
        val catalog = catalog(driver)
        val tables = driver.definitions()
        // The other server has fewer rows, more, or far more.
        listOf(40 to 5, 40 to 60, 5 to 400).forEach { (cleared, kept) ->
            driver.addServer("a")
            catalog.fill("a", cleared)
            catalog.fill("b", kept)
            val others = driver.rowsOf("b")

            remove(catalog)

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
        driver.addServer("a")
        catalog.fill("a", 3)
        assertEquals(3L, driver.queryLong("SELECT COUNT(*) FROM library_track"))
    }

    @Test fun aRemovalThatStopsAnywhereChangesNothingAndCanBeRepeated() = forEachRemoval { driver, remove ->
        catalog(driver).fill("a", 20)
        catalog(driver).fill("b", 5)
        driver.addFiles()
        driver.execute(null, "INSERT INTO favorite_item VALUES ('a', 'track', 'track-1', '2026-01-01T00:00:00Z', 'folders', 1)", 0)
        val tables = driver.definitions()
        val rows = driver.allRows()
        val others = driver.rowsOf("b")
        var statement = 1
        while (true) {
            val stopped = runCatching { remove(catalog(FailingDriver(driver, statement, onlyInTransaction = false))) }
            if (stopped.isSuccess) break
            assertEquals(StoppedUpgrade::class, stopped.exceptionOrNull()!!::class)
            assertEquals(tables, driver.definitions(), "stopped at $statement")
            assertEquals(rows, driver.allRows(), "stopped at $statement")
            statement++
        }
        assertTrue(statement > 10)
        assertTrue(driver.rowsOf("a").values.all { it.isEmpty() })
        assertEquals(others, driver.rowsOf("b"))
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

    private fun delete(catalog: StorageCoreRepositoryCatalog, sourceId: String) =
        runBlocking { withTimeout(20_000) { catalog.serverData.deleteServer(sourceId) } }

    private fun changeIds(catalog: StorageCoreRepositoryCatalog, sourceId: String) = with(catalog.mediaSources) {
        assertTrue(migrateProviderIdentities(sourceId, "navidrome", providerIdentityVersion(sourceId)!! + 1) { "new-$it" }.migrated)
    }

    /** Clearing the library of server a, deleting the server, and changing its IDs, after which the library is fetched again. */
    private fun forEachRemoval(test: (SqlDriver, remove: (StorageCoreRepositoryCatalog) -> Unit) -> Unit) {
        withDatabases { driver -> test(driver) { clear(it, "a") } }
        withDatabases { driver -> test(driver) { delete(it, "a") } }
        withDatabases { driver -> test(driver) { changeIds(it, "a") } }
    }

    private fun FailingDriver.hasRebuiltTracks() = "DROP TABLE library_track" in completed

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
        recovery: StorageRecoveryState? = null,
        deleteFile: (String) -> Boolean = { true },
    ) = StorageCoreRepositoryCatalog(
        NaviampStorageDatabase(driver), driver, NaviampStorageExecutor(dispatcher), PassthroughStorageCredentialProtector,
        { 1_000L }, "test.db", cachedAudioFileExists = { true }, downloadedAudioFileExists = { true },
        deleteKnownAudioCacheFile = deleteFile, deleteKnownDownloadFile = deleteFile, audioFolderAvailable = { true },
        recoveryState = recovery,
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

    private fun SqlDriver.addServer(id: String, url: String = id) = execute(
        null,
        "INSERT OR IGNORE INTO media_source(id, provider_id, cache_namespace, display_name, base_url, username, token, salt, created_at_epoch_millis) " +
            "VALUES ('$id', 'navidrome', '$id', '$id', 'https://$url.invalid', 'u', '', '', 1)",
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

    private fun SqlDriver.rowsOf(source: String) = LibraryTables.associateWith { rowsIn(it, "WHERE source_id = '$source'") }

    private fun SqlDriver.allRows() =
        queryRows("SELECT name FROM sqlite_master WHERE type = 'table'", 1).associate { (table) -> table to rowsIn(table!!) }

    private fun SqlDriver.rowsIn(table: String, where: String = ""): Set<List<String?>> =
        queryRows("SELECT * FROM $table $where", queryRows("PRAGMA table_info($table)", 2).size).toSet()
}

/** Calls [note] on the thread of every statement and query. */
internal class NotingDriver(private val delegate: SqlDriver, private val note: () -> Unit) : SqlDriver by delegate {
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

internal const val StorageThread = "storage"
private val LibraryTables = listOf("library_artist", "library_album", "library_track", "library_track_artist_credit")
