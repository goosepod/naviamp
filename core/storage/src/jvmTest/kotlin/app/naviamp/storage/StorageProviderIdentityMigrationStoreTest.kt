package app.naviamp.storage

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.naviamp.domain.Album
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistCredit
import app.naviamp.domain.ArtistId
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.cache.ProviderMediaSourceConnection
import app.naviamp.domain.cache.ProviderIdentityProbeState
import app.naviamp.domain.library.FavoriteCheckTimes
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.FavoritesAnswer
import app.naviamp.domain.library.LibraryListKind
import app.naviamp.domain.library.LibraryListState
import app.naviamp.domain.playback.PlaybackProfile
import app.naviamp.domain.playback.PlaybackProfileTarget
import app.naviamp.domain.playback.PlaybackProfileTargetType
import app.naviamp.domain.queue.PlaybackQueueGroup
import app.naviamp.domain.settings.PlaybackSessionSettings
import app.naviamp.domain.settings.SavedInternetRadioStation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class StorageProviderIdentityMigrationStoreTest {
    @Test
    fun atomicallyRelinksDurableMediaWithoutDeletingFilesAndInvalidatesReproducibleCaches() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        NaviampStorageDatabase.Schema.create(driver)
        val database = NaviampStorageDatabase(driver)
        val queries = database.naviampStorageQueries
        var deletionAttempted = false
        val catalog = StorageCoreRepositoryCatalog(
            database = database,
            driver = driver,
            executor = NaviampStorageExecutor(InlineDispatcher),
            credentialProtector = PassthroughStorageCredentialProtector,
            nowEpochMillis = { 50L },
            databaseLabel = "test.db",
            cachedAudioFileExists = { true },
            downloadedAudioFileExists = { true },
            deleteKnownAudioCacheFile = { deletionAttempted = true; false },
            deleteKnownDownloadFile = { deletionAttempted = true; false },
            audioFolderAvailable = { true },
        )
        try {
            val source = catalog.mediaSources.upsertProviderMediaSource(
                ProviderMediaSourceConnection("Server", "https://example.test", "user", "token", "salt", "native"),
                cacheNamespace = "navidrome:https://example.test:user:folders=1",
                providerId = "navidrome",
            )
            val oldTrack = "old-track"
            val oldArtist = "old-artist"
            val oldAlbum = "old-album"
            val oldCover = "old-cover"
            val oldDiscCover = "old-disc-cover"
            val oldPlaylist = "old-playlist"
            val migrated = mapOf(
                oldTrack to "new-track",
                oldArtist to "new-artist",
                oldAlbum to "new-album",
                oldCover to "new-cover",
                oldDiscCover to "new-disc-cover",
                oldPlaylist to "new-playlist",
            )
            val transform: (String) -> String = { migrated[it] ?: it }

            catalog.libraryIndex.upsertLibraryArtists(source.id, listOf(Artist(ArtistId(oldArtist), "Artist")))
            catalog.libraryIndex.upsertLibraryAlbums(source.id, listOf(Album(AlbumId(oldAlbum), "Album", "Artist", oldCover, null)))
            queries.upsertCachedAudio(source.id, oldTrack, "original", "/owned/cache.flac", 10L, "audio/flac", 1L, 1L)
            queries.upsertDownloadedAudio(
                source.id, oldTrack, "original", "/owned/download.flac", 20L, "audio/flac", "Track",
                oldArtist, "Artist", oldAlbum, "Album", null, null, 120L, oldCover, "flac", null, "audio/flac",
                null, null, null, 1L, null, null, null, oldDiscCover,
            )
            queries.insertKeepDownloadedPolicy(Keep_downloaded_collection(source.id, "playlist", oldPlaylist, "Playlist", 0L, 1L, "FullCatalog"))
            queries.insertKeepDownloadedCollectionTrack(source.id, "playlist", oldPlaylist, oldTrack)
            queries.insertManagedKeepDownloadedTrack(source.id, oldTrack)
            queries.upsertCachedAudioWaveform(source.id, oldTrack, "original", "/owned/cache.flac", 1L, "[0.5]", 3L, 1L, 1L)
            queries.upsertCachedLyrics(source.id, oldTrack, "provider", 0L, "[]", null, null, null, 0L, 2L, 1L, 1L)
            queries.upsertCachedOnlineLyrics(
                source.id, oldTrack, "lrclib", "Lrclib", 0L, "[]", null, null, null, 0L, 2L, 1L, 1L,
            )
            queries.upsertTrackLyricsOffset(source.id, oldTrack, 50L, 1L)
            queries.upsertCachedSidecarStatus(source.id, oldTrack, "original", "lyrics", "ready", 1L, null, 1L)
            val track = Track(
                id = TrackId(oldTrack), title = "Track", artistId = ArtistId(oldArtist), artistName = "Artist",
                albumId = AlbumId(oldAlbum), albumTitle = "Album", durationSeconds = 120,
                coverArtId = oldCover, audioInfo = null, replayGain = null,
                discCoverArtId = oldDiscCover,
                artistCredits = listOf(ArtistCredit(ArtistId(oldArtist), "Artist")),
            )
            val albumTarget = PlaybackProfileTarget(PlaybackProfileTargetType.Album, oldAlbum)
            val queueGroup = PlaybackQueueGroup(
                id = "Album:$oldAlbum:after:0",
                target = albumTarget,
                label = "Album",
                startIndex = 0,
                endIndexExclusive = 1,
                profile = PlaybackProfile(),
            )
            runBlocking {
                catalog.playbackSessions.savePlaybackSession(
                    PlaybackSessionSettings.fromTracks(listOf(track), 0, queueGroups = listOf(queueGroup))?.copy(
                        internetRadioStation = SavedInternetRadioStation(
                            id = oldPlaylist,
                            name = "Station",
                            streamUrl = "https://radio.example/stream",
                            sourceId = source.id,
                        ),
                    ),
                    source.id,
                )
                catalog.libraryIndex.recordArtistRadioPlayed(source.id, Artist(ArtistId(oldArtist), "Artist"), "2026-01-02T00:00:00Z")
            }
            queries.upsertPlaybackProfile(source.id, "Album", oldAlbum, "Gapless", null, "Album", 2L)
            driver.saveAlbumCatalog(source.id, "all", "[{\"id\":\"$oldAlbum\"}]", 2L)
            queries.upsertPlaybackHistory(
                source.id, oldTrack, "Track", oldArtist, "Artist", oldAlbum, "Album", null, null, 120L, oldCover,
                "flac", null, "audio/flac", null, null, null, null, 1L, null, null, null, oldDiscCover,
            )
            queries.insertPendingProviderAction(source.id, "favorite-track", oldTrack, 1L, null, 1L)
            val namespace = source.cacheNamespace
            queries.upsertResponse("$namespace:playlists-v2:50", namespace, "playlists-v2", "50", "[{\"id\":\"$oldPlaylist\"}]", 1L, 1L)
            queries.upsertResponse("$namespace:playlistTracks:$oldPlaylist", namespace, "playlistTracks", oldPlaylist, "[]", 1L, 1L)
            queries.upsertResponse("legacy", "navidrome", "track", oldTrack, "{}", 1L, 1L)
            val otherNamespaces = listOf(
                "navidrome:https://example.test:other-user:folders=1",
                "navidrome:https://example.test:user:folders=2",
                "navidrome:https://other.test:user:folders=1",
                "jellyfin:https://example.test:user",
            )
            otherNamespaces.forEach { other ->
                queries.upsertResponse("$other:playlists-v2:50", other, "playlists-v2", "50", "[]", 1L, 1L)
            }
            queries.upsertImage("https://example.test/art/$oldCover", byteArrayOf(1), 1L, 1L, 1L)

            val probeState = ProviderIdentityProbeState(1L, "0.63.2 (old-build)")
            catalog.mediaSources.recordProviderIdentityProbeState(source.id, probeState)
            assertEquals(probeState, catalog.mediaSources.providerIdentityProbeState(source.id))
            queries.markProviderIdentityVersion(2L, source.id)

            catalog.mediaSources.markLibrarySyncCompleted(source.id)

            val result = catalog.mediaSources.migrateProviderIdentities(source.id, "navidrome", 3L, transform)

            assertTrue(result.migrated)
            assertTrue(result.transformedReferences > 0)
            assertFalse(deletionAttempted, "identity migration must never invoke native file deletion")
            assertTrue(queries.selectLibraryArtistIds(source.id).executeAsList().isEmpty())
            assertEquals("/owned/cache.flac", queries.selectAnyCachedAudio(source.id, "new-track").executeAsOne().file_path)
            val download = queries.selectDownloadedAudioFilesForTrack(source.id, "new-track").executeAsOne()
            assertEquals("/owned/download.flac", download.file_path)
            assertEquals("new-artist", download.artist_id)
            assertEquals("new-album", download.album_id)
            assertEquals("new-cover", download.cover_art_id)
            assertEquals("new-disc-cover", download.disc_cover_art_id)
            assertEquals(listOf("new-track"), queries.selectKeepDownloadedTrackIds(source.id, "playlist", "new-playlist").executeAsList())
            assertEquals(listOf("new-track"), queries.selectManagedKeepDownloadedTrackIds(source.id).executeAsList())
            val playbackSession = runBlocking { catalog.playbackSessions.loadPlaybackSession(source.id) }
            assertEquals("new-track", playbackSession?.tracks?.single()?.id)
            assertEquals("new-artist", playbackSession?.tracks?.single()?.artistId)
            assertEquals("new-disc-cover", playbackSession?.tracks?.single()?.discCoverArtId)
            assertEquals("new-album", playbackSession?.queueGroups?.single()?.target?.id)
            assertEquals("Album:new-album:after:0", playbackSession?.queueGroups?.single()?.id)
            assertEquals("new-playlist", playbackSession?.internetRadioStation?.id)
            assertEquals(
                mapOf(ArtistId("new-artist") to "2026-01-02T00:00:00Z"),
                runBlocking { catalog.libraryIndex.favoriteArtistRadioLastPlayed(source.id) },
            )
            assertEquals("Gapless", queries.selectPlaybackProfile(source.id, "Album", "new-album").executeAsOne().transition_mode)
            assertNull(queries.selectAlbumCatalogSnapshotPart("1", "10", source.id, "all").executeAsOneOrNull())
            assertEquals("new-track", queries.selectPlaybackHistory(source.id, 1L).executeAsOne().remote_track_id)
            assertEquals("new-disc-cover", queries.selectPlaybackHistory(source.id, 1L).executeAsOne().disc_cover_art_id)
            assertEquals("new-track", queries.selectPendingProviderActions(source.id).executeAsOne().entity_id)
            assertNull(queries.selectResponsePart("1", "10", "$namespace:playlists-v2:50").executeAsOneOrNull())
            assertNull(queries.selectResponsePart("1", "10", "$namespace:playlistTracks:$oldPlaylist").executeAsOneOrNull())
            assertNull(queries.selectResponsePart("1", "10", "legacy").executeAsOneOrNull())
            otherNamespaces.forEach { other ->
                assertEquals("[]", queries.selectResponsePart("1", "10", "$other:playlists-v2:50").executeAsOne().payload_part)
            }
            assertEquals(otherNamespaces.size.toLong(), queries.responseCacheCount().executeAsOne())
            assertEquals(3L, catalog.mediaSources.providerIdentityVersion(source.id))
            assertEquals(0L, queries.imageCacheCount().executeAsOne())
            assertNull(catalog.mediaSources.mediaSource(source.id)?.lastSyncCompletedAtEpochMillis)
            assertNull(catalog.mediaSources.providerIdentityProbeState(source.id))

            queries.upsertResponse("$namespace:playlists-v2:50", namespace, "playlists-v2", "50", "[]", 2L, 2L)
            assertFalse(catalog.mediaSources.migrateProviderIdentities(source.id, "navidrome", 3L, transform).migrated)
            assertEquals("[]", queries.selectResponsePart("1", "10", "$namespace:playlists-v2:50").executeAsOne().payload_part)
        } finally {
            driver.close()
        }
    }

    @Test
    fun migrationCollapsesAnAlreadyRedownloadedCanonicalDuplicateWithoutDeletingEitherFile() {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        NaviampStorageDatabase.Schema.create(driver)
        val database = NaviampStorageDatabase(driver)
        var deletionAttempted = false
        val catalog = StorageCoreRepositoryCatalog(
            database = database,
            driver = driver,
            executor = NaviampStorageExecutor(InlineDispatcher),
            credentialProtector = PassthroughStorageCredentialProtector,
            nowEpochMillis = { 50L },
            databaseLabel = "test.db",
            cachedAudioFileExists = { true },
            downloadedAudioFileExists = { true },
            deleteKnownAudioCacheFile = { deletionAttempted = true; false },
            deleteKnownDownloadFile = { deletionAttempted = true; false },
            audioFolderAvailable = { true },
        )
        try {
            val source = catalog.mediaSources.upsertProviderMediaSource(
                ProviderMediaSourceConnection("Server", "https://example.test", "user", "token", "salt", null),
                cacheNamespace = "navidrome:test",
                providerId = "navidrome",
            )
            val queries = database.naviampStorageQueries
            fun download(id: String, path: String, cover: String, downloadedAt: Long) {
                queries.upsertDownloadedAudio(
                    source.id, id, "transcoded:opus:128", path, 20L, "audio/ogg", "Track",
                    null, "Artist", null, "Album", null, null, 120L, cover, "opus", 128L, "audio/ogg",
                    null, null, null, downloadedAt, null, null, null, null,
                )
            }
            download("old-track", "/owned/old.ogg", "old-cover", 1L)
            download("new-track", "/owned/redownloaded.ogg", "new-cover", 2L)

            catalog.mediaSources.migrateProviderIdentities(source.id, "navidrome", 1L) { value ->
                when (value) {
                    "old-track" -> "new-track"
                    "old-cover" -> "new-cover"
                    else -> value
                }
            }

            val downloads = queries.selectDownloadedAudio(source.id).executeAsList()
            assertEquals(1, downloads.size)
            assertEquals("new-track", downloads.single().remote_track_id)
            assertEquals("new-cover", downloads.single().cover_art_id)
            assertEquals("/owned/redownloaded.ogg", downloads.single().file_path)
            assertEquals(2L, downloads.single().downloaded_at_epoch_millis)
            assertFalse(deletionAttempted, "collision repair must retain physical files when migration cannot delete safely")
        } finally {
            driver.close()
        }
    }

    @Test
    fun heartsGetTheNewIdsAndTheSavedListsAreFetchedAgain() = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
        NaviampStorageDatabase.Schema.create(driver)
        val database = NaviampStorageDatabase(driver)
        val queries = database.naviampStorageQueries
        val catalog = StorageCoreRepositoryCatalog(
            database, driver, NaviampStorageExecutor(InlineDispatcher), PassthroughStorageCredentialProtector,
            { 50L }, "test.db", cachedAudioFileExists = { true }, downloadedAudioFileExists = { true },
            deleteKnownAudioCacheFile = { true }, deleteKnownDownloadFile = { true }, audioFolderAvailable = { true },
        )
        val (server, other) = listOf("one", "two").map { name ->
            catalog.mediaSources.upsertProviderMediaSource(
                ProviderMediaSourceConnection("Server", "https://$name.example.test", "user", "token", "salt", null),
                cacheNamespace = name,
                providerId = "navidrome",
            ).id
        }
        fun heart(sourceId: String, kind: FavoriteKind, id: String, day: Int, verifiedAt: Long?) =
            Favorite_item(sourceId, kind.stored, id, "2026-01-0${day}T00:00:00Z", "folders", verifiedAt)
        val unchanged = listOf(heart(other, FavoriteKind.Album, "old", 1, 1), heart(server, FavoriteKind.Album, "same", 2, null))
        val before = unchanged + FavoriteKind.entries.map { heart(server, it, "old", 3, 7) } + listOf(
            // Both become "merged"; the one that the server confirmed last stays.
            heart(server, FavoriteKind.Album, "old-a", 4, 9),
            heart(server, FavoriteKind.Album, "old-b", 5, null),
            // The new ID has a heart already, confirmed later.
            heart(server, FavoriteKind.Track, "old-c", 6, 8),
            heart(server, FavoriteKind.Track, "merged", 7, 10),
        )
        before.forEach(queries::insertFavoriteItem)
        runBlocking {
            listOf(server, other).forEach {
                catalog.favorites.saveCheck(it, "never used", FavoritesAnswer(emptyList(), emptyList(), emptyList(), failure = null), 40)
            }
        }
        val scopes = runBlocking {
            listOf(server, other).flatMap { id -> LibraryListKind.entries.map { catalog.libraryLists.selectedScope(id, it)!! } }
        }

        runBlocking {
            scopes.forEach { scope ->
                catalog.libraryLists.beginRefresh(scope)
                when (scope.kind) {
                    LibraryListKind.Albums -> catalog.libraryLists.saveAlbums(scope, listOf(Album(AlbumId("old"), "Album", "Artist", null, null)))
                    LibraryListKind.Artists -> catalog.libraryLists.saveArtists(scope, listOf(Artist(ArtistId("old"), "Artist")))
                }
                catalog.libraryLists.finishRefresh(scope, setOf("old"), LibraryListState(1, 40, "scan"))
            }

            catalog.mediaSources.migrateProviderIdentities(server, "navidrome", 1L) {
                when (it) {
                    "old" -> "new"
                    "old-a", "old-b", "old-c" -> "merged"
                    else -> it
                }
            }

            assertEquals(
                scopes.map { scope -> LibraryListState(1, 40, "scan").takeIf { scope.sourceId == other } },
                scopes.map { catalog.libraryLists.state(it) },
            )
            assertEquals(0L, catalog.libraryIndex.libraryIndexStats(server).albumCount)
            // So the next check is due at once.
            assertEquals(null, catalog.favorites.checkTimes(server, "never used"))
            assertEquals(FavoriteCheckTimes(40, 40), catalog.favorites.checkTimes(other, "never used"))
        }

        val expected = unchanged + FavoriteKind.entries.map { heart(server, it, "new", 3, 7) } +
            heart(server, FavoriteKind.Album, "merged", 4, 9) + heart(server, FavoriteKind.Track, "merged", 7, 10)
        assertEquals(
            expected.toSet(),
            listOf(server, other).flatMap { queries.selectFavoriteItemsForIdentityMigration(it).executeAsList() }.toSet(),
        )
    }
}
