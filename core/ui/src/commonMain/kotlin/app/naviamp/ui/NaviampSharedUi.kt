package app.naviamp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import app.naviamp.domain.settings.WideNowPlayingLayout
import app.naviamp.domain.settings.albumArtworkPreference
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Dp
import app.naviamp.domain.settings.ConnectionFormHeader
import app.naviamp.domain.settings.ConnectionFormMusicFolder
import app.naviamp.domain.settings.ConnectionFormSecondaryUrl
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.AlbumCollectionLayout
import app.naviamp.domain.settings.AlbumSortOrder
import app.naviamp.domain.settings.toggleSelectedMusicFolderId
import app.naviamp.domain.playback.PlaybackProgress
import app.naviamp.ui.generated.resources.Res
import app.naviamp.ui.generated.resources.*
import kotlinx.coroutines.flow.StateFlow
import org.jetbrains.compose.resources.stringResource

/** [playbackProgress] is the presented timeline for whichever output plays, including a remote target. */
@Composable
@NonRestartableComposable
fun NaviampSharedAppShell(
    modifier: Modifier = Modifier,
    uiState: NaviampAppShellUiState,
    settingsSync: NaviampSettingsSyncUi = NaviampSettingsSyncUi(),
    playbackProgress: StateFlow<PlaybackProgress>? = null,
    visualizerBandsProvider: () -> List<Float> = { uiState.nowPlaying?.visualizerFrame?.bands.orEmpty() },
    actions: NaviampAppShellActions,
    syncActions: NaviampSettingsSyncActions,
    applicationUpdateChecker: NaviampApplicationUpdateChecker? = null,
    updateNotices: NaviampUpdateNoticeScheduler? = null,
    castOutput: NaviampCastOutputUi = NaviampCastOutputUi(),
    onCastPicker: () -> Unit = {},
    onCastSelectLocal: () -> Unit = {},
) {
    NaviampBackNavigation(uiState, actions, modifier) { contentModifier ->
        NaviampSharedAppShellContent(modifier = contentModifier, uiState = uiState, settingsSync = settingsSync, playbackProgress = playbackProgress, visualizerBandsProvider = visualizerBandsProvider, actions = actions, syncActions = syncActions, applicationUpdateChecker = applicationUpdateChecker, updateNotices = updateNotices, castOutput = castOutput, onCastPicker = onCastPicker, onCastSelectLocal = onCastSelectLocal)
    }
}

