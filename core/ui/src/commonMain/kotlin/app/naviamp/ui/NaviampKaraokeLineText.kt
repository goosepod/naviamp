package app.naviamp.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.Constraints
import kotlin.math.roundToInt
import kotlin.time.TimeSource

/** Lets rendering tests exercise the continuous fill on the shared fallback, which production avoids. */
internal val LocalNaviampKaraokeFillWithoutCompositor = staticCompositionLocalOf { false }

/**
 * One visual row of a word-synced line, or one stretch of a row that mixes reading directions: its
 * pixels, drawn once, and when each part is sung.
 *
 * [blends] soften the edge: each is the row in a color between sung and unsung, nearest sung
 * first, shown up to an edge a little behind the next one. A layer can only be clipped on one
 * side, so the blends lie under the sung text along the whole sung part. They hold only pixels the
 * text covers completely; stacked antialiased outlines would otherwise thicken the letters.
 * [timelines] has the sung edge first, then one per blend; the last is where unsung text ends.
 */
internal class NaviampKaraokeRow(
    val top: Int,
    val height: Int,
    val pending: ImageBitmap,
    val completed: ImageBitmap,
    val blends: List<ImageBitmap>,
    val timelines: List<NaviampKaraokeRowTimeline>,
    /** Room around the row inside its region for lifted and glowing pixels; timelines include it. */
    val inset: Int = 0,
    /** Rows of the images above and below the row's own height, for letters that reach past it. */
    val overflow: Int = 0,
    val held: List<NaviampKaraokeHeldWord> = emptyList(),
    /** Where each part of a held word's glow ends, the one nearest the unsung text first. */
    val glowTimelines: List<NaviampKaraokeRowTimeline> = emptyList(),
    /** Where the row starts within its line and how wide it is, when it is not the line's whole width. */
    val left: Int = 0,
    val width: Int? = null,
)

/**
 * A held word, cut out of its row's images so it can move on its own: it lifts by [lift] pixels
 * and its [glow] shows as [emphasis] rises. The glow is in parts that together make the whole: each
 * ends a little behind the one before, so it thins out toward the unsung text instead of stopping
 * at a line. Origins are within the row's region.
 */
internal class NaviampKaraokeHeldWord(
    val origin: Offset,
    val pending: ImageBitmap,
    val completed: ImageBitmap,
    val blends: List<ImageBitmap>,
    val glow: List<ImageBitmap>,
    val glowOrigin: Offset,
    val emphasis: NaviampKaraokeRowTimeline,
    val lift: Float,
)

private const val NaviampKaraokeLiftRowHeights = 0.06f
private const val NaviampKaraokeGlowRowHeights = 0.24f
/** The glow is the word drawn faintly at these distances all around, as fractions of its radius. */
private val NaviampKaraokeGlowRings = listOf(0.35f to 6, 0.7f to 10, 1f to 14)
private const val NaviampKaraokeGlowCopyAlpha = 0.026f
/** The glow's copies are dealt into this many parts, which end one after another over its radius. */
private const val NaviampKaraokeGlowParts = 3

private fun ImageBitmap.cropped(left: Int, right: Int): ImageBitmap = ImageBitmap(right - left, height).also { target ->
    val size = IntSize(right - left, height)
    Canvas(target).drawImageRect(this, IntOffset(left, 0), size, IntOffset.Zero, size, Paint())
}

private fun ImageBitmap.erase(left: Int, right: Int) {
    Canvas(this).drawRect(left.toFloat(), 0f, right.toFloat(), height.toFloat(), Paint().apply { blendMode = BlendMode.Clear })
}

private fun ImageBitmap.glow(radius: Int): List<ImageBitmap> {
    val parts = List(NaviampKaraokeGlowParts) { ImageBitmap(width + 2 * radius, height + 2 * radius) }
    val canvases = parts.map { Canvas(it) }
    val paint = Paint().apply { alpha = NaviampKaraokeGlowCopyAlpha }
    var dealt = 0
    NaviampKaraokeGlowRings.forEach { (fraction, copies) ->
        repeat(copies) { copy ->
            val angle = 2 * PI * copy / copies
            canvases[dealt++ % canvases.size].drawImage(this, Offset(
                radius + (radius * fraction * cos(angle)).toFloat(),
                radius + (radius * fraction * sin(angle)).toFloat(),
            ), paint)
        }
    }
    return parts
}

