package app.naviamp.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import app.naviamp.domain.playback.PlaybackProgress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Screen readers announce what tapping the player artwork does, and skip it when it does nothing. */
@OptIn(ExperimentalTestApi::class)
class NaviampNowPlayingArtworkAccessibilityTest {
    private fun ComposeUiTest.showPlayer(visualizerAvailable: Boolean, onToggle: () -> Unit = {}) = setContent {
        NaviampNowPlayingPanel(
            NowPlayingUi(id = "track", title = "Always", subtitle = "Band", stateLabel = "Paused",
                positionSeconds = 6.0, durationSeconds = 174.0, isPaused = true, canPlayPause = true,
                visualizerAvailable = visualizerAvailable),
            MutableStateFlow(PlaybackProgress(6.0, 174.0)), NaviampColors.Dark,
            NaviampNowPlayingActions({}, { onToggle() }, {}, {}, {}, {}, {}),
        )
    }

    @Test fun theArtworkIsALabelledVisualizerButton() = runDesktopComposeUiTest(width = 412, height = 818) {
        var toggles = 0
        showPlayer(visualizerAvailable = true) { toggles++ }
        val artwork = onNodeWithContentDescription("Toggle visualizer", useUnmergedTree = true)
        val node = artwork.fetchSemanticsNode()
        assertEquals(androidx.compose.ui.semantics.Role.Button, node.config.getOrNull(SemanticsProperties.Role))
        assertEquals("Toggle visualizer", node.config.getOrNull(SemanticsActions.OnClick)?.label)
        assertEquals(androidx.compose.ui.state.ToggleableState.Off, node.config.getOrNull(SemanticsProperties.ToggleableState), "Reports that the visualizer is off")
        artwork.performClick()
        assertEquals(1, toggles)
    }

    @Test fun theArtworkIsNotAButtonWithoutAVisualizer() = runDesktopComposeUiTest(width = 412, height = 818) {
        showPlayer(visualizerAvailable = false)
        onAllNodesWithContentDescription("Toggle visualizer", useUnmergedTree = true).assertCountEquals(0)
        val unlabeledButtons = onAllNodes(hasClickAction(), useUnmergedTree = true).fetchSemanticsNodes().filter { node ->
            node.config.getOrNull(SemanticsProperties.ContentDescription).isNullOrEmpty() &&
                node.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty() &&
                node.children.none { child -> !child.config.getOrNull(SemanticsProperties.ContentDescription).isNullOrEmpty() ||
                    !child.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty() }
        }
        assertTrue(unlabeledButtons.isEmpty(), "Unlabelled buttons: ${unlabeledButtons.map { it.boundsInRoot }}")
    }
}
