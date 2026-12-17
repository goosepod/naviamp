package app.naviamp.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.*
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class NaviampTelevisionConnectSetupTest {
    @Test fun firstRunShowsCodeWithoutAButtonAndStopsOnLeave() = runComposeUiTest {
        val calls = mutableListOf<String>()
        val shown = mutableStateOf(true)
        setContent {
            if (shown.value) TelevisionFirstRunConnectSetup(target().copy(pairingCode = "123456", codeVisible = true),
                actions(calls), NaviampColors.Dark)
        }
        onNodeWithText("123 456").assertIsDisplayed()
        onNodeWithText("Show pairing code").assertDoesNotExist()
        onNodeWithText("Stop pairing").assertDoesNotExist()
        assertEquals(listOf("start"), calls)
        runOnIdle { shown.value = false }
        waitForIdle()
        assertEquals(listOf("start", "stop"), calls)
    }

    @Test fun televisionDevicesShowsTheCodeOnRequestWithoutApprovalRows() = runComposeUiTest {
        val calls = mutableListOf<String>()
        val shown = mutableStateOf(true)
        setContent {
            if (shown.value) TelevisionControllersSettings(target().copy(pairingCode = "654321"), actions(calls),
                NaviampColors.Dark, FocusRequester())
        }
        listOf("Pair a controller", "Stop pairing", "Approve", "Reject request").forEach { onNodeWithText(it).assertDoesNotExist() }
        assertEquals(emptyList(), calls)
        onNodeWithText("Let another device connect").performClick()
        waitForIdle()
        assertEquals(listOf("start"), calls)
        runOnIdle { shown.value = false }
        waitForIdle()
        assertEquals(listOf("start", "stop"), calls, "Leaving the page ends the offer")
    }

    @Test fun televisionDeviceRowsOfferRenameAndForget() = runComposeUiTest {
        val calls = mutableListOf<String>()
        setContent {
            TelevisionControllersSettings(target().copy(trustedDevices = listOf(
                NaviampConnectTrustedDeviceUi("trusted-phone", "Pixel"),
                NaviampConnectTrustedDeviceUi("trusted-mac", "Mac", playbackTarget = true),
            )), actions(calls).copy(
                onTrustedDeviceAliasChanged = { id, alias -> calls += "alias:$id:$alias" },
                onForgetTrustedDevice = { calls += "forget:$it" },
                onTrustedDeviceSelected = { calls += "reconnect:${it.deviceId}" },
                onPresenceWatchChanged = { owner, visible -> calls += "watch:$owner:$visible" },
            ), NaviampColors.Dark, FocusRequester())
        }
        waitForIdle()
        assertEquals(listOf("watch:devices:true"), calls)
        // The same device descriptions as the phone's rows, never "paired".
        onNodeWithText("Remote").assertExists()
        onNodeWithText("Plays music").assertExists()
        onAllNodesWithText("Paired", substring = true, ignoreCase = true).assertCountEquals(0)

        // A device that cannot be reconnected from here can still be renamed.
        onNodeWithText("Pixel").performClick()
        waitForIdle()
        onNodeWithTag("tv-trusted-alias").performTextClearance()
        onNodeWithTag("tv-trusted-alias").performTextInput("Kitchen phone")
        onNodeWithTag("tv-trusted-save").performClick()
        waitForIdle()
        assertEquals("alias:trusted-phone:Kitchen phone", calls.last())
        onNodeWithTag("tv-trusted-alias").assertDoesNotExist()

        onNodeWithText("Pixel").performClick()
        waitForIdle()
        onNodeWithTag("tv-trusted-forget").performClick()
        waitForIdle()
        assertEquals("forget:trusted-phone", calls.last())

        // A TV never controls another device: even one that plays music offers no reconnect.
        onNodeWithText("Mac").performClick()
        waitForIdle()
        onNodeWithTag("tv-trusted-alias").assertExists()
        onNodeWithText("Reconnect").assertDoesNotExist()
        kotlin.test.assertTrue(calls.none { it.startsWith("reconnect:") })
    }

    @Test fun setupIntroPutsTheDirectOptionBelowTheCode() = runComposeUiTest {
        setContent {
            androidx.compose.foundation.layout.Column {
                TelevisionSetupIntro(addingAccount = false, connect = target().copy(pairingCode = "123456"),
                    actions = actions(mutableListOf()), colors = NaviampColors.Dark)
            }
        }
        val phoneTop = onNodeWithText("Set up from a phone or computer").fetchSemanticsNode().boundsInRoot.top
        val directTop = onNodeWithText("Or connect to your server directly from this TV.").fetchSemanticsNode().boundsInRoot.top
        kotlin.test.assertTrue(directTop > phoneTop, "The 'Or …' option follows the code box")
    }

    @Test fun theCodeBoxTakesInitialFocusSoTheTvShowsTheCode() = runComposeUiTest {
        setContent {
            androidx.compose.foundation.layout.Column {
                TelevisionSetupIntro(addingAccount = false, connect = target().copy(pairingCode = "123456"),
                    actions = actions(mutableListOf()), colors = NaviampColors.Dark)
                androidx.compose.material3.Button(onClick = {}) { androidx.compose.material3.Text("Navidrome") }
            }
        }
        waitForIdle()
        onNodeWithTag("tv-connect-code-box").assertIsFocused()
    }

    @Test fun addingAnAccountHasNoOrLine() = runComposeUiTest {
        setContent {
            TelevisionSetupIntro(addingAccount = true, connect = target(), actions = actions(mutableListOf()),
                colors = NaviampColors.Dark)
        }
        onNodeWithText("Or connect to your server directly from this TV.").assertDoesNotExist()
        onNodeWithText("Set up from a phone or computer").assertDoesNotExist()
    }

    private fun target() = NaviampConnectSettingsUi(available = true, role = NaviampConnectUiRole.Target,
        localDeviceName = "Living Room TV")

    private fun actions(calls: MutableList<String>) = NaviampConnectSettingsActions(
        onStartPairingMode = { calls += "start" }, onStopPairingMode = { calls += "stop" },
        onTargetSelected = {}, onTrustedDeviceSelected = {},
        onPlaybackDeviceSelected = {}, onLocalDeviceNameChanged = {}, onTrustedDeviceAliasChanged = { _, _ -> },
        onForgetTrustedDevice = {}, onPairingCodeChanged = {}, onSubmitPairingCode = {},
        onRemotePrevious = {}, onRemotePlayPause = {}, onRemoteNext = {}, onStopControlling = {},
        onRemoteHandoffQueue = {}, onReceiveRemoteQueue = {}, onProvisionTarget = {},
        onDismissSourceMismatchRecovery = {},
        remoteNowPlayingActions = NaviampNowPlayingActions({}, {}, {}, {}, {}, {}, {}),
    )
}
