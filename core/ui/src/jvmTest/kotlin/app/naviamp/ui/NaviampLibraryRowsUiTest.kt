package app.naviamp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runDesktopComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Long lists of which only the rows around the visible ones are loaded, on the phone's page and on the TV's. */
@OptIn(ExperimentalTestApi::class)
class NaviampLibraryRowsUiTest {
    /** Loads 100 rows around the visible ones, as Core does; while [holds] they arrive later. */
    private class Rows(var titles: List<String> = List(15_000) { title(it) }) {
        var screen by mutableStateOf(NaviampLibraryScreenUi(selectedView = NaviampLibraryView.Albums, albums = at(0)))
        var isOpen by mutableStateOf(true)
        var holds = false
        val ranges = mutableListOf<IntRange>()

        fun at(first: Int, generation: Long = 0): NaviampLibraryCatalogUi {
            val start = (first - 45).coerceIn(0, (titles.size - 100).coerceAtLeast(0))
            return NaviampLibraryCatalogUi(refreshGeneration = generation).withItems(
                titles.drop(start).take(100).map { SharedMediaItemUi(it, it, "Artist") }, start, titles.size)
        }

        fun show(first: Int) {
            screen = screen.copy(albums = at(first))
        }

        fun arrive() = show(ranges.last().first)

        val actions = NaviampLibraryActions(
            onViewChanged = {}, onQueryChanged = {}, onRefresh = {}, onLoadMore = {}, onJumpToLetter = {}, onTrackAction = {},
            onShowRange = { view, first, last ->
                assertEquals(screen.selectedView, view)
                ranges += first..last
                if (!holds && !(screen.albums.itemsStart <= (first - 10).coerceAtLeast(0) &&
                        screen.albums.itemAt((last + 10).coerceAtMost(titles.lastIndex)) != null)) show(first)
            },
        )
    }

    /** One of the two pages. */
    private interface Page {
        fun firstVisible(): Int
        fun heights(): Set<Int>
        fun scrollTo(index: Int)
        fun pressDown(times: Int)
        fun row(title: String): SemanticsNodeInteraction
        val rowsDown: Int
    }

    private fun onBoth(test: ComposeUiTest.(Rows, Page) -> Unit) {
        for (isTelevision in listOf(false, true)) runDesktopComposeUiTest(1280, 720) {
            val fixture = Rows()
            lateinit var page: Page
            setContent { page = if (isTelevision) televisionPage(fixture) else phonePage(fixture) }
            waitForIdle()
            test(fixture, page)
        }
    }

    @Composable
    private fun ComposeUiTest.phonePage(rows: Rows): Page {
        val viewport = rememberNaviampLibraryViewportState()
        val list = viewport.listState(NaviampLibraryView.Albums)
        if (rows.isOpen) MovesFocusDown {
            NaviampLibraryContent(NaviampColors(), rows.screen, rows.actions, NaviampMediaActions({}, {}), viewport)
        } else Text("Details")
        return object : Page {
            override fun firstVisible() = list.firstVisibleItemIndex
            override fun heights() = list.layoutInfo.visibleItemsInfo.map { it.size }.toSet()
            override fun scrollTo(index: Int) = list.requestScrollToItem(index)
            override fun pressDown(times: Int) = press(times)
            override fun row(title: String) = onNodeWithText(title, substring = true)
            override val rowsDown = 1
        }
    }

    @Composable
    private fun ComposeUiTest.televisionPage(rows: Rows): Page {
        val viewport = rememberNaviampTelevisionLibraryState()
        val grid = viewport.grid(NaviampLibraryView.Albums)
        val firstItem = remember { FocusRequester() }
        if (rows.isOpen) MovesFocusDown {
            TelevisionLibrary(rows.screen, NaviampColors.Dark, rows.actions, NaviampMediaActions({}, {}), viewport, firstItem)
        } else Text("Details")
        return object : Page {
            override fun firstVisible() = grid.firstVisibleItemIndex
            override fun heights() = grid.layoutInfo.visibleItemsInfo.map { it.size.height }.toSet()
            override fun scrollTo(index: Int) = grid.requestScrollToItem(index)
            override fun pressDown(times: Int) = press(times)
            override fun row(title: String) = onNodeWithTag(TelevisionLibraryItemTagPrefix + title)
            override val rowsDown get() = grid.layoutInfo.visibleItemsInfo.count { it.offset.y == grid.layoutInfo.visibleItemsInfo.first().offset.y }
        }
    }

    /** As Android does with a key that nothing in the page takes. */
    @Composable
    private fun MovesFocusDown(content: @Composable () -> Unit) {
        val focus = LocalFocusManager.current
        Box(Modifier.fillMaxSize().onKeyEvent {
            it.type == KeyEventType.KeyDown && it.key == Key.DirectionDown && focus.moveFocus(FocusDirection.Down)
        }) { content() }
    }

