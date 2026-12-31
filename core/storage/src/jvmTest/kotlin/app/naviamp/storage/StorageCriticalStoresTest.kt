package app.naviamp.storage

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.naviamp.domain.Album
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistCredit
import app.naviamp.domain.ArtistId
import app.naviamp.domain.AudioInfo
import app.naviamp.domain.StreamQuality
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.cache.ProviderMediaSourceConnection
import app.naviamp.domain.radio.RadioArtistRunMode
import app.naviamp.domain.radio.RadioArtistSpread
import app.naviamp.domain.radio.RadioDjPreset
import app.naviamp.domain.radio.RadioFamiliarity
import app.naviamp.domain.radio.RadioTuningSettings
import app.naviamp.domain.waveform.AudioWaveform
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import app.naviamp.domain.isOriginalFileLength
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StorageCriticalStoresTest {
    @Test
    fun theLibraryIndexKeepsTheOriginalFileSize() = withStorage { fixture ->
        val track = testTrack("sized", "Sized").let { it.copy(audioInfo = it.audioInfo?.copy(sizeBytes = 7_577_186)) }
        fixture.library.upsertLibraryTracks(fixture.sourceId, listOf(track))
        val stored = fixture.library.libraryTracksForAlbum(fixture.sourceId, AlbumId("album"), 100).single()
        assertEquals(7_577_186L, stored.audioInfo?.sizeBytes)
        assertTrue(stored.isOriginalFileLength(7_577_186L))
        assertFalse(stored.isOriginalFileLength(4_924_801L))
    }

    @Test
    fun libraryAndHistoryPreserveDiscMetadata() = withStorage { fixture ->
        val track = testTrack("disc-two", "Bonus").copy(discNumber = 2, trackNumber = 3, discTitle = "Bonus disc", discCoverArtId = "disc-cover")
        fixture.library.upsertLibraryTracks(fixture.sourceId, listOf(track))
        val stored = fixture.library.libraryTracksForAlbum(fixture.sourceId, AlbumId("album"), 100).single()
        assertEquals(2, stored.discNumber)
        assertEquals(3, stored.trackNumber)
        assertEquals("Bonus disc", stored.discTitle)
        assertEquals("disc-cover", stored.discCoverArtId)
        val history = StoragePlaybackHistoryStore(fixture.queries)
        history.recordPlaybackHistory(fixture.sourceId, track, 42L)
        assertEquals(2, history.playbackHistory(fixture.sourceId, 10).single().track.discNumber)
        assertEquals(3, history.playbackHistory(fixture.sourceId, 10).single().track.trackNumber)
        assertEquals("Bonus disc", history.playbackHistory(fixture.sourceId, 10).single().track.discTitle)
        assertEquals("disc-cover", history.playbackHistory(fixture.sourceId, 10).single().track.discCoverArtId)
    }

    @Test
    fun albumCatalogSurvivesClosingAndReopeningTheDatabase() {
        val file = java.nio.file.Files.createTempFile("naviamp-album-index", ".db")
        val scope = app.naviamp.domain.library.AlbumCatalogScope("source", "catalog")
        val payload = "[]"
        try {
            JdbcSqliteDriver("jdbc:sqlite:$file").use { driver ->
                val db = initializeNaviampStorageDatabase(driver)
                val sources = StorageMediaSourceStore(db.naviampStorageQueries, nowMillis = { 1L })
                val saved = sources.upsertProviderMediaSource(
                    ProviderMediaSourceConnection("Server", "https://example.test", "user", "token", "salt"),
                    cacheNamespace = "cache", providerId = "navidrome",
                )
                db.naviampStorageQueries.replaceAlbumCatalogSnapshot(saved.id, scope.catalogKey, payload, 123L)
            }
            JdbcSqliteDriver("jdbc:sqlite:$file").use { driver ->
                val db = initializeNaviampStorageDatabase(driver)
                val sources = StorageMediaSourceStore(db.naviampStorageQueries, nowMillis = { 1L })
                val saved = sources.latestMediaSource()!!
                val index = StorageLibraryIndexStore(db.naviampStorageQueries, sources, { 2L }).albumCatalog
                assertEquals(123L, index.readAlbumCatalog(scope.copy(sourceId = saved.id))?.refreshedAtEpochMillis)
                assertEquals(emptyList(), index.readAlbumCatalog(scope.copy(sourceId = saved.id))?.albums)
            }
        } finally {
            java.nio.file.Files.deleteIfExists(file)
        }
    }

    @Test
    fun completeAlbumCatalogSurvivesStoreRecreationAndClearsWithItsLibrary() = withStorage { fixture ->
        val scope = app.naviamp.domain.library.AlbumCatalogScope(fixture.sourceId, "selected-library")
        val album = Album(AlbumId("one"), "G I R L", "Artist", "cover", "2026-01-01", 2020,
            favoritedAtIso8601 = "2026-09-05", artistCredits = listOf(ArtistCredit(ArtistId("artist"), "Artist")))
        val snapshot = app.naviamp.domain.library.AlbumCatalogSnapshot(listOf(album), 1000L)
        fixture.library.albumCatalog.replaceAlbumCatalog(scope, snapshot)
        val reopened = StorageLibraryIndexStore(fixture.queries, StorageMediaSourceStore(fixture.queries, nowMillis = { 1L }), { 2L })
        assertEquals(snapshot, reopened.albumCatalog.readAlbumCatalog(scope))
        assertNull(reopened.albumCatalog.readAlbumCatalog(scope.copy(catalogKey = "other")))
        reopened.albumCatalog.replaceAlbumCatalog(scope, snapshot.copy(albums = emptyList()))
        assertEquals(emptyList(), reopened.albumCatalog.readAlbumCatalog(scope)?.albums)
        reopened.clearLibraryData(fixture.sourceId)
        assertNull(reopened.albumCatalog.readAlbumCatalog(scope))
    }

    @Test
    fun anAlbumCatalogOfAnySizeIsReadBackUnchanged() = withStorage { fixture ->
        val scope = app.naviamp.domain.library.AlbumCatalogScope(fixture.sourceId, "large")
        val albums = (0 until 12_000).map { Album(AlbumId("album-$it"), "Título 🎵 $it", "Artist ${it % 700}", "cover-$it", null) }
        val snapshot = app.naviamp.domain.library.AlbumCatalogSnapshot(albums, 1000L)
        fixture.library.albumCatalog.replaceAlbumCatalog(scope, snapshot)
        assertEquals(snapshot, fixture.library.albumCatalog.readAlbumCatalog(scope))
    }

    @Test
    fun storedResponsesAndImagesOfAnySizeAreReadBackUnchanged() = withStorage { fixture ->
        val responses = StorageProviderResponseStore(fixture.queries)
        val images = StorageObjectByteStore(fixture.queries, { 1L }, Long.MAX_VALUE, NaviampStorageExecutor(InlineDispatcher))
        val part = StoredPartLength.toInt()
        listOf(0, 1, part - 1, part, part + 1, part * 2, part * 9 + 5).forEach { length ->
            listOf("a", "é", "🎵").forEach { character ->
                val payload = character.repeat(length)
                responses.upsertResponse("key", "provider", "tracks", "id", payload, 7L, 8L)
                val stored = responses.cachedResponse("key")
                assertTrue(payload == stored?.payload, "$length of $character")
                assertEquals(7L, stored?.createdAtEpochMillis)
                assertTrue(mapOf("key" to payload) == responses.responsePayloads("provider", "tracks"))
            }
            val bytes = ByteArray(length) { it.toByte() }
            runBlocking { images.writeObjectBytes("image", bytes) }
            val stored = runBlocking { images.objectBytes("image") }
            if (length == 0) assertNull(stored) else assertTrue(bytes.contentEquals(stored), "$length bytes")
        }
        assertNull(responses.cachedResponse("missing"))
        assertNull(runBlocking { images.objectBytes("missing") })
    }

    @Test
    fun aCoverIsSavedEvenWhenItsCallerWasCancelled() = withStorage { fixture ->
        val images = StorageObjectByteStore(fixture.queries, { 1L }, Long.MAX_VALUE, NaviampStorageExecutor(InlineDispatcher))
        var callerContinued = false
        runBlocking {
            launch {
                cancel()
                images.writeObjectBytes("cover", byteArrayOf(1, 2))
                callerContinued = true
            }
        }
        assertEquals(listOf("cover"), fixture.queries.selectImageKeys().executeAsList())
        assertFalse(callerContinued)
    }

    @Test
    fun partialFavoriteSnapshotsDoNotDeactivateUnreturnedArtists() = withStorage { fixture ->
        val first = Artist(ArtistId("first"), "First")
        val second = Artist(ArtistId("second"), "Second")
        fixture.library.reconcileFavoriteArtists(fixture.sourceId, listOf(first, second), "2026-01-01T00:00:00Z")
        fixture.library.reconcileFavoriteArtists(fixture.sourceId, listOf(first), "2026-02-01T00:00:00Z", complete = false)
        assertEquals(2, fixture.library.locallyKnownFavoriteArtists(fixture.sourceId).size)
    }

    @Test
    fun appearanceLimitDoesNotCountPrimaryTracks() = withStorage { fixture ->
        val primary = AlbumId("primary")
        val artist = ArtistId("guest")
        val tracks = (0 until 501).map {
            testTrack("primary-$it", "A $it", artistId = artist, albumId = primary)
        } + testTrack("guest", "Z guest", artistId = artist, albumId = null)
        fixture.library.upsertLibraryTracks(fixture.sourceId, tracks)
        assertEquals(listOf("guest"), fixture.library.artistDiscographyAppearances(
            fixture.sourceId, artist, setOf(primary), limit = 1,
        ).tracks.map { it.id.value })
    }

    @Test
    fun favoriteArtistActivityIsSourceScopedStableAndRadioAware() = withStorage { fixture ->
        val favorite = Artist(ArtistId("favorite"), "Favorite")
        val timestamped = Artist(ArtistId("timestamped"), "Timestamped", "2026-01-01T00:00:00Z")

        val first = fixture.library.reconcileFavoriteArtists(
            fixture.sourceId,
            listOf(favorite, timestamped),
            observedAtIso8601 = "2026-02-01T00:00:00Z",
        )
        assertEquals("2026-02-01T00:00:00Z", first.first().favoritedAtIso8601)
        assertEquals("2026-01-01T00:00:00Z", first.last().favoritedAtIso8601)

        fixture.library.recordArtistRadioPlayed(
            fixture.sourceId,
            favorite,
            "2026-03-01T00:00:00Z",
        )
        fixture.library.reconcileFavoriteArtists(
            fixture.sourceId,
            listOf(favorite),
            observedAtIso8601 = "2026-04-01T00:00:00Z",
        )

        assertEquals(
            "2026-02-01T00:00:00Z",
            fixture.library.locallyKnownFavoriteArtists(fixture.sourceId).single().favoritedAtIso8601,
        )
        assertEquals(
            "2026-03-01T00:00:00Z",
            fixture.library.favoriteArtistRadioLastPlayed(fixture.sourceId)[favorite.id],
        )
        assertTrue(
            fixture.library.recordTrackArtistRadioPlayedIfFavorite(
                fixture.sourceId,
                favorite.id,
                favorite.name,
                "2026-05-01T00:00:00Z",
            ),
        )
        assertEquals(
            "2026-05-01T00:00:00Z",
            fixture.library.favoriteArtistRadioLastPlayed(fixture.sourceId)[favorite.id],
        )
        assertEquals(
            false,
            fixture.library.recordTrackArtistRadioPlayedIfFavorite(
                fixture.sourceId,
                timestamped.id,
                timestamped.name,
                "2026-06-01T00:00:00Z",
            ),
        )
    }

    @Test
    fun libraryIndexRoundTripsSearchesAndClearsPortableMetadata() = withStorage { fixture ->
        val store = fixture.library
        val artist = Artist(ArtistId("artist"), "Björk")
        val album = Album(
            AlbumId("album"), "Debut", "Björk", "cover", null,
            releaseYear = 2002,
            originalReleaseYear = 1993,
        )
        val track = testTrack(
            id = "track",
            title = "Human Behaviour",
            artistId = artist.id,
            albumId = album.id,
            genres = listOf("Electronic", "Alternative"),
            playCount = 9,
            lastPlayedAt = "2026-08-12T10:00:00Z",
            albumReleaseYear = 2002,
            originalReleaseYear = 1993,
        )

        store.upsertLibraryArtists(fixture.sourceId, listOf(artist))
        store.upsertLibraryAlbums(fixture.sourceId, listOf(album))
        store.upsertLibraryTracks(fixture.sourceId, listOf(track))

        assertEquals(track, store.librarySnapshot(fixture.sourceId, 10, 0).tracks.single())
        assertEquals(album, store.librarySnapshot(fixture.sourceId, 10, 0).albums.single())
        assertEquals("track", store.searchLibrary(fixture.sourceId, "behav", 10, 0).tracks.single().id.value)
        assertTrue(store.recentlyPlayedLibraryTracks(fixture.sourceId, 10).isEmpty(),
            "Catalog last-played metadata is not an actual local listening event")
        store.recordLibraryTrackPlayed(fixture.sourceId, track, 100L)
        assertEquals("track", store.recentlyPlayedLibraryTracks(fixture.sourceId, 10).single().id.value)
        assertEquals(listOf(1993), store.libraryAlbumYears(fixture.sourceId).map { it.year })
        assertEquals(1L, store.libraryIndexStats(fixture.sourceId).trackCount)

        store.clearLibraryData(fixture.sourceId)
        assertEquals(0L, store.libraryIndexStats(fixture.sourceId).trackCount)
    }

    @Test
    fun libraryAlbumYearsUseEarliestAvailableYear() = withStorage { fixture ->
        fixture.library.upsertLibraryAlbums(
            fixture.sourceId,
            listOf(
                Album(AlbumId("reissue"), "Reissue", "Artist", null, null, 2002, 1993),
                Album(AlbumId("single-date"), "Single Date", "Artist", null, null, 1980),
                Album(AlbumId("reversed"), "Reversed", "Artist", null, null, 1975, 2010),
            ),
        )

        assertEquals(listOf(1993, 1980, 1975), fixture.library.libraryAlbumYears(fixture.sourceId).map { it.year })
    }

    @Test
    fun artistDiscographyCreditIndexFindsStableIdAppearancesAndRemovesStaleCredits() = withStorage { fixture ->
        val primaryAlbum = Album(AlbumId("primary"), "Primary", "Guest Artist", null, null)
        val appearanceAlbum = Album(AlbumId("appearance"), "Compilation", "Various Artists", null, null)
        fixture.library.upsertLibraryAlbums(fixture.sourceId, listOf(primaryAlbum, appearanceAlbum))
        val guest = ArtistCredit(ArtistId("guest"), "Guest Artist")
        val primaryTrack = testTrack("primary-track", "Primary Track", albumId = primaryAlbum.id)
            .copy(artistCredits = listOf(guest))
        val appearanceTrack = testTrack("appearance-track", "Guest Verse", albumId = appearanceAlbum.id)
            .copy(artistCredits = listOf(ArtistCredit(ArtistId("host"), "Host"), guest))
        fixture.library.upsertLibraryTracks(fixture.sourceId, listOf(primaryTrack, appearanceTrack))

        val appearances = fixture.library.artistDiscographyAppearances(
            fixture.sourceId,
            guest.id!!,
            setOf(primaryAlbum.id),
        )

        assertEquals(listOf("appearance"), appearances.albums.map { it.id.value })
        assertEquals(listOf("appearance-track"), appearances.tracks.map { it.id.value })

        fixture.library.upsertLibraryTracks(
            fixture.sourceId,
            listOf(appearanceTrack.copy(artistCredits = listOf(ArtistCredit(ArtistId("host"), "Host")))),
        )
        assertTrue(
            fixture.library.artistDiscographyAppearances(
                fixture.sourceId,
                guest.id!!,
                setOf(primaryAlbum.id),
            ).tracks.isEmpty(),
        )
    }

    @Test
    fun playbackHistoryPreservesMetadataOrderingAndDuplicatePlays() = withStorage { fixture ->
        val history = StoragePlaybackHistoryStore(fixture.queries)
        val track = testTrack(
            id = "history",
            title = "History",
            playCount = null,
            lastPlayedAt = null,
            albumReleaseYear = 2002,
            originalReleaseYear = 1993,
        )

        history.recordPlaybackHistory(fixture.sourceId, track, 100L)
        history.recordPlaybackHistory(fixture.sourceId, track.copy(title = "History Again"), 200L)

        history.recordPlaybackHistory(fixture.sourceId, track.copy(id = app.naviamp.domain.TrackId("newest")), 300L)
        // Import/write completion order must not override the actual play timestamp.
        history.recordPlaybackHistory(fixture.sourceId, track.copy(title = "Earlier"), 50L)
        assertEquals(listOf("newest", "history"), history.recentlyPlayedTracks(fixture.sourceId, 10).map { it.id.value })
        assertEquals("History Again", history.recentlyPlayedTracks(fixture.sourceId, 10).last().title)
        assertEquals(listOf("newest"), history.recentlyPlayedTracks(fixture.sourceId, 1).map { it.id.value })
        assertTrue(history.recentlyPlayedTracks("another-source", 10).isEmpty())

        val rows = history.playbackHistory(fixture.sourceId, 10).filter { it.track.id == track.id && it.playedAtEpochMillis >= 100L }
        assertEquals(listOf(200L, 100L), rows.map { it.playedAtEpochMillis })
        assertEquals("History Again", rows.first().track.title)
        assertEquals("flac", rows.first().track.audioInfo?.codec)
        assertEquals(2002, rows.first().track.albumReleaseYear)
        assertEquals(1993, rows.first().track.originalReleaseYear)

        history.clear()
        assertTrue(history.playbackHistory(fixture.sourceId, 10).isEmpty())
    }

    @Test
    fun waveformCacheHonorsBucketCountTouchesAndEvictsOldestRows() = runBlocking {
        withStorage { fixture ->
            var now = 10L
            val store = StorageAudioWaveformStore(
                fixture.queries,
                Json,
                nowMillis = { now++ },
                maxAudioWaveformCacheBytes = 10L,
                executor = NaviampStorageExecutor(InlineDispatcher),
            )
            val first = AudioWaveform(listOf(0.1f, 0.2f))
            val second = AudioWaveform(listOf(0.3f, 0.4f))

            store.storeAudioWaveform(fixture.sourceId, TrackId("one"), StreamQuality.Original, null, first)
            assertNull(store.cachedAudioWaveform(fixture.sourceId, TrackId("one"), StreamQuality.Original, 3))
            assertEquals(first, store.cachedAudioWaveform(fixture.sourceId, TrackId("one"), StreamQuality.Original, 2))

            store.storeAudioWaveform(fixture.sourceId, TrackId("two"), StreamQuality.Original, null, second)
            assertNull(store.cachedAudioWaveform(fixture.sourceId, TrackId("one"), StreamQuality.Original, 2))
            assertEquals(second, store.cachedAudioWaveform(fixture.sourceId, TrackId("two"), StreamQuality.Original, 2))
            assertEquals(1L, fixture.queries.audioWaveformCacheCount().executeAsOne())
            assertTrue(fixture.queries.audioWaveformCacheSize().executeAsOne() <= 10L)
        }
    }

    @Test
    fun lyricsOffsetsResponsesSidecarsAndPendingActionsRoundTrip() = withStorage { fixture ->
        val lyrics = StorageLyricsSidecarStore(fixture.queries)
        val offsets = StorageLyricsOffsetStore(fixture.queries) { 50L }
        val responses = StorageProviderResponseStore(fixture.queries)
        val sidecars = StorageSidecarStatusStore(fixture.queries)
        val pending = StoragePendingProviderActionStore(fixture.queries, { 60L }, StorageFavoriteChangeTimes { 60L })

        lyrics.upsertCachedLyrics(
            fixture.sourceId, "track", "Embedded", true, "[]", "Artist", "Title", "en",
            125L, 2L, 1L, 1L,
        )
        lyrics.upsertCachedOnlineLyrics(
            fixture.sourceId, "track", "lrclib", "Lrclib", false, "[]", null, null, null,
            0L, 2L, 1L, 1L,
        )
        offsets.saveLyricsOffsetMillis(fixture.sourceId, TrackId("track"), 375)
        responses.upsertResponse("key", "navidrome", "album", "one", "{}", 1L, 1L)
        sidecars.upsertSidecarStatus(fixture.sourceId, "track", "original", "lyrics", "failed", 2L, "error", 3L)
        pending.enqueuePendingProviderAction(fixture.sourceId, "favorite", "track", true, null, true)

        assertEquals(125L, lyrics.cachedLyrics(fixture.sourceId, "track")?.offsetMillis)
        assertEquals("Lrclib", lyrics.cachedOnlineLyrics(fixture.sourceId, "track", "lrclib")?.lyricSource)
        assertEquals(375, offsets.lyricsOffsetMillis(fixture.sourceId, TrackId("track")))
        assertEquals("{}", responses.cachedResponse("key")?.payload)
        responses.upsertResponse("other-type", "navidrome", "artist", "one", "{}", 1L, 1L)
        responses.upsertResponse("other-provider", "jellyfin", "album", "one", "{}", 1L, 1L)
        assertEquals(mapOf("key" to "{}"), responses.responsePayloads("navidrome", "album"))
        responses.updateResponsePayload("key", "[]")
        assertEquals(app.naviamp.domain.cache.CachedProviderResponse("[]", 1L), responses.cachedResponse("key"))
        assertEquals("{}", responses.cachedResponse("other-provider")?.payload)
        assertEquals(
            "failed",
            fixture.queries.selectCachedSidecarStatus(fixture.sourceId, "track", "original").executeAsOne().status,
        )

        val action = pending.pendingProviderActions(fixture.sourceId, 10).single()
        pending.markPendingProviderActionFailed(action.id, "offline")
        val failed = pending.pendingProviderActions(fixture.sourceId, 10).single()
        assertEquals(1L, failed.attemptCount)
        assertEquals("offline", failed.lastError)
    }

    @Test
    fun storageStatsExposePendingListenCountSeparately() = withStorage { fixture ->
        val pending = StoragePendingProviderActionStore(fixture.queries, { 60L }, StorageFavoriteChangeTimes { 60L })
        pending.enqueuePendingProviderAction(fixture.sourceId, "submit_listen", "track", longValue = 1_234L)
        pending.enqueuePendingProviderAction(fixture.sourceId, "favorite", "track", boolValue = true)

        val stats = StorageMaintenanceStore(fixture.queries) { 60L }.stats(databaseLabel = "test")

        assertEquals(2L, stats.pendingProviderActionCount)
        assertEquals(1L, stats.pendingListenCount)
    }

    @Test
    fun radioDjPresetsNormalizePreserveOrderAndDelete() = withStorage { fixture ->
        val store = StorageRadioDjPresetStore(fixture.queries) { 100L }
        val broad = RadioDjPreset(
            id = "broad",
            name = " Broad ",
            tuning = RadioTuningSettings(
                familiarity = RadioFamiliarity.DeepCuts,
                artistSpread = RadioArtistSpread.Broad,
                sameDecadeOnly = true,
                artistRunMode = RadioArtistRunMode.ArtistBlocks,
                sameArtistRunLength = 99,
                otherArtistRunLength = -1,
            ),
        )
        store.replaceRadioDjPresets(listOf(broad, RadioDjPreset("balanced", "Balanced")))

        val stored = store.radioDjPresets()
        assertEquals(listOf("broad", "balanced"), stored.map { it.id })
        assertEquals("Broad", stored.first().name)
        assertTrue(stored.first().tuning.sameArtistRunLength < 99)
        assertTrue(stored.first().tuning.otherArtistRunLength > -1)

        store.deleteRadioDjPreset("broad")
        assertEquals(listOf("balanced"), store.radioDjPresets().map { it.id })
    }
}

