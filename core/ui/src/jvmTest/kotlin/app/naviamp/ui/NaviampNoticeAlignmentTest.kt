package app.naviamp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.naviamp.domain.diagnostics.NaviampIncidentKind
import app.naviamp.domain.radio.RadioBuildDiagnostics
import app.naviamp.domain.radio.RadioBuildOutcome
import kotlin.test.Test
import kotlin.test.assertEquals

/** Every bottom notice centers its message and its Close button on the same line (#769). */
@OptIn(ExperimentalTestApi::class)
class NaviampNoticeAlignmentTest {
    @Test
    fun somethingNewNoticeCentersItsMessageAndClose() =
        assertMessageAndCloseShareACenter("Couldn't load tracks to choose from.") {
            NaviampSomethingNewNoticeBar(NaviampColors.Dark, NaviampSomethingNewNotice.Failed, onDismiss = {}, modifier = it)
        }

    @Test
    fun radioNoticeCentersItsMessageAndClose() =
        assertMessageAndCloseShareACenter("Radio Autoplay: Request failed. Check server and plugin logs.") {
            NaviampRadioNotice(
                NaviampColors.Dark,
                RadioBuildDiagnostics(RadioBuildOutcome.Failed, autoplay = true),
                onDismiss = {},
                modifier = it,
                systemInsets = WindowInsets(0, 0, 0, 0),
            )
        }

    @Test
    fun statusNoticeCentersItsMessageAndClose() =
        assertMessageAndCloseShareACenter("That track is no longer available.") {
            NaviampStatusNoticeBar(NaviampColors.Dark, NaviampStatusNotice(1, NaviampStatusMessage.TrackUnavailable), onDismiss = {}, modifier = it)
        }

    /** Each bottom notice is announced by screen readers when it appears, without taking focus. */
    @Test
    fun noticeMessagesAreAnnounced() = runDesktopComposeUiTest(width = 800, height = 400) {
        setContent {
            androidx.compose.foundation.layout.Column {
                NaviampStatusNoticeBar(NaviampColors.Dark, NaviampStatusNotice(1, NaviampStatusMessage.TrackUnavailable), onDismiss = {})
                NaviampRadioNotice(NaviampColors.Dark, RadioBuildDiagnostics(RadioBuildOutcome.Failed, autoplay = true),
                    onDismiss = {}, systemInsets = WindowInsets(0, 0, 0, 0))
                NaviampCrashNotice(NaviampColors.Dark, NaviampCrashNoticeUi("id", NaviampIncidentKind.UnexpectedClose),
                    NaviampCrashNoticeActions({}, {}))
            }
        }
        listOf(
            "That track is no longer available.",
            "Radio Autoplay: Request failed. Check server and plugin logs.",
            "Naviamp closed unexpectedly.",
        ).forEach { message ->
            onNodeWithText(message).assert(
                androidx.compose.ui.test.SemanticsMatcher.expectValue(
                    androidx.compose.ui.semantics.SemanticsProperties.LiveRegion,
                    androidx.compose.ui.semantics.LiveRegionMode.Polite,
                ),
            )
        }
    }

    private fun assertMessageAndCloseShareACenter(message: String, notice: @Composable (Modifier) -> Unit) =
        runDesktopComposeUiTest(width = 800, height = 400) {
            setContent {
                Box(Modifier.fillMaxSize()) { notice(Modifier.align(Alignment.BottomCenter)) }
            }
            waitForIdle()
            val close = onNode(hasClickAction() and hasText("Close")).fetchSemanticsNode().boundsInRoot
            val text = onNode(hasText(message)).fetchSemanticsNode().boundsInRoot
            assertEquals(close.center.y, text.center.y, 1f, "message $text and Close $close are not vertically centered together")
        }
}