@Composable
private fun NaviampSharedAppShellContent(
    modifier: Modifier = Modifier,
    uiState: NaviampAppShellUiState,
    settingsSync: NaviampSettingsSyncUi = NaviampSettingsSyncUi(),
    playbackProgress: StateFlow<PlaybackProgress>? = null,
    visualizerBandsProvider: () -> List<Float> = { uiState.nowPlaying?.visualizerFrame?.bands.orEmpty() },
    actions: NaviampAppShellActions,
    syncActions: NaviampSettingsSyncActions,
    applicationUpdateChecker: NaviampApplicationUpdateChecker? = null,
    updateNotices: NaviampUpdateNoticeScheduler? = null,
    castOutput: NaviampCastOutputUi = NaviampCastOutputUi(),
    onCastPicker: () -> Unit = {},
    onCastSelectLocal: () -> Unit = {},
) {
    val navigationActions = actions.navigationActions
    val connectionActions = actions.connectionActions
    val valueActions = actions.valueActions
    val maintenanceActions = actions.maintenanceActions
    val searchActions = actions.searchActions
    val artistMixActions = actions.artistMixActions
    val albumMixActions = actions.albumMixActions
    val genreMixActions = actions.genreMixActions
    val sonicPathActions = actions.sonicPathActions
    val sonicMixActions = actions.sonicMixActions
    val downloadsActions = actions.downloadsActions
    val libraryActions = actions.libraryActions
    val playlistsActions = actions.playlistsActions
    val radioActions = actions.radioActions
    val albumDetailActions = actions.albumDetailActions
    val artistDetailActions = actions.artistDetailActions
    val playlistDetailActions = actions.playlistDetailActions
    val homeActions = actions.homeActions
    val mediaActions = actions.mediaActions
    val connectActions = actions.connectActions
    val connectionSettings = uiState.connectionSettings
    val general = uiState.general
    val playback = uiState.playback
    val cache = uiState.cache
    val shellChrome = uiState.shellChrome
    val search = uiState.search
    val home = uiState.home
    val artistMixBuilder = uiState.artistMixBuilder
    val albumMixBuilder = uiState.albumMixBuilder
    val genreMixBuilder = uiState.genreMixBuilder
    val sonicPathBuilder = uiState.sonicPathBuilder
    val sonicMixBuilder = uiState.sonicMixBuilder
    val library = uiState.library
    val downloads = uiState.downloads
    val playlists = uiState.playlists
    val playlistChoices = uiState.playlistChoices
    val radio = uiState.radio
    val albumDetail = uiState.albumDetail
    val artistDetail = uiState.artistDetail
    val playlistDetail = uiState.playlistDetail
    val remoteNowPlaying = uiState.connect.remoteNowPlaying.takeUnless { castOutput.selected }
    var radioDjCreationOpen by remember { mutableStateOf(false) }
    val nowPlaying = rememberEqualInstance((remoteNowPlaying ?: uiState.nowPlaying)?.withSelectedRemoteOutput(uiState.connect)
        ?.withCastOutput(
            castOutput,
            stringResource(Res.string.connect_remote_unavailable).takeIf { castOutput.unavailable },
        )
        ?.let { playing ->
            playing.withDisplaySettings(
                general.interfaceSettings.nowPlaying,
                general.interfaceSettings.albumArtworkPreference(connectionSettings.currentSourceId, playing.albumId),
            )
        })
    val nowPlayingActions = rememberEqualInstance((if (remoteNowPlaying != null) {
        connectActions?.remoteNowPlayingActions?.withLocalDisplayActions(actions.nowPlayingActions)
            ?: actions.nowPlayingActions
    } else {
        actions.nowPlayingActions
    }).withSelectedRemoteOutputAction(uiState.connect, connectActions)
        .withCastOutputActions(castOutput, onCastPicker, onCastSelectLocal)
        .copy(onCreateRadioDj = { radioDjCreationOpen = true }))
    // Opening and closing Now Playing must not recompose the browse screen, which does not
    // read the open flag; it learns about the player layout through showFullNowPlaying.
    val browseUiState = rememberEqualInstance(
        uiState.copy(shellChrome = uiState.shellChrome.copy(nowPlayingOpen = false, playerDocked = false)),
    )
    PreloadNaviampNowPlayingArtwork(nowPlaying)
    val supportsDownloads = shellChrome.supportsDownloads
    val selectedRoute = shellChrome.selectedRoute
    val nowPlayingOpen = shellChrome.nowPlayingOpen
    val connection = connectionSettings.connection
    val status = connection.status?.text().orEmpty()
    val serverVersion = connection.serverVersion
    val connected = connection.connected
    val editingConnection = connection.editingConnection
    val restoringConnection = connection.restoringConnection
    val connectionForm = connection.form
    val interfaceSettings = general.interfaceSettings
    val playbackSettings = playback.settings
    val cacheSettings = cache.settings
    val diagnostics = cache.diagnostics
    val about = general.about
    val savedConnections = connection.savedConnections
    val isConnectionFormOpen = connection.editingConnection
    val isConnecting = connection.isConnecting
    val connectionStatus = connection.status?.text()
    val settingsSyncStatus = settingsSync.statusText()
    val settingsSyncAutoExportEnabled = settingsSync.autoExportEnabled
    val availableMusicFolders = connection.availableMusicFolders
    val musicFoldersStatus = if (connection.musicFoldersLoadFailed) stringResource(Res.string.connection_music_folders_failed) else null
    val hasSavedConnection = connection.hasSavedConnection
    val supportsReplayGain = playback.replayGainAvailable
    val supportsGapless = playback.gaplessAvailable
    val supportsCrossfade = playback.crossfadeAvailable
    val supportsEqualizer = playback.equalizerAvailable
    val supportsSonicSimilarity = playback.sonicSimilarityAvailable
    val connectionCapabilities = connectionSettings.capabilities
    val showMobileNetworkQuality = playback.showMobileNetworkQuality
    val downloadLocations = cache.downloadLocations
    val audioCacheLocations = cache.audioCacheLocations
    val selectedDownloadLocationId = cache.selectedDownloadLocationId
    val selectedAudioCacheLocationId = cache.selectedAudioCacheLocationId
    val colors = NaviampColors.Dark
    NaviampFontSizeScope(
        fontSize = interfaceSettings.generalFontSize,
        includeStandardScale = true,
    ) {
    NaviampApplicationUpdates(shellChrome, interfaceSettings, about.version, applicationUpdateChecker, updateNotices) {
    val settingsPreview = remember { NaviampSettingsLivePreview() }
    val connectionFormPresence = remember { NaviampSettingsConnectionFormPresence() }
    CompositionLocalProvider(
        LocalNaviampSettingsLivePreview provides settingsPreview,
        LocalNaviampSettingsConnectionFormPresence provides connectionFormPresence,
        LocalSquareAlbumArtwork provides interfaceSettings.squareAlbumArtwork,
        LocalTrackSwipeSettings provides interfaceSettings.trackSwipes,
        LocalNaviampTooltipsEnabled provides interfaceSettings.showDesktopTooltips,
    ) {
    val canShowNowPlaying = sharedCanShowNowPlaying(
        connected = connected,
        remoteNowPlayingAvailable = remoteNowPlaying != null,
    )
    val nowPlayingAvailable = canShowNowPlaying && !restoringConnection && nowPlaying != null
    val outerContentScrollState = rememberScrollState()
    LaunchedEffect(editingConnection) {
        if (editingConnection) {
            outerContentScrollState.scrollTo(0)
        }
    }
    LaunchedEffect(connection.statusIsError, connection.status, connection.errorOccurrence) {
        if (connection.statusIsError && connection.status != null) {
            outerContentScrollState.animateScrollTo(0)
        }
    }
    val routeCanUseOwnScroll = sharedRouteUsesOwnScroll(
        connected = connected,
        editingConnection = editingConnection,
        selectedRoute = selectedRoute,
    ) &&
        !restoringConnection &&
        (
            albumDetail.selectedAlbum != null ||
                artistDetail.selectedArtist != null ||
                playlistDetail.selectedPlaylist != null ||
                selectedRoute == SharedRoute.Home ||
                selectedRoute == SharedRoute.Search ||
                selectedRoute == SharedRoute.Playlists ||
                selectedRoute == SharedRoute.Library ||
                selectedRoute == SharedRoute.ArtistMix ||
                selectedRoute == SharedRoute.AlbumMix ||
                selectedRoute == SharedRoute.GenreMix ||
                selectedRoute == SharedRoute.SonicPath ||
                selectedRoute == SharedRoute.SonicMix ||
                selectedRoute == SharedRoute.Radio ||
                selectedRoute == SharedRoute.Downloads ||
                selectedRoute == SharedRoute.Settings
            )
    val albumPlayerColors = rememberNaviampCoverArtPlayerColors(nowPlaying?.coverArtUrl, colors)
    val appBackground = naviampAppBackgroundUi(
        interfaceSettings = settingsPreview.applyTo(interfaceSettings),
        coverArtUrl = nowPlaying?.coverArtUrl,
        albumPlayerColors = albumPlayerColors,
        colors = colors,
    )
    val nowPlayingPlayerColors = animatedNaviampPlayerColors(appBackground.targetPlayerColors)
    // A new ColorScheme instance would recompose every Material component on each shell update.
    val colorScheme = remember(colors) {
        darkColorScheme(
            background = colors.background,
            surface = colors.controlSurface,
            primary = colors.accent,
            onPrimary = colors.onAccent,
            onBackground = colors.primaryText,
            onSurface = colors.primaryText,
        )
    }
    MaterialTheme(
        colorScheme = colorScheme,
        typography = rememberNaviampTypography(interfaceSettings),
    ) {
        uiState.playlistMembership?.let { membership ->
            NaviampFontSizeScope(interfaceSettings.nowPlayingFontSize, interfaceSettings.generalFontSize) {
                TrackPlaylistMembershipDialog(
                    membership = membership,
                    colors = colors,
                    onToggle = nowPlayingActions.onPlaylistMembershipToggled,
                    onCreate = nowPlayingActions.onMembershipPlaylistCreated,
                    onRetry = nowPlayingActions.onPlaylistMembershipRetried,
                    onApply = nowPlayingActions.onPlaylistMembershipApplied,
                    onDismissRequest = nowPlayingActions.onPlaylistMembershipDismissed,
                )
            }
        }
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
        ) {
            NaviampAppBackground(
                background = appBackground,
                colors = colors,
                playerColors = nowPlayingPlayerColors,
            )
            // Phone-sized windows slide Now Playing over the browse screen; workspace layouts
            // keep replacing the route content as before.
            val sheetPresentation = !supportsPlayerWorkspace(maxWidth.value, maxHeight.value)
            val nowPlayingPresentable = nowPlayingAvailable &&
                !sharedConnectionFormHidesFullNowPlaying(editingConnection, selectedRoute, sheetPresentation)
            val showFullNowPlaying = nowPlayingPresentable && nowPlayingOpen && !sheetPresentation
            val routeUsesOwnScroll = routeCanUseOwnScroll && !showFullNowPlaying
            val sheetState = rememberNaviampNowPlayingSheetState(
                open = nowPlayingPresentable && nowPlayingOpen && sheetPresentation,
            )
            NaviampNowPlayingSheetLayers(
                state = sheetState,
                onClose = navigationActions.onCloseNowPlaying,
                sheet = {
                    if (nowPlaying != null) {
                        NaviampFontSizeScope(interfaceSettings.nowPlayingFontSize, interfaceSettings.generalFontSize) {
                            FullNowPlaying(
                                nowPlaying, playbackProgress, colors, nowPlayingPlayerColors, visualizerBandsProvider,
                                shellChrome.selectedVisualizer, nowPlayingActions, interfaceSettings.nowPlaying,
                            )
                        }
                    }
                },
                base = {
                    Column(
                        modifier
                            .fillMaxSize()
                            .naviampContentInsets(systemInsets = if (showFullNowPlaying) WindowInsets(0) else WindowInsets.safeDrawing),
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .then(
                                    if (showFullNowPlaying || routeUsesOwnScroll) {
                                        Modifier
                                    } else {
                                        Modifier.verticalScroll(outerContentScrollState)
                                    },
                                )
                                .padding(
                                    horizontal = if (showFullNowPlaying || routeUsesOwnScroll) 0.dp else 12.dp,
                                    vertical = if (showFullNowPlaying || routeUsesOwnScroll) 0.dp else 12.dp,
                                ),
                            verticalArrangement = if (showFullNowPlaying) Arrangement.spacedBy(0.dp) else Arrangement.spacedBy(8.dp),
                        ) {
                            val showingRouteConnectionForm = editingConnection && selectedRoute != SharedRoute.Settings
                            if (!showFullNowPlaying && (restoringConnection || !connected || showingRouteConnectionForm)) {
                                Text("Naviamp", color = colors.primaryText, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                                if (!connection.statusIsError) {
                                    Text(status, color = colors.secondaryText, fontSize = 13.sp)
                                }
                                serverVersion?.let {
                                    Text(stringResource(Res.string.misc2_connected_to_navidrome, it), color = colors.secondaryText, fontSize = 13.sp)
                                }
                            }

                            if (restoringConnection && !editingConnection) {
                                RestoringConnectionCard(status = status, colors = colors)
                            } else if (showingRouteConnectionForm || (!connected && selectedRoute != SharedRoute.Settings)) {
                                NaviampConnectionForm(
                                    form = connectionForm,
                                    colors = colors,
                                    isReconnect = connection.editingSavedConnection,
                                    saveWithoutReconnect = connection.saveWithoutReconnect,
                                    isConnecting = isConnecting,
                                    connectionStatus = connectionStatus,
                                    connectionStatusIsError = connection.statusIsError,
                                    connectionErrorOccurrence = connection.errorOccurrence,
                                    availableMusicFolders = availableMusicFolders,
                                    musicFoldersStatus = musicFoldersStatus,
                                    capabilities = connectionCapabilities,
                                    settingsSyncStatus = settingsSyncStatus,
                                    onFormChanged = connectionActions.onFormChanged,
                                    onChooseServerCertificate = connectionActions.onChooseServerCertificate,
                                    onChooseCompanionServerCertificate = connectionActions.onChooseCompanionServerCertificate,
                                    onChooseCompanionClientCertificate = connectionActions.onChooseCompanionClientCertificate,
                                    onChooseClientCertificate = connectionActions.onChooseClientCertificate,
                                    onConnect = connectionActions.onConnect,
                                    onImportSettingsSyncFile = syncActions.onImportFile,
                                    onCancel = connectionActions.onCancelConnectionForm.takeIf { connected },
                                )
                            } else {
                                ConnectedContent(
                                    colors = colors,
                                    uiState = browseUiState,
                                    showFullNowPlaying = showFullNowPlaying,
                                    playbackProgress = playbackProgress,
                                    visualizerBandsProvider = visualizerBandsProvider,
                                    settingsSync = settingsSync,
                                    actions = actions,
                                    syncActions = syncActions,
                                    castOutput = castOutput,
                                    onCastPicker = onCastPicker,
                                    onCastSelectLocal = onCastSelectLocal,
                                    onCreateRadioDj = { radioDjCreationOpen = true },
                                )
                            }
                        }
                        if (!showFullNowPlaying) {
                            val formHidesMiniPlayer = sharedConnectionFormHidesMiniPlayer(
                                editingConnection = editingConnection,
                                selectedRoute = selectedRoute,
                                formOnScreenInSettings = connectionFormPresence.onScreen,
                            )
                            if (canShowNowPlaying && !formHidesMiniPlayer && !restoringConnection && nowPlaying != null) {
                                NaviampFontSizeScope(interfaceSettings.nowPlayingFontSize, interfaceSettings.generalFontSize) {
                                    NaviampMiniNowPlaying(
                                        nowPlaying = nowPlaying,
                                        colors = colors,
                                        onOpen = navigationActions.onOpenNowPlaying,
                                        actions = nowPlayingActions,
                                        modifier = Modifier
                                            .then(
                                                if (sheetPresentation) {
                                                    Modifier.naviampNowPlayingOpenGesture(sheetState, navigationActions.onOpenNowPlaying)
                                                } else {
                                                    Modifier
                                                },
                                            )
                                            .padding(vertical = 2.dp),
                                    )
                                }
                            }
                            SharedBottomNavigationBar(
                                colors = colors,
                                selectedRoute = selectedRoute,
                                supportsDownloads = supportsDownloads,
                                onRouteSelected = {
                                    navigationActions.onCloseNowPlaying()
                                    navigationActions.onRouteSelected(it)
                                },
                            )
                        }
                    }
                },
            )
        }
        if (radioDjCreationOpen) {
            NaviampRadioDjCreationDialog(
                colors = colors,
                playbackSettings = playbackSettings,
                onPlaybackSettingsChanged = valueActions.onPlaybackSettingsChanged,
                onDismissRequest = { radioDjCreationOpen = false },
            )
        }
        uiState.connect.postConnect?.let { postConnect ->
            connectActions?.let { actions ->
                NaviampConnectPostConnectDialog(postConnect, colors, uiState.connect, actions)
            }
        }
        uiState.connect.linkConfirmationDeviceName?.let { deviceName ->
            connectActions?.let { actions -> NaviampConnectLinkConfirmationDialog(deviceName, colors, actions) }
        }
        uiState.connect.linkStatus?.takeIf { uiState.connect.postConnect == null }?.let { status ->
            connectActions?.let { actions ->
                NaviampConnectLinkStatusDialog(status, uiState.connect.codeEntryBusy, colors, actions)
            }
        }
        if (shouldShowConnectCredentialPrompt(uiState.connect)) connectActions?.let { actions ->
            NaviampConnectCredentialDialog(uiState.connect, colors, actions)
        }
        uiState.connect.sourceMismatchRecovery?.let { recovery ->
            NaviampConnectSourceMismatchDialog(
                recovery = recovery,
                colors = colors,
                onOpenSettings = {
                    connectActions?.onDismissSourceMismatchRecovery?.invoke()
                    navigationActions.onCloseNowPlaying()
                    navigationActions.onRouteSelected(SharedRoute.Settings)
                },
                onProvisionTarget = connectActions?.onProvisionTarget,
                onDismiss = { connectActions?.onDismissSourceMismatchRecovery?.invoke() },
            )
        }
        NaviampCollectionDownloadDialogs(downloads, downloadsActions, colors)
    }

    }
}
}
}

