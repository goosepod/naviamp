package app.naviamp.ui
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.disabled
import app.naviamp.domain.radio.RadioSimilarityMethod
import app.naviamp.domain.radio.radioSimilarityMethod
import app.naviamp.domain.radio.withRadioSimilarityMethod
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.selected


import app.naviamp.domain.network.NaviampAppVersion
import app.naviamp.domain.network.NaviampAppBuildNumber
import androidx.compose.foundation.background
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.compose.ui.window.DialogProperties
import app.naviamp.domain.playback.EqualizerBandFrequencies
import app.naviamp.domain.playback.EqualizerPreset
import app.naviamp.domain.playback.MaxEqualizerGainDb
import app.naviamp.domain.playback.MinEqualizerGainDb
import app.naviamp.domain.playback.AudioOutputDevice
import app.naviamp.domain.radio.MaxArtistRunLength
import app.naviamp.domain.radio.MinArtistRunLength
import app.naviamp.domain.radio.RadioArtistSpread
import app.naviamp.domain.radio.RadioDjPreset
import app.naviamp.domain.radio.RadioFamiliarity
import app.naviamp.domain.radio.RadioArtistRunMode
import app.naviamp.domain.radio.RadioTuningSettings
import app.naviamp.domain.settings.CacheSettings
import app.naviamp.domain.settings.ConnectionFormMusicFolder
import app.naviamp.domain.settings.ConnectionFormState
import app.naviamp.domain.provider.ProviderIdNavidrome
import app.naviamp.domain.settings.DefaultWaveformBucketCount
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.HomeSectionLayout
import app.naviamp.domain.settings.HomeSectionPageLayout
import app.naviamp.domain.settings.HomeSectionIds
import app.naviamp.domain.settings.RecentRadioHomeItemLimits
import app.naviamp.domain.settings.DesktopShortcutPlatform
import app.naviamp.domain.settings.GlobalShortcutAction
import app.naviamp.domain.settings.KeyboardShortcutBinding
import app.naviamp.domain.settings.KeyboardShortcutKey
import app.naviamp.domain.settings.resolvedBindings
import app.naviamp.domain.settings.resetBindings
import app.naviamp.domain.settings.withBinding
import app.naviamp.domain.settings.homeSectionPresentation
import app.naviamp.domain.settings.resolvedHomeSectionOrder
import app.naviamp.domain.settings.withHomeSectionPresentation
import app.naviamp.domain.settings.withHomeSectionOrder
import app.naviamp.domain.settings.LyricsSourcePreference
import app.naviamp.domain.settings.MaxWaveformBucketCount
import app.naviamp.domain.settings.MinWaveformBucketCount
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.domain.settings.StreamBitrateKbpsOptions
import app.naviamp.domain.settings.StreamQualityMode
import app.naviamp.domain.settings.StreamQualityPreference
import app.naviamp.domain.settings.StreamingCodec
import app.naviamp.domain.settings.normalizedLyricsSearchOrder
import app.naviamp.domain.settings.normalized
import app.naviamp.ui.generated.resources.Res
import app.naviamp.ui.generated.resources.*
import app.naviamp.ui.generated.resources.naviamp
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

data class NaviampDiagnosticsUi(
    val sections: List<NaviampDiagnosticsSectionUi> = emptyList(),
)

data class NaviampDiagnosticsSectionUi(
    val title: String,
    val rows: List<Pair<String, String>>,
    /** Typed wording for row values by index; any other value is shown as written. */
    val valueLabels: Map<Int, NaviampLabel> = emptyMap(),
)

/** [label] names a host-provided location; the shared kinds supply translated labels. */
data class NaviampStorageLocationUi(
    val id: String, val label: String, val path: String,
    val kind: NaviampStorageLocationKind = NaviampStorageLocationKind.Named,
)

enum class NaviampStorageLocationKind { Named, AppStorage, Custom }

@Composable
internal fun NaviampStorageLocationUi.displayLabel(): String = when (kind) {
    NaviampStorageLocationKind.Named -> label
    NaviampStorageLocationKind.AppStorage -> stringResource(Res.string.storage_location_app)
    NaviampStorageLocationKind.Custom -> stringResource(Res.string.storage_location_custom)
}

data class NaviampAboutUi(
    val version: String = NaviampAppVersion,
    val buildNumber: String = NaviampAppBuildNumber,
    val libraries: List<String> = DefaultNaviampLibraries,
    val changelog: List<NaviampChangelogSectionUi> = DefaultNaviampChangelog,
)

data class NaviampChangelogSectionUi(
    val title: String,
    val entries: List<String>,
)

data class NaviampSavedConnectionUi(
    val id: String,
    val displayName: String,
    val serverUrl: String,
    val username: String,
    val providerId: String = ProviderIdNavidrome,
    val selectedLibrarySummary: String = "",
    val current: Boolean = false,
)

