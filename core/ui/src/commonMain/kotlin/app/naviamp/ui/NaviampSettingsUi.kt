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

import app.naviamp.ui.generated.resources.settings_keep_screen_awake
import app.naviamp.ui.generated.resources.settings_keep_screen_awake_description
import app.naviamp.ui.generated.resources.settings_keep_screen_awake_failed

import app.naviamp.ui.generated.resources.connect_setup_password_required
import app.naviamp.ui.generated.resources.connection_password
import app.naviamp.ui.generated.resources.connect_pairing_code
import app.naviamp.domain.network.NaviampAppVersion
import app.naviamp.domain.network.NaviampAppBuildNumber
import androidx.compose.foundation.background
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.graphics.vector.ImageVector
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
import app.naviamp.domain.playback.ReplayGainMode
import app.naviamp.domain.playback.SleepTimerFadeMinuteOptions
import app.naviamp.domain.playback.AudioOutputDevice
import app.naviamp.domain.radio.MaxArtistRunLength
import app.naviamp.domain.radio.MinArtistRunLength
import app.naviamp.domain.radio.RadioArtistSpread
import app.naviamp.domain.radio.RadioDjPreset
import app.naviamp.domain.radio.RadioFamiliarity
import app.naviamp.domain.radio.RadioArtistRunMode
import app.naviamp.domain.radio.RadioTuningSettings
import app.naviamp.domain.settings.CacheSettings
import app.naviamp.domain.settings.AppBackgroundStyle
import app.naviamp.domain.settings.ApplicationUpdateChannel
import app.naviamp.domain.settings.AuroraTone
import app.naviamp.domain.settings.MaxAlbumBlurRadiusDp
import app.naviamp.domain.settings.MinAlbumBlurRadiusDp
import app.naviamp.domain.settings.ConnectionFormMusicFolder
import app.naviamp.domain.settings.ConnectionFormState
import app.naviamp.domain.provider.ProviderIdNavidrome
import app.naviamp.domain.provider.providerDescriptor
import app.naviamp.domain.settings.DefaultWaveformBucketCount
import app.naviamp.domain.settings.DefaultAudioCacheBytes
import app.naviamp.domain.settings.DefaultDownloadStorageBytes
import app.naviamp.domain.settings.DownloadedTrackPlayback
import app.naviamp.domain.settings.InterfaceLanguage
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
import app.naviamp.domain.settings.LyricsDisplayPreference
import app.naviamp.domain.settings.LyricsSourcePreference
import app.naviamp.domain.settings.LyricsTimingPreference
import app.naviamp.domain.settings.NowPlayingAlbumYearPreference
import app.naviamp.domain.settings.effectiveLyricsTimingPreference
import app.naviamp.domain.settings.effectiveSonicSimilarityEnabled
import app.naviamp.domain.settings.MaxReplayGainPreampDb
import app.naviamp.domain.settings.MaxWaveformBucketCount
import app.naviamp.domain.settings.MinReplayGainPreampDb
import app.naviamp.domain.settings.MinWaveformBucketCount
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.domain.settings.PlaylistEditSwipeActions
import app.naviamp.domain.settings.SampleRateConverter
import app.naviamp.domain.settings.SampleRateMatching
import app.naviamp.domain.settings.AudioOutputDeviceMode
import app.naviamp.domain.settings.AudioOutputDevicePreference
import app.naviamp.domain.settings.PreviousButtonBehavior
import app.naviamp.domain.settings.StreamBitrateKbpsOptions
import app.naviamp.domain.settings.StreamQualityMode
import app.naviamp.domain.settings.StreamQualityPreference
import app.naviamp.domain.settings.StreamingCodec
import app.naviamp.domain.settings.TrackSwipeAction
import app.naviamp.domain.settings.UpNextSelectionBehavior
import app.naviamp.domain.settings.AlbumCollectionLayout
import app.naviamp.domain.settings.AlbumSortOrder
import app.naviamp.domain.settings.normalizedLyricsSearchOrder
import app.naviamp.domain.settings.normalized
import app.naviamp.ui.generated.resources.Res
import app.naviamp.ui.generated.resources.*
import app.naviamp.ui.generated.resources.naviamp
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.StringResource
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

enum class NaviampSettingsCategory(
    val defaultLabel: String,
    val defaultSubtitle: String,
    val icon: ImageVector,
) {
    Source("Source", "Servers and libraries", NaviampIcons.Library),
    Language("Language", "Interface language", NaviampIcons.Globe),
    Experience("Experience", "Appearance and behavior", NaviampIcons.Experience),
    Playback("Playback", "Make your ears happy", NaviampTransportIcons.Play),
    Downloads("Downloads", "Music on the go", NaviampIcons.Downloads),
    AudioCache("Audio Cache", "Prefetch and playback cache", NaviampIcons.Cache),
    Devices("Devices", "Connect and control your devices", NaviampIcons.Player),
    Debugging("Debugging", "Diagnostics and local data", NaviampIcons.Bug),
    About("About", "Version, libraries, changelog", NaviampIcons.AppMark),
}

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
    showQueueBehavior: Boolean = true,
    showDebugLogging: Boolean = true,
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
    categoryRequest: NaviampSettingsCategory? = null,
    onCategoryRequestShown: () -> Unit = {},
) {
    var selectedCategory by rememberSaveable { mutableStateOf<NaviampSettingsCategory?>(null) }
    LaunchedEffect(categoryRequest) {
        if (categoryRequest != null) {
            selectedCategory = categoryRequest
            onCategoryRequestShown()
        }
    }
    // Opening an editor can remount Settings when the split player is hidden.
    // The pending form must select its owning category in that new composition too.
    LaunchedEffect(isConnectionFormOpen) {
        if (isConnectionFormOpen) selectedCategory = NaviampSettingsCategory.Source
    }
    var djEditorOpen by remember { mutableStateOf(false) }
    val contentScrollState = rememberScrollState()
    var contentViewport by remember { mutableStateOf(Rect.Zero) }
    LaunchedEffect(selectedCategory) {
        contentScrollState.scrollTo(0)
        djEditorOpen = false
    }
    NaviampSystemBackHandler(enabled = selectedCategory != null && !djEditorOpen) { selectedCategory = null }
    val languagePack = remember(interfaceSettings.language) {
        naviampLanguagePack(interfaceSettings.language)
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = modifier
            .fillMaxSize()
            .background(colors.background.copy(alpha = 0.82f), RoundedCornerShape(12.dp))
            .padding(vertical = 4.dp),
    ) {
        if (selectedCategory == null) {
            NaviampPageTitle(languagePack.settingsTitle(), colors)
        } else if (!djEditorOpen) {
            SettingsDetailHeader(
                category = selectedCategory!!,
                languagePack = languagePack,
                colors = colors,
                onBack = { selectedCategory = null },
            )
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(
                if (selectedCategory == null) 2.dp else SettingsDetailItemSpacing,
            ),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .onGloballyPositioned { contentViewport = it.boundsInRoot() }
                .verticalScroll(contentScrollState),
        ) {
        selectedCategory?.let { category ->
            when (category) {
                NaviampSettingsCategory.Source -> {
                    NaviampConnectionsSettingsSection(
                        colors = colors,
                        savedConnections = savedConnections,
                        isConnectionFormOpen = isConnectionFormOpen,
                        editingSavedConnection = editingSavedConnection,
                        isConnecting = isConnecting,
                        connectionStatus = connectionStatus,
                        connectionStatusIsError = connectionStatusIsError,
                        connectionErrorOccurrence = connectionErrorOccurrence,
                        settingsSyncStatus = settingsSyncStatus,
                        availableMusicFolders = availableMusicFolders,
                        musicFoldersStatus = musicFoldersStatus,
                        connectionForm = connectionForm,
                        saveWithoutReconnect = saveWithoutReconnect,
                        hasSavedConnection = hasSavedConnection,
                        connectionCapabilities = connectionCapabilities,
                        onNewConnection = onNewConnection,
                        onEditConnection = onEditSavedConnection,
                        onConnectConnection = onConnectSavedConnection,
                        onDeleteConnection = onDeleteSavedConnection,
                        onImportSettingsSyncFile = onImportSettingsSyncFile,
                        onChooseSettingsSyncFolder = onChooseSettingsSyncFolder,
                        onSyncSettingsNow = onSyncSettingsNow,
                        onExportSettingsSyncFolder = onExportSettingsSyncFolder,
                        settingsSyncAutoExportEnabled = settingsSyncAutoExportEnabled,
                        onSettingsSyncAutoExportChanged = onSettingsSyncAutoExportChanged,
                        onConnectionFormChanged = onConnectionFormChanged,
                        onChooseServerCertificate = onChooseServerCertificate,
                        onChooseCompanionServerCertificate = onChooseCompanionServerCertificate,
                        onChooseCompanionClientCertificate = onChooseCompanionClientCertificate,
                        onChooseClientCertificate = onChooseClientCertificate,
                        onConnect = onConnect,
                        onCancelConnectionForm = onCancelConnectionForm,
                    )
                }
                NaviampSettingsCategory.Language -> NaviampLanguageSettingsSection(
                    colors = colors,
                    interfaceSettings = interfaceSettings,
                    languagePack = languagePack,
                    onInterfaceSettingsChanged = onInterfaceSettingsChanged,
                )
                NaviampSettingsCategory.Experience -> NaviampExperienceSettingsSection(
                    colors = colors,
                    scrollState = contentScrollState,
                    viewportBounds = contentViewport,
                    installedVersion = about.version,
                    interfaceSettings = interfaceSettings,
                    playbackSettings = playbackSettings,
                    cacheSettings = cacheSettings,
                    showQueueBehavior = showQueueBehavior,
                    showLrclibLyrics = true,
                    showSoftwareVolumePreference = showSoftwareVolumePreference,
                    supportsResumeOnOutputReconnect = supportsResumeOnOutputReconnect,
                    showTooltipPreference = showTooltipPreference,
                    desktopShortcutPlatform = desktopShortcutPlatform,
                    globalShortcutStatuses = globalShortcutStatuses,
                    supportsSonicSimilarity = supportsSonicSimilarity,
                    similarityTest = similarityTest,
                    radioDiagnostics = radioDiagnostics,
                    onTestSimilarity = onTestSimilarity,
                    onInterfaceSettingsChanged = onInterfaceSettingsChanged,
                    onPlaybackSettingsChanged = onPlaybackSettingsChanged,
                    onCacheSettingsChanged = onCacheSettingsChanged,
                )
                NaviampSettingsCategory.Playback -> NaviampPlaybackSettingsSection(
                    colors = colors,
                    playbackSettings = playbackSettings,
                    djEditorOpen = djEditorOpen,
                    onDjEditorOpenChanged = { djEditorOpen = it },
                    supportsReplayGain = supportsReplayGain,
                    supportsGapless = supportsGapless,
                    supportsCrossfade = supportsCrossfade,
                    supportsStereoDownmix = supportsStereoDownmix,
                    supportsEqualizer = supportsEqualizer,
                    supportsAudioOutputDeviceSelection = supportsAudioOutputDeviceSelection,
                    audioOutputDevices = audioOutputDevices,
                    supportsSonicSimilarity = supportsSonicSimilarity,
                    showReplayGain = true,
                    showCrossfade = true,
                    showMobileNetworkQuality = showMobileNetworkQuality,
                    showLrclibLyrics = true,
                    downloadBytes = downloadBytes,
                    onPlaybackSettingsChanged = onPlaybackSettingsChanged,
                    onPlaybackSettingsChangedAndRedownload = onPlaybackSettingsChangedAndRedownload,
                )
                NaviampSettingsCategory.Downloads -> NaviampDownloadsSettingsSection(
                    colors = colors,
                    playbackSettings = playbackSettings,
                    cacheSettings = cacheSettings,
                    diagnostics = downloadsDiagnostics,
                    showMobileNetworkQuality = showMobileNetworkQuality,
                    downloadBytes = downloadBytes,
                    onPlaybackSettingsChanged = onPlaybackSettingsChanged,
                    onPlaybackSettingsChangedAndRedownload = onPlaybackSettingsChangedAndRedownload,
                    onCacheSettingsChanged = onCacheSettingsChanged,
                    locations = downloadLocations,
                    selectedLocationId = selectedDownloadLocationId,
                    onLocationChanged = onDownloadLocationChanged,
                )
                NaviampSettingsCategory.AudioCache -> NaviampAudioCacheSettingsSection(
                    colors = colors,
                    cacheSettings = cacheSettings,
                    diagnostics = audioCacheDiagnostics,
                    onCacheSettingsChanged = onCacheSettingsChanged,
                    locations = audioCacheLocations,
                    selectedLocationId = selectedAudioCacheLocationId,
                    onLocationChanged = onAudioCacheLocationChanged,
                )
                NaviampSettingsCategory.Devices -> NaviampConnectSettingsSection(
                    colors = colors,
                    connect = connect,
                    actions = connectActions,
                )
                NaviampSettingsCategory.Debugging -> {
                    if (showDebugLogging) {
                        NaviampDebugPlaybackSettingsSection(
                            colors = colors,
                            playbackSettings = playbackSettings,
                            onPlaybackSettingsChanged = onPlaybackSettingsChanged,
                        )
                        NaviampDebugLoggingHint(colors)
                    }
                    if (onOpenDebugReport != null && onClearDebugLog != null) {
                        NaviampDebugLogSettingsSection(colors, debugLog, onOpenDebugReport, onClearDebugLog)
                    }
                    NaviampDiagnosticsSettingsSection(
                        colors = colors,
                        title = stringResource(Res.string.settings_debugging_title),
                        diagnostics = diagnostics,
                        emptyText = stringResource(Res.string.settings_debugging_empty),
                    )
                    onOpenStatsForNerds?.let { openStats ->
                        PrimaryButton(stringResource(Res.string.settings2_open_stats_for_nerds), colors, enabled = true, onClick = openStats)
                    }
                    SharedLocalDataActions(
                        colors = colors,
                        onClearCache = onClearCache,
                        onClearLibrary = onClearLibrary,
                        onRefreshLibrary = onRefreshLibrary,
                        onResetDatabase = onResetDatabase,
                    )
                }
                NaviampSettingsCategory.About -> NaviampAboutSettingsSection(
                    colors = colors,
                    about = about,
                )
            }
        } ?: run {
            val currentConnection = savedConnections.firstOrNull { it.current }
            NaviampSettingsCategory.entries.filter { category ->
                category != NaviampSettingsCategory.Devices ||
                    (connect.available && connectActions != null)
            }.forEach { category ->
                SettingsCategoryRow(
                    category = category,
                    languagePack = languagePack,
                    colors = colors,
                    enabled = true,
                    subtitle = when (category) {
                        NaviampSettingsCategory.Source -> currentConnection?.displayName ?: connectionStatus?.let { localizedConnectionStatus(it) } ?: languagePack.categorySubtitle(category)
                        NaviampSettingsCategory.Language -> languagePack.languageTitle(interfaceSettings.language)
                        else -> languagePack.categorySubtitle(category)
                    },
                    onClick = { selectedCategory = category },
                )
            }
        }
        }
    }
}

@Composable
internal fun NaviampConnectSettingsSection(
    colors: NaviampColors,
    connect: NaviampConnectSettingsUi,
    actions: NaviampConnectSettingsActions?,
) {
    if (!connect.available || actions == null) {
        SettingsPlaceholderSection(colors, stringResource(Res.string.settings_devices_title),
            stringResource(Res.string.tv_naviamp_connect_is_unavailable_on_this_device))
        return
    }
    NaviampConnectDevicesPresenceWatch(actions)
    // Only one panel is open at a time; each panel's composition owns its offer or discovery.
    var openPanel by rememberSaveable { mutableStateOf<String?>(null) }
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsRowHorizontalPadding),
    ) {
        var localDeviceName by remember(connect.localDeviceName) { mutableStateOf(connect.localDeviceName) }
        SettingsSectionTitle(stringResource(Res.string.connect_this_device), colors)
        OutlinedTextField(
            colors = naviampOutlinedTextFieldColors(colors),
            value = localDeviceName,
            onValueChange = { if (it.length <= 64) localDeviceName = it },
            singleLine = true,
            label = { Text(stringResource(Res.string.connect_device_name)) },
            modifier = Modifier.fillMaxWidth(),
        )
        PrimaryButton(
            stringResource(Res.string.connect_save_device_name),
            colors,
            enabled = localDeviceName.trim().isNotEmpty() && localDeviceName.trim() != connect.localDeviceName,
            onClick = { actions.onLocalDeviceNameChanged(localDeviceName) },
        )
        if (openPanel == null) {
            connect.recovery?.let { recovery ->
                NaviampConnectRecoveryPanel(recovery, colors, actions.onRetryConnection,
                    actions.onOpenPermissionSettings, television = false)
            } ?: connect.displayStatus()?.let { Text(it, color = colors.secondaryText, fontSize = 12.sp) }
        }
        if (connect.canAdvertise) {
            PrimaryButton(stringResource(Res.string.connect_let_another_device_connect), colors,
                onClick = { openPanel = if (openPanel == ShowCodePanel) null else ShowCodePanel })
            if (openPanel == ShowCodePanel) NaviampConnectShowCodePanel(connect, colors, actions)
        }
        if (connect.canDiscover) {
            PrimaryButton(stringResource(Res.string.connect_a_device), colors,
                onClick = { openPanel = if (openPanel == EnterCodePanel) null else EnterCodePanel })
            if (openPanel == EnterCodePanel) NaviampConnectEnterCodePanel(connect, colors, actions)
        }
        connect.connectedTargetName?.let { targetName ->
            PrimaryButton(stringResource(Res.string.tv_stop_controlling_named, targetName), colors,
                onClick = actions.onStopControlling)
        }
        if (connect.trustedDevices.isNotEmpty()) {
            SettingsSectionTitle(stringResource(Res.string.connect_your_devices), colors)
            connect.trustedDevices.forEach { device -> NaviampConnectTrustedDeviceRow(device, colors, actions) }
        }
    }
}

private const val ShowCodePanel = "show-code"
private const val EnterCodePanel = "enter-code"

/** The Devices section watches its trusted devices' presence while it is on screen. */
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
private fun NaviampConnectTrustedDeviceRow(
    device: NaviampConnectTrustedDeviceUi,
    colors: NaviampColors,
    actions: NaviampConnectSettingsActions,
) {
    var expanded by rememberSaveable(device.deviceId) { mutableStateOf(false) }
    var alias by remember(device.deviceId, device.localAlias) { mutableStateOf(device.localAlias.orEmpty()) }
    var address by rememberSaveable(device.deviceId) { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth()) {
                Text(device.displayName, color = colors.primaryText, fontWeight = FontWeight.Bold)
                Text(stringResource(if (device.playbackTarget) Res.string.connect_device_plays_music
                    else Res.string.connect_device_remote), color = colors.secondaryText, fontSize = 12.sp)
                device.presenceText()?.let { presence ->
                    Text(presence, color = colors.secondaryText, fontSize = 12.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("connect-presence-${device.deviceId}"))
                }
            }
        }
        if (!expanded) return@Column
        if (device.reconnectAvailable && device.playbackTarget) {
            PrimaryButton(stringResource(Res.string.common_connect), colors,
                onClick = { actions.onTrustedDeviceSelected(device) },
                modifier = Modifier.fillMaxWidth().testTag("connect-trusted-${device.deviceId}"))
            // A one-time copy of accounts and settings, in either direction (#714).
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                PrimaryButton(stringResource(Res.string.connect_send_my_accounts), colors,
                    onClick = { actions.onSendAccountsToDevice(device) },
                    modifier = Modifier.weight(1f).testTag("connect-send-accounts-${device.deviceId}"))
                PrimaryButton(stringResource(Res.string.connect_get_accounts), colors,
                    onClick = { actions.onGetAccountsFromDevice(device) },
                    modifier = Modifier.weight(1f).testTag("connect-get-accounts-${device.deviceId}"))
            }
        }
        OutlinedTextField(
            colors = naviampOutlinedTextFieldColors(colors),
            value = alias,
            onValueChange = { if (it.length <= 64) alias = it },
            singleLine = true,
            label = { Text(stringResource(Res.string.connect_device_rename_label)) },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            PrimaryButton(stringResource(Res.string.common_save), colors,
                enabled = alias.trim() != device.localAlias.orEmpty(),
                onClick = { actions.onTrustedDeviceAliasChanged(device.deviceId, alias) },
                modifier = Modifier.weight(1f))
            PrimaryButton(stringResource(Res.string.connect_forget), colors,
                onClick = { actions.onForgetTrustedDevice(device.deviceId) },
                modifier = Modifier.weight(1f))
        }
        if (device.reconnectAvailable) {
            OutlinedTextField(
                colors = naviampOutlinedTextFieldColors(colors),
                value = address,
                onValueChange = { address = it },
                singleLine = true,
                label = { Text(stringResource(Res.string.connect_address_label)) },
                modifier = Modifier.fillMaxWidth(),
            )
            PrimaryButton(stringResource(Res.string.connect_connect_at_address), colors,
                enabled = address.isNotBlank(),
                onClick = { actions.onManualTrustedEndpointSelected(device, address) })
        }
    }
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

