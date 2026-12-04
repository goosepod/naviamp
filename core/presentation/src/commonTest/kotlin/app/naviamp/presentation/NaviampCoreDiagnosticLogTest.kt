package app.naviamp.presentation

import app.naviamp.domain.diagnostics.NaviampExitImportance
import app.naviamp.domain.diagnostics.NaviampExitReason
import app.naviamp.domain.diagnostics.NaviampExitRecord
import app.naviamp.domain.diagnostics.NaviampIncidentKind
import app.naviamp.domain.diagnostics.NaviampIncidentRepository
import app.naviamp.domain.diagnostics.NaviampIncidentState
import app.naviamp.domain.diagnostics.NaviampLog
import app.naviamp.domain.diagnostics.NaviampLogFileStore
import app.naviamp.domain.diagnostics.NaviampLogFiles
import app.naviamp.domain.diagnostics.NaviampReportContext
import app.naviamp.ui.NaviampSavedConnectionUi
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NaviampCoreDiagnosticLogTest {
    private class MemoryStore : NaviampLogFileStore {
        val files = linkedMapOf<String, String>()
        override fun append(name: String, text: String) { files[name] = (files[name] ?: "") + text }
        override fun read(name: String, maxBytes: Int): String? = files[name]?.let {
            val bytes = it.encodeToByteArray()
            if (bytes.size <= maxBytes) it else bytes.copyOfRange(bytes.size - maxBytes, bytes.size).decodeToString()
        }
        override fun size(name: String): Long = files[name]?.encodeToByteArray()?.size?.toLong() ?: 0
        override fun rename(from: String, to: String) { files.remove(from)?.let { files[to] = it } }
        override fun replaceAtomically(name: String, text: String) { files[name] = text }
        override fun delete(name: String) { files.remove(name) }
    }

    private class RecordingShare : NaviampCoreReportSharePort {
        val shared = mutableListOf<Pair<String, String>>()
        var cleared = 0
        override fun clearSharedCopies() { cleared++ }
        override fun share(fileName: String, text: String) { shared += fileName to text }
    }

    @BeforeTest
    fun reset() = NaviampLog.resetForTest()

    @AfterTest
    fun cleanUp() = NaviampLog.resetForTest()

    private val now = 1_800_000_000_000L
    private val crashLine = "NAVIAMP-CRASH id=albums pid=4242 at=2027-01-15T08:00:00Z type=java.lang.IllegalStateException"

    private fun TestScope.subject(
        store: MemoryStore = MemoryStore(),
        share: RecordingShare = RecordingShare(),
        exits: List<NaviampExitRecord> = emptyList(),
        stateStore: NaviampCoreStateStore = NaviampCoreStateStore(),
    ): NaviampCoreDiagnosticLog {
        NaviampLog.install(store, backgroundScope, NaviampReportContext(appVersion = "2.12.2", appBuild = "67"))
        NaviampIncidentRepository(store).save(NaviampIncidentState(featureFirstSeenMillis = now - 60_000, newestSeenExitMillis = now - 60_000))
        return NaviampCoreDiagnosticLog(
            scope = backgroundScope,
            stateStore = stateStore,
            services = NaviampCoreDiagnosticLogServices(share = share, exitRecords = { exits }),
            providerInfo = { null },
            now = { now + 10_000 },
        )
    }

    @Test
    fun commandFailureLogsCommandTypeWithoutMessage() = runTest {
        NaviampLog.install(MemoryStore(), backgroundScope, NaviampReportContext(appVersion = "1", appBuild = "1"))
        val failing = object : NaviampCoreCommandController {
            override fun dispatch(command: NaviampCoreCommand) = NaviampCoreImmediateCommandResult.Deferred
            override suspend fun execute(command: NaviampCoreCommand): NaviampCoreCommandResult? =
                throw IllegalStateException("u=secret")
        }
        val failures = mutableListOf<Throwable>()
        val router = NaviampCoreCommandRouter(backgroundScope, listOf(failing)) { _, cause -> failures += cause }
        router.dispatch(NaviampCoreCommand.Home.Refresh)
        runCurrent()
        assertEquals(1, failures.size)
        val ring = NaviampLog.ringText()
        assertTrue(ring.contains("core.command.failed command=Refresh"), ring)
        assertTrue(ring.contains("code=CoreCommandFailed"), ring)
        assertTrue(ring.contains("IllegalStateException"), ring)
        assertFalse(ring.contains("secret"), ring)
    }

    @Test
    fun startWithCapturedCrashShowsNoticeOnceAndAcknowledgementPersists() = runTest {
        val store = MemoryStore()
        val stateStore = NaviampCoreStateStore()
        val log = subject(store = store, stateStore = stateStore)
        store.files[NaviampLogFiles.Crash] = "$crashLine\nheader\n--- crash ---\nframes\n"
        log.start()
        val notice = assertNotNull(stateStore.state.value.overlays.crashNotice)
        assertEquals("albums", notice.incidentId)
        assertEquals(NaviampIncidentKind.UnexpectedClose, notice.kind)
        assertNotNull(stateStore.state.value.shell.debugLog.lastIncidentEpochMillis)

        log.dispatch(NaviampCoreCommand.Diagnostics.DismissCrashNotice)
        assertNull(stateStore.state.value.overlays.crashNotice)

        val relaunched = NaviampCoreStateStore()
        NaviampCoreDiagnosticLog(backgroundScope, relaunched, NaviampCoreDiagnosticLogServices(), { null }, { now + 20_000 }).start()
        assertNull(relaunched.state.value.overlays.crashNotice)
        assertNotNull(relaunched.state.value.shell.debugLog.lastIncidentEpochMillis)
    }

    @Test
    fun openingTheNoticeOpensTheReportAndAcknowledges() = runTest {
        val store = MemoryStore()
        val stateStore = NaviampCoreStateStore()
        val log = subject(store = store, stateStore = stateStore)
        store.files[NaviampLogFiles.Crash] = "$crashLine\nheader\n"
        log.start()
        log.execute(NaviampCoreCommand.Diagnostics.OpenCrashNotice)
        assertNull(stateStore.state.value.overlays.crashNotice)
        assertNotNull(stateStore.state.value.overlays.debugReport)
        assertEquals("albums", NaviampIncidentRepository(store).load().acknowledgedId)
    }

    @Test
    fun backgroundExitIsLoggedButDoesNotPrompt() = runTest {
        val stateStore = NaviampCoreStateStore()
        subject(
            stateStore = stateStore,
            exits = listOf(NaviampExitRecord(NaviampExitReason.LowMemory, NaviampExitImportance.Background, 0, 9, now)),
        ).start()
        assertNull(stateStore.state.value.overlays.crashNotice)
        assertTrue(NaviampLog.ringText().contains("app.previous_exit reason=LowMemory importance=Background"), NaviampLog.ringText())
    }

    @Test
    fun reportSnapshotIsImmutableStripsPidAndIsBounded() = runTest {
        val store = MemoryStore()
        val share = RecordingShare()
        val stateStore = NaviampCoreStateStore()
        val log = subject(store = store, share = share, stateStore = stateStore)
        store.files[NaviampLogFiles.Crash] = "$crashLine\nNaviamp 2.12.2 (build 67)\n--- crash ---\njava.lang.IllegalStateException\n"
        store.files[NaviampLogFiles.Current] = "x".repeat(400_000) + "\nnewest line\n"
        log.start()
        log.execute(NaviampCoreCommand.Diagnostics.OpenReport)
        val report = assertNotNull(stateStore.state.value.overlays.debugReport)
        NaviampLog.error("after.snapshot")
        log.dispatch(NaviampCoreCommand.Diagnostics.ShareReport(report.snapshotId))
        val (fileName, text) = share.shared.single()
        assertTrue(fileName.startsWith("naviamp-report-") && fileName.endsWith(".txt"), fileName)
        assertEquals(report.text, text)
        assertFalse(text.contains("pid="), text.take(500))
        assertFalse(text.contains("after.snapshot"))
        assertTrue(text.contains("Last unexpected close:"), text.take(500))
        assertTrue(text.contains("java.lang.IllegalStateException"))
        assertTrue(text.contains("newest line"))
        assertTrue(text.encodeToByteArray().size <= 262_144, "size ${text.encodeToByteArray().size}")
    }

    @Test
    fun anErrorLoggedJustBeforeOpeningIsInTheReport() = runTest {
        val stateStore = NaviampCoreStateStore()
        val log = subject(stateStore = stateStore)
        log.start()
        NaviampLog.error("albums.just.failed")
        log.execute(NaviampCoreCommand.Diagnostics.OpenReport)
        val report = assertNotNull(stateStore.state.value.overlays.debugReport)
        assertTrue(report.text.contains("albums.just.failed"), report.text)
    }

    @Test
    fun openingTheReportIsDeferredSoItCanFlushFirst() = runTest {
        val log = subject()
        assertEquals(NaviampCoreImmediateCommandResult.Deferred, log.dispatch(NaviampCoreCommand.Diagnostics.OpenReport))
        assertEquals(NaviampCoreImmediateCommandResult.Deferred, log.dispatch(NaviampCoreCommand.Diagnostics.OpenCrashNotice))
    }

    @Test
    fun clearInvalidatesOpenSnapshotAndRemovesEverything() = runTest {
        val store = MemoryStore()
        val share = RecordingShare()
        val stateStore = NaviampCoreStateStore()
        val log = subject(store = store, share = share, stateStore = stateStore)
        store.files[NaviampLogFiles.Crash] = "$crashLine\nheader\n"
        log.start()
        log.execute(NaviampCoreCommand.Diagnostics.OpenReport)
        val old = assertNotNull(stateStore.state.value.overlays.debugReport)
        log.execute(NaviampCoreCommand.Diagnostics.ClearLog)
        assertNull(stateStore.state.value.overlays.debugReport)
        log.dispatch(NaviampCoreCommand.Diagnostics.ShareReport(old.snapshotId))
        assertTrue(share.shared.isEmpty())
        assertNull(store.files[NaviampLogFiles.Crash])
        assertEquals(1, share.cleared)
        assertNull(stateStore.state.value.shell.debugLog.lastIncidentEpochMillis)
        log.execute(NaviampCoreCommand.Diagnostics.OpenReport)
        val reopened = assertNotNull(stateStore.state.value.overlays.debugReport)
        assertFalse(reopened.text.contains("--- crash ---"), reopened.text)
    }

    @Test
    fun stateDrivesContextKnownValuesAndDebugFlag() = runTest {
        val stateStore = NaviampCoreStateStore()
        val log = subject(stateStore = stateStore)
        log.start()
        stateStore.updateShell { shell ->
            shell.copy(
                connectionSettings = shell.connectionSettings.copy(
                    connection = shell.connectionSettings.connection.copy(
                        serverVersion = "0.65.0",
                        savedConnections = listOf(
                            NaviampSavedConnectionUi(
                                id = "c", displayName = "Home", serverUrl = "https://nd.home.lan:4533", username = "jbm", current = true,
                            ),
                        ),
                    ),
                ),
                playback = shell.playback.copy(settings = shell.playback.settings.copy(debugLoggingEnabled = true)),
            )
        }
        runCurrent()
        assertTrue(NaviampLog.debugEnabled)
        assertTrue(NaviampLog.reportContext.debugLoggingEnabled)
        assertEquals("0.65.0", NaviampLog.reportContext.serverVersion)
        val filtered = NaviampLog.redactor.filter("nd.home.lan and jbm")
        assertFalse(filtered.contains("nd.home.lan"), filtered)
        assertFalse(filtered.contains("jbm"), filtered)
    }

    @Test
    fun partialConnectionFormInputNeverBecomesAKnownValue() = runTest {
        val stateStore = NaviampCoreStateStore()
        subject(stateStore = stateStore).start()
        listOf("n", "na", "nav", "navi", "navid", "navidrome.home.lan").forEach { typed ->
            stateStore.updateShell { shell ->
                val connection = shell.connectionSettings.connection
                shell.copy(connectionSettings = shell.connectionSettings.copy(
                    connection = connection.copy(form = connection.form.copy(serverUrl = "https://$typed", username = typed)),
                ))
            }
            runCurrent()
        }
        assertEquals("Naviamp Navidrome", NaviampLog.redactor.filter("Naviamp Navidrome"))
        assertTrue(NaviampLog.header().startsWith("Naviamp 2.12.2"), NaviampLog.header())
    }

    @Test
    fun removedConnectionsStopBeingRedactedButCurrentOnesStay() = runTest {
        val stateStore = NaviampCoreStateStore()
        subject(stateStore = stateStore).start()
        fun saved(vararg hosts: String) = stateStore.updateShell { shell ->
            val connection = shell.connectionSettings.connection
            shell.copy(connectionSettings = shell.connectionSettings.copy(connection = connection.copy(
                savedConnections = hosts.map { NaviampSavedConnectionUi(it, it, "https://$it", "user-$it") },
            )))
        }
        saved("old.example.lan", "new.example.lan")
        runCurrent()
        saved("new.example.lan")
        runCurrent()
        val filtered = NaviampLog.redactor.filter("old.example.lan new.example.lan")
        assertEquals("old.example.lan <known>", filtered)
    }

    @Test
    fun systemBackClosesDebugReportFirst() {
        val state = NaviampCoreState().let {
            it.copy(overlays = it.overlays.copy(statsForNerdsVisible = true, debugReport = app.naviamp.ui.NaviampDebugReportUi(1, "x", false)))
        }
        assertEquals(NaviampCoreCommand.Diagnostics.CloseReport, state.systemBackCommand())
    }
}
