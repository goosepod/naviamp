package app.naviamp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class NaviampTelevisionLibraryUiTest {
    @Test fun albumToolbarLeavesRoomForCoverAndTitleInTheTvContentViewport() = runComposeUiTest {
        val screen = mutableStateOf(screen().copy(selectedView = NaviampLibraryView.Albums))
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                Box(Modifier.size(805.dp, 300.dp)) {
                    LibraryFixture(screen, rememberNaviampTelevisionLibraryState())
                }
            }
        }
        onNodeWithText("Refresh").assertIsDisplayed()
        onNodeWithTag(viewTag(NaviampLibraryView.Albums)).performSemanticsAction(SemanticsActions.RequestFocus)
            .performKeyInput { pressKey(Key.DirectionDown) }
        onNodeWithTag(itemTag("album-0")).assertIsFocused()
        onNodeWithText("Album 0").assertIsDisplayed()
    }

    @Test fun viewSwitchingDetailReturnAndSongActionsPreserveFocus() = runDesktopComposeUiTest(1280, 720) {
        val screen = mutableStateOf(screen())
        val detailOpen = mutableStateOf(false)
        val selections = mutableListOf<NaviampMediaItemActionRequest>()
        val trackActions = mutableListOf<SharedTrackRowActionRequest>()
        setContent {
            val viewport = rememberNaviampTelevisionLibraryState()
            if (detailOpen.value) Text("Details") else LibraryFixture(screen, viewport,
                onMedia = { selections += it; detailOpen.value = true }, onTrack = trackActions::add)
        }
        onNodeWithTag(viewTag(NaviampLibraryView.Artists)).performSemanticsAction(SemanticsActions.RequestFocus)
            .performKeyInput { pressKey(Key.DirectionRight); pressKey(Key.Enter) }
        onNodeWithTag(viewTag(NaviampLibraryView.Albums)).assertIsSelected()
            .performKeyInput { pressKey(Key.DirectionDown) }
        onNodeWithTag(itemTag("album-0")).assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        onNodeWithTag(itemTag("album-1")).assertIsFocused().performSemanticsAction(SemanticsActions.RequestFocus)
            .performKeyInput { pressKey(Key.Enter) }
        runOnIdle {
            assertEquals("album-1", selections.single().item.id)
            screen.value = screen.value.copy(albums = screen.value.albums.withItems(
                listOf(SharedMediaItemUi("inserted", "Inserted", "Artist")) + screen.value.albums.items,
            ))
            detailOpen.value = false
        }
        onNodeWithTag(itemTag("album-1")).assertIsFocused().performKeyInput { pressKey(Key.Escape) }
        onNodeWithTag(viewTag(NaviampLibraryView.Albums)).assertIsFocused()
            .performKeyInput { pressKey(Key.DirectionRight); pressKey(Key.Enter) }
        onNodeWithTag(viewTag(NaviampLibraryView.Songs)).assertIsSelected().performKeyInput { pressKey(Key.DirectionDown) }
        onNodeWithTag(itemTag("song-0")).assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        runOnIdle { assertEquals(SharedTrackRowAction.Select, trackActions.last().action) }
        onNodeWithTag(itemTag("song-0")).performKeyInput { pressKey(Key.DirectionRight) }
        onNodeWithText("Track actions").assertIsDisplayed()
        onNodeWithText("Play After Current Group").performClick()
        onNodeWithTag(itemTag("song-0")).assertIsFocused()
        runOnIdle { assertEquals(SharedTrackRowAction.PlayNext, trackActions.last().action) }
        onNodeWithTag(itemTag("song-0")).performKeyInput { pressKey(Key.Escape) }
        onNodeWithTag(viewTag(NaviampLibraryView.Albums)).performClick()
        onNodeWithTag(itemTag("album-1")).assertIsFocused()
    }

    @Test fun pendingJumpsStayScopedToTheSelectedView() = runDesktopComposeUiTest(1280, 720) {
        val screen = mutableStateOf(screen().copy(selectedView = NaviampLibraryView.Songs))
        var requestedLetter: Char? = null
        var loads = 0
        setContent { LibraryFixture(screen, rememberNaviampTelevisionLibraryState(),
            onLoadMore = { loads++ }, onJump = { requestedLetter = it }) }
        onNodeWithTag(TelevisionLibraryLetterTagPrefix + 'A')
            .performSemanticsAction(SemanticsActions.RequestFocus)
        repeat(25) {
            onRoot().performKeyInput { pressKey(Key.DirectionDown) }
            waitForIdle()
        }
        onNodeWithTag(TelevisionLibraryLetterTagPrefix + 'Z').assertIsDisplayed().assertIsFocused()
            .performKeyInput { pressKey(Key.Enter) }
        runOnIdle {
            assertEquals('Z', requestedLetter)
            screen.value = screen.value.copy(songs = screen.value.songs.copy(pendingJump = 'Z'))
        }
        onNodeWithText("Loading Z…").assertIsDisplayed()
        onNodeWithTag(TelevisionLibraryLetterTagPrefix + 'Z').assertIsFocused()
        runOnIdle {
            screen.value = screen.value.copy(
                songs = screen.value.songs.copy(pendingJump = null,
                    tracks = screen.value.songs.tracks + SharedTrackRowUi("z", "Zebra", "Artist")),
                jumpRequest = NaviampLibraryJumpUi(NaviampLibraryView.Songs, 'Z', 1, 30),
            )
        }
        onNodeWithTag(itemTag("z")).assertIsFocused()
        runOnIdle { assertTrue(loads > 0) }
        onNodeWithTag(itemTag("z")).performKeyInput { pressKey(Key.Escape) }
        onNodeWithTag(viewTag(NaviampLibraryView.Albums)).performClick()
        runOnIdle { screen.value = screen.value.copy(jumpRequest = NaviampLibraryJumpUi(NaviampLibraryView.Songs, 'A', 2, 0)) }
        onNodeWithTag(viewTag(NaviampLibraryView.Albums)).assertIsFocused()
    }

    @Test fun appendingAlbumsKeepsTheCurrentFocusInsteadOfReplayingEntry() = runDesktopComposeUiTest(1280, 720) {
        val screen = mutableStateOf(screen().copy(selectedView = NaviampLibraryView.Albums))
        setContent { LibraryFixture(screen, rememberNaviampTelevisionLibraryState()) }
        onNodeWithTag(viewTag(NaviampLibraryView.Albums)).performSemanticsAction(SemanticsActions.RequestFocus)
            .performKeyInput { pressKey(Key.DirectionDown) }
        onNodeWithTag(itemTag("album-0")).assertIsFocused().performKeyInput { pressKey(Key.DirectionRight) }
        onNodeWithTag(itemTag("album-1")).assertIsFocused()
        runOnIdle {
            screen.value = screen.value.copy(albums = screen.value.albums.withItems(
                screen.value.albums.items + SharedMediaItemUi("next-page", "Next page", "Artist"),
            ))
        }
        onNodeWithTag(itemTag("album-1")).assertIsFocused()
            .performKeyInput { pressKey(Key.DirectionRight) }
        onNodeWithTag(itemTag("album-2")).assertIsFocused()
    }

    @Test fun refreshResetsAlbumGridAndSongListAndClearsOldFocus() = runDesktopComposeUiTest(1280, 720) {
        val screen = mutableStateOf(screen().copy(selectedView = NaviampLibraryView.Albums))
        lateinit var viewport: NaviampTelevisionLibraryState
        setContent {
            viewport = rememberNaviampTelevisionLibraryState()
            LibraryFixture(screen, viewport)
        }
        runOnIdle { viewport.grid(NaviampLibraryView.Albums).requestScrollToItem(20, 12) }
        waitForIdle()
        runOnIdle {
            viewport.record(NaviampLibraryView.Albums, "album-20", 20)
            screen.value = screen.value.copy(albums = screen.value.albums.withItems(
                listOf(SharedMediaItemUi("new", "New Album", "Artist")) + screen.value.albums.items,
            ).copy(refreshGeneration = 1L))
        }
        waitForIdle()
        onNodeWithTag(itemTag("new")).assertIsDisplayed()
        onNodeWithTag(viewTag(NaviampLibraryView.Albums)).assertIsFocused()
        runOnIdle {
            assertEquals(0, viewport.grid(NaviampLibraryView.Albums).firstVisibleItemIndex)
            assertEquals(0, viewport.grid(NaviampLibraryView.Albums).firstVisibleItemScrollOffset)
            assertEquals(null, viewport.focusedId(NaviampLibraryView.Albums))
            screen.value = screen.value.copy(selectedView = NaviampLibraryView.Songs)
        }
        waitForIdle()
        runOnIdle { viewport.lists.listState(NaviampLibraryView.Songs).requestScrollToItem(20, 12) }
        waitForIdle()
        runOnIdle { screen.value = screen.value.copy(songs = screen.value.songs.copy(refreshGeneration = 2L)) }
        waitForIdle()
        onNodeWithTag(itemTag("song-0")).assertIsDisplayed()
        runOnIdle {
            assertEquals(0, viewport.lists.listState(NaviampLibraryView.Songs).firstVisibleItemIndex)
            assertEquals(0, viewport.lists.listState(NaviampLibraryView.Songs).firstVisibleItemScrollOffset)
        }
    }

    @Test fun addedItemsIndicatorIsReachableFromRefreshAndFocusesTheFirstNewAlbum() = runDesktopComposeUiTest(1280, 720) {
        val screen = mutableStateOf(screen().copy(selectedView = NaviampLibraryView.Albums))
        setContent { LibraryFixture(screen, rememberNaviampTelevisionLibraryState()) }
        val firstTile = onNodeWithTag(itemTag("album-0")).getBoundsInRoot()
        runOnIdle {
            screen.value = screen.value.copy(albums = screen.value.albums.copy(
                addedItemsGeneration = 1L, addedItems = NaviampLibraryAddedItems(listOf("album-24", "album-27"), 24)))
        }
        waitForIdle()
        // The button joins the control row, so the grid does not move.
        assertEquals(firstTile, onNodeWithTag(itemTag("album-0")).getBoundsInRoot())
        onNodeWithTag(LibraryNewItemsIndicatorTestTag).assertTextEquals("2 new albums")
            .assert(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.LiveRegion))
        onNodeWithText("Refresh").performSemanticsAction(SemanticsActions.RequestFocus)
            .performKeyInput { pressKey(Key.DirectionRight) }
        onNodeWithTag(LibraryNewItemsIndicatorTestTag).assertIsFocused()
            .performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        onNodeWithTag(itemTag("album-24")).assertIsFocused().assertIsDisplayed()
        onNodeWithTag(LibraryNewItemsIndicatorTestTag).assertDoesNotExist()
    }

    @Test fun libraryAt720p() = checkSize(1280, 720)
    @Test fun libraryAt1080p() = checkSize(1920, 1080)
    @Test fun libraryAtNative4k() = checkSize(3840, 2160)
    @Test fun libraryAt4kDoubleDensity() = checkSize(3840, 2160, 2f)

    private fun checkSize(width: Int, height: Int, density: Float = 1f) = runDesktopComposeUiTest(width, height) {
        val screen = mutableStateOf(screen().copy(selectedView = NaviampLibraryView.Albums))
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(density)) {
                Box(Modifier.fillMaxSize().background(NaviampColors.Dark.background)) {
                    LibraryFixture(screen, rememberNaviampTelevisionLibraryState())
                }
            }
        }
        onNodeWithTag(viewTag(NaviampLibraryView.Albums)).performSemanticsAction(SemanticsActions.RequestFocus)
            .performKeyInput { pressKey(Key.DirectionDown) }
        onNodeWithTag(itemTag("album-0")).assertIsFocused().assertIsDisplayed()
        NaviampLibraryView.entries.forEach { onNodeWithTag(viewTag(it)).assertIsDisplayed() }
        onNodeWithTag(TelevisionLibraryShortcutRailTestTag).assertIsDisplayed()
        onNodeWithTag(TelevisionLibraryLetterTagPrefix + 'A').assertIsDisplayed()
        val pixels = onRoot().captureToImage().toPixelMap()
        val snapshot = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until height) for (x in 0 until width) snapshot.setRGB(x, y, pixels[x, y].toArgb())
        val output = File("build/reports/television-library/library-${width}x$height-${density}x.png")
        output.parentFile.mkdirs()
        ImageIO.write(snapshot, "png", output)
    }

    @Composable
    private fun LibraryFixture(
        screen: MutableState<NaviampLibraryScreenUi>,
        viewport: NaviampTelevisionLibraryState,
        onMedia: (NaviampMediaItemActionRequest) -> Unit = {},
        onTrack: (SharedTrackRowActionRequest) -> Unit = {},
        onLoadMore: () -> Unit = {},
        onJump: (Char) -> Unit = {},
    ) {
        val colors = NaviampColors.Dark
        MaterialTheme(colorScheme = darkColorScheme(background = colors.background, surface = colors.controlSurface,
            primary = colors.accent, onPrimary = colors.onAccent, onBackground = colors.primaryText, onSurface = colors.primaryText),
            typography = rememberNaviampTypography()) {
        TelevisionLibrary(screen.value, NaviampColors.Dark, NaviampLibraryActions(
            onViewChanged = { screen.value = screen.value.copy(selectedView = it) },
            onQueryChanged = { query ->
                val value = screen.value
                screen.value = when (value.selectedView) {
                    NaviampLibraryView.Artists -> value.copy(artists = value.artists.copy(query = query))
                    NaviampLibraryView.Albums -> value.copy(albums = value.albums.copy(query = query))
                    NaviampLibraryView.Songs -> value.copy(songs = value.songs.copy(query = query))
                }
            }, onRefresh = {}, onLoadMore = onLoadMore, onJumpToLetter = onJump, onTrackAction = onTrack,
            onAddedItemsDismissed = { view, generation ->
                val albums = screen.value.albums
                if (view == NaviampLibraryView.Albums && albums.addedItemsGeneration == generation) {
                    screen.value = screen.value.copy(albums = albums.copy(addedItems = null))
                }
            },
            onAddedItemsSeen = { view, ids ->
                val albums = screen.value.albums
                val left = albums.addedItems?.ids.orEmpty() - ids
                if (view == NaviampLibraryView.Albums) screen.value = screen.value.copy(albums = albums.copy(
                    addedItems = left.firstOrNull()?.let { NaviampLibraryAddedItems(left, it.removePrefix("album-").toInt()) }))
            },
        ), NaviampMediaActions({}, onMedia), viewport, FocusRequester())
        }
    }

    private fun screen() = NaviampLibraryScreenUi(
        artists = NaviampLibraryCatalogUi(items = List(30) { SharedMediaItemUi("artist-$it", "Artist $it", "Artist") }),
        albums = NaviampLibraryCatalogUi(items = List(30) { SharedMediaItemUi("album-$it", "Album $it", "Artist") }),
        songs = NaviampLibraryCatalogUi(tracks = List(30) { SharedTrackRowUi("song-$it", "Song $it", "Artist") }),
    )
    private fun viewTag(view: NaviampLibraryView) = TelevisionLibraryViewTagPrefix + view.name
    private fun itemTag(id: String) = TelevisionLibraryItemTagPrefix + id
}
