package app.naviamp.storage

import app.cash.sqldelight.db.SqlDriver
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
import app.naviamp.domain.library.ServerHeart
import app.naviamp.domain.provider.PendingActionAlbumFavorite
import app.naviamp.domain.provider.PendingActionArtistFavorite
import app.naviamp.domain.provider.PendingActionSubmitListen
import app.naviamp.domain.provider.PendingActionTrackFavorite
import app.naviamp.domain.provider.PendingProviderAction
import app.naviamp.domain.radio.RadioArtistRunMode
import app.naviamp.domain.radio.RadioArtistSpread
import app.naviamp.domain.radio.RadioDjPreset
import app.naviamp.domain.radio.RadioFamiliarity
import app.naviamp.domain.radio.RadioTuningSettings
import app.naviamp.domain.waveform.AudioWaveform
import java.util.Properties
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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

        assertEquals(track, runBlocking { store.libraryTracks(fixture.sourceId) }.single())
        assertEquals(album, store.searchLibrary(fixture.sourceId, "", 10, 0).albums.single())
        assertEquals("track", store.searchLibrary(fixture.sourceId, "behav", 10, 0).tracks.single().id.value)
        assertTrue(store.recentlyPlayedLibraryTracks(fixture.sourceId, 10).isEmpty(),
            "Catalog last-played metadata is not an actual local listening event")
        store.recordLibraryTrackPlayed(fixture.sourceId, track, 100L)
        assertEquals("track", store.recentlyPlayedLibraryTracks(fixture.sourceId, 10).single().id.value)
        assertEquals(listOf(1993), store.libraryAlbumYears(fixture.sourceId).map { it.year })
        assertEquals(1L, store.libraryIndexStats(fixture.sourceId).trackCount)

        runBlocking { store.clearLibraryData(fixture.sourceId) }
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
    fun lyricsOffsetsResponsesAndSidecarsRoundTrip() = withStorage { fixture ->
        val lyrics = StorageLyricsSidecarStore(fixture.queries)
        val offsets = StorageLyricsOffsetStore(fixture.queries) { 50L }
        val responses = StorageProviderResponseStore(fixture.queries)
        val sidecars = StorageSidecarStatusStore(fixture.queries)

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

        assertEquals(125L, lyrics.cachedLyrics(fixture.sourceId, "track")?.offsetMillis)
        assertEquals("Lrclib", lyrics.cachedOnlineLyrics(fixture.sourceId, "track", "lrclib")?.lyricSource)
        assertEquals(375, offsets.lyricsOffsetMillis(fixture.sourceId, TrackId("track")))
        assertEquals("{}", responses.cachedResponse("key")?.payload)
        assertEquals(
            "failed",
            fixture.queries.selectCachedSidecarStatus(fixture.sourceId, "track", "original").executeAsOne().status,
        )
    }

    @Test
    fun anUnsentChangeIsReadBackAsItWasStored() = withUnsentChanges { fixture ->
        fixture.now = 60
        fixture.pending.enqueuePendingProviderAction(fixture.sourceId, PendingActionSubmitListen, "track", longValue = 1_234)
        fixture.pending.enqueuePendingProviderAction(fixture.sourceId, PendingActionTrackFavorite, "track", boolValue = false)
        fixture.pending.enqueuePendingProviderAction(fixture.otherSourceId, PendingActionTrackFavorite, "track", boolValue = true)

        val (heart, listen) = fixture.pending.pendingProviderActions(fixture.sourceId)

        assertEquals(
            PendingProviderAction(heart.id, fixture.sourceId, PendingActionTrackFavorite, "track", boolValue = false, createdAtEpochMillis = 60),
            heart,
        )
        assertEquals(
            PendingProviderAction(listen.id, fixture.sourceId, PendingActionSubmitListen, "track", longValue = 1_234, createdAtEpochMillis = 60),
            listen,
        )
        assertEquals(heart, fixture.pending.pendingProviderAction(heart.id))
        fixture.pending.deletePendingProviderAction(heart.id)
        assertNull(fixture.pending.pendingProviderAction(heart.id))
    }

    @Test
    fun onlyRefusalsAreCounted() = withUnsentChanges { fixture ->
        val pending = fixture.pending
        pending.enqueuePendingProviderAction(fixture.sourceId, PendingActionTrackFavorite, "track", boolValue = true)
        pending.enqueuePendingProviderAction(fixture.sourceId, PendingActionTrackFavorite, "other", boolValue = true)
        val stored = pending.pendingProviderActions(fixture.sourceId).single { it.entityId == "track" }
        suspend fun change() = pending.pendingProviderActions(fixture.sourceId).single { it.id == stored.id }
        fun refusedChanges() = fixture.queries.storageStats().executeAsOne().refused_pending_provider_action_count

        repeat(20) {
            fixture.now = 100L + it
            pending.postponePendingProviderAction(stored.id)
        }
        assertEquals(stored.copy(lastAttemptAtEpochMillis = 119), change())
        assertEquals(0L, refusedChanges())

        fixture.now = 200
        pending.refusePendingProviderAction(stored.id, nextTryAtEpochMillis = 1_000)
        val refusedOnce = stored.copy(
            lastAttemptAtEpochMillis = 200, refusalCount = 1, firstRefusedAtEpochMillis = 200, nextTryAtEpochMillis = 1_000,
        )
        assertEquals(refusedOnce, change())
        assertEquals(1L, refusedChanges())

        fixture.now = 300
        pending.refusePendingProviderAction(stored.id, nextTryAtEpochMillis = 2_000)
        assertEquals(refusedOnce.copy(lastAttemptAtEpochMillis = 300, refusalCount = 2, nextTryAtEpochMillis = 2_000), change())

        // What the server said before about waiting still holds.
        fixture.now = 400
        pending.postponePendingProviderAction(stored.id)
        assertEquals(refusedOnce.copy(lastAttemptAtEpochMillis = 400, refusalCount = 2, nextTryAtEpochMillis = 2_000), change())
        assertNull(pending.pendingProviderActions(fixture.sourceId).single { it.entityId == "other" }.lastAttemptAtEpochMillis)
    }

    @Test
    fun aFirstRefusalInTheFutureIsReplaced() = withUnsentChanges { fixture ->
        fixture.pending.enqueuePendingProviderAction(fixture.sourceId, PendingActionSubmitListen, "track", longValue = 1)
        val id = fixture.pending.pendingProviderActions(fixture.sourceId).single().id
        for ((time, first) in listOf(9_000L to 9_000L, 200L to 200L, 300L to 200L)) {
            fixture.now = time
            fixture.pending.refusePendingProviderAction(id, nextTryAtEpochMillis = time + 1)
            assertEquals(first, fixture.pending.pendingProviderAction(id)?.firstRefusedAtEpochMillis)
        }
    }

    /** The user has changed it, so what the server refused was something else. */
    @Test
    fun aNewChangeOfTheItemBeginsWithoutRefusals() = withUnsentChanges { fixture ->
        suspend fun enqueue(favorite: Boolean) = fixture.pending.enqueuePendingProviderAction(
            fixture.sourceId, PendingActionTrackFavorite, "track", boolValue = favorite, replaceMatchingEntityAction = true,
        )
        enqueue(true)
        val old = fixture.pending.pendingProviderActions(fixture.sourceId).single()
        fixture.pending.refusePendingProviderAction(old.id, nextTryAtEpochMillis = 1_000)

        enqueue(false)
        fixture.pending.refusePendingProviderAction(old.id, nextTryAtEpochMillis = 2_000)
        fixture.pending.postponePendingProviderAction(old.id)

        val new = fixture.pending.pendingProviderActions(fixture.sourceId).single()
        assertEquals(old.copy(id = new.id, boolValue = false), new)
        assertTrue(new.id != old.id)
    }

    @Test
    fun aStuckChangeMovesBehindTheOthers() = withUnsentChanges { fixture ->
        val pending = fixture.pending
        suspend fun order() = pending.pendingProviderActions(fixture.sourceId).map { it.entityId }
        suspend fun id(entityId: String) = pending.pendingProviderActions(fixture.sourceId).single { it.entityId == entityId }.id
        listOf("listen 1" to PendingActionSubmitListen, "heart 1" to PendingActionTrackFavorite, "heart 2" to PendingActionAlbumFavorite,
            "listen 2" to PendingActionSubmitListen, "heart 3" to PendingActionArtistFavorite).forEachIndexed { index, (entityId, type) ->
            fixture.now = 100L + index
            pending.enqueuePendingProviderAction(fixture.sourceId, type, entityId)
        }
        assertEquals(listOf("heart 1", "heart 2", "heart 3", "listen 1", "listen 2"), order())

        fixture.now = 200
        pending.postponePendingProviderAction(id("heart 1"))
        pending.postponePendingProviderAction(id("listen 1"))
        assertEquals(listOf("heart 2", "heart 3", "listen 2", "heart 1", "listen 1"), order())

        fixture.now = 300
        pending.refusePendingProviderAction(id("heart 2"), nextTryAtEpochMillis = 1_000)
        assertEquals(listOf("heart 3", "listen 2", "heart 1", "listen 1", "heart 2"), order())
    }

    @Test
    fun noUnsentChangeIsLeftOut() = withUnsentChanges { fixture ->
        repeat(60) { fixture.pending.enqueuePendingProviderAction(fixture.sourceId, PendingActionSubmitListen, "track", longValue = it.toLong()) }
        assertEquals((0L until 60).toList(), fixture.pending.pendingProviderActions(fixture.sourceId).map { it.longValue })
    }

    @Test
    fun aDirectChangeDeletesOnlyTheStoredOnesOfItsItem() = withUnsentChanges { fixture ->
        val pending = fixture.pending
        listOf(PendingActionTrackFavorite to "one", PendingActionTrackFavorite to "two", PendingActionAlbumFavorite to "one",
            PendingActionSubmitListen to "one").forEach { (type, id) -> pending.enqueuePendingProviderAction(fixture.sourceId, type, id) }
        pending.enqueuePendingProviderAction(fixture.otherSourceId, PendingActionTrackFavorite, "one")

        pending.deletePendingProviderActions(fixture.sourceId, PendingActionTrackFavorite, "one")

        assertEquals(
            listOf(PendingActionTrackFavorite to "two", PendingActionAlbumFavorite to "one", PendingActionSubmitListen to "one"),
            pending.pendingProviderActions(fixture.sourceId).map { it.actionType to it.entityId },
        )
        assertEquals(1, pending.pendingProviderActions(fixture.otherSourceId).size)
    }

    @Test
    fun aChangeOfADeletedServerIsNotStored() = withUnsentChanges { fixture ->
        fixture.pending.enqueuePendingProviderAction(fixture.sourceId, PendingActionSubmitListen, "track", longValue = 1)
        val id = fixture.pending.pendingProviderActions(fixture.sourceId).single().id
        fixture.catalog.serverData.deleteServer(fixture.sourceId)

        fixture.pending.enqueuePendingProviderAction(fixture.sourceId, PendingActionSubmitListen, "track", longValue = 2)

        assertEquals(emptyList(), fixture.pending.pendingProviderActions(fixture.sourceId))
        // What a run that began before says about the old one does no harm.
        fixture.pending.refusePendingProviderAction(id, nextTryAtEpochMillis = 1)
        assertTrue(fixture.pending.settlePendingProviderAction(id, heart = null, requestedAtEpochMillis = 1).isEmpty)
    }

    @Test
    fun noPendingChangeIsReadOnTheCallersThread() {
        val threads = Executors.newSingleThreadExecutor { Thread(it, StorageThread).apply { isDaemon = true } }
        try {
            val used = mutableSetOf<String>()
            fun note() { used += Thread.currentThread().name.substringBefore(" @") }
            withUnsentChanges(threads.asCoroutineDispatcher(), ::note) { fixture ->
                val pending = fixture.pending
                suspend fun store(id: String): Long {
                    pending.enqueuePendingProviderAction(fixture.sourceId, PendingActionTrackFavorite, id, boolValue = true)
                    return pending.pendingProviderActions(fixture.sourceId).last().id
                }
                val ids = List(3) { store("track-$it") }
                listOf<Pair<String, suspend () -> Unit>>(
                    "enqueue" to { store("new") },
                    "read" to { pending.pendingProviderActions(fixture.sourceId) },
                    "read one" to { pending.pendingProviderAction(ids[0]) },
                    "sent" to { pending.deletePendingProviderAction(ids[0]) },
                    "sent directly" to { pending.deletePendingProviderActions(fixture.sourceId, PendingActionTrackFavorite, "new") },
                    "settled" to { pending.settlePendingProviderAction(ids[1], ServerHeart("track-1", null), 1) },
                    "postponed" to { pending.postponePendingProviderAction(ids[2]) },
                    "refused" to { pending.refusePendingProviderAction(ids[2], 1) },
                ).forEach { (name, use) ->
                    used.clear()
                    withTimeout(20_000) { use() }
                    assertEquals(setOf(StorageThread), used.toSet(), name)
                }
            }
        } finally {
            threads.shutdown()
        }
    }

    /** The server has it already, or the app cannot ask the user again; a page that closes must not lose it. */
    @Test
    fun aCancelledCallerStillStoresAndDeletesItsChange() {
        val threads = Executors.newSingleThreadExecutor { Thread(it, StorageThread).apply { isDaemon = true } }
        try {
            withUnsentChanges(threads.asCoroutineDispatcher()) { fixture ->
                val pending = fixture.pending
                suspend fun cancelled(use: suspend () -> Unit) = coroutineScope {
                    launch(start = CoroutineStart.UNDISPATCHED) { cancel(); use() }.join()
                }

                cancelled { pending.enqueuePendingProviderAction(fixture.sourceId, PendingActionSubmitListen, "track", longValue = 1) }
                val stored = pending.pendingProviderActions(fixture.sourceId).single()
                cancelled { pending.deletePendingProviderAction(stored.id) }
                assertEquals(emptyList(), pending.pendingProviderActions(fixture.sourceId))

                pending.enqueuePendingProviderAction(fixture.sourceId, PendingActionTrackFavorite, "track", boolValue = true)
                cancelled { pending.deletePendingProviderActions(fixture.sourceId, PendingActionTrackFavorite, "track") }
                assertEquals(emptyList(), pending.pendingProviderActions(fixture.sourceId))
            }
        } finally {
            threads.shutdown()
        }
    }

    @Test
    fun storageStatsExposePendingListenCountSeparately() = withStorage { fixture ->
        fixture.queries.insertPendingProviderAction(fixture.sourceId, "submit_listen", "track", null, 1_234L, 60L)
        fixture.queries.insertPendingProviderAction(fixture.sourceId, "favorite", "track", 1L, null, 60L)

        val stats = StorageMaintenanceStore(fixture.queries, NaviampStorageExecutor(InlineDispatcher)) { 60L }.stats(databaseLabel = "test")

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
        val mediaSources = StorageMediaSourceStore(queries, driver, NaviampStorageExecutor(InlineDispatcher), nowMillis = { 1L })
        val sourceId = mediaSources.upsertProviderMediaSource(
            ProviderMediaSourceConnection("Server", "https://example.test", "user", "token", "salt"),
            cacheNamespace = "cache",
            providerId = "navidrome",
        ).id
        return block(
            CriticalStorageFixture(
                queries = queries,
                sourceId = sourceId,
                library = StorageLibraryIndexStore(queries, driver, mediaSources, NaviampStorageExecutor(InlineDispatcher), nowMillis = { 2L }),
            ),
        )
    } finally {
        driver.close()
    }
}