@Composable
fun NaviampExperienceSettingsSection(
    colors: NaviampColors,
    scrollState: ScrollState? = null,
    viewportBounds: Rect = Rect.Zero,
    installedVersion: String,
    interfaceSettings: InterfaceSettings,
    playbackSettings: PlaybackSettings,
    cacheSettings: CacheSettings,
    showQueueBehavior: Boolean,
    showLrclibLyrics: Boolean,
    showSoftwareVolumePreference: Boolean,
    supportsResumeOnOutputReconnect: Boolean = false,
    showTooltipPreference: Boolean = false,
    desktopShortcutPlatform: DesktopShortcutPlatform? = null,
    globalShortcutStatuses: Map<GlobalShortcutAction, GlobalShortcutRegistrationUi> = emptyMap(),
    supportsSonicSimilarity: Boolean,
    similarityTest: NaviampSimilarityTestUi = NaviampSimilarityTestUi(),
    radioDiagnostics: app.naviamp.domain.radio.RadioBuildDiagnostics? = null,
    onTestSimilarity: (() -> Unit)? = null,
    onInterfaceSettingsChanged: (InterfaceSettings) -> Unit,
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
    onCacheSettingsChanged: (CacheSettings) -> Unit,
) {
    var selectedSection by rememberSaveable { mutableStateOf<ExperienceSettingsPage?>(null) }
    NaviampSystemBackHandler(enabled = selectedSection != null) { selectedSection = null }

    selectedSection?.let { section ->
        SettingsSubsectionHeader(section.title(), section.subtitle(), colors) { selectedSection = null }
        when (section) {
            ExperienceSettingsPage.Player -> PlayerExperienceSettings(
                colors = colors,
                interfaceSettings = interfaceSettings,
                playbackSettings = playbackSettings,
                cacheSettings = cacheSettings,
                showSoftwareVolumePreference = showSoftwareVolumePreference,
                supportsResumeOnOutputReconnect = supportsResumeOnOutputReconnect,
                onInterfaceSettingsChanged = onInterfaceSettingsChanged,
                onPlaybackSettingsChanged = onPlaybackSettingsChanged,
                onCacheSettingsChanged = onCacheSettingsChanged,
            )
            ExperienceSettingsPage.Radio -> RadioSettingsSection(
                colors = colors,
                playbackSettings = playbackSettings,
                supportsSonicSimilarity = supportsSonicSimilarity,
                similarityTest = similarityTest,
                radioDiagnostics = radioDiagnostics,
                onTestSimilarity = onTestSimilarity,
                onPlaybackSettingsChanged = onPlaybackSettingsChanged,
            )
            ExperienceSettingsPage.Lyrics -> LyricsSettings(
                colors = colors,
                playbackSettings = playbackSettings,
                showLrclibLyrics = showLrclibLyrics,
                onPlaybackSettingsChanged = onPlaybackSettingsChanged,
            )
            ExperienceSettingsPage.SwipeActions -> SwipeActionSettings(
                colors = colors,
                interfaceSettings = interfaceSettings,
                onInterfaceSettingsChanged = onInterfaceSettingsChanged,
            )
            ExperienceSettingsPage.Albums -> AlbumExperienceSettings(
                colors = colors,
                interfaceSettings = interfaceSettings,
                onInterfaceSettingsChanged = onInterfaceSettingsChanged,
            )
            ExperienceSettingsPage.ArtistDetails -> ArtistExperienceSettings(
                colors = colors,
                interfaceSettings = interfaceSettings,
                onInterfaceSettingsChanged = onInterfaceSettingsChanged,
            )
            ExperienceSettingsPage.HomeScreen -> HomeScreenExperienceSettings(
                colors = colors,
                scrollState = scrollState,
                viewportBounds = viewportBounds,
                interfaceSettings = interfaceSettings,
                onInterfaceSettingsChanged = onInterfaceSettingsChanged,
            )
            ExperienceSettingsPage.AppBackground -> AppBackgroundSettings(
                colors = colors,
                interfaceSettings = interfaceSettings,
                onInterfaceSettingsChanged = onInterfaceSettingsChanged,
            )
            ExperienceSettingsPage.Font -> FontSettings(
                colors = colors,
                interfaceSettings = interfaceSettings,
                onInterfaceSettingsChanged = onInterfaceSettingsChanged,
            )
            ExperienceSettingsPage.KeyboardShortcuts -> desktopShortcutPlatform?.let { platform ->
                GlobalKeyboardShortcutsSettingsPage(
                    colors = colors,
                    interfaceSettings = interfaceSettings,
                    platform = platform,
                    statuses = globalShortcutStatuses,
                    onInterfaceSettingsChanged = onInterfaceSettingsChanged,
                )
            }
            ExperienceSettingsPage.Updates -> UpdateNotificationSettings(
                colors = colors,
                installedVersion = installedVersion,
                interfaceSettings = interfaceSettings,
                onInterfaceSettingsChanged = onInterfaceSettingsChanged,
            )
        }
    } ?: run {
        if (showQueueBehavior) {
            SettingsRow(
                title = ExperienceSettingsPage.Player.title(),
                subtitle = ExperienceSettingsPage.Player.subtitle(),
                colors = colors,
            ) {
                selectedSection = ExperienceSettingsPage.Player
            }
        }
        if (showLrclibLyrics) {
            SettingsRow(
                colors = colors,
                title = stringResource(Res.string.settings_lyrics_title),
                subtitle = stringResource(Res.string.settings_lyrics_subtitle),
                value = playbackSettings.lyricsSummary(),
            ) {
                selectedSection = ExperienceSettingsPage.Lyrics
            }
        }
        run {
            SettingsRow(
                title = ExperienceSettingsPage.Radio.title(),
                subtitle = ExperienceSettingsPage.Radio.subtitle(),
                colors = colors,
                value = playbackSettings.radioSummary(),
            ) {
                selectedSection = ExperienceSettingsPage.Radio
            }
        }
        SettingsRow(
            title = ExperienceSettingsPage.AppBackground.title(),
            subtitle = ExperienceSettingsPage.AppBackground.subtitle(),
            colors = colors,
            value = televisionBackgroundLabel(interfaceSettings.appBackgroundStyle),
        ) {
            selectedSection = ExperienceSettingsPage.AppBackground
        }
        SettingsRow(
            title = ExperienceSettingsPage.Font.title(),
            subtitle = ExperienceSettingsPage.Font.subtitle(),
            colors = colors,
            value = interfaceSettings.fontSummary(),
        ) {
            selectedSection = ExperienceSettingsPage.Font
        }
        SettingsRow(
            title = ExperienceSettingsPage.Albums.title(),
            subtitle = ExperienceSettingsPage.Albums.subtitle(),
            colors = colors,
            value = interfaceSettings.albumCollectionLayout.settingsLabel(),
        ) {
            selectedSection = ExperienceSettingsPage.Albums
        }
        SettingsRow(
            title = ExperienceSettingsPage.HomeScreen.title(),
            subtitle = ExperienceSettingsPage.HomeScreen.subtitle(),
            colors = colors,
            value = stringResource(Res.string.settings2_home_sections_count, HomeScreenSectionOptions.size),
        ) {
            selectedSection = ExperienceSettingsPage.HomeScreen
        }
        SettingsRow(
            title = ExperienceSettingsPage.ArtistDetails.title(),
            subtitle = ExperienceSettingsPage.ArtistDetails.subtitle(),
            colors = colors,
        ) {
            selectedSection = ExperienceSettingsPage.ArtistDetails
        }
        if (desktopShortcutPlatform != null) {
            SettingsRow(
                title = ExperienceSettingsPage.KeyboardShortcuts.title(),
                subtitle = ExperienceSettingsPage.KeyboardShortcuts.subtitle(),
                colors = colors,
                value = if (interfaceSettings.globalKeyboardShortcuts.enabled) stringResource(Res.string.tv_on) else stringResource(Res.string.common_off),
            ) {
                selectedSection = ExperienceSettingsPage.KeyboardShortcuts
            }
        }
        SettingsCheckboxRow(
            colors = colors,
            checked = interfaceSettings.showAlbumInformation,
            label = stringResource(Res.string.settings_show_album_information),
            subtitle = stringResource(Res.string.settings_show_album_information_subtitle),
            onCheckedChange = { enabled ->
                onInterfaceSettingsChanged(interfaceSettings.copy(showAlbumInformation = enabled).normalized())
            },
        )
        SettingsRow(
            title = ExperienceSettingsPage.SwipeActions.title(),
            subtitle = ExperienceSettingsPage.SwipeActions.subtitle(),
            colors = colors,
        ) {
            selectedSection = ExperienceSettingsPage.SwipeActions
        }
        SettingsCheckboxRow(
            colors = colors,
            checked = interfaceSettings.startPlayingOnLaunch,
            label = stringResource(Res.string.settings_start_playing_on_launch),
            subtitle = stringResource(Res.string.settings_start_playing_on_launch_subtitle),
            onCheckedChange = { enabled ->
                onInterfaceSettingsChanged(interfaceSettings.copy(startPlayingOnLaunch = enabled))
            },
        )
        val screenAwake = LocalNaviampScreenAwakeUi.current
        if (screenAwake.available) {
            SettingsCheckboxRow(
                colors = colors,
                checked = interfaceSettings.keepScreenAwake,
                label = stringResource(Res.string.settings_keep_screen_awake),
                subtitle = stringResource(if (screenAwake.failed) Res.string.settings_keep_screen_awake_failed
                    else Res.string.settings_keep_screen_awake_description),
                onCheckedChange = { onInterfaceSettingsChanged(interfaceSettings.copy(keepScreenAwake = it)) },
            )
        }
        if (showTooltipPreference) {
            SettingsCheckboxRow(
                colors = colors,
                checked = interfaceSettings.showDesktopTooltips,
                label = stringResource(Res.string.settings2_show_hover_tooltips),
                subtitle = stringResource(Res.string.settings2_show_hover_tooltips_subtitle),
                onCheckedChange = { enabled ->
                    onInterfaceSettingsChanged(interfaceSettings.copy(showDesktopTooltips = enabled).normalized())
                },
            )
        }
        val updateChannel = interfaceSettings.applicationUpdateChannel
            ?: defaultApplicationUpdateChannel(installedVersion)
        SettingsRow(
            title = ExperienceSettingsPage.Updates.title(),
            subtitle = ExperienceSettingsPage.Updates.subtitle(),
            colors = colors,
            value = if (interfaceSettings.checkForUpdates) updateChannel.settingsLabel() else stringResource(Res.string.common_off),
        ) {
            selectedSection = ExperienceSettingsPage.Updates
        }
    }
}

@Composable
private fun ArtistExperienceSettings(
    colors: NaviampColors,
    interfaceSettings: InterfaceSettings,
    onInterfaceSettingsChanged: (InterfaceSettings) -> Unit,
) {
    SettingsCheckboxRow(
        colors = colors,
        checked = interfaceSettings.showArtistInformation,
        label = stringResource(Res.string.settings_show_artist_information),
        subtitle = stringResource(Res.string.settings_show_artist_information_subtitle),
        onCheckedChange = { enabled ->
            onInterfaceSettingsChanged(interfaceSettings.copy(showArtistInformation = enabled).normalized())
        },
    )
    SettingsCheckboxRow(
        colors = colors,
        checked = interfaceSettings.showArtistTopTracks,
        label = stringResource(Res.string.settings_show_artist_top_tracks),
        subtitle = stringResource(Res.string.settings_show_artist_top_tracks_subtitle),
        onCheckedChange = { enabled ->
            onInterfaceSettingsChanged(interfaceSettings.copy(showArtistTopTracks = enabled).normalized())
        },
    )
    Column(Modifier.fillMaxWidth().padding(horizontal = SettingsRowHorizontalPadding).testTag("artist_top_tracks_limit")) {
        DetentIntSettingsSlider(
            colors = colors,
            title = stringResource(Res.string.settings_artist_top_tracks_limit),
            value = interfaceSettings.normalized().artistTopTracksLimit,
            detents = app.naviamp.domain.settings.ArtistTopTracksLimits,
            enabled = interfaceSettings.showArtistTopTracks,
            valueLabel = { stringResource(Res.string.settings_artist_top_tracks_count, it) },
            onValueChanged = { limit ->
                onInterfaceSettingsChanged(interfaceSettings.copy(artistTopTracksLimit = limit).normalized())
            },
        )
        Text(stringResource(Res.string.settings_artist_top_tracks_limit_subtitle), color = colors.secondaryText, fontSize = 12.sp)
    }
    SettingsCheckboxRow(
        colors = colors,
        checked = interfaceSettings.showArtistPlaylists,
        label = stringResource(Res.string.settings_show_artist_playlists),
        subtitle = stringResource(Res.string.settings_show_artist_playlists_subtitle),
        onCheckedChange = { enabled ->
            onInterfaceSettingsChanged(interfaceSettings.copy(showArtistPlaylists = enabled).normalized())
        },
    )
    ArtistSectionLayoutChoices(
        colors = colors,
        title = stringResource(Res.string.settings_artist_playlist_layout),
        layout = interfaceSettings.artistPlaylistLayout,
        enabled = interfaceSettings.showArtistPlaylists,
        modifier = Modifier.testTag("artist_playlist_layout"),
        onChanged = { onInterfaceSettingsChanged(interfaceSettings.copy(artistPlaylistLayout = it).normalized()) },
    )
    ArtistSectionLayoutChoices(
        colors = colors,
        title = stringResource(Res.string.settings_artist_appearance_album_layout),
        layout = interfaceSettings.artistAppearanceAlbumLayout,
        modifier = Modifier.testTag("artist_appearance_album_layout"),
        onChanged = { onInterfaceSettingsChanged(interfaceSettings.copy(artistAppearanceAlbumLayout = it).normalized()) },
    )
    ArtistPageStyleSettings(colors, interfaceSettings, onInterfaceSettingsChanged)
}

@Composable
private fun ArtistPageStyleSettings(
    colors: NaviampColors,
    interfaceSettings: InterfaceSettings,
    onInterfaceSettingsChanged: (InterfaceSettings) -> Unit,
) {
    val artistPage = interfaceSettings.artistPage
    fun update(value: app.naviamp.domain.settings.ArtistPageDisplaySettings) =
        onInterfaceSettingsChanged(interfaceSettings.copy(artistPage = value).normalized())
    Column(Modifier.fillMaxWidth().testTag("artist_page_style")) {
        Text(stringResource(Res.string.settings_artist_page_style), color = colors.primaryText, fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = SettingsRowHorizontalPadding, end = SettingsRowHorizontalPadding, top = 8.dp))
        Text(stringResource(Res.string.settings_artist_page_style_subtitle), color = colors.mutedText,
            fontSize = SettingsDetailRowSubtitleSize, lineHeight = SettingsDetailRowSubtitleLineHeight,
            modifier = Modifier.padding(horizontal = SettingsRowHorizontalPadding, vertical = 4.dp))
        app.naviamp.domain.settings.ArtistPageStyle.entries.forEach { style ->
            SelectableSettingsRow(colors = colors,
                title = stringResource(when (style) {
                    app.naviamp.domain.settings.ArtistPageStyle.Standard -> Res.string.settings_artist_page_style_standard
                    app.naviamp.domain.settings.ArtistPageStyle.Immersive -> Res.string.settings_artist_page_style_immersive
                }),
                selected = style == artistPage.style,
                onClick = { update(artistPage.copy(style = style)) })
        }
    }
    SettingsCheckboxRow(
        colors = colors,
        checked = artistPage.showArtistLogos,
        enabled = artistPage.style == app.naviamp.domain.settings.ArtistPageStyle.Immersive,
        label = stringResource(Res.string.settings_show_artist_logos),
        onCheckedChange = { enabled -> update(artistPage.copy(showArtistLogos = enabled)) },
    )
    val immersive = artistPage.style == app.naviamp.domain.settings.ArtistPageStyle.Immersive
    NaviampTextField(
        value = artistPage.fanartTvPersonalKey,
        onValueChange = { key -> update(artistPage.copy(fanartTvPersonalKey = key)) },
        label = stringResource(Res.string.settings_fanart_tv_personal_key),
        colors = colors,
        enabled = immersive,
        isPassword = true,
        modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsRowHorizontalPadding, vertical = 4.dp)
            .testTag("fanart_tv_personal_key"),
    )
    Text(stringResource(Res.string.settings_fanart_tv_personal_key_subtitle), color = colors.mutedText,
        fontSize = SettingsDetailRowSubtitleSize, lineHeight = SettingsDetailRowSubtitleLineHeight,
        modifier = Modifier.padding(start = SettingsRowHorizontalPadding, end = SettingsRowHorizontalPadding))
    FanartTvCredit(
        colors = colors,
        modifier = Modifier.padding(start = SettingsRowHorizontalPadding, end = SettingsRowHorizontalPadding, bottom = 8.dp),
    )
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
private fun ArtistSectionLayoutChoices(
    colors: NaviampColors,
    title: String,
    layout: AlbumCollectionLayout,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onChanged: (AlbumCollectionLayout) -> Unit,
) {
    Column(modifier.fillMaxWidth()) {
        Text(title, color = colors.primaryText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = SettingsRowHorizontalPadding, vertical = 8.dp))
        AlbumCollectionLayout.entries.forEach { option ->
            SelectableSettingsRow(colors = colors,
                title = stringResource(if (option == AlbumCollectionLayout.List) Res.string.settings_media_layout_list else Res.string.settings_media_layout_grid),
                selected = option == layout, enabled = enabled,
                onClick = { onChanged(option) })
        }
    }
}

private enum class ExperienceSettingsPage {
    Player,
    Radio,
    Lyrics,
    Font,
    AppBackground,
    Albums,
    ArtistDetails,
    HomeScreen,
    KeyboardShortcuts,
    SwipeActions,
    Updates,
}

@Composable
private fun ExperienceSettingsPage.title(): String =
    when (this) {
        ExperienceSettingsPage.Player -> stringResource(Res.string.settings_experience_player_title)
        ExperienceSettingsPage.Radio -> stringResource(Res.string.settings_experience_related_tracks_title)
        ExperienceSettingsPage.Lyrics -> stringResource(Res.string.settings_lyrics_title)
        ExperienceSettingsPage.Font -> stringResource(Res.string.settings_font_title)
        ExperienceSettingsPage.AppBackground -> stringResource(Res.string.settings2_app_background_title)
        ExperienceSettingsPage.Albums -> stringResource(Res.string.library_view_albums)
        ExperienceSettingsPage.ArtistDetails -> stringResource(Res.string.settings_experience_artist_details_title)
        ExperienceSettingsPage.HomeScreen -> stringResource(Res.string.settings2_home_screen_title)
        ExperienceSettingsPage.KeyboardShortcuts -> stringResource(Res.string.settings2_keyboard_shortcuts_title)
        ExperienceSettingsPage.SwipeActions -> stringResource(Res.string.settings2_swipe_actions_title)
        ExperienceSettingsPage.Updates -> stringResource(Res.string.settings2_update_notifications_title)
    }

@Composable
private fun ExperienceSettingsPage.subtitle(): String =
    when (this) {
        ExperienceSettingsPage.Player -> stringResource(Res.string.settings_experience_player_subtitle)
        ExperienceSettingsPage.Radio -> stringResource(Res.string.settings_experience_related_tracks_subtitle)
        ExperienceSettingsPage.Lyrics -> stringResource(Res.string.settings_lyrics_subtitle)
        ExperienceSettingsPage.Font -> stringResource(Res.string.settings_font_subtitle)
        ExperienceSettingsPage.AppBackground -> stringResource(Res.string.settings2_app_background_subtitle)
        ExperienceSettingsPage.Albums -> stringResource(Res.string.settings2_albums_subtitle)
        ExperienceSettingsPage.ArtistDetails -> stringResource(Res.string.settings_experience_artist_details_subtitle)
        ExperienceSettingsPage.HomeScreen -> stringResource(Res.string.settings2_home_screen_subtitle)
        ExperienceSettingsPage.KeyboardShortcuts -> stringResource(Res.string.settings2_keyboard_shortcuts_subtitle)
        ExperienceSettingsPage.SwipeActions -> stringResource(Res.string.settings2_swipe_actions_subtitle)
        ExperienceSettingsPage.Updates -> stringResource(Res.string.settings2_update_notifications_subtitle)
    }

@Composable
private fun ApplicationUpdateChannel.settingsLabel(): String = when (this) {
    ApplicationUpdateChannel.Stable -> stringResource(Res.string.settings2_update_channel_stable)
    ApplicationUpdateChannel.Beta -> stringResource(Res.string.settings2_update_channel_beta)
}

@Composable
private fun UpdateNotificationSettings(
    colors: NaviampColors,
    installedVersion: String,
    interfaceSettings: InterfaceSettings,
    onInterfaceSettingsChanged: (InterfaceSettings) -> Unit,
) {
    SettingsCheckboxRow(
        colors = colors,
        checked = interfaceSettings.checkForUpdates,
        label = stringResource(Res.string.settings2_notify_updates),
        subtitle = stringResource(Res.string.settings2_notify_updates_subtitle),
        onCheckedChange = { enabled ->
            onInterfaceSettingsChanged(interfaceSettings.copy(checkForUpdates = enabled))
        },
    )
    if (interfaceSettings.checkForUpdates) {
        val selectedChannel = interfaceSettings.applicationUpdateChannel
            ?: defaultApplicationUpdateChannel(installedVersion)
        Text(
            stringResource(Res.string.settings2_release_channel),
            color = colors.primaryText,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(
                start = SettingsRowHorizontalPadding,
                end = SettingsRowHorizontalPadding,
                top = 12.dp,
                bottom = 4.dp,
            ),
        )
        SelectableSettingsRow(
            colors = colors,
            title = ApplicationUpdateChannel.Stable.settingsLabel(),
            subtitle = stringResource(Res.string.settings2_update_channel_stable_subtitle),
            selected = selectedChannel == ApplicationUpdateChannel.Stable,
        ) {
            onInterfaceSettingsChanged(
                interfaceSettings.copy(applicationUpdateChannel = ApplicationUpdateChannel.Stable),
            )
        }
        SelectableSettingsRow(
            colors = colors,
            title = ApplicationUpdateChannel.Beta.settingsLabel(),
            subtitle = stringResource(Res.string.settings2_update_channel_beta_subtitle),
            selected = selectedChannel == ApplicationUpdateChannel.Beta,
        ) {
            onInterfaceSettingsChanged(
                interfaceSettings.copy(applicationUpdateChannel = ApplicationUpdateChannel.Beta),
            )
        }
    }
}