/** How many in-between colors soften the fill edge, and how wide the softened band is. */
private const val NaviampKaraokeEdgeBlends = 3
private const val NaviampKaraokeEdgeRowHeights = 0.34f
private const val NaviampKaraokeOverflowRowHeights = 0.25f
/** Repeats that reduce a blend to fully covered pixels: partial coverage falls off as its power. */
private const val NaviampKaraokeBlendErosionPasses = 6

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
 * present nothing new. [settled] is false while the line is fading or scrolling; [announced] is false
 * for a line that is fading out and no longer the one read to assistive technology.
 * [onCompositorChange] reports false once an unsettled line is drawn by the window alone, which is
 * when a caller can replace it with other window drawing without a gap.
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
    announced: Boolean = true,
    onCompositorChange: ((Boolean) -> Unit)? = null,
) {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val resolvedStyle = LocalTextStyle.current.merge(style)
    val measurer = rememberTextMeasurer()
    val host = rememberNaviampKaraokeHost()
    val stepped = host.stepped
    val text = remember(line.text) { AnnotatedString(line.text) }

    BoxWithConstraints(if (announced) modifier.semantics { this.text = text } else modifier) {
        val layout = remember(text, resolvedStyle, measurer, density, direction, constraints.maxWidth) {
            measurer.measure(text, resolvedStyle, constraints = Constraints(maxWidth = constraints.maxWidth))
        }
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else layout.size.width
        val rows = remember(layout, line, width, pendingColor, completedColor, stepped, host.lifts, host.blends, host.glows) {
            if (width <= 0 || layout.size.height <= 0) emptyList()
            else {
                fun bitmap(height: Int, block: DrawScope.() -> Unit) = ImageBitmap(width, height).also { image ->
                    CanvasDrawScope().draw(density, direction, Canvas(image), Size(width.toFloat(), height.toFloat()), block)
                }
                // A row's images hold only that row's letters, with room above and below for the
                // parts that reach into its neighbors. Its softening layers are one mask, tinted.
                val rowLayouts = HashMap<Int, TextLayoutResult>()
                val covered = HashMap<Int, ImageBitmap>()
                fun rowLayout(draw: NaviampKaraokeRowDraw): TextLayoutResult {
                    rowLayouts[draw.top]?.let { return it }
                    val hidden = SpanStyle(color = Color.Transparent)
                    val spans = ArrayList<AnnotatedString.Range<SpanStyle>>()
                    if (draw.start > 0) spans.add(AnnotatedString.Range(hidden, 0, draw.start))
                    if (draw.end < line.text.length) spans.add(AnnotatedString.Range(hidden, draw.end, line.text.length))
                    val measured: TextLayoutResult = measurer.measure(
                        AnnotatedString(line.text, spans),
                        resolvedStyle,
                        constraints = Constraints(maxWidth = constraints.maxWidth),
                    )
                    rowLayouts[draw.top] = measured
                    return measured
                }
                // Text is drawn in its own color: glyph edges are weighted by the color they are drawn in.
                fun rowImage(draw: NaviampKaraokeRowDraw, color: Color, erode: Boolean): ImageBitmap {
                    val text: TextLayoutResult = if (layout.lineCount == 1) layout else rowLayout(draw)
                    return bitmap(draw.height + 2 * draw.overflow) {
                        translate(top = (draw.overflow - draw.top).toFloat()) {
                            drawText(text, color = color)
                            // Only pixels the text covers completely: partial coverage falls off as its power.
                            if (erode) {
                                for (pass in 0 until NaviampKaraokeBlendErosionPasses) {
                                    drawText(text, color = color, blendMode = BlendMode.DstIn)
                                }
                            }
                        }
                    }
                }
                naviampKaraokeRows(layout, line, width, pendingColor, completedColor, stepped, host.lifts, host.blends, host.glows) { draw ->
                    if (!draw.coveredOnly) rowImage(draw, draw.color, erode = false)
                    else {
                        val source = covered.getOrPut(draw.top) { rowImage(draw, Color.Black, erode = true) }
                        bitmap(draw.height + 2 * draw.overflow) { drawImage(source, colorFilter = ColorFilter.tint(draw.color, BlendMode.SrcIn)) }
                    }
                }
            }
        }
        NaviampKaraokeFill(
            rows, width, layout.size.height, host, positionMillis, offsetMillis, playing, settled, onCompositorChange,
        )
    }
}

