package app.naviamp.ui

import app.naviamp.ui.generated.resources.Res
import app.naviamp.ui.generated.resources.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.naviamp.domain.smartplaylist.SmartPlaylistDefinition
import app.naviamp.domain.smartplaylist.SmartPlaylistEditingResult
import app.naviamp.domain.settings.ConnectionFormMusicFolder
import org.jetbrains.compose.resources.stringResource

@Composable
fun NaviampPlaylistsContent(
    colors: NaviampColors,
    screen: NaviampPlaylistsScreenUi,
    actions: NaviampPlaylistsActions,
    mediaActions: NaviampMediaActions,
    playlistChoices: List<NaviampPlaylistChoiceUi>,
) {
    PlaylistsContent(
        colors = colors,
        playlists = screen.playlists,
        recentPlaylistIds = screen.recentPlaylistIds,
        sortMode = screen.sortMode,
        status = screen.status?.resolve(),
        refreshing = screen.refreshing,
        onRefresh = actions.onRefresh,
        onSortModeChanged = actions.onSortModeChanged,
        onPlaylistAction = mediaActions.onMediaItemAction,
        onSmartPlaylistReferences = actions.smartPlaylist.onReferences,
        onSmartPlaylistPreview = actions.smartPlaylist.onPreview,
        onSmartPlaylistSyncLibrary = actions.smartPlaylist.onSyncLibrary,
        onSmartPlaylistSave = actions.smartPlaylist.onSave,
        onSmartPlaylistUpdate = actions.smartPlaylist.onUpdate,
        onSmartPlaylistSaveWithPassword = actions.smartPlaylist.onSaveWithPassword,
        onSmartPlaylistUpdateWithPassword = actions.smartPlaylist.onUpdateWithPassword,
        onSmartPlaylistLoad = actions.smartPlaylist.onInspect,
        onSmartPlaylistLoadWithPassword = actions.smartPlaylist.onInspectWithPassword,
        capabilities = NaviampSharedMediaCapabilities.playlist,
        playlistChoices = playlistChoices,
        availableLibraries = screen.availableLibraries,
        selectedConnectionLibraryIds = screen.selectedConnectionLibraryIds,
        genreCatalog = screen.genreCatalog,
    )
}

