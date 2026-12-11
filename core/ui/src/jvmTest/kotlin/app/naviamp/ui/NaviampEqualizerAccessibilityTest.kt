package app.naviamp.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import app.naviamp.domain.playback.EqualizerBandFrequencies
import app.naviamp.domain.playback.EqualizerSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Each equalizer band can be set without dragging the curve. */
@OptIn(ExperimentalTestApi::class)
class NaviampEqualizerAccessibilityTest {
    private fun ComposeUiTest.panel(enabled: Boolean = true): MutableList<Pair<Int, Float>> {
        val changes = mutableListOf<Pair<Int, Float>>()
        setContent {
            EqualizerCurvePanel(NaviampColors.Dark, EqualizerSettings(), enabled) { index, gain -> changes += index to gain }
        }
        return changes
    }

    @Test fun everyBandIsANamedAdjustableControl() = runDesktopComposeUiTest(width = 412, height = 400) {
        panel()
        EqualizerBandFrequencies.forEach { frequency ->
            val label = if (frequency >= 1000) "${frequency / 1000} kHz band" else "$frequency Hz band"
            val node = onNodeWithContentDescription(label).fetchSemanticsNode()
            assertEquals("0 dB", node.config[SemanticsProperties.StateDescription])
            assertTrue(SemanticsActions.SetProgress in node.config, "$label is adjustable")
        }
    }

    @Test fun theAdjustGestureSetsThatBand() = runDesktopComposeUiTest(width = 412, height = 400) {
        val changes = panel()
        onNodeWithContentDescription("1 kHz band").performSemanticsAction(SemanticsActions.SetProgress) { it(4f) }
        assertEquals(listOf(EqualizerBandFrequencies.indexOf(1000) to 4f), changes)
    }

    @Test fun arrowKeysStepTheFocusedBand() = runDesktopComposeUiTest(width = 412, height = 400) {
        val changes = panel()
        val band = onNodeWithContentDescription("62 Hz band")
        band.requestFocus()
        band.performKeyInput { pressKey(Key.DirectionUp) }
        band.performKeyInput { pressKey(Key.DirectionDown) }
        val index = EqualizerBandFrequencies.indexOf(62)
        assertEquals(listOf(index to 1f, index to -1f), changes)
    }

    @Test fun anUnavailableEqualizerCannotBeAdjusted() = runDesktopComposeUiTest(width = 412, height = 400) {
        panel(enabled = false)
        onNodeWithContentDescription("1 kHz band").assertIsNotEnabled()
    }
}
