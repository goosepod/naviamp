package app.naviamp.ui

import androidx.compose.ui.graphics.ImageBitmap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NaviampFallbackPixelStepTest {
    private val image = ImageBitmap(1, 1)
    private fun steps(width: Float): (Float) -> Long = { naviampRevealStep(it, width) }

    @Test
    fun aSlowProgressRevealRedrawsOnlyAtEachPixel() {
        // A five-minute track across 300 pixels advances one pixel a second, reaching the first
        // rounded step at half a pixel.
        val motion = NaviampLayerMotion(listOf(0f, 1f), listOf(0L, 300_000L))
        val first = requireNotNull(motion.nextQuantizedChangeMillis(0L, steps(300f)))
        assertEquals(500L, first)
        val quantize = steps(300f)
        assertEquals(quantize(motion.valueAt(0L)), quantize(motion.valueAt(first - 1)))
        assertNotEquals(quantize(motion.valueAt(0L)), quantize(motion.valueAt(first)))
        assertEquals(1_500L, motion.nextQuantizedChangeMillis(first, quantize))
    }

    @Test
    fun aFinishedOrStationaryMotionNeedsNoFurtherFrames() {
        val motion = NaviampLayerMotion(listOf(0f, 1f), listOf(0L, 1_000L))
        assertNull(motion.nextQuantizedChangeMillis(1_000L, steps(100f)))
        assertNull(NaviampLayerMotion(listOf(.5f, .5f), listOf(0L, 1_000L)).nextQuantizedChangeMillis(0L, steps(100f)))
    }

    @Test
    fun changesAreFoundAcrossKeyframeSegments() {
        val motion = NaviampLayerMotion(listOf(0f, 0f, 1f), listOf(0L, 5_000L, 6_000L))
        val next = requireNotNull(motion.nextQuantizedChangeMillis(0L, steps(100f)))
        assertTrue(next in 5_004L..5_006L, "first pixel step after the hold, was $next")
    }

    @Test
    fun aRepeatingRevealKeepsSteppingThroughItsWrap() {
        // The last value (1) differs from the first (0), so the cycle end wraps back to 0.
        val motion = NaviampLayerMotion(listOf(0f, 1f), listOf(0L, 1_000L), repeat = true)
        val quantize = steps(100f)
        assertEquals(5L, motion.nextQuantizedChangeMillis(0L, quantize))
        // At 996 ms the edge has already rounded to the last pixel; the next change is the wrap.
        assertEquals(1_000L, motion.nextQuantizedChangeMillis(996L, quantize))
        assertEquals(0L, quantize(motion.valueAt(1_000L)))
        assertEquals(1_005L, motion.nextQuantizedChangeMillis(1_000L, quantize))
    }

    @Test
    fun translationsKeepDrawingEveryFrameWhileRevealsWaitForTheirNextStep() {
        val reveal = NaviampRasterLayer(image, reveal = 0f,
            revealMotion = NaviampLayerMotion(listOf(0f, 1f), listOf(0L, 300_000L)))
        assertEquals(500L, naviampFallbackNextDrawMillis(listOf(reveal), emptyList(), 0L, 300f))
        // An already-started reveal is scheduled on its own timeline.
        assertEquals(500L, naviampFallbackNextDrawMillis(listOf(reveal), listOf(1_000L), 0L, 300f))

        val marquee = NaviampRasterLayer(image,
            translation = NaviampLayerMotion(listOf(0f, -40f, 0f), listOf(0L, 1_000L, 2_000L), repeat = true))
        assertEquals(42L, naviampFallbackNextDrawMillis(listOf(reveal, marquee), emptyList(), 42L, 300f))
        assertNull(naviampFallbackNextDrawMillis(listOf(reveal.copy(revealMotion = null)), emptyList(), 0L, 300f))
    }

    @Test
    fun drawnEdgesAreQuantizedToTheSameSteps() {
        assertEquals(75f, naviampRevealEdge(.25087f, 300f))
        assertEquals(76f, naviampRevealEdge(.2517f, 300f))
        assertEquals(0f, naviampRevealEdge(0f, 300f))
        assertEquals(300f, naviampRevealEdge(1f, 300f))
    }
}
