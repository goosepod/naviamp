package app.naviamp.ui
import app.naviamp.ui.generated.resources.*

import app.naviamp.ui.generated.resources.Res
import app.naviamp.ui.generated.resources.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.stringResource
import app.naviamp.domain.settings.TrackSwipeAction
import app.naviamp.domain.settings.TrackSwipeSettings
import kotlin.math.abs
import kotlin.math.roundToInt

val LocalTrackSwipeSettings = compositionLocalOf { TrackSwipeSettings() }
val LocalNaviampTooltipsEnabled = compositionLocalOf { true }

enum class TrackSwipeContext { Library, Related }

private fun trackSelectionAction(onSelected: (SharedTrackRowUi) -> Unit): (SharedTrackRowActionRequest) -> Unit =
    { request ->
        check(request.action == SharedTrackRowAction.Select) { "Selection-only track row received ${request.action}." }
        onSelected(request.track)
    }

@Composable
fun TrackRow(
    track: SharedTrackRowUi,
    colors: NaviampColors,
    onTrackAction: ((SharedTrackRowActionRequest) -> Unit)?,
    canSelect: Boolean,
    canStartRadio: Boolean,
    canAddToQueue: Boolean,
    canDownload: Boolean,
    canAddToPlaylist: Boolean,
    reservePopularIndicatorSpace: Boolean = false,
    modifier: Modifier = Modifier,
    background: Boolean = false,
    horizontalPadding: Dp = 0.dp,
    verticalPadding: Dp = 3.dp,
    showCoverArt: Boolean = true,
    coverArtSize: Dp = 44.dp,
    coverArtCornerRadius: Dp = 5.dp,
    titleStyle: TextStyle = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold).withNaviampFont(),
    subtitleStyle: TextStyle = TextStyle(fontSize = 11.sp).withNaviampFont(),
    metaStyle: TextStyle = TextStyle(fontSize = 13.sp, lineHeight = 16.sp).withNaviampFont(),
    titleSubtitleSpacing: Dp = 0.dp,
    showMenu: Boolean = false,
    trackNumber: Int? = null,
    trackNumberWidth: Dp = trackNumberColumnWidth(1),
    leadingContent: (@Composable RowScope.() -> Unit)? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
    swipeContext: TrackSwipeContext = TrackSwipeContext.Library,
) {
    require(onTrackAction != null || !(canSelect || canStartRadio || canAddToQueue || canDownload || canAddToPlaylist)) {
        "TrackRow requires an action handler when an action capability is enabled."
    }
    val dispatchTrackAction: (SharedTrackRowActionRequest) -> Unit = { request ->
        requireNotNull(onTrackAction) { "Track action is unavailable." }(request)
    }
    var detailsOpen by remember(track.id) { mutableStateOf(false) }
    val swipeSettings = LocalTrackSwipeSettings.current
    SwipeActionContainer(
        modifier = modifier,
        swipeRight = trackSwipeActionVisual(
            action = if (swipeContext == TrackSwipeContext.Related) swipeSettings.relatedRight else swipeSettings.libraryRight,
            track = track,
            canStartRadio = canStartRadio,
            canAddToQueue = canAddToQueue,
            canDownload = canDownload,
            canAddToPlaylist = canAddToPlaylist,
            onTrackAction = dispatchTrackAction,
        ),
        swipeLeft = trackSwipeActionVisual(
            action = if (swipeContext == TrackSwipeContext.Related) swipeSettings.relatedLeft else swipeSettings.libraryLeft,
            track = track,
            canStartRadio = canStartRadio,
            canAddToQueue = canAddToQueue,
            canDownload = canDownload,
            canAddToPlaylist = canAddToPlaylist,
            onTrackAction = dispatchTrackAction,
        ),
    ) { swipeModifier ->
    Row(
        modifier = swipeModifier
            .fillMaxWidth()
            .semantics {
                contentDescription = listOf(trackNumber?.toString().orEmpty(), track.title,
                    track.subtitle, track.meta, track.durationLabel).filter(String::isNotBlank).joinToString(", ")
            }
            .then(
                if (background) {
                    Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(Color.Black.copy(alpha = 0.12f))
                } else {
                    Modifier
                },
            )
            .let { rowModifier ->
                if (canSelect) {
                    rowModifier.clickable {
                        dispatchTrackAction(SharedTrackRowActionRequest(track, SharedTrackRowAction.Select))
                    }
                } else {
                    rowModifier
                }
            }
            .padding(horizontal = horizontalPadding, vertical = verticalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        leadingContent?.invoke(this)
        if (reservePopularIndicatorSpace || trackNumber != null || track.meta.isNotBlank()) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.width(11.dp),
                ) {
                    if (track.popular) {
                        Icon(
                            imageVector = NaviampIcons.Fire,
                            contentDescription = stringResource(Res.string.ui2_popular_track),
                            tint = colors.primaryText,
                            modifier = Modifier.size(10.dp),
                        )
                    }
                }
                if (trackNumber != null) {
                    TrackNumberColumn(
                        number = trackNumber,
                        width = trackNumberWidth,
                        color = colors.mutedText,
                        style = metaStyle,
                    )
                } else {
                    Text(naviampMediaText(track.meta), color = colors.mutedText, style = metaStyle)
                }
            }
        }
        if (showCoverArt) {
            NaviampCoverArt(track.coverArtUrl, colors, coverArtSize, coverArtCornerRadius, mediaKind = SharedMediaItemKind.Track)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(titleSubtitleSpacing)) {
            Text(naviampMediaText(track.title), color = colors.primaryText, style = titleStyle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = if (track.artistCredits.size > 1) Modifier.naviampPassTouchesToParent() else Modifier)
            if (track.artistCredits.size > 1) NaviampCreditsDirection(track.artistCredits.map { it.name }) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                ) {
                    track.artistCredits.forEachIndexed { index, credit ->
                        if (index > 0) {
                            Text(" • ", color = colors.mutedText, style = subtitleStyle)
                        }
                        Text(
                            text = naviampMediaText(credit.name),
                            color = colors.secondaryText,
                            style = subtitleStyle,
                            maxLines = 1,
                            modifier = Modifier.clickable {
                                dispatchTrackAction(
                                    SharedTrackRowActionRequest(
                                        track = track,
                                        action = SharedTrackRowAction.GoToArtist,
                                        artistId = credit.id,
                                        artistName = credit.name,
                                    ),
                                )
                            },
                        )
                    }
                    track.albumTitle?.takeIf { it.isNotBlank() }?.let { albumTitle ->
                        Text(" - $albumTitle", color = colors.secondaryText, style = subtitleStyle)
                    }
                }
            } else if (track.subtitle.isNotBlank()) {
                Text(naviampMediaText(track.subtitle), color = colors.secondaryText, style = subtitleStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (trailingContent != null) {
            trailingContent.invoke(this)
        } else if (track.durationLabel.isNotBlank() && track.durationLabel != track.meta) {
            Text(track.durationLabel, color = colors.mutedText, fontSize = 11.sp)
        }
        val rowActions = trackRowActions(
            canStartRadio = canStartRadio,
            canDownload = canDownload,
            canAddToQueue = canAddToQueue,
            canAddToPlaylist = canAddToPlaylist,
            canToggleFavorite = track.canToggleFavorite,
            favoriteActive = track.favoriteActive,
            hasAlbum = track.hasAlbum,
            hasArtist = track.hasArtist,
            canShowDetails = track.detailSections.isNotEmpty(),
            playAfterCurrentGroupLabel = stringResource(Res.string.action_play_after_current_group),
            playImmediatelyNextLabel = stringResource(Res.string.action_play_immediately_next),
        ).mapNotNull { action ->
            when (action.action) {
                NaviampAction.PlayNext -> if (canAddToQueue) {
                    NaviampRowMenuItem(
                        action.label.resolve(),
                        action.icon,
                        { dispatchTrackAction(SharedTrackRowActionRequest(track, SharedTrackRowAction.PlayNext)) },
                        action.enabled,
                    )
                } else {
                    null
                }
                NaviampAction.PlayNextTrack -> if (canAddToQueue) {
                    NaviampRowMenuItem(
                        action.label.resolve(),
                        action.icon,
                        { dispatchTrackAction(SharedTrackRowActionRequest(track, SharedTrackRowAction.PlayNextTrack)) },
                        action.enabled,
                    )
                } else {
                    null
                }
                NaviampAction.StartTrackRadio -> if (canStartRadio) {
                    NaviampRowMenuItem(
                        stringResource(Res.string.tv_start_radio),
                        action.icon,
                        { dispatchTrackAction(SharedTrackRowActionRequest(track, SharedTrackRowAction.StartRadio)) },
                        action.enabled,
                    )
                } else {
                    null
                }
                NaviampAction.PlayTrackRadioNext -> if (canStartRadio) {
                    NaviampRowMenuItem(
                        action.label.resolve(),
                        action.icon,
                        { dispatchTrackAction(SharedTrackRowActionRequest(track, SharedTrackRowAction.PlayTrackRadioNext)) },
                        action.enabled,
                    )
                } else {
                    null
                }
                NaviampAction.AddTrackRadioToQueue -> if (canStartRadio) {
                    NaviampRowMenuItem(
                        action.label.resolve(),
                        action.icon,
                        { dispatchTrackAction(SharedTrackRowActionRequest(track, SharedTrackRowAction.AddTrackRadioToQueue)) },
                        action.enabled,
                    )
                } else {
                    null
                }
                NaviampAction.DownloadTrack -> if (canDownload) {
                    NaviampRowMenuItem(
                        action.label.resolve(),
                        action.icon,
                        { dispatchTrackAction(SharedTrackRowActionRequest(track, SharedTrackRowAction.Download)) },
                        action.enabled,
                    )
                } else {
                    null
                }
                NaviampAction.AddToQueue -> if (canAddToQueue) {
                    NaviampRowMenuItem(
                        action.label.resolve(),
                        action.icon,
                        { dispatchTrackAction(SharedTrackRowActionRequest(track, SharedTrackRowAction.AddToQueue)) },
                        action.enabled,
                    )
                } else {
                    null
                }
                NaviampAction.AddToPlaylist -> if (canAddToPlaylist) {
                    NaviampRowMenuItem(
                        action.label.resolve(),
                        action.icon,
                        { dispatchTrackAction(SharedTrackRowActionRequest(track, SharedTrackRowAction.AddToPlaylist)) },
                        action.enabled,
                    )
                } else {
                    null
                }
                NaviampAction.ToggleFavorite -> if (track.canToggleFavorite) {
                    NaviampRowMenuItem(
                        action.label.resolve(),
                        if (track.favoriteActive) NaviampTransportIcons.HeartFilled else NaviampTransportIcons.Heart,
                        { dispatchTrackAction(SharedTrackRowActionRequest(track, SharedTrackRowAction.ToggleFavorite)) },
                        action.enabled,
                    )
                } else {
                    null
                }
                NaviampAction.GoToAlbum -> if (track.hasAlbum) {
                    NaviampRowMenuItem(
                        action.label.resolve(),
                        action.icon,
                        { dispatchTrackAction(SharedTrackRowActionRequest(track, SharedTrackRowAction.GoToAlbum)) },
                        action.enabled,
                    )
                } else {
                    null
                }
                NaviampAction.GoToArtist -> if (track.hasArtist) {
                    NaviampRowMenuItem(
                        action.label.resolve(),
                        action.icon,
                        { dispatchTrackAction(SharedTrackRowActionRequest(track, SharedTrackRowAction.GoToArtist)) },
                        action.enabled,
                    )
                } else {
                    null
                }
                NaviampAction.TrackDetails -> NaviampRowMenuItem(
                    action.label.resolve(),
                    action.icon,
                    { detailsOpen = true },
                    action.enabled,
                )
                else -> null
            }
        }
        if (showMenu || rowActions.isNotEmpty()) {
            NaviampRowOverflowMenu(
                colors = colors,
                items = rowActions,
            )
        }
    }
    }
    if (detailsOpen) {
        TrackDetailsDialog(
            sections = track.detailSections,
            colors = colors,
            onDismissRequest = { detailsOpen = false },
        )
    }
}

