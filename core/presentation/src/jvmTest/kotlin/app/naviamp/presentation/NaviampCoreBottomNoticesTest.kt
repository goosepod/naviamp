package app.naviamp.presentation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import app.naviamp.domain.radio.RadioBuildDiagnostics
import app.naviamp.domain.radio.RadioBuildOutcome
import app.naviamp.ui.NaviampNowPlayingNoticeClearance
import app.naviamp.ui.NaviampQueueUndoKind
import app.naviamp.ui.NaviampQueueUndoUi
import app.naviamp.ui.NaviampSomethingNewNotice
import app.naviamp.ui.NaviampStatusMessage
import app.naviamp.ui.NaviampStatusNotice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The notice block that `NaviampCoreApp` renders, with every notice type showing at once and a
 * bottom inset the size of Android's three-button navigation bar.
 */
@OptIn(ExperimentalTestApi::class)
class NaviampCoreBottomNoticesTest {
    private val everyNotice = NaviampCoreOverlayState(
        somethingNewNotice = NaviampSomethingNewNotice.Failed,
        radioNotice = RadioBuildDiagnostics(RadioBuildOutcome.Failed, autoplay = true),
        queueUndo = NaviampQueueUndoUi(1, NaviampQueueUndoKind.RemovedTrack, "Atmosphere"),
        status = NaviampStatusNotice(2, NaviampStatusMessage.RadioFailed),
    )

    // Android three-button navigation is 48 dp tall; landscape puts bars on the sides as well.
    private val navigationBar = WindowInsets(left = 16, right = 24, bottom = 48)

    @Test
    fun everyNoticeAndItsButtonsStayClearOfTheNavigationBar() {
        listOf(412 to 800, 800 to 412, 1280 to 800).forEach { (width, height) ->
            listOf(false, true).forEach { nowPlayingOpen ->
                listOf(1f, 1.5f).forEach { fontScale ->
                    runDesktopComposeUiTest(width, height) {
                        setContent {
                            val density = LocalDensity.current
                            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                                Box(Modifier.fillMaxSize().testTag("window")) {
                                    NaviampCoreBottomNotices(
                                        overlays = everyNotice,
                                        nowPlayingOpen = nowPlayingOpen,
                                        nowPlayingControlsTop = null,
                                        dispatch = {},
                                        modifier = Modifier.align(Alignment.BottomCenter),
                                        systemInsets = navigationBar,
                                    )
                                }
                            }
                        }
                        waitForIdle()
                        val case = "${width}x$height open=$nowPlayingOpen font=$fontScale"
                        val window = onNodeWithTag("window").fetchSemanticsNode().boundsInRoot
                        val bottomLimit = window.bottom - 48f -
                            if (nowPlayingOpen) NaviampNowPlayingNoticeClearance.value else 0f
                        val buttons = onAllNodes(hasClickAction()).fetchSemanticsNodes()
                        // Close on three notices, plus Undo and Dismiss on the queue notice.
                        assertEquals(5, buttons.size, "$case buttons")
                        buttons.forEach { node ->
                            val bounds = node.boundsInRoot
                            val name = node.config.getOrNull(SemanticsProperties.Text)?.joinToString()
                                ?: node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
                                ?: bounds.toString()
                            assertTrue(bounds.bottom <= bottomLimit + 0.5f, "$case: $name $bounds is under the navigation bar")
                            assertTrue(bounds.left >= window.left + 16f - 0.5f, "$case: $name $bounds is under the left bar")
                            assertTrue(bounds.right <= window.right - 24f + 0.5f, "$case: $name $bounds is under the right bar")
                            assertTrue(bounds.top >= window.top, "$case: $name $bounds is pushed off the top")
                        }
                    }
                }
            }
        }
    }

    @Test
    fun everyNoticeCanBeDismissedAboveTheNavigationBar() = runDesktopComposeUiTest(412, 800) {
        val commands = mutableListOf<NaviampCoreCommand>()
        setContent {
            Box(Modifier.fillMaxSize()) {
                NaviampCoreBottomNotices(
                    overlays = everyNotice,
                    nowPlayingOpen = false,
                    nowPlayingControlsTop = null,
                    dispatch = { commands += it },
                    modifier = Modifier.align(Alignment.BottomCenter),
                    systemInsets = navigationBar,
                )
            }
        }
        waitForIdle()
        onAllNodes(hasClickAction()).fetchSemanticsNodes().indices.forEach { index ->
            onAllNodes(hasClickAction())[index].performClick()
        }
        runOnIdle {
            assertTrue(NaviampCoreCommand.Home.DismissSomethingNewNotice in commands, "$commands")
            assertTrue(NaviampCoreCommand.Settings.DismissRadioNotice in commands, "$commands")
            assertTrue(NaviampCoreCommand.Home.DismissStatusNotice(2) in commands, "$commands")
            assertTrue(commands.any { it is NaviampCoreCommand.NowPlaying.QueueUndo }, "$commands")
        }
    }
}
