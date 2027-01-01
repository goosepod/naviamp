package app.naviamp.presentation

import app.naviamp.app.NaviampDownloadJobController
import app.naviamp.app.NaviampKeepDownloadedToggleResult
import app.naviamp.app.naviampDownloadPreflightStatus
import app.naviamp.app.naviampKeepDownloadedFavoritesPolicy
import app.naviamp.app.naviampKeepDownloadedPlaylistPolicy
import app.naviamp.app.naviampKeepDownloadedAlbumPolicy
import app.naviamp.app.naviampKeepDownloadedArtistPolicy
import app.naviamp.domain.Playlist
import app.naviamp.domain.AlbumId
import app.naviamp.domain.ArtistId
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.cache.DownloadJobUpdate
import app.naviamp.domain.cache.DownloadJobStatus
import app.naviamp.domain.cache.DownloadJobItemStatus
import app.naviamp.domain.cache.DownloadBudgetEstimate
import app.naviamp.domain.cache.estimateDownloadBudget
import app.naviamp.ui.NaviampDownloadBudgetPromptUi
import app.naviamp.domain.cache.PersistedDownloadJob
import app.naviamp.domain.cache.storedAudioQualityKey
import app.naviamp.domain.cache.toStoredAudioQuality
import app.naviamp.domain.cache.updated
import app.naviamp.domain.cache.CollectionDownloadPlanningResult
import app.naviamp.domain.cache.planAlbumDownload
import app.naviamp.domain.cache.planArtistDownload
import app.naviamp.domain.cache.KeepDownloadedCollectionPolicy
import app.naviamp.domain.cache.KeepDownloadedCollectionKind
import app.naviamp.domain.cache.EmptyOfflinePlaylistRepository
import app.naviamp.domain.cache.OfflinePlaylistRepository
import app.naviamp.domain.cache.OfflinePlaylistRetention
import app.naviamp.domain.cache.OfflinePlaylistSnapshot
import app.naviamp.domain.cache.ArtistAlbumScope
import app.naviamp.domain.cache.downloadedAudioQualityLabel
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.settings.downloadStreamQuality
import app.naviamp.domain.provider.effectiveDownloadQuality
import app.naviamp.ui.DownloadedTrackAction
import app.naviamp.ui.DownloadedTrackActionRequest
import app.naviamp.ui.KeepDownloadedActionValue
import app.naviamp.ui.NaviampDownloadedTrackUi
import app.naviamp.ui.NaviampCollectionDownloadKind
import app.naviamp.ui.NaviampCollectionDownloadPreviewError
import app.naviamp.ui.NaviampCollectionDownloadPreviewUi
import app.naviamp.ui.NaviampOfflineDashboardUi
import app.naviamp.ui.NaviampDownloadsCollection
import app.naviamp.ui.NaviampDownloadsStatus
import app.naviamp.domain.cache.DownloadBlockReason
import app.naviamp.ui.toDownloadJobUi
import app.naviamp.ui.toDownloadedTrackUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Owns Downloads/offline state, jobs, actions, playlist mutations, and keep-downloaded policy.
 *
 * Hosts implement only storage, transfer, and network detection. Core composition supplies the
 * shared playback transaction; hosts do not construct a second Downloads action graph or choose
 * product behavior.
 */
