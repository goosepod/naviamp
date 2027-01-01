package app.naviamp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.naviamp.domain.settings.LibraryAlbumSortOrder
import app.naviamp.ui.generated.resources.*
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** Retained above detail routes; each catalog owns its viewport and stable focused identity. */
@Stable
internal class NaviampTelevisionLibraryState(
    val lists: NaviampLibraryViewportState,
    private val grids: Map<NaviampLibraryView, LazyGridState>,
) {
    private val focusedIds = mutableStateMapOf<NaviampLibraryView, String>()
    private val focusedIndices = mutableMapOf<NaviampLibraryView, Int>()
    var restoreContent by mutableStateOf(false)
    private var consumedJump: Long? = null

    fun grid(view: NaviampLibraryView): LazyGridState = grids.getValue(view)
    fun focusedId(view: NaviampLibraryView): String? = focusedIds[view]
    /** Where the focused item stood, for when it is not loaded any more. */
    fun focusedIndex(view: NaviampLibraryView): Int? = focusedIndices[view]
    fun clearFocus(view: NaviampLibraryView) {
        focusedIds.remove(view)
        focusedIndices.remove(view)
    }
    fun record(view: NaviampLibraryView, id: String, index: Int) {
        focusedIds[view] = id
        focusedIndices[view] = index
        restoreContent = true
    }
    fun consumeJump(jump: NaviampLibraryJumpUi, view: NaviampLibraryView): Boolean {
        if (jump.view != view || jump.generation == consumedJump) return false
        consumedJump = jump.generation
        return true
    }
}

@Composable
internal fun rememberNaviampTelevisionLibraryState(): NaviampTelevisionLibraryState {
    val lists = rememberNaviampLibraryViewportState()
    val artists = rememberLazyGridState()
    val albums = rememberLazyGridState()
    return remember(lists, artists, albums) {
        NaviampTelevisionLibraryState(lists, mapOf(
            NaviampLibraryView.Artists to artists,
            NaviampLibraryView.Albums to albums,
        ))
    }
}

/** The first item when the focused one is gone, or null in an empty list. */
internal fun televisionLibraryRestoreIndex(catalog: NaviampLibraryCatalogUi, focusedId: String?, focusedIndex: Int?): Int? {
    if (catalog.tracks.isNotEmpty()) return catalog.tracks.indexOfFirst { it.id == focusedId }.coerceAtLeast(0)
    if (catalog.itemsTotal == 0) return null
    return catalog.loadedIndexOf(focusedId).takeIf { it >= 0 }
        ?: focusedIndex?.takeIf { catalog.isPartlyLoaded && it < catalog.itemsTotal } ?: 0
}

