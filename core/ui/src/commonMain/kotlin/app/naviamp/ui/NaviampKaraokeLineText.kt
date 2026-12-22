package app.naviamp.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.Constraints
import kotlin.math.roundToInt
import kotlin.time.TimeSource

/** Lets rendering tests exercise the continuous fill on the shared fallback, which production avoids. */
internal val LocalNaviampKaraokeFillWithoutCompositor = staticCompositionLocalOf { false }

/** One visual row of a word-synced line: its pixels, drawn once, and when each part is sung. */
private class NaviampKaraokeRow(
    val top: Int,
    val height: Int,
    val pending: ImageBitmap,
    val completed: ImageBitmap,
    val timeline: NaviampKaraokeRowTimeline,
)

private data class NaviampKaraokeMoment(val lyricMillis: Long?, val playing: Boolean)

/**
 * A word-synced lyric line whose words fill in reading direction for as long as they are sung.
 *
 * The text is laid out and drawn once per size and style. Each visual row is two cached images,
 * unsung and sung, presented through [NaviampAnimatedRaster] with one reveal timeline, so the
 * boundary moves in the compositor without recomposing, re-laying out or redrawing this line.
 * Under reduced motion, or where no native compositor presents the layers, each word lights at
 * once when it starts.
 * [positionMillis] is the playback position; routine updates that agree with the running timeline
 * present nothing new. [settled] is false while the line is still fading in or scrolling into place.
 */
@Composable
internal fun NaviampKaraokeLineText(
    line: NaviampLyricLineUi,
    style: TextStyle,
    pendingColor: Color,
    completedColor: Color,
    positionMillis: () -> Long?,
    offsetMillis: Int,
    playing: Boolean,
    settled: Boolean,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val resolvedStyle = LocalTextStyle.current.merge(style)
    val measurer = rememberTextMeasurer()
    // Without a native compositor the shared fallback moves the boundary by redrawing the window,
    // which costs a sustained share of a core. There, words light one at a time instead.
    val presenter = LocalNaviampRasterPresenter.current
    val composited = presenter != null && LocalNaviampAnimationVisible.current
    val stepped = naviampReducedMotion() || !(composited || LocalNaviampKaraokeFillWithoutCompositor.current)
    val currentPosition by rememberUpdatedState(positionMillis)
    val currentOffset by rememberUpdatedState(offsetMillis)
    val currentPlaying by rememberUpdatedState(playing)
    val text = remember(line.text) { AnnotatedString(line.text) }

    BoxWithConstraints(modifier.semantics { this.text = text }) {
        val layout = remember(text, resolvedStyle, measurer, density, direction, constraints.maxWidth) {
            measurer.measure(text, resolvedStyle, constraints = Constraints(maxWidth = constraints.maxWidth))
        }
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else layout.size.width
        val rows = remember(layout, line, width, pendingColor, completedColor, stepped) {
            if (width <= 0 || layout.size.height <= 0) emptyList()
            else naviampKaraokeRows(layout, line, width, pendingColor, completedColor, stepped) { draw ->
                ImageBitmap(width, draw.height).also { image ->
                    CanvasDrawScope().draw(density, direction, Canvas(image), Size(width.toFloat(), draw.height.toFloat())) {
                        translate(top = -draw.top.toFloat()) { drawText(layout, color = draw.color) }
                    }
                }
            }
        }
        val clock = remember(rows) { NaviampKaraokeClock() }
        val started = remember(rows) { TimeSource.Monotonic.markNow() }
        // Native layers sit above the window's own drawing: most presenters cannot fade them and
        // they follow a scroll a moment late. While the line is fading in or the list is moving,
        // the same cached layers are drawn in the window, which is redrawing anyway; the
        // compositor takes over once the line is still.
        CompositionLocalProvider(LocalNaviampRasterPresenter provides presenter.takeIf { settled }) {
            Layout(
                content = {
                    rows.forEachIndexed { index, row ->
                        key(index) {
                            val content = remember(row, clock) {
                                var revision = -1L
                                var layers = emptyList<NaviampRasterLayer>()
                                NaviampRasterContent(
                                    value = {
                                        val position = currentPosition()
                                        NaviampKaraokeMoment(position?.minus(currentOffset), currentPlaying && position != null)
                                    },
                                    render = { moment ->
                                        val lyricMillis = clock.update(
                                            positionMillis = moment.lyricMillis ?: Long.MIN_VALUE / 4,
                                            playing = moment.playing,
                                            elapsedMillis = started.elapsedNow().inWholeMilliseconds,
                                        )
                                        if (revision != clock.revision) {
                                            revision = clock.revision
                                            layers = row.layers(lyricMillis, moment.playing)
                                        }
                                        layers
                                    },
                                )
                            }
                            NaviampAnimatedRaster(content, Modifier)
                        }
                    }
                },
            ) { measurables, _ ->
                val placeables = measurables.mapIndexed { index, measurable ->
                    measurable.measure(Constraints.fixed(width, rows[index].height))
                }
                layout(width, layout.size.height) {
                    placeables.forEachIndexed { index, placeable -> placeable.place(0, rows[index].top) }
                }
            }
        }
    }
}

