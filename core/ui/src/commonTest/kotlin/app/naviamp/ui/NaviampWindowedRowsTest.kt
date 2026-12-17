package app.naviamp.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NaviampWindowedRowsTest {
    @Test
    fun buildsTheVisibleRowsPlusAMarginOnBothSides() {
        val range = windowedRowRange(visibleTopPx = 4_000f, visibleBottomPx = 4_800f, rowPitchPx = 40, count = 5_000)

        assertTrue(range.first < 100 && range.last > 119, "visible rows 100..119 must be built, was $range")
        assertEquals(100 - range.first, range.last - 119, "the margin is the same above and below")
        assertTrue(range.count() <= 3 * 20, "built ${range.count()} rows for 20 visible")
    }

    @Test
    fun aPartlyVisibleRowIsBuilt() {
        val range = windowedRowRange(visibleTopPx = 39f, visibleBottomPx = 41f, rowPitchPx = 40, count = 2)

        assertEquals(0..1, range)
    }

    @Test
    fun theRangeStopsAtTheEndsOfTheList() {
        assertEquals(0, windowedRowRange(0f, 800f, 40, 5_000).first)
        assertEquals(4_999, windowedRowRange(199_200f, 200_000f, 40, 5_000).last)
        assertEquals(0..2, windowedRowRange(0f, 800f, 40, 3))
    }

    @Test
    fun aShortViewportStillKeepsEnoughRowsForAFling() {
        val range = windowedRowRange(visibleTopPx = 4_000f, visibleBottomPx = 4_040f, rowPitchPx = 40, count = 5_000)

        assertTrue(100 - range.first >= 10, "kept only ${100 - range.first} rows above")
    }

    @Test
    fun nothingIsBuiltWithoutRowsOrAVisibleArea() {
        assertTrue(windowedRowRange(0f, 800f, 40, 0).isEmpty())
        assertTrue(windowedRowRange(0f, 800f, 0, 10).isEmpty())
        assertTrue(windowedRowRange(800f, 800f, 40, 10).isEmpty())
    }

    @Test
    fun aListThatFitsALayoutScrollsOneToOne() {
        assertEquals(0.0, windowedRowsTop(0.0, 800.0, rowsHeightPx = 2_400_000))
        assertEquals(123_456.0, windowedRowsTop(123_456.0, 800.0, rowsHeightPx = 2_400_000))
        assertEquals(15_999_200.0, windowedRowsTop(15_999_200.0, 800.0, rowsHeightPx = WindowedRowsMaximumHeightPx))
    }

    @Test
    fun aListTallerThanALayoutSpreadsItsRowsOverTheScrollRange() {
        val rows = 18_000_000L
        val viewport = 800.0
        val lastScrollPosition = WindowedRowsMaximumHeightPx - viewport

        assertEquals(0.0, windowedRowsTop(0.0, viewport, rows))
        assertEquals(rows - viewport, windowedRowsTop(lastScrollPosition, viewport, rows), absoluteTolerance = 0.001)
        assertEquals((rows - viewport) / 2, windowedRowsTop(lastScrollPosition / 2, viewport, rows), absoluteTolerance = 0.001)
    }
}
