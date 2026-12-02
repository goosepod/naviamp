package app.naviamp.domain.diagnostics

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile

/**
 * Moves pending lines from [buffer] into two rotating files. One mutex owns appends, rotation and
 * deletion, so [clear] completes only after any in-flight write has finished and been removed.
 */
class NaviampLogWriter(
    private val store: NaviampLogFileStore,
    private val buffer: NaviampLogBuffer,
    private val scope: CoroutineScope,
    private val fileBytes: Long = 524_288,
    private val batchDelayMs: Long = 500,
) {
    private val mutex = Mutex()

    // A conflated signal and one long-lived loop: a request made while a flush is running is never lost.
    private val flushRequests = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    private var loop: Job? = null

    /** Test seam: runs after a batch's generation check and before its append. */
    internal var beforeAppendForTest: (suspend () -> Unit)? = null

    fun requestFlush() {
        flushRequests.trySend(Unit)
        if (loop == null) {
            loop = scope.launch {
                for (request in flushRequests) {
                    if (batchDelayMs > 0) delay(batchDelayMs)
                    flushNow()
                }
            }
        }
    }

    suspend fun flushNow() {
        mutex.withLock {
            val generation = buffer.generation
            val lines = buffer.drainPending()
            if (lines.isEmpty()) return
            beforeAppendForTest?.invoke()
            if (buffer.generation != generation) return
            val text = lines.joinToString(separator = "\n", postfix = "\n")
            runCatching {
                val size = text.encodeToByteArray().size
                if (store.size(NaviampLogFiles.Current) + size > fileBytes) {
                    store.delete(NaviampLogFiles.Previous)
                    store.rename(NaviampLogFiles.Current, NaviampLogFiles.Previous)
                }
                store.append(NaviampLogFiles.Current, truncateUtf8(text, fileBytes.toInt()))
            }
        }
    }

    /** Deletes every log file and in-memory entry; returns after any in-flight write is gone. */
    suspend fun clear() {
        mutex.withLock {
            buffer.clear()
            NaviampLogFiles.All.forEach { name -> runCatching { store.delete(name) } }
        }
    }

    /** The newest [maxBytes] of the rotated log, starting at a line boundary. */
    fun readLogTail(maxBytes: Int): String {
        // Read one extra byte: it tells whether the cut fell on a line boundary.
        val want = maxBytes + 1
        val current = runCatching { store.read(NaviampLogFiles.Current, want) }.getOrNull().orEmpty()
        val remaining = want - current.encodeToByteArray().size
        val previous = if (remaining > 0) {
            runCatching { store.read(NaviampLogFiles.Previous, remaining) }.getOrNull().orEmpty()
        } else {
            ""
        }
        val combined = previous + current
        if (combined.encodeToByteArray().size <= maxBytes) return combined
        return if (combined.startsWith('\n')) combined.substring(1) else combined.substringAfter('\n', "")
    }
}
