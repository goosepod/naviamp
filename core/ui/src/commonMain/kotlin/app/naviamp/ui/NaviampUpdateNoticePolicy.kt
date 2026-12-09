package app.naviamp.ui

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

/** How often this device has announced one release. Device state: never synced or exported. */
data class NaviampUpdateNoticeHistory(
    val version: String,
    val timesShown: Int,
    val lastShownEpochMillis: Long,
)

/** Opaque per-device persistence for [NaviampUpdateNoticeHistory]. */
interface NaviampUpdateNoticeHistoryStore {
    fun load(): NaviampUpdateNoticeHistory?
    fun save(history: NaviampUpdateNoticeHistory)
}

class MemoryNaviampUpdateNoticeHistoryStore(
    private var history: NaviampUpdateNoticeHistory? = null,
) : NaviampUpdateNoticeHistoryStore {
    override fun load(): NaviampUpdateNoticeHistory? = history
    override fun save(history: NaviampUpdateNoticeHistory) {
        this.history = history
    }
}

/**
 * Decides whether an available release may be announced again.
 *
 * A release is announced when first found, and each later showing waits for the gap after the
 * previous one: [gapsMillis] has one entry per repeat, so its size + 1 is the cap. A different
 * release version starts a new count.
 */
class NaviampUpdateNoticePolicy(
    val gapsMillis: List<Long> = NaviampUpdateNoticeGapsMillis,
) {
    init {
        require(gapsMillis.all { it >= 0L })
    }

    val maxShowings: Int get() = gapsMillis.size + 1

    fun shouldShow(version: String, history: NaviampUpdateNoticeHistory?, nowEpochMillis: Long): Boolean {
        val previous = history?.takeIf { it.version == version && it.timesShown > 0 } ?: return true
        if (previous.timesShown >= maxShowings) return false
        return nowEpochMillis - previous.lastShownEpochMillis >= gapsMillis[previous.timesShown - 1]
    }

    fun recordShown(version: String, history: NaviampUpdateNoticeHistory?, nowEpochMillis: Long): NaviampUpdateNoticeHistory {
        val shown = history?.takeIf { it.version == version }?.timesShown?.coerceAtLeast(0) ?: 0
        return NaviampUpdateNoticeHistory(
            version = version,
            timesShown = (shown + 1).coerceAtMost(maxShowings),
            lastShownEpochMillis = nowEpochMillis,
        )
    }
}

/** Applies [policy] to the device history; claiming a notice records it as one showing. */
class NaviampUpdateNoticeScheduler(
    private val store: NaviampUpdateNoticeHistoryStore,
    private val nowEpochMillis: () -> Long,
    private val policy: NaviampUpdateNoticePolicy = NaviampUpdateNoticePolicy(),
) {
    /** Returns true, and counts the showing, when [update] may be announced now. */
    fun claim(update: NaviampAvailableUpdate): Boolean {
        val history = runCatching { store.load() }.getOrNull()
        val now = nowEpochMillis()
        if (!policy.shouldShow(update.version, history, now)) return false
        runCatching { store.save(policy.recordShown(update.version, history, now)) }
        return true
    }
}

/** Encodes history for an opaque string store; unreadable or invalid values decode to null. */
fun encodeNaviampUpdateNoticeHistory(history: NaviampUpdateNoticeHistory): String =
    buildJsonObject {
        put(HistoryVersion, history.version)
        put(HistoryTimesShown, history.timesShown)
        put(HistoryLastShown, history.lastShownEpochMillis)
    }.toString()

fun decodeNaviampUpdateNoticeHistory(encoded: String?): NaviampUpdateNoticeHistory? {
    if (encoded.isNullOrBlank()) return null
    return runCatching {
        val value = Json.parseToJsonElement(encoded).jsonObject
        NaviampUpdateNoticeHistory(
            version = value.getValue(HistoryVersion).jsonPrimitive.content,
            timesShown = value.getValue(HistoryTimesShown).jsonPrimitive.int,
            lastShownEpochMillis = value.getValue(HistoryLastShown).jsonPrimitive.long,
        )
    }.getOrNull()?.takeIf { it.version.isNotBlank() && it.timesShown >= 0 && it.lastShownEpochMillis >= 0L }
}

internal fun naviampUpdateNoticeNowEpochMillis(): Long =
    kotlin.time.Clock.System.now().toEpochMilliseconds()

private const val HistoryVersion = "version"
private const val HistoryTimesShown = "timesShown"
private const val HistoryLastShown = "lastShownEpochMillis"
private const val DayMillis = 24L * 60L * 60L * 1_000L

/** Second showing 1 day after the first, third 3 days after the second, then never again. */
val NaviampUpdateNoticeGapsMillis: List<Long> = listOf(DayMillis, 3L * DayMillis)
