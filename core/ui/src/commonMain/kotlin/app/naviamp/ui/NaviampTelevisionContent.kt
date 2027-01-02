package app.naviamp.ui
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.text.TextStyle
import app.naviamp.domain.settings.NowPlayingDisplaySettings
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import app.naviamp.ui.generated.resources.*

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick as semanticsOnClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import app.naviamp.domain.playback.PlaybackProgress
import app.naviamp.domain.waveform.playbackFraction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
@OptIn(ExperimentalFoundationApi::class)
internal fun TelevisionHome(
    home: NaviampHomeScreenUi,
    colors: NaviampColors,
    actions: NaviampHomeActions,
    mediaActions: NaviampMediaActions,
    discoveryPlayback: DiscoverySamplePlaybackUi,
    entryFocusGeneration: Int? = null,
    onEntryFocusHandled: (Int) -> Unit = {},
) {
    home.providerDiscovery?.takeIf { it.requestsOpen }?.let {
        NaviampDiscoveryRequestsUi(it, colors, actions, television = true,
            entryFocusGeneration = entryFocusGeneration, onEntryFocusHandled = onEntryFocusHandled)
        return
    }
    home.providerDiscovery?.takeIf { it.artistPage && it.artistDetail != null }?.let {
        NaviampDiscoveryArtistPage(it, colors, actions, discoveryPlayback, television = true,
            entryFocusGeneration = entryFocusGeneration, onEntryFocusHandled = onEntryFocusHandled)
        return
    }
    home.providerDiscovery?.takeIf { it.browser != null }?.let {
        NaviampDiscoveryBrowserUi(it, colors, actions, discoveryPlayback, television = true,
            entryFocusGeneration = entryFocusGeneration, onEntryFocusHandled = onEntryFocusHandled)
        return
    }
    val sections = home.content.homeScreenSlots(home.providerDiscovery != null,
        televisionHomeSections(home.content.collectionSections))
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val contextInsetPx = with(density) { TelevisionHomeFocusedSectionTopInset.roundToPx() }
    val sectionItemKeys = sections.map { section ->
        section.collection?.let { collection ->
            collection.items.map { item -> "${item.mediaKind}:${item.mediaItem.id}" } + "view-all:${section.id}"
        } ?: listOf("aurral-entry")
    }
    val itemFocusRequesters = remember(sectionItemKeys) {
        sectionItemKeys.map { itemKeys -> List(itemKeys.size) { FocusRequester() } }
    }
    var rememberedItemIndices by remember(sectionItemKeys) { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var focusedSectionIndex by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(entryFocusGeneration, sectionItemKeys) {
        entryFocusGeneration?.let { generation ->
            if (itemFocusRequesters.firstOrNull()?.isNotEmpty() == true) {
                listState.scrollToItem(0)
                withFrameNanos { }
                itemFocusRequesters.first().first().requestFocus()
            }
            onEntryFocusHandled(generation)
        }
    }
    LaunchedEffect(focusedSectionIndex) {
        focusedSectionIndex?.let { sectionIndex ->
            listState.scrollToItem(
                sectionIndex,
                televisionHomeSectionScrollOffset(sectionIndex, contextInsetPx),
            )
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides TelevisionHomeBringIntoViewSpec) {
        LazyColumn(
            state = listState,
            verticalArrangement = Arrangement.spacedBy(TelevisionHomeRailSpacing),
            contentPadding = PaddingValues(bottom = TelevisionHomeBottomFocusClearance),
            modifier = Modifier.fillMaxSize(),
        ) {
            if (sections.isEmpty()) {
                item(key = "television-home-empty") {
                    Text(
                        if (home.refreshing) stringResource(Res.string.tv_loading_your_music) else stringResource(Res.string.tv_your_home_sections_are_empty),
                        color = colors.secondaryText,
                        fontSize = 20.sp,
                    )
                }
            }
            itemsIndexed(sections, key = { _, slot -> slot.id }) { sectionIndex, slot ->
                val nextSectionIndex = televisionHomeVerticalSectionTarget(
                    currentSectionIndex = sectionIndex,
                    sectionCount = sections.size,
                    key = Key.DirectionDown,
                )
                val previousSectionIndex = televisionHomeVerticalSectionTarget(
                    currentSectionIndex = sectionIndex,
                    sectionCount = sections.size,
                    key = Key.DirectionUp,
                )
                if (slot.collection == null) {
                    home.providerDiscovery?.let { discovery ->
                        Box(Modifier.focusRequester(itemFocusRequesters[sectionIndex].first())
                            .onFocusChanged { focus -> if (focus.hasFocus) focusedSectionIndex = sectionIndex }
                            .onPreviewKeyEvent { event ->
                                val targetIndex = when (event.key) {
                                    Key.DirectionUp -> previousSectionIndex
                                    Key.DirectionDown -> nextSectionIndex
                                    else -> null
                                }
                                if (targetIndex == null) false else {
                                    if (event.type == KeyEventType.KeyDown) itemFocusRequesters[targetIndex].first().requestFocus()
                                    true
                                }
                            }) {
                            NaviampProviderDiscoveryContent(discovery, colors, actions.onDiscoveryArtistSelected,
                                actions.onDiscoveryArtistDetails, actions.onDiscoveryArtistDismiss,
                                actions.onDiscoveryFeedback, actions.onDiscoveryLibraryArtist, actions.onDiscoveryAction, discoveryPlayback,
                                onRequests = actions.onDiscoveryRequests, onBrowse = actions.onDiscoveryBrowse)
                        }
                    }
                    return@itemsIndexed
                }
                TelevisionHomeCarousel(
                    section = slot.collection,
                    colors = colors,
                    itemFocusRequesters = itemFocusRequesters[sectionIndex],
                    previousSectionFocusRequester = previousSectionIndex?.let { targetSectionIndex ->
                        itemFocusRequesters[targetSectionIndex].getOrNull(
                            televisionHomeRememberedItemIndex(
                                rememberedIndex = rememberedItemIndices[sections[targetSectionIndex].id],
                                itemCount = itemFocusRequesters[targetSectionIndex].size,
                            ),
                        )
                    },
                    nextSectionFocusRequester = nextSectionIndex?.let { targetSectionIndex ->
                        itemFocusRequesters[targetSectionIndex].getOrNull(
                            televisionHomeRememberedItemIndex(
                                rememberedIndex = rememberedItemIndices[sections[targetSectionIndex].id],
                                itemCount = itemFocusRequesters[targetSectionIndex].size,
                            ),
                        )
                    },
                    onSectionFocused = { focusedSectionIndex = sectionIndex },
                    onItemFocused = { itemIndex ->
                        rememberedItemIndices = rememberedItemIndices + (slot.id to itemIndex)
                    },
                    onSelected = { item -> dispatchHomeCollectionItem(item, actions, mediaActions) },
                    onViewAll = { actions.onCollectionSelected(slot.id) },
                )
            }
        }
    }
}

private object TelevisionHomeBringIntoViewSpec : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
}

@Composable
private fun TelevisionHomeCarousel(
    section: SharedHomeCollectionSectionUi,
    colors: NaviampColors,
    itemFocusRequesters: List<FocusRequester>,
    previousSectionFocusRequester: FocusRequester?,
    nextSectionFocusRequester: FocusRequester?,
    onSectionFocused: () -> Unit,
    onItemFocused: (Int) -> Unit,
    onSelected: (SharedHomeCollectionItemUi) -> Unit,
    onViewAll: () -> Unit,
) {
    val scrollState = rememberScrollState()
    val density = LocalDensity.current
    val itemStride = with(density) { TelevisionHomeCardStride.roundToPx() }
    val itemWidth = with(density) { TelevisionHomeCardWidth.roundToPx() }
    var focusedIndex by remember(section.id) { mutableStateOf<Int?>(null) }
    LaunchedEffect(focusedIndex) {
        val index = focusedIndex ?: return@LaunchedEffect
        scrollState.animateScrollTo(
            homeCarouselFocusedItemScrollTarget(
                current = scrollState.value,
                viewport = scrollState.viewportSize,
                itemIndex = index,
                itemWidth = itemWidth,
                itemStride = itemStride,
                maximum = scrollState.maxValue,
            ),
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            section.localizedTitle(),
            color = colors.primaryText,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val anchoredRailWidth =
                TelevisionHomeCardWidth * TelevisionHomeVisibleAnchorItems +
                    TelevisionHomeCardSpacing * (TelevisionHomeVisibleAnchorItems - 1)
            val trailingSpace = (maxWidth - anchoredRailWidth).coerceAtLeast(0.dp)
            Row(
                horizontalArrangement = Arrangement.spacedBy(TelevisionHomeCardSpacing),
                modifier = Modifier
                    .onPreviewKeyEvent { event ->
                        val target = when (event.key) {
                            Key.DirectionUp -> previousSectionFocusRequester
                            Key.DirectionDown -> nextSectionFocusRequester
                            else -> null
                        }
                        if (target == null) {
                            false
                        } else {
                            if (event.type == KeyEventType.KeyDown) {
                                target.requestFocus()
                            }
                            true
                        }
                    }
                    .horizontalScroll(scrollState)
                    .padding(
                        start = TelevisionFocusedItemOverflow,
                        top = TelevisionFocusedItemOverflow,
                        end = trailingSpace + TelevisionFocusedItemOverflow,
                        bottom = TelevisionFocusedItemOverflow,
                    ),
            ) {
                section.items.forEachIndexed { index, item ->
                    TelevisionHomeCard(
                        item = item,
                        colors = colors,
                        modifier = Modifier
                            .focusRequester(itemFocusRequesters[index]),
                        onFocused = {
                            focusedIndex = index
                            onItemFocused(index)
                            onSectionFocused()
                        },
                        onClick = { onSelected(item) },
                    )
                }
                TelevisionHomeViewAllCard(
                    section = section,
                    colors = colors,
                    onFocused = {
                        focusedIndex = section.items.size
                        onItemFocused(section.items.size)
                        onSectionFocused()
                    },
                    onClick = onViewAll,
                    modifier = Modifier
                        .focusRequester(itemFocusRequesters[section.items.size])
                        .onPreviewKeyEvent { event -> televisionHomeConsumesEndOfRailKey(event.key) },
                )
            }
        }
    }
}

@Composable
private fun TelevisionHomeCard(
    item: SharedHomeCollectionItemUi,
    colors: NaviampColors,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TelevisionFocusableCard(
        colors = colors,
        width = TelevisionHomeCardWidth,
        onFocused = onFocused,
        onClick = onClick,
        modifier = modifier,
    ) { focused ->
        val artworkShape = RoundedCornerShape(resolvedMediaArtworkCornerRadius(item.mediaKind, TelevisionHomeCardWidth, 7.dp))
        HomeCollectionArtwork(
            item,
            colors,
            TelevisionHomeCardWidth,
            Modifier.televisionMediaArtworkFocusEffect(focused, colors, artworkShape),
        )
        TelevisionCardLabels(item.displayTitle(), item.displaySubtitle(), colors)
    }
}

@Composable
private fun TelevisionHomeViewAllCard(
    section: SharedHomeCollectionSectionUi,
    colors: NaviampColors,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TelevisionFocusableCard(
        colors = colors,
        width = TelevisionHomeCardWidth,
        onFocused = onFocused,
        onClick = onClick,
        modifier = modifier.testTag("$TelevisionHomeViewAllTestTagPrefix${section.id}"),
    ) { focused ->
        val shape = RoundedCornerShape(12.dp)
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .requiredSize(TelevisionHomeCardWidth)
                .televisionMediaArtworkFocusEffect(focused, colors, shape)
                .clip(shape)
                .background(colors.controlSurface.copy(alpha = 0.92f)),
        ) {
            Icon(
                imageVector = NaviampIcons.ChevronRight,
                contentDescription = null,
                tint = colors.primaryText,
                modifier = Modifier.size(42.dp),
            )
        }
        TelevisionCardLabels(stringResource(Res.string.tv_view_all), section.localizedTitle(), colors)
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
internal fun TelevisionHomeCollection(
    page: SharedHomeCollectionPageUi,
    colors: NaviampColors,
    actions: NaviampHomeActions,
    mediaActions: NaviampMediaActions,
    topNavigationFocusRequester: FocusRequester,
) {
    val items = page.section.items
    val itemKeys = items.map { item -> "${item.mediaKind}:${item.mediaItem.id}" }
    val focusRequesters = remember(itemKeys) { List(items.size) { FocusRequester() } }
    val backFocusRequester = remember(page.section.id) { FocusRequester() }
    val gridState = rememberLazyGridState()
    val density = LocalDensity.current
    val focusedRowInsetPx = with(density) { TelevisionGridFocusedRowTopInset.roundToPx() }
    var focusedRowStart by remember { mutableStateOf<Int?>(null) }
    val gridFocus = rememberTelevisionGridFocus(gridState, focusRequesters::getOrNull, focusedRowInsetPx) { index ->
        items.getOrNull(index)?.let { dispatchHomeCollectionItem(it, actions, mediaActions) }
    }

    LaunchedEffect(page.section.id, itemKeys) {
        if (items.isNotEmpty()) gridFocus.focus(0) else backFocusRequester.requestFocus()
    }
    LaunchedEffect(focusedRowStart) {
        if (!gridFocus.isMoving) focusedRowStart?.let { gridState.requestScrollToItem(it, -focusedRowInsetPx) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            TelevisionTextButton(
                label = stringResource(Res.string.common_back),
                colors = colors,
                calmFocus = true,
                onClick = actions.onCollectionBack,
                modifier = Modifier
                    .focusRequester(backFocusRequester)
                    .testTag(TelevisionHomeCollectionBackTestTag)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp) {
                            topNavigationFocusRequester.requestFocus()
                            true
                        } else {
                            false
                        }
                    },
            )
            Text(
                page.section.localizedTitle(),
                color = colors.primaryText,
                fontSize = 28.sp,
                fontWeight = FontWeight.Black,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 14.dp),
            )
            Spacer(Modifier.weight(1f))
            Text(pluralStringResource(Res.plurals.tv_item_count, items.size, items.size), color = colors.secondaryText, fontSize = 15.sp)
        }
        if (items.isEmpty()) {
            Text(stringResource(Res.string.tv_this_collection_is_empty), color = colors.secondaryText, fontSize = 20.sp)
        } else {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val columnCount = televisionHomeCollectionColumnCount(maxWidth)
                CompositionLocalProvider(LocalBringIntoViewSpec provides TelevisionGridBringIntoViewSpec) {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(columnCount),
                        state = gridState,
                        horizontalArrangement = Arrangement.spacedBy(TelevisionGridSpacing),
                        verticalArrangement = Arrangement.spacedBy(22.dp),
                        contentPadding = PaddingValues(TelevisionFocusedItemOverflow),
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag(TelevisionHomeCollectionTestTag)
                            .onFocusChanged { if (!it.hasFocus) gridFocus.cancel() },
                    ) {
                        gridItemsIndexed(
                            items,
                            key = { _, item -> "${item.mediaKind}:${item.mediaItem.id}" },
                        ) { index, item ->
                            TelevisionHomeCard(
                                item = item,
                                colors = colors,
                                onFocused = { focusedRowStart = televisionGridRowStart(index, columnCount) },
                                onClick = { dispatchHomeCollectionItem(item, actions, mediaActions) },
                                modifier = Modifier
                                    .focusRequester(focusRequesters[index])
                                    .testTag("$TelevisionHomeCollectionItemTestTagPrefix$index")
                                    .onPreviewKeyEvent { event ->
                                        gridFocus.onKey(
                                            event, index, items.size, columnCount,
                                            onUpFromFirstRow = { backFocusRequester.requestFocus() },
                                        )
                                    },
                            )
                        }
                    }
                }
            }
        }
    }
}

