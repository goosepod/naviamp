package app.naviamp.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

/** The key of a list position: its item, or the position itself while that is neither loaded nor [kept]. */
internal fun NaviampLibraryCatalogUi.rowKey(index: Int, kept: KeptLibraryRow? = null): String =
    (itemAt(index) ?: kept?.itemAt(index))?.id ?: "slot:$index"

/** An item that stays on the page although it is not loaded. */
internal class KeptLibraryRow(val index: Int, private val item: SharedMediaItemUi) {
    fun itemAt(index: Int): SharedMediaItemUi? = item.takeIf { index == this.index }
}

/**
 * The row with the focus, which stays on the page when the loaded rows move away from it, as after a jump to a letter.
 * As a placeholder it would have another key, and the focus would be lost with its content.
 */
internal class FocusedLibraryRow {
    private var focusedId by mutableStateOf<String?>(null)
    private var last: KeptLibraryRow? = null

    /** Of the rows on the page by position, without the placeholders. */
    val requesters = mutableMapOf<Int, FocusRequester>()

    fun onFocusChanged(index: Int, item: SharedMediaItemUi, hasFocus: Boolean) {
        if (hasFocus) {
            last = KeptLibraryRow(index, item)
            focusedId = item.id
        } else if (focusedId == item.id) focusedId = null
    }

    /** The row in its last place, or null while [catalog] has it or another item in that place. */
    fun keptIn(catalog: NaviampLibraryCatalogUi): KeptLibraryRow? {
        val index = catalog.loadedIndexOf(focusedId ?: return null)
        if (index >= 0) last = KeptLibraryRow(index, catalog.items[index - catalog.itemsStart])
        return last?.takeIf { index < 0 && it.index < catalog.itemsTotal && catalog.itemAt(it.index) == null }
    }
}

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
    kept: KeptLibraryRow? = null,
) {
    if (view == NaviampLibraryView.Songs || catalog.query.isNotBlank()) return
    val shown by rememberUpdatedState(catalog)
    val currentKept by rememberUpdatedState(kept)
    val currentLayout by rememberUpdatedState(layout)
    val currentOnShowRange by rememberUpdatedState(onShowRange)
    LaunchedEffect(view) {
        snapshotFlow {
            val rows = currentLayout.visible().filter { it.first < shown.itemsTotal }
            when {
                rows.isEmpty() -> null
                // Laid out before the rows changed; the new layout follows.
                rows.any { (index, key) -> shown.rowKey(index, currentKept) != key } -> null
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

/**
 * The focus stays on a row while the next one in the direction of the key is not loaded; a placeholder cannot take it.
 * From a row that is off screen the focus goes to the first one shown. By itself it would go to the row's menu, and the
 * list would scroll all the way back to it. The keys that click do nothing there, as nobody sees what they would open.
 */
internal fun Modifier.moveFocusFromLibraryRow(
    index: Int,
    catalog: NaviampLibraryCatalogUi,
    layout: LibraryRowsLayout,
    requesters: Map<Int, FocusRequester>,
): Modifier = onPreviewKeyEvent { event ->
    val visible = layout.visible()
    val isOffScreen = visible.isNotEmpty() && visible.none { it.first == index }
    // Releasing such a key is what clicks.
    if (isOffScreen && event.key in ClickKeys) return@onPreviewKeyEvent true
    if (event.key !in MoveKeys || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
    if (isOffScreen) {
        requesters[visible.first().first]?.requestFocus()
        return@onPreviewKeyEvent true
    }
    val next = when (event.key) {
        Key.DirectionDown -> index + 1
        Key.DirectionUp -> index - 1
        Key.Tab -> if (event.isShiftPressed) index - 1 else index + 1
        else -> return@onPreviewKeyEvent false
    }
    next in 0 until catalog.itemsTotal && catalog.itemAt(next) == null
}

private val MoveKeys = setOf(Key.DirectionDown, Key.DirectionUp, Key.DirectionLeft, Key.DirectionRight, Key.Tab)
private val ClickKeys = setOf(Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.DirectionCenter)
