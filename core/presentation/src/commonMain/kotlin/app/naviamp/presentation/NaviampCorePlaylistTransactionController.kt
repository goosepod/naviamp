package app.naviamp.presentation

import app.naviamp.ui.NaviampLabel
import app.naviamp.ui.NaviampPlaylistStatus
import app.naviamp.ui.load
import app.naviamp.domain.Playlist
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.heartsOf
import app.naviamp.domain.library.withTrackHearts
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.recentPlaylistIdsAfterPlayed
import app.naviamp.domain.smartplaylist.SmartPlaylistDefinition
import app.naviamp.domain.smartplaylist.SmartPlaylistPreview
import app.naviamp.domain.smartplaylist.previewSmartPlaylist
import app.naviamp.domain.smartplaylist.toSmartPlaylistReference
import app.naviamp.domain.smartplaylist.referencesPlaylist
import app.naviamp.domain.cache.LocalLibraryIndexRepository
import app.naviamp.ui.NaviampMediaItemCommand
import app.naviamp.ui.NaviampPlaylistDetailActionRequest
import app.naviamp.ui.NaviampPlaylistDetailCommand
import app.naviamp.ui.NaviampPlaylistMediaCommand
import app.naviamp.ui.SharedMediaItemUi
import app.naviamp.ui.playlistStaleDraftMessage
import app.naviamp.ui.smartPlaylistSelfReferenceMessage
import kotlinx.coroutines.CancellationException

/** Audio-engine boundary used only after Core resolves the complete playback transaction. */
fun interface NaviampCorePlaylistPlaybackPort {
    suspend fun play(playlist: Playlist, tracks: List<Track>, shuffle: Boolean)
}

/** Common queue-owner boundary; composition delegates this to Naviamp's shared queue coordinator. */
fun interface NaviampCorePlaylistQueuePort {
    suspend fun addToQueue(playlist: Playlist, tracks: List<Track>)
}

/** Common download-owner boundary; composition delegates this to Naviamp's shared coordinator. */
fun interface NaviampCorePlaylistDownloadPort {
    /** [onFinished] reports how the started download ended, or why none started. */
    suspend fun download(
        playlist: Playlist,
        tracks: List<Track>,
        option: String?,
        onFinished: suspend (NaviampCoreDownloadOutcome) -> Unit,
    )
}

fun interface NaviampCorePlaylistHistoryPort {
    suspend fun recordPlayed(currentIds: List<String>, playlistId: String): List<String>
}

/** Core-owned recency policy with an injected persistence effect. */
fun naviampCorePlaylistHistoryPort(
    persist: (List<String>) -> Unit = {},
): NaviampCorePlaylistHistoryPort = NaviampCorePlaylistHistoryPort { current, playlistId ->
    recentPlaylistIdsAfterPlayed(current, playlistId, limit = 50).also(persist)
}

fun interface NaviampCoreSmartPlaylistPreviewPort {
    suspend fun preview(definition: SmartPlaylistDefinition): SmartPlaylistPreview
}

fun naviampCoreSmartPlaylistPreviewPort(
    sourceId: () -> String?,
    libraryIndex: LocalLibraryIndexRepository,
    nowEpochMillis: () -> Long,
): NaviampCoreSmartPlaylistPreviewPort = NaviampCoreSmartPlaylistPreviewPort { definition ->
    val activeSourceId = sourceId()
        ?: return@NaviampCoreSmartPlaylistPreviewPort SmartPlaylistPreview(
            message = app.naviamp.ui.smartPlaylistPreviewNoLibraryMessage(),
        )
    previewSmartPlaylist(
        definition = definition,
        tracks = libraryIndex.libraryTracks(activeSourceId),
        nowEpochMillis = nowEpochMillis(),
    )
}