internal fun trackNumberLabel(number: Int): String = "${number.coerceAtLeast(1)}."

internal fun trackNumberColumnWidth(maxTrackNumber: Int): Dp {
    val digitCount = maxTrackNumber.coerceAtLeast(1).toString().length
    return (TrackNumberBaseWidthValue + (digitCount - 1).coerceAtLeast(0) * TrackNumberExtraDigitWidthValue).dp
}

@Composable
internal fun TrackNumberColumn(
    number: Int,
    width: Dp,
    color: Color,
    style: TextStyle = TextStyle(fontSize = 11.sp).withNaviampFont(),
) {
    Text(
        text = trackNumberLabel(number),
        color = color,
        style = style,
        maxLines = 1,
        textAlign = TextAlign.End,
        modifier = Modifier.width(width),
    )
}

private const val TrackNumberBaseWidthValue = 18
private const val TrackNumberExtraDigitWidthValue = 6

private fun trackSwipeActionVisual(
    action: TrackSwipeAction,
    track: SharedTrackRowUi,
    canStartRadio: Boolean,
    canAddToQueue: Boolean,
    canDownload: Boolean,
    canAddToPlaylist: Boolean,
    onTrackAction: (SharedTrackRowActionRequest) -> Unit,
): TrackSwipeActionVisual? {
    val rowAction = when (action) {
        TrackSwipeAction.None,
        TrackSwipeAction.Play,
        TrackSwipeAction.Remove,
        TrackSwipeAction.MoveUp,
        TrackSwipeAction.MoveDown,
        TrackSwipeAction.MoveToTop,
        TrackSwipeAction.MoveToBottom,
        -> return null
        TrackSwipeAction.PlayNext -> SharedTrackRowAction.PlayNext.takeIf { canAddToQueue }
        TrackSwipeAction.AddToQueue -> SharedTrackRowAction.AddToQueue.takeIf { canAddToQueue }
        TrackSwipeAction.AddToPlaylist -> SharedTrackRowAction.AddToPlaylist.takeIf { canAddToPlaylist }
        TrackSwipeAction.Download -> SharedTrackRowAction.Download.takeIf { canDownload }
        TrackSwipeAction.StartRadio -> SharedTrackRowAction.StartRadio.takeIf { canStartRadio }
        TrackSwipeAction.ToggleFavorite -> SharedTrackRowAction.ToggleFavorite.takeIf { track.canToggleFavorite }
        TrackSwipeAction.GoToAlbum -> SharedTrackRowAction.GoToAlbum.takeIf { track.hasAlbum }
        TrackSwipeAction.GoToArtist -> SharedTrackRowAction.GoToArtist.takeIf { track.hasArtist }
    } ?: return null
    val (label, icon) = when (action) {
        TrackSwipeAction.PlayNext -> Res.string.tv_play_next to NaviampIcons.Queue
        TrackSwipeAction.AddToQueue -> Res.string.playlist_item_add_queue to NaviampIcons.Queue
        TrackSwipeAction.AddToPlaylist -> Res.string.action_add_to_playlist to NaviampIcons.Playlist
        TrackSwipeAction.Download -> Res.string.ui2_download to NaviampIcons.Downloads
        TrackSwipeAction.StartRadio -> Res.string.tv_start_radio to NaviampTransportIcons.Radio
        TrackSwipeAction.ToggleFavorite ->
            (if (track.favoriteActive) Res.string.playlist_item_unfavorite else Res.string.tv_favorite) to
                (if (track.favoriteActive) NaviampTransportIcons.HeartFilled else NaviampTransportIcons.Heart)
        TrackSwipeAction.GoToAlbum -> Res.string.playlist_item_go_album to NaviampIcons.Album
        TrackSwipeAction.GoToArtist -> Res.string.playlist_item_go_artist to NaviampIcons.Artist
        TrackSwipeAction.None,
        TrackSwipeAction.Play,
        TrackSwipeAction.Remove,
        TrackSwipeAction.MoveUp,
        TrackSwipeAction.MoveDown,
        TrackSwipeAction.MoveToTop,
        TrackSwipeAction.MoveToBottom,
        -> return null
    }
    return TrackSwipeActionVisual(
        label = NaviampLabel.Resource(label),
        icon = icon,
        background = Color(0xFF2E7D32),
        onTriggered = { onTrackAction(SharedTrackRowActionRequest(track, rowAction)) },
    )
}