@Composable
private fun AppBackgroundSettings(
    colors: NaviampColors,
    interfaceSettings: InterfaceSettings,
    onInterfaceSettingsChanged: (InterfaceSettings) -> Unit,
) {
    AppBackgroundStyle.entries.forEach { style ->
        SelectableSettingsRow(
            title = televisionBackgroundLabel(style),
            subtitle = when (style) {
                AppBackgroundStyle.Aurora -> stringResource(Res.string.settings2_background_aurora_subtitle)
                AppBackgroundStyle.AlbumBlur -> stringResource(Res.string.settings2_background_album_blur_subtitle)
                AppBackgroundStyle.SingleColor -> stringResource(Res.string.settings2_background_single_color_subtitle)
            },
            selected = interfaceSettings.appBackgroundStyle == style,
            colors = colors,
        ) {
            onInterfaceSettingsChanged(interfaceSettings.copy(appBackgroundStyle = style).normalized())
        }
    }

    if (interfaceSettings.appBackgroundStyle == AppBackgroundStyle.AlbumBlur) {
        CompactBackgroundSlider(
            label = stringResource(Res.string.tv_blur_amount),
            value = interfaceSettings.albumBlurRadiusDp.toFloat(),
            valueRange = MinAlbumBlurRadiusDp.toFloat()..MaxAlbumBlurRadiusDp.toFloat(),
            valueText = "${interfaceSettings.albumBlurRadiusDp}dp",
            colors = colors,
            onValueChange = { radius ->
                onInterfaceSettingsChanged(
                    interfaceSettings.copy(albumBlurRadiusDp = radius.toInt()).normalized(),
                )
            },
        )
    }

    if (interfaceSettings.appBackgroundStyle == AppBackgroundStyle.Aurora) {
        CompactBackgroundSlider(
            label = stringResource(Res.string.aurora_color_steps),
            value = interfaceSettings.auroraColorSteps.toFloat(), valueRange = 2f..5f,
            valueText = stringResource(Res.string.aurora_color_count, interfaceSettings.auroraColorSteps),
            colors = colors, steps = 2,
            onValueChange = { onInterfaceSettingsChanged(interfaceSettings.copy(auroraColorSteps = it.roundToInt()).normalized()) },
        )
        CompactBackgroundSlider(
            label = stringResource(Res.string.aurora_gradient_angle),
            value = interfaceSettings.auroraAngleDegrees.toFloat(), valueRange = 0f..180f,
            valueText = stringResource(Res.string.aurora_angle_value, interfaceSettings.auroraAngleDegrees),
            colors = colors,
            onValueChange = { onInterfaceSettingsChanged(interfaceSettings.copy(auroraAngleDegrees = it.roundToInt()).normalized()) },
        )
        SettingsSectionTitle(stringResource(Res.string.aurora_tone), colors)
        AuroraTone.entries.forEach { tone ->
            SelectableSettingsRow(
                title = stringResource(when (tone) {
                    AuroraTone.Light -> Res.string.aurora_tone_light
                    AuroraTone.Dark -> Res.string.aurora_tone_balanced
                    AuroraTone.DeepDark -> Res.string.aurora_tone_dark
                }),
                subtitle = when (tone) {
                    AuroraTone.Dark -> stringResource(Res.string.aurora_tone_balanced_description)
                    AuroraTone.Light -> stringResource(Res.string.aurora_tone_light_description)
                    AuroraTone.DeepDark -> stringResource(Res.string.aurora_tone_dark_description)
                },
                selected = interfaceSettings.auroraTone == tone,
                colors = colors,
            ) {
                onInterfaceSettingsChanged(interfaceSettings.copy(auroraTone = tone).normalized())
            }
        }
    }

    if (interfaceSettings.appBackgroundStyle == AppBackgroundStyle.SingleColor) {
        var colorDraft by remember(interfaceSettings.singleColorHex) {
            mutableStateOf(interfaceSettings.singleColorHex)
        }
        val previewColor = naviampColorFromHex(colorDraft)
            ?: naviampColorFromHex(interfaceSettings.singleColorHex)
            ?: colors.background
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = SettingsRowHorizontalPadding, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(44.dp)
                    .background(previewColor, RoundedCornerShape(8.dp))
                    .border(1.dp, colors.border, RoundedCornerShape(8.dp)),
            )
            OutlinedTextField(
                colors = naviampOutlinedTextFieldColors(colors),
                value = colorDraft,
                onValueChange = { input ->
                    colorDraft = input.take(7).uppercase()
                    if (naviampColorFromHex(colorDraft) != null) {
                        onInterfaceSettingsChanged(
                            interfaceSettings.copy(singleColorHex = colorDraft).normalized(),
                        )
                    }
                },
                singleLine = true,
                label = { Text(stringResource(Res.string.settings2_color_hex)) },
                supportingText = { Text(stringResource(Res.string.settings2_color_hex_hint)) },
                modifier = Modifier.weight(1f).naviampTextInputFocus(),
            )
        }
        val selectedColor = naviampColorFromHex(interfaceSettings.singleColorHex) ?: colors.background
        val hsv = naviampColorToHsv(selectedColor)
        CompactBackgroundSlider(
            label = stringResource(Res.string.tv_hue),
            value = hsv[0] * 360f,
            valueRange = 0f..360f,
            valueText = "${(hsv[0] * 360f).toInt()}°",
            colors = colors,
            onValueChange = { hue ->
                onInterfaceSettingsChanged(
                    interfaceSettings.copy(
                        singleColorHex = naviampColorToHex(
                            naviampColorFromHsv(hue / 360f, hsv[1], hsv[2]),
                        ),
                    ).normalized(),
                )
            },
        )
        CompactBackgroundSlider(
            label = stringResource(Res.string.tv_saturation),
            value = hsv[1] * 100f,
            valueRange = 0f..100f,
            valueText = "${(hsv[1] * 100f).toInt()}%",
            colors = colors,
            onValueChange = { saturation ->
                onInterfaceSettingsChanged(
                    interfaceSettings.copy(
                        singleColorHex = naviampColorToHex(
                            naviampColorFromHsv(hsv[0], saturation / 100f, hsv[2]),
                        ),
                    ).normalized(),
                )
            },
        )
        CompactBackgroundSlider(
            label = stringResource(Res.string.tv_brightness),
            value = hsv[2] * 100f,
            valueRange = 8f..70f,
            valueText = "${(hsv[2] * 100f).toInt()}%",
            colors = colors,
            onValueChange = { brightness ->
                onInterfaceSettingsChanged(
                    interfaceSettings.copy(
                        singleColorHex = naviampColorToHex(
                            naviampColorFromHsv(hsv[0], hsv[1], brightness / 100f),
                        ),
                    ).normalized(),
                )
            },
        )
    }
}

@Composable
private fun CompactBackgroundSlider(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    valueText: String,
    colors: NaviampColors,
    onValueChange: (Float) -> Unit,
    steps: Int = 0,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = SettingsRowHorizontalPadding, vertical = 3.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = colors.primaryText, fontSize = SettingsDetailRowTitleSize)
            Text(valueText, color = colors.secondaryText, fontSize = SettingsDetailRowSubtitleSize)
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            modifier = Modifier
                .fillMaxWidth()
                .height(26.dp)
                .graphicsLayer(scaleY = 0.72f),
        )
    }
}

@Composable
private fun AlbumExperienceSettings(
    colors: NaviampColors,
    interfaceSettings: InterfaceSettings,
    onInterfaceSettingsChanged: (InterfaceSettings) -> Unit,
) {
    var selectedPage by rememberSaveable { mutableStateOf<AlbumExperiencePage?>(null) }

    selectedPage?.let { page ->
        SettingsSubsectionHeader(page.title(), page.subtitle(), colors) { selectedPage = null }
        when (page) {
            AlbumExperiencePage.Presentation -> AlbumCollectionLayout.entries.forEach { layout ->
                SelectableSettingsRow(
                    title = layout.settingsLabel(),
                    subtitle = when (layout) {
                        AlbumCollectionLayout.List -> stringResource(Res.string.settings2_album_layout_list_subtitle)
                        AlbumCollectionLayout.Grid -> stringResource(Res.string.settings2_album_layout_grid_subtitle)
                    },
                    selected = interfaceSettings.albumCollectionLayout == layout,
                    colors = colors,
                ) {
                    onInterfaceSettingsChanged(interfaceSettings.copy(albumCollectionLayout = layout))
                }
            }
            AlbumExperiencePage.Sorting -> AlbumSortOrder.entries.forEach { order ->
                SelectableSettingsRow(
                    title = order.settingsLabel(),
                    subtitle = when (order) {
                        AlbumSortOrder.ReleaseYearAscending -> stringResource(Res.string.settings2_album_sort_oldest_subtitle)
                        AlbumSortOrder.ReleaseYearDescending -> stringResource(Res.string.settings2_album_sort_newest_subtitle)
                        AlbumSortOrder.Title -> stringResource(Res.string.settings2_album_sort_title_subtitle)
                    },
                    selected = interfaceSettings.albumSortOrder == order,
                    colors = colors,
                ) {
                    onInterfaceSettingsChanged(interfaceSettings.copy(albumSortOrder = order))
                }
            }
        }
    } ?: run {
        SquareAlbumArtworkSetting(colors, interfaceSettings, onInterfaceSettingsChanged)
        SettingsRow(
            title = AlbumExperiencePage.Presentation.title(),
            subtitle = AlbumExperiencePage.Presentation.subtitle(),
            colors = colors,
            value = interfaceSettings.albumCollectionLayout.settingsLabel(),
        ) {
            selectedPage = AlbumExperiencePage.Presentation
        }
        SettingsRow(
            title = AlbumExperiencePage.Sorting.title(),
            subtitle = AlbumExperiencePage.Sorting.subtitle(),
            colors = colors,
            value = interfaceSettings.albumSortOrder.settingsLabel(),
        ) {
            selectedPage = AlbumExperiencePage.Sorting
        }
        SettingsCheckboxRow(
            colors = colors,
            checked = interfaceSettings.groupAlbumsByReleaseType,
            label = stringResource(Res.string.settings2_separate_release_types),
            subtitle = stringResource(Res.string.settings2_separate_release_types_subtitle),
            onCheckedChange = { enabled ->
                onInterfaceSettingsChanged(interfaceSettings.copy(groupAlbumsByReleaseType = enabled))
            },
        )
    }
}


@Composable
internal fun SquareAlbumArtworkSetting(
    colors: NaviampColors,
    settings: InterfaceSettings,
    onChanged: (InterfaceSettings) -> Unit,
) {
    SettingsCheckboxRow(
        colors = colors,
        checked = settings.squareAlbumArtwork,
        label = stringResource(Res.string.settings_square_album_artwork),
        subtitle = stringResource(Res.string.settings_square_album_artwork_description),
        onCheckedChange = { onChanged(settings.copy(squareAlbumArtwork = it)) },
    )
}

private enum class AlbumExperiencePage {
    Presentation,
    Sorting,
}

@Composable
private fun AlbumExperiencePage.title(): String = when (this) {
    AlbumExperiencePage.Presentation -> stringResource(Res.string.settings2_album_presentation_title)
    AlbumExperiencePage.Sorting -> stringResource(Res.string.favorite_artists_sort_title)
}

@Composable
private fun AlbumExperiencePage.subtitle(): String = when (this) {
    AlbumExperiencePage.Presentation -> stringResource(Res.string.settings2_album_presentation_subtitle)
    AlbumExperiencePage.Sorting -> stringResource(Res.string.settings2_album_sorting_subtitle)
}

@Composable
private fun AlbumCollectionLayout.settingsLabel(): String = when (this) {
    AlbumCollectionLayout.List -> stringResource(Res.string.settings_media_layout_list)
    AlbumCollectionLayout.Grid -> stringResource(Res.string.settings_media_layout_grid)
}

@Composable
private fun AlbumSortOrder.settingsLabel(): String = when (this) {
    AlbumSortOrder.ReleaseYearAscending -> stringResource(Res.string.settings2_album_sort_oldest)
    AlbumSortOrder.ReleaseYearDescending -> stringResource(Res.string.settings2_album_sort_newest)
    AlbumSortOrder.Title -> stringResource(Res.string.tv_album_sort_title)
}

