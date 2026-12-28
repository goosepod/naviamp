package app.naviamp.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** A link the OS opened on a TV is answered in the TV shell, wherever the user is, with the remote. */
@OptIn(ExperimentalTestApi::class)
class NaviampTelevisionConnectLinkTest {
    private var state by mutableStateOf(NaviampAppShellUiState())
    private var dismissals = 0
    private val backDispatcher = NaviampSystemBackDispatcher()
    private val settingsButton = hasContentDescription("Settings") or hasText("Settings")

    private val actions = stubAppShellActions().copy(
        connectActions = stubOf(NaviampConnectSettingsActions::class.java).copy(
            onDismissLinkStatus = {
                dismissals += 1
                state = state.copy(connect = state.connect.copy(linkStatus = null))
            },
        ),
    )

    @Test fun okClosesTheStatusAndFocusReturnsToThePage() = shell(connected()) {
        focusSettingsButton()
        openLink()
        onAllNodes(isFocused()).onLast().performKeyInput { pressKey(Key.DirectionCenter) }
        assertClosed()
        onNode(isFocused()).assert(settingsButton)
    }

    @Test fun backClosesTheStatusAndFocusReturnsToThePage() = shell(connected()) {
        focusSettingsButton()
        openLink()
        back()
        assertClosed()
        onNode(isFocused()).assert(settingsButton)
    }

    @Test fun backOverSettingsClosesOnlyTheStatus() = shell(connected()) {
        focusSettingsButton()
        onNode(isFocused()).performKeyInput { pressKey(Key.DirectionCenter) }
        waitForIdle()
        onNodeWithTag(Sources).assertExists()
        openLink()
        back()
        assertClosed()
        onNodeWithTag(Sources).assertExists("Settings stays open under the status")
        onNode(isFocused() and (hasTestTag(Sources) or hasAnyAncestor(hasTestTag(Sources)))).assertExists()
    }

    @Test fun theStatusAppearsOverFullScreenNowPlaying() = shell(connected().let { shell ->
        shell.copy(
            nowPlaying = NowPlayingUi(title = "Song", subtitle = "Artist", stateLabel = "Playing"),
            shellChrome = shell.shellChrome.copy(nowPlayingOpen = true),
        )
    }) {
        openLink()
        back()
        assertClosed()
    }

    @Test fun theStatusAppearsOverSignedOutSetup() = shell(NaviampAppShellUiState(connect = tv())) {
        onNodeWithTag("tv-connect-code-box").assertIsFocused()
        openLink()
        back()
        assertClosed()
        onNodeWithTag("tv-connect-code-box").assertIsFocused()
    }

    @Test fun aStatusPresentAtColdStartTakesFocus() = shell(
        NaviampAppShellUiState(connect = tv().copy(linkStatus = Unsupported)),
    ) {
        assertOpen()
        back()
        assertClosed()
    }

    private fun shell(start: NaviampAppShellUiState, block: ComposeUiTest.() -> Unit) =
        runDesktopComposeUiTest(1280, 720) {
            state = start
            setContent {
                CompositionLocalProvider(LocalNaviampSystemBackDispatcher provides backDispatcher) {
                    NaviampTelevisionAppShell(uiState = state, actions = actions,
                        syncActions = stubOf(NaviampSettingsSyncActions::class.java))
                }
            }
            waitForIdle()
            block()
        }

    private fun ComposeUiTest.focusSettingsButton() {
        onAllNodes(settingsButton and hasClickAction()).onFirst()
            .performSemanticsAction(SemanticsActions.RequestFocus)
        waitForIdle()
    }

    private fun ComposeUiTest.openLink() {
        runOnIdle { state = state.copy(connect = state.connect.copy(linkStatus = Unsupported)) }
        waitForIdle()
        assertOpen()
    }

    private fun ComposeUiTest.assertOpen() {
        onNodeWithTag("connect-link-status").assertTextContains("can't connect from a link", substring = true)
        onNodeWithTag("connect-link-status-close").assertIsFocused()
    }

    private fun ComposeUiTest.assertClosed() {
        waitForIdle()
        onNodeWithTag("connect-link-status").assertDoesNotExist()
        assertEquals(1, dismissals)
    }

    private fun ComposeUiTest.back() {
        // A dialog window gets Back from the system, not as a key: use the handler the host invokes.
        runOnIdle { assertNotNull(backDispatcher.currentHandler).invoke() }
        waitForIdle()
    }

    private fun tv() = NaviampConnectSettingsUi(
        available = true, role = NaviampConnectUiRole.Target, localDeviceName = "Living Room TV",
    )

    private fun connected() = NaviampAppShellUiState(connect = tv()).let { shell ->
        shell.copy(connectionSettings = shell.connectionSettings.copy(
            connection = shell.connectionSettings.connection.copy(connected = true)))
    }

    private companion object {
        const val Sources = "television.sources"
        val Unsupported = NaviampConnectStatusMessage(NaviampConnectStatusText.LinkNotSupported)
    }
}
