package app.naviamp.domain.cache

import app.naviamp.domain.Album
import app.naviamp.domain.AlbumDetails
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistDetails
import app.naviamp.domain.ArtistId
import app.naviamp.domain.ProviderId
import app.naviamp.domain.StreamQuality
import app.naviamp.domain.StreamRequest
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.provider.ConnectionValidation
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.MediaSearchResults
import app.naviamp.domain.provider.ProviderCapabilities
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DownloadPlansTest {
    @Test
    fun blocksDownloadsWithoutProviderOrSource() {
        assertEquals(
            DownloadBlockReason.MissingConnection,
            planDownloadTracks(listOf(track("one")), hasProvider = false, hasSource = true).blockedReason,
        )
        assertEquals(
            DownloadBlockReason.MissingConnection,
            planDownloadTracks(listOf(track("one")), hasProvider = true, hasSource = false).blockedReason,
        )
    }

    @Test
    fun blocksEmptyDownloads() {
        val plan = planDownloadTracks(emptyList(), hasProvider = true, hasSource = true)

        assertFalse(plan.isReady)
        assertEquals(DownloadBlockReason.EmptyTracks, plan.blockedReason)
    }

    @Test
    fun blocksMobileDownloadsWhenDisabled() {
        val plan = planDownloadTracks(
            tracks = listOf(track("one")),
            hasProvider = true,
            hasSource = true,
            isActiveNetworkMobileData = true,
            allowMobileDownloads = false,
        )

        assertEquals(DownloadBlockReason.MobileDataDisabled, plan.blockedReason)
    }

    @Test
    fun returnsReadyTracksAndCanDeduplicate() {
        val tracks = listOf(track("one"), track("one"), track("two"))

        val plan = planDownloadTracks(
            tracks = tracks,
            hasProvider = true,
            hasSource = true,
            deduplicateTracks = true,
        )

        assertTrue(plan.isReady)
        assertNull(plan.blockedReason)
        assertEquals(listOf(TrackId("one"), TrackId("two")), plan.tracks.map { it.id })
    }

    @Test
    fun anEmptyDownloadReportsItsReasonAndLabel() = runTest {
        val statuses = mutableListOf<DownloadProgressStatus>()

        downloadTracksWithStatus(
            label = "Album",
            tracks = emptyList(),
            hasProvider = true,
            hasSource = true,
            setStatus = statuses::add,
            downloadTrack = {},
        )

        assertEquals(listOf<DownloadProgressStatus>(DownloadProgressStatus.Blocked(DownloadBlockReason.EmptyTracks, "Album")), statuses)
    }

    @Test
    fun downloadTracksForPlaybackReturnsNullForInvalidSelection() {
        assertNull(downloadTracksForPlayback(emptyList<Track>(), index = 0) { it })
        assertNull(downloadTracksForPlayback(listOf(track("one")), index = 1) { it })
    }

    @Test
    fun downloadTracksForPlaybackReturnsTrackListForValidSelection() {
        val tracks = listOf(track("one"), track("two"))

        assertEquals(tracks, downloadTracksForPlayback(tracks, index = 1) { it })
    }

    @Test
    fun downloadTracksWithStatusRunsDeduplicatedTracksWithProgress() = runTest {
        val statuses = mutableListOf<DownloadProgressStatus>()
        val downloaded = mutableListOf<TrackId>()

        val result = downloadTracksWithStatus(
            label = "Playlist",
            tracks = listOf(track("one"), track("one"), track("two")),
            hasProvider = true,
            hasSource = true,
            setStatus = statuses::add,
            downloadTrack = { downloaded += it.id },
        )

        val completed = assertIs<DownloadTracksResult.Completed>(result)
        assertEquals(2, completed.completed)
        assertEquals(listOf(TrackId("one"), TrackId("two")), downloaded)
        assertEquals(
            listOf(
                DownloadProgressStatus.Starting("Playlist"),
                DownloadProgressStatus.Progress("Playlist", position = 1, total = 2),
                DownloadProgressStatus.Progress("Playlist", position = 2, total = 2),
                DownloadProgressStatus.Completed("Playlist", completedTracks = 2),
            ),
            statuses,
        )
    }

    @Test
    fun downloadTracksWithStatusEmitsStructuredProgress() = runTest {
        val updates = mutableListOf<DownloadJobUpdate>()

        downloadTracksWithStatus(
            label = "Album",
            tracks = listOf(track("one"), track("two")),
            hasProvider = true,
            hasSource = true,
            setStatus = {},
            onJobUpdate = updates::add,
            downloadTrack = {},
        )

        assertEquals(
            listOf(
                DownloadJobUpdate.Started,
                DownloadJobUpdate.TrackStarted("one"),
                DownloadJobUpdate.TrackCompleted("one"),
                DownloadJobUpdate.TrackStarted("two"),
                DownloadJobUpdate.TrackCompleted("two"),
                DownloadJobUpdate.Completed,
            ),
            updates,
        )
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun cancellationIsReportedAsCancelledInsteadOfFailed() = runTest {
        val updates = mutableListOf<DownloadJobUpdate>()
        val job = launch {
            downloadTracksWithStatus(
                label = "Album",
                tracks = listOf(track("one")),
                hasProvider = true,
                hasSource = true,
                setStatus = {},
                onJobUpdate = updates::add,
                downloadTrack = { awaitCancellation() },
            )
        }

        runCurrent()
        job.cancelAndJoin()

        assertEquals(DownloadJobUpdate.Cancelled, updates.last())
        assertFalse(updates.any { it is DownloadJobUpdate.Failed })
    }

    @Test
    fun downloadTracksWithStatusCanOmitCompletedCount() = runTest {
        val statuses = mutableListOf<DownloadProgressStatus>()

        val result = downloadTracksWithStatus(
            label = "Track One",
            tracks = listOf(track("one")),
            hasProvider = true,
            hasSource = true,
            includeCompletedCount = false,
            setStatus = statuses::add,
            downloadTrack = {},
        )

        assertIs<DownloadTracksResult.Completed>(result)
        assertEquals(
            listOf(DownloadProgressStatus.Starting("Track One"), DownloadProgressStatus.Completed("Track One", completedTracks = null)),
            statuses,
        )
    }

    @Test
    fun downloadTracksWithStatusReportsFailureAfterCompletedTracks() = runTest {
        val statuses = mutableListOf<DownloadProgressStatus>()

        val result = downloadTracksWithStatus(
            label = "Album",
            tracks = listOf(track("one"), track("two")),
            hasProvider = true,
            hasSource = true,
            setStatus = statuses::add,
            downloadTrack = { track ->
                if (track.id.value == "two") error("network failed")
            },
        )

        val failed = assertIs<DownloadTracksResult.Failed>(result)
        assertEquals(1, failed.completed)
        assertEquals(
            listOf(
                DownloadProgressStatus.Starting("Album"),
                DownloadProgressStatus.Progress("Album", position = 1, total = 2),
                DownloadProgressStatus.Progress("Album", position = 2, total = 2),
                DownloadProgressStatus.Failed("Album", "network failed", completed = 1, total = 2),
            ),
            statuses,
        )
    }

    @Test
    fun downloadTracksWithStatusReportsBlockedReason() = runTest {
        val statuses = mutableListOf<DownloadProgressStatus>()

        val result = downloadTracksWithStatus(
            label = "Album",
            tracks = listOf(track("one")),
            hasProvider = false,
            hasSource = true,
            setStatus = statuses::add,
            downloadTrack = {},
        )

        val blocked = assertIs<DownloadTracksResult.Blocked>(result)
        assertEquals(DownloadBlockReason.MissingConnection, blocked.reason)
        assertEquals(listOf<DownloadProgressStatus>(DownloadProgressStatus.Blocked(DownloadBlockReason.MissingConnection, "Album")), statuses)
    }

    @Test
    fun redownloadTracksWithStatusUsesSharedDownloadStatusFlow() = runTest {
        val statuses = mutableListOf<DownloadProgressStatus>()
        val replaced = mutableListOf<TrackId>()

        val result = redownloadTracksWithStatus(
            tracks = listOf(track("one"), track("two")),
            hasProvider = true,
            hasSource = true,
            setStatus = statuses::add,
            replaceTrack = { replaced += it.id },
        )

        val completed = assertIs<DownloadTracksResult.Completed>(result)
        assertEquals(2, completed.completed)
        assertEquals(listOf(TrackId("one"), TrackId("two")), replaced)
        assertEquals(
            listOf(
                DownloadProgressStatus.Starting(null),
                DownloadProgressStatus.Progress(null, position = 1, total = 2),
                DownloadProgressStatus.Progress(null, position = 2, total = 2),
                DownloadProgressStatus.Completed(null, completedTracks = 2),
            ),
            statuses,
        )
        assertTrue(shouldRefreshDownloadsAfter(result))
    }

    @Test
    fun downloadServiceRedownloadsThroughReplacementRepository() = runTest {
        val statuses = mutableListOf<DownloadProgressStatus>()
        val repository = RecordingDownloadRepository()
        val provider = FakeMediaProvider()

        val result = DownloadService(repository, repository).redownloadTracksWithStatus(
            sourceId = "source-one",
            provider = provider,
            tracks = listOf(track("one"), track("one"), track("two")),
            quality = StreamQuality.Original,
            maxDownloadBytes = 5000L,
            setStatus = statuses::add,
        )

        val completed = assertIs<DownloadTracksResult.Completed>(result)
        assertEquals(2, completed.completed)
        assertEquals(
            listOf(
                ReplacementCall("source-one", provider, TrackId("one"), StreamQuality.Original, 5000L),
                ReplacementCall("source-one", provider, TrackId("two"), StreamQuality.Original, 5000L),
            ),
            repository.replacementCalls,
        )
        assertEquals(DownloadProgressStatus.Completed(null, completedTracks = 2), statuses.last())
    }

    @Test
    fun downloadServiceBlocksWhenProviderOrSourceIsMissing() = runTest {
        val repository = RecordingDownloadRepository()
        val statuses = mutableListOf<DownloadProgressStatus>()

        val result = DownloadService(repository, repository).redownloadTracksWithStatus(
            sourceId = null,
            provider = FakeMediaProvider(),
            tracks = listOf(track("one")),
            quality = StreamQuality.Original,
            maxDownloadBytes = 5000L,
            setStatus = statuses::add,
        )

        val blocked = assertIs<DownloadTracksResult.Blocked>(result)
        assertEquals(DownloadBlockReason.MissingConnection, blocked.reason)
        assertTrue(repository.downloadCalls.isEmpty())
        assertTrue(repository.replacementCalls.isEmpty())
        assertEquals(listOf<DownloadProgressStatus>(DownloadProgressStatus.Blocked(DownloadBlockReason.MissingConnection, null)), statuses)
    }

    @Test
    fun downloadServiceDownloadsThroughDownloadRepository() = runTest {
        val statuses = mutableListOf<DownloadProgressStatus>()
        val repository = RecordingDownloadRepository()
        val provider = FakeMediaProvider()

        val result = DownloadService(repository, repository).downloadTracksWithStatus(
            sourceId = "source-one",
            provider = provider,
            tracks = listOf(track("one"), track("one"), track("two")),
            quality = StreamQuality.Original,
            maxDownloadBytes = 5000L,
            label = "Playlist",
            setStatus = statuses::add,
        )

        val completed = assertIs<DownloadTracksResult.Completed>(result)
        assertEquals(2, completed.completed)
        assertEquals(
            listOf(
                DownloadCall("source-one", provider, TrackId("one"), StreamQuality.Original, 5000L),
                DownloadCall("source-one", provider, TrackId("two"), StreamQuality.Original, 5000L),
            ),
            repository.downloadCalls,
        )
        assertEquals(DownloadProgressStatus.Completed("Playlist", completedTracks = 2), statuses.last())
    }

    @Test
    fun downloadTracksWithRefreshLoadsStatsOnlyWhenRefreshIsNeeded() = runTest {
        val repository = RecordingDownloadRepository()
        val provider = FakeMediaProvider()
        var statsLoads = 0

        val completed = DownloadService(repository, repository).downloadTracksWithRefresh(
            sourceId = "source-one",
            provider = provider,
            tracks = listOf(track("one")),
            quality = StreamQuality.Original,
            maxDownloadBytes = 5000L,
            label = "Playlist",
            setStatus = {},
            loadStats = {
                statsLoads += 1
                "fresh-stats"
            },
        )

        assertIs<DownloadTracksResult.Completed>(completed.result)
        assertTrue(completed.refreshDownloads)
        assertEquals("fresh-stats", completed.stats)
        assertEquals(1, statsLoads)

        val blocked = DownloadService(repository, repository).downloadTracksWithRefresh(
            sourceId = null,
            provider = provider,
            tracks = listOf(track("two")),
            quality = StreamQuality.Original,
            maxDownloadBytes = 5000L,
            label = "Playlist",
            setStatus = {},
            loadStats = {
                statsLoads += 1
                "stale-stats"
            },
        )

        assertIs<DownloadTracksResult.Blocked>(blocked.result)
        assertFalse(blocked.refreshDownloads)
        assertNull(blocked.stats)
        assertEquals(1, statsLoads)
    }

    @Test
    fun downloadTracksWithRefreshCanUseCustomRefreshDecision() = runTest {
        val repository = RecordingDownloadRepository()

        val result = DownloadService(repository, repository).downloadTracksWithRefresh(
            sourceId = null,
            provider = FakeMediaProvider(),
            tracks = listOf(track("one")),
            quality = StreamQuality.Original,
            maxDownloadBytes = 5000L,
            label = "Playlist",
            setStatus = {},
            shouldRefreshDownloads = { it is DownloadTracksResult.Blocked },
            loadStats = { Unit },
        )

        assertIs<DownloadTracksResult.Blocked>(result.result)
        assertTrue(result.refreshDownloads)
    }

    @Test
    fun shouldRefreshDownloadsAfterIgnoresBlockedAndEmptyFailures() {
        assertFalse(shouldRefreshDownloadsAfter(DownloadTracksResult.Blocked(DownloadBlockReason.MissingConnection)))
        assertFalse(shouldRefreshDownloadsAfter(DownloadTracksResult.Failed(0, RuntimeException())))
        assertTrue(shouldRefreshDownloadsAfter(DownloadTracksResult.Failed(1, RuntimeException())))
    }

    private fun track(id: String, title: String = id): Track =
        Track(
            id = TrackId(id),
            title = title,
            artistName = "Artist",
            albumTitle = "Album",
            durationSeconds = 180,
            coverArtId = null,
            audioInfo = null,
            replayGain = null,
        )

    private data class ReplacementCall(
        val sourceId: String,
        val provider: MediaProvider,
        val trackId: TrackId,
        val quality: StreamQuality,
        val maxDownloadBytes: Long,
    )

    private data class DownloadCall(
        val sourceId: String,
        val provider: MediaProvider,
        val trackId: TrackId,
        val quality: StreamQuality,
        val maxDownloadBytes: Long,
    )

    private class RecordingDownloadRepository : DownloadRepository<Unit, Track>, DownloadReplacementRepository<Unit> {
        val downloadCalls = mutableListOf<DownloadCall>()
        val replacementCalls = mutableListOf<ReplacementCall>()

        override suspend fun downloadedAudioFile(
            sourceId: String,
            trackId: TrackId,
            quality: StreamQuality,
        ) {
        }

        override suspend fun downloadedAudioFile(
            sourceId: String,
            trackId: TrackId,
        ) {
        }

        override suspend fun downloadAudioTrack(
            sourceId: String,
            provider: MediaProvider,
            track: Track,
            quality: StreamQuality,
            maxDownloadBytes: Long,
        ) {
            downloadCalls += DownloadCall(sourceId, provider, track.id, quality, maxDownloadBytes)
        }

        override fun downloadedTracks(sourceId: String): List<Track> =
            emptyList()

        override fun removeDownloadedAudio(sourceId: String, trackId: TrackId, quality: StreamQuality) {
        }

        override fun removeDownloadedAudio(sourceId: String, trackId: TrackId) {
        }

        override suspend fun replaceDownloadedAudioTrack(
            sourceId: String,
            provider: MediaProvider,
            track: Track,
            quality: StreamQuality,
            maxDownloadBytes: Long,
        ) {
            replacementCalls += ReplacementCall(sourceId, provider, track.id, quality, maxDownloadBytes)
        }
    }

    private class FakeMediaProvider : MediaProvider {
        override val id: ProviderId = ProviderId("fake")
        override val displayName: String = "Fake"
        override val capabilities: ProviderCapabilities = ProviderCapabilities(
            supportsStreamingTranscode = true,
            supportsDownloadTranscode = true,
            supportsArtistRadio = true,
            supportsAlbumRadio = true,
            supportsTrackRadio = true,
        )

        override suspend fun validateConnection(): ConnectionValidation =
            error("unused")

        override suspend fun recentlyAddedAlbums(limit: Int): List<Album> =
            error("unused")

        override suspend fun album(albumId: AlbumId): AlbumDetails =
            error("unused")

        override suspend fun artist(artistId: ArtistId): ArtistDetails =
            error("unused")

        override suspend fun artists(limit: Int): List<Artist> =
            error("unused")

        override suspend fun tracks(limit: Int): List<Track> =
            error("unused")

        override suspend fun search(query: String, limit: Int): MediaSearchResults =
            error("unused")

        override suspend fun streamUrl(request: StreamRequest): String =
            error("unused")

        override fun coverArtUrl(coverArtId: String): String =
            error("unused")
    }
}