@Composable
fun NaviampSharedSettingsContent(
    colors: NaviampColors,
    modifier: Modifier = Modifier,
    interfaceSettings: InterfaceSettings = InterfaceSettings(),
    playbackSettings: PlaybackSettings,
    cacheSettings: CacheSettings = CacheSettings(),
    diagnostics: NaviampDiagnosticsUi = NaviampDiagnosticsUi(),
    downloadsDiagnostics: NaviampDiagnosticsUi = diagnostics,
    audioCacheDiagnostics: NaviampDiagnosticsUi = diagnostics,
    about: NaviampAboutUi = NaviampAboutUi(),
    savedConnections: List<NaviampSavedConnectionUi> = emptyList(),
    isConnectionFormOpen: Boolean = false,
    editingSavedConnection: Boolean = false,
    isConnecting: Boolean = false,
    connectionStatus: String? = null,
    connectionStatusIsError: Boolean = false,
    connectionErrorOccurrence: Long = 0L,
    settingsSyncStatus: String? = null,
    availableMusicFolders: List<ConnectionFormMusicFolder> = emptyList(),
    musicFoldersStatus: String? = null,
    connectionForm: ConnectionFormState = ConnectionFormState(),
    hasSavedConnection: Boolean = false,
    onEditConnection: () -> Unit,
    onNewConnection: () -> Unit,
    onEditSavedConnection: (NaviampSavedConnectionUi) -> Unit,
    onConnectSavedConnection: (NaviampSavedConnectionUi) -> Unit,
    onDeleteSavedConnection: (NaviampSavedConnectionUi) -> Unit,
    onImportSettingsSyncFile: (() -> Unit)? = null,
    onChooseSettingsSyncFolder: (() -> Unit)? = null,
    onSyncSettingsNow: (() -> Unit)? = null,
    onExportSettingsSyncFolder: (() -> Unit)? = null,
    settingsSyncAutoExportEnabled: Boolean = false,
    onSettingsSyncAutoExportChanged: ((Boolean) -> Unit)? = null,
    onConnectionFormChanged: (ConnectionFormState) -> Unit,
    onChooseServerCertificate: (() -> Unit)? = null,
    onChooseCompanionServerCertificate: (() -> Unit)? = null,
    onChooseCompanionClientCertificate: (() -> Unit)? = null,
    onChooseClientCertificate: (() -> Unit)? = null,
    onConnect: () -> Unit,
    onCancelConnectionForm: () -> Unit,
    onInterfaceSettingsChanged: (InterfaceSettings) -> Unit,
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
    onPlaybackSettingsChangedAndRedownload: (PlaybackSettings) -> Unit,
    onCacheSettingsChanged: (CacheSettings) -> Unit,
    onClearCache: (() -> Unit)? = null,
    onClearLibrary: (() -> Unit)? = null,
    onRefreshLibrary: (() -> Unit)? = null,
    onResetDatabase: (() -> Unit)? = null,
    onOpenStatsForNerds: (() -> Unit)? = null,
    supportsReplayGain: Boolean = false,
    supportsGapless: Boolean = true,
    supportsCrossfade: Boolean = false,
    supportsStereoDownmix: Boolean = true,
    supportsEqualizer: Boolean = false,
    supportsAudioOutputDeviceSelection: Boolean = false,
    audioOutputDevices: List<AudioOutputDevice> = emptyList(),
    supportsSonicSimilarity: Boolean = false,
    similarityTest: NaviampSimilarityTestUi = NaviampSimilarityTestUi(),
    radioDiagnostics: app.naviamp.domain.radio.RadioBuildDiagnostics? = null,
    onTestSimilarity: (() -> Unit)? = null,
    connectionCapabilities: NaviampConnectionCapabilitiesUi = NaviampConnectionCapabilitiesUi(),
    downloadBytes: Long = 0L,
    debugLog: NaviampDebugLogSummaryUi = NaviampDebugLogSummaryUi(),
    onOpenDebugReport: (() -> Unit)? = null,
    onClearDebugLog: (() -> Unit)? = null,
    showSoftwareVolumePreference: Boolean = true,
    supportsResumeOnOutputReconnect: Boolean = false,
    showTooltipPreference: Boolean = false,
    desktopShortcutPlatform: DesktopShortcutPlatform? = null,
    globalShortcutStatuses: Map<GlobalShortcutAction, GlobalShortcutRegistrationUi> = emptyMap(),
    showMobileNetworkQuality: Boolean = false,
    downloadLocations: List<NaviampStorageLocationUi> = emptyList(),
    audioCacheLocations: List<NaviampStorageLocationUi> = emptyList(),
    selectedDownloadLocationId: String? = null,
    selectedAudioCacheLocationId: String? = null,
    onDownloadLocationChanged: (NaviampStorageLocationUi) -> Unit,
    onAudioCacheLocationChanged: (NaviampStorageLocationUi) -> Unit,
    connect: NaviampConnectSettingsUi = NaviampConnectSettingsUi(),
    connectActions: NaviampConnectSettingsActions? = null,
    saveWithoutReconnect: Boolean = false,
    connected: Boolean = false,
    serverVersion: String? = null,
    categoryRequest: NaviampSettingsRequest? = null,
    onCategoryRequestShown: () -> Unit = {},
) {
    val context = NaviampSettingsContext(
        capabilities = NaviampShellCapabilitiesUi(
            replayGain = supportsReplayGain,
            gapless = supportsGapless,
            crossfade = supportsCrossfade,
            stereoDownmix = supportsStereoDownmix,
            resumeOnOutputReconnect = supportsResumeOnOutputReconnect,
            equalizer = supportsEqualizer,
            sonicSimilarity = supportsSonicSimilarity,
            softwareVolumeControl = showSoftwareVolumePreference,
            hoverTooltips = showTooltipPreference,
            // The host offers the sync actions only when it has both of these.
            settingsImportExport = onSyncSettingsNow != null,
            fileSelection = onSyncSettingsNow != null,
            showMobileNetworkQuality = showMobileNetworkQuality,
            desktopShortcutPlatform = desktopShortcutPlatform,
            connection = connectionCapabilities,
        ),
        television = false,
        connectAvailable = connect.available && connectActions != null,
        screenAwakeAvailable = LocalNaviampScreenAwakeUi.current.available,
        interfaceSettings = interfaceSettings,
        playback = playbackSettings,
        cache = cacheSettings,
        host = NaviampSettingsHostState(
            connecting = isConnecting,
            connected = connected,
            sourceStatus = connectionStatus != null,
            serverVersion = serverVersion != null,
            outputDeviceSelection = supportsAudioOutputDeviceSelection,
            downloadLocations = downloadLocations.isNotEmpty(),
            cacheLocations = audioCacheLocations.isNotEmpty(),
            similarityTestSupported = onTestSimilarity != null,
            similarityTestRunning = similarityTest.state == SimilarityTestState.Running,
            connectProblem = connect.recovery != null,
            canAdvertise = connect.canAdvertise,
            canDiscover = connect.canDiscover,
            controllingDevice = connect.connectedTargetName != null,
            trustedDevices = connect.trustedDevices.isNotEmpty(),
            debugReport = onOpenDebugReport != null && onClearDebugLog != null,
            statsForNerds = onOpenStatsForNerds != null,
            updateOffer = LocalNaviampUpdateOffer.current.value != null,
        ),
    )
    val navigation = rememberSaveable(saver = NaviampSettingsNavigationState.Saver) { NaviampSettingsNavigationState() }
    // Counts requests, so that each one opens its page afresh rather than where the user last left it.
    var requestsShown by rememberSaveable { mutableStateOf(0) }
    LaunchedEffect(categoryRequest) {
        if (categoryRequest != null) {
            navigation.openCategory(categoryRequest.category)
            categoryRequest.setting?.let(navigation::openSetting)
            requestsShown++
            onCategoryRequestShown()
        }
    }
    // Opening an editor can remount Settings when the split player is hidden.
    // The pending form must select its owning category in that new composition too.
    LaunchedEffect(isConnectionFormOpen) {
        if (isConnectionFormOpen) navigation.openCategory(NaviampSettingsCategory.ServersLibraries)
    }
    val categoryPage: @Composable (NaviampSettingsCategory) -> Unit = { category ->
        when (category) {
            NaviampSettingsCategory.Playback -> {
                val presentation = LocalNaviampSettingsPresentation.current
                NaviampSettingsPlaybackPage(
                    context = context,
                    onPlaybackSettingsChanged = onPlaybackSettingsChanged,
                    onInterfaceSettingsChanged = onInterfaceSettingsChanged,
                    onOpenNested = navigation::openNested,
                    onOpenLinkedCategory = { navigation.openLinkedCategory(it, presentation) },
                )
            }
            NaviampSettingsCategory.AudioQuality -> NaviampSettingsAudioQualityPage(
                context = context,
                outputDevices = audioOutputDevices,
                expandedSections = navigation.expandedSections,
                onToggleSection = navigation::toggleSection,
                onPlaybackSettingsChanged = onPlaybackSettingsChanged,
                onOpenNested = navigation::openNested,
            )
            NaviampSettingsCategory.DownloadsCache -> NaviampSettingsDownloadsCachePage(
                context = context,
                downloadsDiagnostics = downloadsDiagnostics,
                audioCacheDiagnostics = audioCacheDiagnostics,
                downloadLocations = downloadLocations,
                selectedDownloadLocationId = selectedDownloadLocationId,
                audioCacheLocations = audioCacheLocations,
                selectedAudioCacheLocationId = selectedAudioCacheLocationId,
                onPlaybackSettingsChanged = onPlaybackSettingsChanged,
                onCacheSettingsChanged = onCacheSettingsChanged,
                onDownloadLocationChanged = onDownloadLocationChanged,
                onAudioCacheLocationChanged = onAudioCacheLocationChanged,
                onOpenNested = navigation::openNested,
            )
            NaviampSettingsCategory.Appearance -> NaviampSettingsAppearancePage(
                context = context,
                onInterfaceSettingsChanged = onInterfaceSettingsChanged,
                onOpenNested = navigation::openNested,
                registerPendingCancel = navigation::registerPendingCancel,
            )
            NaviampSettingsCategory.NowPlayingLyrics -> NaviampSettingsNowPlayingLyricsPage(
                context = context,
                onInterfaceSettingsChanged = onInterfaceSettingsChanged,
                onPlaybackSettingsChanged = onPlaybackSettingsChanged,
                onCacheSettingsChanged = onCacheSettingsChanged,
                onOpenNested = navigation::openNested,
            )
            NaviampSettingsCategory.LibraryRadio -> NaviampSettingsLibraryRadioPage(
                context = context,
                similarityTest = similarityTest,
                radioDiagnostics = radioDiagnostics,
                onTestSimilarity = onTestSimilarity,
                onInterfaceSettingsChanged = onInterfaceSettingsChanged,
                onPlaybackSettingsChanged = onPlaybackSettingsChanged,
                onOpenNested = navigation::openNested,
                registerPendingCancel = navigation::registerPendingCancel,
            )
            NaviampSettingsCategory.ServersLibraries -> {
                val form: @Composable () -> Unit = {
                    NaviampSettingsConnectionFormPage(
                        title = stringResource(
                            if (hasSavedConnection) {
                                Res.string.settings_source_edit_connection_title
                            } else {
                                Res.string.settings_source_new_connection_title
                            },
                        ),
                        colors = colors,
                        onBack = onCancelConnectionForm,
                    ) {
                        NaviampConnectionForm(
                            form = connectionForm,
                            colors = colors,
                            isReconnect = editingSavedConnection,
                            saveWithoutReconnect = saveWithoutReconnect,
                            isConnecting = isConnecting,
                            connectionStatus = connectionStatus,
                            connectionStatusIsError = connectionStatusIsError,
                            connectionErrorOccurrence = connectionErrorOccurrence,
                            settingsSyncStatus = settingsSyncStatus,
                            availableMusicFolders = availableMusicFolders,
                            musicFoldersStatus = musicFoldersStatus,
                            capabilities = connectionCapabilities,
                            onFormChanged = onConnectionFormChanged,
                            onChooseServerCertificate = onChooseServerCertificate,
                            onChooseCompanionServerCertificate = onChooseCompanionServerCertificate,
                            onChooseCompanionClientCertificate = onChooseCompanionClientCertificate,
                            onChooseClientCertificate = onChooseClientCertificate,
                            onConnect = onConnect,
                            onImportSettingsSyncFile = onImportSettingsSyncFile,
                            onCancel = onCancelConnectionForm,
                            showCancelAction = false,
                        )
                    }
                }
                NaviampSettingsServersPage(
                    context = context,
                    savedConnections = savedConnections,
                    connectionStatus = connectionStatus,
                    form = form.takeIf { isConnectionFormOpen },
                    onNewConnection = onNewConnection,
                    onEditConnection = onEditSavedConnection,
                    onConnectConnection = onConnectSavedConnection,
                    onDeleteConnection = onDeleteSavedConnection,
                )
            }
            NaviampSettingsCategory.ConnectedDevices -> if (context.connectAvailable && connectActions != null) {
                NaviampSettingsConnectedDevicesPage(context, connect, connectActions)
            } else {
                // A restored page can be on screen before the host has reported Connect.
                SettingsPlaceholderSection(
                    colors,
                    stringResource(Res.string.settings_devices_title),
                    stringResource(Res.string.tv_naviamp_connect_is_unavailable_on_this_device),
                )
            }
            NaviampSettingsCategory.AppLanguage -> NaviampSettingsAppLanguagePage(
                context = context,
                installedVersion = about.version,
                transfer = NaviampSettingsTransferActions(
                    autoSyncEnabled = settingsSyncAutoExportEnabled,
                    onAutoSyncChanged = onSettingsSyncAutoExportChanged,
                    onChooseFolder = onChooseSettingsSyncFolder,
                    onSyncNow = onSyncSettingsNow,
                    onExport = onExportSettingsSyncFolder,
                    onImport = onImportSettingsSyncFile,
                ),
                transferStatus = settingsSyncStatus,
                onInterfaceSettingsChanged = onInterfaceSettingsChanged,
                onOpenNested = navigation::openNested,
            )
            NaviampSettingsCategory.AboutDiagnostics -> NaviampSettingsAboutDiagnosticsPage(
                context = context,
                about = about,
                diagnostics = diagnostics,
                debugLog = debugLog,
                onPlaybackSettingsChanged = onPlaybackSettingsChanged,
                onOpenDebugReport = onOpenDebugReport,
                onClearDebugLog = onClearDebugLog,
                onOpenStatsForNerds = onOpenStatsForNerds,
                onClearCache = onClearCache,
                onClearLibrary = onClearLibrary,
                onRefreshLibrary = onRefreshLibrary,
                onResetDatabase = onResetDatabase,
                onOpenNested = navigation::openNested,
            )
        }
    }

    val searchIndex = rememberNaviampSettingsSearchIndex(context, savedConnections.firstOrNull { it.current }?.id)
    val searchFocus = remember { NaviampSettingsSearchFocusTargets(FocusRequester()) }

    NaviampSettingsShell(
        colors = colors,
        context = context,
        navigation = navigation,
        categorySubtitle = { category ->
            val source = if (category == NaviampSettingsCategory.ServersLibraries) {
                savedConnections.firstOrNull { it.current }?.displayName ?: connectionStatus?.let { localizedConnectionStatus(it) }
            } else {
                null
            }
            source ?: stringResource(category.subtitle)
        },
        page = { category -> key(requestsShown) { categoryPage(category) } },
        nested = { destination ->
            if (NaviampSettingsCatalog.definition(destination.setting)?.section == NaviampSettingsSections.SwipeActions) {
                NaviampSettingsSwipeActionsPage(context, onInterfaceSettingsChanged)
            } else when (destination.setting) {
                NaviampSettingIds.LibraryHomeSections -> HomeScreenExperienceSettings(
                    colors = colors,
                    interfaceSettings = interfaceSettings,
                    onInterfaceSettingsChanged = onInterfaceSettingsChanged,
                )
                NaviampSettingIds.LibraryRadioDjs ->
                    NaviampSettingsRadioDjsPage(playbackSettings, onPlaybackSettingsChanged)
                NaviampSettingIds.AppearanceFont -> FontSettings(
                    colors = colors,
                    interfaceSettings = interfaceSettings,
                    onInterfaceSettingsChanged = onInterfaceSettingsChanged,
                )
                NaviampSettingIds.LyricsSearchOrder -> LyricsSearchOrderSettings(
                    colors = colors,
                    order = playbackSettings.lyricsSearchOrder.normalizedLyricsSearchOrder(),
                    onOrderChanged = { order ->
                        onPlaybackSettingsChanged(playbackSettings.copy(lyricsSearchOrder = order))
                    },
                )
                NaviampSettingIds.PlaybackEqualizer -> EqualizerSettings(
                    colors = colors,
                    playbackSettings = playbackSettings,
                    supportsEqualizer = supportsEqualizer,
                    onPlaybackSettingsChanged = onPlaybackSettingsChanged,
                )
                NaviampSettingIds.AudioQualityWifi -> QualityBitrateOptions(
                    colors = colors,
                    preference = playbackSettings.wifiStreamingQuality,
                    onPreferenceChanged = { preference ->
                        onPlaybackSettingsChanged(playbackSettings.copy(wifiStreamingQuality = preference.normalized()))
                    },
                )
                NaviampSettingIds.AudioQualityMobileData -> QualityBitrateOptions(
                    colors = colors,
                    preference = playbackSettings.mobileStreamingQuality,
                    onPreferenceChanged = { preference ->
                        onPlaybackSettingsChanged(playbackSettings.copy(mobileStreamingQuality = preference.normalized()))
                    },
                )
                NaviampSettingIds.DownloadsQuality -> NaviampDownloadQualityEditor(
                    colors = colors,
                    playbackSettings = playbackSettings,
                    downloadBytes = downloadBytes,
                    onPlaybackSettingsChanged = onPlaybackSettingsChanged,
                    onPlaybackSettingsChangedAndRedownload = onPlaybackSettingsChangedAndRedownload,
                )
                NaviampSettingIds.AppKeyboardShortcuts -> desktopShortcutPlatform?.let { platform ->
                    GlobalKeyboardShortcutsSettingsPage(
                        colors = colors,
                        interfaceSettings = interfaceSettings,
                        platform = platform,
                        statuses = globalShortcutStatuses,
                        onInterfaceSettingsChanged = onInterfaceSettingsChanged,
                    )
                }
                NaviampSettingIds.AboutThanks,
                NaviampSettingIds.AboutLicenses,
                NaviampSettingIds.AboutChangelog,
                -> NaviampSettingsAboutDetailPage(destination.setting, about)
                // A saved state can name a setting that has no page of its own.
                else -> categoryPage(destination.category)
            }
        },
        searchResults = { NaviampSettingsSearchResults(context, navigation, searchIndex, searchFocus) },
        searchField = { NaviampSettingsSearchField(colors, navigation, searchFocus) },
        modifier = modifier,
    )
}

/** The Connected devices page watches its trusted devices' presence while it is on screen. */
@Composable
internal fun NaviampConnectDevicesPresenceWatch(actions: NaviampConnectSettingsActions) {
    val watch by rememberUpdatedState(actions.onPresenceWatchChanged)
    NaviampWhileVisibleEffect(onVisible = { watch("devices", true) }, onHidden = { watch("devices", false) })
}

/** What a trusted device's row says about its presence; null when it is not known. */
@Composable
internal fun NaviampConnectTrustedDeviceUi.presenceText(): String? = naviampConnectPresenceText(presence, nowPlayingTitle)

