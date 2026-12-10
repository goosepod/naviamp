package app.naviamp.app

import app.naviamp.domain.Playlist
import app.naviamp.domain.StreamQuality
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.cache.DownloadExecutionResult
import app.naviamp.domain.cache.DownloadJob
import app.naviamp.domain.cache.PersistedDownloadJob
import app.naviamp.domain.cache.DownloadJobUpdate
import app.naviamp.domain.cache.DownloadReplacementRepository
import app.naviamp.domain.cache.DownloadRepository
import app.naviamp.domain.cache.DownloadService
import app.naviamp.domain.cache.DownloadTracksResult
import app.naviamp.domain.cache.DownloadBlockReason
import app.naviamp.domain.cache.DownloadProgressStatus
import app.naviamp.domain.cache.KeepDownloadedCollectionPolicy
import app.naviamp.domain.cache.KeepDownloadedCollectionKind
import app.naviamp.domain.cache.KeepDownloadedReconciliationPlan
import app.naviamp.domain.cache.KeepDownloadedRepository
import app.naviamp.domain.cache.createDownloadJob
import app.naviamp.domain.cache.downloadTracksWithRefresh
import app.naviamp.domain.cache.planKeepDownloadedReconciliation
import app.naviamp.domain.cache.redownloadTracksWithRefresh
import app.naviamp.domain.cache.shouldRefreshDownloadsAfter
import app.naviamp.domain.cache.updated
import app.naviamp.domain.cache.withDownloadJob
import app.naviamp.domain.provider.MediaProvider

data class NaviampDownloadRetry(
    val label: String,
    val tracks: List<Track>,
    val replaceExisting: Boolean,
    val manualRetention: Boolean = true,
    val keptCollectionKind: KeepDownloadedCollectionKind? = null,
)

fun naviampDownloadPreflightStatus(
    providerAvailable: Boolean,
    sourceId: String?,
    isActiveNetworkMobileData: Boolean,
    allowMobileDownloads: Boolean,
): DownloadBlockReason? =
    when {
        !providerAvailable || sourceId == null -> DownloadBlockReason.MissingConnection
        isActiveNetworkMobileData && !allowMobileDownloads -> DownloadBlockReason.MobileDataDisabled
        else -> null
    }

enum class NaviampKeepDownloadedToggleResult {
    Enable,
    Disabled,
}

fun naviampKeepDownloadedPlaylistPolicy(
    sourceId: String,
    playlist: Playlist,
): KeepDownloadedCollectionPolicy =
    KeepDownloadedCollectionPolicy(
        sourceId = sourceId,
        kind = if (playlist.isSmart) KeepDownloadedCollectionKind.SmartPlaylist else KeepDownloadedCollectionKind.Playlist,
        collectionId = playlist.id,
        name = playlist.name,
    )

fun naviampKeepDownloadedFavoritesPolicy(sourceId: String): KeepDownloadedCollectionPolicy =
    KeepDownloadedCollectionPolicy(
        sourceId = sourceId,
        kind = KeepDownloadedCollectionKind.Favorites,
        collectionId = FAVORITE_TRACKS_COLLECTION_ID,
        name = "Favorite tracks",
    )

fun naviampKeepDownloadedAlbumPolicy(sourceId: String, albumId: String, albumTitle: String): KeepDownloadedCollectionPolicy =
    KeepDownloadedCollectionPolicy(
        sourceId = sourceId,
        kind = KeepDownloadedCollectionKind.Album,
        collectionId = albumId,
        name = albumTitle,
    )

fun naviampKeepDownloadedArtistPolicy(
    sourceId: String,
    artistId: String,
    artistName: String,
    scope: app.naviamp.domain.cache.ArtistAlbumScope = app.naviamp.domain.cache.ArtistAlbumScope.FavoriteAlbums,
): KeepDownloadedCollectionPolicy =
    KeepDownloadedCollectionPolicy(
        sourceId = sourceId,
        kind = KeepDownloadedCollectionKind.Artist,
        collectionId = artistId,
        name = artistName,
        artistAlbumScope = scope,
    )

