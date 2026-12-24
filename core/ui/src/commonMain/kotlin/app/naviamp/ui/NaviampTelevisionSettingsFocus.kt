package app.naviamp.ui

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlinx.coroutines.flow.collectLatest

/** One focusable row of the TV sheet. [instance] tells apart the rows that stand for the same setting. */
internal data class TelevisionSettingsRowKey(val id: NaviampSettingId, val instance: String = "")

/**
 * The setting to focus: [wanted] while it is [visible], otherwise the one now nearest the place it had,
 * [previousIndex]. Null when nothing is visible, so that the sheet returns to the parent page.
 */
internal fun televisionSettingsFocusTarget(
    wanted: NaviampSettingId?,
    visible: List<NaviampSettingId>,
    previousIndex: Int,
): NaviampSettingId? = if (wanted != null && wanted in visible) {
    wanted
} else {
    visible.getOrNull(previousIndex.coerceIn(0, visible.lastIndex.coerceAtLeast(0)))
}

/** Where focus was on one page of the sheet, kept while pages above it are open. */
internal class TelevisionSettingsPageFocus(var wanted: TelevisionSettingsRowKey? = null) {
    val list = LazyListState()
    /** The row that holds focus now. Observed, so that a page notices when nothing does. */
    var focused: TelevisionSettingsRowKey? by mutableStateOf(null)

    /** The rows that can take focus now, top to bottom. */
    var rows: List<TelevisionSettingsRowKey> = emptyList()
    private var index = 0
    private val requesters = mutableMapOf<TelevisionSettingsRowKey, FocusRequester>()

    fun requester(key: TelevisionSettingsRowKey): FocusRequester = requesters.getOrPut(key) { FocusRequester() }

    /** [key] is the row to come back to. */
    fun remember(key: TelevisionSettingsRowKey) {
        wanted = key
        rows.indexOf(key).takeIf { it >= 0 }?.let { index = it }
    }

    fun onFocus(key: TelevisionSettingsRowKey, hasFocus: Boolean) {
        if (hasFocus) {
            focused = key
            remember(key)
        } else if (focused == key) {
            focused = null
        }
    }

    fun target(): TelevisionSettingsRowKey? {
        val id = televisionSettingsFocusTarget(wanted?.id, rows.map { it.id }, index) ?: return null
        wanted?.takeIf { it.id == id && it in rows }?.let { return it }
        return rows.indices.filter { rows[it].id == id }.minByOrNull { abs(it - index) }?.let(rows::get)
    }
}

/** Marks each item of a page, ahead of its key. */
internal const val TelevisionSettingsItemTag = "television-item:"

internal class TelevisionSettingsItem(
    val key: String,
    val rows: List<TelevisionSettingsRowKey>,
    val content: @Composable () -> Unit,
)

/** Collects the items of one page, so that the rows that can take focus are known before they are composed. */
internal class TelevisionSettingsRows(private val focus: TelevisionSettingsPageFocus) {
    val items = mutableListOf<TelevisionSettingsItem>()

    /**
     * A row that stands for the setting [id]. [content] puts the modifier on the control, or on the container of
     * the controls. A row that cannot take focus, such as information or a disabled action, is not [focusable].
     * [anchored] is false for rows that are not settings.
     */
    fun row(
        id: NaviampSettingId,
        instance: String = "",
        focusable: Boolean = true,
        anchored: Boolean = true,
        content: @Composable (Modifier) -> Unit,
    ) {
        val key = TelevisionSettingsRowKey(id, instance)
        items += TelevisionSettingsItem("${id.value}:$instance", listOfNotNull(key.takeIf { focusable })) {
            content(modifier(key, anchored))
        }
    }

    /** One item that holds several settings, each with whether it can take focus now. */
    fun group(
        key: String,
        settings: List<Pair<NaviampSettingId, Boolean>>,
        content: @Composable ((NaviampSettingId) -> Modifier) -> Unit,
    ) {
        val rows = settings.filter { it.second }.map { TelevisionSettingsRowKey(it.first) }
        items += TelevisionSettingsItem(key, rows) {
            content { id -> modifier(TelevisionSettingsRowKey(id), anchored = true) }
        }
    }