/** What a device's presence says, wherever the device is listed; null when it is not known. */
@Composable
internal fun naviampConnectPresenceText(presence: NaviampConnectPeerPresenceUi, nowPlayingTitle: String?): String? = when (presence) {
    NaviampConnectPeerPresenceUi.Unknown -> null
    NaviampConnectPeerPresenceUi.Available -> stringResource(Res.string.connect_presence_available)
    NaviampConnectPeerPresenceUi.Playing -> nowPlayingTitle?.let { stringResource(Res.string.connect_presence_playing, it) }
        ?: stringResource(Res.string.connect_presence_available)
    NaviampConnectPeerPresenceUi.Paused -> stringResource(Res.string.connect_presence_paused)
    NaviampConnectPeerPresenceUi.Offline -> stringResource(Res.string.connect_presence_offline)
    NaviampConnectPeerPresenceUi.ConnectAgain -> stringResource(Res.string.connect_presence_connect_again)
}

@Composable
private fun SettingsPlaceholderSection(
    colors: NaviampColors,
    title: String,
    body: String,
    value: String? = null,
) {
    SettingsSectionTitle(title, colors)
    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(body, color = colors.secondaryText, fontSize = 12.sp)
        value?.let {
            Text(it, color = colors.primaryText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** fanart.tv asks every app that shows its images to credit the service and link to it. */
@Composable
internal fun FanartTvCredit(colors: NaviampColors, modifier: Modifier = Modifier) {
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    Text(
        stringResource(Res.string.settings_about_fanart_tv_credit),
        color = colors.accent,
        fontSize = SettingsDetailRowSubtitleSize,
        lineHeight = SettingsDetailRowSubtitleLineHeight,
        textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
        modifier = modifier
            .clickable(role = androidx.compose.ui.semantics.Role.Button) { uriHandler.openUri(FanartTvWebsiteUrl) }
            .testTag("fanart_tv_credit"),
    )
}

internal const val FanartTvWebsiteUrl = "https://fanart.tv"

@Composable
internal fun HomeScreenExperienceSettings(
    colors: NaviampColors,
    interfaceSettings: InterfaceSettings,
    onInterfaceSettingsChanged: (InterfaceSettings) -> Unit,
) {
    val frame = LocalNaviampSettingsPageFrame.current
    var selectedSectionId by rememberSaveable { mutableStateOf<String?>(null) }
    NaviampSystemBackHandler(enabled = selectedSectionId != null) { selectedSectionId = null }

    val orderedSections = interfaceSettings
        .resolvedHomeSectionOrder(HomeScreenSectionOptions.map { it.id })
        .mapNotNull { id -> HomeScreenSectionOptions.firstOrNull { it.id == id } }
        .map { section -> section.copy(title = section.titleResource?.let { stringResource(it) } ?: section.title) }
    val sectionOpen = orderedSections.any { it.id == selectedSectionId }
    NaviampSettingsStandaloneSubpage(sectionOpen)
    if (!sectionOpen) {
        HomeSectionOrderSettings(
            colors = colors,
            scrollState = frame?.scrollState,
            viewportBounds = frame?.viewport ?: Rect.Zero,
            sections = orderedSections,
            interfaceSettings = interfaceSettings,
            onSelected = { selectedSectionId = it },
            onOrderChanged = { sections ->
                val knownIds = HomeScreenSectionOptions.mapTo(mutableSetOf()) { it.id }
                val unknownIds = interfaceSettings.homeSectionOrder.filterNot { it in knownIds }
                onInterfaceSettingsChanged(interfaceSettings.withHomeSectionOrder(sections.map { it.id } + unknownIds))
            },
        )
        return
    }

    HomeScreenSectionPresentationSettings(
        colors = colors,
        interfaceSettings = interfaceSettings,
        orderedSections = orderedSections,
        selectedSectionId = selectedSectionId,
        onSelectedSectionChanged = { selectedSectionId = it },
        onInterfaceSettingsChanged = onInterfaceSettingsChanged,
    )
}

@Composable
private fun GlobalKeyboardShortcutsSettingsPage(
    colors: NaviampColors,
    interfaceSettings: InterfaceSettings,
    platform: DesktopShortcutPlatform,
    statuses: Map<GlobalShortcutAction, GlobalShortcutRegistrationUi>,
    onInterfaceSettingsChanged: (InterfaceSettings) -> Unit,
) {
    val settings = interfaceSettings.globalKeyboardShortcuts
    val bindings = settings.resolvedBindings(platform)
    var capturingAction by remember { mutableStateOf<GlobalShortcutAction?>(null) }

    SettingsCheckboxRow(
        colors = colors,
        checked = settings.enabled,
        label = stringResource(Res.string.settings2_global_shortcuts),
        subtitle = stringResource(Res.string.settings2_global_shortcuts_subtitle),
        onCheckedChange = { enabled ->
            onInterfaceSettingsChanged(
                interfaceSettings.copy(globalKeyboardShortcuts = settings.copy(enabled = enabled)).normalized(),
            )
        },
    )
    GlobalShortcutAction.entries.forEach { action ->
        val binding = bindings[action]
        val status = statuses[action]
        val registrationStatus = when {
            !settings.enabled -> stringResource(Res.string.settings2_shortcuts_off)
            binding == null -> stringResource(Res.string.tv_disabled)
            status == null -> stringResource(Res.string.settings2_shortcut_waiting)
            status.state == GlobalShortcutRegistrationState.Registered -> stringResource(Res.string.settings2_shortcut_registered)
            status.detail.isNotBlank() -> status.detail
            status.state == GlobalShortcutRegistrationState.Conflict -> stringResource(Res.string.settings2_shortcut_conflict)
            else -> stringResource(Res.string.settings2_shortcut_unavailable)
        }
        val shortcutText = stringResource(
            Res.string.settings2_shortcut_value,
            binding?.label(platform) ?: stringResource(Res.string.common_none),
        )
        SettingsRow(
            title = action.settingsLabel(),
            subtitle = "$registrationStatus\n$shortcutText",
            colors = colors,
        ) {
            capturingAction = action
        }
    }
    TextButton(
        onClick = {
            onInterfaceSettingsChanged(
                interfaceSettings.copy(
                    globalKeyboardShortcuts = settings.resetBindings(platform),
                ).normalized(),
            )
        },
        modifier = Modifier.padding(horizontal = SettingsRowHorizontalPadding),
    ) {
        Text(stringResource(Res.string.settings2_reset_shortcut_defaults, platform.label))
    }

    capturingAction?.let { action ->
        KeyboardShortcutCaptureDialog(
            action = action,
            colors = colors,
            onCaptured = { binding ->
                onInterfaceSettingsChanged(
                    interfaceSettings.copy(
                        globalKeyboardShortcuts = settings.withBinding(platform, action, binding),
                    ).normalized(),
                )
                capturingAction = null
            },
            onDismiss = { capturingAction = null },
        )
    }
}

@Composable
private fun KeyboardShortcutCaptureDialog(
    action: GlobalShortcutAction,
    colors: NaviampColors,
    onCaptured: (KeyboardShortcutBinding?) -> Unit,
    onDismiss: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    val pressKeyMessage = stringResource(Res.string.settings2_shortcut_press_key)
    val unsupportedKeyMessage = stringResource(Res.string.settings2_shortcut_key_unsupported)
    val modifierRequiredMessage = stringResource(Res.string.settings2_shortcut_modifier_required)
    var message by remember(pressKeyMessage) { mutableStateOf(pressKeyMessage) }
    NaviampPopupPresence()
    NaviampAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(action.settingsLabel()) },
        text = {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(100.dp)
                    .background(Color.Black.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
                    .focusRequester(focusRequester)
                    .focusable()
                    .onKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onKeyEvent true
                        if (event.key == Key.Escape) {
                            onDismiss()
                            return@onKeyEvent true
                        }
                        val key = event.toKeyboardShortcutKey()
                        if (key == null) {
                            message = unsupportedKeyMessage
                            return@onKeyEvent true
                        }
                        val binding = KeyboardShortcutBinding(
                            key = key,
                            control = event.isCtrlPressed,
                            alt = event.isAltPressed,
                            shift = event.isShiftPressed,
                            meta = event.isMetaPressed,
                        )
                        if (!binding.hasModifier) {
                            message = modifierRequiredMessage
                        } else {
                            onCaptured(binding)
                        }
                        true
                    },
            ) {
                Text(message, color = colors.primaryText, fontSize = 13.sp)
            }
            LaunchedEffect(Unit) { focusRequester.requestFocus() }
        },
        confirmButton = {
            TextButton(onClick = { onCaptured(null) }) { Text(stringResource(Res.string.settings2_disable_shortcut)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.common_cancel)) }
        },
    )
}

@Composable
private fun GlobalShortcutAction.settingsLabel(): String = when (this) {
    GlobalShortcutAction.PlayPause -> stringResource(Res.string.settings2_shortcut_play_pause)
    GlobalShortcutAction.NextTrack -> stringResource(Res.string.settings2_shortcut_next_track)
    GlobalShortcutAction.Previous -> stringResource(Res.string.transport_previous)
    GlobalShortcutAction.VolumeUp -> stringResource(Res.string.settings2_shortcut_volume_up)
    GlobalShortcutAction.VolumeDown -> stringResource(Res.string.settings2_shortcut_volume_down)
    GlobalShortcutAction.BringToFront -> stringResource(Res.string.settings2_shortcut_bring_to_front)
}

private fun KeyEvent.toKeyboardShortcutKey(): KeyboardShortcutKey? = when (key) {
    Key.Spacebar -> KeyboardShortcutKey.Space
    Key.DirectionLeft -> KeyboardShortcutKey.Left
    Key.DirectionRight -> KeyboardShortcutKey.Right
    Key.DirectionUp -> KeyboardShortcutKey.Up
    Key.DirectionDown -> KeyboardShortcutKey.Down
    Key.MoveHome -> KeyboardShortcutKey.Home
    Key.MoveEnd -> KeyboardShortcutKey.End
    Key.PageUp -> KeyboardShortcutKey.PageUp
    Key.PageDown -> KeyboardShortcutKey.PageDown
    Key.A -> KeyboardShortcutKey.A
    Key.B -> KeyboardShortcutKey.B
    Key.C -> KeyboardShortcutKey.C
    Key.D -> KeyboardShortcutKey.D
    Key.E -> KeyboardShortcutKey.E
    Key.F -> KeyboardShortcutKey.F
    Key.G -> KeyboardShortcutKey.G
    Key.H -> KeyboardShortcutKey.H
    Key.I -> KeyboardShortcutKey.I
    Key.J -> KeyboardShortcutKey.J
    Key.K -> KeyboardShortcutKey.K
    Key.L -> KeyboardShortcutKey.L
    Key.M -> KeyboardShortcutKey.M
    Key.N -> KeyboardShortcutKey.N
    Key.O -> KeyboardShortcutKey.O
    Key.P -> KeyboardShortcutKey.P
    Key.Q -> KeyboardShortcutKey.Q
    Key.R -> KeyboardShortcutKey.R
    Key.S -> KeyboardShortcutKey.S
    Key.T -> KeyboardShortcutKey.T
    Key.U -> KeyboardShortcutKey.U
    Key.V -> KeyboardShortcutKey.V
    Key.W -> KeyboardShortcutKey.W
    Key.X -> KeyboardShortcutKey.X
    Key.Y -> KeyboardShortcutKey.Y
    Key.Z -> KeyboardShortcutKey.Z
    Key.Zero -> KeyboardShortcutKey.Digit0
    Key.One -> KeyboardShortcutKey.Digit1
    Key.Two -> KeyboardShortcutKey.Digit2
    Key.Three -> KeyboardShortcutKey.Digit3
    Key.Four -> KeyboardShortcutKey.Digit4
    Key.Five -> KeyboardShortcutKey.Digit5
    Key.Six -> KeyboardShortcutKey.Digit6
    Key.Seven -> KeyboardShortcutKey.Digit7
    Key.Eight -> KeyboardShortcutKey.Digit8
    Key.Nine -> KeyboardShortcutKey.Digit9
    Key.Minus -> KeyboardShortcutKey.Minus
    Key.Equals -> KeyboardShortcutKey.Equals
    Key.F1 -> KeyboardShortcutKey.F1
    Key.F2 -> KeyboardShortcutKey.F2
    Key.F3 -> KeyboardShortcutKey.F3
    Key.F4 -> KeyboardShortcutKey.F4
    Key.F5 -> KeyboardShortcutKey.F5
    Key.F6 -> KeyboardShortcutKey.F6
    Key.F7 -> KeyboardShortcutKey.F7
    Key.F8 -> KeyboardShortcutKey.F8
    Key.F9 -> KeyboardShortcutKey.F9
    Key.F10 -> KeyboardShortcutKey.F10
    Key.F11 -> KeyboardShortcutKey.F11
    Key.F12 -> KeyboardShortcutKey.F12
    else -> null
}