/** Owns playlist playback intent, mutations, smart-playlist policy, and result publication. */
class NaviampCorePlaylistTransactionController(
    private val stateStore: NaviampCoreStateStore,
    private val providerSource: NaviampCoreMediaProviderSource,
    private val browseController: NaviampCorePlaylistBrowseController,
    private val playback: NaviampCorePlaylistPlaybackPort,
    private val queue: NaviampCorePlaylistQueuePort,
    private val downloads: NaviampCorePlaylistDownloadPort,
    private val history: NaviampCorePlaylistHistoryPort = naviampCorePlaylistHistoryPort(),
    private val sessionPort: NaviampCoreProviderSessionPort,
    private val preview: NaviampCoreSmartPlaylistPreviewPort = NaviampCoreSmartPlaylistPreviewPort {
        SmartPlaylistPreview(message = app.naviamp.ui.smartPlaylistPreviewUnavailableMessage())
    },
    private val openNowPlaying: () -> Unit = {},
    private val onPlaylistTracksChanged: suspend (String) -> Unit = {},
    private val playbackProfiles: NaviampCorePlaybackProfileController =
        NaviampCorePlaybackProfileController(stateStore),
    private val staleDraftMessage: suspend () -> String = ::playlistStaleDraftMessage,
    private val selfReferenceMessage: suspend () -> String = ::smartPlaylistSelfReferenceMessage,
    private val syncLibrary: app.naviamp.ui.NaviampSmartPlaylistSync = { error("Library sync is unavailable") },
    private val messages: NaviampCorePlaylistMessages = NaviampCorePlaylistMessages(),
) : NaviampCoreCommandController {
    private val pageHearts = browseController.pageHearts

    override fun dispatch(command: NaviampCoreCommand): NaviampCoreImmediateCommandResult = when (command) {
        is NaviampCoreCommand.Playlists.Detail,
        is NaviampCoreCommand.Playlists.UpdateTracks,
        is NaviampCoreCommand.SmartPlaylist,
        -> NaviampCoreImmediateCommandResult.Deferred
        is NaviampCoreCommand.Media.ItemAction -> {
            val playlist = command.request.command as? NaviampMediaItemCommand.Playlist
            if (playlist?.command is NaviampPlaylistMediaCommand.Detail) {
                NaviampCoreImmediateCommandResult.Deferred
            } else {
                NaviampCoreImmediateCommandResult.Unhandled
            }
        }
        else -> NaviampCoreImmediateCommandResult.Unhandled
    }

    override suspend fun execute(command: NaviampCoreCommand): NaviampCoreCommandResult? = when (command) {
        NaviampCoreCommand.SmartPlaylist.References -> {
            val provider = smartProvider(null, NaviampPlaylistStatus.SmartPlaylistAction.Load)
            val generation = browseController.sourceGeneration
            browseController.loadLibraries(provider)
            val references = try {
                provider.playlists(Int.MAX_VALUE).map { it.toSmartPlaylistReference() }
            } finally {
                sessionPort.persistActiveSession()
            }
            if (generation != browseController.sourceGeneration || !providerSource.isCurrent(provider)) {
                throw CancellationException("Playlist reference source changed")
            }
            NaviampCoreCommandResult.SmartPlaylistReferencesLoaded(references)
        }
        is NaviampCoreCommand.Playlists.Detail -> {
            executeDetail(command.request)
            NaviampCoreCommandResult.Completed
        }
        is NaviampCoreCommand.Playlists.UpdateTracks -> {
            updateTracks(command.playlist, command.tracks.map { TrackId(it.id) }, command.expectedTrackIds)
            NaviampCoreCommandResult.Completed
        }
        is NaviampCoreCommand.SmartPlaylist.Save -> {
            saveSmartPlaylist(command.definition, command.password)
            NaviampCoreCommandResult.Completed
        }
        is NaviampCoreCommand.SmartPlaylist.SyncLibrary -> {
            syncLibrary(command.onProgress)
            NaviampCoreCommandResult.Completed
        }
        is NaviampCoreCommand.SmartPlaylist.Preview ->
            NaviampCoreCommandResult.SmartPlaylistPreviewed(preview.preview(command.definition))
        is NaviampCoreCommand.SmartPlaylist.Update -> {
            updateSmartPlaylist(command.playlist, command.definition, command.password)
            NaviampCoreCommandResult.Completed
        }
        is NaviampCoreCommand.SmartPlaylist.Inspect ->
            NaviampCoreCommandResult.SmartPlaylistInspected(inspectSmartPlaylist(command.playlist, command.password))
        is NaviampCoreCommand.SmartPlaylist.Load ->
            NaviampCoreCommandResult.SmartPlaylistLoaded(loadSmartPlaylist(command.playlist, command.password))
        is NaviampCoreCommand.SmartPlaylist.Reconnect -> {
            reconnectSmartPlaylists(command.password)
            NaviampCoreCommandResult.Completed
        }
        is NaviampCoreCommand.Media.ItemAction -> {
            val playlistCommand = command.request.command as? NaviampMediaItemCommand.Playlist ?: return null
            val detail = playlistCommand.command as? NaviampPlaylistMediaCommand.Detail ?: return null
            executeDetail(NaviampPlaylistDetailActionRequest(command.request.item, detail.command))
            NaviampCoreCommandResult.Completed
        }
        else -> null
    }

    private suspend fun executeDetail(request: NaviampPlaylistDetailActionRequest) {
        if (browseController.isPresentedOffline(request.playlist.id) || stateStore.connectionOffline()) {
            executeOfflineDetail(browseController.resolvePlaylist(request.playlist), request.command)
            return
        }
        val provider = providerOrPublish() ?: return
        val playlist = browseController.resolvePlaylist(request.playlist)
        // A change that finishes after an account switch must not touch the new account's lists.
        val generation = browseController.sourceGeneration
        fun isCurrent() = generation == browseController.sourceGeneration && providerSource.isCurrent(provider)
        publishStatus(NaviampPlaylistStatus.Loading(playlist.name))
        runCatching {
            when (val command = request.command) {
                is NaviampPlaylistDetailCommand.Play -> {
                    val tracks = pageHearts.playlistTracks(provider, playlist.id).requireNotEmpty(playlist)
                    playback.play(playlist, tracks, command.shuffle)
                    openNowPlaying()
                    recordPlayed(playlist.id)
                }
                NaviampPlaylistDetailCommand.AddToQueue ->
                    queue.addToQueue(playlist, pageHearts.playlistTracks(provider, playlist.id))
                is NaviampPlaylistDetailCommand.Download -> {
                    // Read first so an unreachable playlist never leaves a starting status behind.
                    val tracks = provider.playlistTracks(playlist.id)
                    val listStatus = NaviampPlaylistStatus.DownloadStarting(playlist.name)
                    val detailStatus = NaviampPlaylistStatus.DownloadStarted
                    browseController.recordDownloadFailure(playlist.id, null)
                    publishListStatus(listStatus)
                    publishStatus(detailStatus)
                    downloads.download(playlist, tracks, command.value) { outcome ->
                        val result = messages.downloadResult(playlist.name, outcome)
                        browseController.recordDownloadFailure(playlist.id, result?.let(NaviampLabel::Resolved))
                        replaceStatusesIfUnchanged(listStatus, detailStatus, result?.let(NaviampLabel::Resolved))
                    }
                    return
                }
                is NaviampPlaylistDetailCommand.AddToPlaylist -> {
                    val tracks = provider.playlistTracks(playlist.id)
                    provider.addTracksToPlaylist(command.choice.id, tracks.map(Track::id))
                    // Unknown for the account that changed it until a current read confirms it.
                    browseController.forgetContents(provider, command.choice.id)
                    if (!isCurrent()) return
                    // Read the destination back so Add to playlists shows the songs it now holds.
                    val destination = runCatching { pageHearts.playlistTracks(provider, command.choice.id) }
                    if (!isCurrent()) return
                    destination.onSuccess { browseController.reconcileContents(command.choice.id, it) }
                    onPlaylistTracksChanged(command.choice.id)
                    browseController.refreshAfterMutation(NaviampPlaylistStatus.AddedTracks(tracks.size, command.choice.name))
                    return
                }
                is NaviampPlaylistDetailCommand.CreatePlaylistAndAdd -> {
                    val tracks = provider.playlistTracks(playlist.id)
                    val created = provider.createPlaylist(requireName(command.name), tracks.map(Track::id))
                    browseController.saveCreated(provider, created)
                    if (!isCurrent()) return
                    browseController.publishCreated(created)
                    browseController.refreshAfterMutation(NaviampPlaylistStatus.Created(command.name.trim()))
                    return
                }
                is NaviampPlaylistDetailCommand.Copy -> {
                    val tracks = provider.playlistTracks(playlist.id)
                    val copiedTracks = if (command.deduplicate) tracks.distinctBy { it.id } else tracks
                    val created = provider.createPlaylist(requireName(command.name), copiedTracks.map(Track::id))
                    browseController.saveCreated(provider, created)
                    if (!isCurrent()) return
                    browseController.publishCreated(created)
                    browseController.refreshAfterMutation(NaviampPlaylistStatus.Copied(playlist.name))
                    return
                }
                is NaviampPlaylistDetailCommand.Rename -> {
                    if (!playlist.canEdit) throw UnsupportedOperationException()
                    val name = requireName(command.name)
                    provider.renamePlaylist(playlist.id, name)
                    browseController.saveRenamed(provider, playlist.id, name)
                    if (!isCurrent()) return
                    browseController.publishRenamed(playlist.id, name)
                    // Before the refresh: an account switch during it must not rename the new selection.
                    updateSelectedPlaylistName(playlist.id, name)
                    browseController.refreshAfterMutation(NaviampPlaylistStatus.Renamed)
                    return
                }
                NaviampPlaylistDetailCommand.Delete -> {
                    if (!playlist.canManage) throw UnsupportedOperationException()
                    provider.deletePlaylist(playlist.id)
                    browseController.saveDeleted(provider, playlist.id)
                    if (!isCurrent()) return
                    browseController.publishDeleted(playlist.id)
                    // Before the refresh: an account switch during it must not clear the new selection.
                    clearDeletedSelection(playlist.id)
                    browseController.refreshAfterMutation(NaviampPlaylistStatus.Deleted)
                    return
                }
                is NaviampPlaylistDetailCommand.SavePlaybackProfile -> {
                    playbackProfiles.savePlaylistProfile(playlist.id, command.profile)
                    return
                }
            }
            if (isCurrent()) publishStatus(NaviampPlaylistStatus.Connected)
        }.onFailure { cause ->
            // A late failure belongs to the account that started it.
            if (isCurrent()) publishStatus(cause.playlistStatus { NaviampPlaylistStatus.ActionFailed(it) })
        }
    }

    /** A saved copy plays and queues only verified local audio; server changes wait for reconnection. */
    private suspend fun executeOfflineDetail(playlist: Playlist, command: NaviampPlaylistDetailCommand) {
        runCatching {
            when (command) {
                is NaviampPlaylistDetailCommand.Play -> {
                    val tracks = browseController.offlinePlayableTracks(playlist.id)
                    if (tracks.isEmpty()) return publishStatus(NaviampLabel.Resolved(messages.offlineNothingPlayable()))
                    playback.play(playlist, tracks, command.shuffle)
                    publishStatus(null)
                    openNowPlaying()
                    recordPlayed(playlist.id)
                }
                NaviampPlaylistDetailCommand.AddToQueue -> {
                    val tracks = browseController.offlinePlayableTracks(playlist.id)
                    if (tracks.isEmpty()) return publishStatus(NaviampLabel.Resolved(messages.offlineNothingPlayable()))
                    queue.addToQueue(playlist, tracks)
                    publishStatus(null)
                }
                is NaviampPlaylistDetailCommand.SavePlaybackProfile ->
                    playbackProfiles.savePlaylistProfile(playlist.id, command.profile)
                is NaviampPlaylistDetailCommand.Download,
                is NaviampPlaylistDetailCommand.AddToPlaylist,
                is NaviampPlaylistDetailCommand.CreatePlaylistAndAdd,
                is NaviampPlaylistDetailCommand.Copy,
                is NaviampPlaylistDetailCommand.Rename,
                NaviampPlaylistDetailCommand.Delete,
                -> publishStatus(NaviampLabel.Resolved(messages.offlineActionUnavailable()))
            }
        }.onFailure { cause ->
            if (cause is CancellationException) throw cause
            publishStatus(cause.playlistStatus { NaviampPlaylistStatus.ActionFailed(it) })
        }
    }

    private suspend fun updateTracks(item: SharedMediaItemUi, requestedTrackIds: List<TrackId>, expectedTrackIds: List<String>?) {
        if (browseController.isPresentedOffline(item.id)) {
            val message = messages.offlineActionUnavailable()
            publishStatus(NaviampLabel.Resolved(message))
            throw IllegalStateException(message)
        }
        val provider = providerOrPublish() ?: return
        val generation = browseController.sourceGeneration
        fun isCurrent() = generation == browseController.sourceGeneration && providerSource.isCurrent(provider)
        val playlist = browseController.resolvePlaylist(item)
        if (playlist.isSmart || !playlist.canEdit) throw UnsupportedOperationException()
        publishStatus(NaviampPlaylistStatus.Updating(playlist.name))
        try {
            // Read again on every attempt: a lost response may follow a successful or partial write.
            val hearts = pageHearts.begin()
            val currentTracks = provider.playlistTracks(playlist.id)
            hearts.answer(provider, heartsOf(tracks = currentTracks))
            val currentTrackIds = currentTracks.map(Track::id)
            if (!isCurrent()) throw CancellationException()
            // Reject a stale draft, but allow retrying a write whose response was lost.
            if (expectedTrackIds != null && currentTrackIds.map { it.value } != expectedTrackIds &&
                currentTrackIds != requestedTrackIds) {
                throw IllegalStateException(staleDraftMessage())
            }
            provider.replacePlaylistTracks(
                playlistId = playlist.id,
                currentTrackIds = currentTrackIds,
                trackIds = requestedTrackIds,
            )
            browseController.forgetContents(provider, playlist.id)
            if (!isCurrent()) throw CancellationException()
            onPlaylistTracksChanged(playlist.id)
            if (!isCurrent()) throw CancellationException()
            val tracksById = currentTracks.associateBy(Track::id)
            val savedTracks = requestedTrackIds.mapNotNull(tracksById::get)
            if (savedTracks.size == requestedTrackIds.size) {
                browseController.reconcileContents(playlist.id, savedTracks.withTrackHearts(hearts.hearts().of(FavoriteKind.Track)))
            }
            browseController.refreshAfterMutation(NaviampPlaylistStatus.Updated)
            if (isCurrent()) publishStatus(NaviampPlaylistStatus.Updated)
        } catch (cause: Throwable) {
            if (isCurrent() && cause !is CancellationException) {
                publishStatus(NaviampPlaylistStatus.UpdateFailed(cause.message))
            }
            throw cause
        }
    }

    private suspend fun saveSmartPlaylist(definition: SmartPlaylistDefinition, password: String?) {
        val provider = smartProvider(password, NaviampPlaylistStatus.SmartPlaylistAction.Save)
        val generation = browseController.sourceGeneration
        publishListStatus(NaviampPlaylistStatus.Saving(definition.name))
        try {
            val created = provider.createSmartPlaylist(definition)
            sessionPort.persistActiveSession()
            if (generation != browseController.sourceGeneration || !providerSource.isCurrent(provider)) return
            browseController.refreshAfterMutation(NaviampPlaylistStatus.SmartSaved(definition.name))
            if (generation == browseController.sourceGeneration && providerSource.isCurrent(provider)) {
                browseController.reconcileCreatedSmartPlaylist(created)
            }
        } catch (cause: Throwable) {
            sessionPort.persistActiveSession()
            publishListStatus(NaviampPlaylistStatus.SmartSaveFailed(cause.message))
            throw cause
        }
    }

    private suspend fun updateSmartPlaylist(
        item: SharedMediaItemUi,
        definition: SmartPlaylistDefinition,
        password: String?,
    ) {
        if (!item.canManagePlaylist) throw UnsupportedOperationException()
        val provider = smartProvider(password, NaviampPlaylistStatus.SmartPlaylistAction.Update)
        val playlist = browseController.resolvePlaylist(item)
        if (definition.referencesPlaylist(playlist.id)) {
            throw IllegalArgumentException(selfReferenceMessage())
        }
        publishListStatus(NaviampPlaylistStatus.Updating(definition.name))
        try {
            provider.updateSmartPlaylist(playlist.id, definition)
            sessionPort.persistActiveSession()
            browseController.refreshAfterMutation(NaviampPlaylistStatus.SmartUpdated(definition.name))
        } catch (cause: Throwable) {
            sessionPort.persistActiveSession()
            publishListStatus(NaviampPlaylistStatus.SmartUpdateFailed(cause.message))
            throw cause
        }
    }

    private suspend fun inspectSmartPlaylist(item: SharedMediaItemUi, password: String?): app.naviamp.domain.smartplaylist.SmartPlaylistEditingResult {
        val provider = smartProvider(password, NaviampPlaylistStatus.SmartPlaylistAction.Load)
        browseController.loadLibraries(provider)
        val playlist = browseController.resolvePlaylist(item)
        return try {
            provider.inspectSmartPlaylist(playlist.id)
        } finally {
            sessionPort.persistActiveSession()
            publishListStatus(null)
        }
    }

    private suspend fun loadSmartPlaylist(
        item: SharedMediaItemUi,
        password: String?,
    ): SmartPlaylistDefinition {
        val provider = smartProvider(password, NaviampPlaylistStatus.SmartPlaylistAction.Load)
        browseController.loadLibraries(provider)
        val playlist = browseController.resolvePlaylist(item)
        publishListStatus(NaviampPlaylistStatus.LoadingRules(playlist.name))
        return try {
            provider.smartPlaylistDefinition(playlist.id).also {
                sessionPort.persistActiveSession()
                publishListStatus(null)
            }
        } catch (cause: Throwable) {
            sessionPort.persistActiveSession()
            publishListStatus(NaviampPlaylistStatus.RulesLoadFailed(cause.message))
            throw cause
        }
    }

    private suspend fun reconnectSmartPlaylists(password: String) {
        try {
            smartProvider(password, NaviampPlaylistStatus.SmartPlaylistAction.Load)
        } finally {
            sessionPort.persistActiveSession()
        }
        browseController.refreshAfterReconnect()
    }

    private fun providerOrPublish(): MediaProvider? = providerSource.current().also { provider ->
        if (provider == null) publishStatus(NaviampPlaylistStatus.ConnectionRequired)
    }

    private suspend fun smartProvider(password: String?, action: NaviampPlaylistStatus.SmartPlaylistAction): MediaProvider {
        val provider = sessionPort.smartPlaylistProvider(password)
        if (provider == null) {
            val status = NaviampPlaylistStatus.SmartDisconnected(action)
            publishListStatus(status)
            throw IllegalStateException(status.label.load())
        }
        if (!provider.capabilities.supportsSmartPlaylists) {
            val status = NaviampPlaylistStatus.SmartUnsupported
            publishListStatus(status)
            throw UnsupportedOperationException(status.label.load())
        }
        return provider
    }

    internal suspend fun recordPlayed(playlistId: String) {
        val current = stateStore.state.value.shell.playlists.recentPlaylistIds
        val updated = history.recordPlayed(current, playlistId)
        stateStore.updateShell { shell ->
            shell.copy(playlists = shell.playlists.copy(recentPlaylistIds = updated))
        }
    }

    private fun List<Track>.requireNotEmpty(playlist: Playlist): List<Track> =
        takeIf { it.isNotEmpty() }
            ?: throw PlaylistStatusException(NaviampPlaylistStatus.NoTracks(playlist.name))

    private fun requireName(name: String): String =
        name.trim().takeIf(String::isNotEmpty)
            ?: throw PlaylistStatusException(NaviampPlaylistStatus.NameBlank)

    private fun updateSelectedPlaylistName(playlistId: String, name: String) {
        stateStore.updateShell { shell ->
            val selected = shell.playlistDetail.selectedPlaylist
            if (selected?.id != playlistId) return@updateShell shell
            val renamed = selected.copy(title = name)
            shell.copy(
                playlistDetail = shell.playlistDetail.copy(
                    selectedPlaylist = renamed,
                    detail = shell.playlistDetail.detail?.copy(playlist = renamed),
                ),
            )
        }
    }

    private fun clearDeletedSelection(playlistId: String) {
        stateStore.updateShell { shell ->
            if (shell.playlistDetail.selectedPlaylist?.id != playlistId) return@updateShell shell
            shell.copy(playlistDetail = app.naviamp.ui.NaviampPlaylistDetailScreenUi())
        }
    }

    private fun publishStatus(status: NaviampLabel?) {
        stateStore.updateShell { shell ->
            shell.copy(playlistDetail = shell.playlistDetail.copy(status = status))
        }
    }

    private fun replaceStatusesIfUnchanged(listStatus: NaviampLabel, detailStatus: NaviampLabel, result: NaviampLabel?) {
        stateStore.updateShell { shell ->
            shell.copy(
                playlists = if (shell.playlists.status == listStatus) shell.playlists.copy(status = result) else shell.playlists,
                playlistDetail = if (shell.playlistDetail.status == detailStatus) {
                    shell.playlistDetail.copy(status = result)
                } else shell.playlistDetail,
            )
        }
    }

    private fun publishListStatus(status: NaviampLabel?) {
        stateStore.updateShell { shell ->
            shell.copy(playlists = shell.playlists.copy(status = status))
        }
    }
}

/** A playlist outcome the page reports through its status line. */
private class PlaylistStatusException(val status: NaviampPlaylistStatus) : IllegalStateException(status.toString())

private inline fun Throwable.playlistStatus(fallback: (String?) -> NaviampLabel): NaviampLabel =
    (this as? PlaylistStatusException)?.status ?: fallback(message)
