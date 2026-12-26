package app.naviamp.ui

import app.naviamp.domain.LyricCue
import app.naviamp.domain.Lyrics

internal fun Lyrics.toNaviampLyricLinesUi(): List<NaviampLyricLineUi> {
    val cuesByLineIndex = cueLines.associateBy { it.lineIndex }
    return lines.mapIndexed { index, line ->
        val cueLine = cuesByLineIndex[index]
        val text = line.text.withPlainLatinApostrophes()
        NaviampLyricLineUi(
            startMillis = cueLine?.startMillis ?: line.startMillis,
            text = text,
            endMillis = cueLine?.endMillis,
            agentId = cueLine?.agentId,
            // Byte offsets describe the text as it arrived; a rewritten line finds its words by text.
            cues = cueLine?.cues.orEmpty().map { it.toNaviampLyricCueUi(keepByteRange = text == line.text) },
        )
    }
}

private fun LyricCue.toNaviampLyricCueUi(keepByteRange: Boolean): NaviampLyricCueUi =
    NaviampLyricCueUi(
        startMillis = startMillis,
        endMillis = endMillis,
        text = text.withPlainLatinApostrophes(),
        byteStart = byteStart.takeIf { keepByteRange },
        byteEnd = byteEnd.takeIf { keepByteRange },
    )

/**
 * Some lyric files write the apostrophe of a Latin word (I'm, livin') as the full-width form, which
 * fonts draw a whole character cell wide. Next to a Latin letter it is shown as a plain apostrophe.
 */
internal fun String.withPlainLatinApostrophes(): String {
    if (FullWidthApostrophe !in this) return this
    return buildString(length) {
        this@withPlainLatinApostrophes.forEachIndexed { index, char ->
            val besideLatinLetter = char == FullWidthApostrophe &&
                (this@withPlainLatinApostrophes.getOrNull(index - 1).isLatinLetter() ||
                    this@withPlainLatinApostrophes.getOrNull(index + 1).isLatinLetter())
            append(if (besideLatinLetter) '\'' else char)
        }
    }
}

private const val FullWidthApostrophe = '\uFF07'

private fun Char?.isLatinLetter(): Boolean = this != null && (this in 'a'..'z' || this in 'A'..'Z')

/** The last line that has started, allowing the scroll its short lead; -1 before the first. */
internal fun List<NaviampLyricLineUi>.activeLyricLineIndex(positionMillis: Long?, offsetMillis: Int): Int {
    val position = positionMillis ?: return -1
    return indexOfLast { line ->
        line.startMillis?.plus(offsetMillis)?.let { it <= position + LyricsAutoScrollLeadMillis } == true
    }
}

/** A stretch with no singing before the line at [beforeLineIndex]. Times are lyric time, without offset. */
internal data class NaviampLyricBreak(val beforeLineIndex: Int, val startMillis: Long, val endMillis: Long)

/** The shortest silence shown as a break; shorter ones are a singer's breath. */
internal const val LyricBreakMinMillis = 6_000L

/**
 * Instrumental breaks: the introduction before the first timed line, and the time between a line
 * that says when it ends and the next line. A line without an end time may still be sounding when
 * the next begins, so nothing is assumed after it. Breaks belong to word-synced display: lines shown
 * line by line or as plain text carry no word timing and have none.
 */
internal fun List<NaviampLyricLineUi>.lyricBreaks(): List<NaviampLyricBreak> {
    val breaks = mutableListOf<NaviampLyricBreak>()
    if (none { it.cues.isNotEmpty() }) return breaks
    val first = indexOfFirst { it.startMillis != null }
    if (first < 0) return breaks
    val firstStart = requireNotNull(this[first].startMillis)
    if (firstStart >= LyricBreakMinMillis) breaks += NaviampLyricBreak(first, 0L, firstStart)
    for (index in first until lastIndex) {
        val end = this[index].endMillis ?: continue
        val next = this[index + 1].startMillis ?: continue
        if (next - end >= LyricBreakMinMillis) breaks += NaviampLyricBreak(index + 1, end, next)
    }
    return breaks
}

/** The break in progress, until its line becomes active. */
internal fun List<NaviampLyricBreak>.activeLyricBreak(positionMillis: Long?, offsetMillis: Int): NaviampLyricBreak? {
    val lyricMillis = (positionMillis ?: return null) - offsetMillis
    return firstOrNull { lyricMillis >= it.startMillis && lyricMillis + LyricsAutoScrollLeadMillis < it.endMillis }
}

/** How long until a break starts or the one in progress ends, or null when neither will happen. */
internal fun List<NaviampLyricBreak>.millisUntilLyricBreakChange(positionMillis: Long?, offsetMillis: Int): Long? {
    val lyricMillis = (positionMillis ?: return null) - offsetMillis
    return flatMap { listOf(it.startMillis, it.endMillis - LyricsAutoScrollLeadMillis) }
        .map { it - lyricMillis }.filter { it > 0L }.minOrNull()
}

