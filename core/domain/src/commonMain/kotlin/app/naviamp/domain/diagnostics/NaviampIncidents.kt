package app.naviamp.domain.diagnostics

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

enum class NaviampExitReason { Crash, CrashNative, Anr, LowMemory, Other, UserRequested, ExitSelf, PackageUpdated, Unknown }

enum class NaviampExitImportance { Foreground, Visible, Background }

/** A structured OS exit record (Android `ApplicationExitInfo`); never carries free-form text. */
data class NaviampExitRecord(
    val reason: NaviampExitReason,
    val importance: NaviampExitImportance,
    val status: Int,
    val pid: Int,
    val epochMillis: Long,
)

enum class NaviampIncidentKind { UnexpectedClose, ForegroundMemoryKill }

@Serializable
data class NaviampIncident(
    val id: String,
    val epochMillis: Long,
    val pid: Int,
    val kind: NaviampIncidentKind,
    val errorType: String? = null,
    val osReason: NaviampExitReason? = null,
    val hasStack: Boolean,
)

@Serializable
data class NaviampIncidentState(
    val last: NaviampIncident? = null,
    val acknowledgedId: String? = null,
    val newestSeenExitMillis: Long = 0,
    val featureFirstSeenMillis: Long = 0,
)

data class NaviampIncidentReconciliation(
    val state: NaviampIncidentState,
    val prompt: NaviampIncident?,
    val loggedExits: List<NaviampExitRecord>,
)

/** Whether an exit should prompt the user, and how it is described. */
fun NaviampExitRecord.prompts(): NaviampIncidentKind? = when (reason) {
    NaviampExitReason.Crash, NaviampExitReason.CrashNative, NaviampExitReason.Anr -> NaviampIncidentKind.UnexpectedClose
    NaviampExitReason.LowMemory -> NaviampIncidentKind.ForegroundMemoryKill.takeIf {
        importance == NaviampExitImportance.Foreground || importance == NaviampExitImportance.Visible
    }
    else -> null
}

fun acknowledgeNaviampIncident(state: NaviampIncidentState): NaviampIncidentState =
    state.copy(acknowledgedId = state.last?.id ?: state.acknowledgedId)

private const val SameExitWindowMillis = 10_000L

/**
 * Folds the captured crash file's first line and new OS exit records into the incident state.
 * One "last unexpected incident" is kept: a matching OS record only enriches a captured crash, an
 * older record never replaces a newer incident, and non-prompting exits are logged only.
 */
fun reconcileNaviampIncidents(
    state: NaviampIncidentState,
    capturedCrashHeaderLine: String?,
    exits: List<NaviampExitRecord>,
    nowMillis: Long,
): NaviampIncidentReconciliation {
    if (state.featureFirstSeenMillis == 0L) {
        // First launch with this feature: older exits predate it and are history, not incidents.
        val newest = exits.maxOfOrNull(NaviampExitRecord::epochMillis) ?: 0L
        val initial = state.copy(featureFirstSeenMillis = nowMillis, newestSeenExitMillis = maxOf(state.newestSeenExitMillis, newest))
        val captured = parseCapturedCrash(capturedCrashHeaderLine)
        val last = captured?.takeIf { it.epochMillis >= (initial.last?.epochMillis ?: Long.MIN_VALUE) } ?: initial.last
        val next = initial.copy(last = last)
        return NaviampIncidentReconciliation(next, promptFor(next), emptyList())
    }

    var last = state.last
    parseCapturedCrash(capturedCrashHeaderLine)?.let { captured ->
        if (captured.id != last?.id && captured.epochMillis >= (last?.epochMillis ?: Long.MIN_VALUE)) last = captured
    }

    val fresh = exits.filter { it.epochMillis > state.newestSeenExitMillis }.sortedBy(NaviampExitRecord::epochMillis)
    val logged = mutableListOf<NaviampExitRecord>()
    for (exit in fresh) {
        val current = last
        val kind = exit.prompts()
        if (current != null && current.matches(exit)) {
            last = current.copy(osReason = exit.reason)
            continue
        }
        logged += exit
        if (kind != null && exit.epochMillis > (current?.epochMillis ?: Long.MIN_VALUE)) {
            last = NaviampIncident(
                id = "exit-${exit.epochMillis}-${exit.pid}-${exit.reason.name}",
                epochMillis = exit.epochMillis,
                pid = exit.pid,
                kind = kind,
                osReason = exit.reason,
                hasStack = false,
            )
        }
    }
    val next = state.copy(
        last = last,
        newestSeenExitMillis = maxOf(state.newestSeenExitMillis, fresh.maxOfOrNull(NaviampExitRecord::epochMillis) ?: 0L),
    )
    return NaviampIncidentReconciliation(next, promptFor(next), logged)
}

private fun promptFor(state: NaviampIncidentState): NaviampIncident? =
    state.last?.takeIf { it.id != state.acknowledgedId }

private fun NaviampIncident.matches(exit: NaviampExitRecord): Boolean =
    hasStack && osReason == null && pid == exit.pid &&
        exit.prompts() == NaviampIncidentKind.UnexpectedClose &&
        abs(exit.epochMillis - epochMillis) <= SameExitWindowMillis

@OptIn(ExperimentalTime::class)
private fun parseCapturedCrash(line: String?): NaviampIncident? {
    if (line == null || !line.startsWith(NaviampCrashFirstLinePrefix)) return null
    val fields = line.removePrefix(NaviampCrashFirstLinePrefix).split(' ')
        .mapNotNull { part -> part.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }
        .toMap()
    return runCatching {
        NaviampIncident(
            id = fields.getValue("id"),
            epochMillis = Instant.parse(fields.getValue("at")).toEpochMilliseconds(),
            pid = fields.getValue("pid").toInt(),
            kind = NaviampIncidentKind.UnexpectedClose,
            errorType = fields["type"],
            hasStack = true,
        )
    }.getOrNull()
}

/** Device-local incident state, kept beside the log files so it is never backed up or synced. */
class NaviampIncidentRepository(private val store: NaviampLogFileStore) {
    private val json = Json { ignoreUnknownKeys = true }

    fun load(): NaviampIncidentState = runCatching {
        store.read(NaviampLogFiles.Incident, 65_536)?.let { json.decodeFromString<NaviampIncidentState>(it) }
    }.getOrNull() ?: NaviampIncidentState()

    fun save(state: NaviampIncidentState) {
        runCatching { store.replaceAtomically(NaviampLogFiles.Incident, json.encodeToString(state)) }
    }
}