@Composable
internal fun HomeScreenExperienceSettings(
    colors: NaviampColors,
    interfaceSettings: InterfaceSettings,
    scrollState: ScrollState? = null,
    viewportBounds: Rect = Rect.Zero,
    onInterfaceSettingsChanged: (InterfaceSettings) -> Unit,
) {
    var selectedSectionId by rememberSaveable { mutableStateOf<String?>(null) }
    NaviampSystemBackHandler(enabled = selectedSectionId != null) { selectedSectionId = null }

    val orderedSections = interfaceSettings
        .resolvedHomeSectionOrder(HomeScreenSectionOptions.map { it.id })
        .mapNotNull { id -> HomeScreenSectionOptions.firstOrNull { it.id == id } }
        .map { section -> section.copy(title = section.titleResource?.let { stringResource(it) } ?: section.title) }
    if (orderedSections.none { it.id == selectedSectionId }) {
        HomeSectionOrderSettings(
            colors = colors,
            scrollState = scrollState,
            viewportBounds = viewportBounds,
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
        subtitle = if (selectedSection.id == HomeSectionIds.Aurral) stringResource(Res.string.home_settings_visible)
            else stringResource(Res.string.settings2_home_section_subtitle),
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
            subtitle = when (layout) {
                HomeSectionLayout.List -> stringResource(Res.string.settings2_home_layout_list_subtitle)
                HomeSectionLayout.Grid -> stringResource(Res.string.settings2_home_layout_grid_subtitle)
                HomeSectionLayout.Carousel -> stringResource(Res.string.settings2_home_layout_carousel_subtitle)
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
            subtitle = when (layout) {
                HomeSectionPageLayout.List -> stringResource(Res.string.settings2_home_layout_list_subtitle)
                HomeSectionPageLayout.Grid -> stringResource(Res.string.settings2_page_layout_grid_subtitle)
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

private enum class SwipeActionSlot(val title: StringResource, val subtitle: StringResource) {
    LibraryRight(Res.string.settings2_swipe_library_right, Res.string.settings2_swipe_library_subtitle),
    LibraryLeft(Res.string.settings2_swipe_library_left, Res.string.settings2_swipe_library_subtitle),
    QueueRight(Res.string.settings2_swipe_queue_right, Res.string.settings2_swipe_queue_subtitle),
    QueueLeft(Res.string.settings2_swipe_queue_left, Res.string.settings2_swipe_queue_subtitle),
    RelatedRight(Res.string.settings2_swipe_related_right, Res.string.settings2_swipe_related_subtitle),
    RelatedLeft(Res.string.settings2_swipe_related_left, Res.string.settings2_swipe_related_subtitle),
    PlaylistEditRight(Res.string.settings2_swipe_playlist_edit_right, Res.string.settings2_swipe_playlist_edit_subtitle),
    PlaylistEditLeft(Res.string.settings2_swipe_playlist_edit_left, Res.string.settings2_swipe_playlist_edit_subtitle),
    DownloadsRight(Res.string.settings2_swipe_downloads_right, Res.string.settings2_swipe_downloads_subtitle),
    DownloadsLeft(Res.string.settings2_swipe_downloads_left, Res.string.settings2_swipe_downloads_subtitle),
}

@Composable
private fun SwipeActionSettings(
    colors: NaviampColors,
    interfaceSettings: InterfaceSettings,
    onInterfaceSettingsChanged: (InterfaceSettings) -> Unit,
) {
    var selectedSlot by remember { mutableStateOf<SwipeActionSlot?>(null) }
    val settings = interfaceSettings.trackSwipes

    selectedSlot?.let { slot ->
        SettingsSubsectionHeader(stringResource(slot.title), stringResource(slot.subtitle), colors) { selectedSlot = null }
        swipeActionChoices(slot).forEach { action ->
            SelectableSettingsRow(
                colors = colors,
                title = action.label(),
                subtitle = action.subtitle(),
                selected = settings.action(slot) == action,
            ) {
                onInterfaceSettingsChanged(
                    interfaceSettings.copy(trackSwipes = settings.withAction(slot, action)).normalized(),
                )
            }
        }
        return
    }

    SwipeActionSlot.entries.forEach { slot ->
        SettingsRow(
            title = stringResource(slot.title),
            subtitle = stringResource(slot.subtitle),
            colors = colors,
            value = settings.action(slot).label(),
        ) {
            selectedSlot = slot
        }
    }
}

private fun app.naviamp.domain.settings.TrackSwipeSettings.action(slot: SwipeActionSlot): TrackSwipeAction = when (slot) {
    SwipeActionSlot.LibraryRight -> libraryRight
    SwipeActionSlot.LibraryLeft -> libraryLeft
    SwipeActionSlot.QueueRight -> queueRight
    SwipeActionSlot.QueueLeft -> queueLeft
    SwipeActionSlot.RelatedRight -> relatedRight
    SwipeActionSlot.RelatedLeft -> relatedLeft
    SwipeActionSlot.PlaylistEditRight -> playlistEditRight
    SwipeActionSlot.PlaylistEditLeft -> playlistEditLeft
    SwipeActionSlot.DownloadsRight -> downloadsRight
    SwipeActionSlot.DownloadsLeft -> downloadsLeft
}

private fun app.naviamp.domain.settings.TrackSwipeSettings.withAction(
    slot: SwipeActionSlot,
    action: TrackSwipeAction,
): app.naviamp.domain.settings.TrackSwipeSettings = when (slot) {
    SwipeActionSlot.LibraryRight -> copy(libraryRight = action)
    SwipeActionSlot.LibraryLeft -> copy(libraryLeft = action)
    SwipeActionSlot.QueueRight -> copy(queueRight = action)
    SwipeActionSlot.QueueLeft -> copy(queueLeft = action)
    SwipeActionSlot.RelatedRight -> copy(relatedRight = action)
    SwipeActionSlot.RelatedLeft -> copy(relatedLeft = action)
    SwipeActionSlot.PlaylistEditRight -> copy(playlistEditRight = action)
    SwipeActionSlot.PlaylistEditLeft -> copy(playlistEditLeft = action)
    SwipeActionSlot.DownloadsRight -> copy(downloadsRight = action)
    SwipeActionSlot.DownloadsLeft -> copy(downloadsLeft = action)
}

private fun swipeActionChoices(slot: SwipeActionSlot): List<TrackSwipeAction> = when (slot) {
    SwipeActionSlot.PlaylistEditRight,
    SwipeActionSlot.PlaylistEditLeft,
    -> PlaylistEditSwipeActions
    SwipeActionSlot.QueueRight,
    SwipeActionSlot.QueueLeft,
    -> listOf(
        TrackSwipeAction.None,
        TrackSwipeAction.PlayNext,
        TrackSwipeAction.AddToPlaylist,
        TrackSwipeAction.Download,
        TrackSwipeAction.StartRadio,
        TrackSwipeAction.ToggleFavorite,
        TrackSwipeAction.GoToAlbum,
        TrackSwipeAction.GoToArtist,
        TrackSwipeAction.Remove,
    )
    SwipeActionSlot.DownloadsRight,
    SwipeActionSlot.DownloadsLeft,
    -> listOf(
        TrackSwipeAction.None,
        TrackSwipeAction.Play,
        TrackSwipeAction.AddToPlaylist,
        TrackSwipeAction.Remove,
    )
    else -> listOf(
        TrackSwipeAction.None,
        TrackSwipeAction.PlayNext,
        TrackSwipeAction.AddToQueue,
        TrackSwipeAction.AddToPlaylist,
        TrackSwipeAction.Download,
        TrackSwipeAction.StartRadio,
        TrackSwipeAction.ToggleFavorite,
        TrackSwipeAction.GoToAlbum,
        TrackSwipeAction.GoToArtist,
    )
}

@Composable
private fun TrackSwipeAction.label(): String = stringResource(when (this) {
    TrackSwipeAction.None -> Res.string.settings2_swipe_no_action
    TrackSwipeAction.Play -> Res.string.transport_play
    TrackSwipeAction.PlayNext -> Res.string.tv_play_next
    TrackSwipeAction.AddToQueue -> Res.string.mix_add_to_queue
    TrackSwipeAction.AddToPlaylist -> Res.string.action_add_to_playlist
    TrackSwipeAction.Download -> Res.string.settings2_swipe_download
    TrackSwipeAction.StartRadio -> Res.string.tv_start_radio
    TrackSwipeAction.ToggleFavorite -> Res.string.settings2_swipe_toggle_favorite
    TrackSwipeAction.GoToAlbum -> Res.string.playlist_item_go_album
    TrackSwipeAction.GoToArtist -> Res.string.playlist_item_go_artist
    TrackSwipeAction.Remove -> Res.string.mix_remove
    TrackSwipeAction.MoveUp -> Res.string.home_settings_move_up
    TrackSwipeAction.MoveDown -> Res.string.home_settings_move_down
    TrackSwipeAction.MoveToTop -> Res.string.playlist_item_move_top
    TrackSwipeAction.MoveToBottom -> Res.string.playlist_item_move_bottom
})

@Composable
private fun TrackSwipeAction.subtitle(): String = stringResource(when (this) {
    TrackSwipeAction.None -> Res.string.settings2_swipe_none_subtitle
    TrackSwipeAction.Play -> Res.string.settings2_swipe_play_subtitle
    TrackSwipeAction.PlayNext -> Res.string.settings2_swipe_play_next_subtitle
    TrackSwipeAction.AddToQueue -> Res.string.settings2_swipe_add_to_queue_subtitle
    TrackSwipeAction.AddToPlaylist -> Res.string.settings2_swipe_add_to_playlist_subtitle
    TrackSwipeAction.Download -> Res.string.settings2_swipe_download_subtitle
    TrackSwipeAction.StartRadio -> Res.string.settings2_swipe_start_radio_subtitle
    TrackSwipeAction.ToggleFavorite -> Res.string.settings2_swipe_toggle_favorite_subtitle
    TrackSwipeAction.GoToAlbum -> Res.string.settings2_swipe_go_to_album_subtitle
    TrackSwipeAction.GoToArtist -> Res.string.settings2_swipe_go_to_artist_subtitle
    TrackSwipeAction.Remove -> Res.string.settings2_swipe_remove_subtitle
    TrackSwipeAction.MoveUp -> Res.string.settings2_swipe_move_up_subtitle
    TrackSwipeAction.MoveDown -> Res.string.settings2_swipe_move_down_subtitle
    TrackSwipeAction.MoveToTop -> Res.string.settings2_swipe_move_to_top_subtitle
    TrackSwipeAction.MoveToBottom -> Res.string.settings2_swipe_move_to_bottom_subtitle
})

@Composable
private fun NowPlayingDisplaySettings(
    colors: NaviampColors,
    interfaceSettings: InterfaceSettings,
    showSoftwareVolumePreference: Boolean,
    onAlbumYearPreferenceClick: () -> Unit,
    onInterfaceSettingsChanged: (InterfaceSettings) -> Unit,
) {
    val settings = interfaceSettings.normalized().nowPlaying
    fun update(transform: (app.naviamp.domain.settings.NowPlayingDisplaySettings) -> app.naviamp.domain.settings.NowPlayingDisplaySettings) {
        onInterfaceSettingsChanged(interfaceSettings.copy(nowPlaying = transform(settings)).normalized())
    }

    SquareAlbumArtworkSetting(colors, interfaceSettings, onInterfaceSettingsChanged)
    SettingsCheckboxRow(
        colors = colors,
        checked = settings.fillArtworkArea,
        label = stringResource(Res.string.settings_fill_now_playing_artwork),
        subtitle = stringResource(Res.string.settings_fill_now_playing_artwork_description),
        onCheckedChange = { enabled -> update { it.copy(fillArtworkArea = enabled) } },
    )
    SettingsCheckboxRow(
        colors = colors,
        checked = settings.showAlbumYear,
        label = stringResource(Res.string.settings_now_playing_show_album_year),
        onCheckedChange = { enabled -> update { it.copy(showAlbumYear = enabled) } },
    )
    SettingsRow(
        title = stringResource(Res.string.settings_now_playing_year_title),
        subtitle = stringResource(Res.string.settings_now_playing_year_subtitle),
        colors = colors,
        value = settings.albumYearPreference.label(),
        enabled = settings.showAlbumYear,
        onClick = onAlbumYearPreferenceClick,
    )
    SettingsCheckboxRow(
        colors = colors,
        checked = settings.showTrackCover,
        label = stringResource(Res.string.settings_now_playing_show_track_cover),
        subtitle = stringResource(Res.string.settings_now_playing_show_track_cover_subtitle),
        onCheckedChange = { enabled -> update { it.copy(showTrackCover = enabled) } },
    )
    SettingsCheckboxRow(
        colors = colors,
        checked = settings.showAudioInfo,
        label = stringResource(Res.string.settings_now_playing_show_audio_info),
        onCheckedChange = { enabled -> update { it.copy(showAudioInfo = enabled) } },
    )
    SettingsCheckboxRow(
        colors = colors,
        checked = settings.showPlaybackSource,
        label = stringResource(Res.string.settings_now_playing_show_playback_source),
        subtitle = stringResource(Res.string.settings_now_playing_show_playback_source_subtitle),
        onCheckedChange = { enabled -> update { it.copy(showPlaybackSource = enabled) } },
    )
    if (showSoftwareVolumePreference) {
        SettingsCheckboxRow(
            colors = colors,
            checked = settings.showVolumeBar,
            label = stringResource(Res.string.settings_now_playing_show_volume_bar),
            onCheckedChange = { enabled -> update { it.copy(showVolumeBar = enabled) } },
        )
    }
    CompactBackgroundSlider(
        label = stringResource(Res.string.settings_now_playing_split_background_opacity),
        value = settings.splitPaneBackgroundOpacityPercent.toFloat(),
        valueRange = 0f..100f,
        valueText = stringResource(
            Res.string.settings_now_playing_split_background_opacity_value,
            settings.splitPaneBackgroundOpacityPercent,
        ),
        colors = colors,
        onValueChange = { opacity ->
            update { it.copy(splitPaneBackgroundOpacityPercent = opacity.roundToInt()) }
        },
    )

    SettingsCheckboxRow(
        colors = colors,
        checked = settings.scrollTrackTitle,
        label = stringResource(Res.string.settings_now_playing_scroll_track),
        onCheckedChange = { enabled -> update { it.copy(scrollTrackTitle = enabled) } },
    )
    SettingsCheckboxRow(
        colors = colors,
        checked = settings.scrollArtistName,
        label = stringResource(Res.string.settings_now_playing_scroll_artist),
        onCheckedChange = { enabled -> update { it.copy(scrollArtistName = enabled) } },
    )
    SettingsCheckboxRow(
        colors = colors,
        checked = settings.scrollAlbumName,
        label = stringResource(Res.string.settings_now_playing_scroll_album),
        onCheckedChange = { enabled -> update { it.copy(scrollAlbumName = enabled) } },
    )
}

@Composable
private fun PlaybackSettings.lyricsSummary(): String =
    listOfNotNull(
        effectiveLyricsTimingPreference().label(),
        stringResource(
            Res.string.settings_lyrics_summary_display,
            lyricsDisplayPreference.label(),
        ).takeIf { lyricsDisplayPreference != LyricsDisplayPreference.MatchDownload },
        stringResource(Res.string.settings_lyrics_summary_download).takeIf { lrclibLyricsEnabled },
    ).takeIf { it.isNotEmpty() }?.joinToString(", ") ?: stringResource(Res.string.common_off)

@Composable
private fun PlaybackSettings.radioSummary(): String =
    listOfNotNull(
        stringResource(if (effectiveSonicSimilarityEnabled()) Res.string.settings_related_sonic_similarity else Res.string.radio_instant_mix),
        stringResource(Res.string.settings_related_sonic_autoplay).takeIf { sonicAutoplayEnabled },
    ).joinToString(", ")

@Composable
private fun SettingsDetailHeader(
    category: NaviampSettingsCategory,
    languagePack: NaviampLanguagePack,
    colors: NaviampColors,
    onBack: () -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(34.dp)) {
            Icon(NaviampIcons.Back, contentDescription = stringResource(Res.string.common_back), tint = colors.primaryText)
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(languagePack.categoryLabel(category), color = colors.primaryText, fontSize = SettingsCategoryTitleSize, fontWeight = FontWeight.Bold)
            Text(
                languagePack.categorySubtitle(category),
                color = colors.secondaryText, fontSize = SettingsDetailSubtitleSize,
            )
        }
    }
}

@Composable
internal fun SettingsCategoryRow(
    category: NaviampSettingsCategory,
    languagePack: NaviampLanguagePack,
    colors: NaviampColors,
    enabled: Boolean,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            // A minimum, not a fixed height: larger text sizes need a taller row to show the subtitle.
            .heightIn(min = 54.dp)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = category.icon,
            contentDescription = null,
            tint = if (enabled) colors.secondaryText else colors.mutedText,
            modifier = Modifier.size(20.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(
                languagePack.categoryLabel(category),
                color = if (enabled) colors.primaryText else colors.mutedText,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(subtitle, color = colors.secondaryText, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(NaviampIcons.ChevronRight, contentDescription = null, tint = colors.secondaryText, modifier = Modifier.size(18.dp))
    }
}

@Composable
fun NaviampLanguageSettingsSection(
    colors: NaviampColors,
    interfaceSettings: InterfaceSettings,
    languagePack: NaviampLanguagePack,
    onInterfaceSettingsChanged: (InterfaceSettings) -> Unit,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsRowHorizontalPadding),
    ) {
        InterfaceLanguage.entries.forEach { language ->
            SelectableTextOption(
                title = languagePack.languageTitle(language),
                subtitle = languagePack.languageSubtitle(language),
                selected = interfaceSettings.language == language,
                colors = colors,
                enabled = true,
                selectedLabel = languagePack.selectedLabel(),
            ) {
                onInterfaceSettingsChanged(interfaceSettings.copy(language = language).normalized())
            }
        }
    }
}

@Composable
fun NaviampAboutSettingsSection(
    colors: NaviampColors,
    about: NaviampAboutUi,
) {
    var page by remember { mutableStateOf<AboutSettingsPage?>(null) }
    NaviampSystemBackHandler(enabled = page != null) { page = null }

    page?.let { selected ->
        SettingsSubsectionHeader(selected.title(), selected.subtitle(), colors) { page = null }
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsRowHorizontalPadding),
        ) {
            when (selected) {
                AboutSettingsPage.Thanks -> {
                    SettingsSectionTitle(stringResource(Res.string.settings_about_libraries_title), colors)
                    about.libraries.forEach { library ->
                        Text(library, color = colors.secondaryText, fontSize = SettingsDetailRowSubtitleSize)
                    }
                    SettingsSectionTitle(stringResource(Res.string.settings_about_fonts_title), colors)
                    Text("Nunito Sans", color = colors.secondaryText, fontSize = SettingsDetailRowSubtitleSize)
                    Text("Inter", color = colors.secondaryText, fontSize = SettingsDetailRowSubtitleSize)
                    SettingsSectionTitle(stringResource(Res.string.settings_about_audio_title), colors)
                    Text("BASS audio library", color = colors.secondaryText, fontSize = SettingsDetailRowSubtitleSize)
                    SettingsSectionTitle(stringResource(Res.string.settings_about_artwork_title), colors)
                    FanartTvCredit(colors)
                }
                AboutSettingsPage.Licenses -> {
                    NaviampLegalNotices.forEach { notice ->
                        SettingsSectionTitle(notice.localizedTitle(), colors)
                        Text(
                            notice.body,
                            color = colors.secondaryText,
                            fontSize = SettingsDetailRowSubtitleSize,
                        )
                    }
                }
                AboutSettingsPage.Changelog -> {
                    SettingsSectionTitle(stringResource(Res.string.settings_about_latest_changes_title), colors)
                    if (about.changelog.isEmpty()) {
                        Text(stringResource(Res.string.settings_about_empty_changelog), color = colors.secondaryText, fontSize = SettingsDetailRowSubtitleSize)
                    } else {
                        about.changelog.forEach { section ->
                            Text(
                                section.title,
                                color = colors.primaryText,
                                fontSize = SettingsDetailRowTitleSize,
                                fontWeight = FontWeight.SemiBold,
                            )
                            section.entries.forEach { entry ->
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Text("•", color = colors.primaryText, fontSize = SettingsDetailRowSubtitleSize)
                                    Text(
                                        entry,
                                        color = colors.secondaryText,
                                        fontSize = SettingsDetailRowSubtitleSize,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        return
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 18.dp),
    ) {
        Image(
            painter = painterResource(Res.drawable.naviamp),
            contentDescription = null,
            modifier = Modifier.size(78.dp),
        )
        Text("Naviamp", color = colors.primaryText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(stringResource(Res.string.settings_about_production), color = colors.secondaryText, fontSize = 14.sp)
        Text(stringResource(Res.string.settings_about_version_build, about.version, about.buildNumber), color = colors.secondaryText, fontSize = 12.sp)
        Text(
            stringResource(
                Res.string.settings_about_install_source_value,
                LocalNaviampInstallEnvironment.current.installation.source.label(),
            ),
            color = colors.secondaryText,
            fontSize = 12.sp,
        )
    }
    NaviampAboutUpdateOffer(colors, about.version)
    AboutSettingsPage.entries.forEach { aboutPage ->
        SettingsRow(
            title = aboutPage.title(),
            subtitle = aboutPage.description(),
            colors = colors,
        ) {
            page = aboutPage
        }
    }
}

/** The newer release found by the update check, with the action that suits this installation. */
@Composable
private fun NaviampAboutUpdateOffer(colors: NaviampColors, currentVersion: String) {
    val offer = LocalNaviampUpdateOffer.current.value ?: return
    val install = LocalNaviampInstallEnvironment.current
    val uriHandler = LocalUriHandler.current
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsRowHorizontalPadding).padding(bottom = 12.dp),
    ) {
        SettingsSectionTitle(stringResource(Res.string.misc2_update_available_title), colors)
        Text(
            stringResource(Res.string.misc2_update_available_message, offer.available.name, currentVersion),
            color = colors.secondaryText,
            fontSize = SettingsDetailRowSubtitleSize,
        )
        if (offer.storePending) {
            Text(
                stringResource(Res.string.settings_about_update_store_pending),
                color = colors.secondaryText,
                fontSize = SettingsDetailRowSubtitleSize,
            )
        }
        PrimaryButton(offer.route.actionLabel.text(), colors, onClick = { install.open(offer.route, uriHandler::openUri) })
        offer.route.terminalCommand?.let { command ->
            SelectionContainer {
                Text(
                    stringResource(Res.string.settings_about_update_terminal_command, command),
                    color = colors.secondaryText,
                    fontSize = SettingsDetailRowSubtitleSize,
                )
            }
        }
    }
}

private enum class AboutSettingsPage {
    Thanks,
    Licenses,
    Changelog,
}

@Composable
private fun AboutSettingsPage.title(): String =
    when (this) {
        AboutSettingsPage.Thanks -> stringResource(Res.string.settings_about_thanks_title)
        AboutSettingsPage.Licenses -> stringResource(Res.string.settings_about_licenses_title)
        AboutSettingsPage.Changelog -> stringResource(Res.string.settings_about_changelog_title)
    }

@Composable
private fun AboutSettingsPage.subtitle(): String =
    when (this) {
        AboutSettingsPage.Thanks -> stringResource(Res.string.settings_about_thanks_subtitle)
        AboutSettingsPage.Licenses -> stringResource(Res.string.settings_about_licenses_subtitle)
        AboutSettingsPage.Changelog -> stringResource(Res.string.settings_about_changelog_subtitle)
    }

@Composable
private fun AboutSettingsPage.description(): String =
    when (this) {
        AboutSettingsPage.Thanks -> stringResource(Res.string.settings_about_thanks_description)
        AboutSettingsPage.Licenses -> stringResource(Res.string.settings_about_licenses_description)
        AboutSettingsPage.Changelog -> stringResource(Res.string.settings_about_changelog_description)
    }

@Composable
private fun NaviampConnectionsSettingsSection(
    colors: NaviampColors,
    savedConnections: List<NaviampSavedConnectionUi>,
    isConnectionFormOpen: Boolean,
    editingSavedConnection: Boolean,
    isConnecting: Boolean,
    connectionStatus: String?,
    connectionStatusIsError: Boolean,
    connectionErrorOccurrence: Long = 0L,
    settingsSyncStatus: String?,
    availableMusicFolders: List<ConnectionFormMusicFolder>,
    musicFoldersStatus: String?,
    connectionForm: ConnectionFormState,
    hasSavedConnection: Boolean,
    connectionCapabilities: NaviampConnectionCapabilitiesUi,
    onNewConnection: () -> Unit,
    onEditConnection: (NaviampSavedConnectionUi) -> Unit,
    onConnectConnection: (NaviampSavedConnectionUi) -> Unit,
    onDeleteConnection: (NaviampSavedConnectionUi) -> Unit,
    onImportSettingsSyncFile: (() -> Unit)?,
    onChooseSettingsSyncFolder: (() -> Unit)?,
    onSyncSettingsNow: (() -> Unit)?,
    onExportSettingsSyncFolder: (() -> Unit)?,
    settingsSyncAutoExportEnabled: Boolean,
    onSettingsSyncAutoExportChanged: ((Boolean) -> Unit)?,
    onConnectionFormChanged: (ConnectionFormState) -> Unit,
    onChooseServerCertificate: (() -> Unit)? = null,
    onChooseCompanionServerCertificate: (() -> Unit)? = null,
    onChooseCompanionClientCertificate: (() -> Unit)? = null,
    onChooseClientCertificate: (() -> Unit)? = null,
    onConnect: () -> Unit,
    onCancelConnectionForm: () -> Unit,
    saveWithoutReconnect: Boolean = false,
) {
    var pendingDelete by remember { mutableStateOf<NaviampSavedConnectionUi?>(null) }
    var selectedPage by rememberSaveable { mutableStateOf<SourceSettingsPage?>(null) }
    NaviampSystemBackHandler(enabled = isConnectionFormOpen || selectedPage != null) {
        if (isConnectionFormOpen) onCancelConnectionForm() else selectedPage = null
    }
    val hasSettingsSync =
        onImportSettingsSyncFile != null ||
            onChooseSettingsSyncFolder != null ||
            onSyncSettingsNow != null ||
            onExportSettingsSyncFolder != null

    if (isConnectionFormOpen) {
        SettingsSubsectionHeader(
            title = if (hasSavedConnection) {
                stringResource(Res.string.settings_source_edit_connection_title)
            } else {
                stringResource(Res.string.settings_source_new_connection_title)
            },
            subtitle = if (hasSavedConnection) {
                stringResource(Res.string.settings_source_edit_connection_subtitle)
            } else {
                stringResource(Res.string.settings_source_new_connection_subtitle)
            },
            colors = colors,
            onBack = onCancelConnectionForm,
        )
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsRowHorizontalPadding)) {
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
            )
        }
    } else when (selectedPage) {
        SourceSettingsPage.Connections -> {
            SettingsSubsectionHeader(
                stringResource(Res.string.settings_source_connections_title),
                stringResource(Res.string.settings_source_connections_subtitle),
                colors,
            ) {
                selectedPage = null
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsRowHorizontalPadding),
            ) {
                if (savedConnections.isEmpty()) {
                    Text(stringResource(Res.string.settings_source_no_connections), color = colors.secondaryText, fontSize = SettingsDetailRowSubtitleSize)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        savedConnections.forEach { connection ->
                            NaviampSavedConnectionRow(
                                colors = colors,
                                connection = connection,
                                enabled = !isConnecting,
                                onEdit = { onEditConnection(connection) },
                                onDelete = { pendingDelete = connection },
                                onConnect = { onConnectConnection(connection) },
                            )
                        }
                    }
                }
                PrimaryButton(stringResource(Res.string.settings_source_new_connection_button), colors, enabled = !isConnecting, onClick = onNewConnection)
                connectionStatus?.let { NaviampConnectionStatusText(it, colors) }
            }
        }
        SourceSettingsPage.SettingsSync -> {
            SettingsSubsectionHeader(
                stringResource(Res.string.settings_sync_title),
                stringResource(Res.string.settings_sync_subtitle),
                colors,
            ) {
                selectedPage = null
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsRowHorizontalPadding),
            ) {
                Text(
                    stringResource(Res.string.settings_sync_description),
                    color = colors.secondaryText,
                    fontSize = SettingsDetailRowSubtitleSize,
                )
                onSettingsSyncAutoExportChanged?.let { onAutoExportChanged ->
                    InlineSettingsToggleRow(
                        colors = colors,
                        checked = settingsSyncAutoExportEnabled,
                        enabled = !isConnecting,
                        label = stringResource(Res.string.settings_sync_auto_sync),
                        onCheckedChange = onAutoExportChanged,
                    )
                }
                onChooseSettingsSyncFolder?.let { chooseFolder ->
                    PrimarySettingsButton(stringResource(Res.string.settings_sync_choose_folder), colors, enabled = !isConnecting, onClick = chooseFolder)
                }
                onSyncSettingsNow?.let { syncNow ->
                    PrimarySettingsButton(stringResource(Res.string.settings_sync_now), colors, enabled = !isConnecting, onClick = syncNow)
                }
                onExportSettingsSyncFolder?.let { exportFolder ->
                    PrimarySettingsButton(stringResource(Res.string.settings_sync_export_local), colors, enabled = !isConnecting, onClick = exportFolder)
                }
                onImportSettingsSyncFile?.let { importSettings ->
                    PrimarySettingsButton(stringResource(Res.string.settings_sync_import_provider), colors, enabled = !isConnecting, onClick = importSettings)
                }
                settingsSyncStatus?.let {
                    Text(it, color = colors.secondaryText, fontSize = SettingsDetailRowSubtitleSize)
                }
            }
        }
        null -> {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsRowHorizontalPadding),
            ) {
                SourceSubpageRow(
                    title = stringResource(Res.string.settings_source_connections_title),
                    subtitle = stringResource(Res.string.settings_source_connections_subtitle_period),
                    value = savedConnections.firstOrNull { it.current }?.displayName
                        ?: stringResource(Res.string.settings_source_saved_count, savedConnections.size),
                    colors = colors,
                    enabled = !isConnecting,
                ) {
                    selectedPage = SourceSettingsPage.Connections
                }
                if (hasSettingsSync) {
                    SourceSubpageRow(
                        title = stringResource(Res.string.settings_sync_title),
                        subtitle = stringResource(Res.string.settings_sync_subtitle_period),
                        value = settingsSyncStatus,
                        colors = colors,
                        enabled = !isConnecting,
                    ) {
                        selectedPage = SourceSettingsPage.SettingsSync
                    }
                }
                connectionStatus?.let { NaviampConnectionStatusText(it, colors) }
            }
        }
    }
        pendingDelete?.let { connection ->
            NaviampPopupPresence()
            NaviampAlertDialog(
                onDismissRequest = { pendingDelete = null },
                title = { Text(stringResource(Res.string.settings_source_delete_title)) },
                text = { Text(stringResource(Res.string.settings_source_delete_message, connection.displayName)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pendingDelete = null
                            onDeleteConnection(connection)
                        },
                    ) {
                        Text(stringResource(Res.string.common_delete))
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingDelete = null }) {
                        Text(stringResource(Res.string.common_cancel))
                    }
                },
            )
        }
}

private enum class SourceSettingsPage {
    Connections,
    SettingsSync,
}

@Composable
private fun SourceSubpageRow(
    title: String,
    subtitle: String,
    value: String?,
    colors: NaviampColors,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = SettingsDetailRowVerticalPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) colors.primaryText else colors.mutedText, fontSize = SettingsDetailRowTitleSize)
            Text(subtitle, color = colors.mutedText, fontSize = SettingsDetailRowSubtitleSize, lineHeight = SettingsDetailRowSubtitleLineHeight)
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

