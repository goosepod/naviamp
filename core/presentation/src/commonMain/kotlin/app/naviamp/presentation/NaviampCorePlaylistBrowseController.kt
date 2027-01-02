package app.naviamp.presentation

import app.naviamp.ui.NaviampLabel
import app.naviamp.ui.NaviampPlaylistStatus
import app.naviamp.domain.Playlist
import app.naviamp.domain.cache.KeepDownloadedCollectionKind
import app.naviamp.domain.cache.KeepDownloadedRepository
import app.naviamp.domain.cache.PlaylistMembershipIndex
import app.naviamp.domain.cache.SavedPlaylistList
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.heartsOf
import app.naviamp.domain.library.withTrackHearts
import app.naviamp.domain.navibeat.navibeatMixOrNull
import app.naviamp.domain.smartplaylist.SmartPlaylistGenreOption
import app.naviamp.ui.NaviampAlbumDetailScreenUi
import app.naviamp.ui.NaviampArtistDetailScreenUi
import app.naviamp.ui.NaviampMediaItemCommand
import app.naviamp.ui.NaviampPlaylistMediaCommand
import app.naviamp.ui.SharedMediaItemUi
import app.naviamp.ui.SharedPlaylistDetailUi
import app.naviamp.ui.SharedPlaylistSortMode
import app.naviamp.ui.toSharedMediaItemUi
import app.naviamp.ui.toSharedTrackRowUi
import app.naviamp.ui.toPlaylistChoiceUi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

data class NaviampCorePlaylistBrowseSupplement(
    val recentPlaylistIds: List<String> = emptyList(),
    val keepDownloadedPlaylistIds: Set<String> = emptySet(),
    val genreCatalog: List<SmartPlaylistGenreOption> = emptyList(),
)

fun interface NaviampCorePlaylistBrowseSupplementSource {
    fun current(): NaviampCorePlaylistBrowseSupplement
}

fun naviampCorePlaylistBrowseSupplementSource(
    recentPlaylistIds: () -> List<String>,
    sourceId: () -> String?,
    keepDownloadedRepository: KeepDownloadedRepository,
    genreCatalog: () -> List<SmartPlaylistGenreOption> = { emptyList() },
): NaviampCorePlaylistBrowseSupplementSource = NaviampCorePlaylistBrowseSupplementSource {
    NaviampCorePlaylistBrowseSupplement(
        recentPlaylistIds = recentPlaylistIds(),
        keepDownloadedPlaylistIds = sourceId()
            ?.let(keepDownloadedRepository::keepDownloadedPolicies)
            .orEmpty()
            .filter { policy ->
                policy.kind == KeepDownloadedCollectionKind.Playlist ||
                    policy.kind == KeepDownloadedCollectionKind.SmartPlaylist
            }
            .mapTo(mutableSetOf()) { it.collectionId },
        genreCatalog = genreCatalog(),
    )
}