@Composable
private fun PlaylistsContent(
    colors: NaviampColors,
    playlists: List<SharedMediaItemUi>,
    recentPlaylistIds: List<String>,
    sortMode: SharedPlaylistSortMode,
    status: String?,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onSortModeChanged: (SharedPlaylistSortMode) -> Unit,
    onPlaylistAction: (NaviampMediaItemActionRequest) -> Unit,
    onSmartPlaylistSyncLibrary: NaviampSmartPlaylistSync?,
    onSmartPlaylistReferences: suspend () -> List<app.naviamp.domain.smartplaylist.SmartPlaylistReference> = { emptyList() },
    onSmartPlaylistPreview: suspend (SmartPlaylistDefinition) -> app.naviamp.domain.smartplaylist.SmartPlaylistPreview,
    onSmartPlaylistSave: suspend (SmartPlaylistDefinition) -> Unit,
    onSmartPlaylistUpdate: suspend (SharedMediaItemUi, SmartPlaylistDefinition) -> Unit,
    onSmartPlaylistSaveWithPassword: suspend (SmartPlaylistDefinition, String) -> Unit,
    onSmartPlaylistUpdateWithPassword: suspend (SharedMediaItemUi, SmartPlaylistDefinition, String) -> Unit,
    onSmartPlaylistLoad: suspend (SharedMediaItemUi) -> SmartPlaylistEditingResult,
    onSmartPlaylistLoadWithPassword: suspend (SharedMediaItemUi, String) -> SmartPlaylistEditingResult,
    capabilities: NaviampPlaylistMediaCapabilities,
    playlistChoices: List<NaviampPlaylistChoiceUi>,
    availableLibraries: List<ConnectionFormMusicFolder> = emptyList(),
    selectedConnectionLibraryIds: List<String> = emptyList(),
    genreCatalog: List<app.naviamp.domain.smartplaylist.SmartPlaylistGenreOption> = emptyList(),
) {
    var playlistToRename by remember { mutableStateOf<SharedMediaItemUi?>(null) }
    var playlistToDelete by remember { mutableStateOf<SharedMediaItemUi?>(null) }
    var playlistToAddToPlaylist by remember { mutableStateOf<SharedMediaItemUi?>(null) }
    val smartPlaylistEditor = rememberSmartPlaylistEditorLauncher(onSmartPlaylistLoad, playlists.map { it.title })
    val handlePlaylistAction: (NaviampMediaItemActionRequest) -> Unit = { request ->
        val command = (request.command as? NaviampMediaItemCommand.Playlist)?.command
        if (command == NaviampPlaylistMediaCommand.EditSmartPlaylist) {
            smartPlaylistEditor.request(request.item, SmartPlaylistEditorMode.Edit)
        } else {
            onPlaylistAction(request)
        }
    }
    val sortedPlaylists = playlists.sortedForPlaylistScreen(sortMode, recentPlaylistIds)

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            NaviampPageTitle(stringResource(Res.string.playlists_title), colors)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(
                    onClick = smartPlaylistEditor::create,
                    modifier = Modifier.size(44.dp),
                ) {
                    Icon(
                        NaviampIcons.Brain,
                        contentDescription = stringResource(Res.string.playlists_create_smart),
                        tint = colors.primaryText,
                        modifier = Modifier.size(24.dp),
                    )
                }
                SharedPlaylistSortMode.entries.forEach { mode ->
                    PlaylistSortIconButton(
                        mode = mode,
                        selected = sortMode == mode,
                        colors = colors,
                        onClick = { onSortModeChanged(mode) },
                    )
                }
                NaviampRowOverflowMenu(
                    colors = colors,
                    items = listOf(
                        NaviampRowMenuItem(stringResource(Res.string.library_refresh), NaviampIcons.Refresh, onRefresh, enabled = !refreshing),
                    ),
                )
            }
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
        ) {
            // A status (loading, offline, a failure) already says why the list is empty.
            if (sortedPlaylists.isEmpty() && status == null) {
                Text(stringResource(Res.string.playlists_empty), color = colors.secondaryText, fontSize = 12.sp)
            }
            status?.let {
                Text(it, color = colors.secondaryText, fontSize = 12.sp)
            }
            SmartPlaylistEditorLoadFailureText(smartPlaylistEditor.failure, colors)
            sortedPlaylists.forEach { playlist ->
                PlaylistListRow(
                    playlist = playlist,
                    colors = colors,
                    onAction = handlePlaylistAction,
                    capabilities = capabilities,
                    onRename = { playlistToRename = playlist },
                    onDelete = { playlistToDelete = playlist },
                    onAddToPlaylist = { playlistToAddToPlaylist = playlist },
                    onDuplicateSmartPlaylist = { smartPlaylistEditor.request(playlist, SmartPlaylistEditorMode.Duplicate) },
                )
            }
        }
    }

    playlistToRename?.let { playlist ->
        RenamePlaylistDialog(
            playlist = playlist,
            colors = colors,
            onDismiss = { playlistToRename = null },
            onConfirm = { name ->
                playlistToRename = null
                handlePlaylistAction(
                    playlist.playlistDetailRequest(NaviampPlaylistDetailCommand.Rename(name)),
                )
            },
        )
    }
    playlistToDelete?.let { playlist ->
        DeletePlaylistDialog(
            playlist = playlist,
            colors = colors,
            onDismiss = { playlistToDelete = null },
            onConfirm = {
                playlistToDelete = null
                handlePlaylistAction(
                    playlist.playlistDetailRequest(NaviampPlaylistDetailCommand.Delete),
                )
            },
        )
    }
    playlistToAddToPlaylist?.let { playlist ->
        AddToPlaylistDialog(
            title = playlist.title,
            colors = colors,
            playlists = playlistChoices,
            status = status,
            onDismissRequest = { playlistToAddToPlaylist = null },
            onAddToExisting = { choice ->
                playlistToAddToPlaylist = null
                handlePlaylistAction(
                    playlist.playlistDetailRequest(NaviampPlaylistDetailCommand.AddToPlaylist(choice)),
                )
            },
            onCreateAndAdd = { name ->
                playlistToAddToPlaylist = null
                handlePlaylistAction(
                    playlist.playlistDetailRequest(NaviampPlaylistDetailCommand.CreatePlaylistAndAdd(name)),
                )
            },
        )
    }
    SmartPlaylistEditorHost(
        launcher = smartPlaylistEditor,
        colors = colors,
        availableLibraries = availableLibraries,
        selectedConnectionLibraryIds = selectedConnectionLibraryIds,
        genreCatalog = genreCatalog,
        onReferences = onSmartPlaylistReferences,
        onPreview = onSmartPlaylistPreview,
        onSyncLibrary = onSmartPlaylistSyncLibrary,
        onInspectWithPassword = onSmartPlaylistLoadWithPassword,
        onCreate = { definition, password ->
            if (password == null) onSmartPlaylistSave(definition) else onSmartPlaylistSaveWithPassword(definition, password)
        },
        onUpdate = { playlist, definition, password ->
            if (password == null) onSmartPlaylistUpdate(playlist, definition)
            else onSmartPlaylistUpdateWithPassword(playlist, definition, password)
        },
    )
}

internal fun List<SharedMediaItemUi>.sortedForPlaylistScreen(
    sortMode: SharedPlaylistSortMode,
    recentPlaylistIds: List<String>,
): List<SharedMediaItemUi> = when (sortMode) {
    SharedPlaylistSortMode.Alphabetical -> sortedBy { it.title.lowercase() }
    SharedPlaylistSortMode.RecentlyPlayed -> sortedWith(
        compareBy<SharedMediaItemUi> {
            val index = recentPlaylistIds.indexOf(it.id)
            if (index == -1) Int.MAX_VALUE else index
        }.thenBy { it.title.lowercase() },
    )
}