@Composable
private fun HomeScreenSectionPresentationSettings(
    colors: NaviampColors,
    interfaceSettings: InterfaceSettings,
    orderedSections: List<HomeScreenSectionOption>,
    selectedSectionId: String?,
    onSelectedSectionChanged: (String?) -> Unit,
    onInterfaceSettingsChanged: (InterfaceSettings) -> Unit,
) {
    val selectedSection = orderedSections.firstOrNull { it.id == selectedSectionId } ?: return
    val presentation = interfaceSettings.homeSectionPresentation(selectedSection.id)
    SettingsSubsectionHeader(
        title = selectedSection.title,
        colors = colors,
    ) { onSelectedSectionChanged(null) }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
            .toggleable(value = presentation.visible, role = androidx.compose.ui.semantics.Role.Switch) { visible ->
                onInterfaceSettingsChanged(interfaceSettings.withHomeSectionPresentation(
                    selectedSection.id, presentation.copy(visible = visible),
                ))
            }
            .padding(horizontal = SettingsRowHorizontalPadding, vertical = 8.dp),
    ) {
        Text(stringResource(Res.string.home_settings_visible), color = colors.primaryText, modifier = Modifier.weight(1f))
        androidx.compose.material3.Switch(checked = presentation.visible, onCheckedChange = null,
            colors = androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = colors.accent, checkedThumbColor = colors.onAccent))
    }

    if (selectedSection.id == HomeSectionIds.Aurral) return

    if (selectedSection.id == HomeSectionIds.FavoriteArtists) {
        SettingsSectionTitle(stringResource(Res.string.favorite_artists_sort_title), colors)
        app.naviamp.domain.settings.FavoriteArtistSort.entries.forEach { sort ->
            SelectableSettingsRow(
                title = favoriteArtistSortLabel(sort),
                subtitle = "",
                selected = interfaceSettings.favoriteArtistSort == sort,
                colors = colors,
            ) {
                onInterfaceSettingsChanged(interfaceSettings.copy(favoriteArtistSort = sort))
            }
        }
    }

    SettingsSectionTitle(stringResource(Res.string.settings2_home_screen_section), colors)
    HomeSectionLayout.entries.forEach { layout ->
        SelectableSettingsRow(
            title = when (layout) {
                HomeSectionLayout.List -> stringResource(Res.string.settings_media_layout_list)
                HomeSectionLayout.Grid -> stringResource(Res.string.settings_media_layout_grid)
                HomeSectionLayout.Carousel -> stringResource(Res.string.settings2_home_layout_carousel)
            },
            selected = presentation.homeLayout == layout,
            colors = colors,
        ) {
            onInterfaceSettingsChanged(
                interfaceSettings.withHomeSectionPresentation(
                    selectedSection.id,
                    presentation.copy(homeLayout = layout),
                ),
            )
        }
    }

    if (selectedSection.id == HomeSectionIds.RecentRadio) {
        SettingsSectionTitle(stringResource(Res.string.settings2_stations_shown), colors)
        RecentRadioHomeItemLimits.forEach { limit ->
            SelectableSettingsRow(
                title = limit.toString(),
                subtitle = stringResource(Res.string.settings2_stations_shown_subtitle, limit),
                selected = presentation.homeItemLimit == limit,
                colors = colors,
            ) {
                onInterfaceSettingsChanged(
                    interfaceSettings.withHomeSectionPresentation(
                        selectedSection.id,
                        presentation.copy(homeItemLimit = limit),
                    ),
                )
            }
        }
    }

    SettingsSectionTitle(stringResource(Res.string.settings2_dedicated_page), colors)
    HomeSectionPageLayout.entries.forEach { layout ->
        SelectableSettingsRow(
            title = when (layout) {
                HomeSectionPageLayout.List -> stringResource(Res.string.settings_media_layout_list)
                HomeSectionPageLayout.Grid -> stringResource(Res.string.settings_media_layout_grid)
            },
            selected = presentation.pageLayout == layout,
            colors = colors,
        ) {
            onInterfaceSettingsChanged(
                interfaceSettings.withHomeSectionPresentation(
                    selectedSection.id,
                    presentation.copy(pageLayout = layout),
                ),
            )
        }
    }
}

@Composable
private fun HomeSectionOrderSettings(
    colors: NaviampColors,
    scrollState: ScrollState?,
    viewportBounds: Rect,
    sections: List<HomeScreenSectionOption>,
    interfaceSettings: InterfaceSettings,
    onSelected: (String) -> Unit,
    onOrderChanged: (List<HomeScreenSectionOption>) -> Unit,
) {
    var pointerY by remember { mutableStateOf(Float.NaN) }
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragOffsetY by remember { mutableStateOf(0f) }
    val rowStepPx = with(LocalDensity.current) { HomeSectionOrderRowStep.toPx() }
    val draggingIndex = sections.indexOfFirst { it.id == draggingId }.takeIf { it >= 0 }
    val targetIndex = draggingIndex?.let { index ->
        (index + (dragOffsetY / rowStepPx).roundToInt()).coerceIn(sections.indices)
    }

    val edge = minOf(with(LocalDensity.current) { 56.dp.toPx() }, viewportBounds.height / 3f)
    val maximumStep = with(LocalDensity.current) { 14.dp.toPx() }
    val scrollDelta = when {
        draggingId == null || pointerY.isNaN() || edge <= 0f -> 0f
        pointerY < viewportBounds.top + edge -> -maximumStep * ((viewportBounds.top + edge - pointerY) / edge).coerceIn(0f, 1f)
        pointerY > viewportBounds.bottom - edge -> maximumStep * ((pointerY - viewportBounds.bottom + edge) / edge).coerceIn(0f, 1f)
        else -> 0f
    }
    LaunchedEffect(draggingId, scrollDelta, scrollState) {
        val scroll = scrollState ?: return@LaunchedEffect
        if (draggingId == null || scrollDelta == 0f) return@LaunchedEffect
        while (true) {
            withFrameNanos { }
            val consumed = scroll.scrollBy(scrollDelta)
            if (consumed == 0f) break
            // Keep the grabbed row under the pointer and include scrolling in its drop position.
            dragOffsetY += consumed
        }
    }

    Text(
        text = stringResource(Res.string.home_settings_reorder_hint),
        color = colors.secondaryText,
        fontSize = 12.sp,
        modifier = Modifier.padding(horizontal = SettingsRowHorizontalPadding, vertical = 4.dp),
    )
    Layout(
        modifier = Modifier.fillMaxWidth(),
        content = {
            sections.forEachIndexed { index, section ->
                key(section.id) {
                    HomeSectionOrderRow(
                        section = section,
                        colors = colors,
                        isDragging = index == draggingIndex,
                        visible = interfaceSettings.homeSectionPresentation(section.id).visible,
                        onSelected = { onSelected(section.id) },
                        onMoveUp = if (index > 0) { { onOrderChanged(sections.moveItem(index, index - 1)) } } else null,
                        onMoveDown = if (index < sections.lastIndex) { { onOrderChanged(sections.moveItem(index, index + 1)) } } else null,
                        onDragStart = { y ->
                            pointerY = y
                            draggingId = section.id
                            dragOffsetY = 0f
                        },
                        onDrag = { delta, y -> dragOffsetY += delta; pointerY = y },
                        onDragEnd = {
                            val from = sections.indexOfFirst { it.id == draggingId }
                            val to = (from + (dragOffsetY / rowStepPx).roundToInt()).coerceIn(sections.indices)
                            if (from >= 0 && from != to) {
                                onOrderChanged(sections.moveItem(from, to))
                            }
                            draggingId = null
                            dragOffsetY = 0f
                        },
                        onDragCancel = {
                            draggingId = null
                            dragOffsetY = 0f
                        },
                    )
                }
            }
        },
    ) { measurables, constraints ->
        val rowHeight = HomeSectionOrderRowStep.roundToPx().coerceAtLeast(1)
        val rowConstraints = constraints.copy(minHeight = 0, maxHeight = rowHeight)
        val placeables = measurables.map { it.measure(rowConstraints) }
        layout(constraints.maxWidth, rowHeight * placeables.size) {
            placeables.forEachIndexed { index, placeable ->
                val y = if (index == draggingIndex) {
                    index * rowHeight + dragOffsetY.roundToInt()
                } else {
                    index * rowHeight + homeSectionDragGapOffset(
                        rowIndex = index,
                        fromIndex = draggingIndex ?: index,
                        targetIndex = targetIndex ?: index,
                        rowStepPx = rowHeight,
                    )
                }
                placeable.placeRelative(0, y)
            }
        }
    }
}

@Composable
private fun HomeSectionOrderRow(
    section: HomeScreenSectionOption,
    colors: NaviampColors,
    isDragging: Boolean,
    visible: Boolean,
    onSelected: () -> Unit,
    onMoveUp: (() -> Unit)?,
    onMoveDown: (() -> Unit)?,
    onDragStart: (Float) -> Unit,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
) {
    var handleCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val currentOnDragStart by rememberUpdatedState(onDragStart)
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    val currentOnDragCancel by rememberUpdatedState(onDragCancel)
    val moveUpLabel = stringResource(Res.string.home_settings_move_up)
    val moveDownLabel = stringResource(Res.string.home_settings_move_down)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth()
            .zIndex(if (isDragging) 2f else 0f)
            .background(if (isDragging) colors.accent.copy(alpha = 0.18f) else Color.Transparent, RoundedCornerShape(6.dp))
            .clickable(onClick = onSelected)
            .semantics {
                customActions = listOfNotNull(
                    onMoveUp?.let { action -> androidx.compose.ui.semantics.CustomAccessibilityAction(moveUpLabel) { action(); true } },
                    onMoveDown?.let { action -> androidx.compose.ui.semantics.CustomAccessibilityAction(moveDownLabel) { action(); true } },
                )
            }
            .padding(horizontal = SettingsRowHorizontalPadding, vertical = 6.dp),
    ) {
        Icon(
            imageVector = NaviampTransportIcons.Menu,
            contentDescription = stringResource(Res.string.home_settings_drag_section, section.title),
            tint = colors.secondaryText,
            modifier = Modifier.size(36.dp)
                .onGloballyPositioned { handleCoordinates = it }
                .pointerInput(section.id) {
                    detectDragGestures(
                        onDragStart = { position -> currentOnDragStart(handleCoordinates?.localToRoot(position)?.y ?: Float.NaN) },
                        onDrag = { change, amount ->
                            val y = handleCoordinates?.localToRoot(change.position)?.y ?: Float.NaN
                            change.consume()
                            currentOnDrag(amount.y, y)
                        },
                        onDragEnd = { currentOnDragEnd() },
                        onDragCancel = { currentOnDragCancel() },
                    )
                }.padding(8.dp),
        )
        Text(section.title, color = if (visible) colors.primaryText else colors.secondaryText,
            fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (!visible) Text(stringResource(Res.string.home_settings_hidden), color = colors.secondaryText, fontSize = 11.sp)
        Icon(NaviampIcons.ChevronRight, contentDescription = null, tint = colors.secondaryText, modifier = Modifier.size(18.dp))
    }

}

private fun homeSectionDragGapOffset(
    rowIndex: Int,
    fromIndex: Int,
    targetIndex: Int,
    rowStepPx: Int,
): Int = when {
    targetIndex > fromIndex && rowIndex in (fromIndex + 1)..targetIndex -> -rowStepPx
    targetIndex < fromIndex && rowIndex in targetIndex until fromIndex -> rowStepPx
    else -> 0
}

private val HomeSectionOrderRowStep = 52.dp

private val DefaultNaviampLibraries = listOf(
    "Kotlin Multiplatform",
    "Compose Multiplatform and Material 3",
    "kotlinx.coroutines",
    "kotlinx.serialization",
    "Ktor",
    "SQLDelight and SQLite",
    "BASS audio engine and add-ons",
    "Skiko and Skia",
    "Navidrome and OpenSubsonic APIs",
    "MusicBrainz genre ontology (CC0)",
)