internal fun televisionHomeCollectionColumnCount(availableWidth: Dp): Int =
    ((availableWidth + TelevisionGridSpacing) / (TelevisionHomeCardWidth + TelevisionGridSpacing))
        .toInt()
        .coerceAtLeast(1)

internal fun televisionLibraryShortcuts(): List<Char> = listOf('#') + ('A'..'Z')

internal fun televisionLibrarySection(title: String): Char =
    app.naviamp.domain.library.libraryTitleLetter(title)

internal fun televisionLibraryShortcutTarget(titles: List<String>, shortcut: Char): Int? =
    app.naviamp.domain.library.libraryLetterJumpIndex(titles, shortcut).takeIf { it >= 0 }

@Composable
internal fun TelevisionInternetRadio(
    screen: NaviampInternetRadioScreenUi,
    colors: NaviampColors,
    actions: NaviampInternetRadioActions,
    topNavigationFocusRequester: FocusRequester,
    entryFocusGeneration: Int? = null,
    onEntryFocusHandled: (Int) -> Unit = {},
) {
    val stations = screen.stations.sortedBy { it.item.title.lowercase() }
    val newFocusRequester = remember { FocusRequester() }
    val refreshFocusRequester = remember { FocusRequester() }
    val stationFocusRequesters = remember(stations.map { it.item.id }) {
        List(stations.size) { FocusRequester() }
    }
    var actionStation by remember { mutableStateOf<NaviampInternetRadioStationUi?>(null) }
    var editingStation by remember { mutableStateOf<NaviampInternetRadioStationUi?>(null) }
    var deletingStation by remember { mutableStateOf<NaviampInternetRadioStationUi?>(null) }
    var creatingStation by remember { mutableStateOf(false) }

    LaunchedEffect(entryFocusGeneration, stations) {
        entryFocusGeneration?.let { generation ->
            withFrameNanos { }
            (stationFocusRequesters.firstOrNull() ?: newFocusRequester).requestFocus()
            onEntryFocusHandled(generation)
        }
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxSize().padding(horizontal = 30.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(Res.string.tv_library_internet_radio), color = colors.primaryText, fontSize = 30.sp, fontWeight = FontWeight.Black)
            Spacer(Modifier.weight(1f))
            TelevisionTextButton(
                stringResource(Res.string.tv_new_station),
                colors,
                calmFocus = true,
                onClick = { creatingStation = true },
                modifier = Modifier
                    .focusRequester(newFocusRequester)
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (event.key) {
                            Key.DirectionUp -> {
                                topNavigationFocusRequester.requestFocus()
                                true
                            }
                            Key.DirectionRight -> {
                                refreshFocusRequester.requestFocus()
                                true
                            }
                            Key.DirectionDown -> stationFocusRequesters.firstOrNull()?.requestFocus() == true
                            else -> false
                        }
                    },
            )
            Box(Modifier.padding(start = 10.dp)) {
                TelevisionTextButton(
                    stringResource(Res.string.library_refresh),
                    colors,
                    enabled = !screen.refreshing,
                    calmFocus = true,
                    onClick = actions.onRefresh,
                    modifier = Modifier
                        .focusRequester(refreshFocusRequester)
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (event.key) {
                                Key.DirectionUp -> {
                                    topNavigationFocusRequester.requestFocus()
                                    true
                                }
                                Key.DirectionLeft -> {
                                    newFocusRequester.requestFocus()
                                    true
                                }
                                Key.DirectionDown -> stationFocusRequesters.firstOrNull()?.requestFocus() == true
                                else -> false
                            }
                        },
                )
            }
        }
        screen.status?.let { Text(it.resolve(), color = colors.secondaryText, fontSize = 15.sp) }
        if (stations.isEmpty()) {
            Text(
                if (screen.refreshing) stringResource(Res.string.tv_loading_internet_radio) else stringResource(Res.string.tv_no_internet_radio_stations_are_saved),
                color = colors.secondaryText,
                fontSize = 20.sp,
            )
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                modifier = Modifier.fillMaxWidth().weight(1f),
            ) {
                itemsIndexed(stations, key = { _, station -> station.item.id }) { index, station ->
                    TelevisionInternetRadioRow(
                        station = station,
                        colors = colors,
                        focusRequester = stationFocusRequesters[index],
                        onClick = {
                            actions.onStationAction(
                                StationRowActionRequest(station.item, StationRowAction.Select),
                            )
                        },
                        onOpenActions = { actionStation = station },
                        modifier = Modifier.onPreviewKeyEvent { event ->
                            if (index == 0 && event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp) {
                                newFocusRequester.requestFocus()
                                true
                            } else false
                        },
                    )
                }
            }
        }
    }

    actionStation?.let { station ->
        NaviampPopupPresence()
        NaviampAlertDialog(
            onDismissRequest = { actionStation = null },
            title = { Text(station.item.title) },
            text = { Text(station.streamUrl) },
            confirmButton = {
                TelevisionDialogAction(
                    label = stringResource(Res.string.tv_edit),
                    colors = colors,
                    initialFocus = true,
                    onClick = {
                        actionStation = null
                        editingStation = station
                    },
                )
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TelevisionDialogAction(stringResource(Res.string.common_delete), colors, onClick = {
                        actionStation = null
                        deletingStation = station
                    })
                    TelevisionDialogAction(stringResource(Res.string.common_cancel), colors, onClick = { actionStation = null })
                }
            },
        )
    }
    if (creatingStation) {
        InternetRadioStationDialog(
            initialStation = null,
            onDismiss = { creatingStation = false },
            onConfirm = { station ->
                creatingStation = false
                actions.onSaveStation(station)
            },
        )
    }
    editingStation?.let { station ->
        InternetRadioStationDialog(
            initialStation = station,
            onDismiss = { editingStation = null },
            onConfirm = { edit ->
                editingStation = null
                actions.onSaveStation(edit)
            },
        )
    }
    deletingStation?.let { station ->
        NaviampPopupPresence()
        NaviampAlertDialog(
            onDismissRequest = { deletingStation = null },
            title = { Text(stringResource(Res.string.tv_delete_station)) },
            text = { Text(stringResource(Res.string.tv_delete_named_station, station.item.title)) },
            confirmButton = {
                TelevisionDialogAction(stringResource(Res.string.common_delete), colors, onClick = {
                    deletingStation = null
                    actions.onStationAction(StationRowActionRequest(station.item, StationRowAction.Delete))
                })
            },
            dismissButton = {
                TelevisionDialogAction(
                    label = stringResource(Res.string.common_cancel),
                    colors = colors,
                    initialFocus = true,
                    onClick = { deletingStation = null },
                )
            },
        )
    }
}

@Composable
internal fun TelevisionDialogAction(
    label: String,
    colors: NaviampColors,
    initialFocus: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val requester = remember { FocusRequester() }
    val inputMode = LocalInputModeManager.current
    LaunchedEffect(initialFocus) {
        if (!initialFocus) return@LaunchedEffect
        inputMode.requestInputMode(InputMode.Keyboard)
        repeat(TelevisionFocusRequestAttempts) {
            withFrameNanos { }
            if (requester.requestFocus()) return@LaunchedEffect
        }
    }
    TelevisionTextButton(
        label, colors, calmFocus = true, onClick = onClick,
        modifier = modifier.focusRequester(requester),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    )
}

