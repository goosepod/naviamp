package app.naviamp.ui

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NaviampKaraokeTimelineTest {
    private fun timeline(
        vararg spans: NaviampKaraokeRowSpan,
        width: Float = 100f,
        rightToLeft: Boolean = false,
        emptyRowAtMillis: Long = 0L,
        stepped: Boolean = false,
    ) = naviampKaraokeRowTimeline(spans.toList(), width, rightToLeft, emptyRowAtMillis, stepped)

    @Test
    fun wordFillsLinearlyAcrossItsDuration() {
        val row = timeline(
            NaviampKaraokeRowSpan(1_000, 4_000, 0f, 40f),
            NaviampKaraokeRowSpan(4_000, 5_000, 45f, 90f),
        )

        assertEdge(0f, row.edgeAt(0))
        assertEdge(0f, row.edgeAt(1_000))
        assertEdge(0.2f, row.edgeAt(2_500))
        assertEdge(0.4f, row.edgeAt(4_000))
        assertEdge(1f, row.edgeAt(5_000))
        assertEdge(1f, row.edgeAt(9_000))
    }

    @Test
    fun lastWordFillsOverItsOwnWidthNotTheRestOfTheRow() {
        // "you can" ending at 60 px of a 200 px row: the held last word must take its whole
        // duration to cross its own 20 px, not race across the empty 140 px after it.
        val row = naviampKaraokeRowTimeline(
            spans = listOf(
                NaviampKaraokeRowSpan(0, 500, 0f, 35f),
                NaviampKaraokeRowSpan(1_000, 3_000, 40f, 60f),
            ),
            width = 200f,
            rightToLeft = false,
            emptyRowAtMillis = 0,
            stepped = false,
            contentStartX = 0f,
            contentEndX = 60f,
        )

        assertEdge(0.2f, row.edgeAt(1_000))
        assertEdge(0.25f, row.edgeAt(2_000))
        assertEdge(0.3f, row.edgeAt(3_000))
        assertEdge(0.3f, row.edgeAt(9_000))
    }

    @Test
    fun gapBetweenWordsSweepsTheSpace() {
        val row = timeline(
            NaviampKaraokeRowSpan(0, 1_000, 0f, 40f),
            NaviampKaraokeRowSpan(2_000, 3_000, 50f, 100f),
        )

        assertEdge(0.4f, row.edgeAt(1_000))
        assertEdge(0.45f, row.edgeAt(1_500))
        assertEdge(0.5f, row.edgeAt(2_000))
    }

    @Test
    fun overlappingCuesNeverMoveBackwards() {
        val row = timeline(
            NaviampKaraokeRowSpan(1_000, 3_000, 0f, 40f),
            NaviampKaraokeRowSpan(2_000, 2_500, 45f, 70f),
            NaviampKaraokeRowSpan(500, 900, 75f, 100f),
        )

        assertTrue(row.timesMillis.zipWithNext().all { (a, b) -> b > a }, "times ${row.timesMillis}")
        assertTrue(row.edges.zipWithNext().all { (a, b) -> b >= a }, "edges ${row.edges}")
        assertEdge(1f, row.edges.last())
    }

    @Test
    fun missingEndTimeSteps() {
        val row = timeline(
            NaviampKaraokeRowSpan(1_000, 1_000, 0f, 50f),
            NaviampKaraokeRowSpan(2_000, 3_000, 55f, 100f),
        )

        assertEdge(0f, row.edgeAt(999))
        assertEdge(0.5f, row.edgeAt(1_001))
    }

    @Test
    fun steppedLightsWholeWordAtStart() {
        val row = timeline(
            NaviampKaraokeRowSpan(1_000, 4_000, 0f, 40f),
            NaviampKaraokeRowSpan(4_000, 6_000, 45f, 100f),
            stepped = true,
        )

        assertEdge(0f, row.edgeAt(999))
        assertEdge(0.4f, row.edgeAt(1_001))
        assertEdge(0.4f, row.edgeAt(3_999))
        assertEdge(1f, row.edgeAt(4_001))
    }

    @Test
    fun rightToLeftRunsFromOneToZero() {
        val row = timeline(
            NaviampKaraokeRowSpan(0, 1_000, 100f, 60f),
            NaviampKaraokeRowSpan(1_000, 2_000, 55f, 10f),
            rightToLeft = true,
        )

        assertTrue(row.rightToLeft)
        assertEdge(1f, row.edgeAt(0))
        assertEdge(0.8f, row.edgeAt(500))
        assertEdge(0f, row.edgeAt(2_000))
        assertTrue(row.edges.zipWithNext().all { (a, b) -> b <= a }, "edges ${row.edges}")
    }

    @Test
    fun emptyRowFlipsAtGivenTime() {
        val row = timeline(emptyRowAtMillis = 3_000)

        assertEdge(0f, row.edgeAt(2_999))
        assertEdge(1f, row.edgeAt(3_001))
    }

    @Test
    fun zeroWidthRowIsCompleteWithoutMotion() {
        val row = timeline(NaviampKaraokeRowSpan(0, 1_000, 0f, 0f), width = 0f)

        val (edge, motion) = row.presentation(500, playing = true)
        assertTrue(edge.isFinite())
        assertTrue(motion == null || motion.values.all { it.isFinite() })
    }

    @Test
    fun presentationWhilePausedHasNoMotion() {
        val row = timeline(NaviampKaraokeRowSpan(1_000, 3_000, 0f, 100f))

        val (edge, motion) = row.presentation(2_000, playing = false)

        assertEdge(0.5f, edge)
        assertNull(motion)
    }

    @Test
    fun presentationMidWordStartsAtCurrentEdge() {
        val row = timeline(NaviampKaraokeRowSpan(1_000, 3_000, 0f, 100f))

        val (edge, motion) = row.presentation(2_000, playing = true)

        assertEdge(0.5f, edge)
        assertNotNull(motion)
        assertEquals(0L, motion.timesMillis.first())
        assertEdge(0.5f, motion.values.first())
        assertEquals(1_000L, motion.durationMillis)
        assertEdge(1f, motion.values.last())
    }

    @Test
    fun presentationBeforeTheLineWaitsThenFills() {
        val row = timeline(NaviampKaraokeRowSpan(1_000, 3_000, 0f, 100f))

        val (edge, motion) = row.presentation(400, playing = true)

        assertEdge(0f, edge)
        assertNotNull(motion)
        assertEdge(0f, motion.valueAt(600))
        assertEdge(0.5f, motion.valueAt(1_600))
    }

    @Test
    fun presentationAfterEndIsComplete() {
        val row = timeline(NaviampKaraokeRowSpan(1_000, 3_000, 0f, 100f))

        val (edge, motion) = row.presentation(3_000, playing = true)

        assertEdge(1f, edge)
        assertNull(motion)
    }

    @Test
    fun karaokeWordsResolveRepeatedWordsInOrder() {
        val line = NaviampLyricLineUi(
            startMillis = 0,
            endMillis = 4_000,
            text = "la la, la!",
            cues = listOf(
                NaviampLyricCueUi(0, 500, "la"),
                NaviampLyricCueUi(1_000, null, "la"),
                NaviampLyricCueUi(2_000, null, "la"),
            ),
        )

        assertEquals(
            listOf(
                NaviampKaraokeWord(0, 2, 0, 500),
                NaviampKaraokeWord(3, 5, 1_000, 2_000),
                NaviampKaraokeWord(7, 9, 2_000, 4_000),
            ),
            line.karaokeWords(),
        )
    }

    @Test
    fun karaokeWordsDropUnresolvableCues() {
        val line = NaviampLyricLineUi(
            startMillis = 0,
            text = "Hold on",
            cues = listOf(
                NaviampLyricCueUi(0, 500, "Hold"),
                NaviampLyricCueUi(null, 900, "on"),
                NaviampLyricCueUi(600, 900, "missing"),
            ),
        )

        assertEquals(listOf(NaviampKaraokeWord(0, 4, 0, 500)), line.karaokeWords())
    }

    @Test
    fun steadyPlaybackKeepsRevision() {
        val clock = NaviampKaraokeClock()
        clock.update(10_000, playing = true, elapsedMillis = 0)
        val revision = clock.revision

        assertEquals(10_100L, clock.update(10_130, playing = true, elapsedMillis = 100))
        assertEquals(10_500L, clock.update(10_460, playing = true, elapsedMillis = 500))
        assertEquals(revision, clock.revision)
    }

    @Test
    fun seekStartsNewRevision() {
        val clock = NaviampKaraokeClock()
        clock.update(10_000, playing = true, elapsedMillis = 0)
        val first = clock.revision

        assertEquals(30_000L, clock.update(30_000, playing = true, elapsedMillis = 100))
        val second = clock.revision
        assertEquals(5_000L, clock.update(5_000, playing = true, elapsedMillis = 200))

        assertTrue(second > first)
        assertTrue(clock.revision > second)
    }

    @Test
    fun pauseAndResumeStartNewRevisions() {
        val clock = NaviampKaraokeClock()
        clock.update(10_000, playing = true, elapsedMillis = 0)
        val playing = clock.revision
        clock.update(10_100, playing = false, elapsedMillis = 100)
        val paused = clock.revision

        assertEquals(10_100L, clock.update(10_100, playing = false, elapsedMillis = 5_000))
        assertEquals(paused, clock.revision)
        clock.update(10_100, playing = true, elapsedMillis = 5_100)

        assertTrue(paused > playing)
        assertTrue(clock.revision > paused)
    }

    private fun assertEdge(expected: Float, actual: Float) {
        assertTrue(abs(expected - actual) < 0.002f, "expected $expected but was $actual")
    }

    @Test
    fun trailingTimelineStaysBehindTheEdgeFromTheRowStartToTheSameEnd() {
        val timeline = NaviampKaraokeRowTimeline(listOf(0L, 1_000L, 2_000L), listOf(0.2f, 0.6f, 0.9f), rightToLeft = false)
        val trailing = timeline.trailing(0.1f)
        // It holds at the row's start until the edge is its offset ahead, a quarter into the first word.
        assertEquals(listOf(0L, 250L, 1_000L, 2_000L), trailing.timesMillis)
        assertEquals(0.2f, trailing.edgeAt(0), 0.0001f)
        assertEquals(0.2f, trailing.edgeAt(250), 0.0001f)
        assertEquals(0.5f, trailing.edgeAt(1_000), 0.0001f)
        // The band closes during the last word instead of jumping shut.
        assertEquals(0.9f, trailing.edgeAt(2_000), 0.0001f)
        for (millis in 0L..2_000L step 50L) {
            assertTrue(trailing.edgeAt(millis) <= timeline.edgeAt(millis) + 0.0001f)
            assertTrue(trailing.edgeAt(millis) >= trailing.edgeAt((millis - 50L).coerceAtLeast(0L)) - 0.0001f)
        }
        assertEquals(timeline, timeline.trailing(0f))
    }

    @Test
    fun trailingTimelineMirrorsOnRightToLeftRows() {
        val timeline = NaviampKaraokeRowTimeline(listOf(0L, 1_000L, 2_000L), listOf(0.8f, 0.4f, 0.1f), rightToLeft = true)
        val trailing = timeline.trailing(0.1f)
        assertEquals(0.8f, trailing.edgeAt(0), 0.0001f)
        assertEquals(0.8f, trailing.edgeAt(250), 0.0001f)
        assertEquals(0.5f, trailing.edgeAt(1_000), 0.0001f)
        assertEquals(0.1f, trailing.edgeAt(2_000), 0.0001f)
        for (millis in 0L..2_000L step 50L) assertTrue(trailing.edgeAt(millis) >= timeline.edgeAt(millis) - 0.0001f)
    }

    @Test
    fun trailingTimelineCatchesUpWhenAWordIsFollowedByAPause() {
        val timeline = naviampKaraokeRowTimeline(
            spans = listOf(
                NaviampKaraokeRowSpan(0, 1_000, 0f, 40f),
                NaviampKaraokeRowSpan(3_000, 4_000, 50f, 100f),
            ),
            width = 100f, rightToLeft = false, emptyRowAtMillis = 0, stepped = false,
        )
        assertEquals(setOf(1), timeline.pauseKnots)
        val trailing = timeline.trailing(0.1f)
        assertEquals(0.3f, trailing.edgeAt(1_000), 0.0001f)
        // The first word is fully sung shortly after it ends, and stays so through the pause.
        assertEquals(0.4f, trailing.edgeAt(1_000 + NaviampKaraokeCatchUpMillis), 0.0001f)
        assertEquals(0.4f, trailing.edgeAt(3_000), 0.0001f)
        assertEquals(1f, trailing.edgeAt(4_000), 0.0001f)
        for (millis in 0L..4_000L step 20L) {
            assertTrue(trailing.edgeAt(millis) <= timeline.edgeAt(millis) + 0.0001f)
            assertTrue(trailing.edgeAt(millis) >= trailing.edgeAt((millis - 20L).coerceAtLeast(0L)) - 0.0001f)
        }
    }
}