// Release notes stay in English and out of localized string resources.
private val DefaultNaviampChangelog = listOf(
    NaviampChangelogSectionUi(
        title = "Features",
        entries = listOf(
            "An optional Immersive artist page shows a large artist image across the top of the page, with the artist's logo in place of their name. Choose it with Artist page style under Settings → Experience → Artist details, or under Settings → Display on Android TV. Logos and backgrounds come from your server when it has them and otherwise from fanart.tv.",
            "On Android, playback pauses when Bluetooth headphones, a speaker or a car stereo disconnects, instead of carrying on through the phone speaker. Turn on Resume when audio output reconnects under Settings → Experience → Player to resume when any supported external audio device connects within 30 minutes.",
            "Ask Google Assistant or Siri to play an artist, album, playlist, song, saved station or genre in Naviamp by name.",
        ),
    ),
    NaviampChangelogSectionUi(
        title = "Improvements",
        entries = listOf(
            "Add to playlists opens at once from a saved copy of your playlists and refreshes only the ones that changed, so it works on a slow or mobile connection. The Playlists page opens from its saved list too.",
            "When possible, Naviamp reuses the playback stream to cache the track and draw its waveform, reducing repeat downloads. Prefetch on mobile data now defaults to 1 track; Wi-Fi stays at 2, and a value you chose is kept.",
            "The update notice appears at most 3 times for each release, at growing intervals of up to 3 days, and sends you to the store or package manager you installed Naviamp from. About shows where Naviamp was installed from.",
            "Screen readers, keyboards and TV remotes can use the Library letter rail, ratings, swipe actions, equalizer bands and lyrics source order, and Reduce motion stops scrolling text and lyric animation.",
            "Settings descriptions that only repeated the setting's name were removed.",
            "The German translation is updated throughout, with consistent terms for tracks (Titel) and songs (Song).",
        ),
    ),
    NaviampChangelogSectionUi(
        title = "Bug fixes",
        entries = listOf(
            "Add to playlists no longer keeps checking or fails to load on a mobile connection.",
            "Playlist track counts, album lengths and smart playlist templates appear in your language, and a playlist's card shows the right count after you open it.",
            "The Shuffle button in Now Playing is dimmed while shuffle is off, like Repeat, and playlist rows offer Shuffle only when the playlist has more than one track.",
            "On Windows, macOS, iPhone and iPad, the waveform no longer stays at the top of the window when Now Playing with full cover art scrolls down to the queue.",
            "Covers that could not load while Naviamp was offline, such as the mini player's, appear once you are back online, and connecting to a server yourself turns Offline Mode off.",
            "The pull-to-refresh arrow no longer stays on screen after scrolling back to the top with a mouse wheel or keyboard.",
            "On macOS, the window title bar follows Dark mode.",
            "In German and other long translations, the playlist editor's Undo and Save changes buttons no longer squeeze into a narrow column.",
        ),
    ),
    NaviampChangelogSectionUi(
        title = "Upgrade notes",
        entries = listOf(
            "No special upgrade steps are required.",
        ),
    ),
    NaviampChangelogSectionUi(
        title = "Known issues",
        entries = listOf(
            "Gemini does not pass music requests to other apps. On Android, use Google Assistant to ask Naviamp for music by name.",
            "Naviamp Connect is beta and is not included on iPhone, iPad, or Apple TV. In-app QR scanning is Android only.",
            "When the network is up but the server cannot be reached, startup still waits for the server timeout before going offline.",
            "Apple CarPlay and Apple TV are beta and were not verified on physical CarPlay or Apple TV hardware for this release. Siri requests were not verified on a physical iPhone.",
            "On some devices, opening Library → Albums can close Naviamp on versions 2.11 and later. If this happens to you, please share the crash report so the cause can be fixed.",
            "On desktop windows of about 1280×800 or smaller, the full player can hide some of its controls.",
            "Direct GitHub Windows and macOS downloads are not publisher-signed; the iOS IPA requires signing for sideloading.",
        ),
    ),
)

@Composable
private fun DetentIntSettingsSlider(
    colors: NaviampColors,
    title: String,
    value: Int,
    detents: List<Int>,
    enabled: Boolean = true,
    valueLabel: @Composable (Int) -> String,
    onValueChanged: (Int) -> Unit,
    verticalFocusNavigation: Boolean = false,
) {
    val focusManager = LocalFocusManager.current
    val normalizedDetents = detents.distinct().sorted()
    val selectedIndex = normalizedDetents.indexOf(value).takeIf { it >= 0 } ?: 0
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, color = colors.secondaryText, fontSize = 12.sp)
            Text(valueLabel(normalizedDetents.getOrElse(selectedIndex) { value }), color = colors.primaryText, fontSize = 12.sp)
        }
        Slider(
            modifier = Modifier.semantics { contentDescription = title }.onPreviewKeyEvent { event ->
                if (!verticalFocusNavigation) return@onPreviewKeyEvent false
                val direction = when (event.key) {
                    Key.DirectionUp -> FocusDirection.Up
                    Key.DirectionDown -> FocusDirection.Down
                    else -> return@onPreviewKeyEvent false
                }
                if (event.type == KeyEventType.KeyDown) focusManager.moveFocus(direction)
                true
            },
            enabled = enabled && normalizedDetents.size > 1,
            value = selectedIndex.toFloat(),
            onValueChange = { raw ->
                val index = raw.toInt().coerceIn(normalizedDetents.indices)
                onValueChanged(normalizedDetents[index])
            },
            valueRange = 0f..(normalizedDetents.lastIndex.coerceAtLeast(0)).toFloat(),
            steps = (normalizedDetents.size - 2).coerceAtLeast(0),
        )
    }
}

@Composable
private fun PrimarySettingsButton(
    label: String,
    colors: NaviampColors,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.Start,
    ) {
        Text(label, color = if (enabled) colors.primaryText else colors.mutedText, fontSize = SettingsDetailRowTitleSize)
    }
}

@Composable
internal fun InlineSettingsToggleRow(
    colors: NaviampColors,
    checked: Boolean,
    enabled: Boolean = true,
    label: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .naviampToggleRow(checked = checked, enabled = enabled, onCheckedChange = onCheckedChange)
            .padding(vertical = SettingsDetailRowVerticalPadding),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            color = if (enabled) colors.primaryText else colors.mutedText,
            fontSize = SettingsDetailRowTitleSize,
            modifier = Modifier.weight(1f),
        )
        CompactSettingsSwitch(
            colors = colors,
            checked = checked,
            enabled = enabled,
        )
    }
}

@Composable
internal fun SelectableSettingsRow(
    colors: NaviampColors,
    title: String,
    subtitle: String? = null,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .padding(horizontal = SettingsRowHorizontalPadding)
            .fillMaxWidth()
            .background(
                color = if (selected && enabled) colors.accent.copy(alpha = 0.16f) else colors.background.copy(alpha = 0f),
                shape = RoundedCornerShape(6.dp),
            )
            .heightIn(min = NaviampMinimumTouchTarget)
            .semantics { this.selected = selected }
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = SettingsDetailRowVerticalPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) colors.primaryText else colors.mutedText, fontSize = SettingsDetailRowTitleSize)
            subtitle?.takeIf { it.isNotBlank() }?.let {
                Text(it, color = colors.mutedText, fontSize = SettingsDetailRowSubtitleSize, lineHeight = SettingsDetailRowSubtitleLineHeight)
            }
        }
        if (selected) {
            Text(
                stringResource(Res.string.settings_selected_label),
                color = if (enabled) colors.primaryText else colors.mutedText,
                fontSize = SettingsDetailRowSubtitleSize,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 10.dp),
            )
        }
    }
}

@Composable
private fun SelectableTextOption(
    colors: NaviampColors,
    title: String,
    subtitle: String? = null,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .padding(horizontal = SettingsRowHorizontalPadding)
            .fillMaxWidth()
            .background(
                color = if (selected && enabled) colors.accent.copy(alpha = 0.16f) else colors.background.copy(alpha = 0f),
                shape = RoundedCornerShape(6.dp),
            )
            .heightIn(min = NaviampMinimumTouchTarget)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = SettingsDetailRowVerticalPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) colors.primaryText else colors.mutedText, fontSize = SettingsDetailRowTitleSize)
            subtitle?.takeIf { it.isNotBlank() }?.let {
                Text(it, color = colors.mutedText, fontSize = SettingsDetailRowSubtitleSize, lineHeight = SettingsDetailRowSubtitleLineHeight)
            }
        }
        if (selected) {
            Text(
                stringResource(Res.string.settings_selected_label),
                color = if (enabled) colors.primaryText else colors.mutedText,
                fontSize = SettingsDetailRowSubtitleSize,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 10.dp),
            )
        }
    }
}

@Composable
internal fun QualityBitrateOptions(
    colors: NaviampColors,
    preference: StreamQualityPreference,
    onPreferenceChanged: (StreamQualityPreference) -> Unit,
) {
    val normalized = preference.normalized()
    SettingsSectionTitle(stringResource(Res.string.settings_quality_codec_title), colors)
    SelectableTextOption(
        colors = colors,
        title = stringResource(Res.string.settings_quality_maximum),
        subtitle = stringResource(Res.string.settings_quality_maximum_subtitle),
        selected = normalized.mode == StreamQualityMode.Original,
    ) {
        onPreferenceChanged(normalized.copy(mode = StreamQualityMode.Original))
    }
    StreamingCodec.entries.forEach { codec ->
        SelectableTextOption(
            colors = colors,
            title = codec.label,
            selected = normalized.mode == StreamQualityMode.Transcode && normalized.codec == codec,
        ) {
            onPreferenceChanged(normalized.copy(mode = StreamQualityMode.Transcode, codec = codec))
        }
    }
    SettingsSectionTitle(stringResource(Res.string.settings_quality_bitrate_title), colors)
    StreamBitrateKbpsOptions.sortedDescending().forEach { bitrate ->
        SelectableTextOption(
            colors = colors,
            title = stringResource(Res.string.settings_quality_kbps, bitrate),
            selected = normalized.mode == StreamQualityMode.Transcode && normalized.bitrateKbps == bitrate,
        ) {
            onPreferenceChanged(normalized.copy(mode = StreamQualityMode.Transcode, bitrateKbps = bitrate))
        }
    }
}

@Composable
internal fun SettingsSubsectionHeader(
    title: String,
    subtitle: String? = null,
    colors: NaviampColors,
    onBack: () -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(NaviampMinimumTouchTarget)) {
            Icon(NaviampIcons.Back, contentDescription = stringResource(Res.string.common_back), tint = colors.primaryText)
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, color = colors.primaryText, fontSize = SettingsDetailTitleSize, fontWeight = FontWeight.Bold)
            subtitle?.takeIf { it.isNotBlank() }?.let {
                Text(it, color = colors.secondaryText, fontSize = SettingsDetailSubtitleSize, lineHeight = SettingsDetailRowSubtitleLineHeight)
            }
        }
    }
}

@Composable
internal fun sleepTimerFadeLabel(minutes: Int): String = sleepTimerFadeSettingLabel(minutes).resolve()

