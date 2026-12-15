package app.naviamp.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.LayoutDirection
import app.naviamp.domain.playback.PlaybackProgress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Right-to-left languages mirror the app, but not the playback timeline or the order names read in. */
@OptIn(ExperimentalTestApi::class)
class NaviampPlaybackDirectionTest {
    private fun ComposeUiTest.left(description: String) =
        onNodeWithContentDescription(description, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.left

    private fun ComposeUiTest.leftOfText(text: String) =
        onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().first().boundsInRoot.left

    @Test fun creditsFollowTheScriptOfTheFirstName() {
        assertEquals(LayoutDirection.Ltr, naviampCreditsDirection(listOf("KREAM", "RANI"), LayoutDirection.Rtl))
        assertEquals(LayoutDirection.Rtl, naviampCreditsDirection(listOf("عمرو دياب", "Nancy"), LayoutDirection.Ltr))
        assertEquals(LayoutDirection.Rtl, naviampCreditsDirection(listOf("שלמה ארצי", "Ofra"), LayoutDirection.Ltr))
        assertEquals(LayoutDirection.Ltr, naviampCreditsDirection(listOf("2Pac", "عمرو"), LayoutDirection.Rtl))
        assertEquals(LayoutDirection.Rtl, naviampCreditsDirection(listOf("112", "!!!"), LayoutDirection.Rtl))
        assertEquals(LayoutDirection.Ltr, naviampCreditsDirection(emptyList(), LayoutDirection.Ltr))
    }

    @Test fun mediaTextIsIsolatedOnlyInRightToLeftInterfaces() {
        assertEquals("⁨9 Days⁩", naviampMediaText("9 Days", LayoutDirection.Rtl))
        assertEquals("9 Days", naviampMediaText("9 Days", LayoutDirection.Ltr))
        assertEquals("", naviampMediaText("", LayoutDirection.Rtl))
    }

    @Test fun listsAndGridsKeepTheReadingOrderOfLatinTitles() = runDesktopComposeUiTest(width = 412, height = 600) {
        val item = SharedMediaItemUi("album", "9 Days", "Band!")
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                Column {
                    SharedMediaRow(item, NaviampColors.Dark, mediaKind = SharedMediaItemKind.Album)
                    SharedMediaGridTile(item, SharedMediaItemKind.Album, NaviampColors.Dark, onClick = {})
                }
            }
        }
        assertEquals(2, onAllNodesWithText("⁨9 Days⁩", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(2, onAllNodesWithText("⁨Band!⁩", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test fun theRightToLeftPlayerKeepsItsTimelineAndLatinCreditsLeftToRight() =
        runDesktopComposeUiTest(width = 412, height = 818) {
            setContent {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    NaviampNowPlayingPanel(
                        NowPlayingUi(id = "track", title = "Go Somewhere", subtitle = "KREAM  •  RANI",
                            artistCredits = listOf(SharedArtistCreditUi("k", "KREAM"), SharedArtistCreditUi("r", "RANI")),
                            stateLabel = "Paused", positionSeconds = 6.0, durationSeconds = 174.0, isPaused = true,
                            canPlayPause = true, hasPrevious = true, hasNext = true),
                        MutableStateFlow(PlaybackProgress(6.0, 174.0)), NaviampColors.Dark,
                        NaviampNowPlayingActions({}, {}, {}, {}, {}, {}, {}),
                    )
                }
            }
            assertTrue(left("Previous") < left("Play") && left("Play") < left("Next"), "Previous, play, next run left to right")
            assertTrue(leftOfText("0:06") < leftOfText("2:54"), "Elapsed time sits at the waveform's start")
            assertTrue(leftOfText("KREAM") < leftOfText("RANI"), "Latin credits keep their reading order")
        }

    @Test fun theRightToLeftMiniPlayerKeepsPreviousBeforeNext() = runComposeUiTest {
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                Column {
                    NaviampMiniNowPlaying(
                        NowPlayingUi(id = "song", title = "Song", subtitle = "Band", stateLabel = "Paused",
                            canPlayPause = true, hasPrevious = true, hasNext = true),
                        NaviampColors.Dark, {}, NaviampNowPlayingActions({}, {}, {}, {}, {}, {}, {}),
                    )
                }
            }
        }
        assertTrue(left("Previous") < left("Play") && left("Play") < left("Next"))
        assertTrue(leftOfText("⁨Song⁩") > left("Next"), "The rest of the mini player stays mirrored")
    }
}