/** Owns playlist list/detail browsing; mutations and playback are separate Core transactions. */
class NaviampCorePlaylistBrowseController(
    private val stateStore: NaviampCoreStateStore,
    private val providerSource: NaviampCoreMediaProviderSource,
    private val navigationController: NaviampCoreNavigationController,
    private val supplementSource: NaviampCorePlaylistBrowseSupplementSource =
        NaviampCorePlaylistBrowseSupplementSource { NaviampCorePlaylistBrowseSupplement() },
    private val playlistLimit: Int = 500,
    private val mediaRegistry: NaviampCoreMediaRegistry = NaviampCoreMediaRegistry(),
    private val playbackProfiles: NaviampCorePlaybackProfileController =
        NaviampCorePlaybackProfileController(stateStore),
    private val offlinePlaylists: NaviampCoreOfflinePlaylistSource = NaviampCoreOfflinePlaylistSource(),
    /** The last loaded list, shown at once while the server list refreshes. */
    private val savedPlaylists: SavedPlaylistList = SavedPlaylistList(),
    /** The Add to playlists saved copy, kept in step with changes Naviamp makes. */
    private val savedMemberships: PlaylistMembershipIndex = PlaylistMembershipIndex(),
    internal val pageHearts: NaviampCorePageHearts = NaviampCorePageHearts(mediaRegistry),
) : NaviampCoreCommandController {
    // Mutations capture this separately from ordinary list/detail refresh generations.
    internal var sourceGeneration = 0L
        private set
    private var listGeneration = 0L
    private var detailGeneration = 0L
    private var playlistsById = emptyMap<String, Playlist>()
    /** True while [playlistsById] is the saved list, with Naviamp's own changes, not yet confirmed by the server. */
    private var listFromSaved = false
    // Playlists currently presented from saved snapshots; their actions use only local audio.
    private var offlinePlaylistIds = emptySet<String>()
    private var offlineUnavailableTrackIds = emptySet<String>()
    // The last failed download per playlist; opening its page must show it, not a generic status.
    private var downloadFailures = emptyMap<String, NaviampLabel>()

    override fun dispatch(command: NaviampCoreCommand): NaviampCoreImmediateCommandResult = when (command) {
        NaviampCoreCommand.Playlists.Refresh -> NaviampCoreImmediateCommandResult.Deferred
        is NaviampCoreCommand.Playlists.ChangeSort -> {
            stateStore.updateShell { shell ->
                shell.copy(playlists = shell.playlists.copy(sortMode = command.sortMode))
            }
            NaviampCoreImmediateCommandResult.Handled()
        }
        is NaviampCoreCommand.Media.ItemAction -> {
            val playlistCommand = command.request.command as? NaviampMediaItemCommand.Playlist
            if (playlistCommand?.command == NaviampPlaylistMediaCommand.Select) {
                NaviampCoreImmediateCommandResult.Deferred
            } else {
                NaviampCoreImmediateCommandResult.Unhandled
            }
        }
        else -> NaviampCoreImmediateCommandResult.Unhandled
    }

    override suspend fun execute(command: NaviampCoreCommand): NaviampCoreCommandResult? {
        when (command) {
            NaviampCoreCommand.Playlists.Refresh -> refresh()
            is NaviampCoreCommand.Media.ItemAction -> {
                val playlistCommand = command.request.command as? NaviampMediaItemCommand.Playlist ?: return null
                if (playlistCommand.command != NaviampPlaylistMediaCommand.Select) return null
                open(command.request.item)
            }
            else -> return null
        }
        return NaviampCoreCommandResult.Completed
    }

    private suspend fun refresh(finalStatus: NaviampLabel? = null) {
        val generation = ++listGeneration
        val supplement = supplementSource.current()
        stateStore.updateShell { shell ->
            shell.copy(
                playlists = shell.playlists.copy(
                    refreshing = true,
                    status = NaviampPlaylistStatus.LoadingPlaylists,
                    genreCatalog = supplement.genreCatalog,
                ),
            )
        }
        val provider = providerSource.current()
        if (provider == null || connectionOffline()) {
            if (publishOfflineList(generation, provider, supplement)) return
            if (provider == null) {
                publishListFailure(NaviampPlaylistStatus.ListDisconnected)
                return
            }
            // Offline with nothing downloaded: show no server playlists rather than ask the server.
            playlistsById = emptyMap()
            listFromSaved = false
            offlinePlaylistIds = emptySet()
            stateStore.updateShell { shell ->
                shell.copy(
                    playlists = shell.playlists.copy(
                        playlists = emptyList(),
                        status = NaviampPlaylistStatus.NoneDownloadedOffline,
                        refreshing = false,
                    ),
                    playlistChoices = emptyList(),
                )
            }
            return
        }
        // The saved list is shown at once; the server list only refreshes it.
        loadSavedList(provider)
        val showingSaved = listFromSaved && playlistsById.isNotEmpty()
        if (showingSaved) {
            mediaRegistry.updatePlaylists(playlistsById.values.toList())
            publishList(provider, supplement, status = null, refreshing = true)
        }
        // A failed refresh keeps a server list already on screen rather than falling back to downloads.
        val showingServerList = showingSaved || (playlistsById.isNotEmpty() && offlinePlaylistIds.isEmpty())
        coroutineScope {
            // Library names are optional and must not hold up the playlist list.
            launch { loadLibraries(provider) }
            runCatching { provider.playlists(playlistLimit) }
                .onSuccess { playlists ->
                    if (generation != listGeneration || !providerSource.isCurrent(provider)) return@onSuccess
                    playlistsById = playlists.associateBy(Playlist::id)
                    listFromSaved = false
                    offlinePlaylistIds = emptySet()
                    mediaRegistry.updatePlaylists(playlists)
                    savedPlaylists.store(provider, playlists)
                    currentSourceId()?.let { sourceId -> runCatching { offlinePlaylists.refreshDetails(sourceId, playlists) } }
                    publishList(provider, supplement, status = finalStatus, refreshing = false)
                }
                .onFailure { cause ->
                    if (cause is kotlinx.coroutines.CancellationException) throw cause
                    if (generation != listGeneration || !providerSource.isCurrent(provider)) return@onFailure
                    // A failed refresh leaves the saved list in place.
                    if (showingSaved) stateStore.updateShell { shell ->
                        shell.copy(playlists = shell.playlists.copy(refreshing = false, status = finalStatus))
                    } else if (showingServerList) {
                        publishListFailure(NaviampPlaylistStatus.ListLoadFailed(cause.message))
                    } else if (!publishOfflineList(generation, provider, supplement)) {
                        publishListFailure(NaviampPlaylistStatus.ListLoadFailed(cause.message))
                    }
                }
        }
    }

    /** Publishes [playlistsById] as the Playlists page and the playlist picker choices. */
    private fun publishList(
        provider: app.naviamp.domain.provider.MediaProvider,
        supplement: NaviampCorePlaylistBrowseSupplement,
        status: NaviampLabel?,
        refreshing: Boolean,
    ) {
        val coverArtUrl = { id: String? -> id?.let(provider::coverArtUrl) }
        val visiblePlaylists = playlistsById.values.filter { it.navibeatMixOrNull() == null }
        stateStore.updateShell { shell ->
            shell.copy(
                playlists = shell.playlists.copy(
                    playlists = visiblePlaylists.map { playlist ->
                        playlist.toSharedMediaItemUi(
                            coverArtUrl = coverArtUrl,
                            keepDownloadedActive = playlist.id in supplement.keepDownloadedPlaylistIds,
                        )
                    },
                    recentPlaylistIds = supplement.recentPlaylistIds,
                    status = status,
                    refreshing = refreshing,
                ),
                playlistChoices = visiblePlaylists
                    .filterNot(Playlist::isSmart)
                    .filter(Playlist::canEdit)
                    .map(Playlist::toPlaylistChoiceUi),
            )
        }
    }

    /**
     * Starts from [provider]'s saved list when no list is loaded yet, so a change Naviamp makes
     * before the Playlists page was ever shown adds to that list instead of replacing it.
     */
    private fun loadSavedList(provider: app.naviamp.domain.provider.MediaProvider) {
        if (playlistsById.isNotEmpty() || offlinePlaylistIds.isNotEmpty()) return
        val saved = savedPlaylists.saved(provider) ?: return
        playlistsById = saved.associateBy(Playlist::id)
        listFromSaved = true
    }

    /** Saves the list as Naviamp changed it, so the next start shows the change before a refresh. */
    private fun saveLocalChange() {
        providerSource.current()?.let { savedPlaylists.store(it, playlistsById.values.toList()) }
    }

    /**
     * Records a confirmed server change in [provider]'s saved copies, whichever account is on
     * screen now, so a switch during the change cannot leave that account's copies stale.
     */
    internal fun saveRenamed(provider: app.naviamp.domain.provider.MediaProvider, playlistId: String, name: String) {
        savedPlaylists.saved(provider)?.let { list ->
            savedPlaylists.store(provider, list.map { if (it.id == playlistId) it.copy(name = name) else it })
        }
        savedMemberships.storeRenamed(provider, playlistId, name)
    }

    internal fun saveDeleted(provider: app.naviamp.domain.provider.MediaProvider, playlistId: String) {
        savedPlaylists.saved(provider)?.let { list -> savedPlaylists.store(provider, list.filterNot { it.id == playlistId }) }
        savedMemberships.storeDeleted(provider, playlistId)
    }

    internal fun saveCreated(provider: app.naviamp.domain.provider.MediaProvider, playlist: Playlist) {
        savedPlaylists.saved(provider)?.let { list ->
            savedPlaylists.store(provider, list.filterNot { it.id == playlist.id } + playlist)
        }
        savedMemberships.storeListed(provider, playlist)
    }

    /** Shows a rename at once; the refresh that follows confirms it. */
    internal fun publishRenamed(playlistId: String, name: String) {
        val playlist = playlistsById[playlistId] ?: return
        ++listGeneration // An older list response cannot restore the old name.
        playlistsById = playlistsById + (playlistId to playlist.copy(name = name))
        mediaRegistry.updatePlaylists(playlistsById.values.toList())
        saveLocalChange()
        providerSource.current()?.let { savedMemberships.storeRenamed(it, playlistId, name) }
        stateStore.updateShell { shell ->
            shell.copy(
                playlists = shell.playlists.copy(
                    playlists = shell.playlists.playlists.map { if (it.id == playlistId) it.copy(title = name) else it },
                ),
                playlistChoices = shell.playlistChoices.map { if (it.id == playlistId) it.copy(name = name) else it },
            )
        }
    }

    /** Removes a deleted playlist at once; the refresh that follows confirms it. */
    internal fun publishDeleted(playlistId: String) {
        ++listGeneration // An older list response cannot restore the deleted playlist.
        playlistsById = playlistsById - playlistId
        mediaRegistry.updatePlaylists(playlistsById.values.toList())
        saveLocalChange()
        providerSource.current()?.let { savedMemberships.storeDeleted(it, playlistId) }
        stateStore.updateShell { shell ->
            shell.copy(
                playlists = shell.playlists.copy(playlists = shell.playlists.playlists.filterNot { it.id == playlistId }),
                playlistChoices = shell.playlistChoices.filterNot { it.id == playlistId },
            )
        }
    }

    internal fun isPresentedOffline(playlistId: String): Boolean = playlistId in offlinePlaylistIds

    /** Records how the latest download of [playlistId] ended; null clears an earlier failure. */
    internal fun recordDownloadFailure(playlistId: String, failure: NaviampLabel?) {
        downloadFailures = if (failure == null) downloadFailures - playlistId else downloadFailures + (playlistId to failure)
    }

    /** Shows a notice on the open playlist page, whose status line is rendered and announced. */
    internal fun publishDetailNotice(message: NaviampLabel) {
        stateStore.updateShell { shell -> shell.copy(playlistDetail = shell.playlistDetail.copy(status = message)) }
    }

    /** True for a row of the open saved copy whose audio is not on this device. */
    internal fun isUnavailableOffline(trackId: String): Boolean = trackId in offlineUnavailableTrackIds

    /** Re-reads availability so a file removed since the page opened is never queued. */
    internal suspend fun offlinePlayableTracks(playlistId: String): List<app.naviamp.domain.Track> {
        val sourceId = currentSourceId() ?: return emptyList()
        val hearts = pageHearts.begin()
        val tracks = offlinePlaylists.playlist(sourceId, playlistId)?.availability?.playableTracks.orEmpty()
        hearts.copies(providerSource.current(), heartsOf(tracks = tracks))
        return tracks.withTrackHearts(hearts.hearts().of(FavoriteKind.Track))
    }

    private fun currentSourceId(): String? = stateStore.state.value.shell.connectionSettings.currentSourceId

    private fun connectionOffline(): Boolean = stateStore.state.value.shell.connectionSettings.connection.offline

    private fun offlineCoverArtUrl(provider: app.naviamp.domain.provider.MediaProvider?): (String?) -> String? =
        { id -> id?.let { provider?.coverArtUrl(it) } }

    /** Returns false when nothing is saved, so the caller keeps its ordinary failure. */
    private suspend fun publishOfflineList(
        generation: Long,
        provider: app.naviamp.domain.provider.MediaProvider?,
        supplement: NaviampCorePlaylistBrowseSupplement,
    ): Boolean {
        val sourceId = currentSourceId() ?: return false
        val listed = runCatching { offlinePlaylists.playlists(sourceId) }.getOrNull().orEmpty()
        if (listed.isEmpty()) return false
        if (generation != listGeneration || currentSourceId() != sourceId) return true
        val coverArtUrl = offlineCoverArtUrl(provider)
        val playlists = listed.map { it.playlist }
        playlistsById = playlists.associateBy(Playlist::id)
        listFromSaved = false
        offlinePlaylistIds = playlistsById.keys
        mediaRegistry.updatePlaylists(playlists)
        stateStore.updateShell { shell ->
            shell.copy(
                playlists = shell.playlists.copy(
                    playlists = listed.filter { it.playlist.navibeatMixOrNull() == null }.map { listing ->
                        listing.playlist.toSharedMediaItemUi(
                            coverArtUrl = coverArtUrl,
                            keepDownloadedActive = listing.playlist.id in supplement.keepDownloadedPlaylistIds,
                        ).copy(offlineAvailability = app.naviamp.ui.NaviampOfflineAvailabilityUi(
                            listing.availableCount, listing.summary.trackIds.size))
                    },
                    recentPlaylistIds = supplement.recentPlaylistIds,
                    status = null,
                    refreshing = false,
                ),
                playlistChoices = emptyList(),
            )
        }
        return true
    }

    private suspend fun publishOfflineDetail(
        generation: Long,
        item: SharedMediaItemUi,
        provider: app.naviamp.domain.provider.MediaProvider?,
    ): Boolean {
        val sourceId = currentSourceId() ?: return false
        val hearts = pageHearts.begin()
        val saved = runCatching { offlinePlaylists.playlist(sourceId, item.id) }.getOrNull() ?: return false
        hearts.copies(provider, heartsOf(tracks = saved.availability.entries.map { it.track }))
        if (generation != detailGeneration || currentSourceId() != sourceId) return true
        if (stateStore.state.value.shell.playlistDetail.selectedPlaylist?.id != item.id) return true
        val playlist = saved.playlist
        val availability = saved.availability
        val shownHearts = hearts.hearts().of(FavoriteKind.Track)
        val tracks = availability.entries.map { it.track }.withTrackHearts(shownHearts)
        val coverArtUrl = offlineCoverArtUrl(provider)
        playlistsById = playlistsById + (playlist.id to playlist)
        offlinePlaylistIds = offlinePlaylistIds + playlist.id
        offlineUnavailableTrackIds = availability.entries.filterNot { it.available }.mapTo(mutableSetOf()) { it.track.id.value }
        mediaRegistry.updateSelectedPlaylist(playlist, availability.playableTracks.withTrackHearts(shownHearts),
            unavailableTracks = tracks.filter { it.id.value in offlineUnavailableTrackIds })
        val mapped = playlist.toSharedMediaItemUi(
            coverArtUrl = coverArtUrl,
            tracks = saved.snapshot.tracks,
            keepDownloadedActive = playlist.id in supplementSource.current().keepDownloadedPlaylistIds,
        ).copy(offlineAvailability = app.naviamp.ui.NaviampOfflineAvailabilityUi(
            availability.availableCount, availability.totalCount))
        stateStore.updateShell { shell ->
            shell.copy(
                playlistDetail = shell.playlistDetail.copy(
                    trackCapabilities = app.naviamp.ui.PlaylistTrackCapabilities(canAddToQueue = true),
                    selectedPlaylist = mapped,
                    detail = SharedPlaylistDetailUi(
                        playlist = mapped,
                        tracks = availability.entries.zip(tracks) { entry, track ->
                            track.toSharedTrackRowUi(coverArtUrl).copy(
                                canToggleFavorite = false,
                                hasAlbum = false,
                                hasArtist = false,
                                canStartRadio = false,
                                unavailableOffline = !entry.available,
                            )
                        },
                    ),
                    status = downloadFailures[playlist.id],
                    playbackProfile = playbackProfiles.playlistProfile(playlist.id),
                    playbackProfileStatus = null,
                ),
            )
        }
        return true
    }

    fun resetForSourceChange() {
        sourceGeneration++
        listGeneration++
        detailGeneration++
        playlistsById = emptyMap()
        listFromSaved = false
        offlinePlaylistIds = emptySet()
        offlineUnavailableTrackIds = emptySet()
        downloadFailures = emptyMap()
        mediaRegistry.updatePlaylists(emptyList())
        mediaRegistry.updateSelectedPlaylist(null, emptyList())
        stateStore.updateShell { shell -> shell.copy(
            playlists = app.naviamp.ui.NaviampPlaylistsScreenUi(sortMode = shell.playlists.sortMode),
            playlistChoices = emptyList(),
            playlistDetail = app.naviamp.ui.NaviampPlaylistDetailScreenUi(),
        ) }
    }

    suspend fun refreshAfterConnection() {
        resetForSourceChange()
        refresh()
    }

    internal suspend fun refreshAfterMutation(status: NaviampLabel) {
        refresh(finalStatus = status)
    }

    /** Reloads playlist kinds after smart-playlist access is renewed, including the open detail. */
    internal suspend fun refreshAfterReconnect() {
        refresh(finalStatus = NaviampPlaylistStatus.Connected)
        stateStore.state.value.shell.playlistDetail.selectedPlaylist
            ?.takeIf { it.id in playlistsById }
            ?.let { open(it) }
    }

    // Navidrome can expose a newly created smart playlist through OpenSubsonic
    // before its native playlist list identifies it as smart. Keep the creation
    // response's capabilities until the next ordinary refresh catches up.
    internal fun reconcileCreatedSmartPlaylist(created: Playlist) {
        val provider = providerSource.current() ?: return
        loadSavedList(provider)
        val current = playlistsById[created.id]
        if (current?.isSmart == true && current.canManage) return
        val corrected = created.copy(
            trackCount = current?.trackCount ?: created.trackCount,
            durationSeconds = current?.durationSeconds ?: created.durationSeconds,
            coverArtId = current?.coverArtId ?: created.coverArtId,
        )
        ++listGeneration
        playlistsById = playlistsById + (created.id to corrected)
        mediaRegistry.updatePlaylists(playlistsById.values.toList())
        saveLocalChange()
        val mapped = corrected.toSharedMediaItemUi(coverArtUrl = { id -> id?.let(provider::coverArtUrl) })
        stateStore.updateShell { shell ->
            shell.copy(
                playlists = shell.playlists.copy(
                    playlists = shell.playlists.playlists.filterNot { it.id == created.id } + mapped,
                ),
                playlistChoices = shell.playlistChoices.filterNot { it.id == created.id },
            )
        }
    }

    internal fun publishCreated(playlist: Playlist) {
        val provider = providerSource.current() ?: return
        ++listGeneration // A refresh begun before creation must not remove the new playlist.
        loadSavedList(provider)
        playlistsById = playlistsById + (playlist.id to playlist)
        mediaRegistry.updatePlaylists(playlistsById.values.toList())
        saveLocalChange()
        savedMemberships.storeListed(provider, playlist)
        val mapped = playlist.toSharedMediaItemUi(coverArtUrl = { id -> id?.let(provider::coverArtUrl) })
        stateStore.updateShell { shell ->
            shell.copy(
                playlists = shell.playlists.copy(
                    playlists = shell.playlists.playlists.filterNot { it.id == playlist.id } + mapped,
                    refreshing = false,
                    status = null,
                ),
                playlistChoices = shell.playlistChoices.filterNot { it.id == playlist.id } + playlist.toPlaylistChoiceUi(),
            )
        }
    }

    /** Marks [playlistId]'s saved songs unknown after a change whose result Naviamp did not read. */
    internal fun forgetContents(provider: app.naviamp.domain.provider.MediaProvider, playlistId: String) {
        savedMemberships.forget(provider, playlistId)
    }

    /** [tracks] have the hearts to show; see [NaviampCorePageHearts.playlistTracks]. */
    internal fun reconcileContents(playlistId: String, tracks: List<app.naviamp.domain.Track>) {
        val provider = providerSource.current() ?: return
        // The songs are confirmed by the server read that produced them.
        savedMemberships.storeChanged(provider, playlistId, tracks.map { it.id.value })
        val selected = stateStore.state.value.shell.playlistDetail.selectedPlaylist
        val playlist = playlistsById[playlistId]
            ?: selected?.takeIf { it.id == playlistId }?.let(::resolvePlaylist)
            ?: return
        val updated = playlist.copy(trackCount = tracks.size)
        ++listGeneration // An older list response cannot restore pre-mutation counts.
        playlistsById = playlistsById + (playlistId to updated)
        mediaRegistry.updatePlaylists(playlistsById.values.toList())
        saveLocalChange()
        val coverArtUrl = { id: String? -> id?.let(provider::coverArtUrl) }
        val mapped = updated.toSharedMediaItemUi(
            coverArtUrl = coverArtUrl,
            tracks = tracks,
            keepDownloadedActive = playlistId in supplementSource.current().keepDownloadedPlaylistIds,
        )
        if (selected?.id == playlistId) {
            ++detailGeneration // An older detail load cannot restore pre-mutation contents.
            mediaRegistry.updateSelectedPlaylist(updated, tracks)
        }
        stateStore.updateShell { shell ->
            shell.copy(
                playlists = shell.playlists.copy(
                    playlists = shell.playlists.playlists.map {
                        if (it.id == playlistId) mapped else it
                    },
                    refreshing = false,
                    status = null,
                ),
                playlistChoices = shell.playlistChoices.map {
                    if (it.id == playlistId) updated.toPlaylistChoiceUi() else it
                },
                playlistDetail = if (shell.playlistDetail.selectedPlaylist?.id == playlistId) {
                    shell.playlistDetail.copy(
                        selectedPlaylist = mapped,
                        detail = SharedPlaylistDetailUi(mapped, tracks.map { it.toSharedTrackRowUi(coverArtUrl).copy(canToggleFavorite = provider.capabilities.supportsTrackFavorites) }),
                        status = null,
                    )
                } else shell.playlistDetail,
            )
        }
    }

    internal fun resolvePlaylist(item: SharedMediaItemUi): Playlist =
        playlistsById[item.id] ?: Playlist(
            id = item.id,
            name = item.title,
            trackCount = item.trackCount ?: 0,
            isSmart = item.isSmartPlaylist,
            canEdit = item.canEditPlaylist,
            canManage = item.canManagePlaylist,
            kindUnresolved = item.playlistKindUnresolved,
        )

    private suspend fun open(item: SharedMediaItemUi) {
        val generation = ++detailGeneration
        mediaRegistry.updateSelectedPlaylist(null, emptyList())
        stateStore.updateShell { shell ->
            shell.copy(
                albumDetail = NaviampAlbumDetailScreenUi(),
                artistDetail = NaviampArtistDetailScreenUi(),
                playlistDetail = shell.playlistDetail.copy(
                    selectedPlaylist = item,
                    detail = null,
                    status = NaviampPlaylistStatus.Loading(item.title),
                    genreCatalog = supplementSource.current().genreCatalog,
                ),
            )
        }
        navigationController.openPlaylistDetail()
        val provider = providerSource.current()
        if (provider == null || connectionOffline()) {
            if (publishOfflineDetail(generation, item, provider)) return
            publishDetailFailure(
                item,
                if (provider == null) NaviampPlaylistStatus.DetailDisconnected else NaviampPlaylistStatus.DetailNotDownloadedOffline,
            )
            return
        }
        val playlist = resolvePlaylist(item)
        val coverArtUrl = { id: String? -> id?.let(provider::coverArtUrl) }
        loadLibraries(provider)
        runCatching { pageHearts.playlistTracks(provider, playlist.id) }
            .onSuccess { tracks ->
                if (generation != detailGeneration || !providerSource.isCurrent(provider)) return@onSuccess
                if (stateStore.state.value.shell.playlistDetail.selectedPlaylist?.id != playlist.id) return@onSuccess
                val resolvedPlaylist = playlist.copy(trackCount = tracks.size)
                if (playlist.id in playlistsById) {
                    playlistsById = playlistsById + (playlist.id to resolvedPlaylist)
                    mediaRegistry.updatePlaylists(playlistsById.values.toList())
                }
                offlinePlaylistIds = offlinePlaylistIds - playlist.id
                offlineUnavailableTrackIds = emptySet()
                mediaRegistry.updateSelectedPlaylist(resolvedPlaylist, tracks)
                val mappedPlaylist = resolvedPlaylist.toSharedMediaItemUi(
                    coverArtUrl = coverArtUrl,
                    tracks = tracks,
                    keepDownloadedActive = playlist.id in supplementSource.current().keepDownloadedPlaylistIds,
                )
                stateStore.updateShell { shell ->
                    shell.copy(
                        playlists = shell.playlists.copy(playlists = shell.playlists.playlists.map { card ->
                            if (card.id == playlist.id) {
                                card.copy(
                                    trackCount = mappedPlaylist.trackCount,
                                    subtitle = mappedPlaylist.subtitle,
                                    subtitleLabel = mappedPlaylist.subtitleLabel,
                                )
                            } else card
                        }),
                        playlistChoices = shell.playlistChoices.map { choice ->
                            if (choice.id == playlist.id) resolvedPlaylist.toPlaylistChoiceUi() else choice
                        },
                        playlistDetail = shell.playlistDetail.copy(
                            trackCapabilities = app.naviamp.ui.PlaylistTrackCapabilities(
                                canStartRadio = provider.capabilities.supportsTrackRadio,
                                canDownload = provider.capabilities.supportsDownloads,
                                canAddToQueue = true,
                                canAddToPlaylist = true,
                            ),
                            selectedPlaylist = mappedPlaylist,
                            detail = SharedPlaylistDetailUi(
                                playlist = mappedPlaylist,
                                tracks = tracks.map { track -> track.toSharedTrackRowUi(coverArtUrl).copy(
                                    canToggleFavorite = provider.capabilities.supportsTrackFavorites,
                                ) },
                            ),
                            status = downloadFailures[playlist.id] ?: NaviampPlaylistStatus.Connected,
                            playbackProfile = playbackProfiles.playlistProfile(resolvedPlaylist.id),
                            playbackProfileStatus = null,
                        ),
                    )
                }
            }
            .onFailure { cause ->
                if (generation == detailGeneration && providerSource.isCurrent(provider) &&
                    !publishOfflineDetail(generation, item, provider)) {
                    publishDetailFailure(item, NaviampPlaylistStatus.DetailLoadFailed(cause.message))
                }
            }
    }

    internal suspend fun loadLibraries(provider: app.naviamp.domain.provider.MediaProvider) {
        val generation = sourceGeneration
        val libraries = try {
            provider.libraries().map { app.naviamp.domain.settings.ConnectionFormMusicFolder(it.id, it.name) }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A failed optional name lookup must not prevent browsing or discard known names.
            return
        }
        if (generation != sourceGeneration || !providerSource.isCurrent(provider)) return
        stateStore.updateShell { shell -> shell.copy(
            playlists = shell.playlists.copy(availableLibraries = libraries,
                selectedConnectionLibraryIds = provider.selectedMusicFolderIds),
            playlistDetail = shell.playlistDetail.copy(availableLibraries = libraries,
                selectedConnectionLibraryIds = provider.selectedMusicFolderIds),
        ) }
    }

    private fun publishListFailure(status: NaviampLabel) {
        stateStore.updateShell { shell ->
            shell.copy(playlists = shell.playlists.copy(refreshing = false, status = status))
        }
    }

    private fun publishDetailFailure(item: SharedMediaItemUi, status: NaviampLabel) {
        stateStore.updateShell { shell ->
            shell.copy(
                playlistDetail = shell.playlistDetail.copy(
                    selectedPlaylist = item,
                    detail = null,
                    status = status,
                ),
            )
        }
    }
}