    private fun ComposeUiTest.press(times: Int) = repeat(times) {
        onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        waitForIdle()
    }

    private fun Page.row(index: Int) = row(title(index))

    private fun SemanticsNodeInteraction.focus() = performSemanticsAction(SemanticsActions.RequestFocus)

    @Test
    fun anyPositionShowsASilentPlaceholderOfTheSameHeightAndThenTheRow() = onBoth { rows, page ->
        val heights = page.heights()
        for (target in listOf(9_000, 14_900, 300)) {
            rows.holds = true
            runOnIdle { page.scrollTo(target) }
            waitForIdle()
            page.row(target).assertDoesNotExist()
            assertEquals(heights, page.heights(), "The rows do not jump when they arrive")
            // The whole page: nothing is announced, can be pressed or can get the focus between the controls and the rail.
            val nodes = onRoot(useUnmergedTree = true).fetchSemanticsNode().withChildren()
            assertTrue(nodes.none { node -> node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.any { it.text.startsWith("Album 0") || it.text.startsWith("Album 1") } })
            assertTrue(target in rows.ranges.last())
            runOnIdle { rows.holds = false; rows.arrive() }
            waitForIdle()
            page.row(target).assertIsDisplayed()
            assertEquals(heights, page.heights())
            assertEquals(target / page.rowsDown, page.firstVisible() / page.rowsDown)
        }
    }

    /** The first start after an update reads nothing until the saved library is converted. */
    @Test
    fun aListThatOpensSlowlyShowsThatItLoadsUntilSomethingArrives() {
        val texts = mapOf(
            NaviampLibraryView.Albums to ("Loading albums…" to "No library albums found."),
            NaviampLibraryView.Artists to ("Loading artists…" to "No library artists found."),
        )
        val ends = mapOf(
            "rows" to NaviampLibraryCatalogUi().withItems(listOf(SharedMediaItemUi("a", "Arrived", ""))),
            "empty" to NaviampLibraryCatalogUi(),
            "failure" to NaviampLibraryCatalogUi(syncStatus = NaviampLibrarySyncStatusUi(NaviampLibraryStatus.LoadFailed())),
        )
        for ((view, expected) in texts) for ((end, catalog) in ends) onBoth { rows, _ ->
            rows.holds = true
            val (loading, empty) = expected
            val failed = "Could not load library."
            fun show(catalog: NaviampLibraryCatalogUi) = runOnIdle {
                rows.screen = NaviampLibraryScreenUi(selectedView = view).let {
                    if (view == NaviampLibraryView.Albums) it.copy(albums = catalog) else it.copy(artists = catalog)
                }
            }
            // An earlier try had failed.
            val opening = NaviampLibraryCatalogUi(opening = true,
                syncStatus = NaviampLibrarySyncStatusUi(NaviampLibraryStatus.LoadFailed()))
            mainClock.autoAdvance = false
            fun assertShows(vararg shown: String) = listOf(loading, empty, failed).forEach { text ->
                onAllNodesWithText(text).assertCountEquals(if (text in shown) 1 else 0)
            }

            show(opening)
            mainClock.advanceTimeBy(100)
            assertShows()
            show(catalog)
            mainClock.advanceTimeBy(1_000)
            onAllNodesWithText(loading).assertCountEquals(0)

            show(opening)
            mainClock.advanceTimeBy(1_000)
            assertShows(loading)
            mainClock.advanceTimeBy(30_000)
            assertShows(loading)
            show(catalog)
            mainClock.advanceTimeBy(100)
            when (end) {
                "rows" -> assertShows()
                "empty" -> assertShows(empty)
                else -> assertShows(empty, failed)
            }
        }
    }

    @Test
    fun keysPassTheBorderOfWhatIsLoadedAndKeepTheFocus() = onBoth { _, page ->
        page.row(0).focus()
        waitForIdle()
        page.pressDown(130)
        onNode(isFocused()).assertIsDisplayed()
        page.row(130 * page.rowsDown).assertIsFocused()
    }

    @Test
    fun aKeyWaitsAtARowThatIsNotLoadedYet() = onBoth { rows, page ->
        page.row(0).focus()
        waitForIdle()
        rows.holds = true
        page.pressDown(130)
        val last = 99 / page.rowsDown * page.rowsDown
        page.row(last).assertIsFocused()
        runOnIdle { rows.holds = false; rows.arrive() }
        page.pressDown(1)
        page.row(last + page.rowsDown).assertIsFocused()
    }

