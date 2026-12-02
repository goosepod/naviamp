package app.naviamp.domain.diagnostics

import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NaviampCrashCaptureTest {
    @BeforeTest
    fun reset() = NaviampLog.resetForTest()

    @AfterTest
    fun cleanUp() = NaviampLog.resetForTest()

    private val platform = NaviampReportContext(appVersion = "2.12.2", appBuild = "67", os = "Android 14 (API 34)")

    @Test
    fun captureWritesTheCrashFileThroughAtomicReplace() = runTest {
        val store = FakeNaviampLogFileStore()
        NaviampLog.install(store, backgroundScope, platform)
        NaviampLog.captureFatal(IllegalStateException("u=secret"), pid = 4242, epochMillis = 0)
        assertEquals(1, store.calls.count { it == "replace:${NaviampLogFiles.Crash}" })
        val report = store.files.getValue(NaviampLogFiles.Crash)
        assertTrue(report.startsWith("NAVIAMP-CRASH id="), report.lineSequence().first())
        assertTrue(report.lineSequence().first().contains(" pid=4242 "), report.lineSequence().first())
        assertTrue(report.lineSequence().first().endsWith(" type=java.lang.IllegalStateException") ||
            report.lineSequence().first().endsWith(" type=kotlin.IllegalStateException"), report.lineSequence().first())
        assertTrue(report.contains("--- crash ---"))
        assertTrue(report.contains("--- recent log ---"))
        assertFalse(report.contains("secret"))
    }

    @Test
    fun captureIncludesRecentLogLines() = runTest {
        val store = FakeNaviampLogFileStore()
        NaviampLog.install(store, backgroundScope, platform)
        NaviampLog.warn("library.albumIndex.failed", "code" to NaviampLogField.Code(NaviampDiagnosticCode.AlbumIndexRefreshFailed))
        NaviampLog.captureFatal(IllegalStateException(), pid = 1, epochMillis = 0)
        assertTrue(store.files.getValue(NaviampLogFiles.Crash).contains("library.albumIndex.failed"))
    }

    @Test
    fun captureWithOnlyPlatformContextStillWritesPartialHeader() = runTest {
        val store = FakeNaviampLogFileStore()
        NaviampLog.install(store, backgroundScope, platform)
        NaviampLog.captureFatal(IllegalStateException(), pid = 1, epochMillis = 0)
        val report = store.files.getValue(NaviampLogFiles.Crash)
        assertTrue(report.contains("Naviamp 2.12.2 (build 67)"), report)
        assertTrue(report.contains("OS: Android 14 (API 34)"), report)
        assertFalse(report.contains("Provider:"), report)
    }

    @Test
    fun captureBeforeInstallDoesNothingAndDoesNotThrow() {
        NaviampLog.captureFatal(IllegalStateException(), pid = 1, epochMillis = 0)
    }

    @Test
    fun updatedContextAppearsInTheCrashHeaderAndIsRedacted() = runTest {
        val store = FakeNaviampLogFileStore()
        NaviampLog.install(store, backgroundScope, platform)
        NaviampLog.updateContext { it.copy(providerType = "Navidrome", serverVersion = "0.65.0 (b2debbb3)", route = "Library", albumCount = 3572) }
        NaviampLog.captureFatal(IllegalStateException(), pid = 1, epochMillis = 0)
        val report = store.files.getValue(NaviampLogFiles.Crash)
        assertTrue(report.contains("Provider: Navidrome 0.65.0 (b2debbb3)"), report)
        assertTrue(report.contains("Route: Library"), report)
        assertTrue(report.contains("albums=3572"), report)
    }

    @Test
    fun captureNeverThrowsWhenStoreFails() = runTest {
        val store = FakeNaviampLogFileStore().apply { failAll = true }
        NaviampLog.install(store, backgroundScope, platform)
        NaviampLog.captureFatal(IllegalStateException(), pid = 1, epochMillis = 0)
    }

    @Test
    fun crashFileIsCappedAt256Kb() = runTest {
        val store = FakeNaviampLogFileStore()
        NaviampLog.install(store, backgroundScope, platform)
        NaviampLog.debugEnabled = true
        repeat(2_000) { NaviampLog.info("filler", "t" to NaviampLogField.MusicText("x".repeat(200))) }
        fun recurse(depth: Int): Nothing = if (depth == 0) throw IllegalStateException() else recurse(depth - 1)
        val failure = runCatching { recurse(3_000) }.exceptionOrNull()!!
        NaviampLog.captureFatal(failure, pid = 1, epochMillis = 0)
        val size = store.files.getValue(NaviampLogFiles.Crash).encodeToByteArray().size
        assertTrue(size <= 262_144, "size $size")
    }

    @Test
    fun buildReportKeepsNewestRingLinesWhenTruncating() {
        val ring = (1..5_000).joinToString(separator = "\n", postfix = "\n") { "line $it ${"x".repeat(80)}" }
        val report = buildNaviampCrashReport("H", IllegalStateException(), ring, "id", pid = 7, epochMillis = 0, maxBytes = 20_000)
        assertTrue(report.encodeToByteArray().size <= 20_000)
        assertTrue(report.contains("line 5000 "))
        assertFalse(report.contains("line 1 "))
    }
}

