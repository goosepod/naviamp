package app.naviamp.presentation

import app.naviamp.app.NaviampKeepDownloadedToggleResult
import app.naviamp.app.keepDownloadedReconciliationApplication
import app.naviamp.domain.Track
import app.naviamp.domain.cache.DownloadReplacementRepository
import app.naviamp.domain.cache.DownloadRepository
import app.naviamp.domain.cache.DownloadService
import app.naviamp.domain.cache.KeepDownloadedCollectionPolicy
import app.naviamp.domain.cache.KeepDownloadedRepository
import app.naviamp.domain.cache.ImageCacheRepository
import app.naviamp.domain.cache.isSavedAudioUsable
import app.naviamp.domain.cache.planKeepDownloadedReconciliation
import app.naviamp.domain.cache.shouldRefreshDownloadsAfter
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.FavoriteRepository
import app.naviamp.domain.library.savingHearts

/**
 * Builds Core's complete download feature from portable repository contracts.
 *
 * Hosts provide only native file availability. Download ordering, playback, job behavior, status,
 * retry, storage accounting, and keep-downloaded reconciliation remain in shared code.
 */
fun <DownloadedFile, StoredDownload> repositoryNaviampCoreDownloadServices(
    downloadRepository: DownloadRepository<DownloadedFile, StoredDownload>,
    replacementRepository: DownloadReplacementRepository<DownloadedFile>,
    keepDownloadedRepository: KeepDownloadedRepository,
    artworkCacheRepository: ImageCacheRepository? = null,
    toCoreDownload: (StoredDownload) -> NaviampCoreDownloadedTrack,
    isStoredDownloadAvailable: (StoredDownload) -> Boolean,
    storageStats: () -> NaviampCoreDownloadStorageSnapshot = { NaviampCoreDownloadStorageSnapshot() },
    network: NaviampCoreMobileNetworkPort = NaviampCoreMobileNetworkPort { false },
    favorites: FavoriteRepository? = null,
): NaviampCoreDownloadServices {
    val downloadService = DownloadService(downloadRepository, replacementRepository)
    fun isAvailable(stored: StoredDownload) = isSavedAudioUsable { isStoredDownloadAvailable(stored) }
    val storage = object : NaviampCoreDownloadStoragePort {
        override suspend fun snapshot(sourceId: String): NaviampCoreDownloadStorageSnapshot {
            val downloads = downloadRepository.downloadedTracks(sourceId).map(toCoreDownload)
            return storageStats().copy(downloads = downloads)
        }

        override suspend fun totalDownloadBytes(): Long? = downloadRepository.downloadedAudioBytes()

        override suspend fun availableDownloads(sourceId: String): List<NaviampCoreDownloadedTrack> =
            downloadRepository.downloadedTracks(sourceId).filter(::isAvailable).map(toCoreDownload)
                .filter { it.sizeBytes > 0L }

        override suspend fun pruneMissing(sourceId: String): Int {
            val missing = downloadRepository.downloadedTracks(sourceId).filterNot(::isAvailable).toSet()
            // The lookup removes a row only when its file is gone. A drive that is away keeps its downloads.
            missing.forEach { stored -> downloadRepository.downloadedAudioFile(sourceId, toCoreDownload(stored).track.id) }
            return if (missing.isEmpty()) 0 else missing.size - downloadRepository.downloadedTracks(sourceId).count(missing::contains)
        }

        override suspend fun remove(sourceId: String, track: Track) {
            downloadRepository.removeDownloadedAudio(sourceId, track.id)
            if (downloadRepository.downloadedTracks(sourceId).none { toCoreDownload(it).track.id == track.id }) {
                keepDownloadedRepository.releaseTrackRetention(sourceId, track.id.value)
                keepDownloadedRepository.pruneOrphanedOfflinePlaylists(sourceId, track.id.value)
            }
        }

        override suspend fun deleteAll(sourceId: String): Int {
            val downloads = downloadRepository.downloadedTracks(sourceId)
            downloads.forEach { stored ->
                downloadRepository.removeDownloadedAudio(sourceId, toCoreDownload(stored).track.id)
                val trackId = toCoreDownload(stored).track.id
                if (downloadRepository.downloadedTracks(sourceId).none { toCoreDownload(it).track.id == trackId }) {
                    keepDownloadedRepository.releaseTrackRetention(sourceId, trackId.value)
                }
            }
            keepDownloadedRepository.pruneOrphanedOfflinePlaylists(sourceId)
            return downloads.size
        }
    }
    val transfer = object : NaviampCoreDownloadTransferPort {
        override suspend fun transfer(
            request: NaviampCoreDownloadTransferRequest,
            onStatus: (app.naviamp.domain.cache.DownloadProgressStatus) -> Unit,
            onJobUpdate: (app.naviamp.domain.cache.DownloadJobUpdate) -> Unit,
        ): NaviampCoreDownloadTransferResult {
            val trackedUpdate: (app.naviamp.domain.cache.DownloadJobUpdate) -> Unit = { update ->
                if (request.manualRetention && update is app.naviamp.domain.cache.DownloadJobUpdate.TrackCompleted) {
                    keepDownloadedRepository.retainManualTrack(request.sourceId, update.trackId)
                }
                onJobUpdate(update)
            }
            // They are not saved with the download, and nothing else may have saved them.
            favorites?.let { saved ->
                val hearts = request.tracks.mapNotNull { track -> track.favoritedAtIso8601?.let { track.id.value to it } }.toMap()
                if (hearts.isNotEmpty()) savingHearts(FavoriteKind.Track) { saved.addHearts(request.sourceId, FavoriteKind.Track, hearts) }
            }
            val result = if (request.replaceExisting) {
                downloadService.redownloadTracksWithStatus(
                    sourceId = request.sourceId,
                    provider = request.provider,
                    tracks = request.tracks,
                    quality = request.quality,
                    maxDownloadBytes = request.maxDownloadBytes,
                    isActiveNetworkMobileData = request.isActiveNetworkMobileData,
                    allowMobileDownloads = request.allowMobileDownloads,
                    setStatus = onStatus,
                    onJobUpdate = trackedUpdate,
                )
            } else {
                downloadService.downloadTracksWithStatus(
                    sourceId = request.sourceId,
                    provider = request.provider,
                    tracks = request.tracks,
                    quality = request.quality,
                    maxDownloadBytes = request.maxDownloadBytes,
                    label = request.label,
                    isActiveNetworkMobileData = request.isActiveNetworkMobileData,
                    allowMobileDownloads = request.allowMobileDownloads,
                    includeCompletedCount = request.includeCompletedCount,
                    setStatus = onStatus,
                    onJobUpdate = trackedUpdate,
                )
            }
            return NaviampCoreDownloadTransferResult(shouldRefreshDownloadsAfter(result))
        }

        override suspend fun cacheArtwork(request: NaviampCoreDownloadTransferRequest, savedTracks: List<Track>) {
            artworkCacheRepository?.let { cache -> cacheDownloadedTrackArtwork(request.provider, savedTracks, cache) }
        }
    }
    val keepDownloaded = object : NaviampCoreKeepDownloadedPort {
        override fun savedJobs(sourceId: String) = keepDownloadedRepository.savedDownloadJobs(sourceId)
        override fun saveJob(job: app.naviamp.domain.cache.PersistedDownloadJob) =
            keepDownloadedRepository.saveDownloadJob(job)
        override fun deleteJob(sourceId: String, jobId: String) =
            keepDownloadedRepository.deleteDownloadJob(sourceId, jobId)

        override fun policies(sourceId: String) = keepDownloadedRepository.keepDownloadedPolicies(sourceId)

        override fun toggle(policy: KeepDownloadedCollectionPolicy): NaviampKeepDownloadedToggleResult {
            val existing = keepDownloadedRepository.keepDownloadedPolicy(
                policy.sourceId,
                policy.kind,
                policy.collectionId,
            )
            if (existing != null) {
                keepDownloadedRepository.deleteKeepDownloadedPolicy(
                    existing.sourceId,
                    existing.kind,
                    existing.collectionId,
                )
                return NaviampKeepDownloadedToggleResult.Disabled
            }
            keepDownloadedRepository.upsertKeepDownloadedPolicy(policy)
            return NaviampKeepDownloadedToggleResult.Enable
        }

        override fun reconcile(policy: KeepDownloadedCollectionPolicy, tracks: List<Track>) =
            planKeepDownloadedReconciliation(
                tracks = tracks,
                previousTrackIds = keepDownloadedRepository.keepDownloadedTrackIds(
                    policy.sourceId,
                    policy.kind,
                    policy.collectionId,
                ),
                downloadedTrackIds = downloadRepository.downloadedTracks(policy.sourceId)
                    .mapTo(mutableSetOf()) { toCoreDownload(it).track.id.value },
                managedTrackIds = keepDownloadedRepository.managedKeepDownloadedTrackIds(policy.sourceId),
                trackIdsRequiredByOtherPolicies = keepDownloadedRepository.keepDownloadedPolicies(policy.sourceId)
                    .filterNot { it.kind == policy.kind && it.collectionId == policy.collectionId }
                    .flatMapTo(mutableSetOf()) {
                        keepDownloadedRepository.keepDownloadedTrackIds(it.sourceId, it.kind, it.collectionId)
                    },
                manuallyRetainedTrackIds = keepDownloadedRepository.manuallyRetainedTrackIds(policy.sourceId),
                removeUnneededFiles = policy.removeUnneededFiles,
            ).also { plan ->
                keepDownloadedRepository.replaceKeepDownloadedTrackIds(policy, plan.nextTrackIds)
                keepDownloadedRepository.markManagedKeepDownloadedTracks(
                    policy.sourceId,
                    plan.tracksToDownload.mapTo(mutableSetOf()) { it.id.value },
                )
                plan.trackIdsToRemove.forEach { trackId ->
                    downloadRepository.removeDownloadedAudio(
                        policy.sourceId,
                        app.naviamp.domain.TrackId(trackId),
                    )
                }
                keepDownloadedRepository.unmarkManagedKeepDownloadedTracks(policy.sourceId, plan.trackIdsToRemove)
            }.let { keepDownloadedReconciliationApplication(policy, it) }
    }
    return NaviampCoreDownloadServices(storage, transfer, keepDownloaded, network, offlinePlaylists = keepDownloadedRepository)
}

internal suspend fun cacheDownloadedTrackArtwork(
    provider: app.naviamp.domain.provider.MediaProvider,
    tracks: List<Track>,
    cache: ImageCacheRepository,
) {
    tracks.mapNotNull(Track::coverArtId).distinct().forEach { coverArtId ->
        runCatching {
            val url = provider.coverArtUrl(coverArtId)
            cache.imageBytesForProvider(provider, url) {
                provider.bytesForOwnedUrl(url)
                    ?: throw IllegalStateException("Could not download cover art.")
            }
        }
    }
}
