package app.naviamp.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.naviamp.ui.generated.resources.Res
import app.naviamp.ui.generated.resources.offline_playlist_track_unavailable
import org.jetbrains.compose.resources.getString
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
    fun anUnavailableOfflineRowFitsItsWrappedStatusAtLargeTextSizes() = runComposeUiTest {
        val unavailable = LargePlaylist.map { it.copy(unavailableOffline = true) }
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 3f)) {
                Box(Modifier.width(200.dp)) {
                    Scrolling(ScrollState(0)) {
                        OfflinePlaylistTrackList(NaviampColors(), unavailable, {}, {}, PlaylistTrackCapabilities())
                    }
                }
            }
        }
        waitForIdle()

        val label = runBlocking { getString(Res.string.offline_playlist_track_unavailable) }
        val statuses = onAllNodesWithText(label, useUnmergedTree = true).fetchSemanticsNodes()
        assertTrue(statuses.isNotEmpty(), "no unavailable status was built")
        statuses.forEach { status ->
            val layouts = mutableListOf<TextLayoutResult>()
            status.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
            assertTrue(layouts.single().lineCount > 1, "the status did not wrap, so this test proves nothing")
            assertTrue(!layouts.single().didOverflowHeight, "the wrapped status overflows its row")
        }
        assertTrue(statuses.size < MaximumBuiltRows, "built ${statuses.size} rows")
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
    fun aListTallerThanALayoutMayBeStillReachesItsLastRow() = runComposeUiTest {
        // 60,000 rows of 300 px are 18,000,000 px; a layout may be at most 16,777,215 px tall.
        val scroll = ScrollState(0)
        var selected: Int? = null
        setContent {
            Scrolling(scroll) {
                NaviampWindowedRows(count = 60_000, rowPitchPx = 300, key = { it }) { index ->
                    androidx.compose.material3.Text(
                        "Row $index",
                        Modifier.clickable { selected = index },
                    )
                }
            }
        }
        waitForIdle()
        onNodeWithText("Row 0").assertIsDisplayed()

        runBlocking { scroll.scrollTo(scroll.maxValue / 2) }
        waitForIdle()
        val middle = onAllNodesWithText("Row ", substring = true).fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.Text].first().text.removePrefix("Row ").toInt() }
        assertTrue(middle.size < MaximumBuiltRows, "built ${middle.size} rows")
        assertTrue(middle.all { it in 25_000..35_000 }, "the middle of the scroll range shows rows $middle")

        runBlocking { scroll.scrollTo(scroll.maxValue) }
        waitForIdle()
        onNodeWithText("Row 59999").assertIsDisplayed().performClick()
        assertEquals(59_999, selected)
        onNodeWithText("Row 0").assertDoesNotExist()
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
