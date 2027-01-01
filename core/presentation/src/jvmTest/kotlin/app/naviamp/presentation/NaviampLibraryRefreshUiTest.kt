package app.naviamp.presentation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.naviamp.domain.Album
import app.naviamp.domain.AlbumId
import app.naviamp.domain.provider.MediaPage
import app.naviamp.domain.provider.MediaPageRequest
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.ui.NaviampColors
import app.naviamp.ui.NaviampLibraryActions
import app.naviamp.ui.NaviampLibraryView
import app.naviamp.ui.NaviampLibraryContent
import app.naviamp.ui.NaviampLibraryViewportState
import app.naviamp.ui.NaviampMediaActions
import app.naviamp.ui.rememberNaviampLibraryViewportState
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalTestApi::class)
class NaviampLibraryRefreshUiTest {
    @Test
    fun refreshReturnsToTopAndTheIndicatorShowsAlbumsAddedByExplicitAndAutomaticSyncs() = runComposeUiTest {
        val saved = FakeSavedLibrary()
        var titles = List(100) { "Album %03d".format(it) }
        val provider = object : MediaProvider by FakeCoreMediaProvider() {
            override suspend fun albumsPage(request: MediaPageRequest) = MediaPage(
                titles.map { Album(AlbumId(it), it, "Artist", null, null) }, 0, request.limit, false)
        }
        val store = NaviampCoreStateStore().apply { useSource("source") }
        // Mirrors the app, whose provider source returns a new decorator for every lookup.
        val controller = NaviampCoreCatalogController(store, { object : MediaProvider by provider {} },
            libraryLists = saved.refresher)
        val albums = NaviampCoreCommand.Library.ChangeView(NaviampLibraryView.Albums)
        runBlocking {
            controller.dispatch(albums)
            controller.execute(albums)
        }
        lateinit var viewport: NaviampLibraryViewportState
        setContent {
            val state by store.state.collectAsState()
            viewport = rememberNaviampLibraryViewportState()
            Box(Modifier.height(500.dp)) {
                NaviampLibraryContent(NaviampColors(), state.shell.library, NaviampLibraryActions(
                    onViewChanged = {}, onQueryChanged = {}, onRefresh = {}, onLoadMore = {},
                    onJumpToLetter = {}, onTrackAction = {},
                    onAddedItemsDismissed = { view, generation ->
                        controller.dispatch(NaviampCoreCommand.Library.AcknowledgeAddedItems(view, generation))
                    },
                    onAddedItemsSeen = { view, ids ->
                        runBlocking { controller.execute(NaviampCoreCommand.Library.MarkAddedItemsSeen(view, ids)) }
                    },
                    onShowRange = { view, first, last ->
                        runBlocking { controller.execute(NaviampCoreCommand.Library.ShowRange(view, first, last)) }
                    },
                ), NaviampMediaActions({}, {}), viewport)
            }
        }
        val list = { viewport.listState(NaviampLibraryView.Albums) }
        runOnIdle { list().requestScrollToItem(80) }
        waitForIdle()

        titles = titles + "Album 050 Deluxe"
        runBlocking { controller.execute(NaviampCoreCommand.Library.Refresh) }
        waitForIdle()
        runOnIdle {
            assertEquals(0, list().firstVisibleItemIndex)
            assertEquals(0, list().firstVisibleItemScrollOffset)
        }
        onNodeWithText("1 new album").assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
            .performClick()
        waitForIdle()
        onNodeWithText("Album 050 Deluxe").assertIsDisplayed()
        onNode(isFocused()).assert(hasText("Album 050 Deluxe", substring = true))
        runOnIdle { assertEquals(51, list().firstVisibleItemIndex) }
        onNodeWithText("1 new album").assertDoesNotExist()

        runOnIdle { list().requestScrollToItem(80) }
        runBlocking { controller.execute(NaviampCoreCommand.Library.Refresh) }
        waitForIdle()
        runOnIdle { assertEquals(0, list().firstVisibleItemIndex) }
        onNodeWithText("1 new album").assertDoesNotExist()

        // Dismissing acknowledges the report without moving the list.
        titles = titles + "Album 090 Bonus"
        runBlocking { controller.execute(NaviampCoreCommand.Library.Refresh) }
        waitForIdle()
        onNodeWithContentDescription("Dismiss").performClick()
        waitForIdle()
        onNodeWithText("1 new album").assertDoesNotExist()
        runOnIdle {
            assertEquals(0, list().firstVisibleItemIndex)
            assertNull(store.state.value.shell.library.albums.addedItems)
        }

        // Reopening Albums when the list is due syncs in the background; the rows must not move at all.
        runOnIdle { list().requestScrollToItem(80) }
        waitForIdle()
        val anchor = onNodeWithText("Album 079").getBoundsInRoot()
        titles = titles + "Album 020 Live" + "Album 060 Remix"
        saved.now += 24 * 60 * 60 * 1000L
        runBlocking {
            controller.dispatch(albums)
            controller.execute(albums)
        }
        waitForIdle()
        onNodeWithText("2 new albums").assertIsDisplayed()
        runOnIdle { assertEquals(82, list().firstVisibleItemIndex) }
        assertEquals(anchor, onNodeWithText("Album 079").getBoundsInRoot())

        // Scrolling one new album into view leaves only the other in the notice.
        runOnIdle { list().requestScrollToItem(19) }
        waitForIdle()
        onNodeWithText("Album 020 Live").assertIsDisplayed()
        onNodeWithText("1 new album").assertIsDisplayed()
        runOnIdle { assertEquals(listOf("Album 060 Remix"), store.state.value.shell.library.albums.addedItems?.ids) }

        // A row under the notice has not been seen.
        runOnIdle { list().requestScrollToItem(63) }
        waitForIdle()
        runOnIdle { assertEquals(63, list().firstVisibleItemIndex) }
        onNodeWithText("1 new album").assertIsDisplayed()

        onNodeWithText("1 new album").performClick()
        waitForIdle()
        onNodeWithText("1 new album").assertDoesNotExist()
        onNode(isFocused()).assert(hasText("Album 060 Remix", substring = true))
    }
}
