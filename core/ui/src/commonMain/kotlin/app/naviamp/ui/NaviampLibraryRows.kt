package app.naviamp.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

/** The key of a list position: its item, or the position itself while that is not loaded. */
internal fun NaviampLibraryCatalogUi.rowKey(index: Int): String = itemAt(index)?.id ?: "slot:$index"

/** The position of a loaded item, or -1. */
internal fun NaviampLibraryCatalogUi.loadedIndexOf(id: String?): Int =
    items.indexOfFirst { it.id == id }.let { if (it < 0) it else itemsStart + it }

/** A part of the list only, so an item that is not in it can still exist. */
internal val NaviampLibraryCatalogUi.isPartlyLoaded: Boolean get() = items.size < itemsTotal

/** The scrolling part of the phone's list or the TV's grid. */
internal class LibraryRowsLayout(
    /** Position and key of what is on screen. */
    val visible: () -> List<Pair<Int, Any>>,
    val firstVisibleIndex: () -> Int,
    val scrollOffset: () -> Int,
    val requestScroll: (index: Int, offset: Int) -> Unit,
)

internal fun LazyListState.libraryRows() = LibraryRowsLayout(
    visible = { layoutInfo.visibleItemsInfo.map { it.index to it.key } },
    firstVisibleIndex = { firstVisibleItemIndex },
    scrollOffset = { firstVisibleItemScrollOffset },
    requestScroll = ::requestScrollToItem,
)

internal fun LazyGridState.libraryRows() = LibraryRowsLayout(
    visible = { layoutInfo.visibleItemsInfo.map { it.index to it.key } },
    firstVisibleIndex = { firstVisibleItemIndex },
    scrollOffset = { firstVisibleItemScrollOffset },
    requestScroll = ::requestScrollToItem,
)

/** Tells Core which rows of Albums or Artists are on screen, so that it loads them. */
@Composable
internal fun ReportVisibleLibraryRows(
    view: NaviampLibraryView,
    catalog: NaviampLibraryCatalogUi,
    layout: LibraryRowsLayout,
    onShowRange: (NaviampLibraryView, Int, Int) -> Unit,
) {
    if (view == NaviampLibraryView.Songs || catalog.query.isNotBlank()) return
    val shown by rememberUpdatedState(catalog)
    val currentLayout by rememberUpdatedState(layout)
    val currentOnShowRange by rememberUpdatedState(onShowRange)
    LaunchedEffect(view) {
        snapshotFlow {
            val rows = currentLayout.visible().filter { it.first < shown.itemsTotal }
            when {
                rows.isEmpty() -> null
                // Laid out before the rows changed; the new layout follows.
                rows.any { (index, key) -> shown.rowKey(index) != key } -> null
                // Again when rows are missing at the same place, as after a change of the server.
                else -> Triple(rows.first().first, rows.last().first, rows.all { shown.itemAt(it.first) != null })
            }
        }.filterNotNull().collectLatest { (first, last) -> currentOnShowRange(view, first, last) }
    }
}

/** Keeps the first visible row where it is; by itself Compose finds a moved row only near its old position. */
@Composable
internal fun KeepFirstVisibleLibraryRow(
    view: NaviampLibraryView,
    catalog: NaviampLibraryCatalogUi,
    layout: LibraryRowsLayout,
    viewport: NaviampLibraryViewportState,
) {
    val isBrowsing = view != NaviampLibraryView.Songs && catalog.query.isBlank()
    // Runs before the new rows are laid out.
    DisposableEffect(view, isBrowsing, catalog.itemsStart, catalog.items) {
        if (viewport.wasBrowsing(view) && isBrowsing) {
            if (viewport.hasPendingRefresh(view, catalog.refreshGeneration)) {
                layout.requestScroll(0, 0)
            } else layout.visible().firstOrNull { it.first == layout.firstVisibleIndex() }?.let { (index, key) ->
                val moved = catalog.loadedIndexOf(key as? String)
                if (moved >= 0 && moved != index) layout.requestScroll(moved, layout.scrollOffset())
            }
        }
        viewport.recordBrowsing(view, isBrowsing)
        onDispose { }
    }
}

/** Waits until a row is there; false when it was scrolled away before. */
internal suspend fun awaitLibraryRow(isLoaded: () -> Boolean, isOnScreen: () -> Boolean): Boolean =
    snapshotFlow { isLoaded() to isOnScreen() }.first { (loaded, onScreen) -> loaded || !onScreen }.first

/** The focus stays on a row while the next one in the direction of the key is not loaded; a placeholder cannot take it. */
internal fun Modifier.awaitLibraryRowNextTo(index: Int, catalog: NaviampLibraryCatalogUi): Modifier = onPreviewKeyEvent { event ->
    val next = when (event.key) {
        Key.DirectionDown -> index + 1
        Key.DirectionUp -> index - 1
        Key.Tab -> if (event.isShiftPressed) index - 1 else index + 1
        else -> return@onPreviewKeyEvent false
    }
    event.type == KeyEventType.KeyDown && next in 0 until catalog.itemsTotal && catalog.itemAt(next) == null
}
