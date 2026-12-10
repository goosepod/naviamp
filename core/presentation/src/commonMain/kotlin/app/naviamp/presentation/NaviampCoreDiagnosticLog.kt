package app.naviamp.presentation

import app.naviamp.domain.diagnostics.NaviampDiagnosticCode
import app.naviamp.domain.diagnostics.NaviampExitRecord
import app.naviamp.domain.diagnostics.NaviampIncidentRepository
import app.naviamp.domain.diagnostics.NaviampIncidentState
import app.naviamp.domain.diagnostics.NaviampLog
import app.naviamp.domain.diagnostics.NaviampLogField
import app.naviamp.domain.diagnostics.NaviampLogFiles
import app.naviamp.domain.diagnostics.acknowledgeNaviampIncident
import app.naviamp.domain.diagnostics.reconcileNaviampIncidents
import app.naviamp.ui.NaviampCrashNoticeUi
import app.naviamp.ui.NaviampDebugLogSummaryUi
import app.naviamp.ui.NaviampDebugReportUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** Native effect that hands a finished report to the user: a share sheet, or a save dialog on Desktop. */
fun interface NaviampCoreReportSharePort {
    fun share(fileName: String, text: String)

    /** Removes any copies a previous [share] left on the device (called by Clear). */
    fun clearSharedCopies() {}

    companion object {
        val Unavailable = NaviampCoreReportSharePort { _, _ -> }
    }
}

/** Host boundaries for the debug log; Core owns every decision about them. */
data class NaviampCoreDiagnosticLogServices(
    val share: NaviampCoreReportSharePort = NaviampCoreReportSharePort.Unavailable,
    val exitRecords: () -> List<NaviampExitRecord> = { emptyList() },
    val saveInsteadOfShare: Boolean = false,
)

/**
 * Owns the crash notice, the report snapshot, Clear, and keeping [NaviampLog]'s context, debug flag and
 * known-value redaction in step with product state.
 */
