package app.naviamp.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

/** Five columns wide. A television shows little more than one row below the page's controls. */
@OptIn(ExperimentalTestApi::class)
class NaviampTelevisionGridFocusTest {
    @Test fun verticalMovesKeepTheColumnWhenTheRowIsOnTheScreen() = verifyColumnIsKept(height = 700.dp)

    @Test fun downKeepsTheColumnWhenTheRowIsNotLaidOutYet() = verifyColumnIsKept(height = 200.dp)

    private fun verifyColumnIsKept(height: Dp) = runComposeUiTest {
        setContent { Fixture(itemCount = 30, start = 3, height = height) }
        expect(3)
        for (index in listOf(8, 13, 18, 23, 28)) press(Key.DirectionDown).expect(index)
        for (index in listOf(23, 18, 13, 8, 3)) press(Key.DirectionUp).expect(index)
    }

    @Test fun upKeepsTheColumnWhenTheRowIsNotLaidOutYet() = runComposeUiTest {
        setContent { Fixture(itemCount = 30, start = 21) }
        expect(21)
        for (index in listOf(16, 11, 6, 1)) press(Key.DirectionUp).expect(index)
    }

    @Test fun downToAShorterLastRowFocusesItsLastItem() = runComposeUiTest {
        var ends = 0
        setContent { Fixture(itemCount = 12, start = 8, onEndReached = { ends++ }) }
        press(Key.DirectionDown).expect(11)
        runOnIdle { assertEquals(0, ends) }
        press(Key.DirectionUp).expect(6)
        press(Key.DirectionDown).expect(11)
        press(Key.DirectionDown).expect(11)
        runOnIdle { assertEquals(1, ends) }
    }

    @Test fun downInTheLastRowStaysWithoutMoreItems() = runComposeUiTest {
        setContent { Fixture(itemCount = 12, start = 10) }
        press(Key.DirectionDown).expect(10)
    }

    @Test fun edgesOfTheGridStillLeaveIt() = runComposeUiTest {
        var up = 0
        var left = 0
        setContent { Fixture(itemCount = 12, start = 5, onUp = { up++ }, onLeft = { left++ }) }
        press(Key.DirectionLeft)
        runOnIdle { assertEquals(1, left) }
        press(Key.DirectionUp).expect(0)
        runOnIdle { assertEquals(0, up) }
        press(Key.DirectionUp)
        runOnIdle { assertEquals(1, up) }
    }

    @Test fun downReachesARowThatWasAddedLater() = runComposeUiTest {
        val count = mutableStateOf(10)
        setContent { Fixture(count.value, start = 8, onEndReached = { count.value = 20 }) }
        press(Key.DirectionDown).expect(8)
        press(Key.DirectionDown).expect(13)
    }

    @Test fun quickPressesEachMoveOneStep() {
        for (gap in listOf(0L, 8L, 16L, 24L, 32L, 48L, 80L)) runComposeUiTest {
            setContent { Fixture(itemCount = 40, start = 3) }
            expect(3)
            pressQuickly(gap, List(6) { Key.DirectionDown })
            expect(33, "Down with $gap ms between presses")
            pressQuickly(gap, List(6) { Key.DirectionUp })
            expect(3, "Up with $gap ms between presses")
        }
    }

    @Test fun aSidewaysKeyContinuesFromTheRowThatIsStillLoading() = runComposeUiTest {
        setContent { Fixture(itemCount = 30, start = 3) }
        expect(3)
        pressQuickly(0, listOf(Key.DirectionDown, Key.DirectionRight))
        expect(9)
        pressQuickly(0, listOf(Key.DirectionDown, Key.DirectionLeft))
        expect(13)
    }

    @Test fun quickPressesStopInTheLastRow() = runComposeUiTest {
        setContent { Fixture(itemCount = 12, start = 3) }
        expect(3)
        pressQuickly(0, List(6) { Key.DirectionDown })
        expect(11)
    }