class NaviampCoreDownloadsController(
    private val scope: CoroutineScope,
    private val stateStore: NaviampCoreStateStore,
    private val providerSource: NaviampCoreMediaProviderSource,
    private val storage: NaviampCoreDownloadStoragePort,
    private val transfer: NaviampCoreDownloadTransferPort,
    private val keepDownloaded: NaviampCoreKeepDownloadedPort,
    private val playback: NaviampCoreDownloadedPlaybackPort,
    private val network: NaviampCoreMobileNetworkPort = NaviampCoreMobileNetworkPort { false },
    private val offlinePlaylists: OfflinePlaylistRepository = EmptyOfflinePlaylistRepository,
    /** Returns when the hearts of saved tracks are no longer only with their downloads. */
    private val awaitSavedHearts: suspend () -> Unit = {},
    /** A playlist's songs changed and the result was not read; Add to playlists must read it again. */
    private val onPlaylistContentsChanged: (app.naviamp.domain.provider.MediaProvider, String) -> Unit = { _, _ -> },
) : NaviampCoreCommandController {
    private var downloadedTracks = emptyList<NaviampCoreDownloadedTrack>()
    /** Hearts changed since the last snapshot was begun, which can be from before them. */
    private val favoritesSinceSnapshot = mutableMapOf<TrackId, String?>()
    private var policies = emptyList<KeepDownloadedCollectionPolicy>()
    private var pendingCollection: PendingCollectionDownload? = null
    private var pendingRemoval: KeepDownloadedCollectionPolicy? = null
    private var pendingArtistRequest: PendingArtistRequest? = null
    private var pendingBudget: PendingBudgetDownload? = null
    private var jobs = emptyList<app.naviamp.domain.cache.DownloadJob>()
    private val mutableDownloading = MutableStateFlow(false)
    /** Whether a download from any server is queued or running; the published jobs cover only the current server. */
    val downloading: StateFlow<Boolean> = mutableDownloading.asStateFlow()
    private var snapshotGeneration = 0L
    private val jobSources = mutableMapOf<String, String>()
    private val persistedJobs = mutableMapOf<String, PersistedDownloadJob>()
    private val runningJobs = mutableMapOf<String, RunningJob>()
    private val jobController = NaviampDownloadJobController(
        jobs = { jobs },
        setJobs = { updated ->
            jobs = updated
            val currentIds = updated.mapTo(mutableSetOf()) { it.id }
            persistedJobs.keys.toList().filterNot { it in currentIds }.forEach { id ->
                val saved = persistedJobs.remove(id) ?: return@forEach
                runCatching { keepDownloaded.deleteJob(saved.sourceId, id) }
                    .onFailure { publishStatus(NaviampDownloadsStatus.KeepFailed(NaviampDownloadsCollection.Named(saved.job.label), it.message)) }
            }
            updated.forEach { job ->
                persistedJobs[job.id]?.let { saved ->
                    val replacement = saved.copy(job = job)
                    persistedJobs[job.id] = replacement
                    runCatching { keepDownloaded.saveJob(replacement) }
                        .onFailure { publishStatus(NaviampDownloadsStatus.KeepFailed(NaviampDownloadsCollection.Named(job.label), it.message)) }
                }
            }
            jobSources.keys.retainAll(updated.map { it.id }.toSet())
            publishJobs()
        },
    )

    /** The user changed the heart of [track], and it is saved. */
    fun trackFavoriteChanged(track: Track) {
        favoritesSinceSnapshot[track.id] = track.favoritedAtIso8601
        if (downloadedTracks.none { it.track.id == track.id }) return
        downloadedTracks = downloadedTracks.withNewerFavorites()
        publishDownloadedTracks()
    }

    private fun List<NaviampCoreDownloadedTrack>.withNewerFavorites() = map { download ->
        val id = download.track.id
        if (id !in favoritesSinceSnapshot) download
        else download.copy(track = download.track.copy(favoritedAtIso8601 = favoritesSinceSnapshot[id]))
    }

    fun resetForSourceChange() {
        snapshotGeneration++
        favoritesSinceSnapshot.clear()
        downloadedTracks = emptyList()
        policies = emptyList()
        pendingCollection = null
        pendingRemoval = null
        pendingArtistRequest = null
        val declined = pendingBudget
        pendingBudget = null
        stateStore.updateShell { shell -> shell.copy(downloads = app.naviamp.ui.NaviampDownloadsScreenUi()) }
        declined?.onDeclined?.invoke()
    }

    /** Stops the downloads of a server that is about to be deleted, and returns once none is running. */
    suspend fun stopForServerDeletion(sourceIds: Set<String>) {
        jobs.filter { it.canCancel && jobSources[it.id] in sourceIds }.forEach { jobController.cancel(it.id) }
        // A finished job may still be saving artwork; it is no longer listed.
        runningJobs.values.filter { it.sourceId in sourceIds }.forEach { it.job.cancelAndJoin() }
    }

    /** [deleted] tells whether the server is gone with its saved jobs, or stays with its downloads stopped. */
    fun serverDeletionFinished(sourceIds: Set<String>, deleted: Boolean) {
        if (deleted) {
            val gone = jobSources.filterValues { it in sourceIds }.keys.toList()
            // Their rows went with the server, so there is nothing left to delete.
            persistedJobs -= gone
            gone.forEach(jobController::dismiss)
        }
        publishJobs()
        val sourceId = currentSourceId()?.takeIf { !deleted && it in sourceIds } ?: return
        // The stopped downloads may have saved some tracks.
        scope.launch { runCatching { loadSnapshot(sourceId) } }
    }

    override fun dispatch(command: NaviampCoreCommand): NaviampCoreImmediateCommandResult =
        if (command is NaviampCoreCommand.Downloads) NaviampCoreImmediateCommandResult.Deferred
        else NaviampCoreImmediateCommandResult.Unhandled

    override suspend fun execute(command: NaviampCoreCommand): NaviampCoreCommandResult? {
        when (command) {
            is NaviampCoreCommand.Downloads.PrepareAlbum ->
                prepareCollection(KeepDownloadedCollectionKind.Album, command.id, command.title)
            is NaviampCoreCommand.Downloads.PrepareArtist ->
                prepareCollection(KeepDownloadedCollectionKind.Artist, command.id, command.title)
            is NaviampCoreCommand.Downloads.ChangeArtistScope -> changeArtistScope(command.scope)
            NaviampCoreCommand.Downloads.ConfirmCollection -> confirmCollection()
            is NaviampCoreCommand.Downloads.StopCollection -> stopKeepingCollection(command.removeUnneededFiles)
            NaviampCoreCommand.Downloads.DismissCollection -> dismissCollection()
            NaviampCoreCommand.Downloads.DownloadWhatFits -> downloadWhatFits()
            NaviampCoreCommand.Downloads.DismissBudget -> dismissBudget()
            is NaviampCoreCommand.Downloads.TrackAction -> executeTrackAction(command.request)
            is NaviampCoreCommand.Downloads.CancelJob -> cancel(command.id)
            is NaviampCoreCommand.Downloads.RetryJob -> retry(command.id)
            NaviampCoreCommand.Downloads.Refresh -> refresh()
            NaviampCoreCommand.Downloads.ToggleKeepFavorites -> toggleKeepFavorites()
            NaviampCoreCommand.Downloads.DeleteAll -> deleteAll()
            else -> return null
        }
        return NaviampCoreCommandResult.Completed
    }

    private suspend fun prepareCollection(
        kind: KeepDownloadedCollectionKind,
        id: String,
        title: String,
        artistScope: ArtistAlbumScope = ArtistAlbumScope.FavoriteAlbums,
    ) {
        val sourceId = sourceIdOrPublish() ?: return
        val provider = providerOrPublish() ?: return
        dismissCollection()
        val policy = when (kind) {
            KeepDownloadedCollectionKind.Album -> naviampKeepDownloadedAlbumPolicy(sourceId, id, title)
            KeepDownloadedCollectionKind.Artist -> naviampKeepDownloadedArtistPolicy(sourceId, id, title, artistScope)
            else -> return
        }
        if (keepDownloaded.policies(sourceId).any { it.kind == kind && it.collectionId == id }) {
            pendingRemoval = policy
            stateStore.updateShell { shell ->
                shell.copy(downloads = shell.downloads.copy(collectionRemoval =
                    app.naviamp.ui.NaviampCollectionDownloadRemovalUi(title,
                        if (kind == KeepDownloadedCollectionKind.Album) NaviampCollectionDownloadKind.Album
                        else NaviampCollectionDownloadKind.Artist)))
            }
            return
        }
        if (kind == KeepDownloadedCollectionKind.Artist) pendingArtistRequest = PendingArtistRequest(sourceId, id, title)
        if (!loadSnapshot(sourceId)) return
        val planned = runCatching { planSubscribedCollection(policy, provider) }
            .getOrElse { CollectionDownloadPlanningResult.Unsupported }
        val uiKind = if (kind == KeepDownloadedCollectionKind.Album) {
            NaviampCollectionDownloadKind.Album
        } else {
            NaviampCollectionDownloadKind.Artist
        }
        val preview = when (planned) {
            is CollectionDownloadPlanningResult.Ready -> planned.plan.let { plan ->
                // The same reservations as other downloads: every source's saved music and running jobs.
                val budget = estimateAgainstBudget(sourceId, plan.tracks) ?: plan.budget
                if (currentSourceId() != sourceId) return
                if (plan.tracks.isNotEmpty() && budget.fits) {
                    pendingCollection = PendingCollectionDownload(policy, plan.tracks)
                }
                NaviampCollectionDownloadPreviewUi(
                    title = title,
                    kind = uiKind,
                    artistAlbumScope = artistScope.takeIf { kind == KeepDownloadedCollectionKind.Artist },
                    albumCount = plan.albumCount,
                    trackCount = plan.tracks.size,
                    alreadyDownloadedCount = plan.alreadyDownloadedCount,
                    estimatedNewBytes = budget.estimatedBytes,
                    assumedTrackCount = budget.assumedTrackCount,
                    remainingBudgetBytes = budget.remainingBudgetBytes,
                    error = when {
                        plan.tracks.isEmpty() -> NaviampCollectionDownloadPreviewError.Empty
                        !budget.fits -> NaviampCollectionDownloadPreviewError.StorageLimit
                        else -> null
                    },
                )
            }
            is CollectionDownloadPlanningResult.TooLarge -> NaviampCollectionDownloadPreviewUi(
                title, uiKind, artistAlbumScope = artistScope.takeIf { kind == KeepDownloadedCollectionKind.Artist },
                error = NaviampCollectionDownloadPreviewError.TooLarge,
            )
            CollectionDownloadPlanningResult.Unsupported -> NaviampCollectionDownloadPreviewUi(
                title, uiKind, artistAlbumScope = artistScope.takeIf { kind == KeepDownloadedCollectionKind.Artist },
                error = NaviampCollectionDownloadPreviewError.Unsupported,
            )
        }
        stateStore.updateShell { shell ->
            shell.copy(downloads = shell.downloads.copy(collectionPreview = preview))
        }
    }

    private suspend fun changeArtistScope(scope: ArtistAlbumScope) {
        val request = pendingArtistRequest ?: return
        if (request.sourceId != currentSourceId()) return dismissCollection()
        if (stateStore.state.value.shell.downloads.collectionPreview?.artistAlbumScope == scope) return
        prepareCollection(KeepDownloadedCollectionKind.Artist, request.id, request.title, scope)
    }

    private fun confirmCollection() {
        val pending = pendingCollection ?: return dismissCollection()
        dismissCollection()
        if (currentSourceId() != pending.policy.sourceId) return
        if (keepDownloaded.policies(pending.policy.sourceId).any {
                it.kind == pending.policy.kind && it.collectionId == pending.policy.collectionId
            }) return
        if (keepDownloaded.toggle(pending.policy) == NaviampKeepDownloadedToggleResult.Enable) {
            reconcilePolicy(pending.policy, pending.tracks)
        }
    }

    private fun dismissCollection() {
        pendingCollection = null
        pendingRemoval = null
        pendingArtistRequest = null
        stateStore.updateShell { shell ->
            shell.copy(downloads = shell.downloads.copy(collectionPreview = null, collectionRemoval = null))
        }
    }

    private suspend fun stopKeepingCollection(removeUnneededFiles: Boolean) {
        val policy = pendingRemoval ?: return dismissCollection()
        dismissCollection()
        if (currentSourceId() != policy.sourceId) return
        if (keepDownloaded.policies(policy.sourceId).none {
                it.kind == policy.kind && it.collectionId == policy.collectionId
            }) return
        if (removeUnneededFiles) {
            runCatching { keepDownloaded.reconcile(policy.copy(removeUnneededFiles = true), emptyList()) }
                .onFailure { publishStatus(NaviampDownloadsStatus.CollectionRefreshFailed(policy.collection(), it.message)); return }
        }
        if (keepDownloaded.toggle(policy) == NaviampKeepDownloadedToggleResult.Disabled) {
            reloadPolicies(policy.sourceId)
            if (removeUnneededFiles) loadSnapshot(policy.sourceId)
            publishStatus(NaviampDownloadsStatus.StoppedKeeping(policy.collection()))
        }
    }

    private class RunningJob(val sourceId: String, val job: Job)

    private data class PendingCollectionDownload(
        val policy: KeepDownloadedCollectionPolicy,
        val tracks: List<Track>,
    )

    private data class PendingArtistRequest(val sourceId: String, val id: String, val title: String)

    /** A download waiting on the budget prompt; [onDeclined] reports that nothing was started. */
    private class PendingBudgetDownload(
        val sourceId: String,
        val startWhatFits: () -> Unit,
        val onDeclined: () -> Unit,
    )

    /**
     * How [tracks] from [sourceId] compare with the download budget, or null when no estimate can be made.
     *
     * Capacity matches the writer's storage limit: saved downloads from every source count, and so does
     * music running jobs are still saving, each priced at its own job's quality. Only tracks from
     * [sourceId] that are saved or being saved cost nothing again.
     */
    private suspend fun estimateAgainstBudget(sourceId: String, tracks: List<Track>): DownloadBudgetEstimate? {
        val provider = providerSource.current() ?: return null
        val shell = stateStore.state.value.shell
        val quality = provider.capabilities.effectiveDownloadQuality(shell.playback.settings.downloadStreamQuality())
        val saved = runCatching { storage.snapshot(sourceId).downloads }.getOrElse { return null }
        val usedBytes = runCatching { storage.totalDownloadBytes() }.getOrNull()
            ?: saved.sumOf(NaviampCoreDownloadedTrack::sizeBytes)
        val reservedIds = saved.mapTo(mutableSetOf()) { it.track.id }
        var inFlightBytes = 0L
        jobs.filter { it.canCancel }.forEach { job ->
            val persisted = persistedJobs[job.id]
            val sameSource = (jobSources[job.id] ?: persisted?.sourceId) == sourceId
            val jobQuality = persisted?.qualityKey?.toStoredAudioQuality() ?: quality
            val outstanding = job.items.filter { it.status != DownloadJobItemStatus.Completed }.map { it.track }
            inFlightBytes += estimateDownloadBudget(outstanding, jobQuality,
                if (sameSource) reservedIds.toSet() else emptySet(), 0L, Long.MAX_VALUE).estimatedBytes
            if (sameSource) outstanding.mapTo(reservedIds, Track::id)
        }
        return estimateDownloadBudget(
            tracks = tracks,
            quality = quality,
            downloadedTrackIds = reservedIds,
            currentDownloadBytes = usedBytes + inFlightBytes,
            maxDownloadBytes = shell.cache.settings.maxDownloadBytes,
        )
    }

    /**
     * The prompt to show before downloading [tracks] from [sourceId], or null when they are expected
     * to fit. An estimate that cannot be made never blocks.
     */
    private suspend fun budgetPromptFor(
        sourceId: String,
        subject: NaviampDownloadsCollection,
        tracks: List<Track>,
        allowPartial: Boolean,
    ): NaviampDownloadBudgetPromptUi? {
        val estimate = estimateAgainstBudget(sourceId, tracks) ?: return null
        if (estimate.fits) return null
        return NaviampDownloadBudgetPromptUi(
            subject = subject,
            newTrackCount = estimate.newTrackCount,
            estimatedBytes = estimate.estimatedBytes,
            assumedTrackCount = estimate.assumedTrackCount,
            remainingBudgetBytes = estimate.remainingBudgetBytes,
            fittingTrackCount = estimate.fittingTrackCount,
            allowPartial = allowPartial,
            offersSaveWhatFits = allowPartial && estimate.worthSavingWhatFits,
        )
    }

    private fun showBudgetPrompt(prompt: NaviampDownloadBudgetPromptUi, pending: PendingBudgetDownload) {
        val replaced = pendingBudget
        pendingBudget = pending
        stateStore.updateShell { shell -> shell.copy(downloads = shell.downloads.copy(budgetPrompt = prompt)) }
        replaced?.onDeclined?.invoke()
    }

    /** Saves in request order; the storage limit stops the job at the first track that no longer fits. */
    private fun downloadWhatFits() {
        val pending = takePendingBudget() ?: return
        if (currentSourceId() == pending.sourceId) pending.startWhatFits() else pending.onDeclined()
    }

    private fun dismissBudget() {
        takePendingBudget()?.onDeclined?.invoke()
    }

    private fun takePendingBudget(): PendingBudgetDownload? {
        val pending = pendingBudget
        pendingBudget = null
        stateStore.updateShell { shell -> shell.copy(downloads = shell.downloads.copy(budgetPrompt = null)) }
        return pending
    }

    suspend fun refresh(status: NaviampDownloadsStatus? = null, reconcile: Boolean = true) {
        val sourceId = sourceIdOrPublish() ?: return
        runCatching {
            coroutineScope {
                val hearts = launch(start = CoroutineStart.UNDISPATCHED) { awaitSavedHearts() }
                // That takes a while once, after an update of the app. The downloads show meanwhile, without their hearts.
                if (!hearts.isCompleted) loadSnapshot(sourceId)
            }
            if (currentSourceId() != sourceId) return
            val removed = storage.pruneMissing(sourceId)
            if (!loadSnapshot(sourceId)) return
            restoreSavedJobs(sourceId)
            publishStatus(status ?: if (removed == 0) NaviampDownloadsStatus.UpToDate else NaviampDownloadsStatus.RemovedMissing(removed))
            if (reconcile) reconcilePolicies(sourceId)
        }.onFailure { cause ->
            if (currentSourceId() == sourceId) publishStatus(NaviampDownloadsStatus.RefreshFailed(cause.message))
        }
    }

    fun downloadTracks(
        label: String,
        tracks: List<Track>,
        replaceExisting: Boolean = false,
        includeCompletedCount: Boolean = true,
        manualRetention: Boolean = true,
        qualityOverride: app.naviamp.domain.StreamQuality? = null,
        keptCollectionKind: KeepDownloadedCollectionKind? = null,
        onFinished: (NaviampCoreDownloadOutcome) -> Unit = {},
    ): Boolean {
        val notStarted = startDownload(label, tracks, replaceExisting, includeCompletedCount, manualRetention,
            qualityOverride, keptCollectionKind, onFinished)
        notStarted?.let(onFinished)
        return notStarted == null
    }

    /**
     * A download the user asked for: when it is not expected to fit the download budget, the
     * user chooses first, and [onFinished] reports [NaviampCoreDownloadOutcome.Cancelled] if they decline.
     */
    fun requestDownload(
        label: String,
        tracks: List<Track>,
        onFinished: (NaviampCoreDownloadOutcome) -> Unit = {},
    ) {
        val start = { downloadTracks(label, tracks, includeCompletedCount = false, onFinished = onFinished) }
        // The tracks belong to the server active now; a later switch must not save them from another one.
        val sourceId = currentSourceId() ?: return run { start() }
        scope.launch {
            val prompt = budgetPromptFor(sourceId, NaviampDownloadsCollection.Named(label), tracks, allowPartial = true)
            when {
                currentSourceId() != sourceId -> onFinished(NaviampCoreDownloadOutcome.Cancelled)
                prompt == null -> start()
                else -> showBudgetPrompt(prompt, PendingBudgetDownload(sourceId, { start() }) {
                    onFinished(NaviampCoreDownloadOutcome.Cancelled)
                })
            }
        }
    }

    private fun startDownload(
        label: String,
        tracks: List<Track>,
        replaceExisting: Boolean,
        includeCompletedCount: Boolean,
        manualRetention: Boolean,
        qualityOverride: app.naviamp.domain.StreamQuality?,
        keptCollectionKind: KeepDownloadedCollectionKind?,
        onFinished: (NaviampCoreDownloadOutcome) -> Unit,
    ): NaviampCoreDownloadOutcome? {
        val provider = providerSource.current()
        val sourceId = currentSourceId()
        val playbackSettings = stateStore.state.value.shell.playback.settings
        val isMobile = network.isActiveNetworkMobileData()
        val blocked = naviampDownloadPreflightStatus(
            providerAvailable = provider != null,
            sourceId = sourceId,
            isActiveNetworkMobileData = isMobile,
            allowMobileDownloads = playbackSettings.allowMobileDownloads,
        )
        if (blocked != null) {
            publishStatus(blocked.status())
            return NaviampCoreDownloadOutcome.Failed(
                if (provider != null && sourceId != null) NaviampCoreDownloadFailure.MobileDataDisabled
                else NaviampCoreDownloadFailure.Other,
            )
        }
        val job = jobController.create(label, tracks, replaceExisting, manualRetention, sourceId, keptCollectionKind)
        if (job == null) {
            publishStatus(NaviampDownloadsStatus.NoTracksToDownload)
            return NaviampCoreDownloadOutcome.Completed
        }
        val activeProvider = requireNotNull(provider)
        val activeSourceId = requireNotNull(sourceId)
        val quality = qualityOverride ?: activeProvider.capabilities.effectiveDownloadQuality(
            playbackSettings.downloadStreamQuality(),
        )
        val saved = PersistedDownloadJob(
            sourceId = activeSourceId,
            job = job,
            qualityKey = quality.storedAudioQualityKey(),
            replaceExisting = replaceExisting,
            manualRetention = manualRetention,
            includeCompletedCount = includeCompletedCount,
        )
        persistedJobs[job.id] = saved
        runCatching { keepDownloaded.saveJob(saved) }.onFailure { cause ->
            persistedJobs.remove(job.id)
            jobController.dismiss(job.id)
            publishStatus(NaviampDownloadsStatus.KeepFailed(NaviampDownloadsCollection.Named(label), cause.message))
            return NaviampCoreDownloadOutcome.Failed(NaviampCoreDownloadFailure.Other)
        }
        jobSources[job.id] = activeSourceId
        publishJobs()
        val running = scope.launch {
            try {
                val request = NaviampCoreDownloadTransferRequest(
                    label = label,
                    tracks = tracks,
                    sourceId = activeSourceId,
                    provider = activeProvider,
                    quality = quality,
                    maxDownloadBytes = stateStore.state.value.shell.cache.settings.maxDownloadBytes,
                    replaceExisting = replaceExisting,
                    allowMobileDownloads = playbackSettings.allowMobileDownloads,
                    isActiveNetworkMobileData = isMobile,
                    includeCompletedCount = includeCompletedCount,
                    manualRetention = manualRetention,
                )
                val savedTrackIds = mutableSetOf<String>()
                val result = transfer.transfer(
                    request = request,
                    onStatus = { message ->
                        if (currentSourceId() == activeSourceId) publishStatus(NaviampDownloadsStatus.Run(message))
                    },
                    onJobUpdate = { update ->
                        if (update is DownloadJobUpdate.TrackCompleted) savedTrackIds += update.trackId
                        jobController.update(job.id, update)
                    },
                )
                // A failed refresh is reported after artwork is cached; a retry only fetches unfinished tracks.
                var refreshFailure: Throwable? = null
                if (result.refreshDownloads && currentSourceId() == activeSourceId) {
                    try {
                        loadSnapshot(activeSourceId)
                    } catch (cause: Throwable) {
                        if (cause is kotlinx.coroutines.CancellationException) throw cause
                        refreshFailure = cause
                    }
                }
                // Artwork comes after the refresh so the Downloads totals never wait on cover fetches.
                val savedTracks = tracks.filter { it.id.value in savedTrackIds }.distinctBy(Track::id)
                if (savedTracks.isNotEmpty()) transfer.cacheArtwork(request, savedTracks)
                refreshFailure?.let { throw it }
            } catch (cause: Throwable) {
                if (cause is kotlinx.coroutines.CancellationException) throw cause
                jobController.update(job.id, DownloadJobUpdate.Failed(null, cause.message))
                if (currentSourceId() == activeSourceId) publishStatus(NaviampDownloadsStatus.DownloadFailed(label, cause.message))
            } finally {
                jobController.complete(job.id)
                runningJobs.remove(job.id)
            }
        }
        runningJobs[job.id] = RunningJob(activeSourceId, running)
        // Completion also covers a job cancelled before its body started running.
        running.invokeOnCompletion { cause -> onFinished(downloadOutcome(job.id, cause)) }
        jobController.registerCancellation(job.id, running::cancel)
        return null
    }

    private fun downloadOutcome(jobId: String, cause: Throwable?): NaviampCoreDownloadOutcome {
        val job = jobs.firstOrNull { it.id == jobId }
        return when {
            cause is kotlinx.coroutines.CancellationException || job?.status == DownloadJobStatus.Cancelled ->
                NaviampCoreDownloadOutcome.Cancelled
            // Completed jobs leave the list as soon as they finish.
            job == null || job.status == DownloadJobStatus.Completed -> NaviampCoreDownloadOutcome.Completed
            else -> NaviampCoreDownloadOutcome.Failed(
                reason = downloadFailureFromMessage(job.items.firstNotNullOfOrNull { it.failureMessage }),
                savedCount = job.completedCount,
                totalCount = job.totalCount,
            )
        }
    }

    /**
     * Adapter used by the Core playlist transaction graph; hosts never interpret [option].
     * [onFinished] runs once the started download completes, fails or is cancelled, or at once
     * when nothing was started.
     */
    suspend fun downloadPlaylist(
        playlist: Playlist,
        tracks: List<Track>,
        option: String?,
        onFinished: suspend (NaviampCoreDownloadOutcome) -> Unit = {},
    ) {
        val finished: (NaviampCoreDownloadOutcome) -> Unit = { outcome -> scope.launch { onFinished(outcome) } }
        val subject = NaviampDownloadsCollection.Named(playlist.name)
        if (option != KeepDownloadedActionValue) {
            // Starting a job would finish at once and clear the status, leaving no feedback at all.
            if (allAlreadyDownloaded(tracks)) return startPlaylistDownload(playlist, tracks, alreadyDownloaded = true, finished)
            val sourceId = currentSourceId()
                ?: return startPlaylistDownload(playlist, tracks, alreadyDownloaded = false, finished)
            val prompt = budgetPromptFor(sourceId, subject, tracks, allowPartial = true)
            if (currentSourceId() != sourceId) return finished(NaviampCoreDownloadOutcome.Cancelled)
            if (prompt == null) return startPlaylistDownload(playlist, tracks, alreadyDownloaded = false, finished)
            showBudgetPrompt(prompt, PendingBudgetDownload(sourceId, {
                startPlaylistDownload(playlist, tracks, alreadyDownloaded = false, finished)
            }) { finished(NaviampCoreDownloadOutcome.Cancelled) })
            return
        }
        val sourceId = sourceIdOrPublish() ?: return onFinished(NaviampCoreDownloadOutcome.Failed(NaviampCoreDownloadFailure.Other))
        val policy = naviampKeepDownloadedPlaylistPolicy(sourceId, playlist)
        val alreadyKept = keepDownloaded.policies(sourceId).any { it.kind == policy.kind && it.collectionId == policy.collectionId }
        if (!alreadyKept) {
            val prompt = budgetPromptFor(sourceId, subject, tracks, allowPartial = false)
            if (currentSourceId() != sourceId) return finished(NaviampCoreDownloadOutcome.Cancelled)
            if (prompt != null) {
                showBudgetPrompt(prompt, PendingBudgetDownload(sourceId, {}) { finished(NaviampCoreDownloadOutcome.Cancelled) })
                return
            }
        }
        if (keepDownloaded.toggle(policy) == NaviampKeepDownloadedToggleResult.Disabled) {
            runCatching { offlinePlaylists.deleteOfflinePlaylist(sourceId, playlist.id) }
            reloadPolicies(sourceId)
            publishStatus(NaviampDownloadsStatus.StoppedKeeping(subject))
            onFinished(NaviampCoreDownloadOutcome.Completed)
        } else {
            saveOfflinePlaylist(sourceId, playlist, tracks, OfflinePlaylistRetention.KeepDownloaded)
            reconcilePolicy(policy, tracks, finished)
        }
    }

    private fun startPlaylistDownload(
        playlist: Playlist,
        tracks: List<Track>,
        alreadyDownloaded: Boolean,
        finished: (NaviampCoreDownloadOutcome) -> Unit,
    ) {
        val notStarted = if (alreadyDownloaded) NaviampCoreDownloadOutcome.AlreadyDownloaded
        else startDownload(playlist.name, tracks, replaceExisting = false, includeCompletedCount = true,
            manualRetention = true, qualityOverride = null, keptCollectionKind = null, onFinished = finished)
        // A blocked start downloads nothing, so it must not create an offline copy.
        if (notStarted == null || notStarted == NaviampCoreDownloadOutcome.Completed ||
            notStarted == NaviampCoreDownloadOutcome.AlreadyDownloaded) {
            currentSourceId()?.let { sourceId ->
                val kept = keepDownloaded.policies(sourceId).any { it.isPlaylistPolicy() && it.collectionId == playlist.id }
                saveOfflinePlaylist(sourceId, playlist, tracks,
                    if (kept) OfflinePlaylistRetention.KeepDownloaded else OfflinePlaylistRetention.Manual)
            }
        }
        notStarted?.let(finished)
    }

    private suspend fun allAlreadyDownloaded(tracks: List<Track>): Boolean {
        if (tracks.isEmpty()) return false
        val sourceId = currentSourceId() ?: return false
        val saved = runCatching { storage.availableDownloads(sourceId) ?: storage.snapshot(sourceId).downloads }
            .getOrNull() ?: return false
        val savedIds = saved.mapTo(mutableSetOf()) { it.track.id }
        return tracks.all { it.id in savedIds }
    }

    private fun saveOfflinePlaylist(
        sourceId: String,
        playlist: Playlist,
        tracks: List<Track>,
        retention: OfflinePlaylistRetention,
    ) {
        runCatching { offlinePlaylists.saveOfflinePlaylist(OfflinePlaylistSnapshot(sourceId, playlist, tracks, retention)) }
    }

    /** Subscriptions refresh saved membership only after a successful read; a failure keeps the last copy. */
    private fun refreshKeptPlaylistSnapshot(policy: KeepDownloadedCollectionPolicy, tracks: List<Track>) {
        if (!policy.isPlaylistPolicy()) return
        val saved = runCatching { offlinePlaylists.offlinePlaylist(policy.sourceId, policy.collectionId) }.getOrNull()
        val playlist = saved?.playlist ?: Playlist(
            id = policy.collectionId,
            name = policy.name,
            trackCount = tracks.size,
            isSmart = policy.kind == KeepDownloadedCollectionKind.SmartPlaylist,
        )
        if (saved == null || saved.retention != OfflinePlaylistRetention.KeepDownloaded || saved.needsRefresh(playlist, tracks)) {
            saveOfflinePlaylist(policy.sourceId, playlist, tracks, OfflinePlaylistRetention.KeepDownloaded)
        }
    }

    private fun KeepDownloadedCollectionPolicy.isPlaylistPolicy() =
        kind == KeepDownloadedCollectionKind.Playlist || kind == KeepDownloadedCollectionKind.SmartPlaylist

    /** Reconciles a changed server playlist immediately when Core is watching it. */
    suspend fun playlistTracksChanged(playlistId: String) {
        val sourceId = currentSourceId() ?: return
        val policy = keepDownloaded.policies(sourceId).firstOrNull { candidate ->
            candidate.collectionId == playlistId &&
                candidate.kind in setOf(
                    KeepDownloadedCollectionKind.Playlist,
                    KeepDownloadedCollectionKind.SmartPlaylist,
                )
        } ?: return
        val provider = providerSource.current() ?: return
        val result = runCatching { provider.playlistTracks(playlistId) }
        if (currentSourceId() != sourceId) return
        result
            .onSuccess { tracks ->
                refreshKeptPlaylistSnapshot(policy, tracks)
                reconcilePolicy(policy, tracks)
            }
            .onFailure { publishStatus(NaviampDownloadsStatus.CollectionRefreshFailed(policy.collection(), it.message)) }
    }

    private suspend fun executeTrackAction(request: DownloadedTrackActionRequest) {
        val download = downloadedTracks.firstOrNull { it.storageId == request.download.id }
        if (download == null) {
            publishStatus(NaviampDownloadsStatus.TrackUnavailable)
            return
        }
        when (request.action) {
            DownloadedTrackAction.Select -> playback.play(downloadedTracks.map { it.track }, downloadedTracks.indexOf(download))
            DownloadedTrackAction.AddToPlaylist -> addToPlaylist(download.track, request.playlistChoice?.id)
            DownloadedTrackAction.CreatePlaylistAndAdd -> createPlaylist(download.track, request.playlistName)
            DownloadedTrackAction.Remove -> remove(download)
        }
    }

    private suspend fun addToPlaylist(track: Track, playlistId: String?) {
        val provider = playlistEditProviderOrPublish() ?: return
        if (playlistId.isNullOrBlank()) {
            publishStatus(NaviampDownloadsStatus.ChoosePlaylist)
            return
        }
        runCatching { provider.addTracksToPlaylist(playlistId, listOf(track.id)) }
            .onSuccess {
                onPlaylistContentsChanged(provider, playlistId)
                playlistTracksChanged(playlistId)
                publishStatus(NaviampDownloadsStatus.AddedToPlaylist(track.title))
            }
            .onFailure { publishStatus(NaviampDownloadsStatus.AddToPlaylistFailed(it.message)) }
    }

    private suspend fun createPlaylist(track: Track, requestedName: String?) {
        val provider = playlistEditProviderOrPublish() ?: return
        val name = requestedName?.trim().orEmpty()
        if (name.isEmpty()) {
            publishStatus(NaviampDownloadsStatus.PlaylistNameBlank)
            return
        }
        runCatching { provider.createPlaylist(name, listOf(track.id)) }
            .onSuccess { publishStatus(NaviampDownloadsStatus.PlaylistCreated(name)) }
            .onFailure { publishStatus(NaviampDownloadsStatus.CreatePlaylistFailed(it.message)) }
    }

    private suspend fun remove(download: NaviampCoreDownloadedTrack) {
        val sourceId = sourceIdOrPublish() ?: return
        runCatching { storage.remove(sourceId, download.track) }
            .onSuccess {
                if (loadSnapshot(sourceId)) {
                    publishStatus(NaviampDownloadsStatus.Removed(download.track.title))
                }
            }
            .onFailure { publishStatus(NaviampDownloadsStatus.RemoveFailed(it.message)) }
    }

    private suspend fun deleteAll() {
        val sourceId = sourceIdOrPublish() ?: return
        runCatching { storage.deleteAll(sourceId) }
            .onSuccess { count ->
                if (loadSnapshot(sourceId)) publishStatus(NaviampDownloadsStatus.Deleted(count))
            }
            .onFailure { publishStatus(NaviampDownloadsStatus.DeleteFailed(it.message)) }
    }

    private suspend fun toggleKeepFavorites() {
        val sourceId = sourceIdOrPublish() ?: return
        val policy = naviampKeepDownloadedFavoritesPolicy(sourceId)
        val alreadyKept = keepDownloaded.policies(sourceId).any { it.kind == policy.kind && it.collectionId == policy.collectionId }
        if (alreadyKept) {
            if (keepDownloaded.toggle(policy) == NaviampKeepDownloadedToggleResult.Disabled) {
                reloadPolicies(sourceId)
                publishStatus(NaviampDownloadsStatus.StoppedKeeping(NaviampDownloadsCollection.Favorites))
            }
            return
        }
        val provider = providerOrPublish() ?: return
        val tracks = runCatching { provider.favoriteTracks() }.getOrElse { cause ->
            return publishStatus(NaviampDownloadsStatus.KeepFailed(NaviampDownloadsCollection.Favorites, cause.message))
        }
        val prompt = budgetPromptFor(sourceId, NaviampDownloadsCollection.Favorites, tracks, allowPartial = false)
        if (currentSourceId() != sourceId) return
        if (prompt != null) return showBudgetPrompt(prompt, PendingBudgetDownload(sourceId, {}) {})
        if (keepDownloaded.toggle(policy) == NaviampKeepDownloadedToggleResult.Enable) reconcilePolicy(policy, tracks)
    }

    private suspend fun reconcilePolicies(sourceId: String) {
        reloadPolicies(sourceId)
        val provider = providerSource.current() ?: return
        policies.forEach { policy ->
            runCatching {
                val tracks = when (policy.kind) {
                    KeepDownloadedCollectionKind.Playlist,
                    KeepDownloadedCollectionKind.SmartPlaylist,
                    -> provider.playlistTracks(policy.collectionId)
                    KeepDownloadedCollectionKind.Favorites -> provider.favoriteTracks()
                    KeepDownloadedCollectionKind.Album,
                    KeepDownloadedCollectionKind.Artist,
                    -> when (val planned = planSubscribedCollection(policy, provider)) {
                        is CollectionDownloadPlanningResult.Ready -> planned.plan.tracks
                        is CollectionDownloadPlanningResult.TooLarge,
                        CollectionDownloadPlanningResult.Unsupported,
                        -> null
                    }
                }
                if (currentSourceId() != sourceId) return
                if (tracks == null) {
                    publishStatus(NaviampDownloadsStatus.CollectionRefreshFailed(policy.collection()))
                } else {
                    refreshKeptPlaylistSnapshot(policy, tracks)
                    reconcilePolicy(policy, tracks)
                }
            }.onFailure {
                if (currentSourceId() != sourceId) return
                publishStatus(NaviampDownloadsStatus.CollectionRefreshFailed(policy.collection(), it.message))
            }
        }
    }

    private suspend fun planSubscribedCollection(
        policy: KeepDownloadedCollectionPolicy,
        provider: MediaProvider,
    ): CollectionDownloadPlanningResult {
        val shell = stateStore.state.value.shell
        val quality = provider.capabilities.effectiveDownloadQuality(shell.playback.settings.downloadStreamQuality())
        val downloadedIds = downloadedTracks.mapTo(mutableSetOf()) { it.track.id }
        val usedBytes = downloadedTracks.sumOf(NaviampCoreDownloadedTrack::sizeBytes)
        return when (policy.kind) {
            KeepDownloadedCollectionKind.Album -> planAlbumDownload(
                AlbumId(policy.collectionId), quality, downloadedIds, usedBytes,
                shell.cache.settings.maxDownloadBytes, provider::albumTracksPage,
            )
            KeepDownloadedCollectionKind.Artist -> planArtistDownload(
                ArtistId(policy.collectionId), quality, downloadedIds, usedBytes,
                shell.cache.settings.maxDownloadBytes, provider::artistAlbumsPage, provider::albumTracksPage,
                policy.artistAlbumScope, provider::favoriteAlbumsPage,
            )
            else -> error("Only album and artist subscriptions need collection planning.")
        }
    }

    private fun reconcilePolicy(
        policy: KeepDownloadedCollectionPolicy,
        tracks: List<Track>,
        onFinished: (NaviampCoreDownloadOutcome) -> Unit = {},
    ) {
        val application = keepDownloaded.reconcile(policy, tracks)
        reloadPolicies(policy.sourceId)
        application.upToDateCollection?.let { publishStatus(NaviampDownloadsStatus.CollectionUpToDate(policy.collection())) }
        val label = application.keepingCollection
        if (label == null) onFinished(NaviampCoreDownloadOutcome.Completed)
        else downloadTracks(label, application.tracksToDownload, manualRetention = false, keptCollectionKind = policy.kind, onFinished = onFinished)
        if (application.refreshDownloads) scope.launch { loadSnapshot(policy.sourceId) }
    }

    private suspend fun cancel(jobId: String) {
        val completedAny = jobController.cancel(jobId)
        if (completedAny) currentSourceId()?.let { loadSnapshot(it) }
        if (runningJobs[jobId] == null && jobs.none { it.id == jobId }) {
            publishStatus(NaviampDownloadsStatus.JobUnavailable)
        }
    }

    private fun retry(jobId: String) {
        val retry = jobController.retry(jobId).takeIf { jobSources[jobId] == currentSourceId() }
        if (retry == null) {
            publishStatus(NaviampDownloadsStatus.JobCannotRetry)
            return
        }
        val saved = persistedJobs[jobId]
        if (downloadTracks(retry.label, retry.tracks, retry.replaceExisting,
                manualRetention = retry.manualRetention,
                keptCollectionKind = retry.keptCollectionKind,
                includeCompletedCount = saved?.includeCompletedCount ?: true,
                qualityOverride = saved?.qualityKey?.toStoredAudioQuality())) {
            jobController.dismiss(jobId)
            jobSources.remove(jobId)
        }
    }

    private fun restoreSavedJobs(sourceId: String) {
        keepDownloaded.savedJobs(sourceId).forEach { saved ->
            if (saved.job.id in persistedJobs || saved.job.id in jobSources) return@forEach
            val interrupted = saved.job.status == DownloadJobStatus.Queued ||
                saved.job.status == DownloadJobStatus.Running
            val restored = if (interrupted) saved.copy(job = saved.job.updated(DownloadJobUpdate.Cancelled)) else saved
            persistedJobs[restored.job.id] = restored
            jobSources[restored.job.id] = sourceId
            jobController.restore(restored)
            if (interrupted && restored.manualRetention) retry(restored.job.id)
            if (interrupted && !restored.manualRetention) jobController.dismiss(restored.job.id)
        }
    }

    private suspend fun loadSnapshot(sourceId: String): Boolean {
        val generation = ++snapshotGeneration
        favoritesSinceSnapshot.clear()
        val snapshot = storage.snapshot(sourceId)
        if (generation != snapshotGeneration || currentSourceId() != sourceId) return false
        downloadedTracks = snapshot.downloads.withNewerFavorites()
        publishJobs()
        reloadPolicies(sourceId)
        publishDownloadedTracks()
        stateStore.updateShell { shell ->
            shell.copy(
                downloads = shell.downloads.copy(
                    downloadBytes = downloadedTracks.sumOf(NaviampCoreDownloadedTrack::sizeBytes),
                    maxDownloadBytes = shell.cache.settings.maxDownloadBytes,
                    offlineDashboard = NaviampOfflineDashboardUi(
                        audioCacheCount = snapshot.audioCacheCount,
                        audioCacheBytes = snapshot.audioCacheBytes,
                        maxAudioCacheBytes = shell.cache.settings.maxAudioCacheBytes,
                        pendingProviderActionCount = snapshot.pendingProviderActionCount,
                    ),
                    keepFavoritesDownloaded = policies.any { it.kind == KeepDownloadedCollectionKind.Favorites },
                    keptAlbumIds = policies.filter { it.kind == KeepDownloadedCollectionKind.Album }.mapTo(mutableSetOf()) { it.collectionId },
                    keptArtistIds = policies.filter { it.kind == KeepDownloadedCollectionKind.Artist }.mapTo(mutableSetOf()) { it.collectionId },
                ),
            )
        }
        return true
    }

    private fun publishDownloadedTracks() {
        val provider = providerSource.current()
        val downloads = downloadedTracks.map { download -> download.toUi { id -> id?.let { provider?.coverArtUrl(it) } } }
        stateStore.updateShell { shell -> shell.copy(downloads = shell.downloads.copy(downloads = downloads)) }
    }

    private fun reloadPolicies(sourceId: String) {
        policies = keepDownloaded.policies(sourceId)
        stateStore.updateShell { shell ->
            shell.copy(
                downloads = shell.downloads.copy(
                    keepFavoritesDownloaded = policies.any { it.kind == KeepDownloadedCollectionKind.Favorites },
                    keptAlbumIds = policies.filter { it.kind == KeepDownloadedCollectionKind.Album }.mapTo(mutableSetOf()) { it.collectionId },
                    keptArtistIds = policies.filter { it.kind == KeepDownloadedCollectionKind.Artist }.mapTo(mutableSetOf()) { it.collectionId },
                ),
            )
        }
    }

    private fun publishJobs() {
        mutableDownloading.value = jobs.any { it.canCancel }
        stateStore.updateShell { shell ->
            shell.copy(downloads = shell.downloads.copy(jobs = jobs.filter { jobSources[it.id] == currentSourceId() }.map { it.toDownloadJobUi() }))
        }
    }

    private fun KeepDownloadedCollectionPolicy.collection(): NaviampDownloadsCollection =
        if (kind == KeepDownloadedCollectionKind.Favorites) NaviampDownloadsCollection.Favorites
        else NaviampDownloadsCollection.Named(name)

    private fun DownloadBlockReason.status(): NaviampDownloadsStatus = when (this) {
        DownloadBlockReason.MissingConnection -> NaviampDownloadsStatus.ConnectionRequired
        DownloadBlockReason.MobileDataDisabled -> NaviampDownloadsStatus.MobileDataDisabled
        DownloadBlockReason.EmptyTracks -> NaviampDownloadsStatus.NoTracksToDownload
    }

    private fun publishStatus(message: NaviampDownloadsStatus) {
        // What fails because its server's data goes is not reported.
        if (stateStore.state.value.shell.connectionSettings.deletingCurrentSource) return
        stateStore.updateShell { shell -> shell.copy(downloads = shell.downloads.copy(status = message)) }
    }

    /** The server to work for: none while the shown one is being deleted. */
    private fun currentSourceId(): String? = stateStore.state.value.shell.connectionSettings.writableSourceId

    private fun sourceIdOrPublish(): String? = currentSourceId().also {
        if (it == null) publishStatus(NaviampDownloadsStatus.ConnectionRequired)
    }

    private fun providerOrPublish(): MediaProvider? = providerSource.current().also {
        if (it == null) publishStatus(NaviampDownloadsStatus.ConnectionRequired)
    }

    /** Playlist changes are made on the server: while offline, say so instead of calling it. */
    private fun playlistEditProviderOrPublish(): MediaProvider? =
        if (stateStore.connectionOffline()) null.also { publishStatus(NaviampDownloadsStatus.ServerRequiredOffline) }
        else providerOrPublish()
}

private fun NaviampCoreDownloadedTrack.toUi(
    coverArtUrl: (String?) -> String?,
): NaviampDownloadedTrackUi = track.toDownloadedTrackUi(
    id = storageId,
    sizeBytes = sizeBytes,
    qualityLabel = qualityLabel.toDownloadedDisplayQuality(track),
    coverArtUrl = coverArtUrl,
)

private fun String.toDownloadedDisplayQuality(track: Track): String =
    if (this == "original" || startsWith("transcoded:")) {
        downloadedAudioQualityLabel(this, track.audioInfo, contentType = null)
    } else {
        this
    }