@Composable
private fun NaviampSavedConnectionRow(
    colors: NaviampColors,
    connection: NaviampSavedConnectionUi,
    enabled: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onConnect: () -> Unit,
) {
    val cardShape = RoundedCornerShape(6.dp)
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.controlSurface.copy(alpha = 0.20f), cardShape)
            .border(
                1.dp,
                if (connection.current) colors.primaryText.copy(alpha = 0.52f) else colors.border,
                cardShape,
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    connection.displayName,
                    color = colors.primaryText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (connection.current) {
                Text(
                    stringResource(Res.string.common_current),
                    color = colors.primaryText,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .background(colors.controlSurface.copy(alpha = 0.52f), RoundedCornerShape(999.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
            IconButton(enabled = enabled, onClick = onEdit, modifier = Modifier.size(32.dp)) {
                Icon(NaviampIcons.Edit, contentDescription = stringResource(Res.string.settings_source_edit_content_description), tint = if (enabled) colors.primaryText else colors.mutedText)
            }
            IconButton(enabled = enabled, onClick = onDelete, modifier = Modifier.size(32.dp)) {
                Icon(NaviampIcons.Trash, contentDescription = stringResource(Res.string.settings_source_delete_content_description), tint = if (enabled) colors.primaryText else colors.mutedText)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            NaviampServiceIcon(connection.providerId, colors.secondaryText)
            Text(
                "${localizedProviderName(connection.providerId)} · ${connection.username}",
                color = colors.secondaryText,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            connection.serverUrl,
            color = colors.secondaryText,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
        if (connection.selectedLibrarySummary.isNotBlank()) {
            Text(
                stringResource(Res.string.settings_source_libraries_prefix, connection.selectedLibrarySummary),
                color = colors.secondaryText,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        TextButton(
            enabled = enabled,
            onClick = onConnect,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.textButtonColors(
                contentColor = colors.primaryText,
                containerColor = colors.controlSurface.copy(alpha = 0.42f),
                disabledContentColor = colors.secondaryText.copy(alpha = 0.78f),
                disabledContainerColor = colors.controlSurface.copy(alpha = 0.18f),
            ),
        ) {
            Text(
                if (connection.current) stringResource(Res.string.common_reconnect) else stringResource(Res.string.common_connect),
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun AboutInfoRow(
    label: String,
    value: String,
    colors: NaviampColors,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(label, color = colors.mutedText, fontSize = 12.sp, modifier = Modifier.weight(0.38f))
        Text(value, color = colors.primaryText, fontSize = 12.sp, modifier = Modifier.weight(0.62f))
    }
}

@Composable
fun NaviampDiagnosticsSettingsSection(
    colors: NaviampColors,
    title: String = stringResource(Res.string.tv_diagnostics),
    diagnostics: NaviampDiagnosticsUi,
    emptyText: String = stringResource(Res.string.settings2_no_diagnostics),
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsRowHorizontalPadding),
    ) {
        SettingsSectionTitle(title, colors)
        if (diagnostics.sections.isEmpty()) {
            Text(emptyText, color = colors.secondaryText, fontSize = SettingsDetailRowSubtitleSize)
        } else {
            diagnostics.sections.forEach { section ->
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(localizedDiagnosticLabel(section.title), color = colors.secondaryText, fontSize = SettingsDetailRowSubtitleSize, fontWeight = FontWeight.SemiBold)
                    section.rows.forEachIndexed { index, (label, _) ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                localizedDiagnosticLabel(label),
                                color = colors.mutedText,
                                fontSize = SettingsDetailTinyTextSize,
                                modifier = Modifier.weight(0.42f),
                            )
                            Text(
                                section.localizedValue(index),
                                color = colors.primaryText,
                                fontSize = SettingsDetailTinyTextSize,
                                modifier = Modifier.weight(0.58f),
                            )
                        }
                    }
                }
            }
        }
    }
}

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
        title = "Bug fixes",
        entries = listOf(
            "Opening a very large playlist, such as one with several thousand songs, no longer closes Naviamp on Android. Naviamp now prepares only the songs near the screen, so large playlists also open faster.",
            "On Linux with KDE Plasma on Wayland, clicking Naviamp in the taskbar brings it to the front again when another window is covering it.",
        ),
    ),
    NaviampChangelogSectionUi(
        title = "Known issues",
        entries = listOf(
            "Naviamp Connect is beta and is not included on iPhone, iPad, or Apple TV. In-app QR scanning is Android only.",
            "When the network is up but the server cannot be reached, startup still waits for the server timeout before going offline.",
            "Apple CarPlay and Apple TV are beta and were not verified on physical CarPlay or Apple TV hardware for this release.",
            "On some devices, opening Library → Albums can close Naviamp on versions 2.11 and later. If this happens to you, please share the crash report so the cause can be fixed.",
            "On desktop windows of about 1280×800 or smaller, the full player can hide some of its controls.",
            "Direct GitHub Windows and macOS downloads are not publisher-signed; the iOS IPA requires signing for sideloading.",
        ),
    ),
)

@Composable
private fun SharedLocalDataActions(
    colors: NaviampColors,
    onClearCache: (() -> Unit)?,
    onClearLibrary: (() -> Unit)?,
    onRefreshLibrary: (() -> Unit)?,
    onResetDatabase: (() -> Unit)?,
) {
    var confirmAction by remember { mutableStateOf<SharedLocalDataAction?>(null) }

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsRowHorizontalPadding),
    ) {
        SettingsSectionTitle(stringResource(Res.string.settings_local_data_title), colors)
        Text(
            stringResource(Res.string.settings_local_data_description),
            color = colors.secondaryText,
            fontSize = SettingsDetailRowSubtitleSize,
        )
        onRefreshLibrary?.let { refresh ->
            PrimarySettingsButton(stringResource(Res.string.settings2_refresh_library_index), colors, enabled = true, onClick = refresh)
        }
        PrimarySettingsButton(stringResource(Res.string.settings_local_clear_cache), colors, enabled = onClearCache != null) {
            confirmAction = SharedLocalDataAction.ClearCache
        }
        PrimarySettingsButton(stringResource(Res.string.settings_local_clear_library), colors, enabled = onClearLibrary != null) {
            confirmAction = SharedLocalDataAction.ClearLibrary
        }
        PrimarySettingsButton(stringResource(Res.string.settings_local_reset_database), colors, enabled = onResetDatabase != null) {
            confirmAction = SharedLocalDataAction.ResetDatabase
        }
    }

    confirmAction?.let { action ->
        NaviampPopupPresence()
        NaviampAlertDialog(
            onDismissRequest = { confirmAction = null },
            title = { Text(action.title()) },
            text = { Text(action.message()) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmAction = null
                        when (action) {
                            SharedLocalDataAction.ClearCache -> onClearCache?.invoke()
                            SharedLocalDataAction.ClearLibrary -> onClearLibrary?.invoke()
                            SharedLocalDataAction.ResetDatabase -> onResetDatabase?.invoke()
                        }
                    },
                ) {
                    Text(action.confirmLabel())
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmAction = null }) {
                    Text(stringResource(Res.string.common_cancel))
                }
            },
        )
    }
}

@Composable
private fun SharedCacheSettingsSection(
    colors: NaviampColors,
    cacheSettings: CacheSettings,
    diagnostics: NaviampDiagnosticsUi,
    onCacheSettingsChanged: (CacheSettings) -> Unit,
) {
    val normalized = cacheSettings.normalized()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsSectionTitle(stringResource(Res.string.settings_audio_cache_title), colors)
        diagnosticRowValue(diagnostics, "Storage", "Audio cache")?.let { value ->
            Text(value, color = colors.secondaryText, fontSize = 12.sp)
        }
        SettingsCheckboxRow(
            colors = colors,
            checked = normalized.audioCachingEnabled,
            label = stringResource(Res.string.settings_audio_cache_enable),
            onCheckedChange = { enabled ->
                onCacheSettingsChanged(normalized.copy(audioCachingEnabled = enabled).normalized())
            },
        )
        DetentIntSettingsSlider(
            colors = colors,
            title = stringResource(Res.string.settings_audio_cache_prefetch_unmetered_title),
            value = normalized.unmeteredAudioPrefetchDepth,
            detents = PrefetchDepthOptions,
            enabled = normalized.audioCachingEnabled,
            valueLabel = { depth -> prefetchDepthLabel(depth) },
            onValueChanged = { depth ->
                onCacheSettingsChanged(normalized.copy(unmeteredAudioPrefetchDepth = depth).normalized())
            },
        )
        Text(stringResource(Res.string.settings_audio_cache_prefetch_unmetered_subtitle), color = colors.secondaryText, fontSize = 12.sp)
        DetentIntSettingsSlider(
            colors = colors,
            title = stringResource(Res.string.settings_audio_cache_prefetch_metered_title),
            value = normalized.meteredAudioPrefetchDepth,
            detents = PrefetchDepthOptions,
            enabled = normalized.audioCachingEnabled,
            valueLabel = { depth -> prefetchDepthLabel(depth) },
            onValueChanged = { depth ->
                onCacheSettingsChanged(normalized.copy(meteredAudioPrefetchDepth = depth).normalized())
            },
        )
        Text(stringResource(Res.string.settings_audio_cache_prefetch_metered_subtitle), color = colors.secondaryText, fontSize = 12.sp)
        DetentByteSettingsSlider(
            colors = colors,
            title = stringResource(Res.string.settings_audio_cache_budget_title),
            valueBytes = normalized.maxAudioCacheBytes,
            detents = AudioCacheBudgetOptions,
            onValueChanged = { bytes ->
                onCacheSettingsChanged(normalized.copy(maxAudioCacheBytes = bytes).normalized())
            },
        )

        SettingsSectionTitle(stringResource(Res.string.settings_waveforms_title), colors)
        diagnosticRowValue(diagnostics, "Storage", "Waveforms")?.let { value ->
            Text(value, color = colors.secondaryText, fontSize = 12.sp)
        }
        SettingsCheckboxRow(
            colors = colors,
            checked = normalized.waveformsEnabled,
            label = stringResource(Res.string.settings_waveforms_generate),
            onCheckedChange = { enabled ->
                onCacheSettingsChanged(normalized.copy(waveformsEnabled = enabled).normalized())
            },
        )
        DetentIntSettingsSlider(
            colors = colors,
            title = stringResource(Res.string.settings_waveforms_detail_title),
            value = normalized.waveformBucketCount,
            detents = WaveformBucketCountOptions,
            enabled = normalized.waveformsEnabled,
            valueLabel = { count -> stringResource(Res.string.settings_steps_count, count) },
            onValueChanged = { count ->
                onCacheSettingsChanged(normalized.copy(waveformBucketCount = count).normalized())
            },
        )

        SettingsSectionTitle(stringResource(Res.string.settings_downloads_title), colors)
        diagnosticRowValue(diagnostics, "Storage", "Downloads")?.let { value ->
            Text(value, color = colors.secondaryText, fontSize = 12.sp)
        }
        SettingsCheckboxRow(
            colors = colors,
            checked = normalized.offlineModeEnabled,
            label = stringResource(Res.string.settings_downloads_offline_mode),
            onCheckedChange = { enabled ->
                onCacheSettingsChanged(normalized.copy(offlineModeEnabled = enabled).normalized())
            },
        )
        Text(
            stringResource(Res.string.settings_downloads_offline_mode_subtitle),
            color = colors.secondaryText,
            fontSize = 12.sp,
        )
        DetentByteSettingsSlider(
            colors = colors,
            title = stringResource(Res.string.settings_downloads_storage_budget_title),
            valueBytes = normalized.maxDownloadBytes,
            detents = DownloadBudgetOptions,
            onValueChanged = { bytes ->
                onCacheSettingsChanged(normalized.copy(maxDownloadBytes = bytes).normalized())
            },
        )

        NaviampDiagnosticsSettingsSection(
            colors = colors,
            title = stringResource(Res.string.settings_storage_title),
            diagnostics = diagnostics,
            emptyText = stringResource(Res.string.settings_storage_empty),
        )
    }
}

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
private fun DetentByteSettingsSlider(
    colors: NaviampColors,
    title: String,
    valueBytes: Long,
    detents: List<Long>,
    onValueChanged: (Long) -> Unit,
) {
    val normalizedDetents = detents.distinct().sorted()
    val selectedIndex = normalizedDetents.indexOf(valueBytes).takeIf { it >= 0 }
        ?: normalizedDetents.indices.minByOrNull { index ->
            kotlin.math.abs(normalizedDetents[index] - valueBytes)
        }
        ?: 0
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, color = colors.secondaryText, fontSize = 12.sp)
            Text(normalizedDetents.getOrElse(selectedIndex) { valueBytes }.storageBytesLabel(), color = colors.primaryText, fontSize = 12.sp)
        }
        Slider(
            enabled = normalizedDetents.size > 1,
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
private fun DetentIntSettingsPageRow(
    colors: NaviampColors,
    title: String,
    subtitle: String,
    value: Int,
    detents: List<Int>,
    enabled: Boolean = true,
    valueLabel: @Composable (Int) -> String,
    onValueChanged: (Int) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val normalizedDetents = detents.distinct().sorted()
    val selectedValue = normalizedDetents.firstOrNull { it == value }
        ?: normalizedDetents.minByOrNull { kotlin.math.abs(it - value) }
        ?: value

    if (open) {
        SettingsSubsectionHeader(title, subtitle, colors) { open = false }
        normalizedDetents.forEach { option ->
            SelectableSettingsRow(
                colors = colors,
                title = valueLabel(option),
                selected = option == selectedValue,
                enabled = enabled,
            ) {
                onValueChanged(option)
            }
        }
        return
    }

    SettingsRow(
        title = title,
        subtitle = subtitle,
        colors = colors,
        value = valueLabel(selectedValue),
        enabled = enabled,
    ) {
        open = true
    }
}

@Composable
private fun DetentByteSettingsPageRow(
    colors: NaviampColors,
    title: String,
    subtitle: String,
    valueBytes: Long,
    detents: List<Long>,
    onValueChanged: (Long) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val normalizedDetents = detents.distinct().sorted()
    val selectedValue = normalizedDetents.firstOrNull { it == valueBytes }
        ?: normalizedDetents.minByOrNull { kotlin.math.abs(it - valueBytes) }
        ?: valueBytes

    if (open) {
        SettingsSubsectionHeader(title, subtitle, colors) { open = false }
        normalizedDetents.forEach { option ->
            SelectableSettingsRow(
                colors = colors,
                title = option.storageBytesLabel(),
                selected = option == selectedValue,
            ) {
                onValueChanged(option)
            }
        }
        return
    }

    SettingsRow(
        title = title,
        subtitle = subtitle,
        colors = colors,
        value = selectedValue.storageBytesLabel(),
    ) {
        open = true
    }
}

private fun diagnosticRowValue(
    diagnostics: NaviampDiagnosticsUi,
    sectionTitle: String,
    label: String,
): String? =
    diagnostics.sections
        .firstOrNull { section -> section.title == sectionTitle }
        ?.rows
        ?.firstOrNull { row -> row.first == label }
        ?.second

@Composable
fun NaviampDownloadsSettingsSection(
    colors: NaviampColors,
    playbackSettings: PlaybackSettings,
    cacheSettings: CacheSettings,
    diagnostics: NaviampDiagnosticsUi,
    showMobileNetworkQuality: Boolean,
    downloadBytes: Long,
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
    onPlaybackSettingsChangedAndRedownload: (PlaybackSettings) -> Unit,
    onCacheSettingsChanged: (CacheSettings) -> Unit,
    locations: List<NaviampStorageLocationUi> = emptyList(),
    selectedLocationId: String? = null,
    onLocationChanged: (NaviampStorageLocationUi) -> Unit,
) {
    val normalized = cacheSettings.normalized()
    var selectedPage by rememberSaveable { mutableStateOf<DownloadsSettingsPage?>(null) }
    NaviampSystemBackHandler(enabled = selectedPage != null) { selectedPage = null }
    var pendingDownloadQualitySettings by remember { mutableStateOf<PlaybackSettings?>(null) }

    fun applyDownloadQuality(preference: StreamQualityPreference) {
        val updated = playbackSettings.copy(downloadQuality = preference.normalized())
        if (downloadBytes > 0L && preference.normalized() != playbackSettings.downloadQuality.normalized()) {
            pendingDownloadQualitySettings = updated
        } else {
            onPlaybackSettingsChanged(updated)
        }
    }

    selectedPage?.let { page ->
        SettingsSubsectionHeader(page.title(), page.subtitle(), colors) { selectedPage = null }
        when (page) {
            DownloadsSettingsPage.SavedFiles -> QualityBitrateOptions(
                colors = colors,
                preference = playbackSettings.downloadQuality,
                onPreferenceChanged = { preference -> applyDownloadQuality(preference) },
            )
            DownloadsSettingsPage.Playback -> DownloadedTrackPlayback.entries.forEach { preference ->
                SelectableSettingsRow(
                    colors = colors,
                    title = preference.settingsLabel(),
                    subtitle = preference.settingsSubtitle(),
                    selected = preference == playbackSettings.downloadedTrackPlayback,
                ) {
                    onPlaybackSettingsChanged(playbackSettings.copy(downloadedTrackPlayback = preference))
                }
            }
            DownloadsSettingsPage.StorageBudget -> DownloadBudgetOptions.forEach { bytes ->
                SelectableSettingsRow(
                    colors = colors,
                    title = bytes.storageBytesLabel(),
                    selected = bytes == normalized.maxDownloadBytes,
                ) {
                    onCacheSettingsChanged(normalized.copy(maxDownloadBytes = bytes).normalized())
                }
            }
            DownloadsSettingsPage.Location -> locations.forEach { location ->
                SelectableSettingsRow(colors = colors, title = location.displayLabel(), subtitle = location.path, selected = location.id == selectedLocationId) {
                    onLocationChanged(location)
                }
            }
        }
        pendingDownloadQualitySettings?.let { pendingSettings ->
            DownloadQualityChangeDialog(
                pendingSettings = pendingSettings,
                onDismiss = { pendingDownloadQualitySettings = null },
                onKeepExisting = {
                    pendingDownloadQualitySettings = null
                    onPlaybackSettingsChanged(pendingSettings)
                },
                onRedownload = {
                    pendingDownloadQualitySettings = null
                    onPlaybackSettingsChangedAndRedownload(pendingSettings)
                },
            )
        }
        return
    }

    SettingsRow(
        title = stringResource(Res.string.settings_downloads_saved_files_title),
        subtitle = stringResource(Res.string.settings_downloads_saved_files_subtitle),
        colors = colors,
        value = playbackSettings.downloadQuality.summaryLabel(),
    ) {
        selectedPage = DownloadsSettingsPage.SavedFiles
    }
    SettingsRow(
        title = stringResource(Res.string.settings_downloads_playback_title),
        subtitle = stringResource(Res.string.settings_downloads_playback_subtitle),
        colors = colors,
        value = playbackSettings.downloadedTrackPlayback.settingsLabel(),
    ) {
        selectedPage = DownloadsSettingsPage.Playback
    }
    if (showMobileNetworkQuality) {
        SettingsCheckboxRow(
            colors = colors,
            checked = playbackSettings.allowMobileDownloads,
            label = stringResource(Res.string.settings_downloads_mobile_data),
            onCheckedChange = { enabled ->
                onPlaybackSettingsChanged(playbackSettings.copy(allowMobileDownloads = enabled))
            },
        )
    }
    SettingsCheckboxRow(
        colors = colors,
        checked = normalized.offlineModeEnabled,
        label = stringResource(Res.string.settings_downloads_offline_mode),
        subtitle = stringResource(Res.string.settings_downloads_offline_mode_subtitle),
        onCheckedChange = { enabled ->
            onCacheSettingsChanged(normalized.copy(offlineModeEnabled = enabled).normalized())
        },
    )
    SettingsRow(
        title = stringResource(Res.string.settings_downloads_storage_budget_title),
        subtitle = stringResource(Res.string.settings_downloads_storage_budget_subtitle),
        colors = colors,
        value = normalized.maxDownloadBytes.storageBytesLabel(),
    ) {
        selectedPage = DownloadsSettingsPage.StorageBudget
    }
    if (locations.isNotEmpty()) {
        val selected = locations.firstOrNull { it.id == selectedLocationId } ?: locations.first()
        SettingsRow(stringResource(Res.string.settings2_download_location), stringResource(Res.string.settings2_download_location_subtitle), colors, selected.displayLabel()) {
            selectedPage = DownloadsSettingsPage.Location
        }
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsRowHorizontalPadding),
    ) {
        SettingsSectionTitle(stringResource(Res.string.settings_storage_title), colors)
        diagnosticRowValue(diagnostics, "Storage", "Downloads")?.let { value ->
            Text(value, color = colors.secondaryText, fontSize = SettingsDetailRowSubtitleSize)
        }
    }
}

private enum class DownloadsSettingsPage {
    SavedFiles,
    Playback,
    StorageBudget,
    Location,
}

@Composable
private fun DownloadedTrackPlayback.settingsLabel(): String = when (this) {
    DownloadedTrackPlayback.PreferDownloaded -> stringResource(Res.string.settings2_prefer_downloads)
    DownloadedTrackPlayback.PreferServer -> stringResource(Res.string.settings2_prefer_server)
}

@Composable
private fun DownloadedTrackPlayback.settingsSubtitle(): String = when (this) {
    DownloadedTrackPlayback.PreferDownloaded -> stringResource(Res.string.settings2_prefer_downloads_subtitle)
    DownloadedTrackPlayback.PreferServer -> stringResource(Res.string.settings2_prefer_server_subtitle)
}

@Composable
private fun DownloadsSettingsPage.title(): String =
    when (this) {
        DownloadsSettingsPage.SavedFiles -> stringResource(Res.string.settings_downloads_saved_files_title)
        DownloadsSettingsPage.Playback -> stringResource(Res.string.settings_downloads_playback_title)
        DownloadsSettingsPage.StorageBudget -> stringResource(Res.string.settings_downloads_storage_budget_title)
        DownloadsSettingsPage.Location -> stringResource(Res.string.settings2_download_location_title)
    }

@Composable
private fun DownloadsSettingsPage.subtitle(): String =
    when (this) {
        DownloadsSettingsPage.SavedFiles -> stringResource(Res.string.settings_downloads_saved_files_subtitle)
        DownloadsSettingsPage.Playback -> stringResource(Res.string.settings_downloads_playback_subtitle)
        DownloadsSettingsPage.StorageBudget -> stringResource(Res.string.settings_downloads_storage_budget_subtitle)
        DownloadsSettingsPage.Location -> stringResource(Res.string.settings2_storage_location_subtitle)
    }

