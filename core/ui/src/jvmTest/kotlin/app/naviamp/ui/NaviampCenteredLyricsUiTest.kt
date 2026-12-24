package app.naviamp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class NaviampCenteredLyricsUiTest {
    @Test
    fun wrappedAndEdgeLyricsCenterUsingTheirRenderedBounds() = runComposeUiTest {
        var activeLine by mutableIntStateOf(2)
        val lines = listOf(
            NaviampLyricLineUi(0, text = "First lyric"),
            NaviampLyricLineUi(1_000, text = "A short lyric before the active line"),
            NaviampLyricLineUi(
                2_000,
                text = "This active lyric wraps across several rendered rows so its complete block must be centered",
            ),
            NaviampLyricLineUi(3_000, text = "A short lyric after the active line"),
            NaviampLyricLineUi(4_000, text = "Last lyric"),
        )

        setContent {
            Box(Modifier.size(width = 180.dp, height = 320.dp).testTag("lyrics-viewport")) {
                CenteredLyricsList(
                    lines = lines,
                    activeLineIndex = activeLine,
                    position = { null },
                    offsetMillis = 0,
                    colors = NaviampColors.Dark,
                    listState = rememberLazyListState(),
                    onSeek = {},
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        waitForIdle()
        assertLineCentered(2)
        val wrappedHeight = onNodeWithTag("lyrics-line-2").fetchSemanticsNode().boundsInRoot.height
        val shortHeight = onNodeWithTag("lyrics-line-1").fetchSemanticsNode().boundsInRoot.height
        assertTrue(
            wrappedHeight >= shortHeight * 2f - 0.5f,
            "expected a multi-row active lyric: wrapped=$wrappedHeight, short=$shortHeight",
        )

        runOnUiThread { activeLine = 0 }
        waitForIdle()
        assertLineCentered(0)

        runOnUiThread { activeLine = lines.lastIndex }
        waitForIdle()
        assertLineCentered(lines.lastIndex)

        mainClock.autoAdvance = false
        runOnUiThread { activeLine = 1 }
        mainClock.advanceTimeBy(600L)
        waitForIdle()
        val afterScroll = onNodeWithTag("lyrics-line-1").fetchSemanticsNode().boundsInRoot
        mainClock.advanceTimeBy(600L)
        waitForIdle()
        val afterEmphasis = onNodeWithTag("lyrics-line-1").fetchSemanticsNode().boundsInRoot
        assertTrue(
            abs(afterEmphasis.center.y - afterScroll.center.y) <= 0.5f,
            "active line moved after scrolling completed: ${afterScroll.center.y} to ${afterEmphasis.center.y}",
        )
        assertTrue(
            abs(afterEmphasis.height - afterScroll.height) <= 0.5f,
            "active line height changed after scrolling completed: ${afterScroll.height} to ${afterEmphasis.height}",
        )
    }

    @Test
    fun activeWordSyncedLineKeepsItsBoundsAndFillsGradually() = runComposeUiTest {
        var position by mutableLongStateOf(0L)
        var wordSynced by mutableStateOf(false)
        var continuous by mutableStateOf(true)
        val colors = NaviampColors.Dark
        val plain = NaviampLyricLineUi(0, text = "Hold on for one more day and then another", endMillis = 4_000)
        val timed = plain.copy(
            cues = listOf(
                NaviampLyricCueUi(0, 2_000, "Hold"),
                NaviampLyricCueUi(2_000, 4_000, "on"),
            ),
        )

        setContent {
            CompositionLocalProvider(LocalNaviampKaraokeFillWithoutCompositor provides continuous) {
                Box(Modifier.size(width = 180.dp, height = 320.dp).background(Color.Black)) {
                    CenteredLyricsList(
                        lines = listOf(if (wordSynced) timed else plain, NaviampLyricLineUi(4_000, text = "Next")),
                        activeLineIndex = 0,
                        position = { position },
                        offsetMillis = 0,
                        colors = colors,
                        listState = rememberLazyListState(),
                        onSeek = {},
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        waitForIdle()
        val plainBounds = onNodeWithTag("lyrics-line-0").fetchSemanticsNode().boundsInRoot
        runOnUiThread { wordSynced = true }
        waitForIdle()
        val timedBounds = onNodeWithTag("lyrics-line-0").fetchSemanticsNode().boundsInRoot
        assertTrue(abs(timedBounds.height - plainBounds.height) <= 0.5f, "height $plainBounds to $timedBounds")
        assertTrue(abs(timedBounds.center.y - plainBounds.center.y) <= 0.5f, "center $plainBounds to $timedBounds")

        fun sungPixelsAt(millis: Long): Int {
            runOnUiThread { position = millis }
            waitForIdle()
            val pixels = onNodeWithTag("lyrics-line-0").captureToImage().toPixelMap()
            var count = 0
            for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
                if (pixels[x, y] == colors.primaryText) count++
            }
            return count
        }

        val before = sungPixelsAt(0)
        val midFirstWord = sungPixelsAt(1_000)
        val afterFirstWord = sungPixelsAt(2_000)
        val complete = sungPixelsAt(4_100)
        assertEquals(0, before)
        assertTrue(midFirstWord > 0, "nothing filled half-way through the first word")
        assertTrue(afterFirstWord > midFirstWord, "first word did not keep filling: $midFirstWord to $afterFirstWord")
        assertTrue(complete > afterFirstWord * 2, "line did not complete: $afterFirstWord to $complete")

        // Without a native compositor, production lights each word at once instead of redrawing
        // the window for the whole of a held word.
        runOnUiThread { continuous = false }
        waitForIdle()
        assertEquals(0, sungPixelsAt(0))
        val firstWordLit = sungPixelsAt(1_000)
        // A lit word is whole; the moving fill's softened edge trails a few pixels behind it.
        assertTrue(firstWordLit >= afterFirstWord, "word lit at once shows less than the fill: $firstWordLit")
        assertEquals(firstWordLit, sungPixelsAt(1_900))
        val steppedComplete = sungPixelsAt(4_100)
        // Almost-solid outline pixels over the softening layers round to the sung color, so the
        // softened fill counts a few more exact matches than text drawn alone.
        assertTrue(steppedComplete in (complete * 3 / 4)..complete, "complete $complete, lit at once $steppedComplete")
    }

    @Test
    fun compositorTakesTheWordSyncedLineOnlyOnceItHasFadedInAndStoppedMoving() = runComposeUiTest {
        // One native region is created per visual row handed to the compositor.
        var regions = 0
        val presenter = object : NaviampRasterPresenter {
            override fun create(): NaviampRasterRegion = object : NaviampRasterRegion {
                init { regions++ }
                override fun present(
                    layers: List<NaviampRasterLayer>, bounds: androidx.compose.ui.geometry.Rect,
                    clip: androidx.compose.ui.geometry.Rect, cornerRadius: Float,
                ): Boolean = true
                override fun hide() {}
                override fun close() {}
            }
        }
        var activeLine by mutableIntStateOf(0)
        val lines = List(6) { index ->
            NaviampLyricLineUi(
                index * 4_000L, text = "Hold on", endMillis = index * 4_000L + 4_000L,
                cues = listOf(
                    NaviampLyricCueUi(index * 4_000L, index * 4_000L + 2_000L, "Hold"),
                    NaviampLyricCueUi(index * 4_000L + 2_000L, index * 4_000L + 4_000L, "on"),
                ),
            )
        }

        setContent {
            NaviampRasterEnvironment(presenter, true, false) {
                Box(Modifier.size(width = 180.dp, height = 320.dp)) {
                    CenteredLyricsList(
                        lines = lines,
                        activeLineIndex = activeLine,
                        position = { activeLine * 4_000L + 1_000L },
                        offsetMillis = 0,
                        colors = NaviampColors.Dark,
                        listState = rememberLazyListState(),
                        onSeek = {},
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        waitForIdle()
        assertTrue(regions > 0, "the settled line was not handed to the compositor")
        val settledRegions = regions

        mainClock.autoAdvance = false
        runOnUiThread { activeLine = 3 }
        mainClock.advanceTimeBy(200L)
        waitForIdle()
        assertEquals(settledRegions, regions, "the compositor showed the new line while it was still fading in")

        mainClock.advanceTimeBy(1_500L)
        waitForIdle()
        assertEquals(settledRegions + 1, regions, "the compositor did not take the new line once it settled")
    }

    @Test
    fun rightToLeftWordInALeftToRightLineFillsInItsOwnDirection() = runComposeUiTest {
        var position by mutableLongStateOf(0L)
        val colors = NaviampColors.Dark
        val line = NaviampLyricLineUi(
            0, text = "go \u05D0\u05D1\u05D2\u05D3\u05D4\u05D5 now", endMillis = 4_000,
            cues = listOf(
                NaviampLyricCueUi(0, 1_000, "go"),
                NaviampLyricCueUi(1_000, 3_000, "\u05D0\u05D1\u05D2\u05D3\u05D4\u05D5"),
                NaviampLyricCueUi(3_000, 4_000, "now"),
            ),
        )

        setContent {
            CompositionLocalProvider(LocalNaviampKaraokeFillWithoutCompositor provides true) {
                Box(Modifier.size(width = 320.dp, height = 320.dp).background(Color.Black)) {
                    CenteredLyricsList(
                        lines = listOf(line, NaviampLyricLineUi(4_000, text = "Next")),
                        activeLineIndex = 0,
                        position = { position },
                        offsetMillis = 0,
                        colors = colors,
                        listState = rememberLazyListState(),
                        onSeek = {},
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        waitForIdle()

        fun sungColumnsAt(millis: Long): Set<Int> {
            runOnUiThread { position = millis }
            waitForIdle()
            val pixels = onNodeWithTag("lyrics-line-0").captureToImage().toPixelMap()
            return (0 until pixels.width).filter { x -> (0 until pixels.height).any { y -> pixels[x, y] == colors.primaryText } }.toSet()
        }

        val afterFirst = sungColumnsAt(1_000)
        val midSecond = sungColumnsAt(2_000)
        val afterSecond = sungColumnsAt(3_000)
        val complete = sungColumnsAt(4_100)
        val word = (afterSecond - afterFirst).sorted()
        assertTrue(word.size >= 12, "the right-to-left word has no columns of its own: $word")
        val sung = midSecond.intersect(word.toSet()).sorted()
        val wordWidth = word.last() - word.first()
        // Half-way through its cue the word is sung from its right edge to about its middle.
        assertTrue(sung.isNotEmpty() && sung.last() >= word.last() - 2, "the word did not start at its right edge: $sung of $word")
        assertTrue(sung.first() > word.first() + wordWidth / 4, "the word's left end is sung too early: $sung of $word")
        assertTrue(sung.first() < word.last() - wordWidth / 4, "the word is not filling during its cue: $sung of $word")
        // Words on either side keep their own direction and order.
        assertTrue(afterFirst.isNotEmpty() && afterFirst.max() < word.first(), "the first word is not left of the second")
        assertTrue(midSecond.containsAll(afterFirst), "the first word did not stay sung")
        assertTrue((complete - afterSecond).let { it.isNotEmpty() && it.min() > word.last() }, "the last word is not right of the second")
    }

    @Test
    fun presenterThatDeclinesLeavesTheLineDrawnOnceByTheWindow() = runComposeUiTest {
        var presents = 0
        val declining = object : NaviampRasterPresenter {
            override val presentsVerticalMotion = true
            override val presentsOpacity = true
            override fun create(): NaviampRasterRegion = object : NaviampRasterRegion {
                override fun present(
                    layers: List<NaviampRasterLayer>, bounds: androidx.compose.ui.geometry.Rect,
                    clip: androidx.compose.ui.geometry.Rect, cornerRadius: Float,
                ): Boolean { presents++; return false }
                override fun hide() {}
                override fun close() {}
            }
        }
        var presenter by mutableStateOf<NaviampRasterPresenter?>(null)
        val line = NaviampLyricLineUi(
            0, text = "llll on", endMillis = 4_000,
            cues = listOf(NaviampLyricCueUi(0, 3_000, "llll"), NaviampLyricCueUi(3_000, 4_000, "on")),
        )

        setContent {
            NaviampRasterEnvironment(presenter, true, false) {
                CompositionLocalProvider(LocalNaviampKaraokeFillWithoutCompositor provides true) {
                    Box(Modifier.size(width = 180.dp, height = 320.dp).background(Color.Black)) {
                        CenteredLyricsList(
                            lines = listOf(line, NaviampLyricLineUi(4_000, text = "Next")),
                            activeLineIndex = 0,
                            position = { 1_500L },
                            offsetMillis = 0,
                            colors = NaviampColors.Dark,
                            listState = rememberLazyListState(),
                            onSeek = {},
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
        waitForIdle()
        fun pixels(): List<Color> {
            val map = onNodeWithTag("lyrics-line-0").captureToImage().toPixelMap()
            return (0 until map.height).flatMap { y -> (0 until map.width).map { x -> map[x, y] } }
        }
        // The window alone: translucent glow and glyph edges drawn exactly once.
        val alone = pixels()

        runOnUiThread { presenter = declining }
        waitForIdle()
        mainClock.advanceTimeBy(2_000L)
        waitForIdle()
        assertTrue(presents > 0, "the line was never offered to the presenter")
        val declined = pixels()
        val differing = alone.indices.count { alone[it] != declined[it] }
        assertEquals(0, differing, "a declined line is not drawn as the window alone draws it")
    }

    private fun androidx.compose.ui.test.ComposeUiTest.assertLineCentered(index: Int) {
        val viewport = onNodeWithTag("lyrics-viewport").fetchSemanticsNode().boundsInRoot
        val line = onNodeWithTag("lyrics-line-$index").fetchSemanticsNode().boundsInRoot
        assertTrue(
            abs(line.center.y - viewport.center.y) <= 1.5f,
            "line $index center=${line.center.y}, viewport center=${viewport.center.y}",
        )
    }

    @Test
    fun instrumentalBreakShowsDotsThatFillAndGiveWayToTheLine() = runComposeUiTest {
        var position by mutableLongStateOf(15_000L)
        val colors = NaviampColors.Dark
        var wordSynced by mutableStateOf(false)
        val timed = listOf(
            NaviampLyricLineUi(
                12_000, text = "Hold on", endMillis = 16_000,
                cues = listOf(NaviampLyricCueUi(12_000, 14_000, "Hold"), NaviampLyricCueUi(14_000, 16_000, "on")),
            ),
            NaviampLyricLineUi(16_000, text = "for one more day", endMillis = 20_000),
        )

        setContent {
            CompositionLocalProvider(LocalNaviampKaraokeFillWithoutCompositor provides true) {
                Box(Modifier.size(width = 180.dp, height = 320.dp).background(Color.Black)) {
                    val lines = if (wordSynced) timed else timed.map { it.copy(endMillis = null, cues = emptyList()) }
                    CenteredLyricsList(
                        lines = lines,
                        activeLineIndex = lines.activeLyricLineIndex(position, 0),
                        position = { position },
                        offsetMillis = 0,
                        colors = colors,
                        listState = rememberLazyListState(),
                        onSeek = {},
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        waitForIdle()
        onNodeWithTag("lyrics-break").assertDoesNotExist()
        val lineTop = onNodeWithTag("lyrics-line-0").fetchSemanticsNode().boundsInRoot.top

        // Line-synced lyrics keep their plain introduction: dots belong to word-synced display.
        runOnUiThread { position = 4_000L }
        waitForIdle()
        onNodeWithTag("lyrics-break").assertDoesNotExist()
        runOnUiThread { wordSynced = true }
        waitForIdle()

        fun filledPixelsAt(millis: Long): Int {
            runOnUiThread { position = millis }
            waitForIdle()
            val pixels = onNodeWithTag("lyrics-break").captureToImage().toPixelMap()
            var count = 0
            for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
                if (pixels[x, y] == colors.primaryText) count++
            }
            return count
        }

        val atStart = filledPixelsAt(0)
        val firstDot = filledPixelsAt(4_000)
        // The fill crosses the space between dots first, so the second dot is part lit late in its share.
        val midSecondDot = filledPixelsAt(7_000)
        val secondDot = filledPixelsAt(8_000)
        val nearEnd = filledPixelsAt(11_800)
        assertEquals(0, atStart)
        assertTrue(firstDot > 0, "no dot filled a third of the way through the break")
        assertTrue(midSecondDot > firstDot && midSecondDot < secondDot, "second dot did not fill gradually: $firstDot, $midSecondDot, $secondDot")
        assertTrue(abs(secondDot - firstDot * 2) <= 2, "dots are not alike: $firstDot then $secondDot")
        assertTrue(nearEnd > secondDot, "last dot did not fill: $secondDot to $nearEnd")

        // The dots are decoration: they are not announced and take no input from the line.
        assertTrue(onNodeWithTag("lyrics-line-0").fetchSemanticsNode().boundsInRoot.top > lineTop - 1f)

        runOnUiThread { position = 12_000 }
        waitForIdle()
        onNodeWithTag("lyrics-break").assertDoesNotExist()
    }

    @Test
    fun heldWordLiftsAndGlowsWhileSungAndSettlesAfter() = runComposeUiTest {
        var position by mutableLongStateOf(0L)
        val colors = NaviampColors.Dark
        val line = NaviampLyricLineUi(
            0, text = "Hold on", endMillis = 6_000,
            cues = listOf(NaviampLyricCueUi(0, 3_000, "Hold"), NaviampLyricCueUi(3_000, 3_300, "on")),
        )

        setContent {
            CompositionLocalProvider(LocalNaviampKaraokeFillWithoutCompositor provides true) {
                Box(Modifier.size(width = 180.dp, height = 320.dp).background(Color.Black)) {
                    CenteredLyricsList(
                        lines = listOf(line),
                        activeLineIndex = 0,
                        position = { position },
                        offsetMillis = 0,
                        colors = colors,
                        listState = rememberLazyListState(),
                        onSeek = {},
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        // The first row holding sung text, and how many pixels are lit at all beside the text colors.
        fun sungTopAndHaloAt(millis: Long): Pair<Int, Int> {
            runOnUiThread { position = millis }
            waitForIdle()
            val pixels = onRoot().captureToImage().toPixelMap()
            var top = Int.MAX_VALUE
            var halo = 0
            for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
                val pixel = pixels[x, y]
                if (pixel == colors.primaryText) top = minOf(top, y)
                else if (pixel != Color.Black && pixel.red < 0.2f) halo++
            }
            return top to halo
        }

        val (heldTop, heldHalo) = sungTopAndHaloAt(2_900)
        val (settledTop, settledHalo) = sungTopAndHaloAt(5_000)
        assertTrue(heldTop < settledTop, "held word did not lift: $heldTop against $settledTop at rest")
        assertTrue(heldHalo > settledHalo, "held word did not glow: $heldHalo against $settledHalo at rest")
    }

    @Test
    fun heldWordGlowThinsOutTowardTheUnsungText() = runComposeUiTest {
        var position by mutableLongStateOf(0L)
        val colors = NaviampColors.Dark
        val line = NaviampLyricLineUi(
            0, text = "llll on", endMillis = 6_000,
            cues = listOf(NaviampLyricCueUi(0, 3_000, "llll"), NaviampLyricCueUi(3_000, 3_300, "on")),
        )

        setContent {
            CompositionLocalProvider(LocalNaviampKaraokeFillWithoutCompositor provides true) {
                Box(Modifier.size(width = 180.dp, height = 320.dp).background(Color.Black)) {
                    CenteredLyricsList(
                        lines = listOf(line),
                        activeLineIndex = 0,
                        position = { position },
                        offsetMillis = 0,
                        colors = colors,
                        listState = rememberLazyListState(),
                        onSeek = {},
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        // How much glow each column holds above the letters, halfway through the held word.
        runOnUiThread { position = 1_500 }
        waitForIdle()
        val pixels = onRoot().captureToImage().toPixelMap()
        fun glowing(color: Color) = color != Color.Black && color.red < 0.2f
        val textTop = (0 until pixels.height).first { y -> (0 until pixels.width).any { x -> pixels[x, y].red >= 0.2f } }
        val glow = FloatArray(pixels.width)
        for (y in 0 until textTop) for (x in 0 until pixels.width) {
            val pixel = pixels[x, y]
            if (glowing(pixel)) glow[x] += pixel.red
        }
        val lit = glow.indices.filter { glow[it] > 0f }
        assertTrue(lit.size >= 6, "no glow halfway through the held word: ${lit.size} columns")
        val strongest = lit.maxOf { glow[it] }
        val last = glow[lit.last()]
        assertTrue(last < strongest * 0.6f, "glow ends at a line: $last in its last column against $strongest at its strongest")
    }
}