@Composable
private fun RadioTuningControls(
    colors: NaviampColors,
    tuning: RadioTuningSettings,
    onTuningChanged: (RadioTuningSettings) -> Unit,
) {
    val chipColors = FilterChipDefaults.filterChipColors(
        containerColor = colors.controlSurface.copy(alpha = 0.55f),
        labelColor = colors.primaryText,
        selectedContainerColor = colors.accent.copy(alpha = 0.30f),
        selectedLabelColor = colors.primaryText,
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(Res.string.settings_radio_familiarity), color = colors.primaryText, fontSize = 14.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            RadioFamiliarity.entries.forEach { familiarity ->
                FilterChip(
                    selected = tuning.familiarity == familiarity,
                    onClick = { onTuningChanged(tuning.copy(familiarity = familiarity)) },
                    label = { Text(familiarity.settingsLabel()) },
                    colors = chipColors,
                )
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(Res.string.settings_radio_artist_spread), color = colors.primaryText, fontSize = 14.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            RadioArtistSpread.entries.forEach { spread ->
                FilterChip(
                    selected = tuning.artistSpread == spread,
                    onClick = { onTuningChanged(tuning.copy(artistSpread = spread)) },
                    label = { Text(spread.settingsLabel()) },
                    colors = chipColors,
                )
            }
        }
    }
    InlineSettingsToggleRow(
        colors = colors,
        checked = tuning.sameDecadeOnly,
        label = stringResource(Res.string.settings_radio_stay_in_decade),
        onCheckedChange = { enabled ->
            onTuningChanged(tuning.copy(sameDecadeOnly = enabled))
        },
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(Res.string.settings_radio_artist_runs), color = colors.primaryText, fontSize = 14.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            RadioArtistRunMode.entries.forEach { mode ->
                FilterChip(
                    selected = tuning.artistRunMode == mode,
                    onClick = { onTuningChanged(tuning.copy(artistRunMode = mode)) },
                    label = { Text(mode.settingsLabel()) },
                    colors = chipColors,
                )
            }
        }
        if (tuning.artistRunMode == RadioArtistRunMode.ArtistBlocks) {
            SettingsNumberSlider(
                colors = colors,
                label = stringResource(Res.string.settings_radio_same_artist_run),
                value = tuning.sameArtistRunLength,
                onValueChanged = { value -> onTuningChanged(tuning.copy(sameArtistRunLength = value)) },
            )
            SettingsNumberSlider(
                colors = colors,
                label = stringResource(Res.string.settings_radio_other_artists_run),
                value = tuning.otherArtistRunLength,
                onValueChanged = { value -> onTuningChanged(tuning.copy(otherArtistRunLength = value)) },
            )
        }
    }
}

@Composable
private fun SettingsNumberSlider(
    colors: NaviampColors,
    label: String,
    value: Int,
    onValueChanged: (Int) -> Unit,
) {
    val normalized = value.coerceIn(MinArtistRunLength, MaxArtistRunLength)
    Text("$label: $normalized", color = colors.secondaryText, fontSize = 12.sp)
    Slider(
        value = normalized.toFloat(),
        onValueChange = { onValueChanged(it.toInt().coerceIn(MinArtistRunLength, MaxArtistRunLength)) },
        valueRange = MinArtistRunLength.toFloat()..MaxArtistRunLength.toFloat(),
        steps = MaxArtistRunLength - MinArtistRunLength - 1,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun NaviampRadioDjCreationDialog(
    colors: NaviampColors,
    playbackSettings: PlaybackSettings,
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
    onDismissRequest: () -> Unit,
) {
    NaviampPopupPresence()
    NaviampDialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                modifier = Modifier
                    .fillMaxWidth(0.9f)
                    .widthIn(max = 680.dp)
                    .heightIn(max = maxHeight * 0.9f)
                    .background(colors.controlSurface, RoundedCornerShape(12.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 20.dp),
            ) {
                RadioDjSettingsSection(
                    colors = colors,
                    playbackSettings = playbackSettings,
                    onPlaybackSettingsChanged = onPlaybackSettingsChanged,
                    onEditorOpenChanged = { if (!it) onDismissRequest() },
                    initialEditingId = NewRadioDjId,
                )
            }
        }
    }
}

@Composable
internal fun RadioDjSettingsSection(
    colors: NaviampColors,
    playbackSettings: PlaybackSettings,
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
    onEditorOpenChanged: (Boolean) -> Unit,
    initialEditingId: String? = null,
) {
    var editingId by remember { mutableStateOf(initialEditingId) }
    var draftName by remember { mutableStateOf("") }
    var draftTuning by remember { mutableStateOf(playbackSettings.radioTuning) }
    val editingPreset = editingId?.let { id -> playbackSettings.radioDjs.firstOrNull { it.id == id } }
    NaviampSystemBackHandler(enabled = editingId != null) {
        editingId = null
        onEditorOpenChanged(false)
    }

    if (editingId != null) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsRowHorizontalPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                SettingsSubsectionHeader(
                    title = if (editingPreset == null) stringResource(Res.string.settings_radio_new_dj) else editingPreset.name,
                    colors = colors,
                ) {
                    editingId = null
                    onEditorOpenChanged(false)
                }
                OutlinedTextField(
                    colors = naviampOutlinedTextFieldColors(colors),
                    value = draftName,
                    onValueChange = { draftName = it },
                    singleLine = true,
                    label = { Text(stringResource(Res.string.settings_radio_dj_name)) },
                    modifier = Modifier.fillMaxWidth().naviampTextInputFocus(),
                )
                RadioTuningControls(
                    colors = colors,
                    tuning = draftTuning,
                    onTuningChanged = { draftTuning = it },
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    PrimaryButton(
                        label = stringResource(Res.string.common_save),
                        colors = colors,
                        enabled = draftName.isNotBlank(),
                        onClick = {
                            val preset = RadioDjPreset(
                                id = editingPreset?.id ?: radioDjIdFor(draftName, playbackSettings.radioDjs),
                                name = draftName,
                                tuning = draftTuning,
                            ).normalized()
                            val updated = if (editingPreset == null) {
                                playbackSettings.radioDjs + preset
                            } else {
                                playbackSettings.radioDjs.map { if (it.id == preset.id) preset else it }
                            }
                            onPlaybackSettingsChanged(
                                playbackSettings.copy(
                                    radioDjs = updated,
                                    activeRadioDjId = playbackSettings.activeRadioDjId?.takeIf { id ->
                                        updated.any { it.id == id }
                                    },
                                ),
                            )
                            editingId = null
                            onEditorOpenChanged(false)
                        },
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        TextButton(onClick = {
                            editingId = null
                            onEditorOpenChanged(false)
                        }) {
                            Text(stringResource(Res.string.common_cancel), color = colors.secondaryText)
                        }
                        if (editingPreset != null) {
                            TextButton(onClick = {
                                val updated = playbackSettings.radioDjs.filterNot { it.id == editingPreset.id }
                                onPlaybackSettingsChanged(
                                    playbackSettings.copy(
                                        radioDjs = updated,
                                        activeRadioDjId = playbackSettings.activeRadioDjId?.takeIf { it != editingPreset.id },
                                    ),
                                )
                                editingId = null
                                onEditorOpenChanged(false)
                            }) {
                                Text(stringResource(Res.string.common_delete), color = colors.primaryText)
                            }
                        }
                    }
                }
            }
        }
        return
    }

    if (playbackSettings.radioDjs.isEmpty()) {
        Text(stringResource(Res.string.settings_radio_no_djs), color = colors.secondaryText, fontSize = 12.sp)
    } else {
        playbackSettings.radioDjs.forEach { preset ->
            SettingsRow(preset.name, preset.tuning.summaryLabel(), colors) {
                editingId = preset.id
                draftName = preset.name
                draftTuning = preset.tuning
                onEditorOpenChanged(true)
            }
        }
    }
    PrimarySettingsButton(stringResource(Res.string.settings_radio_new_dj), colors, enabled = true) {
        editingId = NewRadioDjId
        draftName = ""
        draftTuning = playbackSettings.radioTuning
        onEditorOpenChanged(true)
    }
}

@Composable
internal fun LyricsSearchOrderSettings(
    colors: NaviampColors,
    order: List<LyricsSourcePreference>,
    onOrderChanged: (List<LyricsSourcePreference>) -> Unit,
) {
    val moveUpLabel = stringResource(Res.string.home_settings_move_up)
    val moveDownLabel = stringResource(Res.string.home_settings_move_down)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        order.forEachIndexed { index, source ->
            var dragY by remember(order, source) { mutableStateOf(0f) }
            val isDragging = dragY != 0f
            val rowShape = RoundedCornerShape(6.dp)
            Row(
                modifier = Modifier
                    .padding(horizontal = SettingsRowHorizontalPadding)
                    .fillMaxWidth()
                    .zIndex(if (isDragging) 1f else 0f)
                    .graphicsLayer {
                        translationY = dragY.coerceIn(-132f, 132f)
                        shadowElevation = if (isDragging) 10f else 0f
                        shape = rowShape
                    }
                    .background(
                        color = if (isDragging) {
                            colors.controlSurface.copy(alpha = 0.72f)
                        } else {
                            colors.background.copy(alpha = 0.12f)
                        },
                        shape = rowShape,
                    )
                    .border(
                        width = 1.dp,
                        color = colors.border.copy(alpha = if (isDragging) 0.78f else 0.18f),
                        shape = rowShape,
                    )
                    // Dragging is pointer-only, so accessibility services read the row as one item and move it one place at a time.
                    .semantics(mergeDescendants = true) {
                        customActions = listOfNotNull(
                            CustomAccessibilityAction(moveUpLabel) { onOrderChanged(order.moveItem(index, index - 1)); true }
                                .takeIf { index > 0 },
                            CustomAccessibilityAction(moveDownLabel) { onOrderChanged(order.moveItem(index, index + 1)); true }
                                .takeIf { index < order.lastIndex },
                        )
                    }
                    .pointerInput(order, source) {
                        detectDragGestures(
                            onDragStart = { dragY = 0f },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                dragY += dragAmount.y
                            },
                            onDragEnd = {
                                val rowStep = 56.dp.toPx()
                                val targetIndex = (index + (dragY / rowStep).roundToInt()).coerceIn(order.indices)
                                if (targetIndex != index) {
                                    onOrderChanged(order.moveItem(index, targetIndex))
                                }
                                dragY = 0f
                            },
                            onDragCancel = { dragY = 0f },
                        )
                    }
                    .padding(vertical = SettingsDetailRowVerticalPadding),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    NaviampTransportIcons.Menu,
                    contentDescription = stringResource(Res.string.settings_lyrics_drag_source),
                    tint = colors.secondaryText,
                    modifier = Modifier.size(18.dp),
                )
                Column(Modifier.weight(1f)) {
                    Text(source.label(), color = colors.primaryText, fontSize = SettingsDetailRowTitleSize)
                    Text(source.subtitle(), color = colors.mutedText, fontSize = SettingsDetailRowSubtitleSize, lineHeight = SettingsDetailRowSubtitleLineHeight)
                }
            }
        }
    }
}

@Composable
internal fun LyricsSourcePreference.label(): String =
    when (this) {
        LyricsSourcePreference.Provider -> stringResource(Res.string.settings_lyrics_source_provider)
        LyricsSourcePreference.Embedded -> stringResource(Res.string.settings_lyrics_source_embedded)
        LyricsSourcePreference.Online,
        LyricsSourcePreference.Download,
        LyricsSourcePreference.WordSynced,
        -> stringResource(Res.string.settings_lyrics_source_online)
    }

@Composable
private fun LyricsSourcePreference.subtitle(): String =
    when (this) {
        LyricsSourcePreference.Provider -> stringResource(Res.string.settings_lyrics_source_provider_subtitle)
        LyricsSourcePreference.Embedded -> stringResource(Res.string.settings_lyrics_source_embedded_subtitle)
        LyricsSourcePreference.Online,
        LyricsSourcePreference.Download,
        LyricsSourcePreference.WordSynced,
        -> stringResource(Res.string.settings_lyrics_source_online_subtitle)
    }

private fun <T> List<T>.moveItem(fromIndex: Int, toIndex: Int): List<T> {
    if (fromIndex == toIndex) return this
    val mutable = toMutableList()
    val item = mutable.removeAt(fromIndex)
    mutable.add(toIndex, item)
    return mutable
}

