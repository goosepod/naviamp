package app.naviamp.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class NaviampSettingsRowsUiTest {
    private val toggleId = NaviampSettingId("test.toggle")
    private val choiceId = NaviampSettingId("test.choice")
    private val sliderId = NaviampSettingId("test.slider")
    private val actionId = NaviampSettingId("test.action")
    private val modes = listOf("Off", "Gapless", "Crossfade")
    private val playbackTag = NaviampSettingsCategory.Playback.id
    private val linkTag = "link.${NaviampSettingsCategory.AudioQuality.id}"
    private val allTags = listOf(playbackTag, toggleId.value, choiceId.value, sliderId.value, actionId.value, "test.section", linkTag)

    @Test fun everyRowIsFoundByItsTagAndIsATouchTarget() = runComposeUiTest {
        setContent { Surroundings(390.dp) { EveryRow(summary = null) } }
        allTags.forEach { tag ->
            val row = onNodeWithTag(tag).assertExists()
            row.assertHeightIsAtLeast(NaviampMinimumTouchTarget)
        }
    }

    @Test fun aToggleRowIsOneSwitchThatReportsAndFlipsItsState() = runComposeUiTest {
        var checked by mutableStateOf(false)
        setContent { NaviampSettingToggleRow(toggleId, "Equalizer", "Bass and treble", checked) { checked = it } }
        val row = onNodeWithTag(toggleId.value)
        row.assertRole(Role.Switch).assertTextContains("Equalizer").assertTextContains("Bass and treble").assertIsOff()
        row.performClick()
        assertTrue(checked)
        row.assertIsOn()
    }

    @Test fun aDisabledToggleRowKeepsItsStateAndIgnoresClicks() = runComposeUiTest {
        var changes = 0
        setContent { NaviampSettingToggleRow(toggleId, "Equalizer", null, checked = true, enabled = false) { changes++ } }
        val row = onNodeWithTag(toggleId.value).assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
        row.performClick()
        assertEquals(0, changes)
    }

    @Test fun aChoiceRowOpensItsOptionsAndReportsTheSelectedOne() = runComposeUiTest {
        var selected by mutableStateOf("Gapless")
        setContent {
            NaviampSettingChoiceRow(choiceId, "Transition", "Between tracks", modes, selected, { it }) { selected = it }
        }
        val row = onNodeWithTag(choiceId.value)
        row.assertRole(Role.DropdownList).assertState("Gapless")
        onNodeWithText("Off").assertDoesNotExist()

        row.performClick()
        modes.forEach { onNode(hasText(it) and hasClickAction()).assertIsDisplayed() }
        onNode(hasText("Gapless") and hasClickAction()).assertIsSelected()
        onNode(hasText("Crossfade") and hasClickAction()).performClick()
        waitForIdle()

        assertEquals("Crossfade", selected)
        row.assertState("Crossfade")
        onNodeWithText("Off").assertDoesNotExist()
    }

    @Test fun aChoiceRowExplainsItsOptionsInTheMenu() = runComposeUiTest {
        setContent {
            NaviampSettingChoiceRow(choiceId, "Transition", null, modes, "Off", { it },
                description = { mode -> "No pause at all".takeIf { mode == "Gapless" } }) {}
        }
        onNodeWithText("No pause at all").assertDoesNotExist()
        onNodeWithTag(choiceId.value).performClick()
        onNode(hasText("Gapless") and hasText("No pause at all") and hasClickAction()).assertIsDisplayed()
    }

    @Test fun aDisabledChoiceRowDoesNotOpen() = runComposeUiTest {
        setContent {
            NaviampSettingChoiceRow(choiceId, "Transition", null, modes, "Gapless", { it }, enabled = false) {}
        }
        onNodeWithTag(choiceId.value).assertIsNotEnabled().performClick()
        onNodeWithText("Off").assertDoesNotExist()
    }

    @Test fun aSliderNamesItsSettingAndReadsItsValueWithTheUnit() = runComposeUiTest {
        setContent { Surroundings(390.dp) { CrossfadeSlider(5) {} } }
        slider().assertState("5 s").assertContentDescriptionEquals("Crossfade length").assertIsEnabled()
        // The visible value sits after the slider on the same line, below the title.
        val value = onNodeWithText("5 s", useUnmergedTree = true).fullBounds()
        assertTrue(value.left >= slider().fullBounds().right)
        assertTrue(value.top >= onNodeWithText("Crossfade length").fullBounds().bottom)
    }

    @Test fun aSliderSitsBesideItsLabelOnlyInAWideRow() = runComposeUiTest {
        var width by mutableStateOf(764.dp)
        var fontScale by mutableStateOf(1f)
        setContent { Surroundings(width, fontScale) { CrossfadeSlider(5) {} } }
        fun label() = onNodeWithText("Overlap songs.").fullBounds()
        fun track() = slider().fullBounds()
        fun value() = onNodeWithText("5 s", useUnmergedTree = true).fullBounds()

        assertTrue(track().left > label().right && track().center.y < label().bottom, "beside: ${track()} ${label()}")
        assertEquals(764f - 14f, value().right, 1f)
        onNodeWithTag(sliderId.value).assertHeightIsAtLeast(NaviampMinimumTouchTarget)

        listOf(390.dp to 1f, 527.dp to 1f, 764.dp to 1.5f).forEach { (narrower, scale) ->
            width = narrower
            fontScale = scale
            waitForIdle()
            assertTrue(track().top >= label().bottom, "below at $narrower, text $scale: ${track()} ${label()}")
            assertTrue(value().right <= narrower.value - 14f + 0.5f)
        }
    }

    @Test fun aStoredValueBetweenStepsIsDrawnInPlaceAndKeptUntilTheUserDrags() = runComposeUiTest {
        var value by mutableStateOf(5)
        val writes = mutableListOf<Int>()
        setContent { Surroundings(390.dp) { CrossfadeSlider(value) { writes += it; value = it } } }
        val thumb = { onNodeWithTag(NaviampSettingsSliderThumbTag, useUnmergedTree = true).fullBounds().center.x }
        val atFive = thumb()
        value = 8
        waitForIdle()
        val atEight = thumb()
        value = 7
        waitForIdle()
        // Two thirds of the way from 5 to 8, not snapped to either.
        assertEquals(atFive + (atEight - atFive) * 2f / 3f, thumb(), 1.5f)
        slider().assertState("7 s")
        assertEquals(emptyList(), writes)

        slider().performTouchInput {
            // Where 7 s sits on the 3 to 12 s track.
            down(Offset(width * 4f / 9f, height / 2f))
            moveBy(Offset(viewConfiguration.touchSlop + width * 0.08f, 0f))
            up()
        }
        waitForIdle()
        assertEquals(listOf(8), writes)
    }

    @Test fun aDragPreviewsItsValueAndWritesItOnceOnRelease() = runComposeUiTest {
        var value by mutableStateOf(3)
        val writes = mutableListOf<Int>()
        setContent { Surroundings(390.dp) { CrossfadeSlider(value) { writes += it; value = it } } }
        val thumb = { onNodeWithTag(NaviampSettingsSliderThumbTag, useUnmergedTree = true).fullBounds().center.x }
        val atStored = thumb()
        slider().performTouchInput { down(Offset(9f, height / 2f)); moveBy(Offset(viewConfiguration.touchSlop, 0f)) }
        listOf(5, 8, 12).zip(listOf(2, 3, 4)).forEach { (step, seconds) ->
            slider().performTouchInput { moveBy(Offset((width - 18f) * seconds / 9f, 0f)) }
            waitForIdle()
            slider().assertState("$step s")
            onNodeWithText("$step s", useUnmergedTree = true).assertExists()
        }
        assertTrue(thumb() > atStored + 100f)
        assertEquals(emptyList(), writes)
        slider().performTouchInput { up() }
        waitForIdle()
        assertEquals(listOf(12), writes)
        slider().assertState("12 s")
    }

    @Test fun draggingBackToTheStoredValueWritesNothing() = runComposeUiTest {
        var stored by mutableStateOf(5)
        val writes = mutableListOf<Int>()
        setContent { Surroundings(390.dp) { CrossfadeSlider(stored) { writes += it } } }
        // 7 s is between the steps, yet can be returned to as well.
        listOf(5, 7).forEach { value ->
            stored = value
            waitForIdle()
            slider().performTouchInput {
                down(Offset(9f + (width - 18f) * (value - 3) / 9f, height / 2f))
                moveBy(Offset(viewConfiguration.touchSlop, 0f))
                moveBy(Offset((width - 18f) * 7f / 9f, 0f))
            }
            waitForIdle()
            slider().assertState("12 s")
            slider().performTouchInput { moveBy(Offset(-(width - 18f) * 7f / 9f, 0f)); up() }
            waitForIdle()
            slider().assertState("$value s")
        }
        assertEquals(emptyList(), writes)
    }

    @Test fun aCancelledDragWritesNothingAndDropsItsPreview() = runComposeUiTest {
        val writes = mutableListOf<Int>()
        val previews = mutableListOf<Int?>()
        val pointer = PointerCanceller()
        setContent {
            Surroundings(390.dp) {
                Column(pointer.modifier) {
                    NaviampSettingSliderRow(
                        sliderId, "Crossfade length", null, 5, CrossfadeSteps, { "$it s" }, onPreview = { previews += it },
                    ) { writes += it }
                }
            }
        }
        // Away from the thumb, as an edge swipe that starts on the track does.
        slider().performTouchInput {
            down(Offset(width - 12f, height / 2f))
            moveBy(Offset(-viewConfiguration.touchSlop - 1f, 0f))
        }
        waitForIdle()
        assertTrue(previews.last() != null, "the drag previews: $previews")
        pointer.cancelling = true
        slider().performTouchInput { up() }
        waitForIdle()
        assertEquals(emptyList(), writes)
        assertEquals(null, previews.last())
        slider().assertState("5 s")
    }

    @Test fun aSliderDisabledDuringADragDropsThePreview() = runComposeUiTest {
        var enabled by mutableStateOf(true)
        val writes = mutableListOf<Int>()
        setContent {
            Surroundings(390.dp) {
                NaviampSettingSliderRow(
                    sliderId, "Crossfade length", null, 5, CrossfadeSteps, { "$it s" }, enabled,
                ) { writes += it }
            }
        }
        slider().performTouchInput {
            down(Offset(9f, height / 2f))
            moveBy(Offset(viewConfiguration.touchSlop, 0f))
            moveBy(Offset(width - 18f, 0f))
        }
        waitForIdle()
        slider().assertState("12 s")
        enabled = false
        waitForIdle()
        slider().performTouchInput { up() }
        waitForIdle()
        slider().assertState("5 s")
        assertEquals(emptyList(), writes)
    }

    @Test fun aMouseDragFollowsTheCursorFromTheFirstPixels() = runComposeUiTest {
        var value by mutableStateOf(50)
        val writes = mutableListOf<Int>()
        setContent {
            Surroundings(390.dp) {
                NaviampSettingSliderRow(
                    sliderId, "Level", null, value, (0..100).toList(), { "$it %" },
                ) { writes += it; value = it }
            }
        }
        var expected = 0
        slider().performMouseInput {
            // Six pixels from the thumb, well short of the distance a finger has to travel.
            expected = (50 + 6f / (width - 18f) * 100f).roundToInt()
            moveTo(center)
            press()
            moveBy(Offset(6f, 0f))
        }
        waitForIdle()
        slider().assertState("$expected %")
        slider().performMouseInput { release() }
        waitForIdle()
        assertEquals(listOf(expected), writes)
    }

    @Test fun aDragThatTheSliderStartsAgainForDropsItsPreview() = runComposeUiTest {
        var fontScale by mutableStateOf(1f)
        val writes = mutableListOf<Int>()
        val previews = mutableListOf<Int?>()
        setContent {
            Surroundings(390.dp, fontScale) {
                NaviampSettingSliderRow(
                    sliderId, "Crossfade length", null, 5, CrossfadeSteps, { "$it s" }, onPreview = { previews += it },
                ) { writes += it }
            }
        }
        slider().performTouchInput {
            down(Offset(width - 12f, height / 2f))
            moveBy(Offset(-viewConfiguration.touchSlop - 1f, 0f))
        }
        waitForIdle()
        assertTrue(previews.last() != null, "the drag previews: $previews")
        // A change of density restarts the gesture without a lift or a cancel.
        fontScale = 1.3f
        waitForIdle()
        assertEquals(null, previews.last())
        slider().assertState("5 s")
        assertEquals(emptyList(), writes)
    }

    @Test fun aVerticalSwipeThatStartsOnASliderScrollsThePage() = runComposeUiTest {
        val writes = mutableListOf<Int>()
        val scroll = ScrollState(0)
        setContent {
            Surroundings(390.dp) {
                Column(Modifier.height(200.dp).verticalScroll(scroll)) {
                    CrossfadeSlider(5) { writes += it }
                    Box(Modifier.height(600.dp))
                }
            }
        }
        slider().performTouchInput { swipe(center, center - Offset(0f, 150f), durationMillis = 300) }
        waitForIdle()
        assertTrue(scroll.value > 0, "the page did not scroll")
        assertEquals(emptyList(), writes)
    }

    @Test fun aRejectedChangeReturnsToTheStoredValue() = runComposeUiTest {
        val writes = mutableListOf<Int>()
        setContent { Surroundings(390.dp) { CrossfadeSlider(5) { writes += it } } }
        slider().performTouchInput { swipe(Offset(9f, height / 2f), centerRight, durationMillis = 300) }
        waitForIdle()
        assertEquals(1, writes.size)
        slider().assertState("5 s")
    }

    @Test fun anAssistiveAdjustmentWritesOnce() = runComposeUiTest {
        var value by mutableStateOf(5)
        val writes = mutableListOf<Int>()
        setContent { CrossfadeSlider(value) { writes += it; value = it } }
        slider().performSemanticsAction(SemanticsActions.SetProgress) { it(3f) }
        waitForIdle()
        assertEquals(listOf(12), writes)
    }

    @Test fun aTapOnTheThumbKeepsAStoredValueBetweenSteps() = runComposeUiTest {
        var value by mutableStateOf(7)
        val writes = mutableListOf<Int>()
        setContent { Surroundings(390.dp) { CrossfadeSlider(value) { writes += it; value = it } } }
        val thumb = { onNodeWithTag(NaviampSettingsSliderThumbTag, useUnmergedTree = true).fullBounds().center.x }
        // Close enough to 8 s to be nearer to it than to the stored 7 s, yet still on the thumb.
        slider().performTouchInput { down(Offset(thumb() - 14f + 21f, height / 2f)); up() }
        waitForIdle()
        slider().performTouchInput { down(Offset(thumb() - 14f - 21f, height / 2f)); up() }
        waitForIdle()
        assertEquals(emptyList(), writes)
        slider().performTouchInput { down(Offset(width - 12f, height / 2f)); up() }
        waitForIdle()
        assertEquals(listOf(12), writes)
    }

    @Test fun aTapPicksTheNearestStep() = runComposeUiTest {
        var value by mutableStateOf(5)
        setContent { Surroundings(390.dp) { CrossfadeSlider(value) { value = it } } }
        slider().performTouchInput { down(Offset(width * 0.6f, height / 2f)); up() }
        waitForIdle()
        assertEquals(8, value)
    }

    @Test fun tapsAndDragsFollowTheReadingDirection() = runComposeUiTest {
        var value by mutableStateOf(5)
        setContent { Surroundings(390.dp, direction = LayoutDirection.Rtl) { CrossfadeSlider(value) { value = it } } }
        slider().performTouchInput { down(Offset(12f, height / 2f)); up() }
        waitForIdle()
        assertEquals(12, value)
        slider().performTouchInput { swipe(Offset(12f, height / 2f), centerRight, durationMillis = 600) }
        waitForIdle()
        assertEquals(3, value)
    }

    @Test fun aDragKeepsGoingWhenTheRowChangesItsLayout() = runComposeUiTest {
        var value by mutableStateOf(3)
        var width by mutableStateOf(590.dp)
        val writes = mutableListOf<Int>()
        setContent { Surroundings(width) { CrossfadeSlider(value) { writes += it; value = it } } }
        fun trackWidth() = slider().fullBounds().width - 18f
        val stacked = trackWidth()
        val root = onNodeWithTag("root")
        val thumb = onNodeWithTag(NaviampSettingsSliderThumbTag, useUnmergedTree = true).fullBounds().center
        val slop = 18f
        root.performTouchInput {
            down(thumb)
            moveBy(Offset(slop, 0f))
            // From 3 s to 5 s.
            moveBy(Offset(stacked * 2f / 9f, 0f))
        }
        waitForIdle()
        slider().assertState("5 s")

        width = 700.dp
        waitForIdle()
        val beside = trackWidth()
        assertTrue(beside < stacked - 50f, "the slider did not change its layout: $stacked, $beside")
        // Another 3 s on the track as it is now.
        root.performTouchInput { moveBy(Offset(beside * 3f / 9f, 0f)) }
        waitForIdle()
        slider().assertState("8 s")

        width = 590.dp
        waitForIdle()
        root.performTouchInput { moveBy(Offset(stacked * 4f / 9f, 0f)); up() }
        waitForIdle()
        assertEquals(listOf(12), writes)
    }

    @Test fun aStoredValueOutsideTheStepsIsDrawnBeyondThem() = runComposeUiTest {
        var value by mutableStateOf(1)
        var writes = 0
        setContent { Surroundings(390.dp) { CrossfadeSlider(value) { writes++ } } }
        val atOne = onNodeWithTag(NaviampSettingsSliderThumbTag, useUnmergedTree = true).fullBounds().center.x
        value = 3
        waitForIdle()
        val atThree = onNodeWithTag(NaviampSettingsSliderThumbTag, useUnmergedTree = true).fullBounds().center.x
        assertTrue(atOne < atThree - 5f, "1 s at $atOne, 3 s at $atThree")
        assertEquals(0, writes)
    }

    @Test fun assistiveAdjustmentsMoveOneStepAtATime() = runComposeUiTest {
        var value by mutableStateOf(7)
        setContent { CrossfadeSlider(value) { value = it } }
        // Screen readers add or subtract one unit of the published range.
        fun adjust(direction: Int): Int {
            val range = slider().fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
            val unit = (range.range.endInclusive - range.range.start) / (range.steps + 1)
            slider().performSemanticsAction(SemanticsActions.SetProgress) { it(range.current + direction * unit) }
            waitForIdle()
            return value
        }
        assertEquals(listOf(8, 12, 12), List(3) { adjust(1) })
        assertEquals(listOf(8, 5, 3, 3), List(4) { adjust(-1) })
        value = 7
        waitForIdle()
        assertEquals(5, adjust(-1))
    }

    @Test fun arrowKeysMoveOneStepAndFollowTheReadingDirection() = runComposeUiTest {
        var value by mutableStateOf(5)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        setContent { Surroundings(390.dp, direction = direction) { CrossfadeSlider(value) { value = it } } }
        slider().requestFocus()
        fun press(key: Key): Int { slider().performKeyInput { pressKey(key) }; waitForIdle(); return value }
        assertEquals(8, press(Key.DirectionRight))
        assertEquals(5, press(Key.DirectionLeft))
        direction = LayoutDirection.Rtl
        waitForIdle()
        slider().requestFocus()
        assertEquals(3, press(Key.DirectionRight))
        assertEquals(5, press(Key.DirectionLeft))
    }

    @Test fun aDisabledSliderCannotBeChanged() = runComposeUiTest {
        var writes = 0
        setContent {
            NaviampSettingSliderRow(sliderId, "Crossfade length", null, 5, CrossfadeSteps, { "$it s" }, enabled = false) { writes++ }
        }
        slider().assertIsNotEnabled().performTouchInput { swipeRight() }
        waitForIdle()
        assertEquals(0, writes)
    }

    @Test fun aDisclosureRowHidesItsContentAndNamesItUntilOpened() = runComposeUiTest {
        var expanded by mutableStateOf(false)
        setContent {
            NaviampSettingDisclosureRow("test.section", "Advanced audio", "Sample rate matching", expanded, { expanded = !expanded }) {
                Text("Hidden control")
            }
        }
        val row = onNodeWithTag("test.section")
        row.assertRole(Role.Button).assertState("Collapsed").assertTextContains("Sample rate matching")
        onNodeWithText("Hidden control").assertDoesNotExist()
        row.performClick()
        row.assertState("Expanded")
        onNodeWithText("Hidden control").assertIsDisplayed()
        onNodeWithText("Sample rate matching", substring = true).assertDoesNotExist()
        row.performSemanticsAction(SemanticsActions.Collapse)
        waitForIdle()
        onNodeWithText("Hidden control").assertDoesNotExist()
    }

    @Test fun actionLinkAndCategoryRowsAreButtonsThatReadTheirTextAndOpen() = runComposeUiTest {
        val clicks = mutableListOf<String>()
        setContent {
            Column {
                NaviampSettingActionRow(actionId, "Albums", "Play without a break", "Gapless") { clicks += "action" }
                NaviampSettingLinkRow(NaviampSettingsCategory.AudioQuality, "Original") { clicks += "link" }
                NaviampSettingsCategoryRow(NaviampSettingsCategory.Playback, "Transitions", selected = false, compact = false) {
                    clicks += "category"
                }
            }
        }
        onNodeWithTag(actionId.value).assertRole(Role.Button).assertTextContains("Albums")
            .assertTextContains("Play without a break").assertTextContains("Gapless").performClick()
        onNodeWithTag(linkTag).assertRole(Role.Button).assertTextContains("Audio quality")
            .assertTextContains("Original").performClick()
        onNodeWithTag(playbackTag).assertRole(Role.Button).assertTextContains("Playback")
            .assertTextContains("Transitions").performClick()
        assertEquals(listOf("action", "link", "category"), clicks)
    }

    @Test fun aCompactCategoryRowReportsSelectionAndDropsItsSubtitle() = runComposeUiTest {
        var selected by mutableStateOf(true)
        setContent {
            NaviampSettingsCategoryRow(NaviampSettingsCategory.Playback, "Transitions", selected, compact = true) {}
        }
        val row = onNodeWithTag(playbackTag).assertIsSelected()
        onNodeWithText("Transitions", substring = true).assertDoesNotExist()
        onAllNodesWithTag(NaviampSettingsChevronTag, useUnmergedTree = true).assertCountEquals(0)
        selected = false
        waitForIdle()
        row.assertIsNotSelected()
    }

    @Test fun aGroupTitleIsAHeading() = runComposeUiTest {
        setContent { NaviampSettingsGroupCard("Between songs") { Text("Row") } }
        onNodeWithText("Between songs").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }

    @Test fun theChoiceControlSitsBesideItsLabelWhenThereIsRoom() = runComposeUiTest {
        setContent { Surroundings(390.dp) { EveryRow() } }
        val title = onNodeWithText("Transition", useUnmergedTree = true).fullBounds()
        val control = choiceControl().fullBounds()
        assertTrue(control.left >= title.right && control.top < title.bottom + 20f, "title $title, control $control")
    }

    @Test fun largeTextOnANarrowScreenStacksTheChoiceControlAndClipsNothing() = runComposeUiTest {
        var width by mutableStateOf(1000.dp)
        setContent { Surroundings(width, fontScale = 2f) { EveryRow() } }
        val naturalControl = choiceControl().fullBounds().size
        width = 320.dp
        waitForIdle()

        val control = choiceControl().fullBounds()
        val summary = onNodeWithText("How one track leads into the next.", useUnmergedTree = true).fullBounds()
        assertTrue(control.top >= summary.bottom, "control $control is not below $summary")
        assertEquals(naturalControl, control.size)

        val root = onNodeWithTag("root").fullBounds()
        allTags.forEach { tag ->
            val row = onNodeWithTag(tag, useUnmergedTree = true)
            val bounds = row.fullBounds()
            assertTrue(bounds.left >= root.left && bounds.right <= root.right + 0.5f, "$tag $bounds leaves $root")
            onAllNodes(hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true).fetchSemanticsNodes().forEach { node ->
                val inner = Rect(node.layoutInfo.coordinates.positionInRoot(), node.layoutInfo.coordinates.size.toSize())
                assertTrue(inner.left >= bounds.left - 0.5f && inner.right <= bounds.right + 0.5f &&
                    inner.top >= bounds.top - 0.5f && inner.bottom <= bounds.bottom + 0.5f, "$tag: $inner leaves $bounds")
            }
        }
        val texts = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
        assertTrue(texts.fetchSemanticsNodes().size > 10)
        texts.fetchSemanticsNodes().forEach { node ->
            val layouts = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            val layout = layouts.first()
            val widest = (0 until layout.lineCount).maxOf { layout.getLineRight(it) - layout.getLineLeft(it) }
            assertTrue(!layout.didOverflowHeight && widest <= layout.size.width + 1f,
                "${node.config[SemanticsProperties.Text]} is cut off")
        }
    }

    @Test fun rightToLeftPutsTheChevronsAndControlsOnTheLeft() = runComposeUiTest {
        setContent { Surroundings(390.dp, direction = LayoutDirection.Rtl) { EveryRow() } }
        val middle = onNodeWithTag("root").fullBounds().center.x
        listOf(playbackTag, actionId.value, linkTag).forEach { tag ->
            val chevron = onNode(hasTestTag(NaviampSettingsChevronTag) and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true)
            assertTrue(chevron.fullBounds().right < middle, "$tag chevron at ${chevron.fullBounds()}")
        }
        assertTrue(choiceControl().fullBounds().right < middle)
        val value = onNodeWithText("5 s", useUnmergedTree = true).fullBounds()
        assertTrue(value.right <= slider().fullBounds().left)
    }

    @Test fun aHighlightedRowScrollsIntoViewAndTheEmphasisEnds() = runComposeUiTest {
        var highlighted by mutableStateOf<NaviampSettingId?>(null)
        setContent {
            Surroundings(390.dp) {
                CompositionLocalProvider(LocalNaviampSettingsHighlight provides highlighted) {
                    Column(Modifier.height(200.dp).verticalScroll(rememberScrollState())) {
                        Spacer(Modifier.height(1000.dp))
                        NaviampSettingToggleRow(toggleId, "Equalizer", null, checked = false) {}
                    }
                }
            }
        }
        val row = onNodeWithTag(toggleId.value)
        row.assertIsNotDisplayed()
        mainClock.autoAdvance = false
        highlighted = toggleId
        mainClock.advanceTimeBy(700)
        row.assertIsDisplayed()
        fun corner(): Color = row.captureToImage().toPixelMap()[2, 2]
        val during = corner()
        mainClock.advanceTimeBy(3_000)
        val after = corner()
        assertNotEquals(during, after)
        // A one-shot emphasis: it does not come back while the setting stays highlighted.
        mainClock.advanceTimeBy(3_000)
        assertEquals(after, corner())
    }

    @Composable
    private fun CrossfadeSlider(value: Int, onValueChange: (Int) -> Unit) {
        NaviampSettingSliderRow(sliderId, "Crossfade length", "Overlap songs.", value, CrossfadeSteps, { "$it s" },
            onValueChange = onValueChange)
    }

    @Composable
    private fun EveryRow(summary: String? = "How one track leads into the next.") {
        NaviampSettingsCategoryRow(NaviampSettingsCategory.Playback, summary?.let { "Transitions, volume and equalizer" },
            selected = false, compact = false) {}
        NaviampSettingsGroupCard("Between songs") {
            NaviampSettingChoiceRow(choiceId, "Transition", summary, modes, "Crossfade", { it }) {}
            NaviampSettingSliderRow(sliderId, "Crossfade length", summary?.let { "Overlap the end of one song with the next." },
                5, CrossfadeSteps, { "$it s" }) {}
            NaviampSettingToggleRow(toggleId, "Equalizer", summary?.let { "Adjust the balance of bass, mids and treble." }, true) {}
            NaviampSettingActionRow(actionId, "Albums", summary?.let { "Play consecutive album tracks without a break." }, "Gapless") {}
        }
        NaviampSettingDisclosureRow("test.section", "Advanced audio", "Sample rate matching and resampling quality", false, {}) {}
        NaviampSettingLinkRow(NaviampSettingsCategory.AudioQuality, "Original") {}
    }

    @Composable
    private fun Surroundings(
        width: Dp,
        fontScale: Float = 1f,
        direction: LayoutDirection = LayoutDirection.Ltr,
        content: @Composable () -> Unit,
    ) {
        CompositionLocalProvider(
            LocalDensity provides Density(1f, fontScale),
            LocalLayoutDirection provides direction,
        ) {
            // Taller than the window at large text sizes; squeezed rows would hide real clipping.
            Column(Modifier.requiredWidth(width).wrapContentHeight(Alignment.Top, unbounded = true).testTag("root")) { content() }
        }
    }

    private fun ComposeUiTest.slider() =
        onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo) and hasAnyAncestor(hasTestTag(sliderId.value)))

    private fun ComposeUiTest.choiceControl() = onNodeWithTag(NaviampSettingsChoiceControlTag, useUnmergedTree = true)

    private fun SemanticsNodeInteraction.assertRole(role: Role) =
        assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, role))

    private fun SemanticsNodeInteraction.assertState(state: String) =
        assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, state))

    /** Unclipped layout bounds: `boundsInRoot` is clipped, so it hides content cut off by its row. */
    private fun SemanticsNodeInteraction.fullBounds(): Rect {
        val coordinates = fetchSemanticsNode().layoutInfo.coordinates
        return Rect(coordinates.positionInRoot(), coordinates.size.toSize())
    }

    private companion object {
        val CrossfadeSteps = listOf(3, 5, 8, 12)
    }
}