/** Where fills are presented, and whether they move continuously or light a part at a time. */
internal class NaviampKaraokeHost(
    val presenter: NaviampRasterPresenter?,
    val undimmed: State<Boolean>,
    val stepped: Boolean,
) {
    /** Held words lift only where the moving fill is shown and the presenter can move layers vertically. */
    val lifts: Boolean get() = !stepped && (presenter?.presentsVerticalMotion ?: true)
    /** Layers that lie under others and show through them need a presenter that blends them. */
    val blends: Boolean get() = presenter?.blendsOverlappingLayers ?: true
    /** The glow fades in and out under the text. */
    val glows: Boolean get() = lifts && blends && (presenter?.presentsOpacity ?: true)
}

@Composable
internal fun rememberNaviampKaraokeHost(): NaviampKaraokeHost {
    // Without a native compositor the shared fallback moves the boundary by redrawing the window,
    // which costs a sustained share of a core. There, words light one at a time instead.
    val presenter = LocalNaviampRasterPresenter.current
    val composited = presenter != null && LocalNaviampAnimationVisible.current
    // Most presenters cannot dim a native layer. While something above dims the screen, such as
    // television screen protection, the fill is drawn in the window so the dimming covers it, and
    // words light one at a time so that drawing stays occasional.
    val ambientOpacity = LocalNaviampRasterOpacity.current
    val undimmed = remember(ambientOpacity) { derivedStateOf { (ambientOpacity?.invoke() ?: 1f) >= 1f } }
    val stepped = naviampReducedMotion() ||
        !((composited && undimmed.value) || LocalNaviampKaraokeFillWithoutCompositor.current)
    return NaviampKaraokeHost(presenter, undimmed, stepped)
}

/** Presents [rows] against the playback position, in the window or the compositor as [settled] allows. */
@Composable
internal fun NaviampKaraokeFill(
    rows: List<NaviampKaraokeRow>,
    width: Int,
    height: Int,
    host: NaviampKaraokeHost,
    positionMillis: () -> Long?,
    offsetMillis: Int,
    playing: Boolean,
    settled: Boolean,
    onCompositorChange: ((Boolean) -> Unit)? = null,
) {
    val currentPosition by rememberUpdatedState(positionMillis)
    val currentOffset by rememberUpdatedState(offsetMillis)
    val currentPlaying by rememberUpdatedState(playing)
    val clock = remember(rows) { NaviampKaraokeClock() }
    val started = remember(rows) { TimeSource.Monotonic.markNow() }
    val moment = remember {
        {
            val position = currentPosition()
            NaviampKaraokeMoment(position?.minus(currentOffset), currentPlaying && position != null)
        }
    }
    // Native layers sit above the window's own drawing: most presenters cannot fade them and
    // they follow a scroll a moment late. While the line is fading or the list is moving, the
    // same cached layers are drawn in the window, which is redrawing anyway; the compositor
    // takes over once the line is still. A native change and a window frame do not reach the
    // screen together, so each hand-over shows both until the incoming side is on screen: the
    // pixels are the same, and neither side is ever missing.
    val compositorWanted = host.presenter != null && settled && host.undimmed.value
    // A new line always starts in the window: a native layer can take many frames to attach.
    var inCompositor by remember { mutableStateOf(false) }
    var inWindow by remember { mutableStateOf(true) }
    var nativeShowing by remember(rows) { mutableStateOf(false) }
    val currentOnCompositor by rememberUpdatedState(onCompositorChange)
    LaunchedEffect(compositorWanted, rows) {
        if (compositorWanted) {
            inCompositor = true
            currentOnCompositor?.invoke(true)
            // The window keeps drawing until every row shows natively, and draws again whenever
            // one stops: a presenter that declines leaves the line to the window alone.
            snapshotFlow { nativeShowing }.collectLatest { showing ->
                if (showing) repeat(NaviampKaraokeHandOverFrames) { withFrameNanos { } }
                inWindow = !showing
            }
        } else {
            inWindow = true
            repeat(NaviampKaraokeHandOverFrames) { withFrameNanos { } }
            inCompositor = false
            nativeShowing = false
            currentOnCompositor?.invoke(false)
        }
    }
    if (inWindow) CompositionLocalProvider(LocalNaviampRasterPresenter provides null) {
        NaviampKaraokeRows(rows, clock, started, moment, width, height, onPresented = null)
    }
    // The native rows draw nothing in the window themselves, so a line is never drawn there twice.
    if (inCompositor) CompositionLocalProvider(LocalNaviampRasterPresenter provides host.presenter) {
        NaviampKaraokeRows(rows, clock, started, moment, width, height) { nativeShowing = it }
    }
}