@Composable
internal fun RadioSettingsSection(
    colors: NaviampColors,
    playbackSettings: PlaybackSettings,
    supportsSonicSimilarity: Boolean,
    similarityTest: NaviampSimilarityTestUi,
    radioDiagnostics: app.naviamp.domain.radio.RadioBuildDiagnostics?,
    onTestSimilarity: (() -> Unit)?,
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
    verticalFocusNavigation: Boolean = false,
    /** Wraps the controls of each setting, for TV focus and row identity. */
    rowModifier: @Composable (NaviampSettingId) -> Modifier = { Modifier },
) {
    Column(rowModifier(NaviampSettingIds.RadioMethod)) {
        RadioSimilarityChoices(colors, playbackSettings, supportsSonicSimilarity, onPlaybackSettingsChanged)
    }
    Column(
        rowModifier(NaviampSettingIds.RadioMinimumTracks)
            .fillMaxWidth().padding(horizontal = SettingsRowHorizontalPadding),
    ) {
        DetentIntSettingsSlider(
            colors = colors,
            title = stringResource(Res.string.settings_related_radio_minimum),
            verticalFocusNavigation = verticalFocusNavigation,
            value = app.naviamp.domain.radio.normalizedRadioMinimumTracks(playbackSettings.radioMinimumTracks),
            detents = app.naviamp.domain.radio.RadioMinimumTrackOptions,
            valueLabel = { stringResource(Res.string.settings_tracks_count, it) },
            onValueChanged = { count ->
                onPlaybackSettingsChanged(playbackSettings.copy(radioMinimumTracks = count))
            },
        )
        Text(stringResource(Res.string.settings_related_radio_minimum_subtitle), color = colors.secondaryText, fontSize = 12.sp)
    }
    run {
        Column(rowModifier(NaviampSettingIds.RadioAutoplay)) {
            SettingsCheckboxRow(
                colors = colors,
                checked = playbackSettings.sonicAutoplayEnabled,
                label = stringResource(Res.string.settings_related_sonic_autoplay),
                subtitle = stringResource(Res.string.settings_related_sonic_autoplay_subtitle),
                onCheckedChange = { enabled ->
                    onPlaybackSettingsChanged(playbackSettings.copy(sonicAutoplayEnabled = enabled))
                },
            )
        }
        Column(
            rowModifier(NaviampSettingIds.RadioAutoplayMinimumTracks)
                .fillMaxWidth().padding(horizontal = SettingsRowHorizontalPadding),
        ) {
            DetentIntSettingsSlider(
                colors = colors,
                title = stringResource(Res.string.settings_related_autoplay_minimum),
                verticalFocusNavigation = verticalFocusNavigation,
                value = app.naviamp.domain.radio.normalizedRadioMinimumTracks(playbackSettings.sonicAutoplayMinimumTracks),
                detents = app.naviamp.domain.radio.RadioMinimumTrackOptions,
                enabled = playbackSettings.sonicAutoplayEnabled,
                valueLabel = { stringResource(Res.string.settings_tracks_count, it) },
                onValueChanged = { count ->
                    onPlaybackSettingsChanged(playbackSettings.copy(sonicAutoplayMinimumTracks = count))
                },
            )
            Text(
                stringResource(Res.string.settings_related_autoplay_minimum_subtitle),
                color = colors.secondaryText,
                fontSize = 12.sp,
            )
        }
    }
    Column(rowModifier(NaviampSettingIds.RadioSimilarityTest)) {
        // A remote keeps its place on the button while the test runs.
        NaviampSimilarityTestContent(
            colors, similarityTest, onTestSimilarity, radioDiagnostics, keepEnabledWhileRunning = verticalFocusNavigation,
        )
    }
}

/** Show the effective method for this server while retaining the portable preference. */
@Composable
internal fun RadioSimilarityChoices(
    colors: NaviampColors,
    settings: PlaybackSettings,
    supportsSonic: Boolean,
    onChanged: (PlaybackSettings) -> Unit,
) {
    Column(Modifier.selectableGroup()) {
        RadioSimilarityMethod.entries.forEach { method ->
            val sonic = method == RadioSimilarityMethod.SonicSimilarity
            val enabled = !sonic || supportsSonic
            val selected = settings.radioSimilarityMethod(supportsSonic) == method
            SelectableSettingsRow(
                colors = colors,
                title = method.settingLabel().resolve(),
                subtitle = listOfNotNull(
                    stringResource(if (sonic) Res.string.settings_related_sonic_similarity_subtitle else Res.string.radio_instant_mix_description),
                    stringResource(Res.string.settings_related_requires_support).takeUnless { enabled },
                ).joinToString("\n"),
                selected = selected,
                enabled = enabled,
                onClick = { onChanged(settings.withRadioSimilarityMethod(method)) },
            )
        }
    }
}

/** Ten band labels share a narrow row, so large text or a wide font shrinks them to fit their slot. */
@Composable
private fun EqualizerAxisLabel(text: String, color: Color, modifier: Modifier) {
    BasicText(
        text,
        style = LocalTextStyle.current.merge(
            TextStyle(color = color, fontSize = 9.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center),
        ),
        maxLines = 1,
        softWrap = false,
        autoSize = TextAutoSize.StepBased(minFontSize = 5.sp, maxFontSize = 9.sp, stepSize = 0.5.sp),
        modifier = modifier,
    )
}

@Composable
internal fun EqualizerCurvePanel(
    colors: NaviampColors,
    equalizer: app.naviamp.domain.playback.EqualizerSettings,
    enabled: Boolean,
    onBandGainChanged: (Int, Float) -> Unit,
) {
    val normalized = equalizer.normalized()
    val currentOnBandGainChanged by rememberUpdatedState(onBandGainChanged)
    fun gainForOffset(y: Float, height: Float): Float {
        val inset = 10f
        val usableHeight = (height - inset * 2f).coerceAtLeast(1f)
        val fraction = ((y - inset) / usableHeight).coerceIn(0f, 1f)
        return (MaxEqualizerGainDb - (fraction * (MaxEqualizerGainDb - MinEqualizerGainDb)))
            .coerceIn(MinEqualizerGainDb, MaxEqualizerGainDb)
    }
    fun bandForOffset(x: Float, width: Float): Int {
        return ((x.coerceIn(0f, width.coerceAtLeast(1f)) / width.coerceAtLeast(1f)) * EqualizerBandFrequencies.size)
            .toInt()
            .coerceIn(EqualizerBandFrequencies.indices)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.controlSurface.copy(alpha = 0.28f), RoundedCornerShape(6.dp))
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(stringResource(Res.string.equalizer_gain_axis), color = colors.secondaryText, fontSize = 11.sp)
        Row(modifier = Modifier.fillMaxWidth()) {
            normalized.bandsDb.forEach { gain ->
                EqualizerAxisLabel(
                    if (gain % 1f == 0f) gain.toInt().toString() else gain.toDouble().oneDecimalLabel(),
                    colors.primaryText,
                    Modifier.weight(1f),
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(150.dp)) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectDragGestures(
                        onDragStart = { offset ->
                            currentOnBandGainChanged(
                                bandForOffset(offset.x, size.width.toFloat()),
                                gainForOffset(offset.y, size.height.toFloat()),
                            )
                        },
                    ) { change, _ ->
                        currentOnBandGainChanged(
                            bandForOffset(change.position.x, size.width.toFloat()),
                            gainForOffset(change.position.y, size.height.toFloat()),
                        )
                    }
                },
        ) {
            val usableWidth = size.width.coerceAtLeast(1f)
            val verticalInset = 10f
            val usableHeight = (size.height - verticalInset * 2f).coerceAtLeast(1f)
            val zeroY = (
                verticalInset +
                    (MaxEqualizerGainDb / (MaxEqualizerGainDb - MinEqualizerGainDb)) * usableHeight
                ).coerceIn(verticalInset, verticalInset + usableHeight)
            drawLine(
                color = colors.secondaryText.copy(alpha = 0.28f),
                start = Offset(0f, zeroY),
                end = Offset(usableWidth, zeroY),
                strokeWidth = 1.5f,
            )
            val points = normalized.bandsDb.mapIndexed { index, gain ->
                val x = usableWidth * ((index + 0.5f) / EqualizerBandFrequencies.size)
                val y = (
                    verticalInset +
                        ((MaxEqualizerGainDb - gain) / (MaxEqualizerGainDb - MinEqualizerGainDb)) * usableHeight
                    ).coerceIn(verticalInset, verticalInset + usableHeight)
                Offset(x, y)
            }
            points.zipWithNext().forEach { (start, end) ->
                drawLine(
                    color = colors.primaryText,
                    start = start,
                    end = end,
                    strokeWidth = 3.2f,
                    cap = StrokeCap.Round,
                )
            }
            points.forEach { point ->
                drawCircle(
                    color = colors.primaryText,
                    radius = 5.5f,
                    center = point,
                )
            }
        }
        // Dragging the curve is the pointer route. Each band is also its own adjustable control for
        // screen readers (the adjust gesture) and the keyboard or D-pad (up and down arrows).
        Row(Modifier.fillMaxSize()) {
            normalized.bandsDb.forEachIndexed { index, gain ->
                EqualizerBandControl(
                    frequency = EqualizerBandFrequencies[index],
                    gain = gain,
                    enabled = enabled,
                    colors = colors,
                    onGainChanged = { currentOnBandGainChanged(index, it) },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
        }
        }
        Row(modifier = Modifier.fillMaxWidth()) {
            EqualizerBandFrequencies.forEach { frequency ->
                EqualizerAxisLabel(
                    if (frequency >= 1000) "${frequency / 1000}k" else frequency.toString(),
                    colors.secondaryText,
                    Modifier.weight(1f),
                )
            }
        }
        Text(stringResource(Res.string.equalizer_frequency_axis), color = colors.secondaryText, fontSize = 11.sp)
    }
}

/** The keyboard step for one equalizer band, and the granularity a screen reader adjusts in. */
internal const val EqualizerBandStepDb = 1f

@Composable
private fun EqualizerBandControl(
    frequency: Int,
    gain: Float,
    enabled: Boolean,
    colors: NaviampColors,
    onGainChanged: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val label = stringResource(Res.string.equalizer_band, frequency.equalizerFrequencyLabel())
    fun change(target: Float): Boolean {
        val next = target.coerceIn(MinEqualizerGainDb, MaxEqualizerGainDb)
        if (next != gain) onGainChanged(next)
        return true
    }
    Box(
        modifier
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { event ->
                if (!enabled || event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionUp -> change(gain + EqualizerBandStepDb)
                    Key.DirectionDown -> change(gain - EqualizerBandStepDb)
                    Key.PageUp -> change(gain + EqualizerBandStepDb * 3)
                    Key.PageDown -> change(gain - EqualizerBandStepDb * 3)
                    Key.MoveHome -> change(MaxEqualizerGainDb)
                    Key.MoveEnd -> change(MinEqualizerGainDb)
                    else -> false
                }
            }
            .focusable(enabled)
            .then(if (focused) Modifier.border(2.dp, colors.primaryText.copy(alpha = 0.7f), RoundedCornerShape(4.dp)) else Modifier)
            .clearAndSetSemantics {
                contentDescription = label
                stateDescription = gain.equalizerGainLabel()
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = gain,
                    range = MinEqualizerGainDb..MaxEqualizerGainDb,
                    steps = ((MaxEqualizerGainDb - MinEqualizerGainDb) / EqualizerBandStepDb).toInt() - 1,
                )
                if (!enabled) {
                    disabled()
                } else {
                    setProgress { target -> target.isFinite() && change(target) }
                }
            },
    )
}

