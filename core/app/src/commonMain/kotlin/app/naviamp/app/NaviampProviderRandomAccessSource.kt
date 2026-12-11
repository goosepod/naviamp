package app.naviamp.app

import app.naviamp.domain.StreamRequest
import app.naviamp.domain.playback.PlaybackRandomAccessSource
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.ProviderMediaByteResponse
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Fetches finite authenticated ranges and reads sequentially ahead of the decoder.
 *
 * Each range request costs a full round trip, and native decoders read only a little ahead, so a
 * just-in-time fetch leaves less than a second of audio buffered on a slow or high-latency link.
 * One background request at a time keeps up to [ReadAheadBytes] of upcoming bytes ready; a read
 * outside that window restarts read-ahead from the new position. At most [RetainedBytes] are kept
 * per active or prepared source.
 */
internal class NaviampProviderRandomAccessSource(
    private val provider: MediaProvider,
    private val request: StreamRequest,
    override val lengthBytes: Long,
    private val lifetime: Job,
    private val isCurrentProvider: (MediaProvider) -> Boolean,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
) : PlaybackRandomAccessSource {
    private val reads = Mutex()
    /** Guards [blocks], [readAhead], [nextReadAhead] and [readPosition]. */
    private val state = Mutex()
    private val blocks = linkedMapOf<Long, CompletableDeferred<ByteArray>>()
    private val readAheadScope = CoroutineScope(dispatcher + SupervisorJob(lifetime))
    private var readAhead: Job? = null
    private var nextReadAhead = 0L
    private var readPosition = 0L
    private val lastFailure = MutableStateFlow<Throwable?>(null)
    override val failure: Throwable? get() = lastFailure.value

    override suspend fun read(offset: Long, count: Int): ByteArray = try { reads.withLock {
        lifetime.ensureActive()
        check(isCurrentProvider(provider))
        require(offset in 0..lengthBytes && count in 0..1_048_576)
        val result = ByteArray(minOf(count.toLong(), lengthBytes - offset).toInt())
        var copied = 0
        while (copied < result.size) {
            val position = offset + copied
            val start = position / BLOCK_SIZE * BLOCK_SIZE
            val block = awaitWithinLifetime(blockFor(start))
            val within = (position - start).toInt()
            val length = minOf(block.size - within, result.size - copied)
            check(length > 0)
            block.copyInto(result, copied, within, within + length)
            copied += length
        }
        result
    } } catch (failure: Throwable) {
        if (failure !is CancellationException) lastFailure.value = failure
        throw failure
    }

    /** The pending or completed fetch of the block at [start], after moving the read-ahead window there. */
    private suspend fun blockFor(start: Long): CompletableDeferred<ByteArray> = state.withLock {
        readPosition = start
        var block = blocks[start]
        if (block != null && block.isCompleted && block.getCompletionExceptionOrNull() != null) {
            // A read-ahead failure is retried now that playback needs the block; a second failure is reported.
            blocks.remove(start)
            block = null
        }
        if (block == null) {
            // Outside the window: abandon unfinished read-ahead and continue from here.
            readAhead?.cancel()
            readAhead = null
            blocks.values.filterNot { it.isCompleted }.forEach { it.cancel() }
            blocks.entries.removeAll { !it.value.isCompleted }
            nextReadAhead = start
            block = CompletableDeferred<ByteArray>().also { blocks[start] = it }
        }
        blocks.entries.removeAll { (blockStart, fetched) ->
            fetched.isCompleted && (blockStart < start - RETAINED_BEHIND_BYTES || blockStart >= start + ReadAheadBytes)
        }
        if (readAhead?.isActive != true && nextReadAhead < minOf(lengthBytes, start + ReadAheadBytes)) {
            readAhead = readAheadScope.launch { readAhead() }
        }
        block
    }

    /** Waits for a read-ahead fetch, but never past the end of this source's playback lease. */
    private suspend fun awaitWithinLifetime(block: CompletableDeferred<ByteArray>): ByteArray {
        val job = currentCoroutineContext()[Job]!!
        val revoked = lifetime.invokeOnCompletion { job.cancel() }
        try { return block.await() } finally { revoked.dispose() }
    }

    /** Fetches the window's blocks in order, one request at a time, and stops at the window's end or a failure. */
    private suspend fun readAhead() {
        while (true) {
            val (start, block) = state.withLock {
                // A restart cancels this job under the same lock; checking here keeps a superseded
                // read-ahead from claiming the new window's blocks.
                currentCoroutineContext().ensureActive()
                if (nextReadAhead >= minOf(lengthBytes, readPosition + ReadAheadBytes)) return
                val start = nextReadAhead
                nextReadAhead += BLOCK_SIZE
                start to blocks.getOrPut(start) { CompletableDeferred() }
            }
            if (block.isCompleted) continue
            try {
                block.complete(fetch(start))
            } catch (cancelled: CancellationException) {
                block.cancel(cancelled)
                throw cancelled
            } catch (failure: Exception) {
                // Reported only if playback is waiting for this block; otherwise retried when it is needed.
                block.completeExceptionally(failure)
                return
            }
        }
    }

    private suspend fun fetch(start: Long): ByteArray {
        val end = start + minOf(BLOCK_SIZE, lengthBytes - start) - 1
        val bytes = ByteArray((end - start + 1).toInt())
        var received = 0
        var accepted = false
        val job = currentCoroutineContext()[Job]!!
        val revoked = lifetime.invokeOnCompletion { job.cancel() }
        try {
            val completed = provider.streamTrackBytes(request, "bytes=$start-$end", false,
                onResponse = { response ->
                    check(response.statusCode == 206 && response.contentRange == "bytes $start-$end/$lengthBytes")
                    check(response.contentLength == null || response.contentLength == bytes.size.toLong())
                    accepted = true
                },
                writeChunk = { data, count ->
                    lifetime.ensureActive()
                    check(isCurrentProvider(provider) && accepted && count in 0..data.size && count <= bytes.size - received)
                    data.copyInto(bytes, received, 0, count)
                    received += count
                },
            )
            check(completed && accepted && received == bytes.size)
            return bytes
        } finally { revoked.dispose() }
    }

    companion object {
        /** Large enough that the per-request round trip costs little of a slow link's throughput. */
        internal const val BlockBytes = 524_288L
        internal const val ReadAheadBytes = 8 * BlockBytes
        private const val RETAINED_BEHIND_BYTES = BlockBytes
        internal const val RetainedBytes = ReadAheadBytes + RETAINED_BEHIND_BYTES
        private const val BLOCK_SIZE = BlockBytes
        suspend fun open(provider: MediaProvider, request: StreamRequest, lifetime: Job,
            onProbe: (ProviderMediaByteResponse) -> Unit = {},
            dispatcher: CoroutineDispatcher = Dispatchers.Default,
            isCurrentProvider: (MediaProvider) -> Boolean): NaviampProviderRandomAccessSource? {
            var total: Long? = null
            val job = currentCoroutineContext()[Job]!!
            val revoked = lifetime.invokeOnCompletion { job.cancel() }
            try {
                val completed = provider.streamTrackBytes(request, "bytes=0-0", true, onResponse = { response ->
                    onProbe(response)
                    if (response.statusCode == 206 && (response.contentLength == null || response.contentLength == 1L) &&
                        response.contentRange?.startsWith("bytes 0-0/") == true) {
                        total = response.contentRange?.substringAfter('/')?.toLongOrNull()?.takeIf { it > 0 }
                    }
                }, writeChunk = { _, _ -> })
                return if (completed) total?.let { NaviampProviderRandomAccessSource(provider, request, it, lifetime, isCurrentProvider, dispatcher) } else null
            } finally { revoked.dispose() }
        }
    }
}