@Composable
internal fun NaviampConnectSourceMismatchDialog(
    recovery: NaviampConnectSourceMismatchUi,
    colors: NaviampColors,
    onOpenSettings: () -> Unit,
    onProvisionTarget: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val targetName = recovery.targetName ?: stringResource(Res.string.connect_source_mismatch_playback_device)
    NaviampPopupPresence()
    NaviampAlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.controlSurface,
        title = { Text(stringResource(Res.string.connect_source_mismatch_title), color = colors.primaryText) },
        text = {
            Text(
                stringResource(Res.string.connect_source_mismatch_message, targetName),
                color = colors.secondaryText,
            )
        },
        confirmButton = {
            if (recovery.canProvisionTarget && onProvisionTarget != null) {
                TextButton(
                    onClick = onProvisionTarget,
                    modifier = Modifier.testTag(NaviampConnectSourceMismatchProvisionTestTag),
                ) { Text(stringResource(Res.string.connect_source_mismatch_set_up, targetName)) }
            } else {
                TextButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.testTag(NaviampConnectSourceMismatchSettingsTestTag),
                ) { Text(stringResource(Res.string.connect_source_mismatch_open_settings)) }
            }
        },
        dismissButton = {
            if (recovery.canProvisionTarget && onProvisionTarget != null) {
                TextButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.testTag(NaviampConnectSourceMismatchSettingsTestTag),
                ) { Text(stringResource(Res.string.connect_source_mismatch_open_settings)) }
            } else {
                TextButton(onClick = onDismiss) { Text(stringResource(Res.string.connect_source_mismatch_not_now)) }
            }
        },
        modifier = Modifier.testTag(NaviampConnectSourceMismatchDialogTestTag),
    )
}