data class TrackSwipeActionVisual(
    /** Resolved where the swipe background is drawn, so it follows the selected language. */
    val label: NaviampLabel,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val background: Color,
    val onTriggered: () -> Unit,
)

@Composable
fun SwipeActionContainer(
    modifier: Modifier = Modifier,
    swipeRight: TrackSwipeActionVisual? = null,
    swipeLeft: TrackSwipeActionVisual? = null,
    clipContent: Boolean = true,
    content: @Composable (Modifier) -> Unit,
) {
    if (swipeRight == null && swipeLeft == null) {
        content(modifier)
        return
    }

    val density = LocalDensity.current
    val thresholdPx = with(density) { 72.dp.toPx() }
    val maximumOffsetPx = with(density) { 132.dp.toPx() }
    val intentDeadZonePx = with(density) { 10.dp.toPx() }
    val currentSwipeRight by rememberUpdatedState(swipeRight)
    val currentSwipeLeft by rememberUpdatedState(swipeLeft)
    var offsetX by remember { mutableStateOf(0f) }
    val visibleAction = when {
        offsetX > 0f -> swipeRight
        offsetX < 0f -> swipeLeft
        else -> null
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (clipContent) {
                    Modifier.clip(RoundedCornerShape(5.dp))
                } else {
                    Modifier
                },
            ),
    ) {
        visibleAction?.let { action ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                modifier = Modifier
                    .matchParentSize()
                    .background(action.background)
                    .padding(horizontal = 14.dp),
            ) {
                val actionLabel = action.label.resolve()
                if (offsetX < 0f) androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                Icon(action.icon, contentDescription = actionLabel, tint = if (action.icon == NaviampTransportIcons.HeartFilled) NaviampColors.Dark.favorite else Color.White, modifier = Modifier.size(20.dp))
                Text(actionLabel, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                if (offsetX > 0f) androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
            }
        }
        // A swipe cannot be performed through an accessibility service, so each swipe is also an
        // action the service lists for the row.
        val swipeRightLabel = swipeRight?.label?.resolve()
        val swipeLeftLabel = swipeLeft?.label?.resolve()?.takeIf { it != swipeRightLabel }
        content(
            Modifier
                .offset { IntOffset(offsetX.roundToInt(), 0) }
                .semantics {
                    customActions = listOfNotNull(
                        swipeRightLabel?.let { label ->
                            CustomAccessibilityAction(label) { currentSwipeRight?.onTriggered?.invoke() != null }
                        },
                        swipeLeftLabel?.let { label ->
                            CustomAccessibilityAction(label) { currentSwipeLeft?.onTriggered?.invoke() != null }
                        },
                    )
                }
                .pointerInput(swipeRight != null, swipeLeft != null, thresholdPx, intentDeadZonePx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val intentLock = SwipeGestureIntentLock(intentDeadZonePx)
                        var horizontalDistance = 0f
                        var verticalDistance = 0f
                        var released = false

                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                val movement = change.positionChange()
                                horizontalDistance += movement.x
                                verticalDistance += movement.y
                                if (!change.pressed) {
                                    released = true
                                    break
                                }

                                when (intentLock.update(horizontalDistance, verticalDistance)) {
                                    SwipeGestureIntent.Pending -> Unit
                                    SwipeGestureIntent.Vertical -> break
                                    SwipeGestureIntent.Horizontal -> {
                                        change.consume()
                                        offsetX = intentLock.horizontalDistance.coerceIn(
                                            minimumValue = if (currentSwipeLeft == null) 0f else -maximumOffsetPx,
                                            maximumValue = if (currentSwipeRight == null) 0f else maximumOffsetPx,
                                        )
                                    }
                                }
                            }

                            if (released && intentLock.intent == SwipeGestureIntent.Horizontal) {
                                val action = when {
                                    offsetX >= thresholdPx -> currentSwipeRight
                                    offsetX <= -thresholdPx -> currentSwipeLeft
                                    else -> null
                                }
                                action?.onTriggered?.invoke()
                            }
                        } finally {
                            offsetX = 0f
                        }
                    }
                },
        )
    }
}

internal enum class SwipeGestureIntent {
    Pending,
    Horizontal,
    Vertical,
}

internal class SwipeGestureIntentLock(
    private val deadZonePx: Float,
    private val horizontalDominanceRatio: Float = 1.35f,
) {
    var intent: SwipeGestureIntent = SwipeGestureIntent.Pending
        private set
    var horizontalDistance: Float = 0f
        private set

    fun update(horizontalDistance: Float, verticalDistance: Float): SwipeGestureIntent {
        this.horizontalDistance = horizontalDistance
        if (intent != SwipeGestureIntent.Pending) return intent

        val horizontalMagnitude = abs(horizontalDistance)
        val verticalMagnitude = abs(verticalDistance)
        if (maxOf(horizontalMagnitude, verticalMagnitude) < deadZonePx) return intent

        intent = if (horizontalMagnitude > verticalMagnitude * horizontalDominanceRatio) {
            SwipeGestureIntent.Horizontal
        } else {
            SwipeGestureIntent.Vertical
        }
        return intent
    }
}

fun downloadedTrackSwipeActionVisual(
    action: TrackSwipeAction,
    download: NaviampDownloadedTrackUi,
    onAction: (DownloadedTrackActionRequest) -> Unit,
): TrackSwipeActionVisual? = when (action) {
    TrackSwipeAction.Play -> TrackSwipeActionVisual(
        label = NaviampLabel.Resource(Res.string.transport_play),
        icon = NaviampTransportIcons.Play,
        background = Color(0xFF2E7D32),
        onTriggered = { onAction(DownloadedTrackActionRequest(download, DownloadedTrackAction.Select)) },
    )
    TrackSwipeAction.AddToPlaylist -> TrackSwipeActionVisual(
        label = NaviampLabel.Resource(Res.string.action_add_to_playlist),
        icon = NaviampIcons.Playlist,
        background = Color(0xFF315D9E),
        onTriggered = { onAction(DownloadedTrackActionRequest(download, DownloadedTrackAction.AddToPlaylist)) },
    )
    TrackSwipeAction.Remove -> TrackSwipeActionVisual(
        label = NaviampLabel.Resource(Res.string.action_remove_download),
        icon = NaviampIcons.Trash,
        background = Color(0xFF9B2C2C),
        onTriggered = { onAction(DownloadedTrackActionRequest(download, DownloadedTrackAction.Remove)) },
    )
    else -> null
}

@Composable
internal fun MixCard(
    album: SharedMediaItemUi,
    colors: NaviampColors,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .width(154.dp)
            .height(120.dp)
            .clip(RoundedCornerShape(resolvedMediaArtworkCornerRadius(SharedMediaItemKind.Album, 154.dp, 6.dp)))
            .clickable(onClick = onClick),
    ) {
        NaviampCoverArt(album.coverArtUrl, colors, 154.dp, 6.dp, mediaKind = SharedMediaItemKind.Album)
        Column(
            verticalArrangement = Arrangement.Bottom,
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.68f),
                    ),
                )
                .padding(8.dp),
        ) {
            Text(
                stringResource(Res.string.ui2_named_mix, album.subtitle),
                color = colors.primaryText,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                naviampMediaText(album.title),
                color = colors.secondaryText,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun HomeStationSection(
    stations: List<SharedHomeStationUi>,
    colors: NaviampColors,
    onStationSelected: (SharedHomeStationUi) -> Unit,
) {
    if (stations.isEmpty()) return

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionHeader(stringResource(Res.string.tv_home_stations).uppercase(), colors)
        stations.forEach { station ->
            StationRow(
                title = station.titleLabel.resolve(),
                subtitle = station.subtitleLabel.resolve(),
                colors = colors,
                onClick = { onStationSelected(station) },
            )
        }
    }
}

@Composable
private fun StationRow(
    title: String,
    subtitle: String,
    colors: NaviampColors,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(5.dp))
            .background(Color.Black.copy(alpha = 0.12f))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(colors.controlSurface.copy(alpha = 0.5f)),
        ) {
            Icon(NaviampIcons.InternetRadio, contentDescription = null, tint = colors.primaryText, modifier = Modifier.size(19.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = colors.primaryText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = colors.secondaryText, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(">", color = colors.mutedText, fontSize = 16.sp)
    }
}

@Composable
internal fun HomeSection(
    title: String,
    items: List<SharedMediaItemUi>,
    colors: NaviampColors,
    mediaKind: SharedMediaItemKind,
    onItemSelected: ((SharedMediaItemUi) -> Unit)? = null,
    onFavoriteToggled: ((SharedMediaItemUi) -> Unit)? = null,
    stationStyle: Boolean = false,
    emptyText: String? = null,
) {
    if (items.isEmpty() && emptyText == null) return

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionHeader(title.uppercase(), colors)
        if (items.isEmpty()) {
            Text(emptyText.orEmpty(), color = colors.secondaryText, fontSize = 13.sp)
        } else {
            items.take(6).forEach { item ->
                if (stationStyle) {
                    StationRow(
                        title = item.title,
                        subtitle = item.displaySubtitle(),
                        colors = colors,
                        onClick = { onItemSelected?.invoke(item) },
                    )
                } else {
                    SharedMediaRow(
                        item = item,
                        mediaKind = mediaKind,
                        colors = colors,
                        onClick = onItemSelected?.let { { it(item) } },
                        onFavoriteToggled = onFavoriteToggled,
                    )
                }
            }
        }
    }
}

