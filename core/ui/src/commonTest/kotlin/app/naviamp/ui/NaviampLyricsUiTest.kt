package app.naviamp.ui

import app.naviamp.domain.LyricCue
import app.naviamp.domain.LyricCueLine
import app.naviamp.domain.LyricLine
import app.naviamp.domain.Lyrics
import app.naviamp.domain.LyricsSource
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NaviampLyricsUiTest {
    @Test
    fun fullWidthApostropheInLatinWordsIsShownPlainAndWordsStillResolve() {
        val lyrics = Lyrics(
            source = LyricsSource.Provider,
            synced = true,
            lines = listOf(LyricLine(0, "I\uFF07m livin\uFF07 here"), LyricLine(5_000, "\u65E5\uFF07\u672C")),
            cueLines = listOf(LyricCueLine(0, 0, 3_000, "I\uFF07m livin\uFF07 here", cues = listOf(
                LyricCue(0, 1_000, "I\uFF07m", 0, 4),
                LyricCue(1_000, 2_000, "livin\uFF07", 6, 13),
                LyricCue(2_000, 3_000, "here", 15, 18),
            ))),
        )
        val lines = lyrics.toNaviampLyricLinesUi()
        assertEquals("I'm livin' here", lines[0].text)
        assertEquals("\u65E5\uFF07\u672C", lines[1].text)
        assertEquals(
            listOf("I'm", "livin'", "here"),
            lines[0].karaokeWords().map { lines[0].text.substring(it.start, it.endExclusive) },
        )
    }

    @Test
    fun activeLyricsCenterUsingRenderedBounds() {
        assertEquals(0f, centeredLyricScrollDelta(0, 400, 170, 60))
        assertEquals(-130f, centeredLyricScrollDelta(0, 400, 40, 60))
        assertEquals(130f, centeredLyricScrollDelta(0, 400, 300, 60))
        assertEquals(0f, centeredLyricScrollDelta(0, 400, 120, 160))
    }

    @Test
    fun mapsProviderCueLinesIntoSharedUiWithoutFlatteningWordTiming() {
        val lyrics = Lyrics(
            source = LyricsSource.Provider,
            synced = true,
            lines = listOf(LyricLine(startMillis = 1_000, text = "Under the neon sky")),
            cueLines = listOf(
                LyricCueLine(
                    lineIndex = 0,
                    startMillis = 1_000,
                    endMillis = 3_400,
                    text = "Under the neon sky",
                    agentId = "lead",
                    cues = listOf(
                        LyricCue(1_000, 1_480, "Under", 0, 4),
                        LyricCue(1_580, 1_960, "the", 6, 8),
                    ),
                ),
            ),
        )

        val line = lyrics.toNaviampLyricLinesUi().single()

        assertEquals(1_000, line.startMillis)
        assertEquals(3_400, line.endMillis)
        assertEquals("lead", line.agentId)
        assertEquals(listOf("Under", "the"), line.cues.map { it.text })
    }

    @Test
    fun progressivelyHighlightsCueForItsFullDuration() {
        val line = NaviampLyricLineUi(
            startMillis = 8_200,
            endMillis = 12_400,
            text = "Oh",
            cues = listOf(NaviampLyricCueUi(8_200, 12_400, "Oh", 0, 1)),
        )

        val segment = line.karaokeHighlightSegments(positionMillis = 10_300, offsetMillis = 0).single()

        assertEquals("Oh", segment.text)
        assertProgress(0.5f, segment.progress)
    }

    @Test
    fun appliesLyricsOffsetOnceToCueTiming() {
        val line = NaviampLyricLineUi(
            startMillis = 8_200,
            endMillis = 12_400,
            text = "Oh",
            cues = listOf(NaviampLyricCueUi(8_200, 12_400, "Oh")),
        )

        assertProgress(0f, line.karaokeHighlightSegments(8_500, offsetMillis = 500).single().progress)
        assertProgress(0.5f, line.karaokeHighlightSegments(10_800, offsetMillis = 500).single().progress)
    }

    @Test
    fun preservesSpacesAndUnicodeWhenUsingUtf8ByteRanges() {
        val line = NaviampLyricLineUi(
            startMillis = 1_000,
            endMillis = 3_000,
            text = "Café déjà",
            cues = listOf(
                NaviampLyricCueUi(1_000, 1_800, "Café", byteStart = 0, byteEnd = 4),
                NaviampLyricCueUi(2_000, 3_000, "déjà", byteStart = 6, byteEnd = 11),
            ),
        )

        val segments = line.karaokeHighlightSegments(positionMillis = 1_900, offsetMillis = 0)

        assertEquals("Café déjà", segments.joinToString(separator = "") { it.text })
        assertEquals(listOf("Café", " ", "déjà"), segments.map { it.text })
        assertProgress(1f, segments[0].progress)
        assertProgress(0f, segments[2].progress)
    }

    @Test
    fun fallsBackToSequentialCueTextWhenByteOffsetsAreMissingOrInvalid() {
        val line = NaviampLyricLineUi(
            startMillis = 1_000,
            endMillis = 3_000,
            text = "go go",
            cues = listOf(
                NaviampLyricCueUi(1_000, 1_500, "go", byteStart = 99, byteEnd = 100),
                NaviampLyricCueUi(2_000, 2_500, "go"),
            ),
        )

        val segments = line.karaokeHighlightSegments(positionMillis = 1_750, offsetMillis = 0)

        assertEquals("go go", segments.joinToString(separator = "") { it.text })
        assertEquals(listOf("go", " ", "go"), segments.map { it.text })
        assertProgress(1f, segments.first().progress)
        assertProgress(0f, segments.last().progress)
    }

    @Test
    fun activeLineAndNextWakeFollowLineStartsAndOffset() {
        val lines = listOf(
            NaviampLyricLineUi(1_000, text = "one"),
            NaviampLyricLineUi(null, text = "untimed"),
            NaviampLyricLineUi(5_000, text = "two"),
        )

        assertEquals(-1, lines.activeLyricLineIndex(null, offsetMillis = 0))
        assertEquals(-1, lines.activeLyricLineIndex(800, offsetMillis = 0))
        assertEquals(0, lines.activeLyricLineIndex(900, offsetMillis = 0))
        assertEquals(2, lines.activeLyricLineIndex(4_900, offsetMillis = 0))
        assertEquals(0, lines.activeLyricLineIndex(4_900, offsetMillis = 500))

        assertEquals(null, lines.millisUntilNextLyricLine(null, offsetMillis = 0))
        assertEquals(100L, lines.millisUntilNextLyricLine(800, offsetMillis = 0))
        assertEquals(4_000L, lines.millisUntilNextLyricLine(900, offsetMillis = 0))
        assertEquals(500L, lines.millisUntilNextLyricLine(900, offsetMillis = 500))
        assertEquals(4_000L, lines.millisUntilNextLyricLine(1_400, offsetMillis = 500))
        assertEquals(null, lines.millisUntilNextLyricLine(4_900, offsetMillis = 0))
    }

    private fun assertProgress(expected: Float, actual: Float) {
        assertTrue(abs(expected - actual) < 0.0001f, "expected=$expected actual=$actual")
    }

    @Test
    fun breaksAreTheIntroductionAndLongSilencesAfterLinesThatSayWhenTheyEnd() {
        val lines = listOf(
            NaviampLyricLineUi(null, text = "untimed heading"),
            NaviampLyricLineUi(12_000, text = "one", endMillis = 15_000, cues = listOf(NaviampLyricCueUi(12_000, 15_000, "one"))),
            // A breath, not a break.
            NaviampLyricLineUi(17_000, text = "two", endMillis = 20_000),
            NaviampLyricLineUi(40_000, text = "three"),
            // Nothing says when "three" stopped, so no break is assumed after it.
            NaviampLyricLineUi(90_000, text = "four", endMillis = 95_000),
        )

        assertEquals(
            listOf(NaviampLyricBreak(1, 0, 12_000), NaviampLyricBreak(3, 20_000, 40_000)),
            lines.lyricBreaks(),
        )
        assertEquals(emptyList(), listOf(NaviampLyricLineUi(2_000, text = "early", endMillis = 3_000)).lyricBreaks())
        assertEquals(emptyList(), listOf(NaviampLyricLineUi(null, text = "untimed")).lyricBreaks())
        // Lines shown line by line carry no word timing: their introduction shows no dots.
        assertEquals(emptyList(), lines.map { it.copy(cues = emptyList()) }.lyricBreaks())
        assertEquals(emptyList(), listOf(NaviampLyricLineUi(8_000, text = "line-synced")).lyricBreaks())
    }

    @Test
    fun activeBreakAndItsNextChangeFollowThePositionAndOffset() {
        val breaks = listOf(NaviampLyricBreak(1, 0, 12_000), NaviampLyricBreak(3, 20_000, 40_000))

        assertEquals(breaks[0], breaks.activeLyricBreak(5_000, 0))
        // The break gives way when its line becomes active, a moment before the line's start.
        assertEquals(null, breaks.activeLyricBreak(12_000 - LyricsAutoScrollLeadMillis, 0))
        assertEquals(null, breaks.activeLyricBreak(15_000, 0))
        assertEquals(breaks[1], breaks.activeLyricBreak(20_000, 0))
        assertEquals(breaks[1], breaks.activeLyricBreak(20_500, 500))
        assertEquals(null, breaks.activeLyricBreak(20_000, 500))
        assertEquals(null, breaks.activeLyricBreak(null, 0))

        assertEquals(12_000 - LyricsAutoScrollLeadMillis - 5_000, breaks.millisUntilLyricBreakChange(5_000, 0))
        assertEquals(5_000, breaks.millisUntilLyricBreakChange(15_000, 0))
        assertEquals(5_500, breaks.millisUntilLyricBreakChange(15_000, 500))
        assertEquals(null, breaks.millisUntilLyricBreakChange(40_000, 0))
        assertEquals(null, breaks.millisUntilLyricBreakChange(null, 0))
    }
}