@Composable
fun NaviampAudioCacheSettingsSection(
    colors: NaviampColors,
    cacheSettings: CacheSettings,
    diagnostics: NaviampDiagnosticsUi,
    onCacheSettingsChanged: (CacheSettings) -> Unit,
    locations: List<NaviampStorageLocationUi> = emptyList(),
    selectedLocationId: String? = null,
    onLocationChanged: (NaviampStorageLocationUi) -> Unit,
) {
    val normalized = cacheSettings.normalized()
    var selectedPage by rememberSaveable { mutableStateOf<AudioCacheSettingsPage?>(null) }
    NaviampSystemBackHandler(enabled = selectedPage != null) { selectedPage = null }

    selectedPage?.let { page ->
        SettingsSubsectionHeader(page.title(), page.subtitle(), colors) { selectedPage = null }
        when (page) {
            AudioCacheSettingsPage.UnmeteredPrefetchDepth -> PrefetchDepthOptions.forEach { depth ->
                SelectableSettingsRow(
                    colors = colors,
                    title = prefetchDepthLabel(depth),
                    selected = depth == normalized.unmeteredAudioPrefetchDepth,
                    enabled = normalized.audioCachingEnabled,
                ) {
                    onCacheSettingsChanged(normalized.copy(unmeteredAudioPrefetchDepth = depth).normalized())
                }
            }
            AudioCacheSettingsPage.MeteredPrefetchDepth -> PrefetchDepthOptions.forEach { depth ->
                SelectableSettingsRow(
                    colors = colors,
                    title = prefetchDepthLabel(depth),
                    selected = depth == normalized.meteredAudioPrefetchDepth,
                    enabled = normalized.audioCachingEnabled,
                ) {
                    onCacheSettingsChanged(normalized.copy(meteredAudioPrefetchDepth = depth).normalized())
                }
            }
            AudioCacheSettingsPage.AudioCacheBudget -> AudioCacheBudgetOptions.forEach { bytes ->
                SelectableSettingsRow(
                    colors = colors,
                    title = bytes.storageBytesLabel(),
                    selected = bytes == normalized.maxAudioCacheBytes,
                ) {
                    onCacheSettingsChanged(normalized.copy(maxAudioCacheBytes = bytes).normalized())
                }
            }
            AudioCacheSettingsPage.Location -> locations.forEach { location ->
                SelectableSettingsRow(colors = colors, title = location.displayLabel(), subtitle = location.path, selected = location.id == selectedLocationId) {
                    onLocationChanged(location)
                }
            }
        }
        return
    }

    SettingsCheckboxRow(
        colors = colors,
        checked = normalized.audioCachingEnabled,
        label = stringResource(Res.string.settings_audio_cache_enable),
        subtitle = stringResource(Res.string.settings_audio_cache_enable_subtitle),
        onCheckedChange = { enabled ->
            onCacheSettingsChanged(normalized.copy(audioCachingEnabled = enabled).normalized())
        },
    )
    SettingsRow(
        title = stringResource(Res.string.settings_audio_cache_prefetch_unmetered_title),
        subtitle = stringResource(Res.string.settings_audio_cache_prefetch_unmetered_subtitle),
        colors = colors,
        value = prefetchDepthLabel(normalized.unmeteredAudioPrefetchDepth),
        enabled = normalized.audioCachingEnabled,
    ) {
        selectedPage = AudioCacheSettingsPage.UnmeteredPrefetchDepth
    }
    SettingsRow(
        title = stringResource(Res.string.settings_audio_cache_prefetch_metered_title),
        subtitle = stringResource(Res.string.settings_audio_cache_prefetch_metered_subtitle),
        colors = colors,
        value = prefetchDepthLabel(normalized.meteredAudioPrefetchDepth),
        enabled = normalized.audioCachingEnabled,
    ) {
        selectedPage = AudioCacheSettingsPage.MeteredPrefetchDepth
    }
    SettingsRow(
        title = stringResource(Res.string.settings_audio_cache_budget_title),
        subtitle = stringResource(Res.string.settings_audio_cache_budget_subtitle),
        colors = colors,
        value = normalized.maxAudioCacheBytes.storageBytesLabel(),
    ) {
        selectedPage = AudioCacheSettingsPage.AudioCacheBudget
    }
    if (locations.isNotEmpty()) {
        val selected = locations.firstOrNull { it.id == selectedLocationId } ?: locations.first()
        SettingsRow(stringResource(Res.string.settings2_cache_location), stringResource(Res.string.settings2_cache_location_subtitle), colors, selected.displayLabel()) {
            selectedPage = AudioCacheSettingsPage.Location
        }
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = SettingsRowHorizontalPadding),
    ) {
        SettingsSectionTitle(stringResource(Res.string.settings_storage_title), colors)
        diagnosticRowValue(diagnostics, "Storage", "Audio cache")?.let { value ->
            Text(value, color = colors.secondaryText, fontSize = SettingsDetailRowSubtitleSize)
        }
    }
}

private enum class AudioCacheSettingsPage {
    UnmeteredPrefetchDepth,
    MeteredPrefetchDepth,
    AudioCacheBudget,
    Location,
}

@Composable
private fun prefetchDepthLabel(depth: Int): String =
    if (depth == 0) stringResource(Res.string.common_off) else stringResource(Res.string.settings_tracks_count, depth)

@Composable
private fun AudioCacheSettingsPage.title(): String =
    when (this) {
        AudioCacheSettingsPage.UnmeteredPrefetchDepth -> stringResource(Res.string.settings_audio_cache_prefetch_unmetered_title)
        AudioCacheSettingsPage.MeteredPrefetchDepth -> stringResource(Res.string.settings_audio_cache_prefetch_metered_title)
        AudioCacheSettingsPage.AudioCacheBudget -> stringResource(Res.string.settings_audio_cache_budget_title)
        AudioCacheSettingsPage.Location -> stringResource(Res.string.settings2_cache_location_title)
    }

@Composable
private fun AudioCacheSettingsPage.subtitle(): String =
    when (this) {
        AudioCacheSettingsPage.UnmeteredPrefetchDepth -> stringResource(Res.string.settings_audio_cache_prefetch_unmetered_subtitle)
        AudioCacheSettingsPage.MeteredPrefetchDepth -> stringResource(Res.string.settings_audio_cache_prefetch_metered_subtitle)
        AudioCacheSettingsPage.AudioCacheBudget -> stringResource(Res.string.settings_audio_cache_budget_subtitle)
        AudioCacheSettingsPage.Location -> stringResource(Res.string.settings2_storage_location_subtitle)
    }

@Composable
private fun WaveformSettings(
    colors: NaviampColors,
    cacheSettings: CacheSettings,
    onCacheSettingsChanged: (CacheSettings) -> Unit,
) {
    val normalized = cacheSettings.normalized()
    var detailOpen by remember { mutableStateOf(false) }

    if (detailOpen) {
        SettingsSubsectionHeader(
            stringResource(Res.string.settings_waveforms_detail_title),
            stringResource(Res.string.settings_waveforms_detail_header_subtitle),
            colors,
        ) {
            detailOpen = false
        }
        WaveformBucketCountOptions.forEach { count ->
            SelectableSettingsRow(
                colors = colors,
                title = stringResource(Res.string.settings_steps_count, count),
                selected = count == normalized.waveformBucketCount,
                enabled = normalized.waveformsEnabled,
            ) {
                onCacheSettingsChanged(normalized.copy(waveformBucketCount = count).normalized())
            }
        }
        return
    }

    SettingsCheckboxRow(
        colors = colors,
        checked = normalized.waveformsEnabled,
        label = stringResource(Res.string.settings_waveforms_generate),
        subtitle = stringResource(Res.string.settings_waveforms_generate_subtitle),
        onCheckedChange = { enabled ->
            onCacheSettingsChanged(normalized.copy(waveformsEnabled = enabled).normalized())
        },
    )
    SettingsRow(
        title = stringResource(Res.string.settings_waveforms_detail_title),
        subtitle = stringResource(Res.string.settings_waveforms_detail_subtitle),
        colors = colors,
        value = stringResource(Res.string.settings_steps_count, normalized.waveformBucketCount),
        enabled = normalized.waveformsEnabled,
    ) {
        detailOpen = true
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

private enum class SharedLocalDataAction {
    ClearCache,
    ClearLibrary,
    ResetDatabase,
}

@Composable
private fun SharedLocalDataAction.title(): String =
    when (this) {
        SharedLocalDataAction.ClearCache -> stringResource(Res.string.settings_clear_cache_title)
        SharedLocalDataAction.ClearLibrary -> stringResource(Res.string.settings_clear_library_title)
        SharedLocalDataAction.ResetDatabase -> stringResource(Res.string.settings_reset_database_title)
    }

@Composable
private fun SharedLocalDataAction.message(): String =
    when (this) {
        SharedLocalDataAction.ClearCache -> stringResource(Res.string.settings_clear_cache_message)
        SharedLocalDataAction.ClearLibrary -> stringResource(Res.string.settings_clear_library_message)
        SharedLocalDataAction.ResetDatabase -> stringResource(Res.string.settings_reset_database_message)
    }

@Composable
private fun SharedLocalDataAction.confirmLabel(): String =
    when (this) {
        SharedLocalDataAction.ClearCache -> stringResource(Res.string.settings_clear_cache_confirm)
        SharedLocalDataAction.ClearLibrary -> stringResource(Res.string.settings_clear_library_confirm)
        SharedLocalDataAction.ResetDatabase -> stringResource(Res.string.settings_reset_database_confirm)
    }

@Composable
fun NaviampPlaybackSettingsSection(
    colors: NaviampColors,
    playbackSettings: PlaybackSettings,
    djEditorOpen: Boolean = false,
    onDjEditorOpenChanged: (Boolean) -> Unit = {},
    supportsReplayGain: Boolean,
    supportsGapless: Boolean,
    supportsCrossfade: Boolean,
    supportsStereoDownmix: Boolean = true,
    supportsEqualizer: Boolean,
    supportsAudioOutputDeviceSelection: Boolean = false,
    audioOutputDevices: List<AudioOutputDevice> = emptyList(),
    supportsSonicSimilarity: Boolean = false,
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
    onPlaybackSettingsChangedAndRedownload: (PlaybackSettings) -> Unit = onPlaybackSettingsChanged,
    showReplayGain: Boolean = true,
    showCrossfade: Boolean = true,
    showQueueBehavior: Boolean = true,
    showDebugLogging: Boolean = true,
    showLrclibLyrics: Boolean = true,
    showMobileNetworkQuality: Boolean = false,
    downloadBytes: Long = 0L,
) {
    var selectedSection by rememberSaveable { mutableStateOf<NaviampPlaybackSettingsSection?>(null) }
    NaviampSystemBackHandler(enabled = selectedSection != null && !djEditorOpen) { selectedSection = null }

    selectedSection?.let { section ->
        if (section == NaviampPlaybackSettingsSection.AudioOutput) {
            AudioOutputSettings(
                colors = colors,
                playbackSettings = playbackSettings,
                devices = audioOutputDevices,
                supportsAudioDeviceSelection = supportsAudioOutputDeviceSelection,
                supportsStereoDownmix = supportsStereoDownmix,
                onPlaybackSettingsChanged = onPlaybackSettingsChanged,
                onBack = { selectedSection = null },
            )
            return@let
        }
        if (!(section == NaviampPlaybackSettingsSection.DjBuilder && djEditorOpen)) {
            SettingsSubsectionHeader(section.title(), section.subtitle(), colors) { selectedSection = null }
        }
        when (section) {
            NaviampPlaybackSettingsSection.AudioOutput -> Unit
            NaviampPlaybackSettingsSection.AudioQuality -> StreamingQualitySettings(
                colors = colors,
                playbackSettings = playbackSettings,
                showMobileNetworkQuality = showMobileNetworkQuality,
                onPlaybackSettingsChanged = onPlaybackSettingsChanged,
            )
            NaviampPlaybackSettingsSection.ReplayGain -> ReplayGainSettings(
                colors = colors,
                playbackSettings = playbackSettings,
                supportsReplayGain = supportsReplayGain,
                onPlaybackSettingsChanged = onPlaybackSettingsChanged,
            )
            NaviampPlaybackSettingsSection.GaplessCrossfade -> GaplessCrossfadeSettings(
                colors = colors,
                playbackSettings = playbackSettings,
                supportsGapless = supportsGapless,
                supportsCrossfade = supportsCrossfade,
                onPlaybackSettingsChanged = onPlaybackSettingsChanged,
            )
            NaviampPlaybackSettingsSection.Equalizer -> EqualizerSettings(
                colors = colors,
                playbackSettings = playbackSettings,
                supportsEqualizer = supportsEqualizer,
                onPlaybackSettingsChanged = onPlaybackSettingsChanged,
            )
            NaviampPlaybackSettingsSection.DjBuilder -> RadioDjSettingsSection(
                colors = colors,
                playbackSettings = playbackSettings,
                onPlaybackSettingsChanged = onPlaybackSettingsChanged,
                onEditorOpenChanged = onDjEditorOpenChanged,
            )
        }
    } ?: run {
        playbackSettingsSections(showReplayGain, showCrossfade).forEach { section ->
            SettingsRow(
                title = section.title(),
                subtitle = section.subtitle(),
                colors = colors,
                value = playbackSettingsSectionValue(section, playbackSettings),
            ) {
                selectedSection = section
            }
        }
    }
}

private enum class NaviampPlaybackSettingsSection {
    AudioOutput,
    AudioQuality,
    ReplayGain,
    GaplessCrossfade,
    Equalizer,
    DjBuilder,
}

@Composable
private fun NaviampPlaybackSettingsSection.title(): String =
    when (this) {
        NaviampPlaybackSettingsSection.AudioOutput -> stringResource(Res.string.settings_playback_output_title)
        NaviampPlaybackSettingsSection.AudioQuality -> stringResource(Res.string.settings_playback_quality_title)
        NaviampPlaybackSettingsSection.ReplayGain -> stringResource(Res.string.settings_playback_loudness_title)
        NaviampPlaybackSettingsSection.GaplessCrossfade -> stringResource(Res.string.settings_playback_fades_title)
        NaviampPlaybackSettingsSection.Equalizer -> stringResource(Res.string.settings_playback_equalizer_title)
        NaviampPlaybackSettingsSection.DjBuilder -> stringResource(Res.string.settings_playback_radio_djs_title)
    }

@Composable
private fun NaviampPlaybackSettingsSection.subtitle(): String =
    when (this) {
        NaviampPlaybackSettingsSection.AudioOutput -> stringResource(Res.string.settings_playback_output_subtitle)
        NaviampPlaybackSettingsSection.AudioQuality -> stringResource(Res.string.settings_playback_quality_subtitle)
        NaviampPlaybackSettingsSection.ReplayGain -> stringResource(Res.string.settings_playback_loudness_subtitle)
        NaviampPlaybackSettingsSection.GaplessCrossfade -> stringResource(Res.string.settings_playback_fades_subtitle)
        NaviampPlaybackSettingsSection.Equalizer -> stringResource(Res.string.settings_playback_equalizer_subtitle)
        NaviampPlaybackSettingsSection.DjBuilder -> stringResource(Res.string.settings_playback_radio_djs_subtitle)
    }

@Composable
private fun playbackSettingsSectionValue(
    section: NaviampPlaybackSettingsSection,
    playbackSettings: PlaybackSettings,
): String? =
    when (section) {
        NaviampPlaybackSettingsSection.AudioOutput -> null
        NaviampPlaybackSettingsSection.AudioQuality -> playbackSettings.wifiStreamingQuality.summaryLabel()
        NaviampPlaybackSettingsSection.ReplayGain -> televisionReplayGainLabel(playbackSettings.replayGainMode)
        NaviampPlaybackSettingsSection.GaplessCrossfade -> playbackSettings.fadeSummary()
        NaviampPlaybackSettingsSection.Equalizer -> if (playbackSettings.equalizer.normalized().enabled) {
            stringResource(Res.string.common_enabled)
        } else {
            stringResource(Res.string.common_off)
        }
        NaviampPlaybackSettingsSection.DjBuilder -> playbackSettings.radioDjs.size.takeIf { it > 0 }?.let {
            stringResource(Res.string.settings_source_saved_count, it)
        }
    }

private fun playbackSettingsSections(
    showReplayGain: Boolean,
    showCrossfade: Boolean,
): List<NaviampPlaybackSettingsSection> =
    buildList {
        add(NaviampPlaybackSettingsSection.AudioOutput)
        add(NaviampPlaybackSettingsSection.AudioQuality)
        if (showReplayGain) add(NaviampPlaybackSettingsSection.ReplayGain)
        if (showCrossfade) add(NaviampPlaybackSettingsSection.GaplessCrossfade)
        add(NaviampPlaybackSettingsSection.Equalizer)
        add(NaviampPlaybackSettingsSection.DjBuilder)
    }

@Composable
private fun AudioDeviceSettings(
    colors: NaviampColors,
    playbackSettings: PlaybackSettings,
    devices: List<AudioOutputDevice>,
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
) {
    val normalizedDevices = devices.mapNotNull { it.normalized() }
    val selected = playbackSettings.outputDevice.normalized()
    val selectedDevice = normalizedDevices.firstOrNull { it.id == selected.deviceId }
    val pinnedUnavailable = selected.mode == AudioOutputDeviceMode.Pinned &&
        selectedDevice?.isEnabled != true

    SelectableSettingsRow(
        title = stringResource(Res.string.common_default),
        subtitle = stringResource(Res.string.settings_output_default_subtitle),
        colors = colors,
        selected = selected.mode == AudioOutputDeviceMode.FollowSystem,
    ) {
        onPlaybackSettingsChanged(
            playbackSettings.copy(outputDevice = AudioOutputDevicePreference()),
        )
    }
    normalizedDevices
        .filter { it.isEnabled && !it.isSyntheticDefaultOutputDevice() }
        .forEach { device ->
            val deviceSelected = selected.mode == AudioOutputDeviceMode.Pinned && selected.deviceId == device.id
            SelectableSettingsRow(
                title = device.outputDeviceDisplayName(),
                subtitle = device.outputDeviceSubtitle(),
                colors = colors,
                selected = deviceSelected,
            ) {
                onPlaybackSettingsChanged(
                    playbackSettings.copy(
                        outputDevice = AudioOutputDevicePreference(
                            mode = AudioOutputDeviceMode.Pinned,
                            deviceId = device.id,
                            deviceName = device.name,
                        ).normalized(),
                    ),
                )
            }
        }
    if (pinnedUnavailable) {
        Text(
            stringResource(
                Res.string.settings_output_pinned_unavailable,
                selected.deviceName ?: selected.deviceId.orEmpty(),
            ),
            color = colors.secondaryText,
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun AudioOutputSettings(
    colors: NaviampColors,
    playbackSettings: PlaybackSettings,
    devices: List<AudioOutputDevice>,
    supportsAudioDeviceSelection: Boolean,
    supportsStereoDownmix: Boolean,
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
    onBack: () -> Unit,
) {
    var selectedPage by rememberSaveable { mutableStateOf<AudioOutputSettingsPage?>(null) }
    NaviampSystemBackHandler(enabled = true) {
        if (selectedPage == null) onBack() else selectedPage = null
    }
    var pendingStrictCrossfadeConfirmation by remember { mutableStateOf(false) }
    SettingsSubsectionHeader(
        title = when (selectedPage) {
            AudioOutputSettingsPage.AudioDevice -> stringResource(Res.string.settings_playback_device_title)
            AudioOutputSettingsPage.SampleRateMatching -> stringResource(Res.string.settings_sample_rate_matching_title)
            AudioOutputSettingsPage.SampleRateConverter -> stringResource(Res.string.settings_sample_rate_converter_title)
            null -> stringResource(Res.string.settings_playback_output_title)
        },
        subtitle = when (selectedPage) {
            AudioOutputSettingsPage.AudioDevice -> stringResource(Res.string.settings_playback_device_subtitle)
            AudioOutputSettingsPage.SampleRateMatching -> stringResource(Res.string.settings_sample_rate_matching_subtitle)
            AudioOutputSettingsPage.SampleRateConverter -> stringResource(Res.string.settings_sample_rate_converter_subtitle)
            null -> stringResource(Res.string.settings_playback_output_subtitle)
        },
        colors = colors,
    ) {
        if (selectedPage == null) onBack() else selectedPage = null
    }
    when (selectedPage) {
        AudioOutputSettingsPage.AudioDevice -> AudioDeviceSettings(
            colors = colors,
            playbackSettings = playbackSettings,
            devices = devices,
            onPlaybackSettingsChanged = onPlaybackSettingsChanged,
        )
        AudioOutputSettingsPage.SampleRateMatching -> SampleRateMatching.entries.forEach { mode ->
            SelectableSettingsRow(
                title = televisionSampleRateLabel(mode),
                subtitle = televisionSampleRateSubtitle(mode),
                colors = colors,
                selected = playbackSettings.sampleRateMatching == mode,
            ) {
                if (
                    mode == SampleRateMatching.Strict &&
                    playbackSettings.sampleRateMatching != SampleRateMatching.Strict &&
                    playbackSettings.crossfadeDurationSeconds > 0
                ) {
                    pendingStrictCrossfadeConfirmation = true
                } else {
                    onPlaybackSettingsChanged(playbackSettings.copy(sampleRateMatching = mode))
                }
            }
        }
        AudioOutputSettingsPage.SampleRateConverter -> SampleRateConverter.entries.forEach { converter ->
            SelectableSettingsRow(
                title = converter.settingsLabel(),
                subtitle = converter.settingsSubtitle(),
                colors = colors,
                selected = playbackSettings.sampleRateConverter == converter,
            ) {
                onPlaybackSettingsChanged(playbackSettings.copy(sampleRateConverter = converter))
            }
        }
        null -> {
            if (supportsAudioDeviceSelection) {
                SettingsRow(
                    title = stringResource(Res.string.settings_playback_device_title),
                    subtitle = stringResource(Res.string.settings_playback_device_subtitle),
                    colors = colors,
                    value = playbackSettings.outputDevice.outputSummary(),
                ) { selectedPage = AudioOutputSettingsPage.AudioDevice }
            }
            SettingsRow(
                title = stringResource(Res.string.settings_sample_rate_matching_title),
                subtitle = stringResource(Res.string.settings_sample_rate_matching_subtitle),
                colors = colors,
                value = televisionSampleRateLabel(playbackSettings.sampleRateMatching),
            ) { selectedPage = AudioOutputSettingsPage.SampleRateMatching }
            SettingsRow(
                title = stringResource(Res.string.settings_sample_rate_converter_title),
                subtitle = stringResource(Res.string.settings_sample_rate_converter_subtitle),
                colors = colors,
                value = playbackSettings.sampleRateConverter.settingsLabel(),
            ) { selectedPage = AudioOutputSettingsPage.SampleRateConverter }
            if (supportsStereoDownmix) SettingsCheckboxRow(
                colors = colors,
                checked = playbackSettings.stereoDownmixEnabled,
                label = stringResource(Res.string.settings_stereo_downmix_title),
                subtitle = stringResource(Res.string.settings_stereo_downmix_subtitle),
            ) { enabled ->
                onPlaybackSettingsChanged(playbackSettings.copy(stereoDownmixEnabled = enabled))
            }
        }
    }
    if (pendingStrictCrossfadeConfirmation) {
        NaviampPopupPresence()
        NaviampAlertDialog(
            onDismissRequest = { pendingStrictCrossfadeConfirmation = false },
            title = { Text(stringResource(Res.string.settings_sample_rate_matching_strict_crossfade_title)) },
            text = { Text(stringResource(Res.string.settings_sample_rate_matching_strict_crossfade_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingStrictCrossfadeConfirmation = false
                        onPlaybackSettingsChanged(
                            playbackSettings.copy(
                                sampleRateMatching = SampleRateMatching.Strict,
                                crossfadeDurationSeconds = 0,
                            ),
                        )
                    },
                ) {
                    Text(stringResource(Res.string.settings_sample_rate_matching_strict_crossfade_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingStrictCrossfadeConfirmation = false }) {
                    Text(stringResource(Res.string.common_cancel))
                }
            },
        )
    }
}

private enum class AudioOutputSettingsPage {
    AudioDevice,
    SampleRateMatching,
    SampleRateConverter,
}

@Composable
private fun AudioOutputDevicePreference.outputSummary(): String =
    normalized().let { preference ->
        when (preference.mode) {
            AudioOutputDeviceMode.FollowSystem -> stringResource(Res.string.common_default)
            AudioOutputDeviceMode.Pinned -> preference.deviceName ?: stringResource(Res.string.settings_output_pinned)
        }
    }

@Composable
private fun AudioOutputDevice.outputDeviceSubtitle(): String =
    buildList {
        if (isInitialized) add(stringResource(Res.string.common_active))
        add(if (isEnabled) stringResource(Res.string.common_available) else stringResource(Res.string.common_unavailable))
    }.joinToString(" / ")

@Composable
private fun AudioOutputDevice.outputDeviceDisplayName(): String =
    if (isDefault && name.equals("Default", ignoreCase = true)) {
        stringResource(Res.string.settings_output_system_default_device)
    } else {
        name
    }

private fun AudioOutputDevice.isSyntheticDefaultOutputDevice(): Boolean =
    isDefault && name.equals("Default", ignoreCase = true)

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
    selectedLabel: String = stringResource(Res.string.settings_selected_label),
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
                selectedLabel,
                color = if (enabled) colors.primaryText else colors.mutedText,
                fontSize = SettingsDetailRowSubtitleSize,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 10.dp),
            )
        }
    }
}

@Composable
private fun StreamQualityPreference.summaryLabel(): String =
    normalized().let { quality ->
        when (quality.mode) {
            StreamQualityMode.Original -> stringResource(Res.string.settings_quality_maximum)
            StreamQualityMode.Transcode -> "${quality.codec.label} ${stringResource(Res.string.settings_quality_kbps, quality.bitrateKbps)}"
        }
    }

@Composable
private fun PlaybackSettings.fadeSummary(): String =
    when {
        crossfadeDurationSeconds > 0 -> stringResource(Res.string.settings_seconds_short, crossfadeDurationSeconds)
        gaplessEnabled -> stringResource(Res.string.settings_gapless_title)
        else -> stringResource(Res.string.common_off)
    }

@Composable
private fun PlaybackOptionRow(
    colors: NaviampColors,
    title: String,
    subtitle: String,
    value: String? = null,
    onClick: () -> Unit,
) {
    SettingsRow(title = title, subtitle = subtitle, colors = colors, value = value, onClick = onClick)
}

@Composable
private fun PlaybackToggleRow(
    colors: NaviampColors,
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    SettingsCheckboxRow(
        colors = colors,
        checked = checked,
        enabled = enabled,
        label = title,
        subtitle = subtitle,
        onCheckedChange = onCheckedChange,
    )
}

@Composable
private fun QualityValueRow(
    colors: NaviampColors,
    title: String,
    subtitle: String,
    preference: StreamQualityPreference,
    onPreferenceChanged: (StreamQualityPreference) -> Unit,
) {
    val normalized = preference.normalized()
    PlaybackOptionRow(
        colors = colors,
        title = title,
        subtitle = subtitle,
        value = normalized.summaryLabel(),
    ) {
        val updated = when (normalized.mode) {
            StreamQualityMode.Original -> normalized.copy(mode = StreamQualityMode.Transcode)
            StreamQualityMode.Transcode -> normalized.copy(mode = StreamQualityMode.Original)
        }
        onPreferenceChanged(updated.normalized())
    }
}

@Composable
private fun QualityBitrateOptions(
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
            subtitle = stringResource(Res.string.settings_quality_convert_to, codec.label),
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
private fun SettingsSubsectionHeader(
    title: String,
    subtitle: String,
    colors: NaviampColors,
    onBack: () -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(34.dp)) {
            Icon(NaviampIcons.Back, contentDescription = stringResource(Res.string.common_back), tint = colors.primaryText)
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, color = colors.primaryText, fontSize = SettingsDetailTitleSize, fontWeight = FontWeight.Bold)
            Text(subtitle, color = colors.secondaryText, fontSize = SettingsDetailSubtitleSize, lineHeight = SettingsDetailRowSubtitleLineHeight)
        }
    }
}

