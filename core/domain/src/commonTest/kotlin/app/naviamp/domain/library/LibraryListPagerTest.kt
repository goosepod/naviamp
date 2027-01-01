package app.naviamp.domain.library

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest

class LibraryListPagerTest {
    private var rows = (0 until 15_000).toList()
    private val loads = mutableListOf<Pair<Int, Int>>()
    private var beforeAnswer: suspend (offset: Int) -> Unit = {}
    private val pager = LibraryListPager { offset, limit ->
        loads += offset to limit
        val page = LibraryListPage(rows.size, offset, rows.drop(offset).take(limit))
        beforeAnswer(offset)
        page
    }

    @Test
    fun openingLoadsOnePage() = runTest {
        listOf(1, 100, 101, 15_000).forEach { total ->
            rows = (0 until total).toList()
            pager.clear()
            loads.clear()
            assertEquals(LibraryListSlice(total, 0, rows.take(100)), pager.show(0, 12))
            assertEquals(listOf(0 to 100), loads)
        }
    }

    @Test
    fun scrollingKeepsAtMost500RowsAndLoadsSeldom() = runTest {
        var slice = pager.show(0, 12)!!
        val firsts = (1..14_987) + (14_986 downTo 0)
        firsts.forEach { first ->
            // Rows that are loaded in time are never seen as placeholders.
            assertTrue(first >= slice.start && first + 12 < slice.start + slice.items.size, "$first")
            pager.show(first, first + 12)?.let { slice = it }
            assertTrue(slice.items.size <= 500, "$first")
            assertEquals(rows.subList(slice.start, slice.start + slice.items.size), slice.items)
        }
        assertEquals(0, slice.start)
        assertTrue(loads.size < firsts.count() / 100, "${loads.size} loads")
    }

    @Test
    fun loadedRowsAreNotLoadedAgain() = runTest {
        pager.show(0, 12)
        assertNotNull(pager.show(1, 13))
        loads.clear()
        (0..300).forEach { assertNull(pager.show(it, it + 12), "$it") }
        assertEquals(emptyList(), loads)
    }

    @Test
    fun aJumpLoadsOnePageAroundTheTarget() = runTest {
        pager.show(0, 12)
        pager.show(1, 13)
        loads.clear()

        val slice = pager.show(9_000, 9_011)

        assertEquals(LibraryListSlice(15_000, 8_956, (8_956 until 9_056).toList()), slice)
        assertEquals(listOf(8_956 to 100), loads)
        // The end is a jump like any other.
        assertEquals(14_999, pager.show(14_988, 14_999)!!.items.last())
    }

    @Test
    fun aScreenWithMoreRowsThanAPageIsCovered() = runTest {
        listOf(0..249, 2_000..2_249, 7_000..7_499).forEach { visible ->
            val slice = pager.show(visible.first, visible.last)!!
            assertTrue(slice.items.containsAll(visible.toList()), "$visible")
            pager.show(visible.first, visible.last)
            assertNull(pager.show(visible.first, visible.last), "$visible")
        }
        // No screen shows this many. The start of the range counts then.
        assertEquals((100 until 600).toList(), pager.show(100, 5_000)!!.items)
    }

    @Test
    fun aListThatBecameShorterEndsInRange() = runTest {
        pager.show(14_980, 14_999)
        rows = (0 until 9_000).toList()
        assertEquals(LibraryListSlice(9_000, 8_900, rows.takeLast(100)), pager.reload())
        pager.show(8_980, 8_999)

        rows = (0 until 40).toList()
        assertEquals(LibraryListSlice(40, 0, rows), pager.show(8_000, 8_010))
        assertNull(pager.show(28, 39))
    }

    @Test
    fun anEmptyList() = runTest {
        rows = emptyList()
        val empty = LibraryListSlice(0, 0, emptyList<Int>())
        assertEquals(empty, pager.show(0, 0))
        assertNull(pager.show(0, 0))
        assertEquals(empty, pager.reload())

        rows = listOf(1, 2)
        assertEquals(LibraryListSlice(2, 0, rows), pager.reload())
        rows = emptyList()
        // What is loaded still ends the list; only a reload finds out that nothing is left.
        assertNull(pager.show(5_000, 5_010))
        assertEquals(empty, pager.reload())
    }

    /** The first pages of a refresh arrive while the user looks at the start of the list. */
    @Test
    fun aReloadShowsAListThatGrows() = runTest {
        rows = (0 until 40).toList()
        pager.show(0, 12)
        rows = (0 until 240).toList()
        assertEquals(LibraryListSlice(240, 0, rows.take(100)), pager.reload())
    }

    @Test
    fun aReloadReadsTheSameRowsAgain() = runTest {
        pager.show(9_000, 9_011)
        val before = pager.show(9_001, 9_012)!!
        pager.show(9_100, 9_111)
        rows = rows.map { it * 2 }

        assertEquals(before.copy(items = before.items.map { it * 2 }), pager.reload())
        assertNull(pager.show(9_100, 9_111))
    }

