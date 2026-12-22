package app.naviamp.ui

import kotlin.math.abs

/** A timed word resolved to a character range of its line. Times are lyric time, without offset. */
internal data class NaviampKaraokeWord(
    val start: Int,
    val endExclusive: Int,
    val startMillis: Long,
    val endMillis: Long,
)

/**
 * The timed words of a line, in cue order. Cues without a start time or without a place in the
 * line's text are left out; the text they would have covered fills with its neighbours.
 */
internal fun NaviampLyricLineUi.karaokeWords(): List<NaviampKaraokeWord> {
    val words = mutableListOf<NaviampKaraokeWord>()
    var cursor = 0
    cues.forEachIndexed { index, cue ->
        val start = cue.startMillis ?: return@forEachIndexed
        val range = text.resolveLyricCueRange(cue, cursor) ?: return@forEachIndexed
        if (range.start < cursor || range.endExclusive <= range.start) return@forEachIndexed
        val end = cue.endMillis ?: cues.getOrNull(index + 1)?.startMillis ?: endMillis ?: start
        words += NaviampKaraokeWord(range.start, range.endExclusive, start, end)
        cursor = range.endExclusive
    }
    return words
}

/** One word's part on one visual row. X runs from the row's left edge, in pixels. */
internal data class NaviampKaraokeRowSpan(
    val startMillis: Long,
    val endMillis: Long,
    val startX: Float,
    val endX: Float,
)

/**
 * Where the boundary between sung and unsung text sits on one visual row over lyric time, as a
 * fraction of the row's width. Sung text is before the edge, or after it on a right-to-left row.
 * The edge moves linearly between points and holds outside them.
 */
internal data class NaviampKaraokeRowTimeline(
    val timesMillis: List<Long>,
    val edges: List<Float>,
    val rightToLeft: Boolean,
) {
    fun edgeAt(positionMillis: Long): Float {
        val end = timesMillis.indexOfFirst { it >= positionMillis }
        if (end < 0) return edges.last()
        if (end == 0) return edges.first()
        val fraction = (positionMillis - timesMillis[end - 1]).toDouble() / (timesMillis[end] - timesMillis[end - 1])
        return edges[end - 1] + (edges[end] - edges[end - 1]) * fraction.toFloat()
    }

    /** The current edge and the motion still to play; no motion when paused or already complete. */
    fun presentation(positionMillis: Long, playing: Boolean): Pair<Float, NaviampLayerMotion?> {
        val edge = edgeAt(positionMillis)
        if (!playing) return edge to null
        val remaining = timesMillis.indices.filter { timesMillis[it] > positionMillis }
        if (remaining.isEmpty()) return edge to null
        return edge to NaviampLayerMotion(
            values = listOf(edge) + remaining.map { edges[it] },
            timesMillis = listOf(0L) + remaining.map { timesMillis[it] - positionMillis },
        )
    }
}

/**
 * Builds a row's timeline from its words in singing order. The first word starts where the row's
 * text starts and the last ends where it ends ([contentStartX] and [contentEndX], in reading
 * order), so characters outside any cue are covered without stretching a word across the empty
 * remainder of the row. Malformed timing cannot move the edge backwards: a point that does not
 * advance time is folded into the one before it. A word without a duration, and every word when
 * [stepped] (reduced motion), lights at once at its start. A row without timed words lights at
 * [emptyRowAtMillis].
 */
internal fun naviampKaraokeRowTimeline(
    spans: List<NaviampKaraokeRowSpan>,
    width: Float,
    rightToLeft: Boolean,
    emptyRowAtMillis: Long,
    stepped: Boolean,
    contentStartX: Float = if (rightToLeft) width else 0f,
    contentEndX: Float = if (rightToLeft) 0f else width,
): NaviampKaraokeRowTimeline {
    if (!width.isFinite() || width <= 0f) {
        val leading = if (rightToLeft) 1f else 0f
        return NaviampKaraokeRowTimeline(
            listOf(emptyRowAtMillis, emptyRowAtMillis + 1), listOf(leading, 1f - leading), rightToLeft,
        )
    }
    fun edge(x: Float) = (x / width).coerceIn(0f, 1f)
    val leading = edge(contentStartX)
    val trailing = edge(contentEndX)
    if (spans.isEmpty()) {
        return NaviampKaraokeRowTimeline(
            listOf(emptyRowAtMillis, emptyRowAtMillis + 1), listOf(leading, trailing), rightToLeft,
        )
    }
    val times = mutableListOf<Long>()
    val edges = mutableListOf<Float>()
    fun furthest(a: Float, b: Float) = if (rightToLeft) minOf(a, b) else maxOf(a, b)
    fun add(time: Long, edge: Float, keepWhenLate: Boolean) {
        val bounded = if (edges.isEmpty()) edge else furthest(edges.last(), edge)
        when {
            times.isEmpty() || time > times.last() -> { times += time; edges += bounded }
            keepWhenLate -> edges[edges.lastIndex] = bounded
        }
    }
    spans.forEachIndexed { index, span ->
        val startEdge = if (index == 0) leading else edge(span.startX)
        val endEdge = if (index == spans.lastIndex) trailing else edge(span.endX)
        if (stepped || span.endMillis <= span.startMillis) {
            add(span.startMillis, edges.lastOrNull() ?: leading, keepWhenLate = false)
            add(maxOf(span.startMillis, times.last()) + 1, endEdge, keepWhenLate = true)
        } else {
            add(span.startMillis, startEdge, keepWhenLate = false)
            add(span.endMillis, endEdge, keepWhenLate = true)
        }
    }
    return NaviampKaraokeRowTimeline(times, edges, rightToLeft)
}

/**
 * Keeps one submitted timeline alive while reported playback positions agree with its own
 * prediction, so routine position updates cause no new presentation. A seek, pause, resume,
 * offset change or real drift starts a new [revision].
 */
internal class NaviampKaraokeClock(private val toleranceMillis: Long = 80L) {
    private var anchorPositionMillis = 0L
    private var anchorElapsedMillis = 0L
    private var playing = false
    var revision = 0L
        private set

    /** The lyric position the current revision shows at [elapsedMillis]. */
    fun update(positionMillis: Long, playing: Boolean, elapsedMillis: Long): Long {
        val predicted = if (this.playing) anchorPositionMillis + (elapsedMillis - anchorElapsedMillis) else anchorPositionMillis
        val tolerance = if (playing) toleranceMillis else 0L
        if (revision > 0L && playing == this.playing && abs(predicted - positionMillis) <= tolerance) return predicted
        anchorPositionMillis = positionMillis
        anchorElapsedMillis = elapsedMillis
        this.playing = playing
        revision++
        return positionMillis
    }
}