class NaviampCoreDiagnosticLog(
    private val scope: CoroutineScope,
    private val stateStore: NaviampCoreStateStore,
    private val services: NaviampCoreDiagnosticLogServices,
    private val providerInfo: () -> Pair<String, String>?,
    private val now: () -> Long = NaviampLog::nowEpochMillis,
) : NaviampCoreCommandController {
    private var incidents = NaviampIncidentState()
    private var snapshotId = 0L

    private val repository get() = NaviampLog.fileStore?.let(::NaviampIncidentRepository)

    fun start() {
        val crashLine = NaviampLog.fileStore
            ?.let { store -> runCatching { store.read(NaviampLogFiles.Crash, ReportBytes) }.getOrNull() }
            ?.lineSequence()?.firstOrNull()
        val exits = runCatching { services.exitRecords() }.getOrDefault(emptyList())
        val result = reconcileNaviampIncidents(repository?.load() ?: NaviampIncidentState(), crashLine, exits, now())
        incidents = result.state
        repository?.save(incidents)
        result.loggedExits.forEach { exit ->
            NaviampLog.warn(
                "app.previous_exit",
                "reason" to NaviampLogField.EnumName(exit.reason),
                "importance" to NaviampLogField.EnumName(exit.importance),
                "status" to NaviampLogField.Status(exit.status),
                "code" to NaviampLogField.Code(NaviampDiagnosticCode.PreviousExit),
            )
        }
        publishSummary()
        result.prompt?.let { incident ->
            stateStore.update { it.copy(overlays = it.overlays.copy(crashNotice = NaviampCrashNoticeUi(incident.id, incident.kind))) }
        }
        scope.launch {
            stateStore.state.map { state -> observed(state) }.distinctUntilChanged().collect(::apply)
        }
    }

    override fun dispatch(command: NaviampCoreCommand): NaviampCoreImmediateCommandResult {
        if (command !is NaviampCoreCommand.Diagnostics) return NaviampCoreImmediateCommandResult.Unhandled
        when (command) {
            NaviampCoreCommand.Diagnostics.CloseReport ->
                stateStore.update { it.copy(overlays = it.overlays.copy(debugReport = null)) }
            is NaviampCoreCommand.Diagnostics.ShareReport -> share(command.snapshotId)
            NaviampCoreCommand.Diagnostics.DismissCrashNotice -> acknowledge()
            // Opening flushes pending lines first so the snapshot includes the newest events.
            NaviampCoreCommand.Diagnostics.OpenReport,
            NaviampCoreCommand.Diagnostics.OpenCrashNotice,
            NaviampCoreCommand.Diagnostics.ClearLog -> return NaviampCoreImmediateCommandResult.Deferred
        }
        return NaviampCoreImmediateCommandResult.Handled()
    }

    override suspend fun execute(command: NaviampCoreCommand): NaviampCoreCommandResult? {
        when (command) {
            NaviampCoreCommand.Diagnostics.ClearLog -> clear()
            NaviampCoreCommand.Diagnostics.OpenReport -> {
                NaviampLog.writer?.flushNow()
                openReport()
            }
            NaviampCoreCommand.Diagnostics.OpenCrashNotice -> {
                acknowledge()
                NaviampLog.writer?.flushNow()
                openReport()
            }
            else -> return null
        }
        return NaviampCoreCommandResult.Completed
    }

    private fun acknowledge() {
        incidents = acknowledgeNaviampIncident(incidents)
        repository?.save(incidents)
        stateStore.update { it.copy(overlays = it.overlays.copy(crashNotice = null)) }
    }

    private fun openReport() {
        val report = NaviampDebugReportUi(++snapshotId, buildReport(), services.saveInsteadOfShare)
        stateStore.update { it.copy(overlays = it.overlays.copy(debugReport = report)) }
        NaviampLog.writer?.requestFlush()
    }

    private fun share(id: Long) {
        val report = stateStore.state.value.overlays.debugReport?.takeIf { it.snapshotId == id } ?: return
        runCatching { services.share.share(reportFileName(now()), report.text) }
    }

    private suspend fun clear() {
        NaviampLog.writer?.clear()
        runCatching { services.share.clearSharedCopies() }
        val cleared = now()
        incidents = NaviampIncidentState(featureFirstSeenMillis = cleared, newestSeenExitMillis = cleared)
        repository?.save(incidents)
        snapshotId++
        stateStore.update { it.copy(overlays = it.overlays.copy(debugReport = null, crashNotice = null)) }
        publishSummary()
    }

    private fun publishSummary() {
        val summary = NaviampDebugLogSummaryUi(incidents.last?.epochMillis, incidents.last?.kind)
        stateStore.updateShell { it.copy(debugLog = summary) }
    }

    @OptIn(ExperimentalTime::class)
    private fun buildReport(): String {
        val incident = incidents.last
        val incidentLine = if (incident == null) {
            "Last unexpected close: none recorded"
        } else {
            "Last unexpected close: ${Instant.fromEpochMilliseconds(incident.epochMillis)} ${incident.kind.name}" +
                (incident.errorType?.let { " $it" } ?: "") + (incident.osReason?.let { " (Android: ${it.name})" } ?: "")
        }
        val head = "Naviamp debug report\n${NaviampLog.header()}\n$incidentLine\n"
        // The crash file's first line holds the device-local pid; it is never shared.
        val crash = incident?.takeIf { it.hasStack }?.let {
            NaviampLog.fileStore?.let { store -> runCatching { store.read(NaviampLogFiles.Crash, ReportBytes) }.getOrNull() }
        }?.substringAfter('\n', "")?.takeIf(String::isNotBlank)
        val crashSection = crash?.let { "--- last crash report ---\n" + headUtf8(it, CrashSectionBytes) + "\n" }.orEmpty()
        val used = (head + crashSection).encodeToByteArray().size + LogSectionTitle.length
        val tail = NaviampLog.writer?.readLogTail((ReportBytes - used).coerceAtLeast(0)).orEmpty()
        return head + crashSection + LogSectionTitle + tail
    }

    private data class Observed(
        val debug: Boolean,
        val route: String,
        val provider: Pair<String, String>?,
        val serverVersion: String?,
        val artists: Long,
        val albums: Long,
        val tracks: Long,
        val known: Set<String>,
    )

    private fun observed(state: NaviampCoreState): Observed {
        val shell = state.shell
        val connection = shell.connectionSettings.connection
        val provider = runCatching { providerInfo() }.getOrNull()
        // Only saved connections: form fields change on every keystroke, and their partial values
        // ("nav", "navi"...) would otherwise redact ordinary words.
        val known = buildSet {
            connection.savedConnections.flatMap { listOf(it.serverUrl, it.username) }
                .filter(String::isNotBlank)
                .forEach { value ->
                    add(value)
                    hostOf(value)?.let(::add)
                }
            shell.connectionSettings.currentSourceId?.let(::add)
            provider?.second?.let(::add)
        }
        return Observed(
            debug = shell.playback.settings.debugLoggingEnabled,
            route = shell.shellChrome.selectedRoute.name,
            provider = provider,
            serverVersion = connection.serverVersion,
            artists = shell.library.artists.items.size.toLong(),
            albums = shell.library.albums.items.size.toLong(),
            tracks = shell.library.songs.tracks.size.toLong(),
            known = known,
        )
    }

    private var lastRoute: String? = null

    private fun apply(observed: Observed) {
        NaviampLog.debugEnabled = observed.debug
        if (observed.route != lastRoute) {
            lastRoute = observed.route
            NaviampLog.info("nav.route", "route" to NaviampLogField.Route(observed.route))
        }
        NaviampLog.redactor.replaceKnownValues(observed.known)
        NaviampLog.updateContext {
            it.copy(
                debugLoggingEnabled = observed.debug,
                route = observed.route,
                providerType = observed.provider?.first,
                serverVersion = observed.serverVersion,
                artistCount = observed.artists,
                albumCount = observed.albums,
                trackCount = observed.tracks,
            )
        }
    }

    private companion object {
        const val ReportBytes = 262_144
        const val CrashSectionBytes = 131_072
        const val LogSectionTitle = "--- current log ---\n"

        fun hostOf(value: String): String? =
            value.substringAfter("://", "").substringBefore('/').substringBefore('?').substringAfter('@')
                .let { if (it.startsWith('[')) it.substringBefore(']').drop(1) else it.substringBefore(':') }
                .takeIf { it.isNotBlank() }

        @OptIn(ExperimentalTime::class)
        fun reportFileName(epochMillis: Long): String {
            val stamp = Instant.fromEpochMilliseconds(epochMillis).toString()
                .substringBefore('.').removeSuffix("Z").replace("-", "").replace(":", "").replace('T', '-')
            return "naviamp-report-$stamp.txt"
        }

        fun headUtf8(text: String, maxBytes: Int): String {
            val bytes = text.encodeToByteArray()
            if (bytes.size <= maxBytes) return text
            var end = maxBytes
            while (end > 0 && (bytes[end].toInt() and 0xC0) == 0x80) end--
            return bytes.copyOfRange(0, end).decodeToString().substringBeforeLast('\n') + "\n…[truncated]"
        }
    }
}
