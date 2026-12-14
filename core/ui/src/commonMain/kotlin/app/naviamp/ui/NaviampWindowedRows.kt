package app.naviamp.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.semantics
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * The rows to build for the part of a fixed-pitch list between [visibleTopPx] and
 * [visibleBottomPx], measured from the top of the list. A margin of about one visible area on each
 * side keeps rows ready for the next scroll frame.
 */
internal fun windowedRowRange(
    visibleTopPx: Float,
    visibleBottomPx: Float,
    rowPitchPx: Int,
    count: Int,
): IntRange {
    if (count <= 0 || rowPitchPx <= 0 || visibleBottomPx <= visibleTopPx) return IntRange.EMPTY
    val firstVisible = floor(visibleTopPx / rowPitchPx).toInt()
    val lastVisible = ceil(visibleBottomPx / rowPitchPx).toInt() - 1
    val margin = (lastVisible - firstVisible + 1).coerceIn(WindowedRowsMinimumMargin, WindowedRowsMaximumMargin)
    val first = (firstVisible - margin).coerceAtLeast(0)
    val last = (lastVisible + margin).coerceAtMost(count - 1)
    return if (first > last) IntRange.EMPTY else first..last
}

/**
 * A list of [count] rows, each [rowPitchPx] tall, inside a scrolling parent. It takes the height of
 * the whole list but builds only the rows near the part the parent shows, so memory and layout cost
 * follow the viewport instead of the list length.
 *
 * A layout may not be taller than 16,777,215 px, and the parent has to fit this list plus whatever
 * else it scrolls. A list longer than [WindowedRowsMaximumHeightPx] therefore takes that height
 * and spreads its rows over it: the parent's scroll position selects the same fraction of the
 * rows, so both ends stay reachable and each scrolled pixel moves the rows by slightly more than
 * one pixel. Shorter lists scroll one to one.
 *
 * [row] must emit exactly one layout node. [pinnedIndex] stays built wherever it is, which keeps a
 * dragged row alive while the list scrolls under it. [rowOffsetPx] shifts a row from its slot and
 * is read during placement only. [onRowShiftPx] reports how far the rows sit from their natural
 * slots, which is zero until the list is taller than a layout may be; a caller that tracks a
 * position among the rows while the parent scrolls has to take its changes into account.
 */
@Composable
internal fun NaviampWindowedRows(
    count: Int,
    rowPitchPx: Int,
    key: (Int) -> Any,
    modifier: Modifier = Modifier,
    pinnedIndex: Int? = null,
    rowOffsetPx: (Int) -> Int = { 0 },
    onRowShiftPx: (Int) -> Unit = {},
    row: @Composable (Int) -> Unit,
) {
    val currentCount by rememberUpdatedState(count)
    val currentPitch by rememberUpdatedState(rowPitchPx)
    var nearViewport by remember { mutableStateOf(0 until WindowedRowsMinimumMargin) }
    // How far the rows sit from their natural slots so that the ones the scroll position selects
    // land in the visible part. Zero unless the list is taller than a layout may be.
    var rowShiftPx by remember { mutableStateOf(0) }
    val first = nearViewport.first.coerceAtLeast(0)
    val last = nearViewport.last.coerceAtMost(count - 1)
    val built = buildList {
        if (pinnedIndex != null && pinnedIndex in 0 until count && pinnedIndex < first) add(pinnedIndex)
        for (index in first..last) add(index)
        if (pinnedIndex != null && pinnedIndex in 0 until count && pinnedIndex > last) add(pinnedIndex)
    }
    Layout(
        modifier = modifier
            .semantics { collectionInfo = CollectionInfo(rowCount = count, columnCount = 1) }
            .onGloballyPositioned { coordinates ->
                val visible = coordinates.boundsInWindow()
                val top = coordinates.positionInWindow().y
                // Nothing of the list shows when it starts below the viewport; its first rows are
                // the ones that scroll in next.
                if (visible.isEmpty) {
                    nearViewport = 0 until WindowedRowsMinimumMargin
                    rowShiftPx = 0
                    onRowShiftPx(0)
                } else {
                    val visibleTop = (visible.top - top).toDouble()
                    val visibleHeight = (visible.bottom - visible.top).toDouble()
                    val rowsTop = windowedRowsTop(
                        visibleTopPx = visibleTop,
                        visibleHeightPx = visibleHeight,
                        rowsHeightPx = currentPitch.toLong() * currentCount,
                    )
                    rowShiftPx = (visibleTop - rowsTop).roundToInt()
                    onRowShiftPx(rowShiftPx)
                    nearViewport = windowedRowRange(
                        rowsTop.toFloat(),
                        (rowsTop + visibleHeight).toFloat(),
                        currentPitch,
                        currentCount,
                    )
                }
            },
        content = { built.forEach { index -> key(key(index)) { row(index) } } },
    ) { measurables, constraints ->
        val rowConstraints = constraints.copy(minHeight = 0, maxHeight = rowPitchPx)
        val placeables = measurables.map { it.measure(rowConstraints) }
        val height = (rowPitchPx.toLong() * count).coerceAtMost(WindowedRowsMaximumHeightPx).toInt()
        layout(constraints.maxWidth, height) {
            val shift = rowShiftPx
            placeables.forEachIndexed { slot, placeable ->
                val index = built[slot]
                placeable.placeRelative(0, (index.toLong() * rowPitchPx + shift).toInt() + rowOffsetPx(index))
            }
        }
    }
}

/**
 * Where the visible part starts among the rows, measured from the first row, given where it starts
 * in the list's own layout. The two agree until the rows are taller than the layout may be; then
 * the layout's scroll range is stretched over the rows' range.
 */
internal fun windowedRowsTop(visibleTopPx: Double, visibleHeightPx: Double, rowsHeightPx: Long): Double {
    val layoutHeight = WindowedRowsMaximumHeightPx.toDouble()
    if (rowsHeightPx <= WindowedRowsMaximumHeightPx || layoutHeight <= visibleHeightPx) return visibleTopPx
    return visibleTopPx * (rowsHeightPx - visibleHeightPx) / (layoutHeight - visibleHeightPx)
}

private const val WindowedRowsMinimumMargin = 12
private const val WindowedRowsMaximumMargin = 40

/** Below the 16,777,215 px a layout may be, leaving room for what the parent scrolls with the list. */
internal const val WindowedRowsMaximumHeightPx = 16_000_000L