internal fun televisionLibraryShortcutRequiresScroll(
    targetIndex: Int,
    visibleItemIndices: Iterable<Int>,
): Boolean = targetIndex !in visibleItemIndices

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun TelevisionLibrary(
    screen: NaviampLibraryScreenUi,
    colors: NaviampColors,
    actions: NaviampLibraryActions,
    mediaActions: NaviampMediaActions,
    viewport: NaviampTelevisionLibraryState,
    topNavigationFocusRequester: FocusRequester,
    entryFocusGeneration: Int? = null,
    onEntryFocusHandled: (Int) -> Unit = {},
) {
    NaviampLibrarySourcePicker(colors, screen.sourcePicker, actions)
    val view = screen.selectedView
    val catalog = screen.selectedCatalog
    val tracks = catalog.tracks
    val songs = view == NaviampLibraryView.Songs
    val count = if (songs) tracks.size else catalog.itemsTotal
    if (!songs) {
        val gridLayout = remember(viewport, view) { viewport.grid(view).libraryRows() }
        KeepFirstVisibleLibraryRow(view, catalog, gridLayout, viewport.lists)
        ReportVisibleLibraryRows(view, catalog, gridLayout, actions.onShowRange)
    }
    val selectors = remember { NaviampLibraryView.entries.associateWith { FocusRequester() } }
    val refreshFocus = remember { FocusRequester() }
    val sourcesFocus = remember { FocusRequester() }
    val sortFocus = remember { FocusRequester() }
    val addedItemsFocus = remember { FocusRequester() }
    val addedItems = catalog.addedItems.takeIf { catalog.query.isBlank() }
    // Songs never report additions, so only the grids need watching.
    ReportVisibleAddedItems(view, addedItems?.ids.orEmpty(),
        visibleKeys = { viewport.grid(view).layoutInfo.mostlyVisibleKeys() },
        onSeen = actions.onAddedItemsSeen)
    val showShortcuts = view != NaviampLibraryView.Albums || catalog.albumSortOrder == LibraryAlbumSortOrder.Title
    val shortcuts = if (showShortcuts) televisionLibraryShortcuts() else emptyList()
    val letterFocus = remember(shortcuts) { shortcuts.associateWith { FocusRequester() } }
    val letterListState = rememberLazyListState()
    val songFocus = remember(tracks) { tracks.associate { it.id to FocusRequester() } }
    val scope = rememberCoroutineScope()
    var songFocusJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var shortcutFocusJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val currentSongFocus by rememberUpdatedState(songFocus)
    val currentTracks by rememberUpdatedState(tracks)
    DisposableEffect(view, viewport) {
        onDispose {
            songFocusJob?.cancel()
            shortcutFocusJob?.cancel()
        }
    }
    var gridRequest by remember(view) { mutableStateOf<TelevisionGridFocusRequest?>(null) }
    var focusGeneration by remember { mutableIntStateOf(0) }
    var contentFocused by remember { mutableStateOf(false) }
    var letterFocused by remember { mutableStateOf(false) }
    var backKeyInProgress by remember { mutableStateOf(false) }

    fun focusSelector() {
        viewport.restoreContent = false
        // It may still wait for its item.
        gridRequest = null
        selectors.getValue(view).requestFocus()
    }
    fun restoreIndex() = televisionLibraryRestoreIndex(catalog, viewport.focusedId(view), viewport.focusedIndex(view))
    fun focusContent(index: Int? = restoreIndex()) {
        if (index == null || index !in 0 until count) return
        songFocusJob?.cancel()
        if (songs) {
            val id = tracks[index].id
            if (currentSongFocus[id]?.requestFocus() == true) return
            songFocusJob = scope.launch {
                val listState = viewport.lists.listState(view)
                val focusedIndex = currentTracks.indexOfFirst { it.id == viewport.focusedId(view) }
                if (focusedIndex >= 0 && kotlin.math.abs(index - focusedIndex) == 1) {
                    val visibleItems = listState.layoutInfo.visibleItemsInfo
                    val focusedItemSize = visibleItems.firstOrNull { it.index == focusedIndex }?.size
                        ?: visibleItems.firstOrNull()?.size
                        ?: 0
                    if (focusedItemSize > 0) {
                        val direction = if (index > focusedIndex) 1f else -1f
                        listState.animateScrollBy(focusedItemSize * 1.1f * direction)
                    }
                } else {
                    listState.scrollToItem(index)
                }
                repeat(5) {
                    withFrameNanos { }
                    if (currentTracks.none { it.id == id }) return@launch
                    if (currentSongFocus[id]?.requestFocus() == true) return@launch
                }
            }
        } else gridRequest = TelevisionGridFocusRequest(index, ++focusGeneration)
    }
    fun focusShortcut(index: Int) {
        if (shortcutFocusJob?.isActive == true) return
        val target = index.coerceIn(shortcuts.indices)
        val requester = letterFocus.getValue(shortcuts[target])
        val visibleIndices = letterListState.layoutInfo.visibleItemsInfo.map { it.index }
        if (!televisionLibraryShortcutRequiresScroll(target, visibleIndices)) {
            requester.requestFocus()
        } else {
            shortcutFocusJob = scope.launch {
                letterListState.scrollToItem(target)
                withFrameNanos { }
                requester.requestFocus()
            }
        }
    }
    fun focusLetter() {
        if (!showShortcuts) return
        val index = restoreIndex() ?: return
        val title = (if (songs) tracks[index].title else catalog.itemAt(index)?.title) ?: return
        val letter = app.naviamp.domain.library.libraryTitleLetter(title)
        shortcuts.indexOf(letter).takeIf { it >= 0 }?.let(::focusShortcut)
    }
    val backToSelector = contentFocused || letterFocused
    NaviampSystemBackHandler(enabled = backToSelector) {
        backKeyInProgress = false
        focusSelector()
    }

    LaunchedEffect(view, count > 0, catalog.refreshGeneration) {
        if (viewport.lists.hasPendingRefresh(view, catalog.refreshGeneration)) return@LaunchedEffect
        if (viewport.restoreContent) {
            if (count > 0) focusContent()
            else if (!catalog.syncStatus.isSyncing && !catalog.opening) focusSelector()
        }
    }
    LaunchedEffect(entryFocusGeneration) {
        entryFocusGeneration?.let {
            withFrameNanos { }
            focusSelector()
            onEntryFocusHandled(it)
        }
    }
    LaunchedEffect(view, catalog.refreshGeneration) {
        if (viewport.lists.consumeRefresh(view, catalog.refreshGeneration)) {
            songFocusJob?.cancel()
            gridRequest = null
            viewport.restoreContent = false
            viewport.clearFocus(view)
            focusSelector()
            if (view == NaviampLibraryView.Songs) viewport.lists.listState(view).scrollToItem(0)
            else viewport.grid(view).scrollToItem(0)
        }
    }
    LaunchedEffect(screen.jumpRequest) {
        val jump = screen.jumpRequest ?: return@LaunchedEffect
        if (viewport.consumeJump(jump, view)) focusContent(jump.index)
    }
    LaunchedEffect(view, count, viewport.focusedId(view)) {
        val focusedId = viewport.focusedId(view)
        val index = if (songs) tracks.indexOfFirst { it.id == focusedId } else catalog.loadedIndexOf(focusedId)
        if (index >= 0 && index >= count - 8 && !catalog.syncStatus.isSyncing) actions.onLoadMore()
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize().testTag(TelevisionLibraryTestTag).onPreviewKeyEvent { event ->
            if (event.key != Key.Back && event.key != Key.Escape) return@onPreviewKeyEvent false
            when {
                event.type == KeyEventType.KeyDown && backToSelector -> {
                    backKeyInProgress = true
                    true
                }
                event.type == KeyEventType.KeyUp && backKeyInProgress -> {
                    backKeyInProgress = false
                    focusSelector()
                    true
                }
                else -> false
            }
        },
    ) {
        val controlPadding = PaddingValues(horizontal = 11.dp, vertical = 8.dp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            NaviampLibraryView.entries.forEachIndexed { index, option ->
                val label = stringResource(when (option) {
                    NaviampLibraryView.Artists -> Res.string.library_view_artists
                    NaviampLibraryView.Albums -> Res.string.library_view_albums
                    NaviampLibraryView.Songs -> Res.string.library_view_songs
                })
                val selectionDescription = stringResource(if (option == view) Res.string.library_view_state_selected else Res.string.library_view_state_not_selected)
                TelevisionTextButton(label, colors, calmFocus = true, fontSize = 18.sp, contentPadding = controlPadding, onClick = {
                    if (option != view) {
                        viewport.restoreContent = viewport.focusedId(option) != null
                        actions.onViewChanged(option)
                    }
                }, modifier = Modifier
                    .focusRequester(selectors.getValue(option))
                    .testTag(TelevisionLibraryViewTagPrefix + option.name)
                    .semantics { selected = option == view; role = Role.Tab; stateDescription = selectionDescription }
                    .onFocusChanged { if (it.isFocused) viewport.restoreContent = false }
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) false else when (event.key) {
                            Key.DirectionDown -> { focusContent(); true }
                            Key.DirectionUp -> { topNavigationFocusRequester.requestFocus(); true }
                            Key.DirectionRight -> {
                                if (index < NaviampLibraryView.entries.lastIndex) selectors.getValue(NaviampLibraryView.entries[index + 1]).requestFocus()
                                else sourcesFocus.requestFocus()
                                true
                            }
                            Key.DirectionLeft -> { selectors.getValue(NaviampLibraryView.entries[(index - 1).coerceAtLeast(0)]).requestFocus(); true }
                            else -> false
                        }
                    })
            }
            TelevisionTextButton(
                stringResource(Res.string.library_sources_choose),
                colors,
                calmFocus = true,
                contentPadding = controlPadding,
                onClick = actions.onOpenSourcePicker,
                modifier = Modifier.focusRequester(sourcesFocus).onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) false else when (event.key) {
                        Key.DirectionLeft -> { selectors.getValue(NaviampLibraryView.Songs).requestFocus(); true }
                        Key.DirectionRight -> {
                            if (view == NaviampLibraryView.Albums) sortFocus.requestFocus() else refreshFocus.requestFocus()
                            true
                        }
                        Key.DirectionUp -> { topNavigationFocusRequester.requestFocus(); true }
                        Key.DirectionDown -> { focusContent(); true }
                        else -> false
                    }
                },
            )
            if (view == NaviampLibraryView.Albums) {
                val sortLabel = stringResource(
                    if (catalog.albumSortOrder == LibraryAlbumSortOrder.Title) {
                        Res.string.library_sort_recently_added
                    } else {
                        Res.string.library_sort_title
                    },
                )
                TelevisionTextButton(sortLabel, colors, calmFocus = true, contentPadding = controlPadding, onClick = {
                    actions.onAlbumSortOrderChanged(
                        if (catalog.albumSortOrder == LibraryAlbumSortOrder.Title) {
                            LibraryAlbumSortOrder.RecentlyAdded
                        } else {
                            LibraryAlbumSortOrder.Title
                        },
                    )
                }, modifier = Modifier.focusRequester(sortFocus).onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) false else when (event.key) {
                        Key.DirectionLeft -> { sourcesFocus.requestFocus(); true }
                        Key.DirectionRight -> { refreshFocus.requestFocus(); true }
                        Key.DirectionUp -> { topNavigationFocusRequester.requestFocus(); true }
                        Key.DirectionDown -> { focusContent(); true }
                        else -> false
                    }
                })
            }
            val refreshModifier = Modifier.focusRequester(refreshFocus).onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) false else when (event.key) {
                    Key.DirectionLeft -> {
                        if (view == NaviampLibraryView.Albums) sortFocus.requestFocus()
                        else sourcesFocus.requestFocus()
                        true
                    }
                    Key.DirectionRight -> { if (addedItems != null) addedItemsFocus.requestFocus(); true }
                    Key.DirectionUp -> { topNavigationFocusRequester.requestFocus(); true }
                    Key.DirectionDown -> { focusContent(); true }
                    else -> false
                }
            }
            TelevisionTextButton(stringResource(Res.string.library_refresh), colors,
                enabled = !catalog.syncStatus.isSyncing, contentPadding = controlPadding, onClick = actions.onRefresh,
                modifier = refreshModifier)
            if (addedItems != null) {
                val showLabel = stringResource(Res.string.library_new_items_show)
                val generation = catalog.addedItemsGeneration
                val showAddedItems = {
                    focusContent(addedItems.firstIndex)
                    actions.onAddedItemsDismissed(view, generation)
                }
                TelevisionTextButton(libraryAddedItemsLabel(view, addedItems.count), colors, calmFocus = true,
                    contentPadding = controlPadding, onClick = showAddedItems,
                    modifier = Modifier.focusRequester(addedItemsFocus).testTag(LibraryNewItemsIndicatorTestTag)
                        .semantics {
                            liveRegion = LiveRegionMode.Polite
                            onClick(label = showLabel) { showAddedItems(); true }
                        }
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) false else when (event.key) {
                                Key.DirectionLeft -> { refreshFocus.requestFocus(); true }
                                Key.DirectionRight -> true
                                Key.DirectionUp -> { topNavigationFocusRequester.requestFocus(); true }
                                Key.DirectionDown -> { focusContent(); true }
                                else -> false
                            }
                        })
            }
        }
        NaviampLibraryLoadingStatus(colors, view, catalog)
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (showShortcuts) LazyColumn(state = letterListState, modifier = Modifier.fillMaxHeight().width(54.dp).testTag(TelevisionLibraryShortcutRailTestTag).onFocusChanged {
                letterFocused = it.hasFocus
                if (it.hasFocus) viewport.restoreContent = false
            }.focusGroup()) {
                itemsIndexed(shortcuts, key = { _, letter -> letter }) { index, letter ->
                    val description = stringResource(Res.string.tv_library_jump_to_letter, letter.toString())
                    var focused by remember { mutableStateOf(false) }
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.height(36.dp).fillMaxWidth()
                        .background(if (focused) colors.primaryText else colors.controlSurface, RoundedCornerShape(4.dp))
                        .focusRequester(letterFocus.getValue(letter))
                        .testTag(TelevisionLibraryLetterTagPrefix + letter)
                        .semantics { contentDescription = description }
                        .onFocusChanged { focused = it.isFocused }
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) false else when (event.key) {
                                Key.DirectionRight -> { focusContent(); true }
                                Key.DirectionLeft -> true
                                Key.DirectionUp -> { if (index == 0) focusSelector() else focusShortcut(index - 1); true }
                                Key.DirectionDown -> { focusShortcut(index + 1); true }
                                Key.Enter, Key.DirectionCenter, Key.Spacebar -> { actions.onJumpToLetter(letter); true }
                                else -> false
                            }
                        }.clickable { actions.onJumpToLetter(letter) }) {
                        Text(
                            letter.toString(),
                            color = if (focused) colors.background else colors.primaryText,
                            fontSize = 16.sp,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                        )
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxHeight().onFocusChanged { contentFocused = it.hasFocus }.focusGroup()) {
                if (count == 0) {
                    if (!catalog.syncStatus.isSyncing && !catalog.opening && catalog.pendingJump == null) Text(
                        stringResource(when (view) {
                            NaviampLibraryView.Artists -> Res.string.library_no_artists
                            NaviampLibraryView.Albums -> Res.string.library_no_albums
                            NaviampLibraryView.Songs -> Res.string.library_no_songs
                        }), color = colors.secondaryText, fontSize = 20.sp,
                    )
                } else key(view) {
                    if (songs) {
                        LazyColumn(
                            state = viewport.lists.listState(view),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(horizontal = 32.dp),
                        ) {
                            itemsIndexed(tracks, key = { _, track -> track.id }) { index, track ->
                                TelevisionTrackRow(track, (index + 1).toString(), true, colors,
                                    onAction = { actions.onTrackAction(SharedTrackRowActionRequest(track, it)) },
                                    modifier = Modifier.focusRequester(songFocus.getValue(track.id))
                                        .testTag(TelevisionLibraryItemTagPrefix + track.id)
                                        .onFocusChanged { if (it.isFocused) viewport.record(view, track.id, index) }
                                        .onPreviewKeyEvent { event ->
                                            if (event.type != KeyEventType.KeyDown) false else when (event.key) {
                                                Key.DirectionUp -> { if (index == 0) focusSelector() else focusContent(index - 1); true }
                                                Key.DirectionDown -> { if (index < tracks.lastIndex) focusContent(index + 1) else actions.onLoadMore(); true }
                                                Key.DirectionLeft -> { focusLetter(); true }
                                                else -> false
                                            }
                                        },
                                )
                            }
                        }
                    } else TelevisionMediaGrid(
                        items = catalog.items.mapIndexed { index, item -> TelevisionMediaGridItem(
                            key = item.id, title = item.title, subtitle = item.displaySubtitle(), coverArtUrl = item.coverArtUrl,
                            mediaKind = if (view == NaviampLibraryView.Artists) SharedMediaItemKind.Artist else SharedMediaItemKind.Album,
                            action = {
                                viewport.record(view, item.id, catalog.itemsStart + index)
                                mediaActions.onMediaItemAction(if (view == NaviampLibraryView.Artists) {
                                    item.artistActionRequest(NaviampArtistMediaCommand.Select)
                                } else item.albumActionRequest(NaviampArtistAlbumCommand.Select))
                            },
                        ) },
                        start = catalog.itemsStart,
                        total = count,
                        placeholderKind = if (view == NaviampLibraryView.Artists) SharedMediaItemKind.Artist else SharedMediaItemKind.Album,
                        colors = colors,
                        focusRequest = gridRequest,
                        gridState = viewport.grid(view),
                        onItemFocused = { index -> catalog.itemAt(index)?.let { viewport.record(view, it.id, index) } },
                        onLeftFromFirstColumn = ::focusLetter,
                        onUpFromFirstRow = ::focusSelector,
                        onEndReached = { if (!catalog.syncStatus.isSyncing) actions.onLoadMore() },
                        itemTagPrefix = TelevisionLibraryItemTagPrefix,
                    )
                }
            }
        }
    }
}

internal const val TelevisionLibraryTestTag = "television-library"
internal const val TelevisionLibraryViewTagPrefix = "television-library-view:"
internal const val TelevisionLibraryItemTagPrefix = "television-library-item:"
internal const val TelevisionLibraryShortcutRailTestTag = "television-library-shortcut-rail"
internal const val TelevisionLibraryLetterTagPrefix = "television-library-letter:"
