package app.naviamp.domain.library

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Loaded rows are contiguous: [items] stands at [start] in a list of [total]. */
data class LibraryListSlice<T>(val total: Int, val start: Int, val items: List<T>)

/**
 * Keeps the rows around the visible ones of a long list. Use it from one thread; when calls overlap, the newest one
 * wins.
 *
 * Every slice is read with one [load], never put together from two: the list can change in between, and an item that
 * moved would then be in the slice twice.
 */
class LibraryListPager<T>(
    private val pageSize: Int = 100,
    private val keptPages: Int = 5,
    private val load: suspend (offset: Int, limit: Int) -> LibraryListPage<T>,
) {
    private val keptRows = pageSize * keptPages
    private var slice: LibraryListSlice<T>? = null
    private var visible = 0..0
    private val visibleCount get() = visible.last - visible.first + 1
    private var newestCall = 0

    /** From the start of a [reload] until its rows, or those of a later call, have arrived. */
    private var isOutdated = false

    /**
     * The new slice, or null when what is loaded already covers the range with a page to spare. Also null when a newer
     * call came meanwhile. A call that fails or is cancelled leaves the last slice.
     */
    suspend fun show(first: Int, last: Int): LibraryListSlice<T>? {
        val call = ++newestCall
        val top = first.coerceAtLeast(0)
        visible = top..last.coerceIn(top, top + keptRows - 1)
        val loaded = slice
        if (loaded != null && !isOutdated && loaded.hasRowsToSpare()) return null
        // Opening a list and jumping in it should be quick; the neighbours come with the next scrolled row.
        val isNearby = loaded != null && visible.first < loaded.end && visible.last >= loaded.start
        val arrived = read(call, if (isNearby) keptRows else maxOf(pageSize, visibleCount))
        return arrived.takeIf { call == newestCall }
    }

    /**
     * Reads the current slice again, moved to [around] when given: the new position of the first visible row. When a
     * newer call came meanwhile, returns what is loaded by now. That can still be the old slice, when a newer [show]
     * has not arrived yet.
     */
    suspend fun reload(around: Int? = null): LibraryListSlice<T> {
        val call = ++newestCall
        if (around != null) visible = around.coerceAtLeast(0).let { it until it + visibleCount }
        isOutdated = true
        val loaded = slice
        // At least a page, because the list may have grown.
        val size = maxOf(pageSize, visibleCount, loaded?.items?.size ?: 0)
        val start = loaded?.takeIf { it.hasRowsToSpare() && visible.last < it.start + size }?.start
        val arrived = read(call, size, start ?: startAround(size))
        return if (call == newestCall) arrived else slice ?: arrived
    }

    fun clear() {
        newestCall++
        slice = null
        visible = 0..0
        isOutdated = false
    }

    /** Keeps what it read, unless a newer call came meanwhile. */
    private suspend fun read(call: Int, size: Int, start: Int = startAround(size)): LibraryListSlice<T> {
        var from = start
        while (true) {
            val page = load(from, size)
            // A cancelled caller does not get the slice, so it must not count as shown.
            currentCoroutineContext().ensureActive()
            val arrived = LibraryListSlice(page.total, page.offset, page.items)
            if (call != newestCall) return arrived
            val startOfLastRows = (page.total - size).coerceAtLeast(0)
            if (visible.last < page.total || from <= startOfLastRows) {
                slice = arrived
                isOutdated = false
                return arrived
            }
            // The list became shorter and ends above the visible rows: show its end.
            from = startOfLastRows
        }
    }

    private fun startAround(size: Int): Int = (visible.first - (size - visibleCount) / 2).coerceAtLeast(0)

    private fun LibraryListSlice<T>.hasRowsToSpare(): Boolean {
        val spare = minOf(pageSize, (keptRows - visibleCount) / 2)
        return start <= (visible.first - spare).coerceAtLeast(0) && end >= (visible.last + 1 + spare).coerceAtMost(total)
    }

    private val LibraryListSlice<T>.end: Int get() = start + items.size
}