private const val NaviampKaraokeHandOverFrames = 3

@Composable
private fun NaviampKaraokeRows(
    rows: List<NaviampKaraokeRow>,
    clock: NaviampKaraokeClock,
    started: TimeSource.Monotonic.ValueTimeMark,
    moment: () -> NaviampKaraokeMoment,
    width: Int,
    height: Int,
    onPresented: ((Boolean) -> Unit)?,
) {
    // The line counts as shown natively only when every row is.
    val presentedRows = remember(rows) { BooleanArray(rows.size) }
    Layout(
        content = {
            rows.forEachIndexed { index, row ->
                key(index) {
                    val content = remember(row, clock) {
                        var revision = -1L
                        var layers = emptyList<NaviampRasterLayer>()
                        NaviampRasterContent(
                            value = moment,
                            render = { now ->
                                val lyricMillis = clock.update(
                                    positionMillis = now.lyricMillis ?: Long.MIN_VALUE / 4,
                                    playing = now.playing,
                                    elapsedMillis = started.elapsedNow().inWholeMilliseconds,
                                )
                                if (revision != clock.revision) {
                                    revision = clock.revision
                                    layers = row.layers(lyricMillis, now.playing)
                                }
                                layers
                            },
                        )
                    }
                    NaviampAnimatedRaster(content, Modifier, fallback = onPresented == null, onPresented = onPresented?.let { report ->
                        { presented ->
                            presentedRows[index] = presented
                            report(presentedRows.all { it })
                        }
                    })
                }
            }
        },
    ) { measurables, _ ->
        val placeables = measurables.mapIndexed { index, measurable ->
            measurable.measure(Constraints.fixed((rows[index].width ?: width) + 2 * rows[index].inset, rows[index].height + 2 * rows[index].inset))
        }
        layout(width, height) {
            placeables.forEachIndexed { index, placeable ->
                placeable.place(rows[index].left - rows[index].inset, rows[index].top - rows[index].inset)
            }
        }
    }
}

