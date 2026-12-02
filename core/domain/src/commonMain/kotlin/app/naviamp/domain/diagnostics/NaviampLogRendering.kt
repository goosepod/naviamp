package app.naviamp.domain.diagnostics

import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Stack frames of [throwable] only (no message), in the platform's native frame format. */
internal expect fun naviampStackFrames(throwable: Throwable): List<String>

internal fun naviampTypeName(throwable: Throwable): String =
    throwable::class.qualifiedName ?: throwable::class.simpleName ?: "Throwable"

/**
 * Renders an exception's shape: class names, frames and the cause chain. Messages are never
 * rendered, for any exception type, because any type can carry caller-supplied text.
 */
fun renderNaviampThrowable(
    throwable: Throwable,
    maxBytes: Int = 4096,
    maxCauses: Int = 8,
    maxFramesPerCause: Int = 24,
    redactor: NaviampLogRedactor? = null,
): String {
    val builder = StringBuilder()
    val seen = mutableListOf<Throwable>()
    var current: Throwable? = throwable
    var causes = 0
    while (current != null) {
        if (seen.any { it === current }) {
            builder.append("Caused by: [cause cycle]\n")
            break
        }
        if (seen.isNotEmpty()) {
            if (causes == maxCauses) {
                builder.append("... more causes\n")
                break
            }
            causes++
            builder.append("Caused by: ")
        }
        seen += current
        builder.append(naviampTypeName(current)).append('\n')
        // Frames stop before the budget is used up so every cause's type (above all the root
        // cause) is still listed; only frames are sacrificed.
        val frameBudget = maxBytes - CauseHeaderReserveBytes
        val frames = runCatching { naviampStackFrames(current) }.getOrDefault(emptyList())
        var written = 0
        for (frame in frames) {
            if (written == maxFramesPerCause || builder.length >= frameBudget) break
            builder.append("\tat ").append(redactor?.filter(frame) ?: frame).append('\n')
            written++
        }
        if (frames.size > written) {
            builder.append("\t... ").append(frames.size - written).append(" more frames\n")
        }
        current = runCatching { current.cause }.getOrNull()
    }
    return truncateUtf8(builder.toString().trimEnd('\n'), maxBytes)
}

/** One log line: `<iso8601> <level letter> <event name> key=value...` plus any rendered throwable. */
@OptIn(ExperimentalTime::class)
fun renderNaviampLogLine(
    event: NaviampDiagnosticEvent,
    epochMillis: Long,
    redactor: NaviampLogRedactor,
    maxBytes: Int = 4096,
): String {
    val builder = StringBuilder()
    builder.append(Instant.fromEpochMilliseconds(epochMillis).toString())
        .append(' ').append(event.level.letter)
        .append(' ').append(event.name)
    event.fields.forEach { (key, field) ->
        builder.append(' ').append(key).append('=').append(renderField(field, redactor))
    }
    event.throwable?.let { failure ->
        builder.append('\n').append(renderNaviampThrowable(failure, maxBytes = maxBytes, redactor = redactor))
    }
    return truncateUtf8(builder.toString(), maxBytes)
}

private fun renderField(field: NaviampLogField, redactor: NaviampLogRedactor): String = when (field) {
    is NaviampLogField.MusicText -> "\"" + redactor.filter(field.value).replace("\"", "\\\"").replace("\n", " ") + "\""
    is NaviampLogField.MusicId -> redactor.filter(field.value).replace(Whitespace, "_")
    is NaviampLogField.Count -> field.value.toString()
    is NaviampLogField.DurationMs -> field.value.toString()
    is NaviampLogField.Status -> field.value.toString()
    is NaviampLogField.Outcome -> field.success.toString()
    is NaviampLogField.Route -> redactor.filter(field.name).replace(Whitespace, "_")
    is NaviampLogField.EnumName -> field.value.name
    is NaviampLogField.TypeName -> redactor.filter(field.value).replace(Whitespace, "_")
    is NaviampLogField.Code -> field.value.name
    is NaviampLogField.ErrorType -> field.throwable::class.simpleName ?: "Throwable"
}

private val Whitespace = Regex("\\s+")

private const val CauseHeaderReserveBytes = 768

private const val TruncationMarker = "…[truncated]"

/** Truncates to at most [maxBytes] UTF-8 bytes on a character boundary, appending a marker. */
internal fun truncateUtf8(text: String, maxBytes: Int): String {
    val bytes = text.encodeToByteArray()
    if (bytes.size <= maxBytes) return text
    val markerBytes = TruncationMarker.encodeToByteArray().size
    val budget = (maxBytes - markerBytes).coerceAtLeast(0)
    var end = 0
    var used = 0
    while (end < text.length) {
        val char = text[end]
        val pair = char.isHighSurrogate() && end + 1 < text.length && text[end + 1].isLowSurrogate()
        val size = when {
            pair -> 4
            char.code < 0x80 -> 1
            char.code < 0x800 -> 2
            else -> 3
        }
        if (used + size > budget) break
        used += size
        end += if (pair) 2 else 1
    }
    return if (markerBytes <= maxBytes) text.substring(0, end) + TruncationMarker else text.substring(0, end)
}