    @Test fun quickPressesUpLeaveTheGridFromTheFirstRow() = runComposeUiTest {
        var up = 0
        setContent { Fixture(itemCount = 30, start = 13, onUp = { up++ }) }
        expect(13)
        pressQuickly(0, List(3) { Key.DirectionUp })
        waitForIdle()
        assertEquals(1, up)
    }

    @Test fun selectOpensTheCardThatIsOnItsWay() {
        for (key in listOf(Key.DirectionCenter, Key.Enter, Key.Spacebar)) runComposeUiTest {
            val opened = mutableListOf<Int>()
            setContent { Fixture(itemCount = 30, start = 3, onOpen = { opened += it }) }
            expect(3)
            pressQuickly(0, listOf(Key.DirectionDown, key))
            expect(8)
            assertEquals(listOf(8), opened)
            press(key)
            runOnIdle { assertEquals(listOf(8, 8), opened) }
        }
    }

    @Test fun selectReleasedAfterTheMoveOpensTheNewCardOnce() = runComposeUiTest {
        val opened = mutableListOf<Int>()
        setContent { Fixture(itemCount = 30, start = 3, onOpen = { opened += it }) }
        expect(3)
        mainClock.autoAdvance = false
        onNode(isFocused()).performKeyInput {
            keyDown(Key.DirectionDown)
            keyUp(Key.DirectionDown)
            keyDown(Key.DirectionCenter)
        }
        mainClock.advanceTimeBy(500)
        onNode(isFocused()).performKeyInput { keyUp(Key.DirectionCenter) }
        mainClock.autoAdvance = true
        expect(8)
        assertEquals(listOf(8), opened)
    }

    @Test fun aKeyAfterSelectDoesNotChangeTheCardThatOpens() = runComposeUiTest {
        val opened = mutableListOf<Int>()
        setContent { Fixture(itemCount = 30, start = 3, onOpen = { opened += it }) }
        expect(3)
        pressQuickly(0, listOf(Key.DirectionDown, Key.DirectionCenter, Key.DirectionDown, Key.DirectionCenter))
        expect(8)
        assertEquals(listOf(8), opened)
    }

    @Test fun aKeyThatCannotLeaveTheGridKeepsTheMove() = runComposeUiTest {
        setContent { Fixture(itemCount = 30, start = 0) }
        expect(0)
        pressQuickly(0, listOf(Key.DirectionDown, Key.DirectionLeft))
        expect(5)
        pressQuickly(0, listOf(Key.DirectionDown, Key.VolumeUp))
        expect(10)
        pressQuickly(0, List(4) { Key.DirectionUp })
        expect(0)
    }

    @Test fun leavingTheFirstColumnEndsTheMove() = runComposeUiTest {
        val outside = FocusRequester()
        setContent { Fixture(itemCount = 30, start = 0, outside = outside, onLeft = { outside.requestFocus() }) }
        expect(0)
        pressQuickly(0, listOf(Key.DirectionDown, Key.DirectionLeft))
        onNodeWithTag("outside").assertIsFocused()
    }

    @Test fun focusTakenByThePageEndsTheMove() = runComposeUiTest {
        val opened = mutableListOf<Int>()
        val outside = FocusRequester()
        setContent { Fixture(itemCount = 30, start = 3, outside = outside, onOpen = { opened += it }) }
        expect(3)
        mainClock.autoAdvance = false
        onNode(isFocused()).performKeyInput {
            for (key in listOf(Key.DirectionDown, Key.DirectionCenter)) {
                keyDown(key)
                keyUp(key)
            }
        }
        runOnUiThread { outside.requestFocus() }
        mainClock.advanceTimeBy(500)
        mainClock.autoAdvance = true
        onNodeWithTag("outside").assertIsFocused()
        assertEquals(emptyList(), opened)
    }

    @Test fun theFocusedRowRestsAtTheSamePlaceAfterEveryMove() = runComposeUiTest {
        setContent { Fixture(itemCount = 30, start = 3) }
        fun top(index: Int) = onNodeWithTag(tag(index)).getUnclippedBoundsInRoot().top
        press(Key.DirectionDown).expect(8)
        val expected = top(8)
        press(Key.DirectionDown).expect(13)
        assertEquals(expected, top(13))
        press(Key.DirectionUp).expect(8)
        assertEquals(expected, top(8))
    }