private fun NaviampKaraokeRow.layers(lyricMillis: Long, playing: Boolean): List<NaviampRasterLayer> {
    val (edge, motion) = timeline.presentation(lyricMillis, playing)
    val started = motion?.let { TimeSource.Monotonic.markNow() }
    val rightToLeft = timeline.rightToLeft
    return listOf(
        NaviampRasterLayer(pending, reveal = edge, revealMotion = motion, clipFromStart = !rightToLeft, revealStarted = started),
        NaviampRasterLayer(completed, reveal = edge, revealMotion = motion, clipFromStart = rightToLeft, revealStarted = started),
    )
}

private class NaviampKaraokeRowDraw(val top: Int, val height: Int, val color: Color)

private fun naviampKaraokeRows(
    layout: TextLayoutResult,
    line: NaviampLyricLineUi,
    width: Int,
    pendingColor: Color,
    completedColor: Color,
    stepped: Boolean,
    image: (NaviampKaraokeRowDraw) -> ImageBitmap,
): List<NaviampKaraokeRow> {
    val words = line.karaokeWords()
    return (0 until layout.lineCount).mapNotNull { row ->
        val top = layout.getLineTop(row).roundToInt()
        val bottom = if (row == layout.lineCount - 1) layout.size.height else layout.getLineBottom(row).roundToInt()
        if (bottom <= top) return@mapNotNull null
        val rowStart = layout.getLineStart(row)
        val rowEnd = layout.getLineEnd(row)
        val rightToLeft = rowEnd > rowStart && layout.getParagraphDirection(rowStart) == ResolvedTextDirection.Rtl
        val spans = words.mapNotNull { word ->
            val start = maxOf(word.start, rowStart)
            val end = minOf(word.endExclusive, rowEnd)
            if (end <= start) return@mapNotNull null
            // A word wrapped across rows shares its time between them by character count.
            val length = (word.endExclusive - word.start).toDouble()
            val duration = (word.endMillis - word.startMillis).coerceAtLeast(0L)
            val first = layout.getBoundingBox(start)
            val last = layout.getBoundingBox(end - 1)
            NaviampKaraokeRowSpan(
                startMillis = word.startMillis + (duration * ((start - word.start) / length)).toLong(),
                endMillis = word.startMillis + (duration * ((end - word.start) / length)).toLong(),
                startX = if (rightToLeft) first.right else first.left,
                endX = if (rightToLeft) last.left else last.right,
            )
        }
        val sungBefore = words.filter { it.endExclusive <= rowStart }.maxOfOrNull { it.endMillis }
        NaviampKaraokeRow(
            top = top,
            height = bottom - top,
            pending = image(NaviampKaraokeRowDraw(top, bottom - top, pendingColor)),
            completed = image(NaviampKaraokeRowDraw(top, bottom - top, completedColor)),
            timeline = naviampKaraokeRowTimeline(
                spans = spans,
                width = width.toFloat(),
                rightToLeft = rightToLeft,
                emptyRowAtMillis = sungBefore ?: line.startMillis ?: 0L,
                stepped = stepped,
                contentStartX = if (rightToLeft) layout.getLineRight(row) else layout.getLineLeft(row),
                contentEndX = if (rightToLeft) layout.getLineLeft(row) else layout.getLineRight(row),
            ),
        )
    }
}