internal const val NaviampConnectSourceMismatchDialogTestTag = "connect-source-mismatch"
internal const val NaviampConnectSourceMismatchProvisionTestTag = "connect-source-mismatch-provision"
internal const val NaviampConnectSourceMismatchSettingsTestTag = "connect-source-mismatch-settings"

private class EqualInstanceHolder<T>(var value: T)

/** Keeps the previous instance while [value] equals it, so equal state does not recompose its readers. */
@Composable
internal fun <T> rememberEqualInstance(value: T): T {
    val holder = remember { EqualInstanceHolder(value) }
    if (holder.value != value) holder.value = value
    return holder.value
}

internal fun sharedRouteCanUseOwnScroll(
    editingConnection: Boolean,
    selectedRoute: SharedRoute,
): Boolean = !editingConnection || selectedRoute == SharedRoute.Settings

/**
 * An open connection form takes the mini player's room only where the form is shown: on any route other than
 * Settings, and in Settings while its own page is the one on screen.
 */
internal fun sharedConnectionFormHidesMiniPlayer(
    editingConnection: Boolean,
    selectedRoute: SharedRoute,
    formOnScreenInSettings: Boolean,
): Boolean = editingConnection && (selectedRoute != SharedRoute.Settings || formOnScreenInSettings)

/**
 * An open connection form closes the full player where the two would share one area: on any route that shows
 * the form in place of its content, and where the player is a sheet over the route. A workspace that shows the
 * player beside Settings keeps it, because the form is inside Settings.
 */
internal fun sharedConnectionFormHidesFullNowPlaying(
    editingConnection: Boolean,
    selectedRoute: SharedRoute,
    sheetPresentation: Boolean,
): Boolean = editingConnection && (sheetPresentation || selectedRoute != SharedRoute.Settings)

internal fun sharedCanShowNowPlaying(
    connected: Boolean,
    remoteNowPlayingAvailable: Boolean,
): Boolean = connected || remoteNowPlayingAvailable

internal fun sharedRouteUsesOwnScroll(
    connected: Boolean,
    editingConnection: Boolean,
    selectedRoute: SharedRoute,
): Boolean = sharedRouteCanUseOwnScroll(editingConnection, selectedRoute) &&
    (connected || selectedRoute == SharedRoute.Settings)