class NaviampCrashCaptureRobustnessTest {
    @kotlin.test.AfterTest
    fun cleanUp() = NaviampLog.resetForTest()

    @Test
    fun aCaptureThatOverlapsAnotherIsSkipped() = kotlinx.coroutines.test.runTest {
        NaviampLog.resetForTest()
        var nested = true
        val store = object : NaviampLogFileStore by FakeNaviampLogFileStore() {
            var replaces = 0
            override fun replaceAtomically(name: String, text: String) {
                replaces++
                // A second thread's fatal exception arriving while the first is being written.
                if (nested) { nested = false; NaviampLog.captureFatal(IllegalArgumentException(), pid = 1, epochMillis = 1) }
            }
        }
        NaviampLog.install(store, backgroundScope, NaviampReportContext(appVersion = "1", appBuild = "1"))
        NaviampLog.captureFatal(IllegalStateException(), pid = 1, epochMillis = 0)
        assertEquals(1, store.replaces)
    }

    @Test
    fun aLaterFatalExceptionReplacesAnEarlierOne() = kotlinx.coroutines.test.runTest {
        NaviampLog.resetForTest()
        val store = FakeNaviampLogFileStore()
        NaviampLog.install(store, backgroundScope, NaviampReportContext(appVersion = "1", appBuild = "1"))
        NaviampLog.captureFatal(IllegalStateException(), pid = 1, epochMillis = 0)
        NaviampLog.captureFatal(IllegalArgumentException(), pid = 1, epochMillis = 1)
        assertTrue(store.files.getValue(NaviampLogFiles.Crash).lineSequence().first().contains("IllegalArgumentException"))
    }

    @Test
    fun cleanExitRemovesACrashCapturedInThisProcessButKeepsItInTheLog() = kotlinx.coroutines.test.runTest {
        NaviampLog.resetForTest()
        val store = FakeNaviampLogFileStore()
        NaviampLog.install(store, backgroundScope, NaviampReportContext(appVersion = "1", appBuild = "1"))
        NaviampLog.captureFatal(IllegalStateException(), pid = 1, epochMillis = 0)
        NaviampLog.recordCleanExit()
        assertTrue(NaviampLogFiles.Crash !in store.files)
        assertTrue(NaviampLog.ringText().contains("app.uncaught"), NaviampLog.ringText())
        assertTrue(NaviampLog.ringText().contains("IllegalStateException"))
    }

    @Test
    fun cleanExitKeepsACrashFileFromAnEarlierProcess() = kotlinx.coroutines.test.runTest {
        NaviampLog.resetForTest()
        val store = FakeNaviampLogFileStore()
        store.files[NaviampLogFiles.Crash] = "NAVIAMP-CRASH id=old pid=1 at=2027-01-15T08:00:00Z type=x\n"
        NaviampLog.install(store, backgroundScope, NaviampReportContext(appVersion = "1", appBuild = "1"))
        NaviampLog.recordCleanExit()
        assertTrue(NaviampLogFiles.Crash in store.files)
    }

    @Test
    fun aThrowingCauseGetterStillProducesAReport() = kotlinx.coroutines.test.runTest {
        NaviampLog.resetForTest()
        val store = FakeNaviampLogFileStore()
        NaviampLog.install(store, backgroundScope, NaviampReportContext(appVersion = "1", appBuild = "1"))
        val hostile = object : IllegalStateException() {
            override val cause: Throwable get() = throw IllegalArgumentException("boom")
        }
        NaviampLog.captureFatal(hostile, pid = 1, epochMillis = 0)
        assertTrue(store.files.containsKey(NaviampLogFiles.Crash))
    }
}
