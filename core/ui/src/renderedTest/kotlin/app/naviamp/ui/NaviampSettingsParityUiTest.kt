package app.naviamp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.naviamp.domain.settings.AppBackgroundStyle
import app.naviamp.domain.settings.CacheSettings
import app.naviamp.domain.settings.DesktopShortcutPlatform
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.PlaybackSettings
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The catalog is the index that search and highlighting read, so every definition a page shows has to be a row
 * on it, in catalog order, and no row may stand for a setting the catalog does not show there.
 */
@OptIn(ExperimentalTestApi::class)
class NaviampSettingsParityUiTest {
    /** A device and account: what the host offers, and the settings that decide what a page hides. */
    private data class Scenario(
        val name: String,
        /** Whether the host, the server and Connect offer everything or nothing. */
        val full: Boolean,
        val interfaceSettings: InterfaceSettings,
        val playback: PlaybackSettings = PlaybackSettings(),
    )

    private val everything = Scenario(
        "everything available", full = true,
        interfaceSettings = InterfaceSettings(appBackgroundStyle = AppBackgroundStyle.SingleColor),
        playback = PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 5),
    )

    private val otherBackgrounds = listOf(AppBackgroundStyle.AlbumBlur, AppBackgroundStyle.Aurora).map { style ->
        everything.copy(name = style.name, interfaceSettings = InterfaceSettings(appBackgroundStyle = style))
    }

    private val minimal = Scenario("minimal host", full = false, interfaceSettings = InterfaceSettings(checkForUpdates = false))

    @Test fun everyShownSettingHasARowWhenTheHostOffersEverything() = assertParity(everything)

    @Test fun everyShownSettingHasARowOverTheOtherBackgrounds() = assertParity(*otherBackgrounds.toTypedArray())

    @Test fun everyShownSettingHasARowOnAMinimalHost() = assertParity(minimal)

    /** A setting behind a condition no scenario meets would never have its row checked. */
    @Test fun theScenariosTogetherShowEverySettingThatIsNotForTelevisionAlone() {
        val shown = (otherBackgrounds + everything + minimal).map(::context).flatMap { context ->
            NaviampSettingsCatalog.categories(context).flatMap { NaviampSettingsCatalog.shown(it, context) }
        }.mapTo(mutableSetOf()) { it.id }
        assertEquals(TelevisionOnly, NaviampSettingsCatalog.definitions.map { it.id }.filterNot { it in shown }.toSet())
    }

    private var scenario by mutableStateOf(everything)
    private var category by mutableStateOf(NaviampSettingsCategory.Playback)
    private val writes = mutableListOf<Any>()

    private fun assertParity(vararg scenarios: Scenario) = runComposeUiTest {
        scenario = scenarios.first()
        setContent { Settings() }
        scenarios.forEach { next ->
            scenario = next
            val context = context(next)
            NaviampSettingsCatalog.categories(context).forEach { shownCategory ->
                category = shownCategory
                waitForIdle()
                assertPage(context, shownCategory, "${next.name}, ${shownCategory.id}")
            }
        }
        assertEquals(emptyList(), writes)
    }

    private fun ComposeUiTest.assertPage(context: NaviampSettingsContext, category: NaviampSettingsCategory, where: String) {
        val shown = NaviampSettingsCatalog.shown(category, context)
        val (elsewhere, onPage) = shown.partition { it.section.ownPage }
        val entries = elsewhere.map { it.section.id }.distinct()
        assertEquals(emptyList(), entries.filterNot { it in EntryRows }, "$where: an entry row nobody listed")

        val (advanced, plain) = onPage.partition { it.advanced }
        assertEquals(plain.map { it.id.value } + entries, anchors(), where)

        if (advanced.isNotEmpty()) {
            advanced.map { it.section.id }.distinct().forEach { section ->
                onNodeWithTag(section).performSemanticsAction(SemanticsActions.OnClick)
                waitForIdle()
            }
            assertEquals(onPage.map { it.id.value } + entries, anchors(), "$where, expanded")
        }

        entries.forEach { section ->
            onNodeWithTag(section).performSemanticsAction(SemanticsActions.OnClick)
            waitForIdle()
            assertEquals(elsewhere.filter { it.section.id == section }.map { it.id.value }, anchors(), "$where, $section")
        }
    }

    /** The setting rows composed now, from the top of the page down. */
    private fun ComposeUiTest.anchors(): List<String> =
        onAllNodes(SemanticsMatcher.keyIsDefined(NaviampSettingAnchorKey), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .sortedBy { it.positionInRoot.y }
            .map { it.config[NaviampSettingAnchorKey] }

    private fun context(scenario: Scenario) = NaviampSettingsContext(
        capabilities = capabilities(scenario.full),
        television = false,
        connectAvailable = scenario.full,
        screenAwakeAvailable = scenario.full,
        interfaceSettings = scenario.interfaceSettings,
        playback = scenario.playback,
        cache = CacheSettings(),
        host = NaviampSettingsHostState(
            connected = scenario.full,
            outputDeviceSelection = scenario.full,
            downloadLocations = scenario.full,
            cacheLocations = scenario.full,
            similarityTestSupported = scenario.full,
            connectProblem = scenario.full,
            canAdvertise = scenario.full,
            canDiscover = scenario.full,
            controllingDevice = scenario.full,
            trustedDevices = scenario.full,
            debugReport = scenario.full,
            statsForNerds = scenario.full,
            updateOffer = scenario.full,
        ),
    )

    private fun capabilities(full: Boolean) = NaviampShellCapabilitiesUi(
        replayGain = full, gapless = full, crossfade = full, stereoDownmix = full, resumeOnOutputReconnect = full,
        equalizer = full, sonicSimilarity = full, softwareVolumeControl = full, hoverTooltips = full,
        settingsImportExport = full, fileSelection = full, showMobileNetworkQuality = full,
        desktopShortcutPlatform = DesktopShortcutPlatform.entries.first().takeIf { full },
    )

    /** Half density, so that the whole page fits in the test window. */
    @Composable
    private fun Settings() {
        val shown = scenario
        val full = shown.full
        val capabilities = capabilities(full)
        val releaseUrl = "https://github.com/goosepod/naviamp/releases/tag/v9.0.0"
        val offer = remember(full) {
            val release = NaviampAvailableUpdate("v9.0.0", "Naviamp v9.0.0", releaseUrl)
            mutableStateOf(
                NaviampUpdateOffer(release, naviampUpdateRoute(NaviampInstallation.Unknown, releaseUrl), announced = null)
                    .takeIf { full },
            )
        }
        val action: (() -> Unit)? = if (full) ({ writes += "action" }) else null
        val location = NaviampStorageLocationUi("app", "App storage", "/data", NaviampStorageLocationKind.AppStorage)
        CompositionLocalProvider(
            LocalDensity provides Density(0.5f, 1f),
            LocalNaviampScreenAwakeUi provides NaviampScreenAwakeUi(available = full),
            LocalNaviampUpdateOffer provides offer,
        ) {
            Box(Modifier.requiredSize(390.dp, 2400.dp)) {
                key(shown, category) {
                    NaviampSharedSettingsContent(
                        colors = NaviampColors.Dark,
                        interfaceSettings = shown.interfaceSettings,
                        playbackSettings = shown.playback,
                        savedConnections = listOf(
                            NaviampSavedConnectionUi("home", "Home server", "https://home.example", "me", current = true),
                        ),
                        connected = full,
                        onEditConnection = {}, onNewConnection = {}, onEditSavedConnection = {},
                        onConnectSavedConnection = {}, onRequestDeleteSavedConnection = {}, onCancelDeleteSavedConnection = {}, onDeleteSavedConnection = {}, onConnectionFormChanged = {},
                        onConnect = {}, onCancelConnectionForm = {},
                        onSyncSettingsNow = action, onChooseSettingsSyncFolder = action,
                        onExportSettingsSyncFolder = action, onImportSettingsSyncFile = action,
                        onSettingsSyncAutoExportChanged = if (full) ({ writes += it }) else null,
                        onInterfaceSettingsChanged = { writes += it },
                        onPlaybackSettingsChanged = { writes += it },
                        onPlaybackSettingsChangedAndRedownload = { writes += it },
                        onCacheSettingsChanged = { writes += it },
                        onDownloadLocationChanged = { writes += it },
                        onAudioCacheLocationChanged = { writes += it },
                        onClearCache = action, onClearLibrary = action, onRefreshLibrary = action, onResetDatabase = action,
                        onOpenStatsForNerds = action, onOpenDebugReport = action, onClearDebugLog = action,
                        onTestSimilarity = action,
                        supportsReplayGain = capabilities.replayGain,
                        supportsGapless = capabilities.gapless,
                        supportsCrossfade = capabilities.crossfade,
                        supportsStereoDownmix = capabilities.stereoDownmix,
                        supportsEqualizer = capabilities.equalizer,
                        supportsSonicSimilarity = capabilities.sonicSimilarity,
                        supportsResumeOnOutputReconnect = capabilities.resumeOnOutputReconnect,
                        supportsAudioOutputDeviceSelection = full,
                        showSoftwareVolumePreference = capabilities.softwareVolumeControl,
                        showTooltipPreference = capabilities.hoverTooltips,
                        showMobileNetworkQuality = capabilities.showMobileNetworkQuality,
                        desktopShortcutPlatform = capabilities.desktopShortcutPlatform,
                        downloadLocations = listOfNotNull(location.takeIf { full }),
                        audioCacheLocations = listOfNotNull(location.takeIf { full }),
                        connect = if (full) FullConnect else NaviampConnectSettingsUi(),
                        connectActions = NoConnectActions.takeIf { full },
                        categoryRequest = NaviampSettingsRequest(category),
                    )
                }
            }
        }
    }

    private companion object {
        /** Rows that open a section's own page. They lead to settings and are not settings themselves. */
        val EntryRows = setOf(NaviampSettingsSections.SwipeActions.id)

        /** Offered on television only, where the TV sheet lists them. */
        val TelevisionOnly = setOf(
            NaviampSettingIds.NowPlayingKeepTvControlsVisible,
            NaviampSettingIds.ServersEditCurrent,
            NaviampSettingIds.ServersStatus,
            NaviampSettingIds.DiagnosticsServerVersion,
            NaviampSettingIds.DiagnosticsConnectionStatus,
        )

        val FullConnect = NaviampConnectSettingsUi(
            available = true,
            role = NaviampConnectUiRole.ControllerAndTarget,
            localDeviceName = "Desk",
            recovery = NaviampConnectRecoveryUi(NaviampConnectRecoveryProblem.DiscoveryUnavailable),
            connectedTargetName = "Living Room",
            trustedDevices = listOf(NaviampConnectTrustedDeviceUi("trusted-tv", "Kitchen", playbackTarget = true)),
        )

        val NoConnectActions = NaviampConnectSettingsActions(
            onStartPairingMode = {}, onStopPairingMode = {}, onTargetSelected = {}, onTrustedDeviceSelected = {},
            onPlaybackDeviceSelected = {}, onLocalDeviceNameChanged = {}, onTrustedDeviceAliasChanged = { _, _ -> },
            onForgetTrustedDevice = {}, onPairingCodeChanged = {}, onSubmitPairingCode = {}, onRemotePrevious = {},
            onRemotePlayPause = {}, onRemoteNext = {}, onStopControlling = {}, onRemoteHandoffQueue = {},
            onReceiveRemoteQueue = {}, onProvisionTarget = {}, onDismissSourceMismatchRecovery = {},
            remoteNowPlayingActions = NaviampNowPlayingActions({}, {}, {}, {}, {}, {}, {}),
        )
    }
}
