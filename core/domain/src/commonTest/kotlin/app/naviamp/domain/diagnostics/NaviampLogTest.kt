package app.naviamp.domain.diagnostics

import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NaviampLogTest {
    @BeforeTest
    fun reset() = NaviampLog.resetForTest()

    @AfterTest
    fun cleanUp() = NaviampLog.resetForTest()

    @Test
    fun debugAndInfoDroppedUnlessEnabled_warnAndErrorAlwaysKept() {
        NaviampLog.debug("d.off")
        NaviampLog.info("i.off")
        NaviampLog.warn("w.off")
        NaviampLog.error("e.off")
        NaviampLog.debugEnabled = true
        NaviampLog.debug("d.on")
        NaviampLog.info("i.on")
        val ring = NaviampLog.ringText()
        assertFalse(ring.contains("d.off"))
        assertFalse(ring.contains("i.off"))
        listOf("w.off", "e.off", "d.on", "i.on").forEach { assertTrue(ring.contains(" $it"), ring) }
    }

    @Test
    fun eventsBeforeInstallAreWrittenOnceInstalled() = runTest {
        NaviampLog.error("early.event")
        val store = FakeNaviampLogFileStore()
        NaviampLog.install(store, backgroundScope, NaviampReportContext(appVersion = "1", appBuild = "1"))
        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(store.files[NaviampLogFiles.Current].orEmpty().contains("early.event"))
    }

    @Test
    fun knownValuesRegisteredOnTheSharedRedactorAreRemovedFromMusicText() {
        NaviampLog.redactor.registerKnownValues(listOf("ursasmar"))
        NaviampLog.error("x", "t" to NaviampLogField.MusicText("Ursasmar's mix"))
        assertFalse(NaviampLog.ringText().contains("rsasmar"), NaviampLog.ringText())
    }

    @Test
    fun loggingNeverThrowsEvenForBrokenThrowables() {
        val broken = object : Throwable() {
            override val cause: Throwable get() = throw IllegalStateException("boom")
        }
        NaviampLog.error("broken", throwable = broken)
        assertTrue(NaviampLog.ringText().contains("broken") || NaviampLog.ringText().isEmpty())
    }
}
