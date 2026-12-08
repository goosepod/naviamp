package app.naviamp.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import app.naviamp.domain.playback.PlaybackProgress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.max
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every control keeps a 48dp touch area that no neighbouring control's touch area overlaps. */
@OptIn(ExperimentalTestApi::class)
class NaviampTouchTargetsTest {
    private val track = NowPlayingUi(
        id = "track", title = "Always", subtitle = "Band", stateLabel = "Paused",
        positionSeconds = 6.0, durationSeconds = 174.0, isPaused = true, canPlayPause = true,
        hasPrevious = true, hasNext = true, canFavorite = true, canRate = true, userRating = 3,
        canStartRadio = true,
    )
    private val actions = NaviampNowPlayingActions({}, {}, {}, {}, {}, {}, {})

    private fun ComposeUiTest.overlappingTargets(): List<String> {
        val minimum = density.run { NaviampMinimumTouchTarget.toPx() }
        // Inline text links (artist, album) are exempt, as are controls that are not on screen.
        val controls = onAllNodes(hasClickAction(), useUnmergedTree = true).fetchSemanticsNodes().filter { node ->
            node.boundsInRoot.width > 0f && node.boundsInRoot.height > 0f && node.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty() &&
                node.children.none { !it.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty() && it.config.getOrNull(SemanticsProperties.Role) == null && it.children.isEmpty() && node.children.size == 1 }
        }
        fun SemanticsNode.ownLabel() = config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
            ?: config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
        fun SemanticsNode.label(): String = (ownLabel() ?: children.firstNotNullOfOrNull { it.ownLabel() } ?: "unlabelled") + " " + boundsInRoot.toString().substringAfter("Rect.fromLTRB")
        val compactWidth = density.run { NaviampCompactTouchTargetWidth.toPx() }
        fun SemanticsNode.isRating() = (ownLabel() ?: children.firstNotNullOfOrNull { it.ownLabel() }).orEmpty().let { it.endsWith("star rating") || it == "Favorite" || it == "Remove favorite" }
        fun SemanticsNode.touchArea(): Rect {
            val bounds = boundsInRoot
            val halfWidth = max(bounds.width, if (isRating()) compactWidth else minimum) / 2
            val halfHeight = max(bounds.height, minimum) / 2
            return Rect(bounds.center.x - halfWidth, bounds.center.y - halfHeight, bounds.center.x + halfWidth, bounds.center.y + halfHeight)
        }
        fun SemanticsNode.contains(other: SemanticsNode): Boolean =
            generateSequence(other.parent) { it.parent }.any { it.id == id }
        val tolerance = 0.5f
        return controls.flatMapIndexed { index, first ->
            controls.drop(index + 1).mapNotNull { second ->
                if (first.contains(second) || second.contains(first)) return@mapNotNull null
                val overlap = first.touchArea().intersect(second.touchArea())
                if (overlap.width > tolerance && overlap.height > tolerance) "${first.label()} / ${second.label()}" else null
            }
        }
    }

    @Test fun theStarsAndHeartAreCompactButFullHeightTouchTargets() = runDesktopComposeUiTest(width = 412, height = 818) {
        setContent { NaviampNowPlayingPanel(track, MutableStateFlow(PlaybackProgress(6.0, 174.0)), NaviampColors.Dark, actions) }
        val minimum = density.run { NaviampMinimumTouchTarget.toPx() }
        (1..5).forEach { value ->
            val star = onNodeWithContentDescription("$value star rating", useUnmergedTree = true).fetchSemanticsNode()
            val button = generateSequence(star) { it.parent }.first { it.config.contains(androidx.compose.ui.semantics.SemanticsActions.OnClick) }
            assertTrue(button.boundsInRoot.width >= density.run { NaviampCompactTouchTargetWidth.toPx() } - 0.5f && button.boundsInRoot.height >= minimum - 0.5f, "Star $value is ${button.boundsInRoot.size}")
        }
    }

    @Test fun thePlayerControlsDoNotOverlap() = runDesktopComposeUiTest(width = 412, height = 818) {
        setContent { NaviampNowPlayingPanel(track, MutableStateFlow(PlaybackProgress(6.0, 174.0)), NaviampColors.Dark, actions) }
        assertEquals(emptyList(), overlappingTargets())
    }

    @Test fun theMiniPlayerControlsDoNotOverlap() = runDesktopComposeUiTest(width = 412, height = 200) {
        setContent { Column { NaviampMiniNowPlaying(track, NaviampColors.Dark, {}, actions) } }
        assertEquals(emptyList(), overlappingTargets())
    }

    @Test fun theTouchTargetGapCompletesASmallButtonToTheMinimum() {
        assertEquals(NaviampMinimumTouchTarget, 28.dp + naviampTouchTargetGap(28.dp))
        assertEquals(0.dp, naviampTouchTargetGap(56.dp))
    }

    private val Int.dp get() = androidx.compose.ui.unit.Dp(this.toFloat())
}