@Composable
internal fun ConnectedContent(
    colors: NaviampColors,
    uiState: NaviampAppShellUiState,
    showFullNowPlaying: Boolean,
    playbackProgress: StateFlow<PlaybackProgress>?,
    visualizerBandsProvider: () -> List<Float>,
    settingsSync: NaviampSettingsSyncUi,
    actions: NaviampAppShellActions,
    syncActions: NaviampSettingsSyncActions,
    castOutput: NaviampCastOutputUi = NaviampCastOutputUi(),
    onCastPicker: () -> Unit = {},
    onCastSelectLocal: () -> Unit = {},
    onCreateRadioDj: () -> Unit = {},
) {
    val connectionActions = actions.connectionActions
    val valueActions = actions.valueActions
    val maintenanceActions = actions.maintenanceActions
    val searchActions = actions.searchActions
    val artistMixActions = actions.artistMixActions
    val albumMixActions = actions.albumMixActions
    val genreMixActions = actions.genreMixActions
    val sonicPathActions = actions.sonicPathActions
    val sonicMixActions = actions.sonicMixActions
    val downloadsActions = actions.downloadsActions
    val libraryActions = actions.libraryActions
    val playlistsActions = actions.playlistsActions
    val radioActions = actions.radioActions
    val albumDetailActions = actions.albumDetailActions
    val artistDetailActions = actions.artistDetailActions
    val playlistDetailActions = actions.playlistDetailActions
    val homeActions = actions.homeActions
    val mediaActions = actions.mediaActions
    val connectActions = actions.connectActions
    val connectionSettings = uiState.connectionSettings
    val general = uiState.general
    val playback = uiState.playback
    val cache = uiState.cache
    val shellChrome = uiState.shellChrome
    val search = uiState.search
    val home = uiState.home
    val artistMixBuilder = uiState.artistMixBuilder
    val albumMixBuilder = uiState.albumMixBuilder
    val genreMixBuilder = uiState.genreMixBuilder
    val sonicPathBuilder = uiState.sonicPathBuilder
    val sonicMixBuilder = uiState.sonicMixBuilder
    val library = uiState.library
    val downloads = uiState.downloads
    val playlists = uiState.playlists
    val playlistChoices = uiState.playlistChoices
    val radio = uiState.radio
    val albumDetail = uiState.albumDetail
    val artistDetail = uiState.artistDetail
    val playlistDetail = uiState.playlistDetail
    val remoteNowPlaying = uiState.connect.remoteNowPlaying.takeUnless { castOutput.selected }
    val nowPlaying = (remoteNowPlaying ?: uiState.nowPlaying)?.withSelectedRemoteOutput(uiState.connect)
        ?.withCastOutput(
            castOutput,
            stringResource(Res.string.connect_remote_unavailable).takeIf { castOutput.unavailable },
        )
        ?.let { playing ->
            playing.withDisplaySettings(
                general.interfaceSettings.nowPlaying,
                general.interfaceSettings.albumArtworkPreference(connectionSettings.currentSourceId, playing.albumId),
            )
        }
    val nowPlayingActions = (if (remoteNowPlaying != null) {
        connectActions?.remoteNowPlayingActions?.withLocalDisplayActions(actions.nowPlayingActions)
            ?: actions.nowPlayingActions
    } else {
        actions.nowPlayingActions
    }).withSelectedRemoteOutputAction(uiState.connect, connectActions)
        .withCastOutputActions(castOutput, onCastPicker, onCastSelectLocal)
        .copy(onCreateRadioDj = onCreateRadioDj)
    val selectedRoute = shellChrome.selectedRoute
    val selectedVisualizer = shellChrome.selectedVisualizer
    val onTrackAction = mediaActions.onTrackAction
    val onMediaItemAction = mediaActions.onMediaItemAction
    val onTrackSelected: (SharedTrackRowUi) -> Unit = {
        onTrackAction(SharedTrackRowActionRequest(it, SharedTrackRowAction.Select))
    }
    val onAlbumSelected: (SharedMediaItemUi) -> Unit = {
        onMediaItemAction(NaviampMediaItemActionRequest(it, NaviampMediaItemCommand.Album(NaviampArtistAlbumCommand.Select)))
    }
    val onAlbumFavoriteToggled: (SharedMediaItemUi) -> Unit = {
        onMediaItemAction(NaviampMediaItemActionRequest(it, NaviampMediaItemCommand.Album(NaviampArtistAlbumCommand.ToggleFavorite)))
    }
    val onMixAlbumSelected: (SharedMediaItemUi) -> Unit = {
        onMediaItemAction(NaviampMediaItemActionRequest(it, NaviampMediaItemCommand.PlayAlbum))
    }
    val onArtistSelected: (SharedMediaItemUi) -> Unit = {
        onMediaItemAction(NaviampMediaItemActionRequest(it, NaviampMediaItemCommand.Artist(NaviampArtistMediaCommand.Select)))
    }
    val onArtistFavoriteToggled: (SharedMediaItemUi) -> Unit = {
        onMediaItemAction(NaviampMediaItemActionRequest(it, NaviampMediaItemCommand.Artist(NaviampArtistMediaCommand.ToggleFavorite)))
    }
    val onPlaylistSelected: (SharedMediaItemUi) -> Unit = {
        onMediaItemAction(NaviampMediaItemActionRequest(it, NaviampMediaItemCommand.Playlist(NaviampPlaylistMediaCommand.Select)))
    }
    val connection = connectionSettings.connection
    val availableMusicFolders = connection.availableMusicFolders
    val connectionForm = connection.form
    val interfaceSettings = general.interfaceSettings
    val playbackSettings = playback.settings
    val cacheSettings = cache.settings
    var saveSonicPathDialogOpen by remember { mutableStateOf(false) }
    var saveSonicMixDialogOpen by remember { mutableStateOf(false) }
    val routeStateHolder = rememberSaveableStateHolder()
    val albumPlayerColors = rememberNaviampCoverArtPlayerColors(nowPlaying?.coverArtUrl, colors)
    // What a Settings slider is being dragged to, drawn before it is written.
    val drawnSettings = LocalNaviampSettingsLivePreview.current?.applyTo(interfaceSettings) ?: interfaceSettings
    val appBackground = naviampAppBackgroundUi(
        interfaceSettings = drawnSettings,
        coverArtUrl = nowPlaying?.coverArtUrl,
        albumPlayerColors = albumPlayerColors,
        colors = colors,
    )
    val nowPlayingPlayerColors = animatedNaviampPlayerColors(appBackground.targetPlayerColors)
    val homeScrollState = rememberScrollState()
    val libraryViewportState = rememberNaviampLibraryViewportState()
    val artistDetailScrollState = rememberScrollState()
    val artistAppearanceState = rememberNaviampArtistAppearanceState(artistDetail.selectedArtist?.id)
    val playlistDetailScrollState = rememberScrollState()
    LaunchedEffect(artistDetail.selectedArtist?.id) {
        artistDetailScrollState.scrollTo(0)
    }
    LaunchedEffect(playlistDetail.selectedPlaylist?.id) {
        playlistDetailScrollState.scrollTo(0)
    }

    val detailsVisible = !uiState.discoveryCoversDetail()
    val browseContent: @Composable () -> Unit = { when {
        detailsVisible && albumDetail.selectedAlbum != null -> NaviampAlbumDetailContent(
            colors = colors,
            screen = albumDetail,
            albumPlaybackDefaults = playback.settings.albumDefaults,
            actions = albumDetailActions,
            albumArtworkPreference = general.interfaceSettings.albumArtworkPreference(
                connectionSettings.currentSourceId,
                albumDetail.selectedAlbum.id,
            ),
            playlistChoices = playlistChoices,
            playlistActionStatus = playlists.status?.resolve(),
        )
        detailsVisible && artistDetail.selectedArtist != null -> NaviampArtistDetailContent(
            colors = colors,
            screen = artistDetail,
            albumCollectionLayout = interfaceSettings.albumCollectionLayout,
            artistPlaylistLayout = interfaceSettings.artistPlaylistLayout,
            artistAppearanceAlbumLayout = interfaceSettings.artistAppearanceAlbumLayout,
            artistPage = interfaceSettings.artistPage,
            albumSortOrder = interfaceSettings.albumSortOrder,
            groupAlbumsByReleaseType = interfaceSettings.groupAlbumsByReleaseType,
            actions = artistDetailActions,
            playlistChoices = playlistChoices,
            playlistActionStatus = playlists.status?.resolve(),
            scrollState = artistDetailScrollState,
            appearanceState = artistAppearanceState,
        )
        detailsVisible && playlistDetail.selectedPlaylist != null -> NaviampPlaylistDetailContent(
            colors = colors,
            screen = playlistDetail,
            actions = playlistDetailActions,
            playlistsActions = playlistsActions,
            playlistChoices = playlistChoices,
            scrollState = playlistDetailScrollState,
        )
        selectedRoute == SharedRoute.Settings -> routeStateHolder.SaveableStateProvider(SharedRoute.Settings.name) {
            NaviampSettingsContent(
                colors = colors,
                desktopShortcutPlatform = uiState.capabilities.desktopShortcutPlatform,
                connectionSettings = connectionSettings,
                general = general,
                playback = playback,
                cache = cache,
                settingsSync = settingsSync,
                connectionActions = connectionActions,
                syncActions = syncActions,
                valueActions = valueActions,
                maintenanceActions = maintenanceActions,
                connect = uiState.connect,
                connectActions = actions.connectActions,
                debugLog = uiState.debugLog,
            )
        }
        else -> when (selectedRoute) {
            SharedRoute.Home -> SharedHomeRoute(
                colors = colors,
                home = home,
                discoveryPlayback = home.samplePlayback,
                actions = homeActions,
                mediaActions = mediaActions,
                scrollState = homeScrollState,
            )
            SharedRoute.Playlists -> PullToRefreshRoute(
                isRefreshing = playlists.refreshing,
                onRefresh = playlistsActions.onRefresh,
            ) {
                NaviampPlaylistsContent(
                    colors = colors,
                    screen = playlists,
                    actions = playlistsActions,
                    mediaActions = mediaActions,
                    playlistChoices = playlistChoices,
                )
            }
            SharedRoute.Library -> PullToRefreshRoute(
                isRefreshing = library.selectedCatalog.syncStatus.isSyncing,
                onRefresh = libraryActions.onRefresh,
            ) {
                NaviampLibraryContent(
                    colors = colors,
                    screen = library,
                    actions = libraryActions,
                    mediaActions = mediaActions,
                    viewportState = libraryViewportState,
                )
            }
            SharedRoute.Search -> NaviampSearchContent(
                colors = colors,
                screen = search,
                actions = searchActions,
                mediaActions = mediaActions,
            )
            SharedRoute.ArtistMix -> Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                NaviampPageTitle(stringResource(Res.string.mix_artist_builder_title), colors)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                ) {
                    ArtistMixBuilderContent(
                        colors = colors,
                        builder = artistMixBuilder,
                        actions = artistMixActions,
                        showPlayMixButton = false,
                        showTitle = false,
                    )
                }
                if (artistMixBuilder.selectedArtists.isNotEmpty()) {
                    PrimaryButton(stringResource(Res.string.mix_play_mix), colors, onClick = artistMixActions.onPlay)
                }
            }
            SharedRoute.AlbumMix -> Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                NaviampPageTitle(stringResource(Res.string.mix_album_builder_title), colors)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                ) {
                    AlbumMixBuilderContent(
                        colors = colors,
                        builder = albumMixBuilder,
                        actions = albumMixActions,
                        showPlayMixButton = false,
                        showTitle = false,
                    )
                }
                if (albumMixBuilder.selectedAlbums.isNotEmpty()) {
                    PrimaryButton(stringResource(Res.string.mix_play_mix), colors, onClick = albumMixActions.onPlay)
                }
            }
            SharedRoute.GenreMix -> Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                NaviampPageTitle(stringResource(Res.string.mix_genre_builder_title), colors)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                ) {
                    GenreMixBuilderContent(
                        colors = colors,
                        builder = genreMixBuilder,
                        actions = genreMixActions,
                        showPlayMixButton = false,
                        showTitle = false,
                    )
                }
                if (genreMixBuilder.selectedGenres.isNotEmpty()) {
                    PrimaryButton(stringResource(Res.string.mix_play_mix), colors, onClick = genreMixActions.onPlay)
                }
            }
            SharedRoute.SonicPath -> Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                NaviampPageTitle(stringResource(Res.string.sonic_path_title), colors)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                ) {
                    SonicPathBuilderContent(
                        colors = colors,
                        builder = sonicPathBuilder,
                        actions = sonicPathActions,
                        showPathActions = false,
                        showTitle = false,
                    )
                }
                if (sonicPathBuilder.hasPath) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = sonicPathActions.onPlay, modifier = Modifier.weight(1f)) {
                            Text(stringResource(Res.string.sonic_path_play))
                        }
                        Button(onClick = sonicPathActions.onAddToQueue, modifier = Modifier.weight(1f)) {
                            Text(stringResource(Res.string.mix_add_to_queue))
                        }
                        Button(onClick = { saveSonicPathDialogOpen = true }, modifier = Modifier.weight(1f)) {
                            Text(stringResource(Res.string.common_save))
                        }
                    }
                }
            }
            SharedRoute.SonicMix -> Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                NaviampPageTitle(stringResource(Res.string.nav_sonic_mix), colors)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                ) {
                    SonicMixBuilderContent(
                        colors = colors,
                        builder = sonicMixBuilder,
                        actions = sonicMixActions,
                        showMixActions = false,
                        showTitle = false,
                    )
                }
                if (sonicMixBuilder.hasMix) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = sonicMixActions.onPlay, modifier = Modifier.weight(1f)) {
                            Text(stringResource(Res.string.mix_play_mix))
                        }
                        Button(onClick = sonicMixActions.onAddToQueue, modifier = Modifier.weight(1f)) {
                            Text(stringResource(Res.string.mix_add_to_queue))
                        }
                        Button(onClick = { saveSonicMixDialogOpen = true }, modifier = Modifier.weight(1f)) {
                            Text(stringResource(Res.string.common_save))
                        }
                    }
                }
            }
            SharedRoute.Radio -> PullToRefreshRoute(
                isRefreshing = radio.refreshing,
                onRefresh = radioActions.onRefresh,
            ) {
                NaviampInternetRadioContent(
                    colors = colors,
                    screen = radio,
                    actions = radioActions,
                )
            }
            SharedRoute.Settings -> Unit
            SharedRoute.Downloads -> NaviampDownloadsContent(
                colors = colors,
                screen = downloads,
                actions = downloadsActions,
                playlistChoices = playlistChoices,
                playlistActionStatus = playlists.status?.resolve(),
            )
        }
    }
    }
    var queueSelected by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(selectedRoute, albumDetail.selectedAlbum?.id, artistDetail.selectedArtist?.id, playlistDetail.selectedPlaylist?.id) {
        queueSelected = false
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = supportsPlayerWorkspace(maxWidth.value, maxHeight.value)
        val layout = interfaceSettings.nowPlaying.wideLayout
        val docked = showFullNowPlaying && nowPlaying != null && wide && layout == WideNowPlayingLayout.Split
        LaunchedEffect(docked) { actions.navigationActions.onPlayerDockedChanged(docked) }
        if (showFullNowPlaying && nowPlaying != null) {
            NaviampPlayerWorkspace(wide, layout, onLayoutChanged = {
                valueActions.onInterfaceSettingsChanged(interfaceSettings.copy(nowPlaying = interfaceSettings.nowPlaying.copy(wideLayout = it)))
            }, player = { panelLayout ->
                NaviampFontSizeScope(interfaceSettings.nowPlayingFontSize, interfaceSettings.generalFontSize) {
                    FullNowPlaying(nowPlaying, playbackProgress, colors, nowPlayingPlayerColors,
                        visualizerBandsProvider, selectedVisualizer, nowPlayingActions, interfaceSettings.nowPlaying, panelLayout)
                }
            }, browser = {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        NaviampReadableContent(
                            colors,
                            keepDarkSurface = true,
                            surfaceOpacity = drawnSettings.nowPlaying
                                .splitPaneBackgroundOpacityPercent / 100f,
                        ) {
                            if (queueSelected) {
                                NaviampFontSizeScope(interfaceSettings.nowPlayingFontSize, interfaceSettings.generalFontSize) {
                                    NaviampQueueContent(nowPlaying, playbackProgress, colors, nowPlayingActions)
                                }
                            } else browseContent()
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    SharedBottomNavigationBar(colors, selectedRoute, shellChrome.supportsDownloads,
                        onRouteSelected = { queueSelected = false; actions.navigationActions.onRouteSelected(it) },
                        queueSelected = queueSelected, onQueueSelected = { queueSelected = true },
                        bottomPadding = 4.dp)
                }
            })
        } else {
            NaviampReadableContent(colors, keepDarkSurface = selectedRoute == SharedRoute.Settings, content = browseContent)
        }
    }
    if (saveSonicPathDialogOpen) {
        SaveQueueAsPlaylistDialog(
            colors = colors,
            status = playlists.status?.resolve(),
            title = stringResource(Res.string.misc2_save_path_as_playlist),
            description = stringResource(Res.string.misc2_save_path_as_playlist_description),
            onDismissRequest = { saveSonicPathDialogOpen = false },
            onSave = { name ->
                sonicPathActions.onSaveAsPlaylist(name)
                saveSonicPathDialogOpen = false
            },
        )
    }
    if (saveSonicMixDialogOpen) {
        SaveQueueAsPlaylistDialog(
            colors = colors,
            status = playlists.status?.resolve(),
            title = stringResource(Res.string.misc2_save_mix_as_playlist),
            description = stringResource(Res.string.misc2_save_mix_as_playlist_description),
            onDismissRequest = { saveSonicMixDialogOpen = false },
            onSave = { name ->
                sonicMixActions.onSaveAsPlaylist(name)
                saveSonicMixDialogOpen = false
            },
        )
    }
}

