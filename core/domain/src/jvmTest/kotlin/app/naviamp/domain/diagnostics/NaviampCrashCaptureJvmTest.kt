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
