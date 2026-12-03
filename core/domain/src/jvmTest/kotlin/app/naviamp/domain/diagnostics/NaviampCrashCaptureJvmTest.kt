package app.naviamp.domain.diagnostics

import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test

class NaviampCrashCaptureJvmTest {
    @AfterTest
    fun cleanUp() = NaviampLog.resetForTest()

    @Test
    fun captureNeverThrowsOnOutOfMemoryDuringRender() = runTest {
        NaviampLog.resetForTest()
        NaviampLog.install(FakeNaviampLogFileStore(), backgroundScope, NaviampReportContext(appVersion = "1", appBuild = "1"))
        val hostile = object : IllegalStateException() {
            override fun getStackTrace(): Array<StackTraceElement> = throw OutOfMemoryError("simulated")
            override val cause: Throwable get() = throw OutOfMemoryError("simulated")
        }
        NaviampLog.captureFatal(hostile, pid = 1, epochMillis = 0)
    }
}

class NaviampCrashFrameRedactionJvmTest {
    @kotlin.test.AfterTest
    fun cleanUp() = NaviampLog.resetForTest()

    @Test
    fun fatalStackFramesPassThroughTheRedactor() = runTest {
        NaviampLog.resetForTest()
        val store = FakeNaviampLogFileStore()
        NaviampLog.install(store, backgroundScope, NaviampReportContext(appVersion = "1", appBuild = "1"))
        val failure = IllegalStateException().apply {
            stackTrace = arrayOf(StackTraceElement("app.X", "run", "/home/jbmc/src/naviamp/X.kt", 12))
        }
        NaviampLog.captureFatal(failure, pid = 1, epochMillis = 0)
        val report = store.files.getValue(NaviampLogFiles.Crash)
        kotlin.test.assertFalse(report.contains("jbmc"), report)
        kotlin.test.assertTrue(report.contains("<home>"), report)
    }
}