internal fun NaviampNowPlayingActions.withLocalDisplayActions(
    local: NaviampNowPlayingActions,
): NaviampNowPlayingActions = copy(onDisplayAction = local.onDisplayAction)

internal fun NowPlayingUi.withSelectedRemoteOutput(connect: NaviampConnectSettingsUi): NowPlayingUi =
    connect.trustedDevices.filter { it.playbackTarget }.let { targets -> copy(
        connectOutputsAvailable = connect.connectOutputsAvailable,
        remoteOutputDeviceName = connect.selectedPlaybackDeviceName.takeIf {
            connect.playbackDestinationStatus == NaviampConnectPlaybackDestinationUiStatus.Connected &&
                connect.remotePlaybackAuthorityActive
        },
        playbackOutputs = if (targets.isEmpty()) emptyList() else buildList {
            add(
                NaviampPlaybackOutputUi(
                    deviceId = null,
                    displayName = connect.localDeviceName,
                    selected = !connect.remoteOutputSelected,
                ),
            )
            targets.forEach { device ->
                add(
                    NaviampPlaybackOutputUi(
                        deviceId = device.deviceId,
                        displayName = device.displayName,
                        selected = device.deviceId == connect.selectedPlaybackDeviceId,
                        available = device.reconnectAvailable,
                    ),
                )
            }
        },
    ) }