private fun NaviampKaraokeRow.layers(lyricMillis: Long, playing: Boolean): List<NaviampRasterLayer> {
    val started = TimeSource.Monotonic.markNow()
    val rightToLeft = timelines.first().rightToLeft
    val rowOrigin = Offset(inset.toFloat(), (inset - overflow).toFloat())
    val emphases = held.map { it.emphasis.presentation(lyricMillis, playing) }
    // Every layer of a region shares one start, including those that only rise or fade.
    val moving = timelines.any { it.presentation(lyricMillis, playing).second != null } || emphases.any { it.second != null }
    fun layer(
        image: ImageBitmap, timeline: NaviampKaraokeRowTimeline, sungSide: Boolean, origin: Offset = rowOrigin,
        word: Int = -1,
    ): NaviampRasterLayer {
        val (edge, motion) = timeline.presentation(lyricMillis, playing)
        val lift = held.getOrNull(word)?.lift ?: 0f
        val emphasis = emphases.getOrNull(word)
        return NaviampRasterLayer(
            image, origin = origin, reveal = edge, revealMotion = motion,
            clipFromStart = if (sungSide) rightToLeft else !rightToLeft,
            revealStarted = started.takeIf { moving },
            offsetY = -lift * (emphasis?.first ?: 0f),
            offsetYMotion = emphasis?.second?.let { rise -> rise.copy(values = rise.values.map { -lift * it }) },
        )
    }
    // Unsung text gives way where the sung text ends, under the blends that bridge the two. A held
    // word's own layers follow the row's in each step, and its glow lies under everything.
    return buildList {
        held.forEachIndexed { word, it ->
            // The glow follows the sung text and thins out toward the softened edge.
            it.glow.forEachIndexed { part, glow ->
                val (edge, motion) = glowTimelines[part].presentation(lyricMillis, playing)
                add(NaviampRasterLayer(
                    glow, origin = it.glowOrigin, revealStarted = started.takeIf { moving },
                    reveal = edge, revealMotion = motion, clipFromStart = rightToLeft,
                    offsetY = -it.lift * emphases[word].first,
                    offsetYMotion = emphases[word].second?.let { rise -> rise.copy(values = rise.values.map { value -> -it.lift * value }) },
                    opacity = emphases[word].first, opacityMotion = emphases[word].second,
                ))
            }
        }
        add(layer(pending, timelines.first(), sungSide = false))
        held.forEachIndexed { word, it -> add(layer(it.pending, timelines.first(), sungSide = false, it.origin, word)) }
        for (index in blends.indices.reversed()) {
            add(layer(blends[index], timelines[index + 1], sungSide = true))
            held.forEachIndexed { word, it -> add(layer(it.blends[index], timelines[index + 1], sungSide = true, it.origin, word)) }
        }
        add(layer(completed, timelines.first(), sungSide = true))
        held.forEachIndexed { word, it -> add(layer(it.completed, timelines.first(), sungSide = true, it.origin, word)) }
    }
}

/** One image of a row: the characters [start] until [end], with [overflow] pixels of room above and below. */
private class NaviampKaraokeRowDraw(
    val top: Int, val height: Int, val start: Int, val end: Int, val overflow: Int, val color: Color,
    val coveredOnly: Boolean = false,
)

/**
 * A stretch of one visual row that reads in one direction: the characters [start] until [end],
 * drawn between [left] and [right] in pixels from the row's left edge. Its text reaches from
 * [contentLeft] to [contentRight].
 */
private class NaviampKaraokeRowSegment(
    val start: Int, val end: Int, val rightToLeft: Boolean,
    val left: Int, val right: Int, val contentLeft: Float, val contentRight: Float,
)

private class NaviampKaraokeRun(var start: Int, var end: Int, val rightToLeft: Boolean, val blank: Boolean)

/**
 * The stretches of [row] in logical order. A row that reads one way is one stretch over its whole
 * width. A row that mixes directions has one per run, each filling in its own direction, and they
 * share the row's pixels between them: a single edge cannot follow singing order across runs that
 * are read toward each other.
 */
private fun TextLayoutResult.karaokeSegments(row: Int, width: Int): List<NaviampKaraokeRowSegment> {
    val rowStart: Int = getLineStart(row)
    val rowEnd: Int = getLineEnd(row)
    val text: CharSequence = layoutInput.text
    val runs = ArrayList<NaviampKaraokeRun>()
    var index = rowStart
    while (index < rowEnd) {
        val rightToLeft = getBidiRunDirection(index) == ResolvedTextDirection.Rtl
        var end = index + 1
        while (end < rowEnd && (getBidiRunDirection(end) == ResolvedTextDirection.Rtl) == rightToLeft) end++
        var blank = true
        for (at in index until end) if (!text[at].isWhitespace()) blank = false
        val last: NaviampKaraokeRun? = runs.lastOrNull()
        // Spaces belong to the run before them, whichever way they resolve.
        if (last != null && (blank || last.rightToLeft == rightToLeft)) last.end = end
        else runs.add(NaviampKaraokeRun(index, end, rightToLeft, blank))
        index = end
    }
    if (runs.size > 1 && runs[0].blank) {
        runs[1].start = runs[0].start
        runs.removeAt(0)
    }
    if (runs.size <= 1) {
        val rightToLeft: Boolean = runs.firstOrNull()?.rightToLeft
            ?: (rowEnd > rowStart && getParagraphDirection(rowStart) == ResolvedTextDirection.Rtl)
        return listOf(NaviampKaraokeRowSegment(rowStart, rowEnd, rightToLeft, 0, width, getLineLeft(row), getLineRight(row)))
    }
    val lefts = FloatArray(runs.size)
    val rights = FloatArray(runs.size)
    for (run in runs.indices) {
        var left = Float.POSITIVE_INFINITY
        var right = Float.NEGATIVE_INFINITY
        for (at in runs[run].start until runs[run].end) {
            if (text[at].isWhitespace()) continue
            val box = getBoundingBox(at)
            left = minOf(left, box.left)
            right = maxOf(right, box.right)
        }
        lefts[run] = left
        rights[run] = right
    }
    // Each run takes the pixels up to the middle of the space on either side of it.
    val order: List<Int> = runs.indices.sortedBy { lefts[it] }
    val cutLeft = IntArray(runs.size)
    val cutRight = IntArray(runs.size)
    for (place in order.indices) {
        val run = order[place]
        cutLeft[run] = if (place == 0) 0 else cutRight[order[place - 1]]
        cutRight[run] = if (place == order.lastIndex) width
        else ((rights[run] + lefts[order[place + 1]]) / 2f).roundToInt().coerceIn(cutLeft[run], width)
    }
    return runs.indices.mapNotNull { run ->
        if (cutRight[run] <= cutLeft[run]) null
        else NaviampKaraokeRowSegment(
            runs[run].start, runs[run].end, runs[run].rightToLeft, cutLeft[run], cutRight[run], lefts[run], rights[run],
        )
    }
}