@Composable
internal fun MediaSection(
    title: String,
    items: List<SharedMediaItemUi>,
    colors: NaviampColors,
    mediaKind: SharedMediaItemKind,
    onItemSelected: ((SharedMediaItemUi) -> Unit)? = null,
    onFavoriteToggled: ((SharedMediaItemUi) -> Unit)? = null,
) {
    if (items.isEmpty()) return

    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        SectionHeader(title.uppercase(), colors)
        items.forEach { item ->
            SharedMediaRow(
                item = item,
                mediaKind = mediaKind,
                colors = colors,
                onClick = onItemSelected?.let { { it(item) } },
                onFavoriteToggled = onFavoriteToggled,
            )
        }
    }
}

@Composable
fun SharedMediaRow(
    item: SharedMediaItemUi,
    colors: NaviampColors,
    onClick: (() -> Unit)? = null,
    menuItems: List<NaviampRowMenuItem> = emptyList(),
    onFavoriteToggled: ((SharedMediaItemUi) -> Unit)? = null,
    canSelect: Boolean = onClick != null,
    canToggleFavorite: Boolean = item.canFavorite && onFavoriteToggled != null,
    coverArtSize: Dp = 44.dp,
    coverArtCornerRadius: Dp = 5.dp,
    verticalPadding: Dp = 7.dp,
    modifier: Modifier = Modifier,
    mediaKind: SharedMediaItemKind,
) {
    val subtitle = item.displaySubtitle()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(5.dp))
            .background(Color.Black.copy(alpha = 0.12f))
            .let { rowModifier ->
                if (canSelect) {
                    rowModifier.clickable { onClick?.invoke() }
                } else {
                    rowModifier
                }
            }
            .semantics {
                contentDescription = listOf(item.title, subtitle, item.meta)
                    .filter(String::isNotBlank).joinToString(", ")
            }
            .padding(horizontal = 8.dp, vertical = verticalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val coverUrls = listOfNotNull(item.coverArtUrl).ifEmpty { item.coverArtUrls }
        MultiCoverArt(
            colors = colors,
            covers = coverUrls,
            size = coverArtSize,
            cornerRadius = resolvedMediaArtworkCornerRadius(mediaKind, coverArtSize, coverArtCornerRadius),
            mediaKind = mediaKind,
            diagnosticLabel = item.title,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    naviampMediaText(item.title),
                    color = colors.primaryText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (item.favoriteActive) {
                    Icon(
                        imageVector = NaviampTransportIcons.HeartFilled,
                        contentDescription = stringResource(Res.string.tv_favorite),
                        tint = colors.favorite,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    naviampMediaText(item.displaySubtitle()),
                    color = colors.secondaryText,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (item.meta.isNotBlank()) {
                    Text(
                        naviampMediaText(item.meta),
                        color = colors.mutedText,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        val favoriteMenuItem = if (canToggleFavorite) {
            NaviampRowMenuItem(
                label = stringResource(if (item.favoriteActive) Res.string.action_remove_favorite else Res.string.tv_favorite),
                icon = if (item.favoriteActive) NaviampTransportIcons.HeartFilled else NaviampTransportIcons.Heart,
                onClick = { onFavoriteToggled?.invoke(item) },
            )
        } else {
            null
        }
        val allMenuItems = menuItems + listOfNotNull(favoriteMenuItem)
        if (allMenuItems.isNotEmpty()) {
            NaviampRowOverflowMenu(colors = colors, items = allMenuItems)
        }
    }
}

/** As high as a [SharedMediaRow] at any text size, for an item that is not loaded yet: nothing to read, press or focus. */
@Composable
internal fun SharedMediaRowPlaceholder(colors: NaviampColors, mediaKind: SharedMediaItemKind) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(5.dp))
            .background(Color.Black.copy(alpha = 0.12f))
            .clearAndSetSemantics { }
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(44.dp).background(colors.controlSurface,
            RoundedCornerShape(resolvedMediaArtworkCornerRadius(mediaKind, 44.dp, 5.dp))))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text("", fontSize = 11.sp)
        }
    }
}

@Composable
fun SharedAlbumGridTile(
    item: SharedMediaItemUi,
    colors: NaviampColors,
    onClick: () -> Unit,
    menuItems: List<NaviampRowMenuItem> = emptyList(),
    onFavoriteToggled: ((SharedMediaItemUi) -> Unit)? = null,
    modifier: Modifier = Modifier,
    tileSize: Dp = 144.dp,
) = SharedMediaGridTile(item, SharedMediaItemKind.Album, colors, onClick, menuItems, onFavoriteToggled, modifier, tileSize)

