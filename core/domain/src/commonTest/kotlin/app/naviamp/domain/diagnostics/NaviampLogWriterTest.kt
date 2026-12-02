package app.naviamp.domain.diagnostics

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NaviampLogWriterTest {
    private fun line(tag: String, bytes: Int) = tag + "x".repeat(bytes - tag.length - 1)

    @Test
    fun rotatesBeforeExceedingFileBudget() = runTest {
        val store = FakeNaviampLogFileStore()
        val buffer = NaviampLogBuffer()
        val writer = NaviampLogWriter(store, buffer, backgroundScope, fileBytes = 1_000, batchDelayMs = 0)
        repeat(25) {
            buffer.add(line("L$it-", 100), NaviampLogLevel.Error)
            writer.flushNow()
        }
        assertTrue(store.size(NaviampLogFiles.Current) <= 1_000)
        assertTrue(store.size(NaviampLogFiles.Previous) <= 1_000)
        assertTrue((store.maxSizes[NaviampLogFiles.Current] ?: 0) <= 1_000, "max ${store.maxSizes}")
        val all = (store.files[NaviampLogFiles.Previous] ?: "") + (store.files[NaviampLogFiles.Current] ?: "")
        assertFalse(all.contains("L0-"))
        assertTrue(all.contains("L24-"))
    }

    @Test
    fun requestFlushBatchesWrites() = runTest {
        val store = FakeNaviampLogFileStore()
        val buffer = NaviampLogBuffer()
        val writer = NaviampLogWriter(store, buffer, backgroundScope, batchDelayMs = 500)
        buffer.add("a", NaviampLogLevel.Error)
        writer.requestFlush()
        buffer.add("b", NaviampLogLevel.Error)
        writer.requestFlush()
        advanceTimeBy(501)
        runCurrent()
        assertEquals("a\nb\n", store.files[NaviampLogFiles.Current])
        assertEquals(1, store.calls.count { it == "append:${NaviampLogFiles.Current}" })
    }

    @Test
    fun lineAddedWhileAFlushIsInFlightIsStillWritten() = runTest(StandardTestDispatcher()) {
        val store = FakeNaviampLogFileStore()
        val buffer = NaviampLogBuffer()
        val writer = NaviampLogWriter(store, buffer, backgroundScope, batchDelayMs = 100)
        val gate = CompletableDeferred<Unit>()
        writer.beforeAppendForTest = { gate.await() }
        buffer.add("first", NaviampLogLevel.Error)
        writer.requestFlush()
        advanceTimeBy(101)
        runCurrent()
        // The first flush is paused after draining; a new line arrives and asks for a flush.
        buffer.add("second", NaviampLogLevel.Error)
        writer.requestFlush()
        writer.beforeAppendForTest = null
        gate.complete(Unit)
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals("first\nsecond\n", store.files[NaviampLogFiles.Current])
    }

    @Test
    fun clearWaitsForInFlightWriteAndRemovesIt() = runTest(StandardTestDispatcher()) {
        val store = FakeNaviampLogFileStore()
        val buffer = NaviampLogBuffer()
        val writer = NaviampLogWriter(store, buffer, backgroundScope, batchDelayMs = 0)
        val gate = CompletableDeferred<Unit>()
        var paused = false
        writer.beforeAppendForTest = { paused = true; gate.await() }
        buffer.add("old secret line", NaviampLogLevel.Error)
        val flush = launch { writer.flushNow() }
        runCurrent()
        assertTrue(paused)
        val clear = async { writer.clear() }
        runCurrent()
        assertFalse(clear.isCompleted)
        writer.beforeAppendForTest = null
        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(clear.isCompleted)
        assertTrue(flush.isCompleted)
        assertNull(store.files[NaviampLogFiles.Current])
        assertNull(store.files[NaviampLogFiles.Previous])
        assertEquals("", buffer.ringText())
        assertFalse(writer.readLogTail(10_000).contains("old secret line"))
    }

    @Test
    fun staleGenerationBatchIsDiscarded() = runTest(StandardTestDispatcher()) {
        val store = FakeNaviampLogFileStore()
        val buffer = NaviampLogBuffer()
        val writer = NaviampLogWriter(store, buffer, backgroundScope, batchDelayMs = 0)
        val gate = CompletableDeferred<Unit>()
        writer.beforeAppendForTest = { buffer.clear(); gate.await() }
        buffer.add("stale", NaviampLogLevel.Error)
        launch { writer.flushNow() }
        runCurrent()
        gate.complete(Unit)
        advanceUntilIdle()
        assertNull(store.files[NaviampLogFiles.Current])
    }

    @Test
    fun clearDeletesEveryLogFile() = runTest {
        val store = FakeNaviampLogFileStore()
        listOf(NaviampLogFiles.Current, NaviampLogFiles.Previous, NaviampLogFiles.Crash, "last-crash.txt.tmp", NaviampLogFiles.Incident, "incident.json.tmp")
            .forEach { store.files[it] = "x" }
        NaviampLogWriter(store, NaviampLogBuffer(), backgroundScope).clear()
        assertTrue(store.files.isEmpty(), store.files.keys.toString())
    }

    @Test
    fun storeFailuresAreSwallowed() = runTest {
        val store = FakeNaviampLogFileStore().apply { failAppend = true }
        val buffer = NaviampLogBuffer()
        val writer = NaviampLogWriter(store, buffer, backgroundScope, batchDelayMs = 0)
        buffer.add("a", NaviampLogLevel.Error)
        writer.flushNow()
        store.failAll = true
        writer.clear()
        assertEquals("", writer.readLogTail(100))
    }

    @Test
    fun readLogTailReturnsNewestBytesAcrossBothFiles() = runTest {
        val store = FakeNaviampLogFileStore()
        store.files[NaviampLogFiles.Previous] = "old1\nold2\n"
        store.files[NaviampLogFiles.Current] = "new1\nnew2\n"
        val writer = NaviampLogWriter(store, NaviampLogBuffer(), backgroundScope)
        assertEquals("old1\nold2\nnew1\nnew2\n", writer.readLogTail(10_000))
        assertEquals("new2\n", writer.readLogTail(5))
    }
}
