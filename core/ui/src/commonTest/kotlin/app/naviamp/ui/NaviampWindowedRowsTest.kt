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
}