    /** A heading, divider or other content that stands for no setting. */
    fun plain(key: String, content: @Composable () -> Unit) {
        items += TelevisionSettingsItem(key, emptyList(), content)
    }

    private fun modifier(key: TelevisionSettingsRowKey, anchored: Boolean): Modifier = Modifier
        .focusRequester(focus.requester(key))
        .onFocusChanged { focus.onFocus(key, it.hasFocus) }
        .then(if (anchored) Modifier.naviampSettingAnchor(key.id) else Modifier.testTag(key.id.value))
}

/** Whether a dialog is open above the sheet; it owns focus, so no row may ask for it. */
internal val LocalTelevisionSettingsDialogOpen = compositionLocalOf<() -> Boolean> { { false } }

/**
 * The list of one page. Whenever no row has focus, whether the page was just shown, its rows changed, or the
 * focused control went away inside a row that stayed, focus goes back to the row [focus] remembers, scrolled
 * into view first. A row that still holds focus when the rows change is scrolled back into view.
 */
@Composable
internal fun TelevisionSettingsList(focus: TelevisionSettingsPageFocus, build: TelevisionSettingsRows.() -> Unit) {
    val items = TelevisionSettingsRows(focus).apply(build).items
    val rows = items.flatMap { it.rows }
    focus.rows = rows
    DisposableEffect(focus) { onDispose { focus.focused = null } }
    val currentItems by rememberUpdatedState(items)
    val dialogOpen by rememberUpdatedState(LocalTelevisionSettingsDialogOpen.current)
    val textInputs = LocalNaviampTextInputFocusRegistry.current
    LaunchedEffect(focus, rows) {
        var rowsChanged = true
        snapshotFlow { (focus.focused == null) to (dialogOpen() || textInputs.hasFocusedTextInput) }
            .collectLatest { (_, ownedElsewhere) ->
                if (ownedElsewhere) return@collectLatest
                // Rows and controls that just left or joined the page settle first.
                withFrameNanos { }
                val held = focus.focused?.takeIf { it in rows }
                if (held == null) {
                    rowsChanged = false
                    focus.restore(rows, currentItems)
                } else if (rowsChanged) {
                    // A row that moved, such as after a cancelled Home move, may now be off screen.
                    focus.remember(held)
                    focus.list.bringTelevisionItemIntoView(currentItems.indexOfFirst { held in it.rows })
                    rowsChanged = false
                }
            }
    }
    LazyColumn(
        state = focus.list,
        verticalArrangement = Arrangement.spacedBy(7.dp),
        contentPadding = PaddingValues(TelevisionSettingsFocusOverflow),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(items, key = { it.key }) { item ->
            Box(Modifier.testTag(TelevisionSettingsItemTag + item.key)) { item.content() }
        }
    }
}

/**
 * Focuses the remembered row, which moves focus to another of its controls if the one that had it is gone, or
 * else the nearest row that will take it. Stops as soon as something has focus, so a move by the user wins.
 */
private suspend fun TelevisionSettingsPageFocus.restore(
    rows: List<TelevisionSettingsRowKey>,
    items: List<TelevisionSettingsItem>,
) {
    val target = target() ?: return
    val from = rows.indexOf(target)
    for (key in rows.indices.sortedBy { abs(it - from) }.map(rows::get)) {
        list.bringTelevisionItemIntoView(items.indexOfFirst { key in it.rows })
        withFrameNanos { }
        if (focused != null) return
        requester(key).requestFocus()
        if (focused != null) return
    }
}

/**
 * Leaves the scroll position alone when the item is already on screen, and otherwise scrolls only as far as it
 * takes, so that what stands above a row lower down stays in sight.
 */
private suspend fun LazyListState.bringTelevisionItemIntoView(index: Int) {
    val viewportEnd = layoutInfo.viewportEndOffset
    fun shown() = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
    val before = shown()
    if (before != null && (before.size > viewportEnd || (before.offset >= 0 && before.offset + before.size <= viewportEnd))) {
        return
    }
    val below = index > firstVisibleItemIndex
    scrollToItem(index)
    if (below) shown()?.let { scrollBy((it.size - viewportEnd + layoutInfo.afterContentPadding).toFloat().coerceAtMost(0f)) }
}

private val TelevisionSettingsFocusOverflow = 12.dp
