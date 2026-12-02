package app.naviamp.app.diagnostics

import app.naviamp.domain.diagnostics.NaviampLog
import app.naviamp.domain.diagnostics.NaviampLogFiles
import app.naviamp.domain.diagnostics.NaviampReportContext
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JvmNaviampDiagnosticsTest {
    private val directory: File = Files.createTempDirectory("naviamp-logs").toFile()
    private val previousHandler = Thread.getDefaultUncaughtExceptionHandler()

    @AfterTest
    fun cleanUp() {
        Thread.setDefaultUncaughtExceptionHandler(previousHandler)
        NaviampLog.resetForTest()
        directory.deleteRecursively()
    }

    @Test
    fun storeAppendsReadsTailRenamesAndDeletes() {
        val store = JvmNaviampLogFileStore(File(directory, "logs"))
        store.append("a.log", "one\n")
        store.append("a.log", "two\n")
        assertEquals("one\ntwo\n", store.read("a.log", 100))
        assertEquals("two\n", store.read("a.log", 4))
        assertEquals(8, store.size("a.log"))
        store.rename("a.log", "b.log")
        assertNull(store.read("a.log", 100))
        assertEquals("one\ntwo\n", store.read("b.log", 100))
        store.delete("b.log")
        assertEquals(0, store.size("b.log"))
    }

    @Test
    fun replaceAtomicallyLeavesNoTempFileAndReplacesContent() {
        val store = JvmNaviampLogFileStore(directory)
        store.replaceAtomically("crash.txt", "old")
        store.replaceAtomically("crash.txt", "new")
        assertEquals("new", store.read("crash.txt", 100))
        assertFalse(directory.listFiles().orEmpty().any { it.name.endsWith(".tmp") })
    }

    @Test
    fun namesCannotEscapeTheDirectory() {
        val store = JvmNaviampLogFileStore(File(directory, "logs"))
        runCatching { store.append("../escape.txt", "x") }
        assertFalse(File(directory, "escape.txt").exists())
    }

    @Test
    fun fatalHookCapturesThenHandsTheCrashToThePreviousHandler() = runTest {
        val store = JvmNaviampLogFileStore(directory)
        NaviampLog.install(store, backgroundScope, NaviampReportContext(appVersion = "1", appBuild = "1"))
        val handled = mutableListOf<Throwable>()
        Thread.setDefaultUncaughtExceptionHandler { _, failure -> handled += failure }
        installNaviampJvmFatalHook { 4242 }
        val failure = IllegalStateException("u=secret")
        Thread { throw failure }.apply { start(); join() }
        assertEquals(listOf<Throwable>(failure), handled)
        val report = store.read(NaviampLogFiles.Crash, 300_000).orEmpty()
        assertTrue(report.contains("pid=4242"), report)
        assertFalse(report.contains("secret"))
    }

    @Test
    fun previousHandlerRunsEvenWhenCaptureFails() {
        val failingStore = object : app.naviamp.domain.diagnostics.NaviampLogFileStore {
            override fun append(name: String, text: String) = error("disk")
            override fun read(name: String, maxBytes: Int): String? = error("disk")
            override fun size(name: String): Long = error("disk")
            override fun rename(from: String, to: String) = error("disk")
            override fun replaceAtomically(name: String, text: String) = error("disk")
            override fun delete(name: String) = error("disk")
        }
        NaviampLog.install(failingStore, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined), NaviampReportContext("1", "1"))
        val handled = mutableListOf<Throwable>()
        Thread.setDefaultUncaughtExceptionHandler { _, failure -> handled += failure }
        installNaviampJvmFatalHook { error("no pid") }
        Thread { throw IllegalStateException() }.apply { start(); join() }
        assertEquals(1, handled.size)
    }

    @Test
    fun installingTwiceDoesNotChainTheHookToItself() {
        val handled = mutableListOf<Throwable>()
        Thread.setDefaultUncaughtExceptionHandler { _, failure -> handled += failure }
        installNaviampJvmFatalHook { 1 }
        installNaviampJvmFatalHook { 1 }
        Thread { throw IllegalStateException() }.apply { start(); join() }
        assertEquals(1, handled.size)
    }
}