/** Owns observable download-job state, cancellation handles, retry intent, and stable job IDs. */
class NaviampDownloadJobController(
    private val jobs: () -> List<DownloadJob>,
    private val setJobs: (List<DownloadJob>) -> Unit,
) {
    private val cancellations = mutableMapOf<String, () -> Unit>()
    private val replacementJobs = mutableSetOf<String>()
    private val subscriptionJobs = mutableSetOf<String>()
    private var nextJobId = 0L

    val currentJobs: List<DownloadJob> get() = jobs()

    fun restore(saved: PersistedDownloadJob) {
        nextJobId = maxOf(nextJobId, saved.job.id.substringAfterLast('-').toLongOrNull() ?: 0L)
        if (jobs().any { it.id == saved.job.id }) return
        if (saved.replaceExisting) replacementJobs += saved.job.id
        if (!saved.manualRetention) subscriptionJobs += saved.job.id
        setJobs(jobs().withDownloadJob(saved.job))
    }

    fun create(
        label: String,
        tracks: List<Track>,
        replaceExisting: Boolean,
        manualRetention: Boolean = true,
        sourceId: String? = null,
        keptCollectionKind: KeepDownloadedCollectionKind? = null,
    ): DownloadJob? {
        val job = createDownloadJob(newJobId(sourceId), label, tracks, keptCollectionKind).takeIf { it.items.isNotEmpty() } ?: return null
        setJobs(jobs().withDownloadJob(job))
        if (replaceExisting) replacementJobs += job.id
        if (!manualRetention) subscriptionJobs += job.id
        return job
    }

    fun registerCancellation(jobId: String, cancel: () -> Unit) {
        if (jobs().any { it.id == jobId && it.canCancel }) {
            cancellations[jobId] = cancel
        }
    }

    fun complete(jobId: String) {
        cancellations.remove(jobId)
        if (jobs().none { it.id == jobId && it.canRetry }) {
            replacementJobs.remove(jobId)
            subscriptionJobs.remove(jobId)
        }
    }

    fun update(jobId: String, update: DownloadJobUpdate) {
        val current = jobs().firstOrNull { it.id == jobId } ?: return
        setJobs(jobs().withDownloadJob(current.updated(update)))
    }

    fun cancel(jobId: String): Boolean {
        val completedAny = jobs().firstOrNull { it.id == jobId }?.completedCount?.let { it > 0 } == true
        cancellations.remove(jobId)?.invoke()
        update(jobId, DownloadJobUpdate.Cancelled)
        return completedAny
    }

    fun retry(jobId: String): NaviampDownloadRetry? {
        val job = jobs().firstOrNull { it.id == jobId && it.canRetry } ?: return null
        return NaviampDownloadRetry(
            label = job.label,
            tracks = job.retryTracks,
            replaceExisting = jobId in replacementJobs,
            manualRetention = jobId !in subscriptionJobs,
            keptCollectionKind = job.keptCollectionKind,
        )
    }

    fun dismiss(jobId: String) {
        cancellations.remove(jobId)
        replacementJobs.remove(jobId)
        subscriptionJobs.remove(jobId)
        setJobs(jobs().filterNot { it.id == jobId })
    }

    private fun newJobId(sourceId: String?): String {
        nextJobId += 1
        val sourceKey = sourceId?.encodeToByteArray()?.joinToString("") { byte ->
            (byte.toInt() and 0xff).toString(16).padStart(2, '0')
        }
        return "download-${sourceKey?.let { "$it-" }.orEmpty()}${nextJobId.toString().padStart(12, '0')}"
    }
}

data class NaviampDownloadExecutionRequest(
    val jobId: String,
    val label: String,
    val tracks: List<Track>,
    val sourceId: String?,
    val provider: MediaProvider?,
    val quality: StreamQuality,
    val maxDownloadBytes: Long,
    val replaceExisting: Boolean,
    val isActiveNetworkMobileData: Boolean = false,
    val allowMobileDownloads: Boolean = true,
    val includeCompletedCount: Boolean = true,
    val manualRetention: Boolean = true,
    val refreshDownloadsAfter: (DownloadTracksResult) -> Boolean = ::shouldRefreshDownloadsAfter,
)

/** What reconciling a kept collection needs next: tracks to fetch for [keepingCollection], or word that [upToDateCollection] is current. */
data class NaviampKeepDownloadedReconciliationApplication(
    val tracksToDownload: List<Track>,
    val keepingCollection: String?,
    val upToDateCollection: String?,
    val refreshDownloads: Boolean,
)

fun keepDownloadedReconciliationApplication(
    policy: KeepDownloadedCollectionPolicy,
    plan: KeepDownloadedReconciliationPlan,
): NaviampKeepDownloadedReconciliationApplication =
    NaviampKeepDownloadedReconciliationApplication(
        tracksToDownload = plan.tracksToDownload,
        keepingCollection = policy.name.takeIf { plan.tracksToDownload.isNotEmpty() },
        upToDateCollection = policy.name.takeIf { plan.tracksToDownload.isEmpty() },
        refreshDownloads = plan.trackIdsToRemove.isNotEmpty(),
    )

