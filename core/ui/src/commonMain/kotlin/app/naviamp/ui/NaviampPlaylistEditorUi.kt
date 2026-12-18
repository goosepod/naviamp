package app.naviamp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.naviamp.domain.settings.TrackSwipeAction
import app.naviamp.domain.settings.PlaylistEditSwipeActions
import kotlinx.coroutines.launch
import androidx.compose.runtime.withFrameNanos
import app.naviamp.ui.generated.resources.*
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

fun <T> applyPlaylistEditTrackAction(
    tracks: List<T>,
    index: Int,
    action: TrackSwipeAction,
): List<T> {
    if (index !in tracks.indices || action == TrackSwipeAction.None) return tracks
    return when (action) {
        TrackSwipeAction.Remove -> tracks.filterIndexed { itemIndex, _ -> itemIndex != index }
        TrackSwipeAction.MoveUp -> tracks.moveItem(index, (index - 1).coerceAtLeast(0))
        TrackSwipeAction.MoveDown -> tracks.moveItem(index, (index + 1).coerceAtMost(tracks.lastIndex))
        TrackSwipeAction.MoveToTop -> tracks.moveItem(index, 0)
        TrackSwipeAction.MoveToBottom -> tracks.moveItem(index, tracks.lastIndex)
        else -> tracks
    }
}

private fun <T> List<T>.moveItem(fromIndex: Int, toIndex: Int): List<T> {
    if (fromIndex == toIndex) return this
    return toMutableList().apply {
        val item = removeAt(fromIndex)
        add(toIndex, item)
    }
}

fun playlistDragTargetIndex(
    fromIndex: Int,
    dragOffsetY: Float,
    rowStepPx: Float,
    lastIndex: Int,
): Int = if (rowStepPx <= 0f || lastIndex < 0) {
    fromIndex
} else {
    (fromIndex + (dragOffsetY / rowStepPx).roundToInt()).coerceIn(0, lastIndex)
}

/**
 * How far a dragged row is from its slot, measured among the rows. [dragOffsetY] is how far it has
 * moved on screen plus how far the page scrolled; the rows themselves moved by the change in
 * [rowShiftPx] less than that scroll.
 */
fun playlistDragRowOffset(dragOffsetY: Float, rowShiftPx: Int, dragStartRowShiftPx: Int): Float =
    dragOffsetY - (rowShiftPx - dragStartRowShiftPx)

fun playlistDragGapOffset(
    rowIndex: Int,
    fromIndex: Int,
    targetIndex: Int,
    rowStepPx: Float,
): Float = when {
    targetIndex > fromIndex && rowIndex in (fromIndex + 1)..targetIndex -> -rowStepPx
    targetIndex < fromIndex && rowIndex in targetIndex until fromIndex -> rowStepPx
    else -> 0f
}

private data class PlaylistManagementEntry(
    val key: String,
    val track: SharedTrackRowUi,
)

internal fun playlistManagementRowStepPx(
    density: Float,
    fontScale: Float,
): Float = maxOf(
    PlaylistManagementMinimumRowStep.value * density,
    (PlaylistTrackTitleLineHeight.value + PlaylistTrackSubtitleLineHeight.value) * density * fontScale +
        PlaylistManagementVerticalPadding.value * 2f * density,
)

/**
 * Distance between the tops of consecutive rows in a playlist that is not being edited. Every row
 * has this pitch whether or not its track has a subtitle, so the list can place a row without
 * building the rows before it.
 */
internal fun playlistReadOnlyRowPitch(fontScale: Float): Dp = maxOf(
    PlaylistReadOnlyRowMenuSize.value,
    (PlaylistTrackTitleLineHeight.value + PlaylistTrackSubtitleLineHeight.value) * fontScale,
).dp + PlaylistReadOnlyRowVerticalPadding * 2 + PlaylistReadOnlyRowSpacing

internal val PlaylistReadOnlyRowVerticalPadding = 5.dp
internal val PlaylistReadOnlyRowSpacing = 2.dp
private val PlaylistReadOnlyRowMenuSize = 28.dp