@Composable
fun SharedMediaGridTile(
    item: SharedMediaItemUi,
    mediaKind: SharedMediaItemKind,
    colors: NaviampColors,
    onClick: () -> Unit,
    menuItems: List<NaviampRowMenuItem> = emptyList(),
    onFavoriteToggled: ((SharedMediaItemUi) -> Unit)? = null,
    modifier: Modifier = Modifier,
    tileSize: Dp = 144.dp,
) {
    val cornerRadius = resolvedMediaArtworkCornerRadius(mediaKind, tileSize, 8.dp)
    val favoriteMenuItem = if (item.canFavorite && onFavoriteToggled != null) {
        NaviampRowMenuItem(
            label = stringResource(if (item.favoriteActive) Res.string.action_remove_favorite else Res.string.tv_favorite),
            icon = if (item.favoriteActive) NaviampTransportIcons.HeartFilled else NaviampTransportIcons.Heart,
            onClick = { onFavoriteToggled(item) },
        )
    } else {
        null
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier.width(tileSize),
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(cornerRadius))
                .clickable(onClick = onClick)
                .semantics { contentDescription = item.title },
        ) {
            MultiCoverArt(colors, listOfNotNull(item.coverArtUrl).ifEmpty { item.coverArtUrls }, tileSize, cornerRadius, mediaKind = mediaKind, diagnosticLabel = item.title)
            if (item.favoriteActive) {
                Icon(
                    imageVector = NaviampTransportIcons.HeartFilled,
                    contentDescription = stringResource(Res.string.tv_favorite),
                    tint = colors.favorite,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(7.dp)
                        .size(17.dp),
                )
            }
        }
        Row(verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    naviampMediaText(item.title),
                    color = colors.primaryText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 15.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    naviampMediaText(item.displaySubtitle()),
                    color = colors.secondaryText,
                    fontSize = 11.sp,
                    lineHeight = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                item.meta.takeIf { it.isNotBlank() }?.let { meta ->
                    Spacer(Modifier.height(2.dp))
                    Text(
                        meta,
                        color = colors.mutedText,
                        fontSize = 10.sp,
                        lineHeight = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val allMenuItems = menuItems + listOfNotNull(favoriteMenuItem)
            if (allMenuItems.isNotEmpty()) {
                NaviampRowOverflowMenu(colors = colors, items = allMenuItems)
            }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
fun ArtistMixBuilderContent(
    colors: NaviampColors,
    builder: SharedArtistMixBuilderUi,
    actions: SharedArtistMixBuilderActions,
    showPlayMixButton: Boolean = true,
    showTitle: Boolean = true,
) {
    val onQueryChanged = actions.onQueryChanged
    val onSearch = actions.onSearch
    val onArtistSelected = actions.onArtistSelected
    val onArtistRemoved = actions.onArtistRemoved
    val onReset = actions.onReset
    val onPlayMix = actions.onPlay
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (showTitle) NaviampPageTitle(stringResource(Res.string.mix_artist_builder_title), colors)
            if (builder.query.isNotBlank() || builder.selectedArtists.isNotEmpty()) {
                TextButton(onClick = onReset) {
                    Text(stringResource(Res.string.common_reset), fontSize = 12.sp)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            NaviampTextField(
                value = builder.query,
                onValueChange = onQueryChanged,
                label = stringResource(Res.string.mix_search_artists),
                colors = colors,
                modifier = Modifier.weight(1f),
                onSubmit = onSearch,
            )
            Button(onClick = onSearch, modifier = Modifier.height(48.dp)) {
                Icon(
                    NaviampIcons.Search,
                    contentDescription = stringResource(Res.string.mix_search_artists),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        if (builder.selectedArtists.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                builder.selectedArtists.forEach { artist ->
                    ArtistMixSelectedArtist(
                        artist = artist,
                        colors = colors,
                        onRemove = { onArtistRemoved(artist) },
                        modifier = Modifier.widthIn(min = 128.dp, max = 220.dp),
                    )
                }
            }
        }
        (builder.status?.resolve() ?: if (builder.loading) stringResource(Res.string.mix_loading_artists) else null)?.let {
            Text(it, color = colors.secondaryText, fontSize = 12.sp)
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            builder.suggestedArtists.forEach { artist ->
                ArtistMixArtistTile(
                    artist = artist,
                    colors = colors,
                    onClick = { onArtistSelected(artist) },
                    modifier = Modifier
                        .weight(1f)
                        .widthIn(min = 148.dp, max = 220.dp),
                )
            }
        }
        if (showPlayMixButton && builder.selectedArtists.isNotEmpty()) {
            PrimaryButton(stringResource(Res.string.mix_play_mix), colors, onClick = onPlayMix)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AlbumMixBuilderContent(
    colors: NaviampColors,
    builder: SharedAlbumMixBuilderUi,
    actions: SharedAlbumMixBuilderActions,
    showPlayMixButton: Boolean = true,
    showTitle: Boolean = true,
) {
    val onQueryChanged = actions.onQueryChanged
    val onSearch = actions.onSearch
    val onAlbumSelected = actions.onAlbumSelected
    val onAlbumRemoved = actions.onAlbumRemoved
    val onReset = actions.onReset
    val onPlayMix = actions.onPlay
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (showTitle) NaviampPageTitle(stringResource(Res.string.mix_album_builder_title), colors)
            if (builder.query.isNotBlank() || builder.selectedAlbums.isNotEmpty()) {
                TextButton(onClick = onReset) {
                    Text(stringResource(Res.string.common_reset), fontSize = 12.sp)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            NaviampTextField(
                value = builder.query,
                onValueChange = onQueryChanged,
                label = stringResource(Res.string.mix_search_albums),
                colors = colors,
                modifier = Modifier.weight(1f),
                onSubmit = onSearch,
            )
            Button(onClick = onSearch, modifier = Modifier.height(48.dp)) {
                Icon(
                    NaviampIcons.Search,
                    contentDescription = stringResource(Res.string.mix_search_albums),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        if (builder.selectedAlbums.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                builder.selectedAlbums.forEach { album ->
                    AlbumMixSelectedAlbum(
                        album = album,
                        colors = colors,
                        onRemove = { onAlbumRemoved(album) },
                        modifier = Modifier.widthIn(min = 128.dp, max = 220.dp),
                    )
                }
            }
        }
        (builder.status?.resolve() ?: if (builder.loading) stringResource(Res.string.mix_loading_albums) else null)?.let {
            Text(it, color = colors.secondaryText, fontSize = 12.sp)
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            builder.suggestedAlbums.forEach { album ->
                AlbumMixAlbumTile(
                    album = album,
                    colors = colors,
                    onClick = { onAlbumSelected(album) },
                    modifier = Modifier
                        .weight(1f)
                        .widthIn(min = 148.dp, max = 220.dp),
                )
            }
        }
        if (showPlayMixButton && builder.selectedAlbums.isNotEmpty()) {
            PrimaryButton(stringResource(Res.string.mix_play_mix), colors, onClick = onPlayMix)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GenreMixBuilderContent(
    colors: NaviampColors,
    builder: SharedGenreMixBuilderUi,
    actions: SharedGenreMixBuilderActions,
    showPlayMixButton: Boolean = true,
    showTitle: Boolean = true,
) {
    val onQueryChanged = actions.onQueryChanged
    val onSearch = actions.onSearch
    val onGenreSelected = actions.onGenreSelected
    val onGenreRemoved = actions.onGenreRemoved
    val onBranchToggled = actions.onBranchToggled
    val onBranchSelected = actions.onBranchSelected
    val onReset = actions.onReset
    val onPlayMix = actions.onPlay
    LaunchedEffect(builder.initialized) {
        if (!builder.initialized) onSearch()
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (showTitle) NaviampPageTitle(stringResource(Res.string.mix_genre_builder_title), colors)
            if (builder.query.isNotBlank() || builder.selectedGenres.isNotEmpty()) {
                TextButton(onClick = onReset) {
                    Text(stringResource(Res.string.common_reset), fontSize = 12.sp)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            NaviampTextField(
                value = builder.query,
                onValueChange = onQueryChanged,
                label = stringResource(Res.string.mix_search_genres),
                colors = colors,
                modifier = Modifier.weight(1f),
                onSubmit = onSearch,
            )
            Button(onClick = onSearch, modifier = Modifier.height(48.dp)) {
                Icon(
                    NaviampIcons.Search,
                    contentDescription = stringResource(Res.string.mix_search_genres),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        if (builder.selectedGenres.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                builder.selectedGenres.forEach { genre ->
                    GenreMixSelectedGenre(
                        genre = genre,
                        colors = colors,
                        onRemove = { onGenreRemoved(genre) },
                    )
                }
            }
        }
        (builder.status?.resolve() ?: if (builder.loading) stringResource(Res.string.mix_loading_genres) else null)?.let {
            Text(it, color = colors.secondaryText, fontSize = 12.sp)
        }
        if (builder.canBrowseSongs) {
            Button(onClick = actions.onBrowseSongs, enabled = !builder.songsLoading &&
                (!builder.songsOpened || builder.songsHaveMore)) {
                Text(stringResource(when {
                    builder.songsLoading -> Res.string.library_loading_songs
                    builder.songsFailed -> Res.string.playlist_membership_retry
                    builder.songsOpened -> Res.string.genre_songs_more
                    else -> Res.string.genre_songs_browse
                }))
            }
        }
        if (builder.songsFailed) {
            Text(stringResource(Res.string.genre_songs_failed), color = colors.secondaryText)
        } else if (builder.songsOpened && !builder.songsLoading && builder.songs.isEmpty() && !builder.songsHaveMore) {
            Text(stringResource(Res.string.genre_songs_empty), color = colors.secondaryText)
        }
        builder.songs.forEach { track ->
            TrackRow(track, colors, onTrackAction = trackSelectionAction(actions.onSongSelected),
                canSelect = true, canStartRadio = false, canAddToQueue = false,
                canDownload = false, canAddToPlaylist = false)
        }
        val browsingOntology = builder.query.isBlank() &&
            (builder.treeRows.isNotEmpty() || builder.unmatchedGenres.isNotEmpty())
        if (browsingOntology) {
            if (builder.treeRows.isNotEmpty()) {
                Text(
                    stringResource(Res.string.mix_browse_genres),
                    color = colors.secondaryText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    builder.treeRows.forEach { row ->
                        GenreMixTreeRow(
                            row = row,
                            colors = colors,
                            onToggle = { onBranchToggled(row.ontologyId) },
                            onSelect = { onBranchSelected(row.ontologyId) },
                        )
                    }
                }
            }
            if (builder.unmatchedGenres.isNotEmpty()) {
                Text(
                    stringResource(Res.string.mix_other_genres),
                    color = colors.secondaryText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    builder.unmatchedGenres
                        .filterNot { unmatched -> builder.selectedGenres.any { it.id.equals(unmatched.id, true) } }
                        .forEach { genre ->
                            GenreMixGenreRow(genre, colors) { onGenreSelected(genre) }
                        }
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                builder.suggestedGenres.forEach { genre ->
                    GenreMixGenreRow(
                        genre = genre,
                        colors = colors,
                        onClick = { onGenreSelected(genre) },
                    )
                }
            }
        }
        if (showPlayMixButton && builder.selectedGenres.isNotEmpty()) {
            PrimaryButton(stringResource(Res.string.mix_play_mix), colors, onClick = onPlayMix)
        }
    }
}

@Composable
private fun GenreMixTreeRow(
    row: SharedGenreMixTreeRowUi,
    colors: NaviampColors,
    onToggle: () -> Unit,
    onSelect: () -> Unit,
) {
    val rowAction = when {
        row.selectableGenreCount > 0 && !row.selected -> onSelect
        row.expandable -> onToggle
        else -> null
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = (row.depth * 18).dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Color.Black.copy(alpha = if (row.selectableGenreCount > 0) 0.14f else 0.08f))
            .then(if (rowAction != null) Modifier.clickable(onClick = rowAction) else Modifier)
            .padding(end = 12.dp, top = 8.dp, bottom = 8.dp),
    ) {
        if (row.expandable) {
            IconButton(onClick = onToggle, modifier = Modifier.size(34.dp)) {
                Icon(
                    if (row.expanded) NaviampIcons.ChevronDown else NaviampIcons.ChevronRight,
                    contentDescription = if (row.expanded) {
                        stringResource(Res.string.mix_collapse_genre, row.title)
                    } else {
                        stringResource(Res.string.mix_expand_genre, row.title)
                    },
                    tint = colors.secondaryText,
                    modifier = Modifier.size(18.dp),
                )
            }
        } else {
            Spacer(Modifier.width(34.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                naviampMediaText(row.title),
                color = if (row.selectableGenreCount > 0) colors.primaryText else colors.secondaryText,
                fontSize = 14.sp,
                fontWeight = if (row.selectableGenreCount > 0) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = row.displaySubtitle()
            if (subtitle.isNotBlank()) {
                Text(subtitle, color = colors.secondaryText, fontSize = 11.sp)
            }
        }
    }
}

@Composable
fun SonicPathBuilderContent(
    colors: NaviampColors,
    builder: SharedSonicPathBuilderUi,
    actions: SharedSonicPathBuilderActions,
    showPathActions: Boolean = true,
    showTitle: Boolean = true,
) {
    val onStartQueryChanged = actions.onStartQueryChanged
    val onEndQueryChanged = actions.onEndQueryChanged
    val onStartSearch = actions.onStartSearch
    val onEndSearch = actions.onEndSearch
    val onStartTrackSelected = actions.onStartTrackSelected
    val onEndTrackSelected = actions.onEndTrackSelected
    val onStartTrackCleared = actions.onStartTrackCleared
    val onEndTrackCleared = actions.onEndTrackCleared
    val onCountChanged = actions.onCountChanged
    val onBuildPath = actions.onBuild
    val onReset = actions.onReset
    val onPlayPath = actions.onPlay
    val onAddPathToQueue = actions.onAddToQueue
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (showTitle) NaviampPageTitle(stringResource(Res.string.sonic_path_title), colors)
            if (
                builder.startQuery.isNotBlank() ||
                builder.endQuery.isNotBlank() ||
                builder.startTrack != null ||
                builder.endTrack != null ||
                builder.hasPath
            ) {
                TextButton(onClick = onReset) {
                    Text(stringResource(Res.string.common_reset), fontSize = 12.sp)
                }
            }
        }
        SonicPathTrackPicker(
            title = stringResource(Res.string.sonic_path_start_track),
            query = builder.startQuery,
            selectedTrack = builder.startTrack,
            suggestions = builder.startSuggestions,
            colors = colors,
            onQueryChanged = onStartQueryChanged,
            onSearch = onStartSearch,
            onTrackSelected = onStartTrackSelected,
            onTrackCleared = onStartTrackCleared,
        )
        SonicPathTrackPicker(
            title = stringResource(Res.string.sonic_path_destination_track),
            query = builder.endQuery,
            selectedTrack = builder.endTrack,
            suggestions = builder.endSuggestions,
            colors = colors,
            onQueryChanged = onEndQueryChanged,
            onSearch = onEndSearch,
            onTrackSelected = onEndTrackSelected,
            onTrackCleared = onEndTrackCleared,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                stringResource(Res.string.sonic_path_max_tracks),
                color = colors.secondaryText,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f),
            )
            Button(
                enabled = builder.count > 2,
                onClick = { onCountChanged(builder.count - 1) },
            ) {
                Text("-")
            }
            Text(builder.count.toString(), color = colors.primaryText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Button(
                enabled = builder.count < 100,
                onClick = { onCountChanged(builder.count + 1) },
            ) {
                Text("+")
            }
        }
        (builder.status?.resolve() ?: if (builder.loading) stringResource(Res.string.sonic_path_finding) else null)?.let {
            Text(it, color = colors.secondaryText, fontSize = 12.sp)
        }
        PrimaryButton(
            label = stringResource(Res.string.sonic_path_find),
            colors = colors,
            enabled = builder.canBuild && !builder.loading,
            onClick = onBuildPath,
        )
        if (builder.pathTracks.isNotEmpty()) {
            Text(
                stringResource(Res.string.sonic_path_result_title),
                color = colors.primaryText,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                builder.pathTracks.forEachIndexed { index, track ->
                    TrackRow(
                        track = track,
                        colors = colors,
                        onTrackAction = null,
                        canSelect = false,
                        canStartRadio = false,
                        canAddToQueue = false,
                        canDownload = false,
                        canAddToPlaylist = false,
                        trailingContent = {
                            Text((index + 1).toString(), color = colors.mutedText, fontSize = 11.sp)
                        },
                    )
                }
            }
            if (showPathActions) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(onClick = onPlayPath, modifier = Modifier.weight(1f)) {
                        Text(stringResource(Res.string.sonic_path_play))
                    }
                    Button(
                        onClick = onAddPathToQueue,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(Res.string.mix_add_to_queue))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SonicMixBuilderContent(
    colors: NaviampColors,
    builder: SharedSonicMixBuilderUi,
    actions: SharedSonicMixBuilderActions,
    showMixActions: Boolean = true,
    showTitle: Boolean = true,
) {
    val onQueryChanged = actions.onQueryChanged
    val onSearch = actions.onSearch
    val onTrackSelected = actions.onTrackSelected
    val onTrackRemoved = actions.onTrackRemoved
    val onTargetLengthChanged = actions.onTargetLengthChanged
    val onBiasChanged = actions.onBiasChanged
    val onIncludeSeedsChanged = actions.onIncludeSeedsChanged
    val onBuildMix = actions.onBuild
    val onReset = actions.onReset
    val onPlayMix = actions.onPlay
    val onAddMixToQueue = actions.onAddToQueue
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (showTitle) NaviampPageTitle(stringResource(Res.string.nav_sonic_mix), colors)
            if (
                builder.query.isNotBlank() ||
                builder.selectedTracks.isNotEmpty() ||
                builder.suggestedTracks.isNotEmpty() ||
                builder.hasMix
            ) {
                TextButton(onClick = onReset) {
                    Text(stringResource(Res.string.common_reset), fontSize = 12.sp)
                }
            }
        }
        if (builder.selectedTracks.isNotEmpty()) {
            BuilderTrackSectionTitle(
                label = stringResource(Res.string.mix_selected_seed_tracks),
                count = builder.selectedTracks.size,
                colors = colors,
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = 0.16f))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                builder.selectedTracks.forEach { track ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        TrackRow(
                            track = track,
                            colors = colors,
                            onTrackAction = null,
                            canSelect = false,
                            canStartRadio = false,
                            canAddToQueue = false,
                            canDownload = false,
                            canAddToPlaylist = false,
                            modifier = Modifier.weight(1f),
                        )
                        BuilderRemoveTrackButton(
                            contentDescription = stringResource(Res.string.ui2_remove_from_seed_tracks, track.title),
                            onClick = { onTrackRemoved(track) },
                        )
                    }
                }
            }
        }
        BuilderTrackSectionTitle(
            label = stringResource(Res.string.mix_find_seed_tracks),
            colors = colors,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            NaviampTextField(
                value = builder.query,
                onValueChange = onQueryChanged,
                label = stringResource(Res.string.mix_search_tracks),
                colors = colors,
                modifier = Modifier.weight(1f),
                onSubmit = onSearch,
            )
            Button(onClick = onSearch, modifier = Modifier.height(48.dp)) {
                Icon(
                    NaviampIcons.Search,
                    contentDescription = stringResource(Res.string.mix_search_tracks),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        if (builder.suggestedTracks.isNotEmpty()) {
            BuilderTrackSectionTitle(
                label = stringResource(Res.string.mix_search_results),
                count = builder.suggestedTracks.size,
                colors = colors,
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = 0.08f))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                builder.suggestedTracks.forEach { track ->
                    TrackRow(
                        track = track,
                        colors = colors,
                        onTrackAction = trackSelectionAction(onTrackSelected),
                        canSelect = true,
                        canStartRadio = false,
                        canAddToQueue = false,
                        canDownload = false,
                        canAddToPlaylist = false,
                    )
                }
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                stringResource(Res.string.mix_target_tracks),
                color = colors.secondaryText,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f),
            )
            Button(
                enabled = builder.targetLength > 5,
                onClick = { onTargetLengthChanged(builder.targetLength - 5) },
            ) {
                Text("-")
            }
            Text(builder.targetLength.toString(), color = colors.primaryText, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Button(
                enabled = builder.targetLength < 100,
                onClick = { onTargetLengthChanged(builder.targetLength + 5) },
            ) {
                Text("+")
            }
        }
        Text(stringResource(Res.string.mix_bias), color = colors.secondaryText, fontSize = 13.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SharedSonicMixBiasUi.entries.forEach { bias ->
                FilterChip(
                    onClick = { onBiasChanged(bias) },
                    selected = builder.bias == bias,
                    label = {
                        Text(bias.labelText())
                    },
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .naviampToggleRow(checked = builder.includeSeeds, role = Role.Checkbox, onCheckedChange = onIncludeSeedsChanged),
        ) {
            Checkbox(
                checked = builder.includeSeeds,
                onCheckedChange = null,
            )
            Text(
                stringResource(Res.string.mix_include_seeds),
                color = colors.primaryText,
                fontSize = 13.sp,
            )
        }
        (builder.status?.resolve() ?: if (builder.loading) stringResource(Res.string.mix_building) else null)?.let {
            Text(it, color = colors.secondaryText, fontSize = 12.sp)
        }
        PrimaryButton(
            label = stringResource(Res.string.mix_build_mix),
            colors = colors,
            enabled = builder.canBuild && !builder.loading,
            onClick = onBuildMix,
        )
        if (builder.mixTracks.isNotEmpty()) {
            Text(
                stringResource(Res.string.mix_result_title),
                color = colors.primaryText,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                builder.mixTracks.forEachIndexed { index, track ->
                    TrackRow(
                        track = track,
                        colors = colors,
                        onTrackAction = null,
                        canSelect = false,
                        canStartRadio = false,
                        canAddToQueue = false,
                        canDownload = false,
                        canAddToPlaylist = false,
                        trailingContent = {
                            Text((index + 1).toString(), color = colors.mutedText, fontSize = 11.sp)
                        },
                    )
                }
            }
            if (showMixActions) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(onClick = onPlayMix, modifier = Modifier.weight(1f)) {
                        Text(stringResource(Res.string.mix_play_mix))
                    }
                    Button(onClick = onAddMixToQueue, modifier = Modifier.weight(1f)) {
                        Text(stringResource(Res.string.mix_add_to_queue))
                    }
                }
            }
        }
    }
}

@Composable
private fun SonicPathTrackPicker(
    title: String,
    query: String,
    selectedTrack: SharedTrackRowUi?,
    suggestions: List<SharedTrackRowUi>,
    colors: NaviampColors,
    onQueryChanged: (String) -> Unit,
    onSearch: () -> Unit,
    onTrackSelected: (SharedTrackRowUi) -> Unit,
    onTrackCleared: () -> Unit,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black.copy(alpha = 0.12f))
            .padding(10.dp),
    ) {
        Text(title, color = colors.primaryText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        selectedTrack?.let { track ->
            BuilderTrackSectionTitle(
                label = stringResource(Res.string.sonic_path_selected_track),
                colors = colors,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.14f))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                TrackRow(
                    track = track,
                    colors = colors,
                    onTrackAction = null,
                    canSelect = false,
                    canStartRadio = false,
                    canAddToQueue = false,
                    canDownload = false,
                    canAddToPlaylist = false,
                    modifier = Modifier.weight(1f),
                )
                BuilderRemoveTrackButton(
                    contentDescription = stringResource(Res.string.ui2_remove_track_from, track.title, title),
                    onClick = onTrackCleared,
                )
            }
        }
        BuilderTrackSectionTitle(
            label = stringResource(Res.string.sonic_path_find_track),
            colors = colors,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            NaviampTextField(
                value = query,
                onValueChange = onQueryChanged,
                label = stringResource(Res.string.mix_search_tracks),
                colors = colors,
                modifier = Modifier.weight(1f),
                onSubmit = onSearch,
            )
            Button(onClick = onSearch, modifier = Modifier.height(48.dp)) {
                Icon(
                    NaviampIcons.Search,
                    contentDescription = stringResource(Res.string.mix_search_tracks),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        if (suggestions.isNotEmpty()) {
            BuilderTrackSectionTitle(
                label = stringResource(Res.string.mix_search_results),
                count = suggestions.size,
                colors = colors,
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.08f))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                suggestions.forEach { track ->
                    TrackRow(
                        track = track,
                        colors = colors,
                        onTrackAction = trackSelectionAction(onTrackSelected),
                        canSelect = true,
                        canStartRadio = false,
                        canAddToQueue = false,
                        canDownload = false,
                        canAddToPlaylist = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun BuilderTrackSectionTitle(
    label: String,
    colors: NaviampColors,
    count: Int? = null,
) {
    Text(
        text = count?.let { "$label ($it)" } ?: label,
        color = colors.secondaryText,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun BuilderRemoveTrackButton(
    contentDescription: String,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(
            containerColor = Color(0xFF9B2C2C),
            contentColor = Color.White,
        ),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
        modifier = Modifier.height(36.dp),
    ) {
        Icon(
            imageVector = NaviampIcons.Trash,
            contentDescription = contentDescription,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(stringResource(Res.string.mix_remove), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SharedSonicMixBiasUi.labelText(): String = when (this) {
    SharedSonicMixBiasUi.Balanced -> stringResource(Res.string.mix_bias_balanced)
    SharedSonicMixBiasUi.Favorites -> stringResource(Res.string.mix_bias_favorites)
    SharedSonicMixBiasUi.Unplayed -> stringResource(Res.string.mix_bias_unplayed)
    SharedSonicMixBiasUi.Recent -> stringResource(Res.string.mix_bias_recent)
}

@Composable
private fun ArtistMixSelectedArtist(
    artist: SharedMediaItemUi,
    colors: NaviampColors,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color.Black.copy(alpha = 0.18f))
            .clickable(onClick = onRemove)
            .padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        NaviampCoverArt(artist.coverArtUrl, colors, 30.dp, 15.dp, mediaKind = SharedMediaItemKind.Artist)
        Text(naviampMediaText(artist.title), color = colors.primaryText, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun GenreMixSelectedGenre(
    genre: SharedGenreMixItemUi,
    colors: NaviampColors,
    onRemove: () -> Unit,
) {
    Text(
        naviampMediaText(genre.title),
        color = colors.primaryText,
        fontSize = 12.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color.Black.copy(alpha = 0.18f))
            .clickable(onClick = onRemove)
            .padding(horizontal = 10.dp, vertical = 7.dp),
    )
}

@Composable
private fun GenreMixGenreRow(
    genre: SharedGenreMixItemUi,
    colors: NaviampColors,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(Color.Black.copy(alpha = 0.14f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            naviampMediaText(genre.title),
            color = colors.primaryText,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        val genreSubtitle = genre.displaySubtitle()
        if (genreSubtitle.isNotBlank()) {
            Text(genreSubtitle, color = colors.secondaryText, fontSize = 12.sp)
        }
    }
}

@Composable
private fun AlbumMixSelectedAlbum(
    album: SharedMediaItemUi,
    colors: NaviampColors,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color.Black.copy(alpha = 0.18f))
            .clickable(onClick = onRemove)
            .padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        NaviampCoverArt(album.coverArtUrl, colors, 30.dp, 4.dp, mediaKind = SharedMediaItemKind.Album)
        Text(naviampMediaText(album.title), color = colors.primaryText, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun AlbumMixAlbumTile(
    album: SharedMediaItemUi,
    colors: NaviampColors,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .height(142.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Color.Black.copy(alpha = 0.14f))
            .clickable(onClick = onClick)
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        NaviampCoverArt(album.coverArtUrl, colors, 72.dp, 6.dp, mediaKind = SharedMediaItemKind.Album)
        Text(
            naviampMediaText(album.title),
            color = colors.primaryText,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            lineHeight = 14.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            naviampMediaText(album.subtitle),
            color = colors.secondaryText,
            fontSize = 11.sp,
            lineHeight = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ArtistMixArtistTile(
    artist: SharedMediaItemUi,
    colors: NaviampColors,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .height(116.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(Color.Black.copy(alpha = 0.14f))
            .clickable(onClick = onClick)
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        NaviampCoverArt(artist.coverArtUrl, colors, 64.dp, 32.dp, mediaKind = SharedMediaItemKind.Artist)
        Text(
            naviampMediaText(artist.title),
            color = colors.primaryText,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun NaviampInternetRadioContent(
    colors: NaviampColors,
    screen: NaviampInternetRadioScreenUi,
    actions: NaviampInternetRadioActions,
) {
    InternetRadioContent(
        colors = colors,
        screen = screen,
        onStationAction = actions.onStationAction,
        onSaveStation = actions.onSaveStation,
        headerActions = {
            NaviampRowOverflowMenu(
                colors = colors,
                items = listOf(
                    NaviampRowMenuItem(stringResource(Res.string.library_refresh), NaviampIcons.Refresh, actions.onRefresh, enabled = !screen.refreshing),
                ),
            )
        },
    )
}

@Composable
fun InternetRadioContent(
    colors: NaviampColors,
    screen: NaviampInternetRadioScreenUi,
    onStationAction: (StationRowActionRequest) -> Unit,
    onSaveStation: ((NaviampInternetRadioStationEditUi) -> Unit)? = null,
    headerActions: @Composable RowScope.() -> Unit = {},
) {
    val stations = screen.stations
    var stationBeingEdited by remember { mutableStateOf<NaviampInternetRadioStationUi?>(null) }
    var stationBeingDeleted by remember { mutableStateOf<NaviampInternetRadioStationUi?>(null) }
    var creatingStation by remember { mutableStateOf(false) }
    val stationById = remember(stations) { stations.associateBy { station -> station.item.id } }
    val handleStationAction: (StationRowActionRequest) -> Unit = { request ->
        handleStationRowAction(
            request,
            StationRowActionHandlers(
                onSelect = { onStationAction(request) },
                onEdit = { item -> stationBeingEdited = stationById[item.id] },
                onDelete = { item -> stationBeingDeleted = stationById[item.id] },
            ),
        )
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            NaviampPageTitle(stringResource(Res.string.tv_library_internet_radio), colors)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onSaveStation != null) {
                    Button(
                        onClick = { creatingStation = true },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.primaryText.copy(alpha = 0.12f),
                            contentColor = colors.primaryText,
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Text(stringResource(Res.string.tv_new_station), fontSize = 12.sp)
                    }
                }
                headerActions()
            }
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
        ) {
            screen.status?.let { Text(it.resolve(), color = colors.secondaryText, fontSize = 12.sp) }
            if (stations.isEmpty()) {
                Text(stringResource(Res.string.ui2_internet_radio_empty), color = colors.secondaryText, fontSize = 12.sp)
            }
            stations.sortedBy { it.item.title.lowercase() }.forEach { station ->
                val stationItem = station.item
                SharedMediaRow(
                    item = stationItem,
                    mediaKind = SharedMediaItemKind.RadioStation,
                    colors = colors,
                    onClick = {
                        handleStationAction(StationRowActionRequest(stationItem, StationRowAction.Select))
                    },
                    menuItems = stationRowActions(
                        canEdit = onSaveStation != null,
                        canDelete = true,
                    ).mapNotNull { action ->
                        when (action.action) {
                            NaviampAction.EditStation -> NaviampRowMenuItem(
                                label = action.label.resolve(),
                                icon = action.icon,
                                onClick = {
                                    handleStationAction(StationRowActionRequest(stationItem, StationRowAction.Edit))
                                },
                                enabled = action.enabled,
                            )
                            NaviampAction.DeleteStation -> NaviampRowMenuItem(
                                label = action.label.resolve(),
                                icon = action.icon,
                                onClick = {
                                    handleStationAction(StationRowActionRequest(stationItem, StationRowAction.Delete))
                                },
                                enabled = action.enabled,
                            )
                            else -> null
                        }
                    },
                )
            }
        }
    }

    if (creatingStation) {
        InternetRadioStationDialog(
            initialStation = null,
            onDismiss = { creatingStation = false },
            onConfirm = { station ->
                creatingStation = false
                onSaveStation?.invoke(station)
            },
        )
    }

    stationBeingEdited?.let { station ->
        InternetRadioStationDialog(
            initialStation = station,
            onDismiss = { stationBeingEdited = null },
            onConfirm = { updated ->
                stationBeingEdited = null
                onSaveStation?.invoke(updated)
            },
        )
    }

    stationBeingDeleted?.let { station ->
        NaviampPopupPresence()
        NaviampAlertDialog(
            onDismissRequest = { stationBeingDeleted = null },
            title = { Text(stringResource(Res.string.tv_delete_station)) },
            text = { Text(stringResource(Res.string.ui2_delete_station_message, station.item.title)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        stationBeingDeleted = null
                        onStationAction(
                            StationRowActionRequest(
                                station = station.item,
                                action = StationRowAction.Delete,
                            ),
                        )
                    },
                ) {
                    Text(stringResource(Res.string.common_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { stationBeingDeleted = null }) {
                    Text(stringResource(Res.string.common_cancel))
                }
            },
        )
    }
}

@Composable
internal fun InternetRadioStationDialog(
    initialStation: NaviampInternetRadioStationUi?,
    onDismiss: () -> Unit,
    onConfirm: (NaviampInternetRadioStationEditUi) -> Unit,
) {
    var name by remember(initialStation?.item?.id) { mutableStateOf(initialStation?.item?.title.orEmpty()) }
    var streamUrl by remember(initialStation?.item?.id) { mutableStateOf(initialStation?.streamUrl.orEmpty()) }
    var homePageUrl by remember(initialStation?.item?.id) { mutableStateOf(initialStation?.homePageUrl.orEmpty()) }

    NaviampPopupPresence()

    NaviampAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initialStation == null) stringResource(Res.string.tv_new_station) else stringResource(Res.string.connection_edit_station)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(colors = naviampOutlinedTextFieldColors(), value = name, onValueChange = { name = it }, label = { Text(stringResource(Res.string.favorite_artists_sort_name)) }, singleLine = true, modifier = Modifier.naviampTextInputFocus())
                OutlinedTextField(colors = naviampOutlinedTextFieldColors(), value = streamUrl, onValueChange = { streamUrl = it }, label = { Text(stringResource(Res.string.connection_stream_url)) }, singleLine = true, modifier = Modifier.naviampTextInputFocus())
                OutlinedTextField(colors = naviampOutlinedTextFieldColors(), value = homePageUrl, onValueChange = { homePageUrl = it }, label = { Text(stringResource(Res.string.connection_home_page_url)) }, singleLine = true, modifier = Modifier.naviampTextInputFocus())
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && streamUrl.isNotBlank(),
                onClick = {
                    onConfirm(
                        NaviampInternetRadioStationEditUi(
                            id = initialStation?.item?.id,
                            name = name.trim(),
                            streamUrl = streamUrl.trim(),
                            homePageUrl = homePageUrl.trim().takeIf { it.isNotBlank() },
                        ),
                    )
                },
            ) {
                Text(stringResource(Res.string.common_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.common_cancel))
            }
        },
    )
}