    @Test
    fun leftInTheFirstColumnGoesToTheLettersAlsoWhenTheRowAboveIsNotLoaded() = runDesktopComposeUiTest(1280, 720) {
        val rows = Rows()
        lateinit var page: Page
        setContent { page = televisionPage(rows) }
        waitForIdle()
        val first = 100 * page.rowsDown
        runOnIdle { page.scrollTo(first) }
        waitForIdle()
        page.row(first).focus()
        runOnIdle {
            rows.holds = true
            rows.screen = rows.screen.copy(albums = NaviampLibraryCatalogUi().withItems(
                rows.titles.drop(first).take(100).map { SharedMediaItemUi(it, it, "Artist") }, first, rows.titles.size))
        }
        waitForIdle()
        page.row(first).assertIsFocused()

        onRoot().performKeyInput { pressKey(Key.DirectionLeft) }
        waitForIdle()

        onNodeWithTag(TelevisionLibraryLetterTagPrefix + 'A').assertIsFocused()
    }

    @Test
    fun returningFromAnAlbumFindsItsRowAlsoWhenItMovedOrIsNotLoadedAnyMore() = onBoth { rows, page ->
        val album = title(7_000)
        fun open() {
            runOnIdle { page.scrollTo(7_000) }
            waitForIdle()
            page.row(7_000).focus()
            waitForIdle()
            runOnIdle { rows.isOpen = false }
            waitForIdle()
        }
        open()
        runOnIdle { rows.show(100); rows.isOpen = true }
        waitForIdle()
        page.row(album).assertIsFocused()

        open()
        runOnIdle {
            rows.titles = List(400) { "Aardvark $it" } + rows.titles
            rows.show(7_400)
            rows.isOpen = true
        }
        waitForIdle()
        page.row(album).assertIsFocused()
    }

    @Test
    fun rowsThatComeAboveLeaveTheVisibleOnesWhereTheyAre() = onBoth { rows, page ->
        runOnIdle { page.scrollTo(7_000) }
        waitForIdle()
        val before = page.row(7_000).getBoundsInRoot()
        runOnIdle {
            rows.titles = List(400) { "Aardvark $it" } + rows.titles
            rows.show(7_400)
        }
        waitForIdle()
        assertEquals(before, page.row(7_000).getBoundsInRoot())
        assertEquals(7_400 / page.rowsDown, page.firstVisible() / page.rowsDown)
    }

    @Test
    fun addedItemsThatAreNotLoadedAreFocusedWhenTheyArrive() = onBoth { rows, page ->
        runOnIdle {
            rows.holds = true
            rows.screen = rows.screen.copy(albums = rows.screen.albums.copy(
                addedItems = NaviampLibraryAddedItems(listOf(title(8_000)), 8_000), addedItemsGeneration = 1))
        }
        waitForIdle()
        onNodeWithTag(LibraryNewItemsIndicatorTestTag).performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        page.row(8_000).assertDoesNotExist()
        runOnIdle { rows.holds = false; rows.arrive() }
        waitForIdle()
        page.row(8_000).assertIsFocused()
    }

    @Test
    fun aJumpToRowsThatAreNotLoadedLandsOnTheirPosition() = onBoth { rows, page ->
        runOnIdle {
            rows.screen = rows.screen.copy(albums = rows.at(12_000),
                jumpRequest = NaviampLibraryJumpUi(NaviampLibraryView.Albums, 'M', 1, 12_000))
        }
        waitForIdle()
        page.row(12_000).assertIsDisplayed()
        // The TV keeps a little of the row above in view.
        assertTrue(12_000 / page.rowsDown - page.firstVisible() / page.rowsDown in 0..1)
    }

    @Test
    fun theLetterRailShowsTheLetterOfTheFirstLoadedVisibleRow() = runDesktopComposeUiTest(400, 1000) {
        val rows = Rows(List(1_000) { if (it < 505) "Delta $it" else "Golf $it" })
        lateinit var page: Page
        setContent { page = phonePage(rows) }
        waitForIdle()
        assertEquals(4f, railLetter())
        runOnIdle {
            rows.holds = true
            page.scrollTo(500)
        }
        waitForIdle()
        assertEquals(4f, railLetter(), "It stays while nothing on screen is loaded")
        runOnIdle {
            rows.screen = rows.screen.copy(albums = NaviampLibraryCatalogUi().withItems(
                rows.titles.drop(505).take(100).map { SharedMediaItemUi(it, it, "Artist") }, 505, 1_000))
        }
        waitForIdle()
        assertEquals(7f, railLetter())
    }

    private fun ComposeUiTest.railLetter() = onNodeWithTag(NaviampLibraryLetterRailTestTag).fetchSemanticsNode()
        .config[SemanticsProperties.ProgressBarRangeInfo].current

    private fun androidx.compose.ui.semantics.SemanticsNode.withChildren(): List<androidx.compose.ui.semantics.SemanticsNode> =
        listOf(this) + children.flatMap { it.withChildren() }

    private companion object {
        fun title(index: Int) = "Album " + index.toString().padStart(5, '0')
    }
}