/** How long until another line becomes active, or null when no later line will. */
internal fun List<NaviampLyricLineUi>.millisUntilNextLyricLine(positionMillis: Long?, offsetMillis: Int): Long? {
    val position = positionMillis ?: return null
    return mapNotNull { line ->
        line.startMillis?.plus(offsetMillis)?.minus(LyricsAutoScrollLeadMillis)?.minus(position)?.takeIf { it > 0L }
    }.minOrNull()
}

internal data class NaviampLyricHighlightSegment(
    val text: String,
    val progress: Float,
)

/**
 * Converts absolute karaoke cue timing into non-overlapping display segments for one lyric line.
 * The original line text is always preserved; malformed or partial cue ranges simply remain
 * unhighlighted instead of replacing the line with provider fragments.
 */
internal fun NaviampLyricLineUi.karaokeHighlightSegments(
    positionMillis: Long?,
    offsetMillis: Int,
): List<NaviampLyricHighlightSegment> {
    if (text.isEmpty() || cues.isEmpty()) {
        return listOf(NaviampLyricHighlightSegment(text, 0f))
    }

    val segments = mutableListOf<NaviampLyricHighlightSegment>()
    var cursor = 0
    var precedingProgress = 0f
    cues.forEachIndexed { index, cue ->
        val range = text.resolveLyricCueRange(cue, cursor) ?: return@forEachIndexed
        if (range.start < cursor || range.endExclusive <= range.start) return@forEachIndexed

        val progress = cue.highlightProgress(
            positionMillis = positionMillis,
            offsetMillis = offsetMillis,
            fallbackEndMillis = cues.getOrNull(index + 1)?.startMillis ?: endMillis,
        )
        if (range.start > cursor) {
            segments += NaviampLyricHighlightSegment(
                text = text.substring(cursor, range.start),
                progress = if (progress > 0f) 1f else precedingProgress,
            )
        }
        segments += NaviampLyricHighlightSegment(
            text = text.substring(range.start, range.endExclusive),
            progress = progress,
        )
        cursor = range.endExclusive
        precedingProgress = progress
    }

    if (cursor < text.length) {
        segments += NaviampLyricHighlightSegment(
            text = text.substring(cursor),
            progress = precedingProgress,
        )
    }
    return segments.ifEmpty { listOf(NaviampLyricHighlightSegment(text, 0f)) }
}

private fun NaviampLyricCueUi.highlightProgress(
    positionMillis: Long?,
    offsetMillis: Int,
    fallbackEndMillis: Long?,
): Float {
    val position = positionMillis ?: return 0f
    val start = startMillis?.plus(offsetMillis.toLong()) ?: return 0f
    if (position <= start) return 0f
    val end = (endMillis ?: fallbackEndMillis)?.plus(offsetMillis.toLong())
    if (end == null || end <= start || position >= end) return 1f
    return ((position - start).toFloat() / (end - start).toFloat()).coerceIn(0f, 1f)
}

internal fun String.resolveLyricCueRange(cue: NaviampLyricCueUi, searchFrom: Int): LyricTextRange? {
    val byteRange = cue.byteRangeIn(this)
    if (byteRange != null &&
        byteRange.start >= searchFrom &&
        substring(byteRange.start, byteRange.endExclusive) == cue.text
    ) {
        return byteRange
    }

    val matchedStart = indexOf(cue.text, startIndex = searchFrom)
    return matchedStart.takeIf { it >= 0 }?.let { start ->
        LyricTextRange(start = start, endExclusive = start + cue.text.length)
    }
}

private fun NaviampLyricCueUi.byteRangeIn(line: String): LyricTextRange? {
    val startByte = byteStart ?: return null
    val endByteInclusive = byteEnd ?: return null
    if (startByte < 0 || endByteInclusive < startByte) return null
    val start = line.utf8ByteOffsetToCharIndex(startByte) ?: return null
    val endExclusive = line.utf8ByteOffsetToCharIndex(endByteInclusive + 1) ?: return null
    return LyricTextRange(start = start, endExclusive = endExclusive)
}

private fun String.utf8ByteOffsetToCharIndex(targetOffset: Int): Int? {
    if (targetOffset < 0) return null
    var charIndex = 0
    var byteOffset = 0
    while (charIndex < length) {
        if (byteOffset == targetOffset) return charIndex
        val charCount = if (this[charIndex].isHighSurrogate() &&
            charIndex + 1 < length &&
            this[charIndex + 1].isLowSurrogate()
        ) {
            2
        } else {
            1
        }
        byteOffset += substring(charIndex, charIndex + charCount).encodeToByteArray().size
        charIndex += charCount
        if (byteOffset > targetOffset) return null
    }
    return charIndex.takeIf { byteOffset == targetOffset }
}

internal data class LyricTextRange(
    val start: Int,
    val endExclusive: Int,
)
