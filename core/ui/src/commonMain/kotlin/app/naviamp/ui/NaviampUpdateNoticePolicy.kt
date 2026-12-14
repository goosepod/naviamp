package app.naviamp.ui

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** How often this device has announced one release. */
data class NaviampUpdateNoticeRecord(
    val version: String,
    val timesShown: Int,
    val lastShownEpochMillis: Long,
)

/**
 * The notice count of each release this device has announced, so switching between the stable
 * and beta channels never resets another release's count. Device state: never synced or exported.
 */
data class NaviampUpdateNoticeHistory(val releases: List<NaviampUpdateNoticeRecord> = emptyList()) {
    constructor(vararg releases: NaviampUpdateNoticeRecord) : this(releases.toList())

    fun record(version: String): NaviampUpdateNoticeRecord? = releases.firstOrNull { it.version == version }
}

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
        val previous = history?.record(version)?.takeIf { it.timesShown > 0 } ?: return true
        if (previous.timesShown >= maxShowings) return false
        return nowEpochMillis - previous.lastShownEpochMillis >= gapsMillis[previous.timesShown - 1]
    }

    /** Counts one showing of [version], keeping the other releases' counts. */
    fun recordShown(version: String, history: NaviampUpdateNoticeHistory?, nowEpochMillis: Long): NaviampUpdateNoticeHistory {
        val shown = history?.record(version)?.timesShown?.coerceAtLeast(0) ?: 0
        val updated = NaviampUpdateNoticeRecord(
            version = version,
            timesShown = (shown + 1).coerceAtMost(maxShowings),
            lastShownEpochMillis = nowEpochMillis,
        )
        val others = history?.releases.orEmpty().filter { it.version != version }
        // Only recent releases can still be offered, so older entries are dropped to keep the history
        // small. Stable releases and prereleases keep separate budgets: a run of betas must never
        // evict the stable release the Stable channel can still offer.
        val (prereleases, stable) = (listOf(updated) + others)
            .sortedByDescending { it.lastShownEpochMillis }
            .partition { isNaviampPrerelease(it.version) }
        return NaviampUpdateNoticeHistory(
            (stable.take(NaviampUpdateNoticeRememberedReleases) + prereleases.take(NaviampUpdateNoticeRememberedReleases))
                .sortedByDescending { it.lastShownEpochMillis },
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

/** Encodes history for an opaque string store. */
fun encodeNaviampUpdateNoticeHistory(history: NaviampUpdateNoticeHistory): String =
    buildJsonObject {
        putJsonArray(HistoryReleases) {
            history.releases.forEach { record ->
                addJsonObject {
                    put(HistoryVersion, record.version)
                    put(HistoryTimesShown, record.timesShown)
                    put(HistoryLastShown, record.lastShownEpochMillis)
                }
            }
        }
    }.toString()

/** Unreadable values decode to null; an invalid entry is skipped, so its release starts at zero. */
fun decodeNaviampUpdateNoticeHistory(encoded: String?): NaviampUpdateNoticeHistory? {
    if (encoded.isNullOrBlank()) return null
    val entries = runCatching {
        Json.parseToJsonElement(encoded).jsonObject.getValue(HistoryReleases).jsonArray
    }.getOrNull() ?: return null
    val releases = entries.mapNotNull { entry ->
        runCatching { (entry as JsonObject).toNoticeRecord() }.getOrNull()
            ?.takeIf { it.version.isNotBlank() && it.timesShown >= 0 && it.lastShownEpochMillis >= 0L }
    }.distinctBy { it.version }
    return NaviampUpdateNoticeHistory(releases)
}

private fun JsonObject.toNoticeRecord() = NaviampUpdateNoticeRecord(
    version = getValue(HistoryVersion).jsonPrimitive.content,
    timesShown = getValue(HistoryTimesShown).jsonPrimitive.int,
    lastShownEpochMillis = getValue(HistoryLastShown).jsonPrimitive.long,
)

internal fun naviampUpdateNoticeNowEpochMillis(): Long =
    kotlin.time.Clock.System.now().toEpochMilliseconds()

private const val HistoryReleases = "releases"
private const val HistoryVersion = "version"
private const val HistoryTimesShown = "timesShown"
private const val HistoryLastShown = "lastShownEpochMillis"
private const val DayMillis = 24L * 60L * 60L * 1_000L

/** How many stable releases', and separately prereleases', counts a device keeps. */
internal const val NaviampUpdateNoticeRememberedReleases = 8

/** Second showing 1 day after the first, third 3 days after the second, then never again. */
val NaviampUpdateNoticeGapsMillis: List<Long> = listOf(DayMillis, 3L * DayMillis)
