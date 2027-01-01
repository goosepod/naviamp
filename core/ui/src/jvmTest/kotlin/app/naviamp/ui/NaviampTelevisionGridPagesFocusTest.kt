package app.naviamp.ui

import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlin.test.Test

/** Every television page with a cover grid, at the size that is left for it on a television: five columns. */
@OptIn(ExperimentalTestApi::class)
class NaviampTelevisionGridPagesFocusTest {
    @Test fun libraryAlbumsKeepTheColumn() = verifyLibrary(NaviampLibraryView.Albums)
    @Test fun libraryArtistsKeepTheColumn() = verifyLibrary(NaviampLibraryView.Artists)

    private fun verifyLibrary(view: NaviampLibraryView) = runComposeUiTest {
        val catalog = NaviampLibraryCatalogUi(items = List(18) { SharedMediaItemUi("$it", "Item $it", "Artist") })
        setContent {
            NaviampRemoteFocusHost(805.dp, 300.dp) {
                TelevisionLibrary(
                    NaviampLibraryScreenUi(selectedView = view, artists = catalog, albums = catalog),
                    NaviampColors.Dark,
                    NaviampLibraryActions(onViewChanged = {}, onQueryChanged = {}, onRefresh = {},
                        onLoadMore = {}, onJumpToLetter = {}, onTrackAction = {}),
                    NaviampMediaActions({}, {}),
                    rememberNaviampTelevisionLibraryState(),
                    remember { FocusRequester() },
                )
            }
        }
        val selector = TelevisionLibraryViewTagPrefix + view.name
        fun item(index: Int) = TelevisionLibraryItemTagPrefix + index
        onNodeWithTag(selector).performSemanticsAction(SemanticsActions.RequestFocus)
        press(Key.DirectionDown, item(0))
        for (index in 1..3) press(Key.DirectionRight, item(index))
        for (index in listOf(8, 13, 17)) press(Key.DirectionDown, item(index))
        for (index in listOf(12, 7, 2)) press(Key.DirectionUp, item(index))
        press(Key.DirectionUp, selector)
        press(Key.DirectionDown, item(2))
        press(Key.DirectionDown, item(7))
        press(Key.Escape, selector)
        press(Key.DirectionDown, item(7))
    }

    @Test fun playlistsKeepTheColumn() = runComposeUiTest {
        setContent {
            NaviampRemoteFocusHost(760.dp, 260.dp) {
                TelevisionPlaylists(
                    NaviampPlaylistsScreenUi(playlists = List(18) {
                        SharedMediaItemUi("$it", "Playlist ${it.toString().padStart(2, '0')}", "2 tracks")
                    }),
                    NaviampColors.Dark,
                    NaviampPlaylistsActions({}, {}, testSmartPlaylistActions()),
                    NaviampMediaActions({}, {}),
                    remember { FocusRequester() },
                    returnFocusPlaylistId = "3",
                )
            }
        }
        waitForIdle()
        fun item(index: Int) = "television-grid-item:playlist:$index"
        onNodeWithTag(item(3)).assertIsFocused()
        for (index in listOf(8, 13, 17)) press(Key.DirectionDown, item(index))
        for (index in listOf(12, 7, 2)) press(Key.DirectionUp, item(index))
    }

    @Test fun mixedSearchResultsKeepTheColumn() = runComposeUiTest {
        fun items(kind: String) = List(4) { SharedMediaItemUi("$it", "$kind $it", "Artist") }
        setContent {
            NaviampRemoteFocusHost(760.dp, 200.dp) {
                TelevisionSearch(
                    NaviampSearchScreenUi(query = "a", results = SharedSearchResultsUi(
                        artists = items("Artist"),
                        albums = items("Album"),
                        tracks = List(4) { SharedTrackRowUi("$it", "Track $it", "Artist") },
                    )),
                    NaviampColors.Dark,
                    NaviampSearchActions({}, {}, {}),
                    NaviampMediaActions({}, {}),
                    entryFocusGeneration = 1,
                )
            }
        }
        waitForIdle()
        fun item(id: String) = "television-grid-item:$id"
        press(Key.DirectionDown, item("artist:0"))
        for (index in 1..3) press(Key.DirectionRight, item("artist:$index"))
        press(Key.DirectionDown, item("track:0"))
        press(Key.DirectionDown, item("track:3"))
        press(Key.DirectionUp, item("album:2"))
        press(Key.DirectionUp, item("artist:1"))
    }

    private fun ComposeUiTest.press(key: Key, expectedTag: String) {
        onNode(isFocused()).performKeyInput { pressKey(key) }
        waitForIdle()
        onNode(isFocused()).assert(hasTestTag(expectedTag))
    }
}