private fun naviampKaraokeRows(
    layout: TextLayoutResult,
    line: NaviampLyricLineUi,
    rowWidth: Int,
    pendingColor: Color,
    completedColor: Color,
    stepped: Boolean,
    lifts: Boolean,
    blended: Boolean,
    glows: Boolean,
    image: (NaviampKaraokeRowDraw) -> ImageBitmap,
): List<NaviampKaraokeRow> {
    val words = line.karaokeWords()
    val rows = ArrayList<NaviampKaraokeRow>()
    for (row in 0 until layout.lineCount) {
        val top = layout.getLineTop(row).roundToInt()
        val bottom = if (row == layout.lineCount - 1) layout.size.height else layout.getLineBottom(row).roundToInt()
        if (bottom <= top) continue
        val rowStart = layout.getLineStart(row)
        val rowEnd = layout.getLineEnd(row)
        val rowHeight = bottom - top
        // Tight line heights let letters reach into the next row; each row keeps its own.
        val overflow = if (layout.lineCount > 1) ceil(rowHeight * NaviampKaraokeOverflowRowHeights).toInt() else 0
        val segments: List<NaviampKaraokeRowSegment> = layout.karaokeSegments(row, rowWidth)
        // A row in several stretches is drawn once per color and shared out between them.
        val shared = HashMap<Pair<Color, Boolean>, ImageBitmap>()
        for (segment in segments) {
            val whole = segment.left == 0 && segment.right == rowWidth
            val width = segment.right - segment.left
            val rightToLeft = segment.rightToLeft
            fun part(color: Color, coveredOnly: Boolean): ImageBitmap {
                val draw = NaviampKaraokeRowDraw(top, rowHeight, rowStart, rowEnd, overflow, color, coveredOnly)
                if (whole) return image(draw)
                return shared.getOrPut(color to coveredOnly) { image(draw) }.cropped(segment.left, segment.right)
            }
            val spans = words.mapNotNull { word ->
                val start = maxOf(word.start, segment.start)
                val end = minOf(word.endExclusive, segment.end)
                if (end <= start) return@mapNotNull null
                // A word in several rows or stretches shares its time between them by character count.
                val length = (word.endExclusive - word.start).toDouble()
                val duration = (word.endMillis - word.startMillis).coerceAtLeast(0L)
                val first = layout.getBoundingBox(start)
                val last = layout.getBoundingBox(end - 1)
                NaviampKaraokeRowSpan(
                    startMillis = word.startMillis + (duration * ((start - word.start) / length)).toLong(),
                    endMillis = word.startMillis + (duration * ((end - word.start) / length)).toLong(),
                    startX = (if (rightToLeft) first.right else first.left) - segment.left,
                    endX = (if (rightToLeft) last.left else last.right) - segment.left,
                )
            }
            val sungBefore = words.filter { it.endExclusive <= segment.start }.maxOfOrNull { it.endMillis }
            // Held words get room to lift and glow: the region grows by an inset on every side.
            val heldSpans = if (!lifts) emptyList() else spans.filter { it.endMillis - it.startMillis >= NaviampKaraokeHeldWordMillis }
            val glowRadius = if (glows) ceil(rowHeight * NaviampKaraokeGlowRowHeights).toInt() else 0
            val lift = (rowHeight * NaviampKaraokeLiftRowHeights).roundToInt().coerceAtLeast(1)
            val inset = overflow + if (heldSpans.isEmpty()) 0 else glowRadius + lift + 1
            val regionWidth = width + 2 * inset
            val timeline = naviampKaraokeRowTimeline(
                spans = spans.map { it.copy(startX = it.startX + inset, endX = it.endX + inset) },
                width = regionWidth.toFloat(),
                rightToLeft = rightToLeft,
                emptyRowAtMillis = sungBefore ?: line.startMillis ?: 0L,
                stepped = stepped,
                contentStartX = (if (rightToLeft) segment.contentRight else segment.contentLeft) - segment.left + inset,
                contentEndX = (if (rightToLeft) segment.contentLeft else segment.contentRight) - segment.left + inset,
            )
            // Words that light at once have no moving edge to soften.
            val blends = if (stepped) 0 else NaviampKaraokeEdgeBlends
            val band = rowHeight * NaviampKaraokeEdgeRowHeights / regionWidth
            val pending = part(pendingColor, false)
            val completed = part(completedColor, false)
            val blendImages = (1..blends).map { step ->
                val color = androidx.compose.ui.graphics.lerp(completedColor, pendingColor, step / (blends + 1f))
                // Where layers do not blend, each softening layer is all that shows in its strip.
                part(color, blended)
            }
            // A held word takes the pixels from the middle of the space before it to the middle of
            // the space after it.
            val held = heldSpans.mapNotNull { span ->
                val left = minOf(span.startX, span.endX)
                val right = maxOf(span.startX, span.endX)
                val before = spans.map { maxOf(it.startX, it.endX) }.filter { it <= left + 0.5f && it < right }.maxOrNull()
                val after = spans.map { minOf(it.startX, it.endX) }.filter { it >= right - 0.5f && it > left }.minOrNull()
                val cutLeft = (before?.let { (it + left) / 2f } ?: 0f).roundToInt().coerceIn(0, width)
                val cutRight = (after?.let { (it + right) / 2f } ?: width.toFloat()).roundToInt().coerceIn(0, width)
                if (cutRight <= cutLeft) return@mapNotNull null
                val word = completed.cropped(cutLeft, cutRight)
                NaviampKaraokeHeldWord(
                    origin = Offset((inset + cutLeft).toFloat(), (inset - overflow).toFloat()),
                    pending = pending.cropped(cutLeft, cutRight),
                    completed = word,
                    blends = blendImages.map { it.cropped(cutLeft, cutRight) },
                    glow = if (glows) word.glow(glowRadius) else emptyList(),
                    glowOrigin = Offset((inset + cutLeft - glowRadius).toFloat(), (inset - overflow - glowRadius).toFloat()),
                    emphasis = naviampKaraokeEmphasis(span.startMillis, span.endMillis),
                    lift = lift.toFloat(),
                ) to (cutLeft to cutRight)
            }
            held.forEach { (_, cut) -> (listOf(pending, completed) + blendImages).forEach { it.erase(cut.first, cut.second) } }
            rows.add(NaviampKaraokeRow(
                top = top,
                height = rowHeight,
                pending = pending,
                completed = completed,
                blends = blendImages,
                timelines = (0..blends).map { step ->
                    if (blends == 0) timeline else timeline.trailing(band * (blends - step) / blends)
                },
                inset = inset,
                overflow = overflow,
                held = held.map { it.first },
                glowTimelines = if (!glows || held.isEmpty()) emptyList() else List(NaviampKaraokeGlowParts) { part ->
                    if (NaviampKaraokeGlowParts == 1) timeline
                    else timeline.trailing(glowRadius.toFloat() / regionWidth * part / (NaviampKaraokeGlowParts - 1))
                },
                left = segment.left,
                width = if (whole) null else width,
            ))
        }
    }
    return rows
}
