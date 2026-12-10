package app.naviamp.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LogoVisibleBoundsTest {
    private fun image(width: Int, height: Int, vararg opaque: Pair<Int, Int>, alpha: Int = 0xFF): IntArray =
        IntArray(width * height).also { pixels ->
            opaque.forEach { (x, y) -> pixels[y * width + x] = (alpha shl 24) or 0xFFFFFF }
        }

    @Test fun boundsCoverEveryVisiblePixel() {
        val pixels = image(10, 6, 3 to 1, 7 to 4, 5 to 2)
        assertEquals(LogoVisibleBounds(left = 3, top = 1, width = 5, height = 4), logoVisibleBounds(pixels, 10, 6))
    }

    @Test fun singleVisiblePixelIsOnePixelWide() {
        assertEquals(LogoVisibleBounds(9, 5, 1, 1), logoVisibleBounds(image(10, 6, 9 to 5), 10, 6))
    }

    @Test fun fullyTransparentImageHasNoBounds() {
        assertNull(logoVisibleBounds(image(10, 6), 10, 6))
    }

    @Test fun nearlyTransparentPixelsCountAsMargin() {
        val faint = image(10, 6, 0 to 0, alpha = 8)
        assertNull(logoVisibleBounds(faint, 10, 6))
        val visible = image(10, 6, 0 to 0, alpha = 9)
        assertEquals(LogoVisibleBounds(0, 0, 1, 1), logoVisibleBounds(visible, 10, 6))
    }
}