@Composable
private fun ReplayGainSettings(
    colors: NaviampColors,
    playbackSettings: PlaybackSettings,
    supportsReplayGain: Boolean,
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
) {
    var preampOpen by remember { mutableStateOf(false) }
    var replayGainModeOpen by remember { mutableStateOf(false) }
    if (replayGainModeOpen) {
        SettingsSubsectionHeader(
            stringResource(Res.string.settings_replay_gain_title),
            stringResource(Res.string.settings_playback_loudness_subtitle),
            colors,
        ) {
            replayGainModeOpen = false
        }
        ReplayGainMode.entries.forEach { mode ->
            SelectableSettingsRow(
                colors = colors,
                title = televisionReplayGainLabel(mode),
                subtitle = mode.replayGainSubtitle(),
                selected = playbackSettings.replayGainMode == mode,
                enabled = supportsReplayGain,
            ) {
                onPlaybackSettingsChanged(playbackSettings.copy(replayGainMode = mode))
            }
        }
        return
    }
    if (preampOpen) {
        SettingsSubsectionHeader(
            stringResource(Res.string.settings_replay_gain_preamp_title),
            stringResource(Res.string.settings_replay_gain_preamp_subtitle),
            colors,
        ) { preampOpen = false }
        PreampDbOptions.forEach { gain ->
            SelectableSettingsRow(
                colors = colors,
                title = gain.preampLabel(),
                subtitle = if (gain == 0f) stringResource(Res.string.common_default) else null,
                selected = kotlin.math.abs(playbackSettings.replayGainPreampDb - gain) < 0.05f,
                enabled = supportsReplayGain,
            ) {
                onPlaybackSettingsChanged(playbackSettings.copy(replayGainPreampDb = gain))
            }
        }
        return
    }

    SettingsRow(
        title = stringResource(Res.string.settings_replay_gain_title),
        subtitle = playbackSettings.replayGainMode.replayGainSubtitle(),
        colors = colors,
        value = televisionReplayGainLabel(playbackSettings.replayGainMode),
        enabled = supportsReplayGain,
    ) {
        replayGainModeOpen = true
    }
    SettingsRow(
        title = stringResource(Res.string.settings_replay_gain_preamp_title),
        subtitle = stringResource(Res.string.settings_replay_gain_preamp_row_subtitle),
        colors = colors,
        value = playbackSettings.replayGainPreampDb.preampLabel(),
        enabled = supportsReplayGain,
    ) {
        preampOpen = true
    }
    SettingsCheckboxRow(
        colors = colors,
        checked = playbackSettings.replayGainInspectorEnabled,
        enabled = supportsReplayGain,
        label = stringResource(Res.string.settings_replay_gain_inspector),
        subtitle = stringResource(Res.string.settings_replay_gain_inspector_subtitle),
        onCheckedChange = { enabled ->
            onPlaybackSettingsChanged(playbackSettings.copy(replayGainInspectorEnabled = enabled))
        },
    )
}

@Composable
private fun GaplessCrossfadeSettings(
    colors: NaviampColors,
    playbackSettings: PlaybackSettings,
    supportsGapless: Boolean,
    supportsCrossfade: Boolean,
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
) {
    var crossfadeOpen by remember { mutableStateOf(false) }
    var sleepTimerFadeOpen by remember { mutableStateOf(false) }
    var albumPlaybackOpen by remember { mutableStateOf(false) }
    var pendingCrossfadeDurationForStrict by remember { mutableStateOf<Int?>(null) }
    if (sleepTimerFadeOpen) {
        SettingsSubsectionHeader(
            stringResource(Res.string.settings_sleep_timer_fade_title),
            stringResource(Res.string.settings_sleep_timer_fade_subtitle),
            colors,
        ) { sleepTimerFadeOpen = false }
        SleepTimerFadeMinuteOptions.forEach { minutes ->
            SelectableSettingsRow(
                colors = colors,
                title = sleepTimerFadeLabel(minutes),
                subtitle = if (minutes == 0) stringResource(Res.string.settings_sleep_timer_fade_off_subtitle) else null,
                selected = playbackSettings.sleepTimerFadeMinutes == minutes,
            ) {
                onPlaybackSettingsChanged(playbackSettings.copy(sleepTimerFadeMinutes = minutes))
            }
        }
        return
    }
    if (crossfadeOpen) {
        SettingsSubsectionHeader(
            stringResource(Res.string.settings_crossfade_title),
            stringResource(Res.string.settings_crossfade_subtitle),
            colors,
        ) { crossfadeOpen = false }
        CrossfadeDurationOptions.forEach { seconds ->
            SelectableSettingsRow(
                colors = colors,
                title = if (seconds == 0) stringResource(Res.string.common_off) else stringResource(Res.string.settings_seconds_count, seconds),
                subtitle = if (seconds == 0) stringResource(Res.string.settings_crossfade_off_subtitle) else null,
                selected = playbackSettings.crossfadeDurationSeconds == seconds,
                enabled = supportsCrossfade || seconds == 0,
            ) {
                if (seconds > 0 && playbackSettings.sampleRateMatching == SampleRateMatching.Strict) {
                    pendingCrossfadeDurationForStrict = seconds
                } else {
                    onPlaybackSettingsChanged(
                        playbackSettings.copy(
                            crossfadeDurationSeconds = seconds,
                            gaplessEnabled = if (seconds > 0) false else playbackSettings.gaplessEnabled,
                        ),
                    )
                }
            }
        }
        pendingCrossfadeDurationForStrict?.let { seconds ->
            NaviampPopupPresence()
            NaviampAlertDialog(
                onDismissRequest = { pendingCrossfadeDurationForStrict = null },
                title = { Text(stringResource(Res.string.settings_crossfade_strict_rate_matching_title)) },
                text = { Text(stringResource(Res.string.settings_crossfade_strict_rate_matching_message)) },
                confirmButton = {
                    Row {
                        TextButton(
                            onClick = {
                                pendingCrossfadeDurationForStrict = null
                                onPlaybackSettingsChanged(
                                    playbackSettings.copy(
                                        sampleRateMatching = SampleRateMatching.Disabled,
                                        crossfadeDurationSeconds = seconds,
                                        gaplessEnabled = false,
                                    ),
                                )
                            },
                        ) {
                            Text(stringResource(Res.string.settings_crossfade_strict_rate_matching_disabled))
                        }
                        TextButton(
                            onClick = {
                                pendingCrossfadeDurationForStrict = null
                                onPlaybackSettingsChanged(
                                    playbackSettings.copy(
                                        sampleRateMatching = SampleRateMatching.Smart,
                                        crossfadeDurationSeconds = seconds,
                                        gaplessEnabled = false,
                                    ),
                                )
                            },
                        ) {
                            Text(stringResource(Res.string.settings_crossfade_strict_rate_matching_smart))
                        }
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingCrossfadeDurationForStrict = null }) {
                        Text(stringResource(Res.string.common_cancel))
                    }
                },
            )
        }
        return
    }
    SettingsCheckboxRow(
        colors = colors,
        checked = playbackSettings.gaplessEnabled && playbackSettings.crossfadeDurationSeconds == 0,
        enabled = supportsGapless,
        label = stringResource(Res.string.settings_gapless_title),
        subtitle = stringResource(Res.string.settings_gapless_subtitle),
        onCheckedChange = { enabled ->
            onPlaybackSettingsChanged(
                playbackSettings.copy(
                    gaplessEnabled = enabled,
                    crossfadeDurationSeconds = if (enabled) 0 else playbackSettings.crossfadeDurationSeconds,
                ),
            )
        },
    )
    SettingsRow(
        title = stringResource(Res.string.settings_crossfade_title),
        subtitle = stringResource(Res.string.settings_crossfade_subtitle),
        colors = colors,
        value = if (playbackSettings.crossfadeDurationSeconds == 0) {
            stringResource(Res.string.common_off)
        } else {
            stringResource(Res.string.settings_seconds_short, playbackSettings.crossfadeDurationSeconds)
        },
        enabled = supportsCrossfade,
    ) {
        crossfadeOpen = true
    }
    SettingsRow(
        title = stringResource(Res.string.settings_album_playback_title),
        subtitle = stringResource(Res.string.settings_album_playback_subtitle),
        colors = colors,
        value = albumPlaybackDefaultsSummary(playbackSettings.albumDefaults),
    ) {
        albumPlaybackOpen = true
    }
    if (albumPlaybackOpen) {
        AlbumPlaybackDefaultsDialog(
            colors = colors,
            playbackSettings = playbackSettings,
            onPlaybackSettingsChanged = onPlaybackSettingsChanged,
            onDismissRequest = { albumPlaybackOpen = false },
        )
    }
    SettingsRow(
        title = stringResource(Res.string.settings_sleep_timer_fade_title),
        subtitle = stringResource(Res.string.settings_sleep_timer_fade_subtitle),
        colors = colors,
        value = sleepTimerFadeLabel(playbackSettings.sleepTimerFadeMinutes),
    ) {
        sleepTimerFadeOpen = true
    }
}

@Composable
internal fun sleepTimerFadeLabel(minutes: Int): String =
    if (minutes == 0) stringResource(Res.string.common_off) else stringResource(Res.string.settings_minutes_short, minutes)

@Composable
private fun PlayerExperienceSettings(
    colors: NaviampColors,
    interfaceSettings: InterfaceSettings,
    playbackSettings: PlaybackSettings,
    cacheSettings: CacheSettings,
    showSoftwareVolumePreference: Boolean,
    supportsResumeOnOutputReconnect: Boolean,
    onInterfaceSettingsChanged: (InterfaceSettings) -> Unit,
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
    onCacheSettingsChanged: (CacheSettings) -> Unit,
) {
    var selectedPage by rememberSaveable { mutableStateOf<PlayerBehaviorPage?>(null) }

    selectedPage?.let { page ->
        SettingsSubsectionHeader(page.title(), page.subtitle(), colors) { selectedPage = null }
        when (page) {
            PlayerBehaviorPage.PreviousClick -> PreviousButtonBehavior.entries.forEach { behavior ->
                SelectableSettingsRow(
                    colors = colors,
                    title = behavior.label(),
                    subtitle = behavior.previousButtonSubtitle(),
                    selected = playbackSettings.previousButtonBehavior == behavior,
                ) {
                    onPlaybackSettingsChanged(playbackSettings.copy(previousButtonBehavior = behavior))
                }
            }
            PlayerBehaviorPage.UpNextSelection -> UpNextSelectionBehavior.entries.forEach { behavior ->
                SelectableSettingsRow(
                    colors = colors,
                    title = behavior.label(),
                    subtitle = behavior.upNextSelectionSubtitle(),
                    selected = playbackSettings.upNextSelectionBehavior == behavior,
                ) {
                    onPlaybackSettingsChanged(playbackSettings.copy(upNextSelectionBehavior = behavior))
                }
            }
            PlayerBehaviorPage.AlbumYear -> NowPlayingAlbumYearPreference.entries.forEach { preference ->
                SelectableSettingsRow(
                    colors = colors,
                    title = preference.label(),
                    subtitle = preference.subtitle(),
                    selected = interfaceSettings.normalized().nowPlaying.albumYearPreference == preference,
                ) {
                    val normalized = interfaceSettings.normalized()
                    onInterfaceSettingsChanged(
                        normalized.copy(nowPlaying = normalized.nowPlaying.copy(albumYearPreference = preference)),
                    )
                }
            }
            PlayerBehaviorPage.Waveforms -> WaveformSettings(
                colors = colors,
                cacheSettings = cacheSettings,
                onCacheSettingsChanged = onCacheSettingsChanged,
            )
        }
        return
    }

    SettingsCheckboxRow(
        colors = colors,
        checked = playbackSettings.removePlayedTracksFromQueue,
        label = stringResource(Res.string.settings_player_remove_played),
        subtitle = stringResource(Res.string.settings_player_remove_played_subtitle),
        onCheckedChange = { enabled ->
            onPlaybackSettingsChanged(playbackSettings.copy(removePlayedTracksFromQueue = enabled))
        },
    )
    if (supportsResumeOnOutputReconnect) SettingsCheckboxRow(
        colors = colors,
        checked = playbackSettings.resumeOnOutputReconnect,
        label = stringResource(Res.string.settings_player_resume_on_reconnect),
        subtitle = stringResource(Res.string.settings_player_resume_on_reconnect_subtitle,
            app.naviamp.domain.playback.OutputReconnectResumeWindowMinutes),
        onCheckedChange = { enabled ->
            onPlaybackSettingsChanged(playbackSettings.copy(resumeOnOutputReconnect = enabled))
        },
    )
    SettingsRow(
        title = PlayerBehaviorPage.PreviousClick.title(),
        subtitle = PlayerBehaviorPage.PreviousClick.subtitle(),
        colors = colors,
        value = playbackSettings.previousButtonBehavior.label(),
    ) {
        selectedPage = PlayerBehaviorPage.PreviousClick
    }
    SettingsRow(
        title = PlayerBehaviorPage.UpNextSelection.title(),
        subtitle = PlayerBehaviorPage.UpNextSelection.subtitle(),
        colors = colors,
        value = playbackSettings.upNextSelectionBehavior.label(),
    ) {
        selectedPage = PlayerBehaviorPage.UpNextSelection
    }
    NowPlayingDisplaySettings(
        colors = colors,
        interfaceSettings = interfaceSettings,
        showSoftwareVolumePreference = showSoftwareVolumePreference,
        onAlbumYearPreferenceClick = { selectedPage = PlayerBehaviorPage.AlbumYear },
        onInterfaceSettingsChanged = onInterfaceSettingsChanged,
    )
    SettingsRow(
        title = PlayerBehaviorPage.Waveforms.title(),
        subtitle = PlayerBehaviorPage.Waveforms.subtitle(),
        colors = colors,
        value = if (cacheSettings.normalized().waveformsEnabled) {
            stringResource(Res.string.common_enabled)
        } else {
            stringResource(Res.string.common_off)
        },
    ) {
        selectedPage = PlayerBehaviorPage.Waveforms
    }
}

private enum class PlayerBehaviorPage {
    PreviousClick,
    UpNextSelection,
    AlbumYear,
    Waveforms,
}

@Composable
private fun PlayerBehaviorPage.title(): String =
    when (this) {
        PlayerBehaviorPage.PreviousClick -> stringResource(Res.string.settings_player_previous_click_title)
        PlayerBehaviorPage.UpNextSelection -> stringResource(Res.string.settings_player_up_next_title)
        PlayerBehaviorPage.AlbumYear -> stringResource(Res.string.settings_now_playing_year_title)
        PlayerBehaviorPage.Waveforms -> stringResource(Res.string.settings_experience_waveforms_title)
    }

@Composable
private fun PlayerBehaviorPage.subtitle(): String =
    when (this) {
        PlayerBehaviorPage.PreviousClick -> stringResource(Res.string.settings_player_previous_click_subtitle)
        PlayerBehaviorPage.UpNextSelection -> stringResource(Res.string.settings_player_up_next_subtitle)
        PlayerBehaviorPage.AlbumYear -> stringResource(Res.string.settings_now_playing_year_subtitle)
        PlayerBehaviorPage.Waveforms -> stringResource(Res.string.settings_experience_waveforms_subtitle)
    }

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
private fun NowPlayingAlbumYearPreference.label(): String = when (this) {
    NowPlayingAlbumYearPreference.Original -> stringResource(Res.string.settings_now_playing_year_original)
    NowPlayingAlbumYearPreference.Release -> stringResource(Res.string.settings_now_playing_year_release)
}

