package app.naviamp.domain.diagnostics

import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Safe, shareable context for reports. Fields not yet known are omitted from the header. */
data class NaviampReportContext(
    val appVersion: String,
    val appBuild: String,
    val os: String? = null,
    val device: String? = null,
    val abi: String? = null,
    val providerType: String? = null,
    val serverVersion: String? = null,
    val route: String? = null,
    val debugLoggingEnabled: Boolean = false,
    val artistCount: Long? = null,
    val albumCount: Long? = null,
    val trackCount: Long? = null,
)

fun NaviampReportContext.renderHeader(redactor: NaviampLogRedactor? = null): String = buildList {
    add("Naviamp $appVersion (build $appBuild)")
    os?.let { add("OS: $it") }
    device?.let { add("Device: $it") }
    abi?.let { add("ABI: $it") }
    providerType?.let { type -> add("Provider: " + listOfNotNull(type, serverVersion).joinToString(" ")) }
    route?.let { add("Route: $it") }
    add("Debug logging: " + if (debugLoggingEnabled) "on" else "off")
    val counts = listOfNotNull(
        artistCount?.let { "artists=$it" },
        albumCount?.let { "albums=$it" },
        trackCount?.let { "tracks=$it" },
    )
    if (counts.isNotEmpty()) add("Library: " + counts.joinToString(" "))
}.joinToString("\n") { line -> redactor?.filter(line) ?: line }

const val NaviampCrashFirstLinePrefix = "NAVIAMP-CRASH "

/**
 * The crash file: a machine-readable first line (`id`, `pid`, time, type; the pid is device-local and
 * is stripped before sharing), the header, the crash shape and the newest recent-log lines.
 */
@OptIn(ExperimentalTime::class)
fun buildNaviampCrashReport(
    header: String,
    throwable: Throwable,
    ringTail: String,
    id: String,
    pid: Int,
    epochMillis: Long,
    maxBytes: Int = 262_144,
    redactor: NaviampLogRedactor? = null,
): String {
    val firstLine = NaviampCrashFirstLinePrefix + "id=$id pid=$pid at=${Instant.fromEpochMilliseconds(epochMillis)} " +
        "type=${naviampTypeName(throwable)}"
    val crash = renderNaviampThrowable(throwable, maxBytes = 65_536, maxCauses = 16, maxFramesPerCause = 64, redactor = redactor)
    val head = "$firstLine\n$header\n--- crash ---\n$crash\n--- recent log ---\n"
    val remaining = maxBytes - head.encodeToByteArray().size
    return head + newestUtf8(ringTail, remaining.coerceAtLeast(0))
}

/** The newest whole lines of [text] that fit in [maxBytes]. */
internal fun newestUtf8(text: String, maxBytes: Int): String {
    val bytes = text.encodeToByteArray()
    if (bytes.size <= maxBytes) return text
    var start = bytes.size - maxBytes
    // Skip UTF-8 continuation bytes, then the partial first line.
    while (start < bytes.size && (bytes[start].toInt() and 0xC0) == 0x80) start++
    val tail = bytes.copyOfRange(start, bytes.size).decodeToString()
    return tail.substringAfter('\n', "")
}
