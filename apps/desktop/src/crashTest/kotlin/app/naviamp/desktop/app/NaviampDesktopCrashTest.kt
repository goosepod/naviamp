package app.naviamp.desktop.app

/**
 * Crash-acceptance builds only (`-Pnaviamp.crashTestHook=true`): eight seconds after launch, a
 * background thread throws an uncaught exception that the app survives. The test then either quits
 * normally (no unexpected-close notice expected) or kills the process (notice expected).
 */
object NaviampDesktopCrashTest {
    @JvmStatic
    fun arm() {
        if (System.getProperty("naviamp.crashTest") != "throw") return
        Thread({
            Thread.sleep(8_000)
            throw IllegalStateException("Desktop crash test")
        }, "naviamp-crash-test").apply { isDaemon = true }.start()
    }
}
