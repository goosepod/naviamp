package app.naviamp.presentation

import app.naviamp.domain.*
import app.naviamp.domain.cache.*
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.provider.MediaProvider
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class NaviampCoreDownloadedAvailabilityTest {
    @Test fun verifiedSnapshotIsSourceScopedReadOnlyAndExcludesMissingAndZeroByteRecords() = runTest {
        val track = FakeCoreMediaProvider().track
        val rows = listOf(
            NaviampCoreDownloadedTrack("valid", track, 100),
            NaviampCoreDownloadedTrack("missing", track.copy(id = TrackId("missing")), 200),
            NaviampCoreDownloadedTrack("unreadable", track.copy(id = TrackId("unreadable")), 100),
            NaviampCoreDownloadedTrack("zero", track.copy(id = TrackId("zero")), 0),
        )
        val sources = mutableListOf<String>()
        val repository = object : DownloadRepository<String, NaviampCoreDownloadedTrack> {
            override fun downloadedTracks(sourceId: String): List<NaviampCoreDownloadedTrack> {
                sources += sourceId
                return if (sourceId == "source") rows else emptyList()
            }
            override suspend fun downloadedAudioFile(sourceId: String, trackId: TrackId, quality: StreamQuality): String? = error("Not an audio resolution")
            override suspend fun downloadedAudioFile(sourceId: String, trackId: TrackId): String? = error("Not an audio resolution")
            override suspend fun downloadAudioTrack(sourceId: String, provider: MediaProvider, track: Track, quality: StreamQuality, maxDownloadBytes: Long): String = error("Started transfer")
            override fun removeDownloadedAudio(sourceId: String, trackId: TrackId, quality: StreamQuality) = error("Pruned download")
            override fun removeDownloadedAudio(sourceId: String, trackId: TrackId) = error("Pruned download")
        }
        val services = repositoryNaviampCoreDownloadServices(repository, replacement, keep,
            toCoreDownload = { it }, isStoredDownloadAvailable = {
                // A host cannot check every path that was once saved.
                require(it.storageId != "unreadable") { "Not a path" }
                it.storageId != "missing"
            })
        assertEquals(listOf(rows[0]), services.storage.availableDownloads("source"))
        assertEquals(emptyList(), services.storage.availableDownloads("other-source"))
        assertEquals(rows, services.storage.snapshot("source").downloads, "Verification must not remove metadata records")
        assertEquals(listOf("source", "other-source", "source"), sources)
    }

    @Test fun aRefreshForgetsOnlyDownloadsWhoseFileIsGoneAndNotThoseOutOfReach() = runTest {
        val track = FakeCoreMediaProvider().track
        val rows = listOf("valid", "gone", "away").map { NaviampCoreDownloadedTrack(it, track.copy(id = TrackId(it)), 100) }.toMutableList()
        val repository = object : DownloadRepository<String, NaviampCoreDownloadedTrack> {
            override fun downloadedTracks(sourceId: String) = rows.toList()
            override suspend fun downloadedAudioFile(sourceId: String, trackId: TrackId, quality: StreamQuality): String? = error("Asked for one quality")
            /** As the storage does: a row goes only when its file is known to be gone. */
            override suspend fun downloadedAudioFile(sourceId: String, trackId: TrackId): String? {
                if (trackId.value == "gone") rows.removeAll { it.track.id == trackId }
                return null
            }
            override suspend fun downloadAudioTrack(sourceId: String, provider: MediaProvider, track: Track, quality: StreamQuality, maxDownloadBytes: Long): String = error("Started transfer")
            override fun removeDownloadedAudio(sourceId: String, trackId: TrackId, quality: StreamQuality) = error("Removed a download")
            override fun removeDownloadedAudio(sourceId: String, trackId: TrackId) = error("Removed a download")
        }
        val storage = repositoryNaviampCoreDownloadServices(repository, replacement, keep,
            toCoreDownload = { it }, isStoredDownloadAvailable = { it.storageId == "valid" }).storage

        assertEquals(1, storage.pruneMissing("source"))
        assertEquals(listOf("valid", "away"), storage.snapshot("source").downloads.map { it.storageId })
        assertEquals(0, storage.pruneMissing("source"), "A download out of reach is not reported as removed")
    }

    /** The saved downloads have no heart of their own, so one that comes with the track is saved with the others. */
    @Test fun theHeartOfATrackIsSavedBeforeItsDownload() = runTest {
        val hearts = FakeSavedLibrary()
        val track = FakeCoreMediaProvider().track
        val favorite = track.copy(id = TrackId("favorite"), favoritedAtIso8601 = "2026-01-01T00:00:00Z")
        val repository = object : DownloadRepository<String, NaviampCoreDownloadedTrack> {
            override fun downloadedTracks(sourceId: String) = emptyList<NaviampCoreDownloadedTrack>()
            override suspend fun downloadedAudioFile(sourceId: String, trackId: TrackId, quality: StreamQuality): String? = null
            override suspend fun downloadedAudioFile(sourceId: String, trackId: TrackId): String? = null
            override suspend fun downloadAudioTrack(sourceId: String, provider: MediaProvider, track: Track, quality: StreamQuality, maxDownloadBytes: Long): String {
                if (!hearts.refusesHearts) assertEquals(mapOf("favorite" to "2026-01-01T00:00:00Z"), hearts.allFavorites("source", FavoriteKind.Track))
                downloaded += track.id.value
                return "file"
            }
            val downloaded = mutableListOf<String>()
            override fun removeDownloadedAudio(sourceId: String, trackId: TrackId, quality: StreamQuality) = Unit
            override fun removeDownloadedAudio(sourceId: String, trackId: TrackId) = Unit
        }
        val transfer = repositoryNaviampCoreDownloadServices(repository, replacement, keep, toCoreDownload = { it },
            isStoredDownloadAvailable = { true }, favorites = hearts).transfer
        for (refuses in listOf(false, true)) {
            hearts.refusesHearts = refuses
            transfer.transfer(NaviampCoreDownloadTransferRequest(
                label = "Two", tracks = listOf(track, favorite), sourceId = "source", provider = FakeCoreMediaProvider(),
                quality = StreamQuality.Original, maxDownloadBytes = 1_000_000, replaceExisting = false, allowMobileDownloads = true,
                isActiveNetworkMobileData = false, includeCompletedCount = false, manualRetention = false,
            ), {}, {})
        }
        assertEquals(List(2) { listOf(track.id.value, "favorite") }.flatten(), repository.downloaded)
    }

    private val replacement = object : DownloadReplacementRepository<String> {
        override suspend fun replaceDownloadedAudioTrack(sourceId: String, provider: MediaProvider, track: Track, quality: StreamQuality, maxDownloadBytes: Long): String = error("Replaced file")
    }
    private val keep = object : KeepDownloadedRepository, OfflinePlaylistRepository by EmptyOfflinePlaylistRepository {
        override fun savedDownloadJobs(sourceId: String): List<PersistedDownloadJob> = error("Read jobs")
        override fun saveDownloadJob(job: PersistedDownloadJob) = error("Wrote job")
        override fun deleteDownloadJob(sourceId: String, jobId: String) = error("Deleted job")
        override fun keepDownloadedPolicies(sourceId: String): List<KeepDownloadedCollectionPolicy> = error("Read policies")
        override fun keepDownloadedPolicy(sourceId: String, kind: KeepDownloadedCollectionKind, collectionId: String): KeepDownloadedCollectionPolicy? = error("Read policy")
        override fun upsertKeepDownloadedPolicy(policy: KeepDownloadedCollectionPolicy) = error("Wrote policy")
        override fun deleteKeepDownloadedPolicy(sourceId: String, kind: KeepDownloadedCollectionKind, collectionId: String) = error("Deleted policy")
        override fun keepDownloadedTrackIds(sourceId: String, kind: KeepDownloadedCollectionKind, collectionId: String): Set<String> = error("Read retention")
        override fun replaceKeepDownloadedTrackIds(policy: KeepDownloadedCollectionPolicy, trackIds: Set<String>) = error("Wrote retention")
        override fun managedKeepDownloadedTrackIds(sourceId: String): Set<String> = error("Read managed")
        override fun markManagedKeepDownloadedTracks(sourceId: String, trackIds: Set<String>) = error("Wrote managed")
        override fun unmarkManagedKeepDownloadedTracks(sourceId: String, trackIds: Set<String>) = error("Wrote managed")
        override fun manuallyRetainedTrackIds(sourceId: String): Set<String> = error("Read manual")
        override fun retainManualTrack(sourceId: String, trackId: String) = error("Wrote manual")
        override fun releaseTrackRetention(sourceId: String, trackId: String) = error("Released retention")
    }
}
