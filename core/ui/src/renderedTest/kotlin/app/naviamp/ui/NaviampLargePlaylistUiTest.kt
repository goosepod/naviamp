package app.naviamp.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A playlist of several thousand tracks must cost what its visible rows cost. Building every row
 * exhausted Android's heap near 4,000 tracks (goosepod/naviamp#843).
 */
@OptIn(ExperimentalTestApi::class)
class NaviampLargePlaylistUiTest {
    @Test
    fun smartPlaylistBuildsOnlyTheRowsNearTheViewport() = runComposeUiTest {
        val scroll = ScrollState(0)
        setContent { Scrolling(scroll) { SmartPlaylistTrackList(NaviampColors(), LargePlaylist, {}) } }

        assertBuildsOnlyRowsNearTheViewport(scroll)
    }

    @Test
    fun offlinePlaylistBuildsOnlyTheRowsNearTheViewport() = runComposeUiTest {
        val scroll = ScrollState(0)
        setContent {
            Scrolling(scroll) {
                OfflinePlaylistTrackList(NaviampColors(), LargePlaylist, {}, {}, PlaylistTrackCapabilities())
            }
        }

        assertBuildsOnlyRowsNearTheViewport(scroll)
    }

    @Test
    fun editablePlaylistBuildsOnlyTheRowsNearTheViewport() = runComposeUiTest {
        val scroll = ScrollState(0)
        setContent {
            Scrolling(scroll) {
                StandardPlaylistManagementList(NaviampColors(), LargePlaylist, {}, {}, scrollState = scroll)
            }
        }

        assertBuildsOnlyRowsNearTheViewport(scroll)
    }

    @Test
    fun aRowReachedByScrollingStillSelectsItsOwnTrack() = runComposeUiTest {
        val scroll = ScrollState(0)
        var selected: String? = null
        setContent {
            Scrolling(scroll) { SmartPlaylistTrackList(NaviampColors(), LargePlaylist, { selected = it.id }) }
        }
        waitForIdle()
        runBlocking { scroll.scrollTo(scroll.maxValue / 2) }
        waitForIdle()

        val built = onAllNodesWithText("Artist", substring = true).fetchSemanticsNodes()
        val index = built[built.size / 2].config[SemanticsProperties.Text]
            .first { it.text.startsWith("Artist ") }.text.removePrefix("Artist ")
        onNodeWithText("Track $index").performClick()

        assertEquals("track-$index", selected)
    }

    @Test
    fun aPinnedRowStaysBuiltFarFromTheViewport() = runComposeUiTest {
        setContent {
            Scrolling(ScrollState(0)) {
                NaviampWindowedRows(count = 5_000, rowPitchPx = 40, key = { it }, pinnedIndex = 4_000) { index ->
                    androidx.compose.material3.Text("Row $index")
                }
            }
        }
        waitForIdle()

        onNodeWithText("Row 4000").assertExists()
        onNodeWithText("Row 3999").assertDoesNotExist()
        onNodeWithText("Row 0").assertIsDisplayed()
    }

    @Test
    fun theWholeListLengthIsReportedToAccessibilityServices() = runComposeUiTest {
        setContent { Scrolling(ScrollState(0)) { SmartPlaylistTrackList(NaviampColors(), LargePlaylist, {}) } }
        waitForIdle()

        val lists = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.CollectionInfo)).fetchSemanticsNodes()

        assertEquals(listOf(LargePlaylist.size), lists.map { it.config[SemanticsProperties.CollectionInfo].rowCount })
    }

    private fun ComposeUiTest.assertBuildsOnlyRowsNearTheViewport(scroll: ScrollState) {
        waitForIdle()
        onNodeWithText("Track 0").assertIsDisplayed()
        assertTrue(builtRows() < MaximumBuiltRows, "built ${builtRows()} of ${LargePlaylist.size} rows at the top")

        runBlocking { scroll.scrollTo(scroll.maxValue) }
        waitForIdle()

        onNodeWithText("Track ${LargePlaylist.lastIndex}").assertIsDisplayed()
        assertTrue(builtRows() < MaximumBuiltRows, "built ${builtRows()} of ${LargePlaylist.size} rows at the end")
    }

    private fun ComposeUiTest.builtRows(): Int =
        onAllNodesWithText("Artist", substring = true).fetchSemanticsNodes().size

    @Composable
    private fun Scrolling(scroll: ScrollState, content: @Composable () -> Unit) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) { content() }
    }

    private companion object {
        const val MaximumBuiltRows = 120
        val LargePlaylist = List(5_000) { SharedTrackRowUi("track-$it", "Track $it", "Artist $it", meta = "3:45") }
    }
}