@Composable
private fun NowPlayingAlbumYearPreference.subtitle(): String = when (this) {
    NowPlayingAlbumYearPreference.Original -> stringResource(Res.string.settings_now_playing_year_original_subtitle)
    NowPlayingAlbumYearPreference.Release -> stringResource(Res.string.settings_now_playing_year_release_subtitle)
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
private fun RadioDjSettingsSection(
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
                    subtitle = stringResource(Res.string.settings_radio_edit_dj_subtitle),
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
private fun LyricsSettings(
    colors: NaviampColors,
    playbackSettings: PlaybackSettings,
    showLrclibLyrics: Boolean,
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
) {
    var showSearchOrder by remember { mutableStateOf(false) }
    var showDownloadTimingPreference by remember { mutableStateOf(false) }
    var showDisplayTimingPreference by remember { mutableStateOf(false) }
    if (showDownloadTimingPreference) {
        SettingsSubsectionHeader(
            title = stringResource(Res.string.settings_lyrics_download_timing),
            subtitle = stringResource(Res.string.settings_lyrics_download_timing_subtitle),
            colors = colors,
        ) {
            showDownloadTimingPreference = false
        }
        LyricsTimingSettings(
            colors = colors,
            selected = playbackSettings.effectiveLyricsTimingPreference(),
            onSelected = { preference ->
                onPlaybackSettingsChanged(
                    playbackSettings.copy(
                        lyricsTimingPreference = preference,
                        preferSyncedLyrics = false,
                        preferWordSyncedLyrics = false,
                    ),
                )
            },
        )
        return
    }
    if (showDisplayTimingPreference) {
        SettingsSubsectionHeader(
            title = stringResource(Res.string.settings_lyrics_display_timing),
            subtitle = stringResource(Res.string.settings_lyrics_display_timing_subtitle),
            colors = colors,
        ) {
            showDisplayTimingPreference = false
        }
        LyricsDisplayTimingSettings(
            colors = colors,
            selected = playbackSettings.lyricsDisplayPreference,
            onSelected = { preference ->
                onPlaybackSettingsChanged(playbackSettings.copy(lyricsDisplayPreference = preference))
            },
        )
        return
    }
    if (showSearchOrder) {
        SettingsSubsectionHeader(
            title = stringResource(Res.string.settings_lyrics_search_order),
            subtitle = stringResource(Res.string.settings_lyrics_search_order_subtitle),
            colors = colors,
        ) {
            showSearchOrder = false
        }
        LyricsSearchOrderSettings(
            colors = colors,
            order = playbackSettings.lyricsSearchOrder.normalizedLyricsSearchOrder(),
            onOrderChanged = { order ->
                onPlaybackSettingsChanged(playbackSettings.copy(lyricsSearchOrder = order))
            },
        )
        return
    }

    if (showLrclibLyrics) {
        SettingsCheckboxRow(
            colors = colors,
            checked = playbackSettings.lrclibLyricsEnabled,
            label = stringResource(Res.string.settings_lyrics_download),
            subtitle = stringResource(Res.string.settings_lyrics_download_subtitle),
            onCheckedChange = { enabled ->
                onPlaybackSettingsChanged(playbackSettings.copy(lrclibLyricsEnabled = enabled))
            },
        )
    }
    SettingsRow(
        title = stringResource(Res.string.settings_lyrics_download_timing),
        subtitle = stringResource(Res.string.settings_lyrics_download_timing_subtitle),
        colors = colors,
        value = playbackSettings.effectiveLyricsTimingPreference().label(),
    ) { showDownloadTimingPreference = true }
    SettingsRow(
        title = stringResource(Res.string.settings_lyrics_display_timing),
        subtitle = stringResource(Res.string.settings_lyrics_display_timing_subtitle),
        colors = colors,
        value = playbackSettings.lyricsDisplayPreference.label(),
    ) { showDisplayTimingPreference = true }
    SettingsRow(
        title = stringResource(Res.string.settings_lyrics_search_order),
        subtitle = stringResource(Res.string.settings_lyrics_search_order_subtitle),
        colors = colors,
        value = playbackSettings.lyricsSearchOrder.normalizedLyricsSearchOrder()
            .map { source -> source.label() }
            .joinToString(", "),
    ) {
        showSearchOrder = true
    }
}

@Composable
private fun LyricsDisplayTimingSettings(
    colors: NaviampColors,
    selected: LyricsDisplayPreference,
    onSelected: (LyricsDisplayPreference) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        LyricsDisplayPreference.entries.forEach { preference ->
            SettingsRow(
                title = preference.label(),
                subtitle = preference.subtitle(),
                colors = colors,
                value = stringResource(Res.string.settings_selected_label).takeIf { preference == selected },
            ) { onSelected(preference) }
        }
    }
}

@Composable
private fun LyricsDisplayPreference.label(): String = when (this) {
    LyricsDisplayPreference.MatchDownload -> stringResource(Res.string.settings_lyrics_display_match_download)
    LyricsDisplayPreference.Plain -> stringResource(Res.string.settings_lyrics_timing_plain)
    LyricsDisplayPreference.LineSynced -> stringResource(Res.string.settings_lyrics_timing_synced)
    LyricsDisplayPreference.WordSynced -> stringResource(Res.string.settings_lyrics_timing_word)
}

@Composable
private fun LyricsDisplayPreference.subtitle(): String = when (this) {
    LyricsDisplayPreference.MatchDownload -> stringResource(Res.string.settings_lyrics_display_match_download_subtitle)
    LyricsDisplayPreference.Plain -> stringResource(Res.string.settings_lyrics_display_plain_subtitle)
    LyricsDisplayPreference.LineSynced -> stringResource(Res.string.settings_lyrics_display_synced_subtitle)
    LyricsDisplayPreference.WordSynced -> stringResource(Res.string.settings_lyrics_display_word_subtitle)
}

@Composable
private fun LyricsTimingSettings(
    colors: NaviampColors,
    selected: LyricsTimingPreference,
    onSelected: (LyricsTimingPreference) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        LyricsTimingPreference.entries.forEach { preference ->
            SettingsRow(
                title = preference.label(),
                subtitle = preference.subtitle(),
                colors = colors,
                value = stringResource(Res.string.settings_selected_label).takeIf { preference == selected },
            ) { onSelected(preference) }
        }
    }
}

@Composable
private fun LyricsTimingPreference.label(): String = when (this) {
    LyricsTimingPreference.FirstAvailable -> stringResource(Res.string.settings_lyrics_timing_first)
    LyricsTimingPreference.Plain -> stringResource(Res.string.settings_lyrics_timing_plain)
    LyricsTimingPreference.LineSynced -> stringResource(Res.string.settings_lyrics_timing_synced)
    LyricsTimingPreference.WordSynced -> stringResource(Res.string.settings_lyrics_timing_word)
}

@Composable
private fun LyricsTimingPreference.subtitle(): String = when (this) {
    LyricsTimingPreference.FirstAvailable -> stringResource(Res.string.settings_lyrics_timing_first_subtitle)
    LyricsTimingPreference.Plain -> stringResource(Res.string.settings_lyrics_timing_plain_subtitle)
    LyricsTimingPreference.LineSynced -> stringResource(Res.string.settings_lyrics_timing_synced_subtitle)
    LyricsTimingPreference.WordSynced -> stringResource(Res.string.settings_lyrics_timing_word_subtitle)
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
private fun LyricsSourcePreference.label(): String =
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
) {
    RadioSimilarityChoices(colors, playbackSettings, supportsSonicSimilarity, onPlaybackSettingsChanged)
    Column(Modifier.fillMaxWidth().padding(horizontal = SettingsRowHorizontalPadding)) {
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
        SettingsCheckboxRow(
            colors = colors,
            checked = playbackSettings.sonicAutoplayEnabled,
            label = stringResource(Res.string.settings_related_sonic_autoplay),
            subtitle = stringResource(Res.string.settings_related_sonic_autoplay_subtitle),
            onCheckedChange = { enabled ->
                onPlaybackSettingsChanged(playbackSettings.copy(sonicAutoplayEnabled = enabled))
            },
        )
        Column(Modifier.fillMaxWidth().padding(horizontal = SettingsRowHorizontalPadding)) {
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
    NaviampSimilarityTestContent(colors, similarityTest, onTestSimilarity, radioDiagnostics)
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
                title = stringResource(if (sonic) Res.string.settings_related_sonic_similarity else Res.string.radio_instant_mix),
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

@Composable
fun NaviampDebugPlaybackSettingsSection(
    colors: NaviampColors,
    playbackSettings: PlaybackSettings,
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
) {
    SettingsCheckboxRow(
        colors = colors,
        checked = playbackSettings.debugLoggingEnabled,
        label = stringResource(Res.string.settings_debug_logging),
        onCheckedChange = { enabled ->
            onPlaybackSettingsChanged(playbackSettings.copy(debugLoggingEnabled = enabled))
        },
    )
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
    var profileDialogOpen by remember { mutableStateOf(false) }
    var profileName by remember(equalizer.profileId, activeProfile?.name) {
        mutableStateOf(activeProfile?.name.orEmpty())
    }
    selectedPage?.let { page ->
        SettingsSubsectionHeader(page.title(), page.subtitle(), colors) { selectedPage = null }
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
        subtitle = if (supportsEqualizer) {
            stringResource(Res.string.settings_equalizer_enable_subtitle)
        } else {
            stringResource(Res.string.settings_equalizer_unavailable_subtitle)
        },
        onCheckedChange = { enabled ->
            onPlaybackSettingsChanged(
                playbackSettings.copy(equalizer = equalizer.copy(enabled = enabled).normalized()),
            )
        },
    )
    if (equalizer.savedProfiles.isNotEmpty()) {
        SettingsRow(
            title = stringResource(Res.string.settings_equalizer_saved_profile_title),
            subtitle = stringResource(Res.string.settings_equalizer_saved_profile_subtitle),
            colors = colors,
            value = activeProfile?.name ?: stringResource(Res.string.common_none),
            enabled = supportsEqualizer,
        ) {
            selectedPage = EqualizerSettingsPage.Profile
        }
    }
    SettingsRow(
        title = stringResource(Res.string.settings_equalizer_preset_title),
        subtitle = stringResource(Res.string.settings_equalizer_preset_subtitle),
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
private fun EqualizerSettingsPage.subtitle(): String =
    when (this) {
        EqualizerSettingsPage.Preset -> stringResource(Res.string.settings_equalizer_preset_subtitle)
        EqualizerSettingsPage.Profile -> stringResource(Res.string.settings_equalizer_saved_profile_subtitle)
    }

@Composable
internal fun StreamingQualitySettings(
    colors: NaviampColors,
    playbackSettings: PlaybackSettings,
    showMobileNetworkQuality: Boolean,
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
) {
    var selectedPage by rememberSaveable { mutableStateOf<StreamingQualitySettingsPage?>(null) }
    NaviampSystemBackHandler(enabled = selectedPage != null) { selectedPage = null }
    selectedPage?.let { page ->
        SettingsSubsectionHeader(page.title(), page.subtitle(), colors) { selectedPage = null }
        when (page) {
            StreamingQualitySettingsPage.Wifi -> QualityBitrateOptions(
                colors = colors,
                preference = playbackSettings.wifiStreamingQuality,
                onPreferenceChanged = { preference ->
                    onPlaybackSettingsChanged(playbackSettings.copy(wifiStreamingQuality = preference.normalized()))
                },
            )
            StreamingQualitySettingsPage.Mobile -> QualityBitrateOptions(
                colors = colors,
                preference = playbackSettings.mobileStreamingQuality,
                onPreferenceChanged = { preference ->
                    onPlaybackSettingsChanged(playbackSettings.copy(mobileStreamingQuality = preference.normalized()))
                },
            )
        }
        return
    }

    SettingsRow(
        title = stringResource(Res.string.settings_quality_wifi_title),
        subtitle = stringResource(Res.string.settings_quality_wifi_subtitle),
        colors = colors,
        value = playbackSettings.wifiStreamingQuality.summaryLabel(),
    ) {
        selectedPage = StreamingQualitySettingsPage.Wifi
    }
    if (showMobileNetworkQuality) {
        SettingsRow(
            title = stringResource(Res.string.settings_quality_mobile_title),
            subtitle = stringResource(Res.string.settings_quality_mobile_subtitle),
            colors = colors,
            value = playbackSettings.mobileStreamingQuality.summaryLabel(),
        ) {
            selectedPage = StreamingQualitySettingsPage.Mobile
        }
    }
    SettingsCheckboxRow(
        colors = colors,
        checked = playbackSettings.upgradeCachedAudioOnWifi,
        label = stringResource(Res.string.settings_quality_upgrade_cache_wifi_title),
        subtitle = stringResource(Res.string.settings_quality_upgrade_cache_wifi_subtitle),
        onCheckedChange = { enabled ->
            onPlaybackSettingsChanged(playbackSettings.copy(upgradeCachedAudioOnWifi = enabled))
        },
    )
}

private enum class StreamingQualitySettingsPage {
    Wifi,
    Mobile,
}

@Composable
private fun StreamingQualitySettingsPage.title(): String =
    when (this) {
        StreamingQualitySettingsPage.Wifi -> stringResource(Res.string.settings_quality_wifi_title)
        StreamingQualitySettingsPage.Mobile -> stringResource(Res.string.settings_quality_mobile_title)
    }

@Composable
private fun StreamingQualitySettingsPage.subtitle(): String =
    when (this) {
        StreamingQualitySettingsPage.Wifi -> stringResource(Res.string.settings_quality_wifi_subtitle)
        StreamingQualitySettingsPage.Mobile -> stringResource(Res.string.settings_quality_mobile_subtitle)
    }

@Composable
private fun DownloadQualitySettings(
    colors: NaviampColors,
    playbackSettings: PlaybackSettings,
    showMobileNetworkQuality: Boolean,
    downloadBytes: Long,
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
    onPlaybackSettingsChangedAndRedownload: (PlaybackSettings) -> Unit,
) {
    var pendingDownloadQualitySettings by remember { mutableStateOf<PlaybackSettings?>(null) }
    var savedFilesOpen by remember { mutableStateOf(false) }

    fun applyDownloadQuality(preference: StreamQualityPreference) {
        val updated = playbackSettings.copy(downloadQuality = preference.normalized())
        if (downloadBytes > 0L && preference.normalized() != playbackSettings.downloadQuality.normalized()) {
            pendingDownloadQualitySettings = updated
        } else {
            onPlaybackSettingsChanged(updated)
        }
    }

    if (savedFilesOpen) {
        SettingsSubsectionHeader(
            stringResource(Res.string.settings_downloads_saved_files_title),
            stringResource(Res.string.settings_downloads_saved_files_subtitle),
            colors,
        ) { savedFilesOpen = false }
        QualityBitrateOptions(
            colors = colors,
            preference = playbackSettings.downloadQuality,
            onPreferenceChanged = { preference -> applyDownloadQuality(preference) },
        )
    } else {
        SettingsSectionTitle(stringResource(Res.string.settings_downloads_title), colors)
        SettingsRow(
            title = stringResource(Res.string.settings_downloads_saved_files_title),
            subtitle = stringResource(Res.string.settings_downloads_saved_files_subtitle),
            colors = colors,
            value = playbackSettings.downloadQuality.summaryLabel(),
        ) {
            savedFilesOpen = true
        }
        if (showMobileNetworkQuality) {
            SettingsCheckboxRow(
                colors = colors,
                checked = playbackSettings.allowMobileDownloads,
                label = stringResource(Res.string.settings_downloads_mobile_data),
                onCheckedChange = { enabled ->
                    onPlaybackSettingsChanged(playbackSettings.copy(allowMobileDownloads = enabled))
                },
            )
        }
    }
    pendingDownloadQualitySettings?.let { pendingSettings ->
        NaviampPopupPresence()
        NaviampAlertDialog(
            onDismissRequest = { pendingDownloadQualitySettings = null },
            title = { Text(stringResource(Res.string.settings_downloads_change_quality_title)) },
            text = {
                Text(stringResource(Res.string.settings_downloads_change_quality_message))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDownloadQualitySettings = null
                        onPlaybackSettingsChanged(pendingSettings)
                    },
                ) {
                    Text(stringResource(Res.string.settings_downloads_keep_existing))
                }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            pendingDownloadQualitySettings = null
                            onPlaybackSettingsChangedAndRedownload(pendingSettings)
                        },
                    ) {
                        Text(stringResource(Res.string.settings_downloads_redownload))
                    }
                    TextButton(onClick = { pendingDownloadQualitySettings = null }) {
                        Text(stringResource(Res.string.common_cancel))
                    }
                }
            },
        )
    }
}

@Composable
private fun DownloadQualityChangeDialog(
    pendingSettings: PlaybackSettings,
    onDismiss: () -> Unit,
    onKeepExisting: () -> Unit,
    onRedownload: () -> Unit,
) {
    NaviampPopupPresence()
    NaviampAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.settings_downloads_change_quality_title)) },
        text = {
            Text(stringResource(Res.string.settings_downloads_change_quality_message))
        },
        confirmButton = {
            TextButton(onClick = onKeepExisting) {
                Text(stringResource(Res.string.settings_downloads_keep_existing))
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onRedownload) {
                    Text(stringResource(Res.string.settings_downloads_redownload))
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(Res.string.common_cancel))
                }
            }
        },
    )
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
private fun CompactSettingsSwitch(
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
    subtitle: String,
    colors: NaviampColors,
    value: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .padding(horizontal = SettingsRowHorizontalPadding)
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = SettingsDetailRowVerticalPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) colors.primaryText else colors.mutedText, fontSize = SettingsDetailRowTitleSize)
            Text(subtitle, color = colors.mutedText, fontSize = SettingsDetailRowSubtitleSize, lineHeight = SettingsDetailRowSubtitleLineHeight)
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

@Composable
private fun PreviousButtonBehavior.label(): String =
    when (this) {
        PreviousButtonBehavior.RestartThenPrevious -> stringResource(Res.string.settings_previous_restart_first)
        PreviousButtonBehavior.AlwaysPrevious -> stringResource(Res.string.settings_previous_always_previous)
    }

@Composable
private fun PreviousButtonBehavior.previousButtonSubtitle(): String =
    when (this) {
        PreviousButtonBehavior.RestartThenPrevious -> stringResource(Res.string.settings_previous_restart_first_subtitle)
        PreviousButtonBehavior.AlwaysPrevious -> stringResource(Res.string.settings_previous_always_previous_subtitle)
    }

@Composable
private fun UpNextSelectionBehavior.label(): String =
    when (this) {
        UpNextSelectionBehavior.MoveSelectedToCurrent -> stringResource(Res.string.settings_up_next_move_selected)
        UpNextSelectionBehavior.SkipToSelected -> stringResource(Res.string.settings_up_next_skip_selected)
    }

@Composable
private fun UpNextSelectionBehavior.upNextSelectionSubtitle(): String =
    when (this) {
        UpNextSelectionBehavior.MoveSelectedToCurrent -> stringResource(Res.string.settings_up_next_move_selected_subtitle)
        UpNextSelectionBehavior.SkipToSelected -> stringResource(Res.string.settings_up_next_skip_selected_subtitle)
    }

@Composable
private fun ReplayGainMode.replayGainSubtitle(): String =
    when (this) {
        ReplayGainMode.Off -> stringResource(Res.string.settings_replay_gain_off_description)
        ReplayGainMode.Track -> stringResource(Res.string.settings_replay_gain_track_description)
        ReplayGainMode.Album -> stringResource(Res.string.settings_replay_gain_album_description)
    }

private val StreamingCodec.label: String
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
private fun SampleRateConverter.settingsLabel(): String = when (this) {
    SampleRateConverter.Linear -> stringResource(Res.string.settings2_converter_linear)
    SampleRateConverter.Sinc8 -> stringResource(Res.string.settings2_converter_sinc, 8)
    SampleRateConverter.Sinc16 -> stringResource(Res.string.settings2_converter_sinc, 16)
    SampleRateConverter.Sinc32 -> stringResource(Res.string.settings2_converter_sinc, 32)
    SampleRateConverter.Sinc64 -> stringResource(Res.string.settings2_converter_sinc, 64)
}

@Composable
private fun SampleRateConverter.settingsSubtitle(): String = stringResource(when (this) {
    SampleRateConverter.Linear -> Res.string.settings2_converter_linear_subtitle
    SampleRateConverter.Sinc8 -> Res.string.settings2_converter_sinc8_subtitle
    SampleRateConverter.Sinc16 -> Res.string.settings2_converter_sinc16_subtitle
    SampleRateConverter.Sinc32 -> Res.string.settings2_converter_sinc32_subtitle
    SampleRateConverter.Sinc64 -> Res.string.settings2_converter_sinc64_subtitle
})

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

private fun Float.preampLabel(): String =
    when {
        this == 0f -> "0 dB"
        this % 1f == 0f -> "${toInt().signedLabel()} dB"
        else -> "${signedOneDecimalLabel()} dB"
    }

private val CrossfadeDurationOptions = listOf(0, 3, 5, 8, 12)
private val PreampDbOptions = listOf(6f, 5f, 4f, 3f, 2f, 1f, 0f, -1f, -2f, -3f, -4f, -5f, -6f, -9f, -12f)
internal val SettingsRowHorizontalPadding = 14.dp
private val SettingsDetailRowVerticalPadding = 4.dp
private val SettingsDetailItemSpacing = 4.dp
private val SettingsCategoryTitleSize = 17.sp
private val SettingsDetailTitleSize = 16.sp
private val SettingsDetailSubtitleSize = 11.sp
private val SettingsDetailRowTitleSize = 14.sp
private val SettingsDetailRowSubtitleSize = 11.sp
private val SettingsDetailRowSubtitleLineHeight = 13.sp
private val SettingsDetailTinyTextSize = 10.sp
private val SettingsSectionTitleSize = 13.sp
private const val NewRadioDjId = "__new_radio_dj__"
private val PrefetchDepthOptions = listOf(0, 3, 5, 10, 15, 25)
private val WaveformBucketCountOptions = listOf(
    MinWaveformBucketCount,
    DefaultWaveformBucketCount,
    250,
    320,
    400,
    MaxWaveformBucketCount,
)
private val AudioCacheBudgetOptions = listOf(
    DefaultAudioCacheBytes,
    512L * 1024L * 1024L,
    1L * 1024L * 1024L * 1024L,
    2L * 1024L * 1024L * 1024L,
    5L * 1024L * 1024L * 1024L,
    10L * 1024L * 1024L * 1024L,
    20L * 1024L * 1024L * 1024L,
)
private val DownloadBudgetOptions = listOf(
    DefaultDownloadStorageBytes,
    1L * 1024L * 1024L * 1024L,
    2L * 1024L * 1024L * 1024L,
    5L * 1024L * 1024L * 1024L,
    10L * 1024L * 1024L * 1024L,
    25L * 1024L * 1024L * 1024L,
    50L * 1024L * 1024L * 1024L,
    100L * 1024L * 1024L * 1024L,
)