internal fun NaviampNowPlayingActions.withSelectedRemoteOutputAction(
    connect: NaviampConnectSettingsUi,
    connectActions: NaviampConnectSettingsActions?,
): NaviampNowPlayingActions = if (!connect.remoteOutputSelected || connectActions == null) {
    if (connectActions == null) this else copy(onPlaybackOutputSelected = connectActions.onPlaybackDeviceSelected)
} else {
    copy(
        onRemoteOutputAction = connectActions.remoteNowPlayingActions.onRemoteOutputAction,
        onPlaybackOutputSelected = connectActions.onPlaybackDeviceSelected,
    )
}

internal fun NowPlayingUi.withCastOutput(
    cast: NaviampCastOutputUi,
    unavailableLabel: String?,
): NowPlayingUi = copy(
    castAvailable = cast.available,
    castSelected = cast.selected,
    remoteOutputDeviceName = if (cast.selected) cast.selectedTargetName else remoteOutputDeviceName,
    stateLabel = unavailableLabel ?: stateLabel,
    playbackState = playbackState.takeIf { unavailableLabel == null },
    playbackOutputs = if (cast.selected) playbackOutputs.map { it.copy(selected = false) } else playbackOutputs,
)

internal fun NaviampNowPlayingActions.withCastOutputActions(
    cast: NaviampCastOutputUi,
    onPicker: () -> Unit,
    onSelectLocal: () -> Unit,
): NaviampNowPlayingActions = copy(
    onCastPicker = onPicker,
    onRemoteOutputAction = if (cast.selected) onSelectLocal else onRemoteOutputAction,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PullToRefreshRoute(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    useScrollContainer: Boolean = false,
    scrollState: androidx.compose.foundation.ScrollState = rememberScrollState(),
    content: @Composable () -> Unit,
) {
    NaviampPullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxSize(),
    ) {
        if (useScrollContainer) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState),
            ) {
                content()
            }
        } else {
            content()
        }
    }
}

@Composable
private fun FullNowPlaying(
    nowPlaying: NowPlayingUi,
    playbackProgress: StateFlow<PlaybackProgress>?,
    colors: NaviampColors,
    playerColors: NaviampPlayerColors,
    visualizerBandsProvider: () -> List<Float>,
    selectedVisualizer: NaviampVisualizer,
    actions: NaviampNowPlayingActions,
    displaySettings: app.naviamp.domain.settings.NowPlayingDisplaySettings,
    panelLayout: NaviampPlayerPanelLayout = NaviampPlayerPanelLayout.Adaptive,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        NaviampNowPlayingPanel(
            panelLayout = panelLayout,
            contentInsets = WindowInsets.safeDrawing,
            nowPlaying = nowPlaying,
            playbackProgress = playbackProgress,
            colors = colors,
            visualizerBandsProvider = visualizerBandsProvider,
            selectedVisualizer = selectedVisualizer,
            visualizerColors = playerColors,
            actions = actions,
            displaySettings = displaySettings,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        )
    }
}

