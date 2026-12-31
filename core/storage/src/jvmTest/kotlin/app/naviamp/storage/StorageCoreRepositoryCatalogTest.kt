package app.naviamp.storage

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.naviamp.domain.cache.ProviderMediaSourceConnection
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.settings.PlaybackSessionSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StorageCoreRepositoryCatalogTest {
    @Test fun completedTrackSyncPrunesOnlyItsSourceIndexAndPreservesDownloadedAudio() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        NaviampStorageDatabase.Schema.create(driver)
        try {
            val database = NaviampStorageDatabase(driver)
            val catalog = StorageCoreRepositoryCatalog(database, driver, NaviampStorageExecutor(InlineDispatcher), PassthroughStorageCredentialProtector, { 42L }, "test.db",
                cachedAudioFileExists = { true }, downloadedAudioFileExists = { true },
                deleteKnownAudioCacheFile = { error("Must not delete audio") }, deleteKnownDownloadFile = { error("Must not delete downloads") },
                audioFolderAvailable = { true })
            val connection = ProviderMediaSourceConnection(displayName = "Server", baseUrl = "https://music.example.test",
                username = "listener", token = "token", salt = "salt")
            val source = catalog.mediaSources.upsertProviderMediaSource(connection, "first", "navidrome")
            val other = catalog.mediaSources.upsertProviderMediaSource(connection.copy(username = "other"), "second", "navidrome")
            fun track(id: String, folder: String?) = Track(TrackId(id), "Song", artistName = "Artist", albumTitle = null, durationSeconds = 60,
        coverArtId = null, audioInfo = null, replayGain = null,
                musicFolderId = folder)
            kotlinx.coroutines.runBlocking {
                catalog.favorites.setFavorite(source.id, app.naviamp.domain.library.FavoriteKind.Track, "current", "2026-10-19T12:00:00Z")
            }
            catalog.libraryIndex.upsertLibraryTracks(source.id, listOf(track("current", "1"), track("stale", null)))
            catalog.libraryIndex.upsertLibraryTracks(other.id, listOf(track("other", null)))
            database.naviampStorageQueries.insertTestDownload(source.id, "/known/download.opus")
            catalog.libraryIndex.pruneLibraryTracks(source.id, setOf(TrackId("current")))
            assertEquals(listOf("current"), catalog.libraryIndex.libraryTracksForSmartPlaylistPreview(source.id).map { it.id.value })
            assertEquals(listOf("other"), catalog.libraryIndex.libraryTracksForSmartPlaylistPreview(other.id).map { it.id.value })
            assertEquals(1, database.naviampStorageQueries.selectAllDownloadedAudio().executeAsList().size)
            val preview = app.naviamp.domain.smartplaylist.previewSmartPlaylist(
                app.naviamp.domain.smartplaylist.SmartPlaylistDefinition("Favorites", libraryIds = listOf("1"), rules = listOf(
                    app.naviamp.domain.smartplaylist.SmartPlaylistCondition(app.naviamp.domain.smartplaylist.SmartPlaylistOperator.Is,
                        app.naviamp.domain.smartplaylist.SmartPlaylistFields.Loved, app.naviamp.domain.smartplaylist.SmartPlaylistValue.Flag(true)))),
                catalog.libraryIndex.libraryTracksForSmartPlaylistPreview(source.id), nowEpochMillis = 0)
            assertEquals(1, preview.matchingTrackCount)
        } finally { driver.close() }
    }

    @Test
    fun assemblesPortableRepositoriesAndDelegatesOnlyNativeFileCleanup() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        NaviampStorageDatabase.Schema.create(driver)
        val deletedCacheFiles = mutableListOf<String>()
        val deletedDownloadFiles = mutableListOf<String>()
        try {
            val database = NaviampStorageDatabase(driver)
            val catalog = StorageCoreRepositoryCatalog(
                database = database,
                driver = driver,
                executor = NaviampStorageExecutor(InlineDispatcher),
                credentialProtector = PassthroughStorageCredentialProtector,
                nowEpochMillis = { 42L },
                databaseLabel = "test.db",
                databaseBytes = { 123L },
                cachedAudioFileExists = { true },
                downloadedAudioFileExists = { true },
                deleteKnownAudioCacheFile = { path -> deletedCacheFiles += path; true },
                deleteKnownDownloadFile = { path -> deletedDownloadFiles += path; true },
                audioFolderAvailable = { true },
            )
            val source = catalog.mediaSources.upsertProviderMediaSource(
                connection = ProviderMediaSourceConnection(
                    displayName = "Server",
                    baseUrl = "https://music.example.test",
                    username = "listener",
                    token = "token",
                    salt = "salt",
                ),
                cacheNamespace = "cache",
                providerId = "navidrome",
            )
            catalog.playbackSessions.savePlaybackSession(PlaybackSessionSettings(), source.id)
            catalog.playbackHistory.recordPlaybackHistory(
                source.id,
                Track(
                    id = TrackId("history"),
                    title = "History",
                    artistName = "Artist",
                    albumTitle = null,
                    durationSeconds = null,
                    coverArtId = null,
                    audioInfo = null,
                    replayGain = null,
                ),
                42L,
            )
            val queries = database.naviampStorageQueries
            queries.upsertCachedAudio(
                source_id = source.id,
                remote_track_id = "cached",
                quality_key = "transcoded:opus:128",
                file_path = "/known/cache.opus",
                size_bytes = 3L,
                content_type = "audio/ogg",
                created_at_epoch_millis = 42L,
                last_accessed_epoch_millis = 42L,
            )
            queries.insertTestDownload(source.id, "/known/download.opus")

            assertEquals(1L, catalog.maintenance.stats().mediaSourceCount)
            assertEquals(1L, catalog.maintenance.stats().playbackSessionCount)
            assertEquals(123L, catalog.maintenance.stats().databaseBytes)
            assertEquals("history", catalog.playbackHistory.playbackHistory(source.id, 10).single().track.id.value)

            kotlinx.coroutines.runBlocking { catalog.maintenance.clearAll() }

            assertEquals(listOf("/known/cache.opus"), deletedCacheFiles)
            assertEquals(listOf("/known/download.opus"), deletedDownloadFiles)
            assertEquals(0L, catalog.maintenance.stats().mediaSourceCount)
            assertTrue(queries.selectAllCachedAudio().executeAsList().isEmpty())
            assertTrue(queries.selectAllDownloadedAudio().executeAsList().isEmpty())
            assertTrue(catalog.playbackHistory.playbackHistory(source.id, 10).isEmpty())
        } finally {
            driver.close()
        }
    }

    @Test
    fun protectsCurrentAndBoundedUpcomingQueueFromAudioCacheEviction() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        NaviampStorageDatabase.Schema.create(driver)
        try {
            val catalog = StorageCoreRepositoryCatalog(
                database = NaviampStorageDatabase(driver),
                driver = driver,
                executor = NaviampStorageExecutor(InlineDispatcher),
                credentialProtector = PassthroughStorageCredentialProtector,
                nowEpochMillis = { 42L },
                databaseLabel = "test.db",
                cachedAudioFileExists = { true },
                downloadedAudioFileExists = { true },
                deleteKnownAudioCacheFile = { true },
                deleteKnownDownloadFile = { true },
                audioFolderAvailable = { true },
            )
            val source = catalog.mediaSources.upsertProviderMediaSource(
                connection = ProviderMediaSourceConnection(
                    displayName = "Server",
                    baseUrl = "https://music.example.test",
                    username = "listener",
                    token = "token",
                    salt = "salt",
                ),
                cacheNamespace = "cache",
                providerId = "navidrome",
            )
            val tracks = (0..14).map { index ->
                Track(
                    id = TrackId("track-$index"),
                    title = "Track $index",
                    artistName = "Artist",
                    albumTitle = null,
                    durationSeconds = null,
                    coverArtId = null,
                    audioInfo = null,
                    replayGain = null,
                )
            }
            catalog.playbackSessions.savePlaybackSession(
                PlaybackSessionSettings.fromTracks(tracks, currentIndex = 2),
                source.id,
            )

            assertEquals((2..12).mapTo(mutableSetOf()) { "track-$it" }, catalog.protectedCachedAudioTrackIds())
        } finally {
            driver.close()
        }
    }
}

private fun NaviampStorageQueries.insertTestDownload(sourceId: String, filePath: String) {
    upsertDownloadedAudio(
        source_id = sourceId,
        remote_track_id = "downloaded",
        quality_key = "transcoded:opus:128",
        file_path = filePath,
        size_bytes = 3L,
        content_type = "audio/ogg",
        title = "Track",
        artist_id = null,
        artist_name = "Artist",
        album_id = null,
        album_title = null,
        album_release_year = null,
        original_release_year = null,
        duration_seconds = null,
        cover_art_id = null,
        audio_codec = "opus",
        audio_bitrate_kbps = 128L,
        audio_content_type = "audio/ogg",
        audio_bit_depth = null,
        audio_sampling_rate_hz = null,
        user_rating = null,
        downloaded_at_epoch_millis = 42L,
        disc_number = null, track_number = null, disc_title = null, disc_cover_art_id = null,
    )
}
