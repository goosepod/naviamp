package app.naviamp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.naviamp.domain.settings.PlaybackSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class NaviampConnectDevicesSettingsTest {
    @Test fun showCodePanelStartsOnEnterAndStopsOnLeave() = runComposeUiTest {
        val calls = mutableListOf<String>()
        val shown = mutableStateOf(true)
        setContent {
            if (shown.value) {
                NaviampConnectShowCodePanel(device().copy(pairingCode = "123456", codeVisible = true),
                    NaviampColors.Dark, actions(calls))
            }
        }
        onNodeWithText("123 456").assertIsDisplayed()
        assertEquals(listOf("start"), calls)
        runOnIdle { shown.value = false }
        waitForIdle()
        assertEquals(listOf("start", "stop"), calls)
    }

    @Test fun hidingTheAppEndsTheOfferAndReturningShowsAFreshCode() = runComposeUiTest {
        val calls = mutableListOf<String>()
        val owner = object : androidx.lifecycle.LifecycleOwner {
            val registry = androidx.lifecycle.LifecycleRegistry.createUnsafe(this)
            override val lifecycle: androidx.lifecycle.Lifecycle get() = registry
        }
        runOnIdle { owner.registry.currentState = androidx.lifecycle.Lifecycle.State.RESUMED }
        setContent {
            androidx.compose.runtime.CompositionLocalProvider(androidx.lifecycle.compose.LocalLifecycleOwner provides owner) {
                NaviampConnectShowCodePanel(device(), NaviampColors.Dark, actions(calls))
            }
        }
        waitForIdle()
        assertEquals(listOf("start"), calls)
        runOnIdle { owner.registry.currentState = androidx.lifecycle.Lifecycle.State.CREATED }
        waitForIdle()
        assertEquals(listOf("start", "stop"), calls, "A hidden app must not keep offering a code")
        runOnIdle { owner.registry.currentState = androidx.lifecycle.Lifecycle.State.RESUMED }
        waitForIdle()
        assertEquals(listOf("start", "stop", "start"), calls)
    }

    @Test fun showCodePanelShowsWhoConnectedAlongsideTheNextCode() = runComposeUiTest {
        val calls = mutableListOf<String>()
        setContent {
            NaviampConnectShowCodePanel(device().copy(codeVisible = true, pairingCode = "654321",
                connectedControllerName = "Pixel"), NaviampColors.Dark, actions(calls))
        }
        onNodeWithText("Connected to Pixel.").assertExists()
        onNodeWithText("654 321").assertExists()
        onNodeWithText("Connect another device").assertDoesNotExist()
    }

    @Test fun enterCodePanelReportsVisibilityAndListsOnlyNearbyDevices() = runComposeUiTest {
        val calls = mutableListOf<String>()
        val shown = mutableStateOf(true)
        setContent {
            if (shown.value) {
                NaviampConnectEnterCodePanel(device().copy(discoveredTargets = listOf(
                    NaviampConnectDiscoveredTargetUi("tv", "Living Room", "192.0.2.10"))), NaviampColors.Dark, actions(calls))
            }
        }
        assertEquals(listOf("visible:true"), calls)
        onNodeWithTag("connect-nearby-tv").performClick()
        assertTrue("select:tv" in calls)
        runOnIdle { shown.value = false }
        waitForIdle()
        assertEquals("visible:false", calls.last())
    }

    @Test fun typingDigitsDelegatesToCore() = runComposeUiTest {
        val calls = mutableListOf<String>()
        setContent { NaviampConnectEnterCodePanel(device(), NaviampColors.Dark, actions(calls)) }
        onNodeWithTag("connect-code-entry").performTextInput("123456")
        assertEquals("code:123456", calls.last())
        onNodeWithText("Pair securely").assertDoesNotExist()
    }

    @Test fun sixthDigitClosesTheKeyboardSoTheResultIsVisible() = runComposeUiTest {
        setContent { NaviampConnectEnterCodePanel(device(), NaviampColors.Dark, actions(mutableListOf())) }
        onNodeWithTag("connect-code-entry").performClick().assertIsFocused()
        onNodeWithTag("connect-code-entry").performTextInput("123456")
        waitForIdle()
        onNodeWithTag("connect-code-entry").assertIsNotFocused()
    }

    @Test fun rowsAreAbsentWithoutTheirCondition() = runComposeUiTest {
        openDevices(device().copy(role = NaviampConnectUiRole.Target))
        row(NaviampSettingIds.DevicesDeviceName).assertExists()
        row(NaviampSettingIds.DevicesShowCode).assertExists()
        listOf(
            NaviampSettingIds.DevicesRecovery, NaviampSettingIds.DevicesConnectDevice,
            NaviampSettingIds.DevicesStopControlling, NaviampSettingIds.DevicesTrustedDevices,
        ).forEach { row(it).assertDoesNotExist() }
        connect = device().copy(role = NaviampConnectUiRole.Controller)
        waitForIdle()
        row(NaviampSettingIds.DevicesShowCode).assertDoesNotExist()
        row(NaviampSettingIds.DevicesConnectDevice).assertExists()
    }

    @Test fun theDeviceNameIsSavedOnlyOnceItChanges() = runComposeUiTest {
        val calls = mutableListOf<String>()
        openDevices(device(), calls)
        onNodeWithText("Save name").assertIsNotEnabled()
        onNode(hasPageTextInput()).performTextReplacement("Kitchen")
        assertTrue(calls.none { it.startsWith("name:") })
        onNodeWithText("Save name").performClick()
        assertEquals("name:Kitchen", calls.last())
    }

    @Test fun trustedPlaybackDeviceCanBeConnectedFromItsRow() = runComposeUiTest {
        val calls = mutableListOf<String>()
        openDevices(device().copy(trustedDevices = listOf(
            NaviampConnectTrustedDeviceUi("trusted-tv", "Living Room", reconnectAvailable = true,
                playbackTarget = true))), calls)
        onNodeWithText("Living Room").performScrollTo().performClick()
        onNodeWithTag("connect-trusted-trusted-tv").performScrollTo().performClick()
        assertEquals("trusted:trusted-tv", calls.last())
    }

    @Test fun deviceRowsShowPresence() = runComposeUiTest {
        fun row(id: String, presence: NaviampConnectPeerPresenceUi, title: String? = null) =
            NaviampConnectTrustedDeviceUi(id, id, playbackTarget = true, presence = presence, nowPlayingTitle = title)
        openDevices(device().copy(trustedDevices = listOf(
            row("playing", NaviampConnectPeerPresenceUi.Playing, "Song"),
            row("untitled", NaviampConnectPeerPresenceUi.Playing),
            row("paused", NaviampConnectPeerPresenceUi.Paused, "Song"),
            row("idle", NaviampConnectPeerPresenceUi.Available),
            row("offline", NaviampConnectPeerPresenceUi.Offline),
            row("forgotten", NaviampConnectPeerPresenceUi.ConnectAgain),
            row("unknown", NaviampConnectPeerPresenceUi.Unknown),
        )))
        mapOf("playing" to "Playing Song", "untitled" to "Available", "paused" to "Paused", "idle" to "Available",
            "offline" to "Offline", "forgotten" to "Connect again").forEach { (id, text) ->
            onNodeWithTag("connect-presence-$id", useUnmergedTree = true).performScrollTo().assertTextEquals(text)
        }
        onNodeWithTag("connect-presence-unknown", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun presenceIsWatchedOnlyWhileThePageIsVisible() = runComposeUiTest {
        val calls = mutableListOf<String>()
        fun watches() = calls.filter { it.startsWith("watch:") }
        width = 1160
        openDevices(device(), calls, request = null)
        assertEquals(emptyList(), watches())
        onNodeWithTag(NaviampSettingsCategory.ConnectedDevices.id).performClick()
        waitForIdle()
        assertEquals(listOf("watch:devices:true"), watches())
        // Beside the sidebar another category takes the page's place.
        onNodeWithTag(NaviampSettingsCategory.Playback.id).performClick()
        waitForIdle()
        assertEquals(listOf("watch:devices:true", "watch:devices:false"), watches())

        width = 390
        onNodeWithContentDescription("Back").performClick()
        waitForIdle()
        onNodeWithTag(NaviampSettingsCategory.ConnectedDevices.id).performClick()
        waitForIdle()
        onNodeWithContentDescription("Back").performClick()
        waitForIdle()
        assertEquals(listOf("true", "false", "true", "false"), watches().map { it.substringAfterLast(':') })
    }

    @Test fun permissionProblemShowsRecoveryInsteadOfEmptyNearby() = runComposeUiTest {
        setContent {
            NaviampConnectEnterCodePanel(device().copy(recovery = NaviampConnectRecoveryUi(
                NaviampConnectRecoveryProblem.LocalNetworkPermission, canOpenSettings = true)),
                NaviampColors.Dark, actions(mutableListOf()))
        }
        onNodeWithTag("connect-recovery").assertExists()
        onNodeWithTag("connect-nearby-empty").assertDoesNotExist()
    }

    @Test fun devicesPageHasNoLegacyPairingControlsAndShowsOnePanelAtATime() = runComposeUiTest {
        val calls = mutableListOf<String>()
        openDevices(device().copy(
            connectedTargetName = "Living Room",
            trustedDevices = listOf(NaviampConnectTrustedDeviceUi("trusted-tv", "Living Room", playbackTarget = true)),
        ), calls)
        listOf("Find Naviamp devices", "Pair securely", "Show pairing code", "Stop pairing",
            "Set up Living Room with this connection", "Trusted devices").forEach {
            onNodeWithText(it).assertDoesNotExist()
        }
        onNodeWithText("Your devices").performScrollTo().assertExists()
        row(NaviampSettingIds.DevicesStopControlling).performScrollTo()
            .assertTextContains("Stop controlling Living Room").performClick()
        assertEquals("stop-controlling", calls.last())
        row(NaviampSettingIds.DevicesShowCode).performScrollTo().performClick()
        waitForIdle()
        assertEquals(listOf("stop-controlling", "start"), calls.filterNot { it.startsWith("watch:") })
        row(NaviampSettingIds.DevicesConnectDevice).performScrollTo().performClick()
        waitForIdle()
        assertEquals(listOf("stop-controlling", "start", "stop", "visible:true"), calls.filterNot { it.startsWith("watch:") })
    }

    private var width by mutableStateOf(390)
    private var connect by mutableStateOf(NaviampConnectSettingsUi())

    private fun ComposeUiTest.row(id: NaviampSettingId) = onNodeWithTag(id.value)

    /** Half density, so that the whole page fits in the test window. */
    private fun ComposeUiTest.openDevices(
        state: NaviampConnectSettingsUi,
        calls: MutableList<String> = mutableListOf(),
        request: NaviampSettingsRequest? = NaviampSettingsRequest(NaviampSettingsCategory.ConnectedDevices),
    ) {
        connect = state
        val pending = mutableStateOf(request)
        val actions = actions(calls)
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(0.5f, 1f)) {
                Box(Modifier.requiredSize(width.dp, 1500.dp)) {
                    NaviampSharedSettingsContent(
                        colors = NaviampColors.Dark,
                        playbackSettings = PlaybackSettings(),
                        onEditConnection = {}, onNewConnection = {}, onEditSavedConnection = {},
                        onConnectSavedConnection = {}, onRequestDeleteSavedConnection = {}, onCancelDeleteSavedConnection = {}, onDeleteSavedConnection = {}, onConnectionFormChanged = {},
                        onConnect = {}, onCancelConnectionForm = {}, onInterfaceSettingsChanged = {},
                        onPlaybackSettingsChanged = {}, onPlaybackSettingsChangedAndRedownload = {},
                        onCacheSettingsChanged = {}, onDownloadLocationChanged = {}, onAudioCacheLocationChanged = {},
                        connect = connect,
                        connectActions = actions,
                        categoryRequest = pending.value,
                        onCategoryRequestShown = { pending.value = null },
                    )
                }
            }
        }
        waitForIdle()
    }

    private fun device() = NaviampConnectSettingsUi(available = true, role = NaviampConnectUiRole.ControllerAndTarget,
        localDeviceName = "Pixel")

    private fun actions(calls: MutableList<String>) = NaviampConnectSettingsActions(
        onStartPairingMode = { calls += "start" }, onStopPairingMode = { calls += "stop" },
        onTargetSelected = { calls += "select:${it.instanceId}" }, onTrustedDeviceSelected = { calls += "trusted:${it.deviceId}" },
        onPlaybackDeviceSelected = {}, onLocalDeviceNameChanged = { calls += "name:$it" }, onTrustedDeviceAliasChanged = { _, _ -> },
        onForgetTrustedDevice = {}, onPairingCodeChanged = { calls += "code:$it" }, onSubmitPairingCode = {},
        onRemotePrevious = {}, onRemotePlayPause = {}, onRemoteNext = {}, onStopControlling = { calls += "stop-controlling" },
        onRemoteHandoffQueue = {}, onReceiveRemoteQueue = {}, onProvisionTarget = {},
        onDismissSourceMismatchRecovery = {},
        remoteNowPlayingActions = NaviampNowPlayingActions({}, {}, {}, {}, {}, {}, {}),
        onConnectScreenVisibilityChanged = { calls += "visible:$it" },
        onPresenceWatchChanged = { owner, visible -> calls += "watch:$owner:$visible" },
    )
}
