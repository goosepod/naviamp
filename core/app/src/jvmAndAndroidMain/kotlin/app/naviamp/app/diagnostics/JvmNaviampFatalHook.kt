package app.naviamp.app.diagnostics

import app.naviamp.domain.diagnostics.NaviampLog

/**
 * Installs the JVM default uncaught-exception handler: it records the crash best effort and then
 * always hands it to the handler that was installed before (or the JVM's default printing), so the
 * OS and crash reporting still see it.
 */
fun installNaviampJvmFatalHook(pid: () -> Int) {
    val current = Thread.getDefaultUncaughtExceptionHandler()
    if (current is NaviampJvmFatalHandler) return
    Thread.setDefaultUncaughtExceptionHandler(NaviampJvmFatalHandler(current, pid))
}

private class NaviampJvmFatalHandler(
    private val previous: Thread.UncaughtExceptionHandler?,
    private val pid: () -> Int,
) : Thread.UncaughtExceptionHandler {
    override fun uncaughtException(thread: Thread, failure: Throwable) {
        try {
            NaviampLog.captureFatal(failure, runCatching(pid).getOrDefault(-1), System.currentTimeMillis())
        } catch (_: Throwable) {
            // Never let capture prevent the hand-off below.
        }
        if (previous != null) {
            previous.uncaughtException(thread, failure)
        } else {
            System.err.print("Exception in thread \"${thread.name}\" ")
            failure.printStackTrace(System.err)
        }
    }
}
