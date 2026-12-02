package app.naviamp.domain.diagnostics

import app.naviamp.domain.network.NaviampAppBuildNumber
import app.naviamp.domain.network.NaviampAppVersion
import kotlinx.coroutines.CoroutineScope
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * The process-wide diagnostic log. Hosts [install] it before Core starts so providers, Core and the
 * fatal-exception hook share one buffer. Logging never throws and never blocks the caller.
 */
object NaviampLog {
    val redactor = NaviampLogRedactor()

    @Volatile
    var debugEnabled: Boolean = false

    private val buffer = NaviampLogBuffer()

    @OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)
    private val captureInProgress = kotlin.concurrent.atomics.AtomicBoolean(false)

    @OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)
    private val capturedThisProcess = kotlin.concurrent.atomics.AtomicBoolean(false)

    @Volatile
    private var store: NaviampLogFileStore? = null

    @Volatile
    var writer: NaviampLogWriter? = null
        private set

    @Volatile
    private var context = NaviampReportContext(appVersion = NaviampAppVersion, appBuild = NaviampAppBuildNumber)

    /** Pre-rendered so the fatal hook does no context work while the process is dying. */
    @Volatile
    private var crashHeader: String = context.renderHeader()

    fun install(store: NaviampLogFileStore, scope: CoroutineScope, platform: NaviampReportContext) {
        if (this.store != null) return
        this.store = store
        writer = NaviampLogWriter(store, buffer, scope).also(NaviampLogWriter::requestFlush)
        updateContext { platform.copy(debugLoggingEnabled = debugEnabled) }
    }

    val reportContext: NaviampReportContext get() = context

    /** The installed log directory, or null before [install]. */
    val fileStore: NaviampLogFileStore? get() = store

    fun updateContext(transform: (NaviampReportContext) -> NaviampReportContext) {
        runCatching {
            val next = transform(context)
            context = next
            crashHeader = next.renderHeader(redactor)
        }
    }

    fun log(event: NaviampDiagnosticEvent) {
        if (!debugEnabled && event.level < NaviampLogLevel.Warn) return
        try {
            val line = renderNaviampLogLine(event, nowEpochMillis(), redactor)
            buffer.add(line, event.level)
            writer?.requestFlush()
        } catch (_: Throwable) {
            // Logging is best effort and must never affect the caller.
        }
    }

    fun debug(name: String, vararg fields: Pair<String, NaviampLogField>, throwable: Throwable? = null) =
        log(NaviampDiagnosticEvent(name, NaviampLogLevel.Debug, fields.toList(), throwable))

    fun info(name: String, vararg fields: Pair<String, NaviampLogField>, throwable: Throwable? = null) =
        log(NaviampDiagnosticEvent(name, NaviampLogLevel.Info, fields.toList(), throwable))

    fun warn(name: String, vararg fields: Pair<String, NaviampLogField>, throwable: Throwable? = null) =
        log(NaviampDiagnosticEvent(name, NaviampLogLevel.Warn, fields.toList(), throwable))

    fun error(name: String, vararg fields: Pair<String, NaviampLogField>, throwable: Throwable? = null) =
        log(NaviampDiagnosticEvent(name, NaviampLogLevel.Error, fields.toList(), throwable))

    /** Recent rendered lines from memory, oldest first. */
    fun ringText(): String = buffer.ringText()

    /** The current crash-report header (already redacted). */
    fun header(): String = crashHeader

    /**
     * Records [throwable] as the last crash. Called from fatal-exception hooks: it never throws,
     * never waits on the writer, and writes through [NaviampLogFileStore.replaceAtomically].
     */
    @OptIn(ExperimentalUuidApi::class, kotlin.concurrent.atomics.ExperimentalAtomicApi::class)
    fun captureFatal(throwable: Throwable, pid: Int, epochMillis: Long) {
        // Overlapping fatal exceptions on different threads: only one writes at a time; a later,
        // non-overlapping one replaces the report (it is the one that ended the process).
        if (!captureInProgress.compareAndSet(false, true)) return
        try {
            val target = store ?: return
            val report = buildNaviampCrashReport(
                header = crashHeader,
                throwable = throwable,
                ringTail = buffer.ringText(),
                id = Uuid.random().toString(),
                pid = pid,
                epochMillis = epochMillis,
                redactor = redactor,
            )
            target.replaceAtomically(NaviampLogFiles.Crash, report)
            capturedThisProcess.store(true)
        } catch (_: Throwable) {
            // Capture is best effort; the platform hook always hands the crash on afterwards.
        } finally {
            captureInProgress.store(false)
        }
        // Keep the exception in the ordinary log too, in case the process survives it.
        log(NaviampDiagnosticEvent("app.uncaught", NaviampLogLevel.Error, throwable = throwable))
    }

    /**
     * The host ended normally. A crash file captured in this process came from an exception the
     * process survived (for example on a Desktop UI thread), so it is not an unexpected close; it
     * stays in the ordinary log. A crash file from an earlier process is left alone.
     */
    @OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)
    fun recordCleanExit() {
        if (!capturedThisProcess.load()) return
        runCatching { store?.delete(NaviampLogFiles.Crash) }
    }

    @OptIn(ExperimentalTime::class)
    fun nowEpochMillis(): Long = Clock.System.now().toEpochMilliseconds()

    @OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)
    fun resetForTest() {
        captureInProgress.store(false)
        capturedThisProcess.store(false)
        store = null
        writer = null
        debugEnabled = false
        buffer.clear()
        redactor.clearKnownValues()
        context = NaviampReportContext(appVersion = NaviampAppVersion, appBuild = NaviampAppBuildNumber)
        crashHeader = context.renderHeader()
    }
}
