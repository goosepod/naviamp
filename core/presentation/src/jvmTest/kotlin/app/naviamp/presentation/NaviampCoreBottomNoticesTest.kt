package app.naviamp.presentation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.toSize
import app.naviamp.domain.diagnostics.NaviampIncidentKind
import app.naviamp.domain.radio.RadioBuildDiagnostics
import app.naviamp.domain.radio.RadioBuildOutcome
import app.naviamp.ui.NaviampCrashNoticeUi
import app.naviamp.ui.NaviampNowPlayingNoticeClearance
import app.naviamp.ui.NaviampQueueUndoAction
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
        crashNotice = NaviampCrashNoticeUi("incident", NaviampIncidentKind.UnexpectedClose),
        somethingNewNotice = NaviampSomethingNewNotice.Failed,
        radioNotice = RadioBuildDiagnostics(RadioBuildOutcome.Failed, autoplay = true),
        queueUndo = NaviampQueueUndoUi(1, NaviampQueueUndoKind.RemovedTrack, "Atmosphere"),
        status = NaviampStatusNotice(2, NaviampStatusMessage.RadioFailed),
    )

    private val noticeTags = listOf("crash-notice", "something-new-notice", "radio-notice", "queue-undo-notice", "status-notice")

    // Android three-button navigation is 48 dp tall; landscape puts bars on the sides as well.
    private val navigationBar = WindowInsets(left = 16, right = 24, bottom = 48)

    @Test
    fun everyNoticeAndItsButtonsStayFullyVisibleAboveTheNavigationBar() {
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
                        val clearance = if (nowPlayingOpen) NaviampNowPlayingNoticeClearance.value else 0f
                        val safe = Rect(window.left + 16f, window.top, window.right - 24f, window.bottom - 48f - clearance)
                        // View report and Close on the crash notice, Undo and Dismiss on the queue notice,
                        // and Close on the other three.
                        val buttons = onAllNodes(hasClickAction())
                        assertEquals(7, buttons.fetchSemanticsNodes().size, "$case buttons")
                        // A short window cannot show every notice at once, so the stack scrolls; each
                        // notice and button must scroll fully into view above the bars, never squashed.
                        val nodes = noticeTags.map { onNodeWithTag(it) } + (0 until 7).map { buttons[it] }
                        nodes.forEach { node ->
                            node.performScrollTo()
                            assertFullyVisible(node.fetchSemanticsNode(), safe, case)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun everyNoticeButtonDispatchesItsOwnCommand() = runDesktopComposeUiTest(412, 800) {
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
        fun clickAndExpect(button: SemanticsMatcher, expected: (NaviampCoreCommand) -> Boolean, name: String) {
            runOnIdle { commands.clear() }
            onNode(button).performClick()
            runOnIdle { assertTrue(commands.any(expected), "$name dispatched $commands") }
        }
        fun closeIn(tag: String) = hasClickAction() and hasAnyAncestor(hasTestTag(tag))
        fun queueAction(action: NaviampQueueUndoAction): (NaviampCoreCommand) -> Boolean = {
            it is NaviampCoreCommand.NowPlaying.QueueUndo && it.request.id == 1L && it.request.action == action
        }

        val crashButtons = hasClickAction() and hasAnyAncestor(hasTestTag("crash-notice"))
        clickAndExpect(crashButtons and hasText("View report"), { it == NaviampCoreCommand.Diagnostics.OpenCrashNotice }, "View report")
        clickAndExpect(crashButtons and hasText("Close"), { it == NaviampCoreCommand.Diagnostics.DismissCrashNotice }, "crash Close")
        clickAndExpect(hasTestTag("queue-undo-action"), queueAction(NaviampQueueUndoAction.Undo), "Undo")
        clickAndExpect(hasTestTag("queue-undo-dismiss"), queueAction(NaviampQueueUndoAction.Dismiss), "queue Close")
        clickAndExpect(closeIn("something-new-notice"), { it == NaviampCoreCommand.Home.DismissSomethingNewNotice }, "Something New Close")
        clickAndExpect(closeIn("radio-notice"), { it == NaviampCoreCommand.Settings.DismissRadioNotice }, "radio Close")
        clickAndExpect(hasTestTag("status-notice-dismiss"), { it == NaviampCoreCommand.Home.DismissStatusNotice(2) }, "status Close")
    }

    /** Uses unclipped layout bounds: `boundsInRoot` is clipped, so it hides a node cut off by the window. */
    private fun assertFullyVisible(node: SemanticsNode, safe: Rect, case: String) {
        val coordinates = node.layoutInfo.coordinates
        val full = Rect(coordinates.positionInRoot(), coordinates.size.toSize())
        val name = node.config.getOrNull(SemanticsProperties.TestTag)
            ?: node.config.getOrNull(SemanticsProperties.Text)?.joinToString()
            ?: node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
            ?: full.toString()
        val tolerance = 0.5f
        assertTrue(full.bottom <= safe.bottom + tolerance, "$case: $name $full is under the navigation bar")
        assertTrue(full.left >= safe.left - tolerance, "$case: $name $full is under the left bar")
        assertTrue(full.right <= safe.right + tolerance, "$case: $name $full is under the right bar")
        assertTrue(full.top >= safe.top - tolerance, "$case: $name $full is pushed off the top")
        val shown = node.boundsInRoot
        assertTrue(shown.width >= full.width - tolerance && shown.height >= full.height - tolerance, "$case: $name $full is clipped to $shown")
    }
}