private inline fun <T> withStorage(block: (CriticalStorageFixture) -> T): T {
    val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    try {
        NaviampStorageDatabase.Schema.create(driver)
        val queries = NaviampStorageDatabase(driver).naviampStorageQueries
        val mediaSources = StorageMediaSourceStore(queries, nowMillis = { 1L })
        val sourceId = mediaSources.upsertProviderMediaSource(
            ProviderMediaSourceConnection("Server", "https://example.test", "user", "token", "salt"),
            cacheNamespace = "cache",
            providerId = "navidrome",
        ).id
        return block(
            CriticalStorageFixture(
                queries = queries,
                sourceId = sourceId,
                library = StorageLibraryIndexStore(queries, mediaSources, nowMillis = { 2L }),
            ),
        )
    } finally {
        driver.close()
    }
}

private data class CriticalStorageFixture(
    val queries: NaviampStorageQueries,
    val sourceId: String,
    val library: StorageLibraryIndexStore,
)

private fun testTrack(
    id: String,
    title: String,
    artistId: ArtistId? = ArtistId("artist"),
    albumId: AlbumId? = AlbumId("album"),
    genres: List<String> = listOf("Electronic"),
    playCount: Int? = 2,
    lastPlayedAt: String? = "2026-08-12T10:00:00Z",
    albumReleaseYear: Int? = 1993,
    originalReleaseYear: Int? = null,
): Track = Track(
    id = TrackId(id),
    title = title,
    artistId = artistId,
    artistName = "Björk",
    albumId = albumId,
    albumTitle = "Debut",
    albumReleaseYear = albumReleaseYear,
    originalReleaseYear = originalReleaseYear,
    durationSeconds = 240,
    coverArtId = "cover",
    audioInfo = AudioInfo("flac", 900, "audio/flac", 24, 96_000),
    replayGain = null,
    genres = genres,
    playCount = playCount,
    lastPlayedAtIso8601 = lastPlayedAt,
)