@Composable
private fun TelevisionInternetRadioRow(
    station: NaviampInternetRadioStationUi,
    colors: NaviampColors,
    focusRequester: FocusRequester,
    onClick: () -> Unit,
    onOpenActions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionRight) {
                    onOpenActions()
                    true
                } else false
            }
            .onKeyEvent { event ->
                if (
                    event.type == KeyEventType.KeyUp &&
                    (event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.Spacebar)
                ) {
                    onClick()
                    true
                } else false
            }
            .focusable()
            .televisionFocusEffect(focused, colors, shape)
            .clip(shape)
            .background(if (focused) colors.accent.copy(alpha = 0.34f) else Color.Black.copy(alpha = 0.22f))
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        NaviampCoverArt(station.item.coverArtUrl, colors, 58.dp, 10.dp, mediaKind = SharedMediaItemKind.RadioStation)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.weight(1f)) {
            Text(
                naviampMediaText(station.item.title),
                color = colors.primaryText,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(station.streamUrl, color = colors.secondaryText, fontSize = 13.sp, maxLines = 1)
        }
        Text(stringResource(Res.string.tv_right_actions), color = colors.mutedText, fontSize = 12.sp)
    }
}

internal data class TelevisionGridFocusRequest(val index: Int, val generation: Int)

@Composable
internal fun TelevisionPlaylists(
    screen: NaviampPlaylistsScreenUi,
    colors: NaviampColors,
    actions: NaviampPlaylistsActions,
    mediaActions: NaviampMediaActions,
    topNavigationFocusRequester: FocusRequester,
    returnFocusPlaylistId: String? = null,
    onReturnFocusHandled: () -> Unit = {},
    entryFocusGeneration: Int? = null,
    onEntryFocusHandled: (Int) -> Unit = {},
) {
    val playlists = screen.playlists.sortedForPlaylistScreen(screen.sortMode, screen.recentPlaylistIds)
    var gridFocusGeneration by remember { mutableIntStateOf(0) }
    var gridFocusRequest by remember { mutableStateOf<TelevisionGridFocusRequest?>(null) }
    val enterGrid: () -> Unit = {
        if (playlists.isNotEmpty()) {
            gridFocusRequest = TelevisionGridFocusRequest(0, ++gridFocusGeneration)
        }
    }
    LaunchedEffect(entryFocusGeneration, returnFocusPlaylistId, playlists, screen.refreshing) {
        if (entryFocusGeneration == null && returnFocusPlaylistId == null) return@LaunchedEffect
        if (playlists.isNotEmpty()) {
            val index = playlists.indexOfFirst { it.id == returnFocusPlaylistId }.coerceAtLeast(0)
            gridFocusRequest = TelevisionGridFocusRequest(index, ++gridFocusGeneration)
        } else if (screen.refreshing) {
            return@LaunchedEffect
        } else {
            topNavigationFocusRequester.requestFocus()
        }
        if (returnFocusPlaylistId != null) onReturnFocusHandled()
        entryFocusGeneration?.let(onEntryFocusHandled)
    }
    val headerModifier = Modifier.onPreviewKeyEvent { event ->
        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown && playlists.isNotEmpty()) {
            enterGrid()
            true
        } else {
            false
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxSize()) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(Res.string.playlists_title), color = colors.primaryText, fontSize = 28.sp, fontWeight = FontWeight.Black)
            Spacer(Modifier.weight(1f))
            SharedPlaylistSortMode.entries.forEach { mode ->
                TelevisionTextButton(
                    label = televisionPlaylistSortLabel(mode),
                    colors = colors,
                    selected = screen.sortMode == mode,
                    onClick = { actions.onSortModeChanged(mode) },
                    modifier = headerModifier,
                )
            }
            TelevisionTextButton(
                label = if (screen.refreshing) stringResource(Res.string.tv_refreshing) else stringResource(Res.string.library_refresh),
                colors = colors,
                onClick = actions.onRefresh,
                modifier = headerModifier,
            )
        }
        screen.status?.let { Text(it.resolve(), color = colors.secondaryText, fontSize = 15.sp) }
        if (playlists.isEmpty()) {
            Text(stringResource(Res.string.playlist_membership_empty), color = colors.secondaryText, fontSize = 20.sp)
        } else {
            TelevisionMediaGrid(
                items = playlists.map { playlist ->
                    TelevisionMediaGridItem(
                        key = "playlist:${playlist.id}",
                        title = playlist.title,
                        subtitle = playlist.offlineAvailability?.let { offlineAvailabilityLabel(it) }
                            ?: playlist.trackCount?.let { televisionTrackCountLabel(it) } ?: playlist.subtitle,
                        coverArtUrl = playlist.coverArtUrl ?: playlist.coverArtUrls.firstOrNull(),
                        mediaKind = SharedMediaItemKind.Playlist,
                        action = {
                            mediaActions.onMediaItemAction(
                                playlist.playlistActionRequest(NaviampPlaylistMediaCommand.Select),
                            )
                        },
                    )
                },
                colors = colors,
                focusRequest = gridFocusRequest,
                onUpFromFirstRow = {
                    topNavigationFocusRequester.requestFocus()
                    Unit
                },
            )
        }
    }
}

internal data class TelevisionMediaGridItem(
    val key: String,
    val title: String,
    val subtitle: String,
    val coverArtUrl: String?,
    val mediaKind: SharedMediaItemKind,
    val action: () -> Unit,
)


@Composable
internal fun TelevisionSearch(
    screen: NaviampSearchScreenUi,
    colors: NaviampColors,
    actions: NaviampSearchActions,
    mediaActions: NaviampMediaActions,
    entryFocusGeneration: Int? = null,
    onEntryFocusHandled: (Int) -> Unit = {},
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val platformTextEntry = LocalNaviampTelevisionTextEntry.current
    val inputMode = LocalInputModeManager.current
    val queryLabel = stringResource(Res.string.tv_artists_albums_or_tracks)
    val searchLabel = stringResource(Res.string.search_title)
    val cancelLabel = stringResource(Res.string.common_cancel)
    val searchFieldFocusRequester = remember { FocusRequester() }
    var searchFieldFocused by remember { mutableStateOf(false) }
    var keyboardActive by remember { mutableStateOf(false) }
    var resultsActive by remember { mutableStateOf(false) }
    var searchHeaderVisible by remember { mutableStateOf(true) }
    var returnFocusToSearch by remember { mutableStateOf(false) }
    var editingQuery by remember { mutableStateOf(false) }
    LaunchedEffect(entryFocusGeneration) {
        entryFocusGeneration?.let { generation ->
            searchHeaderVisible = true
            withFrameNanos { }
            searchFieldFocusRequester.requestFocus()
            if (platformTextEntry == null) {
                keyboardController?.show()
                keyboardActive = true
            }
            onEntryFocusHandled(generation)
        }
    }
    val submitSearch = {
        actions.onSearch()
        keyboardController?.hide()
        keyboardActive = false
    }
    val backTarget = televisionSearchBackTarget(resultsActive, searchFieldFocused, keyboardActive)
    NaviampSystemBackHandler(enabled = backTarget != TelevisionSearchBackTarget.Navigation) {
        when (backTarget) {
            TelevisionSearchBackTarget.Query -> {
                resultsActive = false
                searchHeaderVisible = true
                returnFocusToSearch = true
            }
            TelevisionSearchBackTarget.HideKeyboard -> {
                keyboardController?.hide()
                keyboardActive = false
            }
            TelevisionSearchBackTarget.Navigation -> Unit
        }
    }
    LaunchedEffect(returnFocusToSearch) {
        if (returnFocusToSearch) {
            withFrameNanos { }
            inputMode.requestInputMode(InputMode.Keyboard)
            searchFieldFocusRequester.requestFocus()
            keyboardController?.hide()
            keyboardActive = false
            returnFocusToSearch = false
        }
    }
    val results = screen.results
    val items = buildList {
        results.artists.forEach { artist ->
            add(
                TelevisionMediaGridItem(
                    key = "artist:${artist.id}",
                    title = artist.title,
                    subtitle = artist.displaySubtitle(),
                    coverArtUrl = artist.coverArtUrl,
                    mediaKind = SharedMediaItemKind.Artist,
                    action = {
                        mediaActions.onMediaItemAction(artist.artistActionRequest(NaviampArtistMediaCommand.Select))
                    },
                ),
            )
        }
        results.albums.forEach { album ->
            add(
                TelevisionMediaGridItem("album:${album.id}", album.title, album.subtitle, album.coverArtUrl, SharedMediaItemKind.Album) {
                    mediaActions.onMediaItemAction(album.albumActionRequest(NaviampArtistAlbumCommand.Select))
                },
            )
        }
        results.tracks.forEach { track ->
            add(
                TelevisionMediaGridItem("track:${track.id}", track.title, track.subtitle, track.coverArtUrl, SharedMediaItemKind.Track) {
                    mediaActions.onTrackAction(SharedTrackRowActionRequest(track, SharedTrackRowAction.Select))
                },
            )
        }
    }
    val enterResults = Modifier.onPreviewKeyEvent { event ->
        if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown && items.isNotEmpty()) {
            keyboardController?.hide()
            keyboardActive = false
            resultsActive = true
            searchHeaderVisible = false
            true
        } else {
            false
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxSize()) {
        if (searchHeaderVisible) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                val fieldModifier = Modifier.weight(1f).focusRequester(searchFieldFocusRequester).then(enterResults)
                if (platformTextEntry != null) {
                    TelevisionTextButton(
                        label = screen.query.ifBlank { queryLabel },
                        colors = colors,
                        calmFocus = true,
                        modifier = fieldModifier.testTag("television-search-query"),
                        onClick = { editingQuery = true },
                    )
                } else {
                    OutlinedTextField(
                        colors = naviampOutlinedTextFieldColors(colors),
                        value = screen.query,
                        onValueChange = actions.onQueryChanged,
                        label = { Text(queryLabel) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { submitSearch() }),
                        modifier = fieldModifier.onFocusChanged {
                            searchFieldFocused = it.isFocused
                            if (it.isFocused && !returnFocusToSearch) keyboardActive = true
                        },
                    )
                }
                TelevisionTextButton(
                    label = if (screen.searching) stringResource(Res.string.tv_searching) else searchLabel,
                    colors = colors,
                    calmFocus = true,
                    onClick = submitSearch,
                    modifier = enterResults,
                )
            }
        }
        screen.status?.takeUnless { it == app.naviamp.domain.provider.SearchStatus.Searching }?.let { Text(it.label().resolve(), color = colors.secondaryText, fontSize = 15.sp) }
        if (items.isNotEmpty()) {
            TelevisionMediaGrid(
                items = items,
                colors = colors,
                focusFirstItem = resultsActive && !screen.searching,
            )
        }
    }
    if (editingQuery && platformTextEntry != null) {
        TelevisionSearchEditor(
            request = NaviampTelevisionTextEntryRequest(screen.query, queryLabel, searchLabel, cancelLabel),
            colors = colors,
            systemTextEntry = platformTextEntry,
            onClose = { query ->
                editingQuery = false
                if (query != null) {
                    actions.onQueryChanged(query)
                    actions.onSearch()
                }
                returnFocusToSearch = true
            },
        )
    }
}

internal enum class TelevisionSearchBackTarget {
    Query,
    HideKeyboard,
    Navigation,
}