internal fun playlistTrackSubtitle(track: SharedTrackRowUi): String? =
    track.subtitle.trim().takeIf(String::isNotEmpty)

@Composable
fun StandardPlaylistEditorDialog(
    colors: NaviampColors,
    playlistName: String,
    initialTracks: List<SharedTrackRowUi>,
    onDismissRequest: () -> Unit,
    onSave: suspend (List<SharedTrackRowUi>) -> Unit,
) {
    var tracks by remember(initialTracks) { mutableStateOf(initialTracks) }
    var undoTracks by remember(initialTracks) { mutableStateOf<List<SharedTrackRowUi>?>(null) }
    var saving by remember(initialTracks) { mutableStateOf(false) }
    var errorMessage by remember(initialTracks) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val trackNumberWidth = trackNumberColumnWidth(tracks.size)
    val updateFailedMessage = stringResource(Res.string.ui2_playlist_update_failed)

    fun apply(index: Int, action: TrackSwipeAction) {
        val updated = applyPlaylistEditTrackAction(tracks, index, action)
        if (updated != tracks) {
            undoTracks = tracks
            tracks = updated
            errorMessage = null
        }
    }

    NaviampPopupPresence()

    NaviampAlertDialog(
        onDismissRequest = { if (!saving) onDismissRequest() },
        title = { Text(stringResource(Res.string.ui2_edit_playlist_title, playlistName)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(pluralStringResource(Res.plurals.tv_track_count, tracks.size, tracks.size), color = colors.secondaryText, fontSize = 12.sp)
                    TextButton(
                        enabled = undoTracks != null && !saving,
                        onClick = {
                            undoTracks?.let { previous ->
                                val current = tracks
                                tracks = previous
                                undoTracks = current
                            }
                        },
                    ) {
                        Text(stringResource(Res.string.queue_undo_action))
                    }
                }
                errorMessage?.let { message ->
                    Text(message, color = colors.secondaryText, fontSize = 12.sp)
                }
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    itemsIndexed(tracks, key = { index, track -> "${track.id}:$index" }) { index, track ->
                        val swipeSettings = LocalTrackSwipeSettings.current
                        SwipeActionContainer(
                            swipeRight = playlistEditSwipeVisual(swipeSettings.playlistEditRight) { action ->
                                apply(index, action)
                            },
                            swipeLeft = playlistEditSwipeVisual(swipeSettings.playlistEditLeft) { action ->
                                apply(index, action)
                            },
                        ) { swipeModifier ->
                            Column(
                                modifier = swipeModifier
                                    .fillMaxWidth()
                                    .background(colors.controlSurface)
                                    .padding(vertical = 2.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    TrackNumberColumn(
                                        number = index + 1,
                                        width = trackNumberWidth,
                                        color = colors.mutedText,
                                    )
                                    PlaylistTrackIdentity(track = track, colors = colors, modifier = Modifier.weight(1f))
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    PlaylistEditIconButton(NaviampIcons.MoveToTop, stringResource(Res.string.playlist_item_move_top), index > 0) {
                                        apply(index, TrackSwipeAction.MoveToTop)
                                    }
                                    PlaylistEditIconButton(NaviampIcons.ChevronUp, stringResource(Res.string.home_settings_move_up), index > 0) {
                                        apply(index, TrackSwipeAction.MoveUp)
                                    }
                                    PlaylistEditIconButton(NaviampIcons.ChevronDown, stringResource(Res.string.home_settings_move_down), index < tracks.lastIndex) {
                                        apply(index, TrackSwipeAction.MoveDown)
                                    }
                                    PlaylistEditIconButton(NaviampIcons.MoveToBottom, stringResource(Res.string.playlist_item_move_bottom), index < tracks.lastIndex) {
                                        apply(index, TrackSwipeAction.MoveToBottom)
                                    }
                                    PlaylistEditIconButton(NaviampIcons.Trash, stringResource(Res.string.mix_remove), true) {
                                        apply(index, TrackSwipeAction.Remove)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                modifier = Modifier.testTag(StandardPlaylistSaveTestTag),
                enabled = !saving && tracks != initialTracks,
                onClick = {
                    saving = true
                    errorMessage = null
                    scope.launch {
                        try {
                            onSave(tracks)
                            onDismissRequest()
                        } catch (error: Throwable) {
                            errorMessage = error.message ?: updateFailedMessage
                        } finally {
                            saving = false
                        }
                    }
                },
            ) {
                Text(stringResource(if (saving) Res.string.smart_playlist_saving else Res.string.common_save))
            }
        },
        dismissButton = {
            TextButton(enabled = !saving, onClick = onDismissRequest) {
                Text(stringResource(Res.string.common_cancel))
            }
        },
        containerColor = colors.controlSurface,
        titleContentColor = colors.primaryText,
        textContentColor = colors.secondaryText,
    )
}

@Composable
fun StandardPlaylistManagementList(
    colors: NaviampColors,
    initialTracks: List<SharedTrackRowUi>,
    onTrackSelected: (SharedTrackRowUi) -> Unit,
    onSave: suspend (List<SharedTrackRowUi>) -> Unit,
    externallyDisplayedStatus: String? = null,
    scrollState: ScrollState? = null,
    dragViewportTop: Float = 0f,
    dragViewportBottom: Float = Float.POSITIVE_INFINITY,
    onTrackAction: (SharedTrackRowActionRequest) -> Unit = {},
    capabilities: PlaylistTrackCapabilities = PlaylistTrackCapabilities(),
    playlistChoices: List<NaviampPlaylistChoiceUi> = emptyList(),
    onSaveWithBaseline: (suspend (List<SharedTrackRowUi>, List<SharedTrackRowUi>) -> Unit)? = null,
) {
    val initialTrackIds = initialTracks.map { it.id }
    val currentTracksById = initialTracks.associateBy { it.id }
    var entries by remember(initialTrackIds) {
        mutableStateOf(initialTracks.mapIndexed { index, track ->
            PlaylistManagementEntry(key = "$index:${track.id}", track = track)
        })
    }
    var savedTracks by remember(initialTrackIds) { mutableStateOf(initialTracks) }
    var undoEntries by remember(initialTrackIds) { mutableStateOf<List<PlaylistManagementEntry>?>(null) }
    var saving by remember(initialTrackIds) { mutableStateOf(false) }
    var errorMessage by remember(initialTrackIds) { mutableStateOf<String?>(null) }
    var positionEntryKey by remember(initialTrackIds) { mutableStateOf<String?>(null) }
    var draggingIndex by remember(initialTrackIds) { mutableStateOf<Int?>(null) }
    var dragOffsetY by remember { mutableStateOf(0f) }
    var dragPointerY by remember { mutableStateOf(Float.NaN) }
    // Where the list has put its rows relative to their natural slots, now and when the drag began.
    var rowShiftPx by remember { mutableStateOf(0) }
    var dragStartRowShiftPx by remember { mutableStateOf(0) }
    // dragOffsetY follows the pointer on screen. Among the rows the dragged one has also travelled
    // by however far the list moved them under it, which is more than it scrolled in a list taller
    // than a layout may be.
    fun dragRowOffsetY() = playlistDragRowOffset(dragOffsetY, rowShiftPx, dragStartRowShiftPx)
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val autoScrollEdgePx = with(density) { PlaylistDragAutoScrollEdge.toPx() }
    val minimumAutoScrollPx = with(density) { PlaylistDragMinimumAutoScroll.toPx() }
    val maximumAutoScrollPx = with(density) { PlaylistDragMaximumAutoScroll.toPx() }
    val rowStepPx = playlistManagementRowStepPx(density.density, density.fontScale)
    val trackNumberWidth = trackNumberColumnWidth(entries.size)
    val updateFailedMessage = stringResource(Res.string.ui2_playlist_update_failed)
    val dragTargetIndex = draggingIndex?.let { fromIndex ->
        playlistDragTargetIndex(fromIndex, dragRowOffsetY(), rowStepPx, entries.lastIndex)
    }
    val autoScrollDelta = when {
        draggingIndex == null ||
            dragPointerY.isNaN() ||
            dragViewportBottom <= dragViewportTop ||
            scrollState == null -> 0f
        dragPointerY < dragViewportTop + autoScrollEdgePx -> {
            val proximity = ((dragViewportTop + autoScrollEdgePx - dragPointerY) / autoScrollEdgePx)
                .coerceIn(0f, 1f)
            -(minimumAutoScrollPx + (maximumAutoScrollPx - minimumAutoScrollPx) * proximity)
        }
        dragPointerY > dragViewportBottom - autoScrollEdgePx -> {
            val proximity = ((dragPointerY - (dragViewportBottom - autoScrollEdgePx)) / autoScrollEdgePx)
                .coerceIn(0f, 1f)
            minimumAutoScrollPx + (maximumAutoScrollPx - minimumAutoScrollPx) * proximity
        }
        else -> 0f
    }

    fun updateDrag(deltaY: Float, pointerY: Float = dragPointerY) {
        if (draggingIndex == null) return
        dragOffsetY += deltaY
        dragPointerY = pointerY
    }

    LaunchedEffect(draggingIndex, autoScrollDelta, scrollState) {
        val activeScrollState = scrollState ?: return@LaunchedEffect
        if (draggingIndex == null || autoScrollDelta == 0f) return@LaunchedEffect
        while (true) {
            val consumed = activeScrollState.scrollBy(autoScrollDelta)
            if (consumed == 0f) break
            updateDrag(consumed)
            withFrameNanos { }
        }
    }

    fun apply(index: Int, action: TrackSwipeAction) {
        if (saving || draggingIndex != null) return
        val updated = applyPlaylistEditTrackAction(entries, index, action)
        if (updated != entries) {
            undoEntries = entries
            entries = updated
            errorMessage = null
        }
    }

    fun finishDrag(rowStepPx: Float) {
        val fromIndex = draggingIndex
        if (fromIndex != null && rowStepPx > 0f) {
            val toIndex = playlistDragTargetIndex(fromIndex, dragRowOffsetY(), rowStepPx, entries.lastIndex)
            if (toIndex != fromIndex) {
                undoEntries = entries
                entries = entries.moveItem(fromIndex, toIndex)
                errorMessage = null
            }
        }
        draggingIndex = null
        dragOffsetY = 0f
        dragPointerY = Float.NaN
    }

    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        PlaylistEditHeaderLayout {
            Text(
                stringResource(Res.string.ui2_playlist_tracks),
                color = colors.primaryText,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            PlaylistManagementActionButton(
                colors = colors,
                label = stringResource(Res.string.queue_undo_action),
                enabled = undoEntries != null && !saving,
                onClick = {
                    undoEntries?.let { previous ->
                        val current = entries
                        entries = previous
                        undoEntries = current
                    }
                },
            )
            PlaylistManagementActionButton(
                colors = colors,
                label = stringResource(if (saving) Res.string.smart_playlist_saving else Res.string.playlist_membership_apply),
                enabled = entries.map { it.track.id } != savedTracks.map { it.id } && !saving,
                onClick = {
                    saving = true
                    errorMessage = null
                    scope.launch {
                        val requestedTracks = entries.map { it.track }
                        try {
                            if (onSaveWithBaseline != null) onSaveWithBaseline(savedTracks, requestedTracks)
                            else onSave(requestedTracks)
                            savedTracks = requestedTracks
                            undoEntries = null
                        } catch (error: Throwable) {
                            errorMessage = error.message ?: updateFailedMessage
                        } finally {
                            saving = false
                        }
                    }
                },
            )
        }
        errorMessage?.let { message ->
            if (message != externallyDisplayedStatus) {
                Text(message, color = colors.secondaryText, fontSize = 12.sp)
            }
        }
        val rowHeight = rowStepPx.roundToInt().coerceAtLeast(1)
        NaviampWindowedRows(
            count = entries.size,
            rowPitchPx = rowHeight,
            key = { index -> entries[index].key },
            modifier = Modifier.fillMaxWidth(),
            pinnedIndex = draggingIndex,
            onRowShiftPx = { rowShiftPx = it },
            rowOffsetPx = { index ->
                if (index == draggingIndex) {
                    dragRowOffsetY().roundToInt()
                } else {
                    playlistDragGapOffset(
                        rowIndex = index,
                        fromIndex = draggingIndex ?: index,
                        targetIndex = dragTargetIndex ?: index,
                        rowStepPx = rowHeight.toFloat(),
                    ).roundToInt()
                }
            },
        ) { index ->
                    val entry = entries[index]
                    val swipeSettings = LocalTrackSwipeSettings.current
                    val isDragging = draggingIndex == index
                    SwipeActionContainer(
                        modifier = Modifier.zIndex(if (isDragging) 2f else 0f),
                        swipeRight = playlistEditSwipeVisual(swipeSettings.playlistEditRight) { action -> apply(index, action) },
                        swipeLeft = playlistEditSwipeVisual(swipeSettings.playlistEditLeft) { action -> apply(index, action) },
                    ) { swipeModifier ->
                        PlaylistManagementTrackRow(
                            colors = colors,
                            track = currentTracksById[entry.track.id] ?: entry.track,
                            index = index,
                            trackNumberWidth = trackNumberWidth,
                            rowStepPx = rowStepPx,
                            modifier = swipeModifier,
                            isDragging = isDragging,
                            dragEnabled = !saving,
                            menu = {
                                PlaylistTrackOverflowMenu(
                                    colors, currentTracksById[entry.track.id] ?: entry.track, capabilities, onTrackAction,
                                    playlistChoices = playlistChoices,
                                    editActions = playlistTrackEditActions(true, index, entries.size, saving || draggingIndex != null),
                                    onEdit = { action ->
                                        val currentIndex = entries.indexOfFirst { it.key == entry.key }
                                        if (!saving && draggingIndex == null && currentIndex >= 0) when (action) {
                                            PlaylistTrackEditAction.MoveToTop -> apply(currentIndex, TrackSwipeAction.MoveToTop)
                                            PlaylistTrackEditAction.MoveToBottom -> apply(currentIndex, TrackSwipeAction.MoveToBottom)
                                            PlaylistTrackEditAction.Remove -> apply(currentIndex, TrackSwipeAction.Remove)
                                            PlaylistTrackEditAction.MoveToPosition -> positionEntryKey = entry.key
                                        }
                                    },
                                )
                            },
                            onTrackSelected = { onTrackSelected(entry.track) },
                            onDragStart = {
                                draggingIndex = index
                                dragStartRowShiftPx = rowShiftPx
                                dragOffsetY = 0f
                            },
                            onDrag = { deltaY, pointerY ->
                                updateDrag(deltaY, pointerY)
                            },
                            onDragEnd = ::finishDrag,
                            onDragCancel = {
                                draggingIndex = null
                                dragOffsetY = 0f
                                dragPointerY = Float.NaN
                            },
                        )
                    }
        }
    }
    positionEntryKey?.let { entryKey ->
        val index = entries.indexOfFirst { it.key == entryKey }
        if (index >= 0) PlaylistTrackPositionDialog(
            colors, index + 1, entries.size,
            onDismiss = { positionEntryKey = null },
            onMove = { position ->
                if (!saving) {
                    val updated = movePlaylistTrackToPosition(entries, index, position)
                    if (updated != entries) {
                        undoEntries = entries
                        entries = updated
                        errorMessage = null
                    }
                }
                positionEntryKey = null
            },
        )
    }
}

@Composable
fun SmartPlaylistTrackList(
    colors: NaviampColors,
    tracks: List<SharedTrackRowUi>,
    onTrackSelected: (SharedTrackRowUi) -> Unit,
    onTrackAction: (SharedTrackRowActionRequest) -> Unit = {},
    capabilities: PlaylistTrackCapabilities = PlaylistTrackCapabilities(),
    playlistChoices: List<NaviampPlaylistChoiceUi> = emptyList(),
    isSmartPlaylist: Boolean = true,
) {
    val trackNumberWidth = trackNumberColumnWidth(tracks.size)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (isSmartPlaylist) Text(
            stringResource(Res.string.ui2_smart_playlist_generated_tracks),
            color = colors.secondaryText,
            fontSize = 12.sp,
        )
        val rowPitch = playlistReadOnlyRowPitch(LocalDensity.current.fontScale)
        NaviampWindowedRows(
            count = tracks.size,
            rowPitchPx = with(LocalDensity.current) { rowPitch.roundToPx() },
            key = { index -> index },
        ) { index ->
            val track = tracks[index]
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(rowPitch - PlaylistReadOnlyRowSpacing)
                    .clickable { onTrackSelected(track) }
                    .padding(horizontal = 6.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TrackNumberColumn(
                    number = index + 1,
                    width = trackNumberWidth,
                    color = colors.mutedText,
                )
                PlaylistTrackIdentity(track = track, colors = colors, modifier = Modifier.weight(1f))
                Text(track.meta, color = colors.mutedText, fontSize = 11.sp)
                PlaylistTrackOverflowMenu(colors, track, capabilities, onTrackAction, playlistChoices = playlistChoices)
            }
        }
    }
}

@Composable
private fun PlaylistManagementTrackRow(
    colors: NaviampColors,
    track: SharedTrackRowUi,
    index: Int,
    trackNumberWidth: Dp,
    rowStepPx: Float,
    modifier: Modifier,
    isDragging: Boolean,
    dragEnabled: Boolean,
    menu: @Composable () -> Unit,
    onTrackSelected: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: (Float) -> Unit,
    onDragCancel: () -> Unit,
) {
    var dragHandleCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .zIndex(if (isDragging) 1f else 0f)
            .background(if (isDragging) colors.accent.copy(alpha = 0.18f) else Color.Transparent)
            .clickable(onClick = onTrackSelected)
            .padding(horizontal = 6.dp, vertical = PlaylistManagementVerticalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TrackNumberColumn(
            number = index + 1,
            width = trackNumberWidth,
            color = colors.mutedText,
        )
        PlaylistTrackIdentity(track = track, colors = colors, modifier = Modifier.weight(1f))
        Text(track.meta, color = colors.mutedText, fontSize = 11.sp)
        Icon(
            NaviampTransportIcons.Menu,
            contentDescription = stringResource(Res.string.ui2_drag_to_reorder),
            tint = if (isDragging) colors.primaryText else colors.secondaryText,
            modifier = Modifier
                .size(28.dp)
                .onGloballyPositioned { coordinates -> dragHandleCoordinates = coordinates }
                .then(
                    if (dragEnabled) {
                        Modifier.pointerInput(index) {
                            detectDragGestures(
                                onDragStart = { onDragStart() },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    val pointerY = dragHandleCoordinates
                                        ?.localToWindow(change.position)
                                        ?.y
                                        ?: Float.NaN
                                    onDrag(dragAmount.y, pointerY)
                                },
                                onDragEnd = { onDragEnd(rowStepPx) },
                                onDragCancel = onDragCancel,
                            )
                        }
                    } else {
                        Modifier
                    },
                )
                .padding(5.dp),
        )
        menu()
    }
}

@Composable
internal fun PlaylistTrackIdentity(
    track: SharedTrackRowUi,
    colors: NaviampColors,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            track.title,
            color = colors.primaryText,
            fontSize = 13.sp,
            lineHeight = PlaylistTrackTitleLineHeight,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        playlistTrackSubtitle(track)?.let { subtitle ->
            Text(
                subtitle,
                color = colors.secondaryText,
                fontSize = 11.sp,
                lineHeight = PlaylistTrackSubtitleLineHeight,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val PlaylistManagementMinimumRowStep = 52.dp
private val PlaylistManagementVerticalPadding = 4.dp
private val PlaylistTrackTitleLineHeight = 16.sp
private val PlaylistTrackSubtitleLineHeight = 14.sp
private val PlaylistDragAutoScrollEdge = 72.dp
private val PlaylistDragMinimumAutoScroll = 3.dp
private val PlaylistDragMaximumAutoScroll = 16.dp

@Composable
private fun PlaylistManagementActionButton(
    colors: NaviampColors,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    TextButton(
        enabled = enabled,
        onClick = onClick,
        colors = ButtonDefaults.textButtonColors(
            contentColor = colors.primaryText,
            containerColor = colors.controlSurface.copy(alpha = 0.42f),
            disabledContentColor = colors.secondaryText.copy(alpha = 0.78f),
            disabledContainerColor = colors.controlSurface.copy(alpha = 0.18f),
        ),
        contentPadding = PaddingValues(horizontal = 11.dp, vertical = 4.dp),
    ) {
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * Lays out a title followed by action buttons. Everything shares one row when it fits; otherwise
 * the actions move below the title, and if they still do not fit side by side, each action takes
 * its own end-aligned row. Each action is measured against the full row width, so its label wraps
 * only when it is wider than a whole row (for example, a long translation at a large font scale),
 * never because the title took the space. Placement is relative, so right-to-left layouts mirror.
 */
@Composable
private fun PlaylistEditHeaderLayout(content: @Composable () -> Unit) {
    Layout(content = content, modifier = Modifier.fillMaxWidth()) { measurables, constraints ->
        val width = constraints.maxWidth
        val gap = 4.dp.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val title = measurables.first().measure(loose)
        val actions = measurables.drop(1).map { it.measure(loose) }
        val actionsWidth = actions.sumOf { it.width } + gap * (actions.size - 1).coerceAtLeast(0)
        val rows: List<List<Placeable>> = when {
            title.width + gap + actionsWidth <= width -> listOf(listOf(title) + actions)
            actionsWidth <= width -> listOf(listOf(title), actions)
            else -> listOf(listOf(title)) + actions.map { listOf(it) }
        }
        val rowHeights = rows.map { row -> row.maxOf { it.height } }
        val height = rowHeights.sum() + gap * (rows.size - 1)
        layout(width, height.coerceIn(constraints.minHeight, constraints.maxHeight)) {
            var y = 0
            rows.forEachIndexed { index, row ->
                val rowHeight = rowHeights[index]
                val rowActions = row.filter { it !== title }
                if (title in row) title.placeRelative(0, y + (rowHeight - title.height) / 2)
                var x = width - (rowActions.sumOf { it.width } + gap * (rowActions.size - 1).coerceAtLeast(0))
                rowActions.forEach { action ->
                    action.placeRelative(x, y + (rowHeight - action.height) / 2)
                    x += action.width + gap
                }
                y += rowHeight + gap
            }
        }
    }
}

internal const val StandardPlaylistSaveTestTag = "standard-playlist-save"

private fun playlistEditSwipeVisual(
    action: TrackSwipeAction,
    onTriggered: (TrackSwipeAction) -> Unit,
): TrackSwipeActionVisual? {
    if (action !in PlaylistEditSwipeActions) return null
    val (label, icon) = when (action) {
        TrackSwipeAction.Remove -> Res.string.mix_remove to NaviampIcons.Trash
        TrackSwipeAction.MoveUp -> Res.string.home_settings_move_up to NaviampIcons.ChevronUp
        TrackSwipeAction.MoveDown -> Res.string.home_settings_move_down to NaviampIcons.ChevronDown
        TrackSwipeAction.MoveToTop -> Res.string.playlist_item_move_top to NaviampIcons.MoveToTop
        TrackSwipeAction.MoveToBottom -> Res.string.playlist_item_move_bottom to NaviampIcons.MoveToBottom
        else -> return null
    }
    return TrackSwipeActionVisual(
        label = NaviampLabel.Resource(label),
        icon = icon,
        background = if (action == TrackSwipeAction.Remove) {
            androidx.compose.ui.graphics.Color(0xFF9B2C2C)
        } else {
            androidx.compose.ui.graphics.Color(0xFF315D9E)
        },
        onTriggered = { onTriggered(action) },
    )
}

@Composable
private fun PlaylistEditIconButton(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    IconButton(enabled = enabled, onClick = onClick, modifier = Modifier.size(36.dp)) {
        Icon(icon, contentDescription = contentDescription, modifier = Modifier.size(18.dp))
    }
}
