package app.naviamp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import app.naviamp.domain.settings.LyricsSourcePreference
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.domain.settings.normalizedLyricsSearchOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** Gestures and compact controls also have a form that accessibility services can operate and read. */
@OptIn(ExperimentalTestApi::class)
class NaviampAccessibilityActionsTest {
    @Test fun eachSwipeIsAlsoACustomActionOnTheRow() = runComposeUiTest {
        val triggered = mutableListOf<String>()
        setContent {
            SwipeActionContainer(
                swipeRight = swipeVisual("Play next") { triggered += "right" },
                swipeLeft = swipeVisual("Remove from queue") { triggered += "left" },
            ) { modifier -> Box(modifier.testTag("row").size(300.dp, 48.dp)) }
        }
        val actions = onNodeWithTag("row").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Play next", "Remove from queue"), actions.map { it.label })
        actions.forEach { it.action() }
        runOnIdle { assertEquals(listOf("right", "left"), triggered) }
    }

    @Test fun aRowWithoutSwipesHasNoCustomActions() = runComposeUiTest {
        setContent { SwipeActionContainer { modifier -> Box(modifier.testTag("row").size(300.dp, 48.dp)) } }
        assertNull(onNodeWithTag("row").fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions))
    }

    @Test fun theStarsAreAlsoOneAdjustableRating() = runComposeUiTest {
        val rating = mutableStateOf<Int?>(3)
        val requested = mutableListOf<Int?>()
        setContent {
            RatingRow(
                favoriteActive = false, canFavorite = true, rating = rating.value, canRate = true,
                colors = NaviampColors.Dark, onToggleFavorite = {},
                onRatingSelected = { requested += it; rating.value = it },
            )
        }
        val stars = onNodeWithTag(NaviampRatingTestTag)
        stars.assertContentDescriptionEquals("Rating")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "3 stars"))
            .assertRangeInfoEquals(ProgressBarRangeInfo(3f, 0f..5f, steps = 4))
        stars.performSemanticsAction(SemanticsActions.SetProgress) { it(4f) }
        runOnIdle { assertEquals(listOf<Int?>(4), requested) }
        stars.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "4 stars"))
        // Out-of-range values are held to the scale, and zero clears the rating.
        stars.performSemanticsAction(SemanticsActions.SetProgress) { it(-2f) }
        runOnIdle { assertEquals(listOf(4, null), requested) }
        stars.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Unrated"))
        stars.performSemanticsAction(SemanticsActions.SetProgress) { it(1f) }
        stars.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "1 star"))
        // The individual stars remain separate buttons.
        onNodeWithContentDescription("5 star rating", useUnmergedTree = true).assertExists()
    }

    @Test fun anUnratableTrackHasNoAdjustableRating() = runComposeUiTest {
        setContent {
            RatingRow(false, true, null, canRate = false, colors = NaviampColors.Dark, onToggleFavorite = {}, onRatingSelected = {})
        }
        onNodeWithTag(NaviampRatingTestTag).assertDoesNotExist()
    }

    @Test fun theBottomNavigationReportsTheSelectedPage() = runComposeUiTest {
        setContent {
            SharedBottomNavigationBar(NaviampColors.Dark, SharedRoute.Library, supportsDownloads = true, onRouteSelected = {})
        }
        onNodeWithContentDescription("Library", useUnmergedTree = true).parentClickable().assertIsSelected()
        onNodeWithContentDescription("Home", useUnmergedTree = true).parentClickable().assertIsNotSelected()
    }

    @Test fun shuffleAndRepeatReportWhetherTheyAreOn() = runComposeUiTest {
        setContent {
            SharedTransportControls(
                NaviampColors.Dark, isPlaying = false, onPause = {}, onResume = {}, onStop = {},
                shuffleEnabled = true, repeatEnabled = false, onShuffle = {}, onRepeat = {},
            )
        }
        onNodeWithContentDescription("Shuffle", useUnmergedTree = true).parentClickable().assertIsSelected()
        onNodeWithContentDescription("Repeat", useUnmergedTree = true).parentClickable().assertIsNotSelected()
        // Plain buttons have no on/off state to report.
        val play = onNodeWithContentDescription("Play", useUnmergedTree = true).parentClickable().fetchSemanticsNode()
        assertFalse(SemanticsProperties.Selected in play.config)
        assertEquals(Role.Button, play.config.getOrNull(SemanticsProperties.Role))
    }

    @Test fun lyricsSourcesCanBeReorderedWithoutDragging() = runComposeUiTest {
        val order = mutableStateOf(listOf(LyricsSourcePreference.Provider, LyricsSourcePreference.Embedded, LyricsSourcePreference.Online))
        setContent { LyricsSearchOrderSettings(NaviampColors.Dark, order.value) { order.value = it } }
        val rows = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)).fetchSemanticsNodes()
        assertEquals(3, rows.size)
        assertEquals(listOf("Move down"), rows.first().config[SemanticsActions.CustomActions].map { it.label })
        assertEquals(listOf("Move up", "Move down"), rows[1].config[SemanticsActions.CustomActions].map { it.label })
        assertEquals(listOf("Move up"), rows.last().config[SemanticsActions.CustomActions].map { it.label })
        rows.last().config[SemanticsActions.CustomActions].single().action()
        runOnIdle {
            assertEquals(listOf(LyricsSourcePreference.Provider, LyricsSourcePreference.Online, LyricsSourcePreference.Embedded), order.value)
        }
    }

    @Test fun lyricsSourcesStillReorderWithoutDraggingFromTheSettingsPage() = runDesktopComposeUiTest(420, 1600) {
        val playback = mutableStateOf(PlaybackSettings())
        setContent { SettingsUnderTest(NaviampSettingsCategory.NowPlayingLyrics, playback = playback) }
        onNodeWithTag(NaviampSettingIds.LyricsSearchOrder.value).performScrollTo().performClick()
        waitForIdle()
        val rows = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)).fetchSemanticsNodes()
        assertEquals(3, rows.size)
        runOnIdle { rows.last().config[SemanticsActions.CustomActions].single().action() }
        runOnIdle {
            assertEquals(
                listOf(LyricsSourcePreference.Provider, LyricsSourcePreference.Online, LyricsSourcePreference.Embedded),
                playback.value.lyricsSearchOrder.normalizedLyricsSearchOrder().take(3),
            )
        }
    }

    private fun SemanticsNodeInteraction.parentClickable(): SemanticsNodeInteraction {
        val node = fetchSemanticsNode()
        val clickable = generateSequence(node) { it.parent }.first { SemanticsActions.OnClick in it.config }
        return if (clickable.id == node.id) this else onParent()
    }

    private fun swipeVisual(label: String, onTriggered: () -> Unit) = TrackSwipeActionVisual(
        label = NaviampLabel.Resolved(label),
        icon = NaviampIcons.Queue,
        background = Color.Green,
        onTriggered = onTriggered,
    )
}