internal fun televisionSearchBackTarget(
    resultsActive: Boolean,
    searchFieldFocused: Boolean,
    keyboardActive: Boolean,
): TelevisionSearchBackTarget = when {
    resultsActive -> TelevisionSearchBackTarget.Query
    searchFieldFocused && keyboardActive -> TelevisionSearchBackTarget.HideKeyboard
    else -> TelevisionSearchBackTarget.Navigation
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
internal fun TelevisionMediaGrid(
    items: List<TelevisionMediaGridItem>,
    colors: NaviampColors,
    /** Where the first of [items] stands in a grid of [total]; the others show as [placeholderKind] until they are loaded. */
    start: Int = 0,
    total: Int = items.size,
    placeholderKind: SharedMediaItemKind = SharedMediaItemKind.Album,
    focusFirstItem: Boolean = false,
    focusRequest: TelevisionGridFocusRequest? = null,
    onItemFocused: (Int) -> Unit = {},
    onLeftFromFirstColumn: (() -> Unit)? = null,
    onUpFromFirstRow: (() -> Unit)? = null,
    gridState: androidx.compose.foundation.lazy.grid.LazyGridState = rememberLazyGridState(),
    onEndReached: (() -> Unit)? = null,
    itemTagPrefix: String = "television-grid-item:",
) {
    fun itemAt(index: Int) = items.getOrNull(index - start)
    val currentTotal by rememberUpdatedState(total)
    val isLoaded by rememberUpdatedState { index: Int -> index - start in items.indices }
    // Of the cards that exist, by position.
    val focusRequesters = remember { mutableMapOf<Int, FocusRequester>() }
    val density = LocalDensity.current
    val focusedRowInsetPx = with(density) { TelevisionGridFocusedRowTopInset.roundToPx() }
    var focusedRowStart by remember { mutableStateOf<Int?>(null) }
    val gridFocus = rememberTelevisionGridFocus(gridState, focusRequesters::get, focusedRowInsetPx, { isLoaded(it) }) { index ->
        itemAt(index)?.action?.invoke()
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val columnCount = televisionGridColumnCount(maxWidth)
        var appliedFocusGeneration by remember { mutableStateOf<Int?>(null) }
        LaunchedEffect(focusRequest?.generation) {
            if (focusRequest != null && focusRequest.generation != appliedFocusGeneration) {
                // Not while the new rows are still being applied.
                withFrameNanos { }
                snapshotFlow { focusRequest.index < currentTotal }.first { it }
                gridFocus.focus(focusRequest.index)
                appliedFocusGeneration = focusRequest.generation
            }
        }
        // Not inside the first item, where it would run again each time that row is scrolled back.
        LaunchedEffect(focusFirstItem, itemAt(0)?.key) {
            if (focusFirstItem && itemAt(0) != null) gridFocus.focus(0)
        }
        LaunchedEffect(focusedRowStart) {
            if (!gridFocus.isMoving) focusedRowStart?.let { gridState.requestScrollToItem(it, -focusedRowInsetPx) }
        }
        CompositionLocalProvider(LocalBringIntoViewSpec provides TelevisionGridBringIntoViewSpec) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(columnCount),
                state = gridState,
                horizontalArrangement = Arrangement.spacedBy(TelevisionGridSpacing),
                verticalArrangement = Arrangement.spacedBy(22.dp),
                contentPadding = PaddingValues(TelevisionFocusedItemOverflow),
                modifier = Modifier.fillMaxSize().onFocusChanged { if (!it.hasFocus) gridFocus.onFocusLost() },
            ) {
                items(count = total, key = { itemAt(it)?.key ?: "slot:$it" }) { index ->
                    val item = itemAt(index)
                    if (item == null) {
                        TelevisionMediaGridPlaceholder(placeholderKind, hasSubtitle = items.any { it.subtitle.isNotBlank() }, colors)
                        return@items
                    }
                    val focusRequester = remember { FocusRequester() }
                    DisposableEffect(index) {
                        focusRequesters[index] = focusRequester
                        onDispose { if (focusRequesters[index] === focusRequester) focusRequesters.remove(index) }
                    }
                    TelevisionMediaGridCard(
                    title = item.title,
                    subtitle = item.subtitle,
                    coverArtUrl = item.coverArtUrl,
                    mediaKind = item.mediaKind,
                    colors = colors,
                    onFocused = {
                        focusedRowStart = televisionGridRowStart(index, columnCount)
                        gridFocus.focusedIndex = index
                        onItemFocused(index)
                    },
                    onClick = item.action,
                    modifier = Modifier
                        .testTag(itemTagPrefix + item.key)
                        .focusRequester(focusRequester)
                        .onPreviewKeyEvent { event ->
                            gridFocus.onKey(
                                event, index, total, columnCount,
                                onUpFromFirstRow, onLeftFromFirstColumn, onEndReached,
                            )
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
private object TelevisionGridBringIntoViewSpec : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
}

/**
 * Moves the focus between the cards of a grid. A row that is not laid out yet takes a few frames to get the focus;
 * keys pressed in the meantime belong to the card that is on its way: direction keys count from it, so quick presses
 * lose no step, and Select opens it once it has the focus. A card whose item is not loaded yet is waited for.
 */
private class TelevisionGridFocus(
    private val gridState: androidx.compose.foundation.lazy.grid.LazyGridState,
    private val scope: CoroutineScope,
) {
    var focusRequester: (Int) -> FocusRequester? = { null }

    /** Reads snapshot state, so that [focus] notices when the item arrives. */
    var isLoaded: (Int) -> Boolean = { true }
    var focusedRowInsetPx: Int = 0
    var onOpen: (Int) -> Unit = {}
    var focusedIndex = 0
    private var job: Job? = null
    private var jobIndex = 0
    private var openOnArrival = false
    private val pendingIndex get() = jobIndex.takeIf { isMoving }

    /** The card that still has the focus must not scroll its own row back into place meanwhile. */
    val isMoving: Boolean get() = job?.isActive == true

    suspend fun focus(index: Int): Boolean {
        gridState.scrollToItem(index, -focusedRowInsetPx)
        snapshotFlow { isLoaded(index) }.first { it }
        repeat(TelevisionFocusRequestAttempts) {
            withFrameNanos { }
            if (focusRequester(index)?.requestFocus() == true) return true
        }
        return false
    }

    fun cancel() {
        job?.cancel()
    }

    /**
     * The focus went out of the grid, which ends a move. But it also goes when a long move makes the card that had it
     * unload, and then the card on its way is the only one that can get it back.
     */
    fun onFocusLost() {
        if (isLoaded(focusedIndex)) cancel()
    }

    /** Handles a key pressed on the card at [focusedIndex]; false leaves it to the default focus search. */
    fun onKey(
        event: KeyEvent,
        focusedIndex: Int,
        itemCount: Int,
        columnCount: Int,
        onUpFromFirstRow: (() -> Unit)? = null,
        onLeftFromFirstColumn: (() -> Unit)? = null,
        onEndReached: (() -> Unit)? = null,
    ): Boolean {
        if (isMoving && event.key in TelevisionSelectKeys) {
            // A card opens when the key is released. Released after the move, the new card handles it itself. One that
            // is not loaded shows nothing that could be chosen.
            if (event.type == KeyEventType.KeyUp && isLoaded(jobIndex)) openOnArrival = true
            return true
        }
        if (event.type != KeyEventType.KeyDown) return false
        val target = televisionGridTarget(event.key, pendingIndex?.coerceAtMost(itemCount - 1) ?: focusedIndex, itemCount, columnCount)
        val leave = when (event.key) {
            Key.DirectionUp -> onUpFromFirstRow
            Key.DirectionLeft -> onLeftFromFirstColumn
            Key.DirectionDown -> onEndReached
            Key.DirectionRight -> null
            else -> return false
        }
        when {
            isMoving && openOnArrival -> Unit
            target != null -> moveTo(target)
            leave != null -> {
                if (event.key != Key.DirectionDown) cancel()
                leave()
            }
            // Nowhere to go: a move on its way still has to arrive, or the focus would stay on a row scrolled away.
            else -> return isMoving
        }
        return true
    }

    private fun moveTo(index: Int) {
        cancel()
        if (focusRequester(index)?.requestFocus() == true) return
        jobIndex = index
        openOnArrival = false
        job = scope.launch {
            if (focus(index) && openOnArrival) onOpen(index)
        }
    }
}

@Composable
private fun rememberTelevisionGridFocus(
    gridState: androidx.compose.foundation.lazy.grid.LazyGridState,
    focusRequester: (Int) -> FocusRequester?,
    focusedRowInsetPx: Int,
    isLoaded: (Int) -> Boolean = { true },
    onOpen: (Int) -> Unit,
): TelevisionGridFocus {
    val scope = rememberCoroutineScope()
    return remember(gridState) { TelevisionGridFocus(gridState, scope) }.also {
        it.focusRequester = focusRequester
        it.isLoaded = isLoaded
        it.focusedRowInsetPx = focusedRowInsetPx
        it.onOpen = onOpen
    }
}

internal fun televisionGridRightTarget(currentIndex: Int, itemCount: Int): Int? =
    (currentIndex + 1).takeIf { currentIndex >= 0 && it < itemCount }

/**
 * Where a key moves the focus inside a grid, or null to leave it to the page and the default focus search. That
 * search cannot keep the column: it takes the first item of a row that is not laid out yet.
 */
internal fun televisionGridTarget(key: Key, currentIndex: Int, itemCount: Int, columnCount: Int): Int? = when (key) {
    Key.DirectionRight -> televisionGridRightTarget(currentIndex, itemCount)
    Key.DirectionLeft -> televisionGridLeftTarget(currentIndex, columnCount)
    Key.DirectionDown -> televisionGridDownTarget(currentIndex, itemCount, columnCount)
    Key.DirectionUp -> televisionGridUpTarget(currentIndex, columnCount)
    else -> null
}

internal fun televisionGridLeftTarget(currentIndex: Int, columnCount: Int): Int? =
    if (currentIndex > 0 && columnCount > 0 && currentIndex % columnCount != 0) currentIndex - 1 else null

/** The item below, or the last one when the next row is too short; null in the last row. */
internal fun televisionGridDownTarget(currentIndex: Int, itemCount: Int, columnCount: Int): Int? {
    val nextRowStart = televisionGridRowStart(currentIndex, columnCount)?.plus(columnCount) ?: return null
    return if (nextRowStart < itemCount) minOf(currentIndex + columnCount, itemCount - 1) else null
}

internal fun televisionGridUpTarget(currentIndex: Int, columnCount: Int): Int? =
    if (columnCount > 0) (currentIndex - columnCount).takeIf { it >= 0 } else null

internal fun televisionGridRowStart(itemIndex: Int, columnCount: Int): Int? =
    if (itemIndex >= 0 && columnCount > 0) itemIndex - (itemIndex % columnCount) else null

internal fun televisionGridColumnCount(availableWidth: Dp): Int =
    ((availableWidth + TelevisionGridSpacing) / (TelevisionGridCardWidth + TelevisionGridSpacing))
        .toInt()
        .coerceAtLeast(1)

/** As high as a card, for an item that is not loaded yet: nothing to read, press or focus. */
@Composable
private fun TelevisionMediaGridPlaceholder(mediaKind: SharedMediaItemKind, hasSubtitle: Boolean, colors: NaviampColors) {
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.requiredWidth(TelevisionGridCardWidth).clearAndSetSemantics { }.padding(bottom = 8.dp),
    ) {
        Box(Modifier.size(TelevisionGridArtworkSize).background(colors.controlSurface,
            RoundedCornerShape(resolvedMediaArtworkCornerRadius(mediaKind, TelevisionGridArtworkSize, 12.dp))))
        // The second line only has to be there, so any text does.
        Box(Modifier.alpha(0f)) { TelevisionCardLabels("", if (hasSubtitle) "-" else "", colors) }
    }
}

@Composable
private fun TelevisionMediaGridCard(
    title: String,
    subtitle: String,
    coverArtUrl: String?,
    mediaKind: SharedMediaItemKind,
    colors: NaviampColors,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit = {},
) {
    val cornerRadius = resolvedMediaArtworkCornerRadius(mediaKind, TelevisionGridArtworkSize, 12.dp)
    val shape = RoundedCornerShape(cornerRadius)
    TelevisionFocusableCard(
        colors = colors,
        width = TelevisionGridCardWidth,
        onFocused = onFocused,
        onClick = onClick,
        modifier = modifier,
    ) { focused ->
        NaviampCoverArt(
            coverArtUrl,
            colors,
            TelevisionGridArtworkSize,
            cornerRadius,
            Modifier.televisionMediaArtworkFocusEffect(focused, colors, shape),
            mediaKind = mediaKind,
        )
        TelevisionCardLabels(title, subtitle, colors)
    }
}

@Composable
internal fun TelevisionFocusableCard(
    colors: NaviampColors,
    width: Dp,
    onFocused: () -> Unit = {},
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (focused: Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
            .requiredWidth(width)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .onKeyEvent { event ->
                if (
                    event.type == KeyEventType.KeyUp &&
                    event.key in TelevisionSelectKeys
                ) {
                    onClick()
                    true
                } else {
                    false
                }
            }
            .focusable()
            .pointerInput(onClick) { detectTapGestures { onClick() } }
            .semantics { semanticsOnClick { onClick(); true } }
            .padding(bottom = 8.dp),
    ) {
        content(focused)
    }
}

@Composable
internal fun TelevisionCardLabels(title: String, subtitle: String, colors: NaviampColors) {
    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        Text(
            title,
            color = colors.primaryText,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
        if (subtitle.isNotBlank()) {
            Text(
                subtitle,
                color = colors.secondaryText,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
    }
}

internal fun televisionHomeSectionScrollOffset(sectionIndex: Int, contextInsetPx: Int): Int =
    if (sectionIndex > 0) -contextInsetPx.coerceAtLeast(0) else 0

internal fun televisionHomeConsumesEndOfRailKey(key: Key): Boolean = key == Key.DirectionRight

internal fun televisionHomeVerticalSectionTarget(
    currentSectionIndex: Int,
    sectionCount: Int,
    key: Key,
): Int? = if (
    currentSectionIndex < 0 || currentSectionIndex >= sectionCount
) null else when (key) {
    Key.DirectionUp -> (currentSectionIndex - 1).takeIf { it >= 0 }
    Key.DirectionDown -> (currentSectionIndex + 1).takeIf { it < sectionCount }
    else -> null
}

internal fun televisionHomeRememberedItemIndex(rememberedIndex: Int?, itemCount: Int): Int =
    if (itemCount <= 0) 0 else (rememberedIndex ?: 0).coerceIn(0, itemCount - 1)

internal data class TelevisionQueueReorderState(
    val sourceQueueIndex: Int,
    val destinationQueueIndex: Int,
    val firstUpcomingQueueIndex: Int,
    val items: List<NaviampNowPlayingItemUi>,
    val sourceItem: NaviampNowPlayingItemUi,
    val originalItems: List<NaviampNowPlayingItemUi>,
    val queueSnapshot: app.naviamp.domain.queue.PlaybackQueue? = null,
)

internal fun televisionQueueBeginReorder(
    items: List<NaviampNowPlayingItemUi>,
    itemIndex: Int,
    queueSnapshot: app.naviamp.domain.queue.PlaybackQueue? = null,
): TelevisionQueueReorderState? {
    val item = items.getOrNull(itemIndex) ?: return null
    val sourceQueueIndex = nowPlayingQueueIndex(item) ?: return null
    val firstUpcomingQueueIndex = items.firstOrNull()?.let(::nowPlayingQueueIndex) ?: return null
    return TelevisionQueueReorderState(
        sourceQueueIndex = sourceQueueIndex,
        destinationQueueIndex = sourceQueueIndex,
        firstUpcomingQueueIndex = firstUpcomingQueueIndex,
        items = items,
        sourceItem = item,
        originalItems = items,
        queueSnapshot = queueSnapshot,
    )
}

internal fun televisionQueueMoveReorder(
    state: TelevisionQueueReorderState,
    direction: Int,
): TelevisionQueueReorderState {
    val currentIndex = state.destinationQueueIndex - state.firstUpcomingQueueIndex
    val destinationIndex = (currentIndex + direction).coerceIn(state.items.indices)
    if (destinationIndex == currentIndex) return state
    val reordered = state.items.toMutableList().apply {
        add(destinationIndex, removeAt(currentIndex))
    }
    return state.copy(
        destinationQueueIndex = state.firstUpcomingQueueIndex + destinationIndex,
        items = reordered,
    )
}

internal fun televisionNowPlayingQueueItems(nowPlaying: NowPlayingUi): List<NaviampNowPlayingItemUi> =
    if (nowPlaying.isLive) {
        nowPlaying.radioStations.filterNot { it.id == nowPlaying.id }
    } else {
        nowPlaying.upNext
    }

internal fun televisionNowPlayingQueueAvailable(nowPlaying: NowPlayingUi): Boolean =
    if (nowPlaying.isLive) nowPlaying.radioStations.isNotEmpty() else nowPlaying.queueCurrentIndex != null

@Composable
internal fun TelevisionNowPlaying(
    nowPlaying: NowPlayingUi,
    playbackProgress: StateFlow<PlaybackProgress>?,
    colors: NaviampColors,
    playerColors: NaviampPlayerColors = NaviampPlayerColors.fallback(colors),
    actions: NaviampNowPlayingActions,
    interactive: Boolean = true,
    onClose: () -> Unit,
    onOpenSettings: () -> Unit,
    displaySettings: NowPlayingDisplaySettings = NowPlayingDisplaySettings(),
    contentInsets: Modifier = Modifier,
    nativeWaveform: Boolean = true,
    showWaveform: Boolean = true,
) {
    val queueButtonFocusRequester = remember { FocusRequester() }
    var queueOpen by remember { mutableStateOf(false) }
    var queueActionItem by remember { mutableStateOf<NaviampNowPlayingItemUi?>(null) }
    var queueReorder by remember { mutableStateOf<TelevisionQueueReorderState?>(null) }
    var restoreQueueButtonFocus by remember { mutableStateOf(false) }
    NaviampSystemBackHandler(enabled = interactive) {
        when {
            queueReorder != null -> queueReorder = null
            queueOpen -> {
                queueOpen = false
                queueActionItem = null
                restoreQueueButtonFocus = true
            }
            else -> onClose()
        }
    }
    LaunchedEffect(nowPlaying.id) {
        queueReorder = null
        queueActionItem = null
    }
    LaunchedEffect(nowPlaying.queueSnapshot, nowPlaying.upNext) {
        queueReorder?.let { state ->
            if (state.queueSnapshot != nowPlaying.queueSnapshot || state.originalItems != nowPlaying.upNext) {
                queueReorder = null
            }
        }
    }
    LaunchedEffect(queueOpen, restoreQueueButtonFocus) {
        if (!queueOpen && restoreQueueButtonFocus) {
            withFrameNanos { }
            queueButtonFocusRequester.requestFocus()
            restoreQueueButtonFocus = false
        }
    }
    val progress = playbackProgress?.collectAsState()?.value
        ?: PlaybackProgress(nowPlaying.positionSeconds, nowPlaying.durationSeconds)
    val duration = progress.durationSeconds ?: nowPlaying.durationSeconds
    val progressFraction = playbackFraction(progress.positionSeconds, duration).toFloat()
    val listeningModeFocusRequester = remember { FocusRequester() }
    var controlsVisible by remember(interactive) { mutableStateOf(interactive) }
    var interactionSequence by remember { mutableIntStateOf(0) }
    var consumedWakeKey by remember { mutableStateOf<Key?>(null) }
    LaunchedEffect(controlsVisible, interactionSequence, interactive, queueOpen, displaySettings.keepTelevisionControlsVisible) {
        if (interactive && controlsVisible && !queueOpen && !displaySettings.keepTelevisionControlsVisible) {
            delay(TelevisionNowPlayingControlsTimeoutMillis)
            controlsVisible = false
        }
    }
    LaunchedEffect(controlsVisible, interactive) {
        if (interactive && !controlsVisible) {
            delay(TelevisionListeningModeTransitionMillis.toLong())
            repeat(TelevisionFocusRequestAttempts) {
                withFrameNanos { }
                if (listeningModeFocusRequester.requestFocus()) return@LaunchedEffect
            }
        }
    }
    val listeningMode = !controlsVisible
    val screenProtection = rememberTelevisionScreenProtection(
        active = listeningMode && !queueOpen && queueActionItem == null,
        interactionSequence = interactionSequence,
    )
    val listeningCoverArtSize by animateDpAsState(
        targetValue = if (listeningMode) 310.dp else 270.dp,
        animationSpec = tween(TelevisionListeningModeTransitionMillis, easing = FastOutSlowInEasing),
        label = "TV listening-mode cover art size",
    )
    val listeningCoverArtRadius by animateDpAsState(
        targetValue = if (listeningMode) 22.dp else 18.dp,
        animationSpec = tween(TelevisionListeningModeTransitionMillis, easing = FastOutSlowInEasing),
        label = "TV listening-mode cover art radius",
    )
    val listeningScrubberHeight by animateDpAsState(
        targetValue = if (listeningMode) 38.dp else 30.dp,
        animationSpec = tween(TelevisionListeningModeTransitionMillis, easing = FastOutSlowInEasing),
        label = "TV listening-mode scrubber height",
    )
    val listeningScrubberPadding by animateDpAsState(
        targetValue = if (listeningMode) 5.dp else 3.dp,
        animationSpec = tween(TelevisionListeningModeTransitionMillis, easing = FastOutSlowInEasing),
        label = "TV listening-mode scrubber padding",
    )
    // Device Hub sends Space for Play/Pause. In the full-screen player it is a transport key.
    val spacebarPlayback = if (interactive) Modifier.naviampTelevisionPlaybackKeys(nowPlaying, Key.Spacebar) { request ->
        controlsVisible = true
        interactionSequence += 1
        actions.onPlaybackAction(request)
    } else Modifier
    TelevisionScreenProtectionSurface(
        protection = screenProtection,
        modifier = Modifier
            .fillMaxSize()
            .testTag("television-now-playing-protection")
            .then(spacebarPlayback)
            .onPreviewKeyEvent { event ->
                if (!interactive) return@onPreviewKeyEvent false
                when {
                    consumedWakeKey == event.key && event.type == KeyEventType.KeyUp -> {
                        consumedWakeKey = null
                        true
                    }
                    event.type != KeyEventType.KeyDown -> false
                    !controlsVisible && televisionWakesNowPlayingControls(event.key) -> {
                        controlsVisible = true
                        interactionSequence += 1
                        consumedWakeKey = event.key
                        true
                    }
                    controlsVisible -> {
                        interactionSequence += 1
                        false
                    }
                    else -> false
                }
            },
    ) {
        Column(
            modifier = Modifier.fillMaxSize().then(contentInsets).padding(horizontal = 36.dp, vertical = 24.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(34.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                NaviampCoverArt(
                    nowPlaying.coverArtUrl,
                    colors,
                    listeningCoverArtSize,
                    listeningCoverArtRadius,
                    decodeSize = 310.dp,
                    mediaKind = if (nowPlaying.isLive) SharedMediaItemKind.RadioStation else SharedMediaItemKind.Track,
                )
                if (queueOpen) {
                    TelevisionNowPlayingQueue(
                        nowPlaying = nowPlaying,
                        colors = colors,
                        reorder = queueReorder,
                        onReorderChanged = { queueReorder = it },
                        onPlay = { item ->
                            if (nowPlaying.isLive) {
                                actions.selectItem(item, NowPlayingSelectionAction.SelectRadioStation)
                            } else if (
                                nowPlaying.isPaused &&
                                nowPlayingQueueIndex(item) == nowPlaying.queueCurrentIndex
                            ) {
                                actions.playback(NowPlayingPlaybackAction.Resume)
                            } else {
                                actions.selectItem(item, NowPlayingSelectionAction.SelectQueueItem)
                            }
                        },
                        onOpenActions = { queueActionItem = it },
                        onCommitReorder = { state ->
                            if (state.queueSnapshot == nowPlaying.queueSnapshot && state.originalItems == nowPlaying.upNext) {
                                actions.moveQueueItem(
                                    state.sourceQueueIndex,
                                    state.destinationQueueIndex,
                                    state.sourceItem,
                                    expectedQueue = state.queueSnapshot,
                                )
                            }
                            queueReorder = null
                        },
                        modifier = Modifier.weight(1f),
                    )
                } else if (nowPlaying.lyricsVisible) {
                    TelevisionLyrics(nowPlaying, progress.positionSeconds, colors, Modifier.weight(1f))
                } else {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            naviampMediaText(nowPlaying.displayTitle()),
                            color = colors.primaryText,
                            fontSize = 38.sp,
                            lineHeight = 43.sp,
                            fontWeight = FontWeight.Black,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            naviampMediaText(nowPlaying.displaySubtitle()),
                            color = colors.secondaryText,
                            fontSize = 25.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val album = nowPlaying.albumLine.ifBlank { nowPlaying.albumTitle }
                        if (album.isNotBlank()) {
                            Text(album, color = colors.mutedText, fontSize = 18.sp, maxLines = 1)
                        }
                        nowPlaying.queueContext?.takeIf { displaySettings.showPlaybackSource }?.let { context ->
                            Text(
                                nowPlayingQueueContextLabel(context),
                                color = colors.secondaryText,
                                fontSize = 17.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("tv-now-playing-queue-context"),
                            )
                        }
                        if (displaySettings.showAudioInfo && nowPlaying.audioInfo.isNotBlank()) {
                            Text(nowPlaying.audioInfo, color = colors.mutedText, fontSize = 15.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            NaviampPlaybackDirection { Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(TelevisionNowPlayingScrubberTestTag)
                    .padding(horizontal = 12.dp, vertical = listeningScrubberPadding),
            ) {
                Text(
                    televisionSecondsLabel(progress.positionSeconds),
                    color = colors.secondaryText,
                    fontSize = 15.sp,
                )
                val waveformModifier = Modifier.weight(1f).height(listeningScrubberHeight)
                if (showWaveform) CompositionLocalProvider(
                    LocalNaviampRasterPresenter provides LocalNaviampRasterPresenter.current.takeIf { nativeWaveform },
                ) {
                    WaveformScrubber(
                        amplitudes = nowPlaying.waveform?.amplitudes.orEmpty(),
                        value = progressFraction.coerceIn(0f, 1f),
                        enabled = false,
                        smoothProgress = nowPlaying.isPlaying,
                        durationSeconds = duration,
                        continuousWaveform = true,
                        progressIdentity = nowPlaying.id,
                        colors = televisionWaveformColors(colors, playerColors.accent),
                        onValueChange = {},
                        onValueChangeFinished = {},
                        modifier = waveformModifier,
                    )
                } else {
                    Spacer(waveformModifier)
                }
                Text(televisionSecondsLabel(duration), color = colors.secondaryText, fontSize = 15.sp)
            } }
            AnimatedVisibility(
                visible = controlsVisible,
                enter = fadeIn(
                    tween(TelevisionListeningModeTransitionMillis, easing = FastOutSlowInEasing),
                ) + expandVertically(
                    animationSpec = tween(
                        TelevisionListeningModeTransitionMillis,
                        easing = FastOutSlowInEasing,
                    ),
                    expandFrom = Alignment.CenterVertically,
                ),
                exit = fadeOut(
                    tween(TelevisionListeningModeTransitionMillis, easing = FastOutSlowInEasing),
                ) + shrinkVertically(
                    animationSpec = tween(
                        TelevisionListeningModeTransitionMillis,
                        easing = FastOutSlowInEasing,
                    ),
                    shrinkTowards = Alignment.CenterVertically,
                ),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(86.dp)
                        .padding(top = 16.dp),
                ) {
                    NaviampPlaybackDirection { Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.align(Alignment.Center),
                    ) {
                        if (!nowPlaying.isLive) {
                            TelevisionIconButton(
                                nowPlaying.hasPrevious,
                                NaviampTransportIcons.Previous,
                                stringResource(Res.string.transport_previous),
                                colors,
                                whiteHighlight = true,
                            ) {
                                actions.playback(NowPlayingPlaybackAction.Previous)
                            }
                        }
                        TelevisionIconButton(
                            enabled = nowPlaying.canPlayPause,
                            icon = if (nowPlaying.isPlaying) NaviampTransportIcons.Pause else NaviampTransportIcons.Play,
                            description = if (nowPlaying.isPlaying) stringResource(Res.string.transport_pause) else stringResource(Res.string.transport_play),
                            colors = colors,
                            size = 64.dp,
                            prominent = true,
                            whiteHighlight = true,
                            initiallyFocused = interactive,
                        ) {
                            actions.playback(
                                when {
                                    nowPlaying.isPlaying -> NowPlayingPlaybackAction.Pause
                                    nowPlaying.isPaused -> NowPlayingPlaybackAction.Resume
                                    else -> NowPlayingPlaybackAction.PlayCurrent
                                },
                            )
                        }
                        if (!nowPlaying.isLive) {
                            TelevisionIconButton(
                                nowPlaying.hasNext,
                                NaviampTransportIcons.Next,
                                stringResource(Res.string.transport_next),
                                colors,
                                whiteHighlight = true,
                            ) {
                                actions.playback(NowPlayingPlaybackAction.Next)
                            }
                        }
                    } }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.align(Alignment.CenterEnd),
                    ) {
                        if (!nowPlaying.isLive) {
                            TelevisionIconButton(
                                nowPlaying.lyricsAvailable,
                                NaviampTransportIcons.Lyrics,
                                stringResource(Res.string.settings_lyrics_title),
                                colors,
                                size = TelevisionNowPlayingSecondaryButtonSize,
                                iconSize = TelevisionNowPlayingSecondaryIconSize,
                                selected = nowPlaying.lyricsVisible && !queueOpen,
                                whiteHighlight = true,
                            ) {
                                if (queueOpen) {
                                    queueOpen = false
                                    if (!nowPlaying.lyricsVisible) actions.display(NowPlayingDisplayAction.ToggleLyrics)
                                } else {
                                    actions.display(NowPlayingDisplayAction.ToggleLyrics)
                                }
                            }
                        }
                        TelevisionIconButton(
                            enabled = televisionNowPlayingQueueAvailable(nowPlaying),
                            icon = NaviampIcons.Queue,
                            description = stringResource(Res.string.player_queue),
                            colors = colors,
                            size = TelevisionNowPlayingSecondaryButtonSize,
                            iconSize = TelevisionNowPlayingSecondaryIconSize,
                            selected = queueOpen,
                            whiteHighlight = true,
                            focusRequester = queueButtonFocusRequester,
                        ) {
                            queueOpen = !queueOpen
                            queueActionItem = null
                            queueReorder = null
                        }
                        if (nowPlaying.isLive && nowPlaying.aurralSourceId != null && nowPlaying.aurralRadioMetadata != null) {
                            TelevisionIconButton(true, NaviampIcons.Search, stringResource(Res.string.discovery_find_in_aurral), colors,
                                size = TelevisionNowPlayingSecondaryButtonSize, iconSize = TelevisionNowPlayingSecondaryIconSize,
                                whiteHighlight = true) {
                                actions.onFindInAurral(nowPlaying.aurralSourceId, nowPlaying.id, nowPlaying.aurralRadioMetadata)
                            }
                        }
                        if (!nowPlaying.isLive) {
                            TelevisionIconButton(
                                nowPlaying.canFavorite,
                                if (nowPlaying.favoriteActive) NaviampTransportIcons.HeartFilled else NaviampTransportIcons.Heart,
                                stringResource(Res.string.tv_favorite),
                                colors,
                                size = TelevisionNowPlayingSecondaryButtonSize,
                                iconSize = TelevisionNowPlayingSecondaryIconSize,
                                selected = nowPlaying.favoriteActive,
                                whiteHighlight = true,
                                selectedKeepsDarkBackground = true,
                                iconTint = Color(0xFFFF4D5A).takeIf { nowPlaying.favoriteActive },
                            ) {
                                actions.currentTrack(NowPlayingCurrentTrackAction.ToggleFavorite)
                            }
                        }
                        if (!nowPlaying.isLive) {
                            TelevisionIconButton(
                                enabled = nowPlaying.canRepeat,
                                icon = naviampRepeatIcon(nowPlaying.repeatMode),
                                description = televisionRepeatModeDescription(nowPlaying.repeatMode),
                                colors = colors,
                                size = TelevisionNowPlayingSecondaryButtonSize,
                                iconSize = TelevisionNowPlayingSecondaryIconSize,
                                selected = nowPlaying.repeatMode != NaviampRepeatMode.Off,
                                inactive = nowPlaying.repeatMode == NaviampRepeatMode.Off,
                                whiteHighlight = true,
                            ) {
                                actions.playback(NowPlayingPlaybackAction.CycleRepeatMode)
                            }
                        }
                        if (!nowPlaying.isLive) {
                            TelevisionIconButton(
                                nowPlaying.shuffleEnabled,
                                NaviampTransportIcons.Shuffle,
                                stringResource(Res.string.transport_shuffle),
                                colors,
                                size = TelevisionNowPlayingSecondaryButtonSize,
                                iconSize = TelevisionNowPlayingSecondaryIconSize,
                                selected = nowPlaying.shuffleActive,
                                inactive = !nowPlaying.shuffleActive,
                                whiteHighlight = true,
                            ) {
                                actions.playback(NowPlayingPlaybackAction.ToggleShuffle)
                            }
                        }
                        TelevisionIconButton(
                            true,
                            NaviampIcons.Settings,
                            stringResource(Res.string.nav_settings),
                            colors,
                            size = TelevisionNowPlayingSecondaryButtonSize,
                            iconSize = TelevisionNowPlayingSecondaryIconSize,
                            whiteHighlight = true,
                            onClick = onOpenSettings,
                        )
                    }
                }
            }
        }
        if (interactive && !controlsVisible) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .size(1.dp)
                    .testTag(TelevisionNowPlayingListeningModeTestTag)
                    .focusRequester(listeningModeFocusRequester)
                    .focusable(),
            )
        }
    }
    queueActionItem?.let { item ->
        TelevisionQueueActionsDialog(
            item = item,
            colors = colors,
            onDismiss = { queueActionItem = null },
            onAction = { action ->
                actions.onQueueItemAction(nowPlayingItemActionRequest(item, action))
                queueActionItem = null
            },
        )
    }
}

@Composable
private fun TelevisionNowPlayingQueue(
    nowPlaying: NowPlayingUi,
    colors: NaviampColors,
    reorder: TelevisionQueueReorderState?,
    onReorderChanged: (TelevisionQueueReorderState?) -> Unit,
    onPlay: (NaviampNowPlayingItemUi) -> Unit,
    onOpenActions: (NaviampNowPlayingItemUi) -> Unit,
    onCommitReorder: (TelevisionQueueReorderState) -> Unit,
    modifier: Modifier = Modifier,
) {
    val stationMode = nowPlaying.isLive
    val upcoming = reorder?.items ?: televisionNowPlayingQueueItems(nowPlaying)
    val listState = rememberLazyListState()
    val currentFocusRequester = remember { FocusRequester() }
    val upcomingFocusRequesters = remember(upcoming.size) { List(upcoming.size) { FocusRequester() } }
    val currentItem = remember(nowPlaying.id, nowPlaying.isLive, nowPlaying.queueCurrentIndex) {
        NaviampNowPlayingItemUi(
            id = if (nowPlaying.isLive) {
                nowPlaying.id
            } else {
                nowPlaying.queueCurrentIndex?.let(::nowPlayingQueueItemId) ?: "current:${nowPlaying.id}"
            },
            title = nowPlaying.title,
            subtitle = nowPlaying.subtitle,
            meta = nowPlaying.albumLine.ifBlank { nowPlaying.albumTitle },
            coverArtUrl = nowPlaying.coverArtUrl,
            artistCredits = nowPlaying.artistCredits,
            mediaKind = if (nowPlaying.isLive) SharedMediaItemKind.RadioStation else SharedMediaItemKind.Track,
        )
    }
    LaunchedEffect(Unit) {
        repeat(TelevisionFocusRequestAttempts) {
            withFrameNanos { }
            val requester = upcomingFocusRequesters.firstOrNull() ?: currentFocusRequester
            if (requester.requestFocus()) return@LaunchedEffect
        }
    }
    LaunchedEffect(reorder?.destinationQueueIndex) {
        val state = reorder ?: return@LaunchedEffect
        val index = state.destinationQueueIndex - state.firstUpcomingQueueIndex
        if (index in upcomingFocusRequesters.indices) {
            withFrameNanos { }
            upcomingFocusRequesters[index].requestFocus()
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = modifier.fillMaxHeight()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                if (stationMode) stringResource(Res.string.tv_internet_radio) else stringResource(Res.string.tv_queue),
                color = colors.primaryText,
                fontSize = 22.sp,
                fontWeight = FontWeight.Black,
            )
            Spacer(Modifier.weight(1f))
            Text(
                when {
                    stationMode -> stringResource(Res.string.tv_select_play_station)
                    reorder == null -> stringResource(Res.string.tv_left_move_right_actions)
                    else -> stringResource(Res.string.tv_up_down_move_select_right_place_back_cancel)
                },
                color = colors.mutedText,
                fontSize = 13.sp,
            )
        }
        TelevisionQueueRow(
            item = currentItem,
            colors = colors,
            label = stringResource(Res.string.tv_now_playing),
            current = true,
            focusRequester = currentFocusRequester,
            onClick = { onPlay(currentItem) },
            modifier = Modifier
                .padding(horizontal = 10.dp)
                .testTag(TelevisionNowPlayingQueueCurrentTestTag)
                .onPreviewKeyEvent { event ->
                    if (
                        !stationMode &&
                        event.type == KeyEventType.KeyDown &&
                        event.key == Key.DirectionRight
                    ) {
                        onOpenActions(currentItem)
                        true
                    } else if (
                        event.type == KeyEventType.KeyDown &&
                        event.key == Key.DirectionDown &&
                        upcomingFocusRequesters.isNotEmpty()
                    ) {
                        upcomingFocusRequesters.first().requestFocus()
                        true
                    } else false
                },
        )
        LazyColumn(
            state = listState,
            verticalArrangement = Arrangement.spacedBy(7.dp),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag(TelevisionNowPlayingQueueTestTag),
        ) {
            if (upcoming.isEmpty()) item(key = "empty") {
                Text(
                    if (stationMode) stringResource(Res.string.tv_no_other_internet_radio_stations_are_saved) else stringResource(Res.string.tv_nothing_else_is_queued),
                    color = colors.secondaryText,
                    fontSize = 15.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 18.dp),
                )
            }
            itemsIndexed(
                items = upcoming,
                key = { index, _ -> "upcoming-position:$index" },
            ) { index, item ->
                val moving = reorder != null &&
                    reorder.destinationQueueIndex == reorder.firstUpcomingQueueIndex + index
                TelevisionQueueRow(
                    item = item,
                    colors = colors,
                    label = when {
                        moving -> stringResource(Res.string.tv_moving)
                        item.playNextPriority -> stringResource(Res.string.tv_play_next_uppercase)
                        else -> null
                    },
                    moving = moving,
                    focusRequester = upcomingFocusRequesters[index],
                    onClick = { onPlay(item) },
                    modifier = Modifier
                        .testTag("$TelevisionNowPlayingQueueUpcomingTestTagPrefix$index")
                        .onPreviewKeyEvent { event ->
                        when {
                            !stationMode && reorder != null &&
                                event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp -> {
                                onReorderChanged(televisionQueueMoveReorder(reorder, -1))
                                true
                            }
                            !stationMode && reorder != null &&
                                event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown -> {
                                onReorderChanged(televisionQueueMoveReorder(reorder, 1))
                                true
                            }
                            !stationMode && reorder != null &&
                                event.type == KeyEventType.KeyDown && event.key == Key.DirectionRight -> {
                                onCommitReorder(reorder)
                                true
                            }
                            !stationMode && reorder != null && event.type == KeyEventType.KeyUp &&
                                (event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.Spacebar) -> {
                                onCommitReorder(reorder)
                                true
                            }
                            !stationMode && reorder == null &&
                                event.type == KeyEventType.KeyDown && event.key == Key.DirectionLeft -> {
                                onReorderChanged(televisionQueueBeginReorder(nowPlaying.upNext, index, nowPlaying.queueSnapshot))
                                true
                            }
                            !stationMode && reorder == null &&
                                event.type == KeyEventType.KeyDown && event.key == Key.DirectionRight -> {
                                onOpenActions(item)
                                true
                            }
                            index == 0 && event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp -> {
                                currentFocusRequester.requestFocus()
                                true
                            }
                            else -> false
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun TelevisionQueueRow(
    item: NaviampNowPlayingItemUi,
    colors: NaviampColors,
    label: String?,
    focusRequester: FocusRequester,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    moving: Boolean = false,
    current: Boolean = false,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { event ->
                if (
                    event.type == KeyEventType.KeyUp &&
                    (event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.Spacebar)
                ) {
                    onClick()
                    true
                } else false
            }
            .focusable()
            .televisionFocusEffect(focused, colors, shape)
            .clip(shape)
            .background(
                when {
                    moving -> colors.accent.copy(alpha = 0.52f)
                    focused -> colors.accent.copy(alpha = 0.34f)
                    current -> colors.controlSurface.copy(alpha = 0.82f)
                    else -> Color.Black.copy(alpha = 0.22f)
                },
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        NaviampCoverArt(item.coverArtUrl, colors, 48.dp, 7.dp, mediaKind = item.mediaKind)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
            Text(
                naviampMediaText(item.title),
                color = colors.primaryText,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(naviampMediaText(item.displaySubtitle()), color = colors.secondaryText, fontSize = 13.sp, maxLines = 1)
        }
        if (item.displayMeta().isNotBlank()) Text(item.displayMeta(), color = colors.mutedText, fontSize = 12.sp)
        label?.let {
            Text(it, color = colors.primaryText, fontSize = 11.sp, fontWeight = FontWeight.Black)
        }
    }
}

@Composable
private fun TelevisionQueueActionsDialog(
    item: NaviampNowPlayingItemUi,
    colors: NaviampColors,
    onDismiss: () -> Unit,
    onAction: (NowPlayingItemAction) -> Unit,
) {
    val actions = listOf(
        NowPlayingItemAction.PlayNext to stringResource(Res.string.tv_play_next),
        NowPlayingItemAction.RemoveFromQueue to stringResource(Res.string.mix_remove),
        NowPlayingItemAction.StartRadio to stringResource(Res.string.tv_start_radio),
    )
    NaviampPopupPresence()
    NaviampDialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.68f))) {
            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier
                    .fillMaxWidth(0.72f)
                    .background(colors.controlSurface, RoundedCornerShape(18.dp))
                    .padding(28.dp),
            ) {
                Text(stringResource(Res.string.tv_queue_actions), color = colors.primaryText, fontSize = 27.sp, fontWeight = FontWeight.Black)
                Text(naviampMediaText(item.title), color = colors.primaryText, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text(naviampMediaText(item.displaySubtitle()), color = colors.secondaryText, fontSize = 16.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxWidth()) {
                    actions.forEachIndexed { index, (action, label) ->
                        TelevisionDialogAction(
                            label = label,
                            colors = colors,
                            initialFocus = index == 0,
                            onClick = { onAction(action) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Text(stringResource(Res.string.tv_back_closes_panel), color = colors.mutedText, fontSize = 14.sp)
            }
        }
    }
}

@Composable
internal fun TelevisionMiniPlayer(
    nowPlaying: NowPlayingUi,
    colors: NaviampColors,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.34f), shape)
            .padding(horizontal = 12.dp, vertical = 5.dp),
    ) {
        NaviampCoverArt(nowPlaying.coverArtUrl, colors, 36.dp, 6.dp, mediaKind = if (nowPlaying.isLive) SharedMediaItemKind.RadioStation else SharedMediaItemKind.Track)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                naviampMediaText(nowPlaying.displayTitle()),
                color = colors.primaryText,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                naviampMediaText(nowPlaying.displaySubtitle()),
                color = colors.secondaryText,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TelevisionLyrics(
    nowPlaying: NowPlayingUi,
    positionSeconds: Double?,
    colors: NaviampColors,
    modifier: Modifier = Modifier,
) {
    val listState = remember(nowPlaying.id) { LazyListState() }
    val positionMillis = positionSeconds?.times(1000)?.toLong()
    // The word fill reads a position that keeps running between progress reports, and the active
    // line changes on its own start time, not on the next report.
    val anchor = remember(nowPlaying.id) { mutableStateOf<LyricPositionAnchor?>(null) }
    val playing by rememberUpdatedState(nowPlaying.isPlaying)
    LaunchedEffect(anchor, positionMillis, nowPlaying.isPlaying) {
        anchor.value = positionMillis?.let { LyricPositionAnchor(it, currentTimeMillis()) }
    }
    val position = remember(anchor) {
        { anchor.value?.currentPositionMillis(nowMillis = currentTimeMillis(), playing = playing) }
    }
    var activeIndex by remember(nowPlaying.id) { mutableIntStateOf(-1) }
    LaunchedEffect(anchor, nowPlaying.isPlaying, nowPlaying.lyricsLines, nowPlaying.lyricsOffsetMillis) {
        snapshotFlow { anchor.value }.collectLatest {
            while (true) {
                val now = position()
                activeIndex = nowPlaying.lyricsLines.activeLyricLineIndex(now, nowPlaying.lyricsOffsetMillis)
                if (!nowPlaying.isPlaying) break
                delay(nowPlaying.lyricsLines.millisUntilNextLyricLine(now, nowPlaying.lyricsOffsetMillis) ?: break)
            }
        }
    }
    val reducedMotion = naviampReducedMotion()
    LaunchedEffect(listState, activeIndex, nowPlaying.lyricsLines, nowPlaying.lyricsOffsetMillis) {
        if (activeIndex >= 0) listState.animateToActiveLyricLine(activeIndex, reducedMotion)
    }
    val scrolling = remember(listState) { { listState.isScrollInProgress } }
    val activeBreak by rememberActiveLyricBreak(
        nowPlaying.lyricsLines, position, nowPlaying.lyricsOffsetMillis, nowPlaying.isPlaying,
    )
    when {
        nowPlaying.lyricsStatus != null -> Text(
            nowPlaying.lyricsStatus.resolve(),
            color = colors.secondaryText,
            fontSize = 22.sp,
            modifier = modifier,
        )
        nowPlaying.lyricsLines.isEmpty() -> Spacer(modifier)
        else -> BoxWithConstraints(modifier) {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(vertical = maxHeight / 2),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                itemsIndexed(
                    nowPlaying.lyricsLines,
                    key = { index, line -> "lyric:$index:${line.startMillis}:${line.text}" },
                ) { index, line ->
                    // Before the first line starts it is shown as the one to come, unless the dots of
                    // an introduction already say so: a bold line under them would read as being sung.
                    val active = index == activeIndex || (activeIndex < 0 && index == 0 && activeBreak == null)
                    val emphasis by animateFloatAsState(
                        targetValue = if (active) 1f else 0f,
                        animationSpec = tween(
                            durationMillis = LyricsLineTransitionMillis,
                            easing = FastOutSlowInEasing,
                        ),
                        label = "TV lyric line emphasis",
                    )
                    val inactiveColor = colors.mutedText
                    Column {
                    // An instrumental break shows above the line it leads to.
                    NaviampLyricBreakSlot(
                        lyricBreak = activeBreak?.takeIf { it.beforeLineIndex == index },
                        dotSize = 14.dp,
                        spaceBelow = 14.dp,
                        pendingColor = colors.primaryText.copy(alpha = TelevisionUnsungLyricAlpha / 2f),
                        completedColor = colors.primaryText,
                        positionMillis = position,
                        offsetMillis = nowPlaying.lyricsOffsetMillis,
                        playing = nowPlaying.isPlaying,
                        scrolling = scrolling,
                    )
                    val currentlyActive by rememberUpdatedState(active)
                    val settled by remember { derivedStateOf { currentlyActive && emphasis >= 1f && !scrolling() } }
                    // A leaving line keeps its fill drawing until the window alone draws it, so
                    // the plain text replaces it within one window frame.
                    var fillInCompositor by remember { mutableStateOf(false) }
                    if (line.cues.isNotEmpty() && (active || fillInCompositor)) {
                        // Word-synced: each word fills for as long as it is sung, from the moment
                        // the line becomes active. The line is laid out at its full size and
                        // grows to it, so the fill is never re-measured while it moves.
                        // Television text colors are all the primary color, so unsung words are
                        // that color dimmed.
                        val rightToLeft = LocalLayoutDirection.current == LayoutDirection.Rtl
                        NaviampKaraokeLineText(
                            line = line,
                            style = TextStyle(
                                fontSize = TelevisionActiveLyricFontSize.sp,
                                lineHeight = TelevisionActiveLyricLineHeight.sp,
                                fontWeight = FontWeight.Black,
                            ),
                            pendingColor = colors.primaryText.copy(alpha = TelevisionUnsungLyricAlpha),
                            completedColor = colors.primaryText,
                            positionMillis = position,
                            offsetMillis = nowPlaying.lyricsOffsetMillis,
                            playing = nowPlaying.isPlaying,
                            settled = settled,
                            modifier = Modifier
                                .semantics { selected = active }
                                .layout { measurable, constraints ->
                                    val placeable = measurable.measure(constraints)
                                    val height = (placeable.height * televisionLyricScale(emphasis)).roundToInt()
                                    layout(placeable.width, height) { placeable.place(0, 0) }
                                }
                                .graphicsLayer {
                                    val scale = televisionLyricScale(emphasis)
                                    scaleX = scale
                                    scaleY = scale
                                    transformOrigin = TransformOrigin(if (rightToLeft) 1f else 0f, 0f)
                                },
                            onCompositorChange = { fillInCompositor = it },
                        )
                    } else {
                        Text(
                            line.text,
                            modifier = Modifier.semantics { selected = active },
                            color = androidx.compose.ui.graphics.lerp(inactiveColor, colors.primaryText, emphasis),
                            fontSize = (TelevisionLyricFontSize +
                                (TelevisionActiveLyricFontSize - TelevisionLyricFontSize) * emphasis).sp,
                            lineHeight = (26f + (TelevisionActiveLyricLineHeight - 26f) * emphasis).sp,
                            fontWeight = if (emphasis >= 0.5f) FontWeight.Black else FontWeight.Medium,
                        )
                    }
                    }
                }
            }
        }
    }
}

@Composable
internal fun TelevisionIconButton(
    enabled: Boolean,
    icon: ImageVector,
    description: String,
    colors: NaviampColors,
    selected: Boolean = false,
    size: Dp = 48.dp,
    prominent: Boolean = false,
    iconSize: Dp = if (prominent) 34.dp else 25.dp,
    inactive: Boolean = false,
    whiteHighlight: Boolean = false,
    selectedKeepsDarkBackground: Boolean = false,
    iconTint: Color? = null,
    initiallyFocused: Boolean = false,
    upFocusRequester: FocusRequester? = null,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val localFocusRequester = remember { FocusRequester() }
    val effectiveFocusRequester = focusRequester ?: localFocusRequester
    var initialFocusGranted by remember { mutableStateOf(false) }
    val inputMode = LocalInputModeManager.current
    val shape = RoundedCornerShape(999.dp)
    val usesLightSurface = televisionIconButtonUsesLightSurface(
        focused = focused,
        selected = selected,
        whiteHighlight = whiteHighlight,
        selectedKeepsDarkBackground = selectedKeepsDarkBackground,
    )
    LaunchedEffect(initiallyFocused, enabled, effectiveFocusRequester, inputMode) {
        if (initiallyFocused && enabled && !initialFocusGranted) {
            inputMode.requestInputMode(InputMode.Keyboard)
            repeat(TelevisionFocusRequestAttempts) {
                withFrameNanos { }
                if (effectiveFocusRequester.requestFocus()) {
                    initialFocusGranted = true
                    return@LaunchedEffect
                }
            }
        }
    }
    IconButton(
        onClick = {
            onClick()
            effectiveFocusRequester.requestFocus()
        },
        enabled = enabled,
        modifier = Modifier
            .requiredSize(size)
            .focusRequester(effectiveFocusRequester)
            .onPreviewKeyEvent { event ->
                if (upFocusRequester == null || event.key != Key.DirectionUp) {
                    false
                } else {
                    if (event.type == KeyEventType.KeyDown) upFocusRequester.requestFocus()
                    true
                }
            }
            .onFocusChanged { focused = it.isFocused }
            .televisionFocusEffect(focused, colors, shape)
            .clip(shape)
            .background(
                when {
                    usesLightSurface ->
                        colors.primaryText
                    selected && selectedKeepsDarkBackground -> colors.controlSurface.copy(alpha = 0.9f)
                    focused -> colors.accent.copy(alpha = if (prominent) 0.96f else 0.82f)
                    prominent -> colors.controlSurface.copy(alpha = 0.9f)
                    selected -> colors.accent.copy(alpha = 0.32f)
                    else -> colors.controlSurface.copy(alpha = 0.9f)
                },
            ),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                icon,
                contentDescription = description,
                tint = if (inactive) naviampTransportIconTint(colors, enabled, inactive = true, lightSurface = usesLightSurface)
                    else iconTint
                    ?: if (usesLightSurface) colors.background
                    else if (enabled) colors.primaryText
                    else colors.mutedText,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

internal fun televisionIconButtonUsesLightSurface(
    focused: Boolean,
    selected: Boolean,
    whiteHighlight: Boolean,
    selectedKeepsDarkBackground: Boolean,
): Boolean =
    whiteHighlight && (focused || (selected && !selectedKeepsDarkBackground))

@Composable
internal fun televisionRepeatModeDescription(mode: NaviampRepeatMode): String = when (mode) {
    NaviampRepeatMode.Off -> stringResource(Res.string.tv_repeat_off)
    NaviampRepeatMode.Queue -> stringResource(Res.string.tv_repeat_all)
    NaviampRepeatMode.Track -> stringResource(Res.string.tv_repeat_one)
}

@Composable
internal fun TelevisionTextButton(
    label: String,
    colors: NaviampColors,
    enabled: Boolean = true,
    selected: Boolean = false,
    calmFocus: Boolean = false,
    fontSize: androidx.compose.ui.unit.TextUnit = 16.sp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = when {
            calmFocus -> ButtonDefaults.buttonColors(
                containerColor = if (focused) colors.primaryText else colors.controlSurface,
                contentColor = if (focused) colors.background else colors.primaryText,
            )
            selected -> ButtonDefaults.buttonColors(
                containerColor = colors.accent.copy(alpha = 0.72f),
                contentColor = colors.primaryText,
            )
            else -> ButtonDefaults.buttonColors()
        },
        contentPadding = contentPadding,
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .then(
                if (calmFocus) Modifier else Modifier.televisionFocusEffect(focused, colors, shape),
            ),
        shape = shape,
    ) {
        Text(label, fontSize = fontSize, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun Modifier.televisionFocusEffect(
    focused: Boolean,
    colors: NaviampColors,
    shape: RoundedCornerShape,
): Modifier {
    val scale by animateFloatAsState(
        targetValue = if (focused) TelevisionFocusedScale else 1f,
        animationSpec = tween(TelevisionFocusAnimationMillis),
        label = "Television focus scale",
    )
    return this
        .zIndex(if (focused) 1f else 0f)
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
            this.shape = shape
            clip = false
        }
}

@Composable
internal fun Modifier.televisionMediaArtworkFocusEffect(
    focused: Boolean,
    colors: NaviampColors,
    shape: RoundedCornerShape,
): Modifier = televisionFocusEffect(focused, colors, shape)
    .then(
        if (focused) {
            Modifier.border(3.dp, colors.accent.copy(alpha = 0.95f), shape)
        } else {
            Modifier
        },
    )

private fun televisionSecondsLabel(seconds: Double?): String {
    val total = seconds?.takeIf { it.isFinite() && it >= 0.0 }?.roundToInt() ?: return "--:--"
    return "${total / 60}:${(total % 60).toString().padStart(2, '0')}"
}

internal fun televisionWaveformColors(colors: NaviampColors, artworkAccent: Color): NaviampColors =
    colors.copy(accent = artworkAccent.mix(colors.primaryText, 0.70f))

internal fun televisionWakesNowPlayingControls(key: Key): Boolean =
    key == Key.DirectionLeft ||
        key == Key.DirectionRight ||
        key == Key.DirectionUp ||
        key == Key.DirectionDown ||
        key == Key.DirectionCenter ||
        key == Key.Enter ||
        key == Key.Spacebar

private val TelevisionHomeCardWidth = 150.dp
private val TelevisionHomeCardSpacing = 14.dp
private val TelevisionHomeCardStride = TelevisionHomeCardWidth + TelevisionHomeCardSpacing
private const val TelevisionHomeVisibleAnchorItems = 3
private val TelevisionGridCardWidth = 136.dp
private val TelevisionGridSpacing = 14.dp
private val TelevisionGridArtworkSize = 136.dp
private val TelevisionGridFocusedRowTopInset = 26.dp
private const val TelevisionFocusRequestAttempts = 5
private val TelevisionSelectKeys = setOf(Key.DirectionCenter, Key.Enter, Key.Spacebar)
private const val TelevisionFocusAnimationMillis = 140
private const val TelevisionFocusedScale = 1.06f
private val TelevisionFocusedItemOverflow = 10.dp
private val TelevisionHomeRailSpacing = 8.dp
private val TelevisionHomeFocusedSectionTopInset = 40.dp
private val TelevisionHomeBottomFocusClearance = 360.dp
internal const val TelevisionNowPlayingControlsTimeoutMillis = 5_000L
internal const val TelevisionListeningModeTransitionMillis = 800
internal val TelevisionNowPlayingSecondaryButtonSize = 38.dp
internal val TelevisionNowPlayingSecondaryIconSize = 20.dp
internal const val TelevisionNowPlayingScrubberTestTag = "television-now-playing-scrubber"
internal const val TelevisionNowPlayingListeningModeTestTag = "television-now-playing-listening-mode"
internal const val TelevisionNowPlayingQueueTestTag = "television-now-playing-queue"
internal const val TelevisionNowPlayingQueueCurrentTestTag = "television-now-playing-queue-current"
internal const val TelevisionNowPlayingQueueUpcomingTestTagPrefix = "television-now-playing-queue-upcoming-"
internal const val TelevisionHomeViewAllTestTagPrefix = "television-home-view-all-"
internal const val TelevisionHomeCollectionTestTag = "television-home-collection"
internal const val TelevisionHomeCollectionBackTestTag = "television-home-collection-back"
internal const val TelevisionHomeCollectionItemTestTagPrefix = "television-home-collection-item-"

private const val TelevisionActiveLyricFontSize = 29f
private const val TelevisionActiveLyricLineHeight = 34f
private const val TelevisionUnsungLyricAlpha = 0.5f
private const val TelevisionLyricFontSize = 21f

/** How large an active line is drawn while it grows from, or shrinks to, the size of the others. */
private fun televisionLyricScale(emphasis: Float): Float {
    val resting = TelevisionLyricFontSize / TelevisionActiveLyricFontSize
    return resting + (1f - resting) * emphasis
}
