package app.naviamp.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The Library quick index is one adjustable control instead of 27 short letter targets. */
@OptIn(ExperimentalTestApi::class)
class NaviampLibraryLetterRailTest {
    private val jumps = mutableListOf<Char>()
    private val listLetter = mutableStateOf('C')

    private fun ComposeUiTest.showRail() = setContent {
        Row { NaviampLibraryLetterRail(NaviampColors.Dark, { listLetter.value }, { jumps += it }) }
    }

    private fun ComposeUiTest.rail() = onNodeWithTag(NaviampLibraryLetterRailTestTag)

    private fun SemanticsNodeInteraction.assertLetter(state: String, index: Int): SemanticsNodeInteraction {
        assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, state))
        return assertRangeInfoEquals(ProgressBarRangeInfo(index.toFloat(), 0f..26f, steps = 25))
    }

    @Test fun theRailIsOneNamedAdjustableControlWithAFullSizeTarget() = runDesktopComposeUiTest(200, 1000) {
        showRail()
        rail().assertContentDescriptionEquals("Jump to letter").assertLetter("C", 3)
        // The letters are drawn but are not separate targets in the tree accessibility services read.
        onAllNodes(hasText("G")).assertCountEquals(0)
        onAllNodes(hasClickAction()).assertCountEquals(0)
        val bounds = rail().fetchSemanticsNode().boundsInRoot
        val minimum = density.run { NaviampMinimumTouchTarget.toPx() }
        assertTrue(bounds.width >= minimum - 0.5f && bounds.height >= minimum, "The rail is ${bounds.size}")
        runOnIdle { listLetter.value = 'S' }
        rail().assertLetter("S", 19)
    }

    @Test fun anAccessibilityServiceSetsTheLetterDirectly() = runDesktopComposeUiTest(200, 1000) {
        showRail()
        rail().performSemanticsAction(SemanticsActions.SetProgress) { it(13f) }
        runOnIdle { assertEquals(listOf('M'), jumps) }
        rail().assertLetter("M", 13)
        rail().performSemanticsAction(SemanticsActions.SetProgress) { it(-4f) }
        runOnIdle { assertEquals(listOf('M', '#'), jumps) }
        rail().assertLetter("Numbers and symbols", 0)
        rail().performSemanticsAction(SemanticsActions.SetProgress) { it(99f) }
        runOnIdle { assertEquals(listOf('M', '#', 'Z'), jumps) }
    }

    @Test fun arrowKeysMoveThroughTheLettersFromOneFocusStop() = runDesktopComposeUiTest(200, 1000) {
        showRail()
        rail().performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        rail().assertIsFocused()
        mainClock.autoAdvance = false
        rail().performKeyInput { pressKey(Key.DirectionDown); pressKey(Key.DirectionDown); pressKey(Key.DirectionDown) }
        mainClock.advanceTimeBy(NaviampLibraryLetterSettleMillis / 2)
        // Letters that were only passed are not requested.
        runOnIdle { assertEquals(emptyList(), jumps) }
        rail().assertLetter("F", 6).assertIsFocused()
        mainClock.advanceTimeBy(NaviampLibraryLetterSettleMillis)
        runOnIdle { assertEquals(listOf('F'), jumps) }
        rail().performKeyInput { pressKey(Key.MoveEnd); pressKey(Key.Enter) }
        runOnIdle { assertEquals(listOf('F', 'Z'), jumps) }
        rail().performKeyInput { pressKey(Key.MoveHome); pressKey(Key.DirectionUp) }
        mainClock.advanceTimeByFrame()
        rail().assertLetter("Numbers and symbols", 0)
    }

    @Test fun tappingALetterJumpsToIt() = runDesktopComposeUiTest(200, 1000) {
        showRail()
        rail().performTouchInput { click(Offset(width - 10f, height * 20.5f / 27f)) }
        runOnIdle { assertEquals(listOf('T'), jumps) }
        rail().assertLetter("T", 20)
    }

    @Test fun scrubbingJumpsToTheLetterUnderTheFingerWhenItRestsOrLifts() = runDesktopComposeUiTest(200, 1000) {
        showRail()
        waitForIdle()
        mainClock.autoAdvance = false
        fun TouchInjectionScope.at(letter: Float) = Offset(width - 10f, height * letter / 27f)
        rail().performTouchInput {
            down(at(2.5f))
            // Sweep from B to T faster than a letter can settle.
            for (step in 3..20) moveTo(at(step + 0.5f), delayMillis = 8)
        }
        mainClock.advanceTimeByFrame()
        runOnIdle { assertEquals(emptyList(), jumps) }
        rail().assertLetter("T", 20)
        rail().performTouchInput { up() }
        runOnIdle { assertEquals(listOf('T'), jumps) }
        // Resting on a letter mid-drag requests it without lifting.
        rail().performTouchInput { down(at(20.5f)); moveTo(at(10.5f), delayMillis = 8); moveTo(at(5.5f), delayMillis = 8) }
        mainClock.advanceTimeBy(NaviampLibraryLetterSettleMillis + 20)
        runOnIdle { assertEquals(listOf('T', 'E'), jumps) }
        rail().performTouchInput { up() }
        runOnIdle { assertEquals(listOf('T', 'E'), jumps) }
    }

    @Test fun aRailTooShortToScrubStillScrollsAndAdjusts() = runDesktopComposeUiTest(200, 240) {
        showRail()
        rail().performSemanticsAction(SemanticsActions.SetProgress) { it(26f) }
        runOnIdle { assertEquals(listOf('Z'), jumps) }
        rail().performTouchInput { swipeUp(startY = bottom - 10f, endY = top + 10f) }
        // Dragging scrolled the letters instead of scrubbing through them.
        runOnIdle { assertEquals(listOf('Z'), jumps) }
    }
}
