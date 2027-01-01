package app.naviamp.storage

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Work is started from inside work that is still running. [InlineDispatcher] runs whatever it receives at once, so
 * only the executor's own limits can hold the new work back, and no test depends on timing.
 */
class NaviampStorageExecutorTest {
    private val executor = NaviampStorageExecutor(InlineDispatcher, readers = 3)
    private var running = 0
    private var highest = 0
    private var finished = 0

    @Test
    fun writesNeverOverlap() = runBlocking {
        fun startWrite(startedInside: () -> Unit = {}) = startNow {
            executor.write { counted(startedInside) }
        }
        startWrite { repeat(49) { startWrite() } }.join()
        joinChildren()

        assertEquals(50, finished)
        assertEquals(1, highest)
    }

    @Test
    fun readsRunTogetherUpToTheirLimit() = runBlocking {
        fun startRead(remaining: Int): Job = startNow {
            executor.read { counted { if (remaining > 1) startRead(remaining - 1) } }
        }
        startRead(10)
        joinChildren()

        assertEquals(10, finished)
        assertEquals(3, highest)
    }

    @Test
    fun fileWorkRunsTogetherUpToItsLimit() = runBlocking {
        fun startFileWork(remaining: Int): Job = startNow {
            executor.files { counted { if (remaining > 1) startFileWork(remaining - 1) } }
        }
        startFileWork(10)
        joinChildren()

        assertEquals(10, finished)
        assertEquals(6, highest)
    }

    @Test
    fun waitingTransfersLeaveRoomForOtherFileWork() = runBlocking {
        val network = CompletableDeferred<Unit>()
        repeat(20) { startNow { executor.files { network.await() } } }

        var read = false
        startNow { executor.files { read = true } }

        assertTrue(read)
        network.complete(Unit)
        joinChildren()
    }

    @Test
    fun readsRunBesideAWrite() = runBlocking {
        val readDuringWrite = executor.write {
            var read = false
            startNow { executor.read { read = true } }
            read
        }

        assertTrue(readDuringWrite)
    }

    @Test
    fun cancellationPropagates() = runBlocking {
        var waitingRan = false
        lateinit var waiting: Job
        executor.write {
            waiting = startNow { executor.write { waitingRan = true } }
            waiting.cancel()
        }
        waiting.join()
        assertFalse(waitingRan, "A write cancelled while it waited must not run")

        var blockFinished = false
        var callerContinued = false
        startNow {
            executor.write {
                cancel()
                blockFinished = true
            }
            callerContinued = true
        }.join()
        assertTrue(blockFinished, "A write that has begun must finish")
        assertFalse(callerContinued, "The caller must see the cancellation")
    }

    private fun counted(inside: () -> Unit) {
        running++
        highest = maxOf(highest, running)
        inside()
        running--
        finished++
    }
}

private fun CoroutineScope.startNow(block: suspend CoroutineScope.() -> Unit): Job =
    launch(start = CoroutineStart.UNDISPATCHED, block = block)

private suspend fun CoroutineScope.joinChildren() = coroutineContext[Job]!!.children.forEach { it.join() }

/** Runs work on the thread that hands it over, so a test needs no waiting. */
internal object InlineDispatcher : CoroutineDispatcher() {
    override fun dispatch(context: CoroutineContext, block: Runnable) = block.run()
}
