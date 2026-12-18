package app.naviamp.app

import app.naviamp.domain.cache.AudioRangeFile
import app.naviamp.domain.cache.AudioRangeReader
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Collects the blocks playback fetches for one track into a file, so the stream that plays the
 * track is also its cached copy and nothing is downloaded twice (#830).
 *
 * Blocks arrive in the order playback asks for them, which is not file order: decoders read the end
 * for tags first, and a seek jumps ahead. [completed] finishes once every block is in place. The
 * first blocks can arrive before the file is [attach]ed; a bounded number wait in memory for it.
 * After [abandon], offered blocks are dropped.
 *
 * The temporary file is open only during [collect]; once the store has committed the copy, [saved]
 * supplies the reader later reads use.
 */
class NaviampPlaybackStreamCapture(val lengthBytes: Long, private val blockBytes: Long = NaviampProviderRandomAccessSource.BlockBytes) :
    NaviampPlaybackStreamCollector {
    private val lock = Mutex()
    private val present = BooleanArray(((lengthBytes + blockBytes - 1) / blockBytes).toInt())
    private var missing = present.size
    private var file: AudioRangeFile? = null
    private var source: AudioRangeReader? = null
    private val early = LinkedHashMap<Long, ByteArray>()
    private val done = CompletableDeferred<Unit>()

    /** Completes when every block is in the file; fails with cancellation when abandoned first. */
    val completed: kotlinx.coroutines.Deferred<Unit> get() = done

    suspend fun attach(target: AudioRangeFile) {
        val waiting = lock.withLock {
            if (done.isCompleted) return
            file = target
            source = target
            early.toList().also { early.clear() }
        }
        waiting.forEach { (start, bytes) -> offer(start, bytes) }
    }

    override suspend fun collect(file: AudioRangeFile): Long {
        try {
            attach(file)
            done.await()
            return lengthBytes
        } finally {
            // The store closes the file when this returns: wait out any read or write using it.
            withContext(NonCancellable) { lock.withLock { this@NaviampPlaybackStreamCapture.file = null; source = null } }
        }
    }

    override suspend fun saved(reader: AudioRangeReader) = lock.withLock { source = reader }

    /** Stops collecting. A capture that already has every block stays complete. */
    override fun abandon() {
        done.completeExceptionally(CancellationException("Playback stream capture abandoned"))
    }

    /** Whether the block starting at [start] is already in the file. */
    fun has(start: Long): Boolean = source != null && !abandoned && present[index(start)]

    /** Saves the whole block that starts at [start]. */
    suspend fun offer(start: Long, bytes: ByteArray) = lock.withLock {
        val index = index(start)
        if (abandoned || present[index] || bytes.size.toLong() != blockLength(start)) return@withLock
        val target = file
        if (target == null) {
            if (source == null && early.size < EarlyBlocks) early[start] = bytes
            return@withLock
        }
        try {
            target.write(start, bytes, bytes.size)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // A full or failing disk ends the capture; playback keeps streaming.
            done.completeExceptionally(failure)
            return@withLock
        }
        present[index] = true
        if (--missing == 0) done.complete(Unit)
    }

    /** The saved block that starts at [start], or null when it has not arrived or cannot be read. */
    suspend fun read(start: Long): ByteArray? = lock.withLock {
        val target = source ?: return@withLock null
        if (abandoned || !present[index(start)]) return@withLock null
        try {
            target.read(start, blockLength(start).toInt()).takeIf { it.size.toLong() == blockLength(start) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    /** The first block still missing at or after [start], then from the beginning; null when none is. */
    fun firstMissing(start: Long): Long? {
        if (file == null || done.isCompleted) return null
        val from = index(start.coerceIn(0, lengthBytes - 1))
        for (step in present.indices) {
            val index = (from + step) % present.size
            if (!present[index]) return index * blockBytes
        }
        return null
    }

    private companion object {
        /** Playback's first window, fetched while the store is still opening the file. */
        const val EarlyBlocks = 40
    }

    private val abandoned get() = done.isCompleted && done.getCompletionExceptionOrNull() != null
    private fun index(start: Long) = (start / blockBytes).toInt()
    private fun blockLength(start: Long) = minOf(blockBytes, lengthBytes - start)
}