@Composable
private fun PlaylistSortIconButton(
    mode: SharedPlaylistSortMode,
    selected: Boolean,
    colors: NaviampColors,
    onClick: () -> Unit,
) {
    val icon = when (mode) {
        SharedPlaylistSortMode.Alphabetical -> NaviampIcons.Alphabetical
        SharedPlaylistSortMode.RecentlyPlayed -> NaviampIcons.Clock
    }
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(if (selected) colors.accent else colors.controlSurface.copy(alpha = 0.72f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = stringResource(mode.labelResource),
            tint = if (selected) colors.onAccent else colors.secondaryText,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun PlaylistListRow(
    playlist: SharedMediaItemUi,
    colors: NaviampColors,
    onAction: (NaviampMediaItemActionRequest) -> Unit,
    capabilities: NaviampPlaylistMediaCapabilities,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onDuplicateSmartPlaylist: () -> Unit,
) {
    val duplicateSmartPlaylistLabel = stringResource(Res.string.playlists_duplicate_smart)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(5.dp))
            .background(Color.Black.copy(alpha = 0.12f))
            .clickable {
                onAction(playlist.playlistRequest(NaviampPlaylistMediaCommand.Select))
            }
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        MultiCoverArt(
            colors = colors,
            covers = listOfNotNull(playlist.coverArtUrl).ifEmpty { playlist.coverArtUrls },
            size = 44.dp,
            mediaKind = SharedMediaItemKind.Playlist,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (playlist.isSmartPlaylist) {
                    Icon(
                        NaviampIcons.Brain,
                        contentDescription = stringResource(Res.string.playlists_smart),
                        tint = colors.secondaryText,
                        modifier = Modifier.size(14.dp),
                    )
                }
                Text(
                    naviampMediaText(playlist.title),
                    color = colors.primaryText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                val offline = playlist.offlineAvailability
                Text(
                    offline?.let { offlineAvailabilityLabel(it) } ?: playlist.displaySubtitle(),
                    color = colors.secondaryText,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                MiniPlayerIconButton(
                    colors,
                    offline == null || offline.availableCount > 0,
                    NaviampTransportIcons.Play,
                    stringResource(Res.string.playlists_play),
                    onClick = {
                        onAction(playlist.playlistDetailRequest(NaviampPlaylistDetailCommand.Play(shuffle = false)))
                    },
                    size = 28.dp,
                )
                Spacer(Modifier.width(naviampTouchTargetGap(28.dp)))
                MiniPlayerIconButton(
                    colors,
                    if (offline == null) playlist.trackCount?.let { it > 1 } ?: true else offline.availableCount > 1,
                    NaviampTransportIcons.Shuffle,
                    stringResource(Res.string.playlists_shuffle),
                    onClick = {
                        onAction(playlist.playlistDetailRequest(NaviampPlaylistDetailCommand.Play(shuffle = true)))
                    },
                    size = 28.dp,
                )
                // The row's overflow button sits right after this column.
                Spacer(Modifier.width(naviampTouchTargetGap(28.dp)))
            }
        }
        NaviampRowOverflowMenu(
            colors = colors,
            items = (playlist.offlineAvailability?.let { offline ->
                playlistRowActions(canAddToQueue = capabilities.canAddToQueue && offline.availableCount > 0)
            } ?: playlistRowActions(
                canDownload = capabilities.canDownload,
                canKeepDownloaded = capabilities.canKeepDownloaded,
                keepDownloadedActive = playlist.keepDownloadedActive,
                canAddToQueue = capabilities.canAddToQueue,
                canAddToPlaylist = capabilities.canAddToPlaylist,
                canRename = capabilities.canRename && playlist.canEditPlaylist,
                canEditSmartPlaylist = capabilities.canEditSmartPlaylist && playlist.isSmartPlaylist && playlist.canManagePlaylist,
                canDuplicateSmartPlaylist = capabilities.canEditSmartPlaylist && playlist.isSmartPlaylist,
                duplicateSmartPlaylistLabel = duplicateSmartPlaylistLabel,
                canDelete = capabilities.canDelete && playlist.canManagePlaylist,
            )).mapNotNull { action ->
                when (action.action) {
                    NaviampAction.DownloadPlaylist -> NaviampRowMenuItem(
                        action.label.resolve(),
                        action.icon,
                        { onAction(playlist.playlistDetailRequest(NaviampPlaylistDetailCommand.Download(null))) },
                        action.enabled,
                    )
                    NaviampAction.KeepPlaylistDownloaded -> NaviampRowMenuItem(
                        action.label.resolve(),
                        action.icon,
                        {
                            onAction(playlist.playlistDetailRequest(NaviampPlaylistDetailCommand.Download(KeepDownloadedActionValue)))
                        },
                        action.enabled,
                    )
                    NaviampAction.AddToQueue -> NaviampRowMenuItem(
                        action.label.resolve(),
                        action.icon,
                        { onAction(playlist.playlistDetailRequest(NaviampPlaylistDetailCommand.AddToQueue)) },
                        action.enabled,
                    )
                    NaviampAction.AddPlaylistToPlaylist -> NaviampRowMenuItem(
                        action.label.resolve(),
                        action.icon,
                        { onAddToPlaylist() },
                        action.enabled,
                    )
                    NaviampAction.RenamePlaylist -> NaviampRowMenuItem(action.label.resolve(), action.icon, onRename, action.enabled)
                    NaviampAction.EditSmartPlaylist -> NaviampRowMenuItem(
                        action.label.resolve(),
                        action.icon,
                        {
                            onAction(playlist.playlistRequest(NaviampPlaylistMediaCommand.EditSmartPlaylist))
                        },
                        action.enabled,
                    )
                    NaviampAction.DuplicateSmartPlaylist ->
                        NaviampRowMenuItem(action.label.resolve(), action.icon, onDuplicateSmartPlaylist, action.enabled)
                    NaviampAction.DeletePlaylist -> NaviampRowMenuItem(action.label.resolve(), action.icon, onDelete, action.enabled)
                    else -> null
                }
            },
        )
    }
}

const val KeepDownloadedActionValue = "keep-downloaded"

private fun SharedMediaItemUi.playlistRequest(command: NaviampPlaylistMediaCommand) =
    NaviampMediaItemActionRequest(this, NaviampMediaItemCommand.Playlist(command))

private fun SharedMediaItemUi.playlistDetailRequest(command: NaviampPlaylistDetailCommand) =
    playlistRequest(NaviampPlaylistMediaCommand.Detail(command))

@Composable
fun NaviampPlaylistDetailContent(
    colors: NaviampColors,
    screen: NaviampPlaylistDetailScreenUi,
    actions: NaviampPlaylistDetailActions,
    playlistsActions: NaviampPlaylistsActions,
    playlistChoices: List<NaviampPlaylistChoiceUi>,
    scrollState: ScrollState = rememberScrollState(),
) {
    val detail = screen.detail
    if (detail == null) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
            IconButton(onClick = actions.onBack, modifier = Modifier.size(36.dp)) {
                Icon(NaviampIcons.Back, contentDescription = stringResource(Res.string.common_back), tint = colors.primaryText)
            }
            Text(
                screen.selectedPlaylist?.title ?: stringResource(Res.string.tv_playlist),
                color = colors.primaryText,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
            screen.status?.let { Text(it.resolve(), color = colors.secondaryText) }
        }
        return
    }
    PlaylistDetailContent(
        colors = colors,
        detail = detail,
        status = screen.status?.resolve(),
        onBack = actions.onBack,
        onPlayPlaylist = {
            actions.onPlaylistAction(
                NaviampPlaylistDetailActionRequest(
                    detail.playlist,
                    NaviampPlaylistDetailCommand.Play(shuffle = false),
                ),
            )
        },
        onShufflePlaylist = {
            actions.onPlaylistAction(
                NaviampPlaylistDetailActionRequest(
                    detail.playlist,
                    NaviampPlaylistDetailCommand.Play(shuffle = true),
                ),
            )
        },
        onAddPlaylistToQueue = {
            actions.onPlaylistAction(
                NaviampPlaylistDetailActionRequest(
                    detail.playlist,
                    NaviampPlaylistDetailCommand.AddToQueue,
                ),
            )
        },
        onDownloadPlaylist = {
            actions.onPlaylistAction(
                NaviampPlaylistDetailActionRequest(
                    detail.playlist,
                    NaviampPlaylistDetailCommand.Download(),
                ),
            )
        },
        onAddPlaylistToPlaylist = { choice ->
            choice?.let {
                actions.onPlaylistAction(
                    NaviampPlaylistDetailActionRequest(
                        detail.playlist,
                        NaviampPlaylistDetailCommand.AddToPlaylist(it),
                    ),
                )
            }
        },
        onCreatePlaylistAndAddPlaylist = { name ->
            actions.onPlaylistAction(
                NaviampPlaylistDetailActionRequest(
                    detail.playlist,
                    NaviampPlaylistDetailCommand.CreatePlaylistAndAdd(name),
                ),
            )
        },
        onCopyPlaylist = { name, deduplicate ->
            actions.onPlaylistAction(
                NaviampPlaylistDetailActionRequest(
                    detail.playlist,
                    NaviampPlaylistDetailCommand.Copy(name, deduplicate),
                ),
            )
        },
        onRenamePlaylist = { playlist, name ->
            actions.onPlaylistAction(
                NaviampPlaylistDetailActionRequest(
                    playlist,
                    NaviampPlaylistDetailCommand.Rename(name),
                ),
            )
        },
        onDeletePlaylist = { playlist ->
            actions.onPlaylistAction(
                NaviampPlaylistDetailActionRequest(playlist, NaviampPlaylistDetailCommand.Delete),
            )
        },
        playbackProfile = screen.playbackProfile,
        playbackProfileStatus = screen.playbackProfileStatus?.resolve(),
        onPlaybackProfileSaved = { profile ->
            actions.onPlaylistAction(
                NaviampPlaylistDetailActionRequest(
                    detail.playlist,
                    NaviampPlaylistDetailCommand.SavePlaybackProfile(profile),
                ),
            )
        },
        onUpdateStandardPlaylist = actions.onUpdateStandardPlaylist,
        onTrackAction = actions.onTrackAction,
        trackCapabilities = screen.trackCapabilities,
        onSmartPlaylistReferences = playlistsActions.smartPlaylist.onReferences,
        onSmartPlaylistPreview = playlistsActions.smartPlaylist.onPreview,
        onSmartPlaylistSyncLibrary = playlistsActions.smartPlaylist.onSyncLibrary,
        onSmartPlaylistSave = playlistsActions.smartPlaylist.onSave,
        onSmartPlaylistSaveWithPassword = playlistsActions.smartPlaylist.onSaveWithPassword,
        onSmartPlaylistUpdate = playlistsActions.smartPlaylist.onUpdate,
        onSmartPlaylistUpdateWithPassword = playlistsActions.smartPlaylist.onUpdateWithPassword,
        onSmartPlaylistLoad = playlistsActions.smartPlaylist.onInspect,
        onSmartPlaylistLoadWithPassword = playlistsActions.smartPlaylist.onInspectWithPassword,
        onReconnectSmartPlaylists = playlistsActions.smartPlaylist.onReconnect,
        onTrackSelected = { track ->
            actions.onTrackAction(SharedTrackRowActionRequest(track, SharedTrackRowAction.Select))
        },
        playlistChoices = playlistChoices,
        availableLibraries = screen.availableLibraries,
        selectedConnectionLibraryIds = screen.selectedConnectionLibraryIds,
        genreCatalog = screen.genreCatalog,
        detailScrollState = scrollState,
    )
}

@Composable
private fun PlaylistDetailContent(
    colors: NaviampColors,
    detail: SharedPlaylistDetailUi,
    status: String?,
    onBack: () -> Unit,
    onPlayPlaylist: () -> Unit,
    onShufflePlaylist: () -> Unit,
    onAddPlaylistToQueue: () -> Unit,
    onDownloadPlaylist: () -> Unit,
    onAddPlaylistToPlaylist: (NaviampPlaylistChoiceUi?) -> Unit,
    onCreatePlaylistAndAddPlaylist: (String) -> Unit,
    onCopyPlaylist: (String, Boolean) -> Unit,
    onRenamePlaylist: (SharedMediaItemUi, String) -> Unit,
    onDeletePlaylist: (SharedMediaItemUi) -> Unit,
    playbackProfile: app.naviamp.domain.playback.PlaybackProfile,
    playbackProfileStatus: String?,
    onPlaybackProfileSaved: (app.naviamp.domain.playback.PlaybackProfile) -> Unit,
    onUpdateStandardPlaylist: suspend (SharedMediaItemUi, List<SharedTrackRowUi>, List<SharedTrackRowUi>) -> Unit,
    onSmartPlaylistSyncLibrary: NaviampSmartPlaylistSync?,
    onSmartPlaylistReferences: suspend () -> List<app.naviamp.domain.smartplaylist.SmartPlaylistReference> = { emptyList() },
    onSmartPlaylistPreview: suspend (SmartPlaylistDefinition) -> app.naviamp.domain.smartplaylist.SmartPlaylistPreview,
    onSmartPlaylistSave: suspend (SmartPlaylistDefinition) -> Unit,
    onSmartPlaylistSaveWithPassword: suspend (SmartPlaylistDefinition, String) -> Unit,
    onSmartPlaylistUpdate: suspend (SharedMediaItemUi, SmartPlaylistDefinition) -> Unit,
    onSmartPlaylistUpdateWithPassword: suspend (SharedMediaItemUi, SmartPlaylistDefinition, String) -> Unit,
    onSmartPlaylistLoad: suspend (SharedMediaItemUi) -> SmartPlaylistEditingResult,
    onSmartPlaylistLoadWithPassword: suspend (SharedMediaItemUi, String) -> SmartPlaylistEditingResult,
    onTrackSelected: (SharedTrackRowUi) -> Unit,
    playlistChoices: List<NaviampPlaylistChoiceUi>,
    onReconnectSmartPlaylists: suspend (String) -> Unit = {},
    availableLibraries: List<ConnectionFormMusicFolder> = emptyList(),
    selectedConnectionLibraryIds: List<String> = emptyList(),
    genreCatalog: List<app.naviamp.domain.smartplaylist.SmartPlaylistGenreOption> = emptyList(),
    detailScrollState: ScrollState,
    onTrackAction: (SharedTrackRowActionRequest) -> Unit = {},
    trackCapabilities: PlaylistTrackCapabilities = PlaylistTrackCapabilities(),
) {
    var renameOpen by remember { mutableStateOf(false) }
    var deleteOpen by remember { mutableStateOf(false) }
    var reconnectOpen by remember(detail.playlist.id) { mutableStateOf(false) }
    var addToPlaylistOpen by remember { mutableStateOf(false) }
    var bulkToolsOpen by remember { mutableStateOf(false) }
    var playbackProfileOpen by remember(detail.playlist.id) { mutableStateOf(false) }
    var detailViewportBounds by remember { mutableStateOf(Rect.Zero) }
    val editSmartPlaylistLabel = stringResource(Res.string.playlists_edit_smart)
    val smartPlaylistEditor = rememberSmartPlaylistEditorLauncher(
        onSmartPlaylistLoad,
        playlistChoices.map { it.name } + detail.playlist.title,
    )
    val smartPlaylistLoading = smartPlaylistEditor.loading
    val requestSmartPlaylistEdit: () -> Unit = {
        smartPlaylistEditor.request(detail.playlist, SmartPlaylistEditorMode.Edit)
    }
    val duplicateSmartPlaylistLabel = stringResource(Res.string.playlists_duplicate_smart)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { coordinates ->
                detailViewportBounds = coordinates.boundsInWindow()
            },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            IconButton(onClick = onBack, modifier = Modifier.size(32.dp)) {
                Icon(
                    NaviampIcons.Back,
                    contentDescription = stringResource(Res.string.common_back),
                    tint = colors.primaryText,
                    modifier = Modifier.size(18.dp),
                )
            }
            if (detail.playlist.isSmartPlaylist) {
                if (detail.playlist.canManagePlaylist) {
                    IconButton(
                        onClick = requestSmartPlaylistEdit,
                        enabled = !smartPlaylistLoading,
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            NaviampIcons.Brain,
                            contentDescription = editSmartPlaylistLabel,
                            tint = colors.secondaryText,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                } else {
                    Icon(
                        NaviampIcons.Brain,
                        contentDescription = stringResource(Res.string.playlists_smart),
                        tint = colors.secondaryText,
                        modifier = Modifier.size(18.dp),
                    )
                }
            } else {
                Icon(
                    NaviampIcons.Playlist,
                    contentDescription = stringResource(Res.string.playlists_title),
                    tint = colors.secondaryText,
                    modifier = Modifier.size(18.dp),
                )
            }
            Text(
                naviampMediaText(detail.playlist.title),
                color = colors.primaryText,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            MultiCoverArt(
                colors = colors,
                covers = listOfNotNull(detail.playlist.coverArtUrl).ifEmpty {
                    detail.tracks.mapNotNull { it.coverArtUrl }.distinct().take(4)
                },
                size = 96.dp,
                mediaKind = SharedMediaItemKind.Playlist,
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                val offline = detail.playlist.offlineAvailability
                Text(offline?.let { offlineAvailabilityLabel(it) } ?: detail.playlist.displaySubtitle(), color = colors.secondaryText, fontSize = 12.sp)
                if (offline != null) Text(offlinePlaylistSavedCopyNote(), color = colors.secondaryText, fontSize = 11.sp)
                if (offline == null && detail.playlist.playlistKindUnresolved) {
                    Text(stringResource(Res.string.playlists_kind_unresolved), color = colors.secondaryText, fontSize = 11.sp)
                }
                status?.let {
                    Text(it, color = colors.secondaryText, fontSize = 11.sp,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                NaviampResponsiveActionRow(
                    colors = colors,
                    actions = if (offline != null) buildList {
                        add(NaviampDetailAction(stringResource(Res.string.playlists_play), NaviampTransportIcons.Play, onPlayPlaylist, offline.availableCount > 0))
                        add(NaviampDetailAction(stringResource(Res.string.playlists_shuffle), NaviampTransportIcons.Shuffle, onShufflePlaylist, offline.availableCount > 1))
                        add(NaviampDetailAction(stringResource(Res.string.playlists_add_to_queue), NaviampIcons.Queue, onAddPlaylistToQueue, offline.availableCount > 0))
                        add(NaviampDetailAction(stringResource(Res.string.misc2_playback_profile), NaviampIcons.Settings, { playbackProfileOpen = true }, offline.availableCount > 0))
                    } else buildList {
                        add(NaviampDetailAction(stringResource(Res.string.playlists_play), NaviampTransportIcons.Play, onPlayPlaylist, detail.tracks.isNotEmpty()))
                        add(NaviampDetailAction(stringResource(Res.string.playlists_shuffle), NaviampTransportIcons.Shuffle, onShufflePlaylist, detail.tracks.size > 1))
                        if (detail.playlist.playlistKindUnresolved) {
                            add(NaviampDetailAction(stringResource(Res.string.common_reconnect), NaviampIcons.Refresh, { reconnectOpen = true }))
                        }
                        if (detail.playlist.isSmartPlaylist && detail.playlist.canManagePlaylist) {
                            add(
                                NaviampDetailAction(
                                    editSmartPlaylistLabel,
                                    NaviampIcons.Brain,
                                    requestSmartPlaylistEdit,
                                    enabled = !smartPlaylistLoading,
                                ),
                            )
                        } else if (detail.playlist.canEditPlaylist) {
                            add(NaviampDetailAction(stringResource(Res.string.playlists_rename_title), NaviampIcons.Edit, { renameOpen = true }))
                        }
                        if (detail.playlist.isSmartPlaylist) {
                            add(
                                NaviampDetailAction(
                                    duplicateSmartPlaylistLabel,
                                    NaviampIcons.Duplicate,
                                    { smartPlaylistEditor.request(detail.playlist, SmartPlaylistEditorMode.Duplicate) },
                                    enabled = !smartPlaylistLoading,
                                ),
                            )
                        }
                        add(NaviampDetailAction(stringResource(Res.string.playlists_add_to_queue), NaviampIcons.Queue, onAddPlaylistToQueue, detail.tracks.isNotEmpty()))
                        add(NaviampDetailAction(stringResource(Res.string.playlists_download), NaviampIcons.Downloads, onDownloadPlaylist, detail.tracks.isNotEmpty()))
                        add(NaviampDetailAction(stringResource(Res.string.misc2_playback_profile), NaviampIcons.Settings, { playbackProfileOpen = true }, detail.tracks.isNotEmpty()))
                        if (!detail.playlist.isSmartPlaylist) {
                            add(NaviampDetailAction(stringResource(Res.string.playlists_add_to_playlist), NaviampIcons.Playlist, { addToPlaylistOpen = true }, detail.tracks.isNotEmpty()))
                            if (detail.playlist.canEditPlaylist) add(NaviampDetailAction(stringResource(Res.string.playlists_bulk_tools_title), NaviampIcons.Settings, { bulkToolsOpen = true }, detail.tracks.isNotEmpty()))
                        }
                        if (detail.playlist.canManagePlaylist) add(NaviampDetailAction(stringResource(Res.string.playlists_delete_title), NaviampIcons.Trash, { deleteOpen = true }))
                    },
                )
                SmartPlaylistEditorLoadFailureText(smartPlaylistEditor.failure, colors)
                playbackProfileStatus?.let { message ->
                    Text(message, color = colors.secondaryText, fontSize = 11.sp)
                }
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(detailScrollState),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
        androidx.compose.runtime.key(detail.playlist.id) {
            if (detail.playlist.offlineAvailability != null) {
                OfflinePlaylistTrackList(
                    colors = colors,
                    tracks = detail.tracks,
                    onTrackSelected = onTrackSelected,
                    onTrackAction = onTrackAction,
                    capabilities = trackCapabilities,
                )
            } else if (detail.playlist.isSmartPlaylist || !detail.playlist.canEditPlaylist) {
                SmartPlaylistTrackList(
                    colors = colors,
                    tracks = detail.tracks,
                    onTrackSelected = onTrackSelected,
                    onTrackAction = onTrackAction,
                    capabilities = trackCapabilities,
                    playlistChoices = playlistChoices.filterNot { it.id == detail.playlist.id },
                    isSmartPlaylist = detail.playlist.isSmartPlaylist,
                )
            } else {
                StandardPlaylistManagementList(
                    colors = colors,
                    initialTracks = detail.tracks,
                    onTrackSelected = onTrackSelected,
                    onSave = { tracks -> onUpdateStandardPlaylist(detail.playlist, detail.tracks, tracks) },
                    onSaveWithBaseline = { baseline, tracks -> onUpdateStandardPlaylist(detail.playlist, baseline, tracks) },
                    onTrackAction = onTrackAction,
                    capabilities = trackCapabilities,
                    playlistChoices = playlistChoices.filterNot { it.id == detail.playlist.id },
                    externallyDisplayedStatus = status,
                    scrollState = detailScrollState,
                    dragViewportTop = detailViewportBounds.top,
                    dragViewportBottom = detailViewportBounds.bottom,
                )
            }
        }
        }
    }

    if (renameOpen) {
        RenamePlaylistDialog(
            playlist = detail.playlist,
            colors = colors,
            onDismiss = { renameOpen = false },
            onConfirm = { name ->
                renameOpen = false
                onRenamePlaylist(detail.playlist, name)
            },
        )
    }
    if (reconnectOpen) {
        SmartPlaylistReconnectPasswordDialog(
            colors = colors,
            onDismissRequest = { reconnectOpen = false },
            onReconnect = onReconnectSmartPlaylists,
            onReconnected = { reconnectOpen = false },
        )
    }
    if (deleteOpen) {
        DeletePlaylistDialog(
            playlist = detail.playlist,
            colors = colors,
            onDismiss = { deleteOpen = false },
            onConfirm = {
                deleteOpen = false
                onDeletePlaylist(detail.playlist)
            },
        )
    }
    if (addToPlaylistOpen) {
        AddToPlaylistDialog(
            title = detail.playlist.title,
            colors = colors,
            playlists = playlistChoices,
            status = status,
            onDismissRequest = { addToPlaylistOpen = false },
            onAddToExisting = { choice ->
                addToPlaylistOpen = false
                onAddPlaylistToPlaylist(choice)
            },
            onCreateAndAdd = { name ->
                addToPlaylistOpen = false
                onCreatePlaylistAndAddPlaylist(name)
            },
        )
    }
    if (bulkToolsOpen) {
        PlaylistBulkToolsDialog(
            detail = detail,
            colors = colors,
            playlists = playlistChoices,
            onDismissRequest = { bulkToolsOpen = false },
            onCopyPlaylist = { name, deduplicate ->
                bulkToolsOpen = false
                onCopyPlaylist(name, deduplicate)
            },
            onAddToExisting = { choice ->
                bulkToolsOpen = false
                onAddPlaylistToPlaylist(choice)
            },
            onCreateAndAdd = { name ->
                bulkToolsOpen = false
                onCreatePlaylistAndAddPlaylist(name)
            },
        )
    }
    SmartPlaylistEditorHost(
        launcher = smartPlaylistEditor,
        colors = colors,
        availableLibraries = availableLibraries,
        selectedConnectionLibraryIds = selectedConnectionLibraryIds,
        genreCatalog = genreCatalog,
        onReferences = onSmartPlaylistReferences,
        onPreview = onSmartPlaylistPreview,
        onSyncLibrary = onSmartPlaylistSyncLibrary,
        onInspectWithPassword = onSmartPlaylistLoadWithPassword,
        onCreate = { definition, password ->
            if (password == null) onSmartPlaylistSave(definition) else onSmartPlaylistSaveWithPassword(definition, password)
        },
        onUpdate = { playlist, definition, password ->
            if (password == null) onSmartPlaylistUpdate(playlist, definition)
            else onSmartPlaylistUpdateWithPassword(playlist, definition, password)
        },
    )
    if (playbackProfileOpen) {
        PlaybackProfileDialog(
            title = stringResource(Res.string.misc2_playlist_playback_profile_title, detail.playlist.title),
            initialProfile = playbackProfile,
            colors = colors,
            onDismissRequest = { playbackProfileOpen = false },
            onSave = onPlaybackProfileSaved,
        )
    }
}

@Composable
private fun PlaylistBulkToolsDialog(
    detail: SharedPlaylistDetailUi,
    colors: NaviampColors,
    playlists: List<NaviampPlaylistChoiceUi>,
    onDismissRequest: () -> Unit,
    onCopyPlaylist: (String, Boolean) -> Unit,
    onAddToExisting: (NaviampPlaylistChoiceUi) -> Unit,
    onCreateAndAdd: (String) -> Unit,
) {
    val defaultCopyName = stringResource(Res.string.playlists_copy_suffix, detail.playlist.title)
    var copyName by remember(detail.playlist.title) {
        mutableStateOf(defaultCopyName)
    }
    val deduplicatedCount = remember(detail.tracks) { detail.tracks.distinctBy { it.id }.size }
    NaviampPopupPresence()
    NaviampAlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(stringResource(Res.string.playlists_bulk_tools_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    stringResource(Res.string.playlists_bulk_count, detail.tracks.size, deduplicatedCount),
                    color = colors.secondaryText,
                    fontSize = 12.sp,
                )
                OutlinedTextField(
                    colors = naviampOutlinedTextFieldColors(colors),
                    value = copyName,
                    onValueChange = { copyName = it },
                    label = { Text(stringResource(Res.string.playlists_new_name)) },
                    singleLine = true,
                    modifier = Modifier.naviampTextInputFocus(),
                )
                TextButton(
                    enabled = detail.tracks.isNotEmpty() && copyName.isNotBlank(),
                    onClick = { onCopyPlaylist(copyName.trim(), false) },
                ) {
                    Text(stringResource(Res.string.playlists_copy))
                }
                TextButton(
                    enabled = detail.tracks.isNotEmpty() && copyName.isNotBlank(),
                    onClick = { onCopyPlaylist(copyName.trim(), true) },
                ) {
                    Text(stringResource(Res.string.playlists_copy_deduplicated))
                }
                Text(stringResource(Res.string.playlists_merge_copy), color = colors.secondaryText, fontSize = 12.sp)
                playlists.take(6).forEach { playlist ->
                    TextButton(onClick = { onAddToExisting(playlist) }) {
                        Text(naviampMediaText(playlist.name), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                TextButton(
                    enabled = copyName.isNotBlank(),
                    onClick = { onCreateAndAdd(copyName.trim()) },
                ) {
                    Text(stringResource(Res.string.playlists_create_and_add))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismissRequest) {
                Text(stringResource(Res.string.common_close))
            }
        },
    )
}

@Composable
fun MultiCoverArt(
    colors: NaviampColors,
    covers: List<String>,
    size: Dp,
    cornerRadius: Dp = 4.dp,
    mediaKind: SharedMediaItemKind,
    diagnosticLabel: String? = null,
) {
    val resolvedRadius = resolvedMediaArtworkCornerRadius(mediaKind, size, cornerRadius)
    val visibleCovers = covers.distinct().take(4)
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(resolvedRadius)),
    ) {
        when (visibleCovers.size) {
            0 -> NaviampCoverArt(null, colors, size, resolvedRadius, mediaKind = mediaKind)
            1 -> NaviampCoverArt(visibleCovers[0], colors, size, resolvedRadius, mediaKind = mediaKind, diagnosticLabel = diagnosticLabel)
            else -> {
                val cell = size / 2
                Column {
                    Row {
                        NaviampCoverArt(visibleCovers[0], colors, cell, 0.dp, mediaKind = SharedMediaItemKind.Album)
                        NaviampCoverArt(visibleCovers[1], colors, cell, 0.dp, mediaKind = SharedMediaItemKind.Album)
                    }
                    Row {
                        NaviampCoverArt(visibleCovers.getOrElse(2) { visibleCovers[0] }, colors, cell, 0.dp, mediaKind = SharedMediaItemKind.Album)
                        NaviampCoverArt(
                            visibleCovers.getOrElse(3) { visibleCovers.getOrElse(2) { visibleCovers[1] } },
                            colors,
                            cell,
                            0.dp,
                            mediaKind = SharedMediaItemKind.Album,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun RenamePlaylistDialog(
    playlist: SharedMediaItemUi,
    colors: NaviampColors,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember(playlist.id) { mutableStateOf(playlist.title) }
    NaviampPopupPresence()
    NaviampAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.playlists_rename_title)) },
        text = {
            OutlinedTextField(
                colors = naviampOutlinedTextFieldColors(colors),
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(Res.string.playlists_name)) },
                singleLine = true,
                modifier = Modifier.naviampTextInputFocus(),
            )
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = { onConfirm(name) }) {
                Text(stringResource(Res.string.common_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.common_cancel))
            }
        },
        containerColor = colors.controlSurface,
        titleContentColor = colors.primaryText,
        textContentColor = colors.secondaryText,
    )
}

@Composable
fun DeletePlaylistDialog(
    playlist: SharedMediaItemUi,
    colors: NaviampColors,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    NaviampPopupPresence()
    NaviampAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.playlists_delete_title)) },
        text = { Text(stringResource(Res.string.playlists_delete_message, playlist.title)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(Res.string.common_delete))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.common_cancel))
            }
        },
        containerColor = colors.controlSurface,
        titleContentColor = colors.primaryText,
        textContentColor = colors.secondaryText,
    )
}