    @Test fun keysOntoCardsThatAreNotLoadedArriveWithTheirItems() = runComposeUiTest {
        val loaded = mutableStateOf(0..9)
        setContent { Fixture(itemCount = 40, start = 3, loaded = loaded.value) }
        press(Key.DirectionDown).expect(8)
        pressQuickly(0, listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionRight))
        expect(8)
        runOnIdle { loaded.value = 0..29 }
        expect(19)
        // The rows that were scrolled past are not kept for ever either.
        runOnIdle { loaded.value = 15..39 }
        pressQuickly(0, listOf(Key.DirectionUp, Key.DirectionUp))
        expect(19)
        runOnIdle { loaded.value = 0..29 }
        expect(9)
    }

    @Test fun theFocusArrivesAlsoWhenTheCardItLeavesIsNotLoadedAnyMore() = runComposeUiTest {
        val loaded = mutableStateOf(0..9)
        setContent { Fixture(itemCount = 400, start = 8, loaded = loaded.value) }
        expect(8)
        pressQuickly(0, List(40) { Key.DirectionDown })
        expect(8)
        runOnIdle { loaded.value = 180..239 }
        expect(208)
        press(Key.DirectionUp).expect(203)
    }

    @Test fun aCardThatIsNotLoadedCannotBeOpenedAndCanBeLeft() = runComposeUiTest {
        val opened = mutableListOf<Int>()
        setContent { Fixture(itemCount = 30, start = 8, loaded = 0..9, onOpen = { opened += it }) }
        expect(8)
        pressQuickly(0, listOf(Key.DirectionDown, Key.DirectionCenter, Key.DirectionUp))
        expect(8)
        assertEquals(emptyList(), opened)
        press(Key.DirectionUp).expect(3)
    }

    @Composable
    private fun Fixture(
        itemCount: Int,
        start: Int,
        height: Dp = 200.dp,
        loaded: IntRange = 0 until itemCount,
        onUp: (() -> Unit)? = null,
        onLeft: (() -> Unit)? = null,
        onEndReached: (() -> Unit)? = null,
        onOpen: (Int) -> Unit = {},
        outside: FocusRequester? = null,
    ) = NaviampRemoteFocusHost(760.dp, height) {
        if (outside != null) Box(Modifier.size(1.dp).testTag("outside").focusRequester(outside).focusable())
        TelevisionMediaGrid(
            items = loaded.map { TelevisionMediaGridItem("$it", "Album $it", "Artist", null, SharedMediaItemKind.Album) { onOpen(it) } },
            start = loaded.first,
            total = itemCount,
            colors = NaviampColors.Dark,
            focusRequest = TelevisionGridFocusRequest(start, generation = 1),
            onUpFromFirstRow = onUp,
            onLeftFromFirstColumn = onLeft,
            onEndReached = onEndReached,
        )
    }

    private fun ComposeUiTest.press(key: Key): ComposeUiTest {
        waitForIdle()
        onNode(isFocused()).performKeyInput { pressKey(key) }
        return this
    }

    /** Sends every key to whatever has the focus at that moment, without waiting for the grid to settle. */
    private fun ComposeUiTest.pressQuickly(gapMillis: Long, keys: List<Key>) {
        waitForIdle()
        mainClock.autoAdvance = false
        for (key in keys) {
            onNode(isFocused()).performKeyInput {
                keyDown(key)
                keyUp(key)
            }
            if (gapMillis > 0) mainClock.advanceTimeBy(gapMillis, ignoreFrameDuration = true)
        }
        mainClock.advanceTimeBy(500)
        mainClock.autoAdvance = true
    }

    private fun ComposeUiTest.expect(index: Int, message: String? = null) {
        waitForIdle()
        onNode(isFocused()).assert(hasTestTag(tag(index))) { message.orEmpty() }
    }

    private fun tag(index: Int) = "television-grid-item:$index"
}