@Composable
fun NaviampSettingsContent(
    colors: NaviampColors,
    modifier: Modifier = Modifier,
    desktopShortcutPlatform: app.naviamp.domain.settings.DesktopShortcutPlatform? = null,
    connectionSettings: NaviampConnectionSettingsUi,
    general: NaviampGeneralSettingsUi,
    playback: NaviampPlaybackSettingsUi,
    cache: NaviampCacheSettingsUi,
    settingsSync: NaviampSettingsSyncUi,
    connectionActions: NaviampConnectionSettingsActions,
    syncActions: NaviampSettingsSyncActions,
    valueActions: NaviampSettingsValueActions,
    maintenanceActions: NaviampSettingsMaintenanceActions,
    connect: NaviampConnectSettingsUi = NaviampConnectSettingsUi(),
    connectActions: NaviampConnectSettingsActions? = null,
    debugLog: NaviampDebugLogSummaryUi = NaviampDebugLogSummaryUi(),
) {
    val connection = connectionSettings.connection
    NaviampSharedSettingsContent(
        colors = colors,
        modifier = modifier,
        interfaceSettings = general.interfaceSettings,
        playbackSettings = playback.settings,
        cacheSettings = cache.settings,
        diagnostics = cache.diagnostics,
        downloadsDiagnostics = cache.downloadsDiagnostics,
        audioCacheDiagnostics = cache.audioCacheDiagnostics,
        about = general.about,
        savedConnections = connection.savedConnections,
        isConnectionFormOpen = connection.editingConnection,
        editingSavedConnection = connection.editingSavedConnection,
        isConnecting = connection.isConnecting,
        connectionStatus = connection.status?.text(),
        connectionStatusIsError = connection.statusIsError,
        connectionErrorOccurrence = connection.errorOccurrence,
        settingsSyncStatus = settingsSync.statusText(),
        availableMusicFolders = connection.availableMusicFolders,
        musicFoldersStatus = if (connection.musicFoldersLoadFailed) stringResource(Res.string.connection_music_folders_failed) else null,
        connectionForm = connection.form,
        saveWithoutReconnect = connection.saveWithoutReconnect,
        hasSavedConnection = connection.hasSavedConnection,
        supportsReplayGain = playback.replayGainAvailable,
        supportsGapless = playback.gaplessAvailable,
        supportsCrossfade = playback.crossfadeAvailable,
        supportsStereoDownmix = playback.stereoDownmixAvailable,
        supportsEqualizer = playback.equalizerAvailable,
        supportsAudioOutputDeviceSelection = playback.audioOutputDeviceSelectionAvailable,
        audioOutputDevices = playback.audioOutputDevices,
        supportsSonicSimilarity = playback.sonicSimilarityAvailable,
        similarityTest = playback.similarityTest.takeIf { it.sourceId == connectionSettings.currentSourceId }
            ?: NaviampSimilarityTestUi(),
        radioDiagnostics = playback.radioDiagnostics,
        connected = connection.connected,
        serverVersion = connection.serverVersion,
        categoryRequest = general.categoryRequest,
        onCategoryRequestShown = maintenanceActions.onCategoryRequestShown,
        onTestSimilarity = maintenanceActions.onTestSimilarity.takeIf {
            connectionSettings.currentSourceId != null && playback.similarityDiagnosticsAvailable
        },
        connectionCapabilities = connectionSettings.capabilities,
        showMobileNetworkQuality = playback.showMobileNetworkQuality,
        downloadBytes = playback.downloadBytes,
        downloadLocations = cache.downloadLocations,
        audioCacheLocations = cache.audioCacheLocations,
        selectedDownloadLocationId = cache.selectedDownloadLocationId,
        selectedAudioCacheLocationId = cache.selectedAudioCacheLocationId,
        onEditConnection = connectionActions.onEditCurrentConnection,
        onNewConnection = connectionActions.onNewConnection,
        onEditSavedConnection = connectionActions.onEditConnection,
        onConnectSavedConnection = connectionActions.onConnectSavedConnection,
        pendingDeletion = connectionSettings.pendingDeletion,
        deletingSourceIds = connectionSettings.deletingSourceIds,
        onRequestDeleteSavedConnection = connectionActions.onRequestDeleteConnection,
        onCancelDeleteSavedConnection = connectionActions.onCancelDeleteConnection,
        onDeleteSavedConnection = connectionActions.onDeleteConnection,
        onImportSettingsSyncFile = syncActions.onImportFile.takeIf { settingsSync.available },
        onChooseSettingsSyncFolder = syncActions.onChooseFolder.takeIf { settingsSync.available },
        onSyncSettingsNow = syncActions.onExport.takeIf { settingsSync.available },
        onExportSettingsSyncFolder = syncActions.onExportFolder.takeIf { settingsSync.available },
        settingsSyncAutoExportEnabled = settingsSync.autoExportEnabled,
        onSettingsSyncAutoExportChanged = syncActions.onAutoExportChanged.takeIf { settingsSync.available },
        onConnectionFormChanged = connectionActions.onFormChanged,
        onChooseServerCertificate = connectionActions.onChooseServerCertificate,
                            onChooseCompanionServerCertificate = connectionActions.onChooseCompanionServerCertificate,
                            onChooseCompanionClientCertificate = connectionActions.onChooseCompanionClientCertificate,
        onChooseClientCertificate = connectionActions.onChooseClientCertificate,
        onConnect = connectionActions.onConnect,
        onCancelConnectionForm = connectionActions.onCancelConnectionForm,
        onInterfaceSettingsChanged = valueActions.onInterfaceSettingsChanged,
        onPlaybackSettingsChanged = valueActions.onPlaybackSettingsChanged,
        onPlaybackSettingsChangedAndRedownload = valueActions.onPlaybackSettingsChangedAndRedownload,
        onCacheSettingsChanged = valueActions.onCacheSettingsChanged,
        onDownloadLocationChanged = valueActions.onDownloadLocationChanged,
        onAudioCacheLocationChanged = valueActions.onAudioCacheLocationChanged,
        onClearCache = maintenanceActions.onClearCache,
        onClearLibrary = maintenanceActions.onClearLibrary,
        onRefreshLibrary = maintenanceActions.onRefreshLibrary,
        onResetDatabase = maintenanceActions.onResetDatabase,
        runningMaintenance = general.runningMaintenance,
        onOpenStatsForNerds = maintenanceActions.onOpenStatsForNerds,
        debugLog = debugLog,
        onOpenDebugReport = maintenanceActions.onOpenDebugReport,
        onClearDebugLog = maintenanceActions.onClearDebugLog,
        showSoftwareVolumePreference = playback.softwareVolumeControlAvailable,
        supportsResumeOnOutputReconnect = playback.resumeOnOutputReconnectAvailable,
        showTooltipPreference = playback.hoverTooltipsAvailable,
        desktopShortcutPlatform = desktopShortcutPlatform,
        globalShortcutStatuses = general.globalShortcutStatuses,
        connect = connect,
        connectActions = connectActions,
    )
}

@Composable
private fun PlaceholderRoute(colors: NaviampColors, route: SharedRoute) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(route.label), color = colors.primaryText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        PlaceholderTile("This screen is wired into the shared shell and ready for the desktop panel extraction.", colors)
    }
}

@Composable
fun NaviampMiniNowPlaying(
    nowPlaying: NowPlayingUi,
    colors: NaviampColors,
    onOpen: () -> Unit,
    actions: NaviampNowPlayingActions,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.22f))
            .padding(horizontal = 6.dp, vertical = 4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .weight(1f)
                .clickable(onClick = onOpen),
        ) {
            NaviampCoverArt(nowPlaying.coverArtUrl, colors, 40.dp, 5.dp, mediaKind = if (nowPlaying.isLive) SharedMediaItemKind.RadioStation else SharedMediaItemKind.Track)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    naviampMediaText(nowPlaying.displaySubtitle()).ifBlank { stringResource(Res.string.misc2_nothing_playing) },
                    color = colors.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = 11.sp,
                )
                Text(
                    naviampMediaText(nowPlaying.displayTitle()).ifBlank { stringResource(Res.string.misc2_queue_is_empty) },
                    color = colors.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                )
            }
        }
        NaviampPlaybackDirection { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(naviampTouchTargetGap(38.dp))) {
        MiniPlayerIconButton(
            colors = colors,
            enabled = nowPlaying.hasPrevious,
            icon = NaviampTransportIcons.Previous,
            contentDescription = stringResource(Res.string.transport_previous),
            onClick = { actions.playback(NowPlayingPlaybackAction.Previous) },
        )
        MiniPlayerIconButton(
            colors = colors,
            enabled = nowPlaying.canPlayPause,
            icon = if (nowPlaying.isPlaying) NaviampTransportIcons.Pause else NaviampTransportIcons.Play,
            contentDescription = stringResource(if (nowPlaying.isPlaying) Res.string.transport_pause else Res.string.transport_play),
            onClick = {
                if (nowPlaying.isPlaying) {
                    actions.playback(NowPlayingPlaybackAction.Pause)
                } else if (nowPlaying.isPaused) {
                    actions.playback(NowPlayingPlaybackAction.Resume)
                } else {
                    actions.playback(NowPlayingPlaybackAction.PlayCurrent)
                }
            },
        )
        MiniPlayerIconButton(
            colors = colors,
            enabled = nowPlaying.hasNext,
            icon = NaviampTransportIcons.Next,
            contentDescription = stringResource(Res.string.transport_next),
            onClick = { actions.playback(NowPlayingPlaybackAction.Next) },
        )
        } }
    }
}