/** Shared execution and keep-downloaded reconciliation around platform repositories. */
class NaviampDownloadCoordinator<DownloadedFile, DownloadedTrack, Stats>(
    downloadRepository: DownloadRepository<DownloadedFile, DownloadedTrack>,
    downloadReplacementRepository: DownloadReplacementRepository<DownloadedFile>,
    private val keepDownloadedRepository: KeepDownloadedRepository,
    private val jobs: NaviampDownloadJobController,
    private val downloadedTrackId: (DownloadedTrack) -> String,
    private val loadStats: suspend () -> Stats,
) {
    private val downloads = DownloadService(downloadRepository, downloadReplacementRepository)
    private val downloadRepository = downloadRepository

    suspend fun execute(
        request: NaviampDownloadExecutionRequest,
        setStatus: (DownloadProgressStatus) -> Unit,
    ): DownloadExecutionResult<Stats> =
        if (request.replaceExisting) {
            downloads.redownloadTracksWithRefresh(
                tracks = request.tracks,
                sourceId = request.sourceId,
                provider = request.provider,
                quality = request.quality,
                maxDownloadBytes = request.maxDownloadBytes,
                isActiveNetworkMobileData = request.isActiveNetworkMobileData,
                allowMobileDownloads = request.allowMobileDownloads,
                setStatus = setStatus,
                onJobUpdate = { update -> recordDownloadUpdate(request, update) },
                loadStats = loadStats,
            )
        } else {
            downloads.downloadTracksWithRefresh(
                label = request.label,
                tracks = request.tracks,
                sourceId = request.sourceId,
                provider = request.provider,
                quality = request.quality,
                maxDownloadBytes = request.maxDownloadBytes,
                isActiveNetworkMobileData = request.isActiveNetworkMobileData,
                allowMobileDownloads = request.allowMobileDownloads,
                includeCompletedCount = request.includeCompletedCount,
                setStatus = setStatus,
                onJobUpdate = { update -> recordDownloadUpdate(request, update) },
                shouldRefreshDownloads = request.refreshDownloadsAfter,
                loadStats = loadStats,
            )
        }

    private fun recordDownloadUpdate(request: NaviampDownloadExecutionRequest, update: DownloadJobUpdate) {
        if (request.manualRetention && update is DownloadJobUpdate.TrackCompleted) {
            request.sourceId?.let { keepDownloadedRepository.retainManualTrack(it, update.trackId) }
        }
        jobs.update(request.jobId, update)
    }

    fun reconcile(
        policy: KeepDownloadedCollectionPolicy,
        tracks: List<Track>,
    ): KeepDownloadedReconciliationPlan {
        val downloadedIds = downloadRepository.downloadedTracks(policy.sourceId)
            .mapTo(mutableSetOf(), downloadedTrackId)
        val otherRequiredIds = keepDownloadedRepository.keepDownloadedPolicies(policy.sourceId)
            .filterNot { it.kind == policy.kind && it.collectionId == policy.collectionId }
            .flatMapTo(mutableSetOf()) { other ->
                keepDownloadedRepository.keepDownloadedTrackIds(
                    other.sourceId,
                    other.kind,
                    other.collectionId,
                )
            }
        val plan = planKeepDownloadedReconciliation(
            tracks = tracks,
            previousTrackIds = keepDownloadedRepository.keepDownloadedTrackIds(
                policy.sourceId,
                policy.kind,
                policy.collectionId,
            ),
            downloadedTrackIds = downloadedIds,
            managedTrackIds = keepDownloadedRepository.managedKeepDownloadedTrackIds(policy.sourceId),
            trackIdsRequiredByOtherPolicies = otherRequiredIds,
            manuallyRetainedTrackIds = keepDownloadedRepository.manuallyRetainedTrackIds(policy.sourceId),
            removeUnneededFiles = policy.removeUnneededFiles,
        )
        keepDownloadedRepository.replaceKeepDownloadedTrackIds(policy, plan.nextTrackIds)
        keepDownloadedRepository.markManagedKeepDownloadedTracks(
            policy.sourceId,
            plan.tracksToDownload.mapTo(mutableSetOf()) { track -> track.id.value },
        )
        plan.trackIdsToRemove.forEach { trackId ->
            downloadRepository.removeDownloadedAudio(policy.sourceId, TrackId(trackId))
        }
        keepDownloadedRepository.unmarkManagedKeepDownloadedTracks(policy.sourceId, plan.trackIdsToRemove)
        return plan
    }

    fun toggleKeepDownloaded(policy: KeepDownloadedCollectionPolicy): NaviampKeepDownloadedToggleResult {
        val existing = keepDownloadedRepository.keepDownloadedPolicy(
            policy.sourceId,
            policy.kind,
            policy.collectionId,
        ) ?: return NaviampKeepDownloadedToggleResult.Enable
        keepDownloadedRepository.deleteKeepDownloadedPolicy(
            existing.sourceId,
            existing.kind,
            existing.collectionId,
        )
        return NaviampKeepDownloadedToggleResult.Disabled
    }

    suspend fun loadKeepDownloadedTracks(
        policy: KeepDownloadedCollectionPolicy,
        loadPlaylistTracks: suspend (String) -> List<Track>,
        loadFavoriteTracks: suspend () -> List<Track>,
    ): List<Track> =
        when (policy.kind) {
            KeepDownloadedCollectionKind.Playlist,
            KeepDownloadedCollectionKind.SmartPlaylist,
            -> loadPlaylistTracks(policy.collectionId)
            KeepDownloadedCollectionKind.Favorites -> loadFavoriteTracks()
            KeepDownloadedCollectionKind.Album,
            KeepDownloadedCollectionKind.Artist,
            -> throw UnsupportedOperationException()
        }
}

private const val FAVORITE_TRACKS_COLLECTION_ID = "favorite-tracks"
