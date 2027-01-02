package app.naviamp.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

private const val LyricBreakDotCount = 3
private const val LyricBreakDotGapDiameters = 0.8f

/** The break in progress for [lines], woken only when one starts or ends, or playback jumps. */
@Composable
internal fun rememberActiveLyricBreak(
    lines: List<NaviampLyricLineUi>,
    position: () -> Long?,
    offsetMillis: Int,
    playing: Boolean,
): State<NaviampLyricBreak?> {
    val breaks = remember(lines) { lines.lyricBreaks() }
    val active = remember(breaks) { mutableStateOf<NaviampLyricBreak?>(null) }
    val currentPosition by rememberUpdatedState(position)
    LaunchedEffect(breaks, offsetMillis, playing) {
        if (breaks.isEmpty()) return@LaunchedEffect
        // The position lambda reads the last report as state and adds the time since, so this
        // restarts on a report and otherwise sleeps until the next change is due.
        snapshotFlow { currentPosition() }.collectLatest {
            while (true) {
                val now = currentPosition()
                active.value = breaks.activeLyricBreak(now, offsetMillis)
                if (!playing) break
                delay(breaks.millisUntilLyricBreakChange(now, offsetMillis) ?: break)
            }
        }
    }
    return active
}

/**
 * Space above a line that opens for the dots of [lyricBreak] while it lasts and closes when the
 * line begins. The dots fill one after another across the break, through the same cached layers
 * and compositor reveal as a word-synced line.
 */
@Composable
internal fun NaviampLyricBreakSlot(
    lyricBreak: NaviampLyricBreak?,
    dotSize: Dp,
    spaceBelow: Dp,
    pendingColor: Color,
    completedColor: Color,
    positionMillis: () -> Long?,
    offsetMillis: Int,
    playing: Boolean,
    scrolling: () -> Boolean,
    modifier: Modifier = Modifier,
) {
    // The break that is closing stays drawn until its space has closed.
    var shown by remember { mutableStateOf(lyricBreak) }
    if (lyricBreak != null && shown != lyricBreak) shown = lyricBreak
    val presence by animateFloatAsState(
        targetValue = if (lyricBreak != null) 1f else 0f,
        animationSpec = tween(LyricsLineTransitionMillis),
        label = "Lyric break presence",
    )
    val current = lyricBreak ?: shown?.takeIf { presence > 0f } ?: return
    val open by rememberUpdatedState(lyricBreak != null)
    val settled by remember { derivedStateOf { open && presence >= 1f && !scrolling() } }

    val density = LocalDensity.current
    val rightToLeft = LocalLayoutDirection.current == LayoutDirection.Rtl
    val host = rememberNaviampKaraokeHost()
    val diameter = with(density) { dotSize.roundToPx() }.coerceAtLeast(1)
    val gap = (diameter * LyricBreakDotGapDiameters).roundToInt()
    val width = diameter * LyricBreakDotCount + gap * (LyricBreakDotCount - 1)
    val rows = remember(current, diameter, pendingColor, completedColor, rightToLeft, host.stepped) {
        fun dots(color: Color) = ImageBitmap(width, diameter).also { image ->
            CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(image), Size(width.toFloat(), diameter.toFloat())) {
                repeat(LyricBreakDotCount) { dot ->
                    drawCircle(color, diameter / 2f, Offset(dot * (diameter + gap) + diameter / 2f, diameter / 2f))
                }
            }
        }
        val each = (current.endMillis - current.startMillis) / LyricBreakDotCount
        val spans = (0 until LyricBreakDotCount).map { dot ->
            val near = dot * (diameter + gap).toFloat()
            NaviampKaraokeRowSpan(
                startMillis = current.startMillis + each * dot,
                endMillis = if (dot == LyricBreakDotCount - 1) current.endMillis else current.startMillis + each * (dot + 1),
                startX = if (rightToLeft) width - near else near,
                endX = if (rightToLeft) width - near - diameter else near + diameter,
            )
        }
        listOf(
            NaviampKaraokeRow(
                top = 0,
                height = diameter,
                pending = dots(pendingColor),
                completed = dots(completedColor),
                blends = emptyList(),
                timelines = listOf(
                    naviampKaraokeRowTimeline(spans, width.toFloat(), rightToLeft, current.startMillis, host.stepped),
                ),
            ),
        )
    }
    Box(
        modifier
            .testTag("lyrics-break")
            .clearAndSetSemantics { }
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                layout(placeable.width, (placeable.height * presence).roundToInt()) { placeable.place(0, 0) }
            }
            .graphicsLayer { alpha = presence }
            .padding(bottom = spaceBelow)
            .size(with(density) { width.toDp() }, with(density) { diameter.toDp() }),
    ) {
        NaviampKaraokeFill(rows, width, diameter, host, positionMillis, offsetMillis, playing, settled)
    }
}