    @Test
    fun aReloadFollowsTheFirstVisibleRow() = runTest {
        pager.show(9_000, 9_011)
        pager.show(9_001, 9_012)
        rows = List(3_000) { -1 } + rows

        val slice = pager.reload(around = 12_001)

        assertEquals(500, slice.items.size)
        assertEquals((9_001..9_012).toList(), slice.items.drop(12_001 - slice.start).take(12))
        assertNull(pager.show(12_001, 12_012))
    }

    @Test
    fun aReloadFollowsARowBeyondTheOldEnd() = runTest {
        rows = (0 until 300).toList()
        pager.show(280, 299)
        pager.show(279, 298)
        rows = List(1_000) { -1 } + rows
        val slice = pager.reload(around = 1_279)
        assertEquals((279..298).toList(), slice.items.drop(1_279 - slice.start).take(20))
    }

    @Test
    fun aNewerShowWins() = runTest {
        pager.show(0, 12)
        val gate = CompletableDeferred<Unit>()
        beforeAnswer = { offset -> if (offset in 4_000..6_000) gate.await() }
        val slow = async(start = CoroutineStart.UNDISPATCHED) { pager.show(5_000, 5_012) }

        val fast = pager.show(9_000, 9_012)
        gate.complete(Unit)

        assertNull(slow.await())
        assertEquals(fast, pager.reload())
    }

    /** The user is back where rows are loaded before the jump arrived. */
    @Test
    fun aNewerShowThatNeedsNothingWinsToo() = runTest {
        pager.show(0, 12)
        val loaded = pager.show(1, 13)
        val gate = CompletableDeferred<Unit>()
        beforeAnswer = { gate.await() }
        val slow = async(start = CoroutineStart.UNDISPATCHED) { pager.show(5_000, 5_012) }

        assertNull(pager.show(2, 14))
        gate.complete(Unit)

        assertNull(slow.await())
        assertEquals(loaded, pager.reload())
    }

    @Test
    fun aShowDuringAReloadBringsTheNewRows() = runTest {
        pager.show(0, 12)
        pager.show(1, 13)
        val gate = CompletableDeferred<Unit>()
        beforeAnswer = { gate.await() }
        val reload = async(start = CoroutineStart.UNDISPATCHED) { pager.reload() }
        beforeAnswer = {}
        rows = rows.map { it + 1 }

        val shown = pager.show(2, 14)
        assertEquals(rows.take(500), shown?.items)
        gate.complete(Unit)

        assertEquals(shown, reload.await())
        assertNull(pager.show(2, 14))
    }

    @Test
    fun aReloadDuringAJumpReadsTheTarget() = runTest {
        pager.show(0, 12)
        val gate = CompletableDeferred<Unit>()
        beforeAnswer = { gate.await() }
        val jump = async(start = CoroutineStart.UNDISPATCHED) { pager.show(5_000, 5_012) }
        beforeAnswer = {}

        assertTrue(pager.reload().items.containsAll((5_000..5_012).toList()))
        gate.complete(Unit)
        assertNull(jump.await())
    }

    @Test
    fun aFailedOrCancelledLoadLeavesTheLastSlice() = runTest {
        pager.show(0, 12)
        val loaded = pager.show(1, 13)
        beforeAnswer = { error("Unreadable") }
        assertFailsWith<IllegalStateException> { pager.show(5_000, 5_012) }
        beforeAnswer = {}
        assertNull(pager.show(1, 13))

        // A load that answers in spite of the cancellation counts as little.
        lateinit var jump: Deferred<LibraryListSlice<Int>?>
        beforeAnswer = { jump.cancel() }
        jump = async { pager.show(5_000, 5_012) }
        jump.join()
        beforeAnswer = {}
        assertNull(pager.show(2, 14))
        assertEquals(loaded, pager.reload())
    }

    /** Otherwise old rows would stay after the last page of a refresh. */
    @Test
    fun afterAFailedReloadTheNextShowReads() = runTest {
        pager.show(0, 12)
        pager.show(1, 13)
        rows = rows.map { it + 1 }
        beforeAnswer = { error("Unreadable") }
        assertFailsWith<IllegalStateException> { pager.reload() }
        beforeAnswer = {}
        assertEquals(rows.take(500), pager.show(1, 13)?.items)
    }

    @Test
    fun aClearedPagerForgetsEverything() = runTest {
        pager.show(9_000, 9_012)
        val gate = CompletableDeferred<Unit>()
        beforeAnswer = { gate.await() }
        val slow = async(start = CoroutineStart.UNDISPATCHED) { pager.show(5_000, 5_012) }
        pager.clear()
        gate.complete(Unit)
        assertNull(slow.await())
        assertEquals(LibraryListSlice(15_000, 0, rows.take(100)), pager.reload())
    }
}