@Composable
private fun EqualizerSettings(
    colors: NaviampColors,
    playbackSettings: PlaybackSettings,
    supportsEqualizer: Boolean,
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
) {
    val equalizer = playbackSettings.equalizer.normalized()
    val activeProfile = equalizer.savedProfiles.firstOrNull { it.id == equalizer.profileId }
    var selectedPage by rememberSaveable { mutableStateOf<EqualizerSettingsPage?>(null) }
    NaviampSystemBackHandler(enabled = selectedPage != null) { selectedPage = null }
    // A list has a title and Back of its own.
    NaviampSettingsStandaloneSubpage(selectedPage != null)
    var profileDialogOpen by remember { mutableStateOf(false) }
    var profileName by remember(equalizer.profileId, activeProfile?.name) {
        mutableStateOf(activeProfile?.name.orEmpty())
    }
    selectedPage?.let { page ->
        SettingsSubsectionHeader(page.title(), null, colors) { selectedPage = null }
        when (page) {
            EqualizerSettingsPage.Preset -> EqualizerPreset.entries.forEach { preset ->
                SelectableSettingsRow(
                    colors = colors,
                    title = preset.settingsLabel(),
                    selected = equalizer.preset == preset,
                    enabled = supportsEqualizer,
                ) {
                    onPlaybackSettingsChanged(playbackSettings.copy(equalizer = equalizer.withPreset(preset)))
                }
            }
            EqualizerSettingsPage.Profile -> {
                if (equalizer.savedProfiles.isEmpty()) {
                    Text(stringResource(Res.string.settings_equalizer_no_profiles), color = colors.secondaryText, fontSize = 12.sp)
                } else {
                    equalizer.savedProfiles.forEach { profile ->
                        SelectableSettingsRow(
                            colors = colors,
                            title = profile.name,
                            selected = activeProfile?.id == profile.id,
                            enabled = supportsEqualizer,
                        ) {
                            onPlaybackSettingsChanged(playbackSettings.copy(equalizer = equalizer.withProfile(profile)))
                        }
                    }
                }
            }
        }
        return
    }

    EqualizerCurvePanel(
        colors = colors,
        equalizer = equalizer,
        enabled = supportsEqualizer,
    ) { index, gain ->
        onPlaybackSettingsChanged(
            playbackSettings.copy(equalizer = equalizer.withBandGain(index, gain)),
        )
    }
    SettingsCheckboxRow(
        colors = colors,
        checked = equalizer.enabled,
        enabled = supportsEqualizer,
        label = stringResource(Res.string.settings_equalizer_enable),
        subtitle = if (supportsEqualizer) null else stringResource(Res.string.settings_equalizer_unavailable_subtitle),
        onCheckedChange = { enabled ->
            onPlaybackSettingsChanged(
                playbackSettings.copy(equalizer = equalizer.copy(enabled = enabled).normalized()),
            )
        },
    )
    if (equalizer.savedProfiles.isNotEmpty()) {
        SettingsRow(
            title = stringResource(Res.string.settings_equalizer_saved_profile_title),
            colors = colors,
            value = activeProfile?.name ?: stringResource(Res.string.common_none),
            enabled = supportsEqualizer,
        ) {
            selectedPage = EqualizerSettingsPage.Profile
        }
    }
    SettingsRow(
        title = stringResource(Res.string.settings_equalizer_preset_title),
        colors = colors,
        value = equalizer.preset.settingsLabel(),
        enabled = supportsEqualizer,
    ) {
        selectedPage = EqualizerSettingsPage.Preset
    }
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(
            enabled = supportsEqualizer,
            onClick = {
                onPlaybackSettingsChanged(playbackSettings.copy(equalizer = equalizer.withPreset(EqualizerPreset.Flat)))
            },
        ) {
            Text(stringResource(Res.string.common_reset), color = if (supportsEqualizer) colors.primaryText else colors.mutedText, fontSize = 12.sp)
        }
        TextButton(
            enabled = supportsEqualizer,
            onClick = {
                profileName = activeProfile?.name.orEmpty()
                profileDialogOpen = true
            },
        ) {
            Text(
                if (activeProfile == null) {
                    stringResource(Res.string.settings_equalizer_save_profile)
                } else {
                    stringResource(Res.string.settings_equalizer_rename_profile)
                },
                color = if (supportsEqualizer) colors.primaryText else colors.mutedText,
                fontSize = 12.sp,
            )
        }
    }
    if (profileDialogOpen) {
        NaviampPopupPresence()
        NaviampAlertDialog(
            onDismissRequest = { profileDialogOpen = false },
            title = {
                Text(
                    if (activeProfile == null) {
                        stringResource(Res.string.settings_equalizer_save_profile_title)
                    } else {
                        stringResource(Res.string.settings_equalizer_rename_profile_title)
                    },
                )
            },
            text = {
                OutlinedTextField(
                    colors = naviampOutlinedTextFieldColors(colors),
                    value = profileName,
                    onValueChange = { profileName = it },
                    singleLine = true,
                    label = { Text(stringResource(Res.string.settings_equalizer_profile_name)) },
                    modifier = Modifier.naviampTextInputFocus(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = profileName.isNotBlank(),
                    onClick = {
                        profileDialogOpen = false
                        onPlaybackSettingsChanged(
                            playbackSettings.copy(equalizer = equalizer.savedAsProfile(profileName)),
                        )
                    },
                ) {
                    Text(stringResource(Res.string.common_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { profileDialogOpen = false }) {
                    Text(stringResource(Res.string.common_cancel))
                }
            },
        )
    }
}

private enum class EqualizerSettingsPage {
    Preset,
    Profile,
}

@Composable
private fun EqualizerSettingsPage.title(): String =
    when (this) {
        EqualizerSettingsPage.Preset -> stringResource(Res.string.settings_equalizer_preset_title)
        EqualizerSettingsPage.Profile -> stringResource(Res.string.settings_equalizer_saved_profile_title)
    }

@Composable
internal fun SettingsCheckboxRow(
    colors: NaviampColors,
    checked: Boolean,
    enabled: Boolean = true,
    label: String,
    subtitle: String? = null,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .padding(horizontal = SettingsRowHorizontalPadding)
            .fillMaxWidth()
            .heightIn(min = NaviampMinimumTouchTarget)
            .naviampToggleRow(checked = checked, enabled = enabled, onCheckedChange = onCheckedChange)
            .padding(vertical = SettingsDetailRowVerticalPadding),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, color = if (enabled) colors.primaryText else colors.mutedText, fontSize = SettingsDetailRowTitleSize)
            subtitle?.takeIf { it.isNotBlank() }?.let {
                Text(it, color = colors.mutedText, fontSize = SettingsDetailRowSubtitleSize, lineHeight = SettingsDetailRowSubtitleLineHeight)
            }
        }
        CompactSettingsSwitch(
            colors = colors,
            checked = checked,
            enabled = enabled,
        )
    }
}

@Composable
internal fun CompactSettingsSwitch(
    colors: NaviampColors,
    checked: Boolean,
    enabled: Boolean,
) {
    val trackColor = when {
        !enabled -> colors.border.copy(alpha = 0.28f)
        checked -> colors.accent
        else -> colors.background.copy(alpha = 0.92f)
    }
    val thumbColor = when {
        !enabled -> colors.mutedText.copy(alpha = 0.62f)
        checked -> colors.primaryText
        else -> colors.secondaryText
    }
    Box(
        modifier = Modifier
            .width(34.dp)
            .height(18.dp)
            .background(trackColor, RoundedCornerShape(999.dp))
            .border(1.dp, colors.border.copy(alpha = if (checked) 0.22f else 0.72f), RoundedCornerShape(999.dp))
            .padding(2.dp),
    ) {
        Box(
            modifier = Modifier
                .size(14.dp)
                .align(if (checked) Alignment.CenterEnd else Alignment.CenterStart)
                .background(thumbColor, RoundedCornerShape(999.dp)),
        )
    }
}

@Composable
fun SettingsSectionTitle(title: String, colors: NaviampColors) {
    Text(title, color = colors.primaryText, fontWeight = FontWeight.SemiBold, fontSize = SettingsSectionTitleSize)
}

@Composable
fun SettingsRow(
    title: String,
    subtitle: String? = null,
    colors: NaviampColors,
    value: String? = null,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .padding(horizontal = SettingsRowHorizontalPadding)
            .fillMaxWidth()
            .heightIn(min = NaviampMinimumTouchTarget)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = SettingsDetailRowVerticalPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) colors.primaryText else colors.mutedText, fontSize = SettingsDetailRowTitleSize)
            subtitle?.takeIf { it.isNotBlank() }?.let {
                Text(it, color = colors.mutedText, fontSize = SettingsDetailRowSubtitleSize, lineHeight = SettingsDetailRowSubtitleLineHeight)
            }
        }
        value?.takeIf { it.isNotBlank() }?.let {
            Text(
                it,
                color = if (enabled) colors.secondaryText else colors.mutedText,
                fontSize = SettingsDetailRowSubtitleSize,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(0.45f, fill = false)
                    .padding(start = 10.dp),
            )
        }
        Icon(
            NaviampIcons.ChevronRight,
            contentDescription = null,
            tint = if (enabled) colors.secondaryText else colors.mutedText,
            modifier = Modifier.size(18.dp),
        )
    }
}

internal val StreamingCodec.label: String
    get() = when (this) {
        StreamingCodec.Mp3 -> "MP3"
        StreamingCodec.Aac -> "AAC"
        StreamingCodec.Opus -> "Opus"
    }

@Composable
private fun RadioTuningSettings.summaryLabel(): String =
    listOf(
        familiarity.settingsLabel(),
        artistSpread.settingsLabel(),
        if (sameDecadeOnly) stringResource(Res.string.settings_radio_same_decade) else stringResource(Res.string.settings_radio_any_decade),
        when (artistRunMode) {
            RadioArtistRunMode.Mixed -> stringResource(Res.string.settings_radio_mixed_artists)
            RadioArtistRunMode.SingleArtist -> stringResource(Res.string.settings_radio_single_artist)
            RadioArtistRunMode.ArtistBlocks -> stringResource(
                Res.string.settings_radio_artist_blocks,
                sameArtistRunLength,
                otherArtistRunLength,
            )
        },
    ).joinToString(" / ")

@Composable
private fun RadioFamiliarity.settingsLabel(): String = when (this) {
    RadioFamiliarity.Balanced -> stringResource(Res.string.mix_bias_balanced)
    RadioFamiliarity.Favorites -> stringResource(Res.string.mix_bias_favorites)
    RadioFamiliarity.DeepCuts -> stringResource(Res.string.settings2_radio_deep_cuts)
}

@Composable
private fun RadioArtistSpread.settingsLabel(): String = when (this) {
    RadioArtistSpread.Narrow -> stringResource(Res.string.settings2_radio_spread_narrow)
    RadioArtistSpread.Balanced -> stringResource(Res.string.mix_bias_balanced)
    RadioArtistSpread.Broad -> stringResource(Res.string.settings2_radio_spread_broad)
}

@Composable
private fun RadioArtistRunMode.settingsLabel(): String = when (this) {
    RadioArtistRunMode.Mixed -> stringResource(Res.string.settings2_radio_run_mixed)
    RadioArtistRunMode.SingleArtist -> stringResource(Res.string.settings2_radio_run_single_artist)
    RadioArtistRunMode.ArtistBlocks -> stringResource(Res.string.settings2_radio_run_artist_blocks)
}

@Composable
private fun EqualizerPreset.settingsLabel(): String = stringResource(when (this) {
    EqualizerPreset.Flat -> Res.string.settings2_eq_flat
    EqualizerPreset.BassBoost -> Res.string.settings2_eq_bass_boost
    EqualizerPreset.TrebleBoost -> Res.string.settings2_eq_treble_boost
    EqualizerPreset.Rock -> Res.string.settings2_eq_rock
    EqualizerPreset.Pop -> Res.string.settings2_eq_pop
    EqualizerPreset.Jazz -> Res.string.settings2_eq_jazz
    EqualizerPreset.Classical -> Res.string.settings2_eq_classical
    EqualizerPreset.DanceElectronic -> Res.string.settings2_eq_dance_electronic
    EqualizerPreset.HipHop -> Res.string.settings2_eq_hip_hop
    EqualizerPreset.Vocal -> Res.string.settings2_eq_vocal
    EqualizerPreset.Acoustic -> Res.string.settings2_eq_acoustic
    EqualizerPreset.Custom -> Res.string.settings2_eq_custom
})

private fun radioDjIdFor(name: String, existing: List<RadioDjPreset>): String {
    val base = name.trim()
        .lowercase()
        .replace(Regex("[^a-z0-9]+"), "-")
        .trim('-')
        .ifBlank { "dj" }
    if (existing.none { it.id == base }) return base
    var index = 2
    while (existing.any { it.id == "$base-$index" }) {
        index += 1
    }
    return "$base-$index"
}

private fun Int.equalizerFrequencyLabel(): String =
    if (this >= 1_000) "${this / 1_000} kHz" else "$this Hz"

private fun Float.equalizerGainLabel(): String =
    if (this == 0f) "0 dB" else "${signedOneDecimalLabel()} dB"

internal fun Float.preampLabel(): String =
    when {
        this == 0f -> "0 dB"
        this % 1f == 0f -> "${toInt().signedLabel()} dB"
        else -> "${signedOneDecimalLabel()} dB"
    }

internal val SettingsRowHorizontalPadding = 14.dp
private val SettingsDetailRowVerticalPadding = 4.dp
internal val SettingsDetailTitleSize = 16.sp
private val SettingsDetailSubtitleSize = 11.sp
internal val SettingsDetailRowTitleSize = 14.sp
private val SettingsDetailRowSubtitleSize = 11.sp
private val SettingsDetailRowSubtitleLineHeight = 13.sp
private val SettingsSectionTitleSize = 13.sp
private const val NewRadioDjId = "__new_radio_dj__"
internal val WaveformBucketCountOptions = listOf(
    MinWaveformBucketCount,
    DefaultWaveformBucketCount,
    250,
    320,
    400,
    MaxWaveformBucketCount,
)
