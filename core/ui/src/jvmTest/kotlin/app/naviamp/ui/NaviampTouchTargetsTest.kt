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
        fun SemanticsNode.label(): String = (generateSequence(listOf(this)) { nodes -> nodes.flatMap { it.children }.takeIf { it.isNotEmpty() } }
            .flatten().firstNotNullOfOrNull { it.ownLabel() } ?: "unlabelled") + " " + boundsInRoot.toString().substringAfter("Rect.fromLTRB")
        val compactWidth = density.run { NaviampCompactTouchTargetWidth.toPx() }
        val bottomActionWidth = density.run { NaviampNowPlayingBottomActionSpacing.toPx() }
        fun SemanticsNode.firstLabel(): String? = ownLabel() ?: children.firstNotNullOfOrNull { it.firstLabel() }
        fun SemanticsNode.anyLabel() = firstLabel().orEmpty()
        fun SemanticsNode.isRating() = anyLabel().let { it.endsWith("star rating") || it == "Favorite" || it == "Remove favorite" }
        fun SemanticsNode.touchArea(): Rect {
            val bounds = boundsInRoot
            val width = when {
                isRating() -> compactWidth
                anyLabel() in compactBottomActions -> bottomActionWidth
                else -> minimum
            }
            val halfWidth = max(bounds.width, width) / 2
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

    /**
     * The artist and album lines are drawn one text line tall. Compose answers a touch anywhere in
     * the 48dp minimum area around them, and a touch between the two goes to the nearer line, so
     * neither needs a larger drawn size.
     */
    @Test fun theArtistAndAlbumLinesAnswerTouchesAcrossTheMinimumHeight() = runDesktopComposeUiTest(width = 412, height = 818) {
        val taps = mutableListOf<String>()
        val recording = NaviampNowPlayingActions({}, { taps += it.action.name }, { taps += it.action.name }, {}, {}, {}, {})
        setContent {
            NaviampNowPlayingPanel(track.copy(albumTitle = "Record"), MutableStateFlow(PlaybackProgress(6.0, 174.0)),
                NaviampColors.Dark, recording)
        }
        val minimum = density.run { NaviampMinimumTouchTarget.toPx() }
        fun link(text: String) = generateSequence(onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()) { it.parent }
            .first { androidx.compose.ui.semantics.SemanticsActions.OnClick in it.config }.boundsInRoot
        val artist = link("Band")
        val album = link("Record")
        assertTrue(artist.height < minimum && album.height < minimum, "The lines stay one text line tall: $artist / $album")
        fun tap(y: Float): List<String> {
            taps.clear()
            onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(artist.center.x, y)) }
            waitForIdle()
            return taps.toList()
        }
        val reach = (minimum - artist.height) / 2f - 1f
        assertEquals(listOf("GoToArtist"), tap(artist.top - reach), "Just inside the artist line's 48dp area")
        assertEquals(listOf("GoToAlbum"), tap(album.bottom + (minimum - album.height) / 2f - 1f), "Just inside the album line's 48dp area")
        assertEquals(listOf("GoToArtist"), tap(artist.bottom - 1f))
        assertEquals(listOf("GoToAlbum"), tap(album.top + 1f))
    }

    /**
     * A row with several artist credits draws them as links under the title. A touch on the title
     * plays the track; it must not reach a credit through that credit's enlarged touch area.
     */
    @Test fun theTitleAboveSeveralArtistCreditsSelectsTheTrack() = runDesktopComposeUiTest(width = 412, height = 200) {
        val taps = mutableListOf<String>()
        val row = SharedTrackRowUi(
            id = "row", title = "Duet", subtitle = "Ann, Bo",
            artistCredits = listOf(SharedArtistCreditUi("a", "Ann"), SharedArtistCreditUi("b", "Bo")),
        )
        setContent {
            Column {
                TrackRow(row, NaviampColors.Dark, onTrackAction = { taps += "${it.action.name}:${it.artistName.orEmpty()}" },
                    canSelect = true, canStartRadio = false, canAddToQueue = false, canDownload = false, canAddToPlaylist = false)
            }
        }
        val title = onNodeWithText("Duet", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val credit = onNodeWithText("Ann", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        fun tap(x: Float, y: Float): List<String> {
            taps.clear()
            onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(x, y)) }
            waitForIdle()
            return taps.toList()
        }
        assertEquals(listOf("Select:"), tap(credit.center.x, title.bottom - 1f), "Bottom edge of the title")
        assertEquals(listOf("Select:"), tap(credit.center.x, title.center.y), "Middle of the title")
        assertEquals(listOf("GoToArtist:Ann"), tap(credit.center.x, credit.center.y), "On the credit")
    }

    /** With reduce motion the credits stop scrolling by themselves, so they scroll by hand instead. */
    @Test fun theLastArtistCreditStaysReachableWithReduceMotion() = runDesktopComposeUiTest(width = 320, height = 818) {
        val artists = mutableListOf<String>()
        val credits = listOf("Orchestra of the Very Long Name", "Choir of Another Long Name", "Final Soloist")
        val recording = NaviampNowPlayingActions({}, {}, { artists += it.artistName.orEmpty() }, {}, {}, {}, {})
        setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalNaviampReducedMotion provides true) {
                NaviampNowPlayingPanel(
                    track.copy(artistCredits = credits.map { SharedArtistCreditUi(it, it) }),
                    MutableStateFlow(PlaybackProgress(6.0, 174.0)), NaviampColors.Dark, recording,
                    displaySettings = app.naviamp.domain.settings.NowPlayingDisplaySettings(scrollArtistName = true),
                )
            }
        }
        onNodeWithText("Final Soloist", useUnmergedTree = true).performScrollTo().performClick()
        assertEquals(listOf("Final Soloist"), artists)
    }

    @Test fun thePlayerControlsDoNotOverlap() = runDesktopComposeUiTest(width = 412, height = 818) {
        setContent { NaviampNowPlayingPanel(track, MutableStateFlow(PlaybackProgress(6.0, 174.0)), NaviampColors.Dark, actions) }
        assertEquals(emptyList(), overlappingTargets())
    }

    @Test fun theMiniPlayerControlsDoNotOverlap() = runDesktopComposeUiTest(width = 412, height = 200) {
        setContent { Column { NaviampMiniNowPlaying(track, NaviampColors.Dark, {}, actions) } }
        assertEquals(emptyList(), overlappingTargets())
    }

    private val busiestTrack = track.copy(castAvailable = true, lyricsAvailable = true)

    /** The bottom actions sit close together: compact-width, full-height touch targets. */
    private val compactBottomActions = setOf(
        "Start Radio", "Radio DJs", "Collapse player", "Enter fullscreen", "Play on", "Cast to a device",
        "Show lyrics", "Track actions",
    )

    private fun ComposeUiTest.assertBottomActionsClearCollapse() {
        val minimum = density.run { NaviampNowPlayingBottomActionSpacing.toPx() }
        fun bounds(label: String) = onNodeWithContentDescription(label, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        fun Rect.touchArea() = Rect(center.x - max(width, minimum) / 2, top, center.x + max(width, minimum) / 2, bottom)
        val collapse = bounds("Collapse player").touchArea()
        listOf("Start Radio", "Radio DJs", "Enter fullscreen", "Play on", "Cast to a device", "Show lyrics", "Track actions").forEach { label ->
            val node = onAllNodesWithContentDescription(label, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull() ?: return@forEach
            val overlap = node.boundsInRoot.touchArea().intersect(collapse)
            assertTrue(overlap.width <= 0.5f, "$label reaches the collapse button: ${node.boundsInRoot} / $collapse")
        }
        assertEquals(emptyList(), overlappingTargets())
    }

    @Test fun theBottomActionsClearTheCollapseButtonOnTheNarrowestPhone() = runDesktopComposeUiTest(width = 320, height = 720) {
        setContent { NaviampNowPlayingPanel(busiestTrack, MutableStateFlow(PlaybackProgress(6.0, 174.0)), NaviampColors.Dark, actions) }
        assertBottomActionsClearCollapse()
    }

    @Test fun theBottomActionsClearTheCollapseButtonOnATablet() = runDesktopComposeUiTest(width = 768, height = 1024) {
        setContent { NaviampNowPlayingPanel(busiestTrack, MutableStateFlow(PlaybackProgress(6.0, 174.0)), NaviampColors.Dark, actions) }
        assertBottomActionsClearCollapse()
    }

    @Test fun theBottomActionsClearTheCollapseButtonInAWideDesktopWindow() = runDesktopComposeUiTest(width = 1280, height = 800) {
        val window = NaviampWindowController({ true }, NaviampWindowSnapshot(width = 1280f, height = 800f))
        setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalNaviampWindowController provides window) {
                NaviampNowPlayingPanel(busiestTrack, MutableStateFlow(PlaybackProgress(6.0, 174.0)), NaviampColors.Dark, actions)
            }
        }
        assertBottomActionsClearCollapse()
    }

    @Test fun theBottomActionsMirrorInRightToLeftLanguages() = runDesktopComposeUiTest(width = 320, height = 720) {
        setContent {
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Rtl,
            ) { NaviampNowPlayingPanel(busiestTrack, MutableStateFlow(PlaybackProgress(6.0, 174.0)), NaviampColors.Dark, actions) }
        }
        val radio = onNodeWithContentDescription("Start Radio", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val more = onNodeWithContentDescription("Track actions", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(radio.left > more.left, "Radio starts on the right in right-to-left layouts: $radio / $more")
        assertBottomActionsClearCollapse()
    }

    @Test fun theBottomActionsSitCloseTogetherWithFullHeightTargets() = runDesktopComposeUiTest(width = 320, height = 720) {
        setContent { NaviampNowPlayingPanel(busiestTrack, MutableStateFlow(PlaybackProgress(6.0, 174.0)), NaviampColors.Dark, actions) }
        fun center(label: String) = onNodeWithContentDescription(label, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center.x
        val spacing = density.run { NaviampNowPlayingBottomActionSpacing.toPx() }
        assertEquals(spacing, center("Radio DJs") - center("Start Radio"), 0.5f)
        assertEquals(spacing, center("Show lyrics") - center("Cast to a device"), 0.5f)
        assertEquals(spacing, center("Track actions") - center("Show lyrics"), 0.5f)
    }

    @Test fun eachBottomActionOwnsAFullHeightSlotThatMeetsItsNeighbours() = runDesktopComposeUiTest(width = 320, height = 720) {
        setContent { NaviampNowPlayingPanel(busiestTrack, MutableStateFlow(PlaybackProgress(6.0, 174.0)), NaviampColors.Dark, actions) }
        val slotWidth = density.run { NaviampNowPlayingBottomActionSpacing.toPx() }
        val slotHeight = density.run { NaviampMinimumTouchTarget.toPx() }
        // The clickable node's own bounds, as Compose hit-tests them.
        fun slot(label: String) = onNodeWithContentDescription(label).fetchSemanticsNode().boundsInRoot
        val rows = listOf(listOf("Start Radio", "Radio DJs"), listOf("Cast to a device", "Show lyrics", "Track actions"))
        (rows.flatten() + "Collapse player").forEach { label ->
            val bounds = slot(label)
            assertEquals(slotWidth, bounds.width, 0.5f, "$label width")
            assertEquals(slotHeight, bounds.height, 0.5f, "$label height")
        }
        rows.forEach { row ->
            row.zipWithNext().forEach { (first, second) ->
                assertEquals(slot(first).right, slot(second).left, 0.5f, "$first meets $second")
            }
        }
    }

    @Test fun tapsAtEachBottomActionsEdgesReachThatAction() = runDesktopComposeUiTest(width = 320, height = 720) {
        val taps = mutableListOf<String>()
        val recording = NaviampNowPlayingActions(
            {}, { taps += it.action.name }, { taps += it.action.name }, {}, {}, {}, {},
            onCastPicker = { taps += "CastPicker" },
        )
        setContent { NaviampNowPlayingPanel(busiestTrack, MutableStateFlow(PlaybackProgress(6.0, 174.0)), NaviampColors.Dark, recording) }
        mapOf(
            "Start Radio" to NowPlayingCurrentTrackAction.StartRadio.name,
            "Collapse player" to NowPlayingDisplayAction.Collapse.name,
            "Cast to a device" to "CastPicker",
            "Show lyrics" to NowPlayingDisplayAction.ToggleLyrics.name,
        ).forEach { (label, expected) ->
            val bounds = onNodeWithContentDescription(label).fetchSemanticsNode().boundsInRoot
            // Just inside each edge, where an expanded 48dp neighbour would otherwise win.
            listOf(bounds.left + 1f, bounds.right - 1f).forEach { x ->
                taps.clear()
                onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(x, bounds.center.y)) }
                waitForIdle()
                assertEquals(listOf(expected), taps, "Tap at x=$x on $label")
            }
        }
    }

    @Test fun theCollapseButtonStaysCenteredUntilItWouldCrowdAGroup() {
        // Room on both sides: exactly centered.
        assertEquals(176, nowPlayingBottomCenterX(width = 400, startWidth = 81, centerWidth = 48, endWidth = 129, touchOverhang = 8))
        // The larger end group would crowd it: it moves toward the free space, touching but not overlapping.
        assertEquals(300 - 48 - 129 - 16, nowPlayingBottomCenterX(width = 300, startWidth = 81, centerWidth = 48, endWidth = 129, touchOverhang = 8))
        // A missing group leaves the whole side free.
        assertEquals(126, nowPlayingBottomCenterX(width = 300, startWidth = 0, centerWidth = 48, endWidth = 0, touchOverhang = 8))
    }

    @Test fun theTouchTargetGapCompletesASmallButtonToTheMinimum() {
        assertEquals(NaviampMinimumTouchTarget, 28.dp + naviampTouchTargetGap(28.dp))
        assertEquals(0.dp, naviampTouchTargetGap(56.dp))
    }

    private val Int.dp get() = androidx.compose.ui.unit.Dp(this.toFloat())
}