private fun withUnsentChanges(
    dispatcher: CoroutineDispatcher = InlineDispatcher,
    note: () -> Unit = {},
    test: suspend (UnsentChangesFixture) -> Unit,
) = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties().apply { setProperty("foreign_keys", "true") }).use { driver ->
    NaviampStorageDatabase.Schema.create(driver)
    runBlocking { test(UnsentChangesFixture(NotingDriver(driver, note), dispatcher)) }
}

private class UnsentChangesFixture(driver: SqlDriver, dispatcher: CoroutineDispatcher) {
    var now = 1L
    val queries = NaviampStorageDatabase(driver).naviampStorageQueries
    val catalog = StorageCoreRepositoryCatalog(
        NaviampStorageDatabase(driver), driver, NaviampStorageExecutor(dispatcher), PassthroughStorageCredentialProtector,
        { now }, "test.db", cachedAudioFileExists = { true }, downloadedAudioFileExists = { true },
        deleteKnownAudioCacheFile = { true }, deleteKnownDownloadFile = { true }, audioFolderAvailable = { true },
    )
    val pending = catalog.pendingProviderActions
    val sourceId = saveServer("home")
    val otherSourceId = saveServer("work")

    private fun saveServer(name: String) = catalog.mediaSources.upsertProviderMediaSource(
        ProviderMediaSourceConnection(name, "https://$name.example.test", "user", "token", "salt"),
        cacheNamespace = name,
        providerId = "navidrome",
    ).id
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
