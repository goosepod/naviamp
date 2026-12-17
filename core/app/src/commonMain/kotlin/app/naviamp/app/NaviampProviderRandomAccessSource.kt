package app.naviamp.app

import app.naviamp.domain.StreamRequest
import app.naviamp.domain.playback.PlaybackRandomAccessSource
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.ProviderMediaByteResponse
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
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
 * One background request at a time keeps the [ReadAheadBytes] after the decoder's position filled,
 * earliest missing block first. A block playback is waiting for is fetched on its own, so starting
 * and seeking wait for one [BlockBytes] range; read-ahead combines up to [MaxRequestBytes] per
 * request and publishes each block as its bytes arrive. The most recently read blocks stay buffered,
 * because decoders read a file's end for tags when opening it and then continue from the start.
 * At most [RetainedBytes] are kept per active or prepared source.
 */
internal class NaviampProviderRandomAccessSource(
    private val provider: MediaProvider,
    private val request: StreamRequest,
    override val lengthBytes: Long,
    private val lifetime: Job,
    private val isCurrentProvider: (MediaProvider) -> Boolean,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    /** Saves every fetched block, and is read instead of the network for blocks it already holds. */
    private val capture: NaviampPlaybackStreamCapture? = null,
) : PlaybackRandomAccessSource {
    private class Requested(val block: CompletableDeferred<ByteArray>, val fresh: Boolean)

    private val reads = Mutex()
    /** Guards [blocks], [fetching], [filling], [recentlyRead], [readAhead] and [readPosition]. */
    private val state = Mutex()
    private val blocks = linkedMapOf<Long, CompletableDeferred<ByteArray>>()
    /** Block starts covered by read-ahead's request in flight. */
    private val fetching = mutableSetOf<Long>()
    /**
     * Blocks the request in flight fetches only for the saved copy. They are not kept in memory,
     * but playback that reaches one waits for that request instead of fetching the block again.
     */
    private val filling = mutableMapOf<Long, CompletableDeferred<ByteArray>>()
    /** Starts of the last distinct blocks playback read, kept outside the window. */
    private val recentlyRead = ArrayDeque<Long>()
    private val readAheadScope = CoroutineScope(dispatcher + SupervisorJob(lifetime))
    private var readAhead: Job? = null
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
            val requested = blockFor(start)
            val block = try {
                awaitWithinLifetime(requested.block)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // A read-ahead request started before playback needed the block; playback gets one
                // attempt of its own, as when the block is fetched on demand.
                if (requested.fresh) throw failure
                awaitWithinLifetime(blockFor(start).block)
            }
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

    /** The block at [start], after moving the read-ahead window there; fresh when requested on demand. */
    private suspend fun blockFor(start: Long): Requested = state.withLock {
        readPosition = start
        var block = blocks[start]
        if (block != null && block.isCompleted && block.getCompletionExceptionOrNull() != null) {
            // A failed block is fetched again now that playback needs it.
            blocks.remove(start)
            block = null
        }
        if (block == null) {
            // Already saved by the capture: read it back instead of fetching it again.
            capture?.read(start)?.let { saved -> block = CompletableDeferred(saved).also { blocks[start] = it } }
        }
        if (block == null) {
            // Being fetched for the saved copy: wait for that request rather than downloading twice.
            filling[start]?.let { arriving -> block = arriving.also { blocks[start] = it } }
        }
        val fresh = block == null
        if (block == null) {
            // Not buffered: abandon unfinished read-ahead and request this block first.
            readAhead?.cancel()
            readAhead = null
            fetching.clear()
            filling.clear()
            blocks.values.filterNot { it.isCompleted }.forEach { it.cancel() }
            blocks.entries.removeAll { !it.value.isCompleted }
            block = CompletableDeferred<ByteArray>().also { blocks[start] = it }
        }
        if (recentlyRead.lastOrNull() != start) {
            recentlyRead.remove(start)
            recentlyRead.addLast(start)
            while (recentlyRead.size > RECENT_BLOCKS) recentlyRead.removeFirst()
        }
        blocks.entries.removeAll { (blockStart, fetched) ->
            fetched.isCompleted && blockStart !in recentlyRead &&
                (blockStart < start - RETAINED_BEHIND_BYTES || blockStart >= start + ReadAheadBytes)
        }
        if (readAhead?.isActive != true) readAhead = readAheadScope.launch { readAhead() }
        Requested(block, fresh)
    }

    /** Waits for a block, but never past the end of this source's playback lease. */
    private suspend fun awaitWithinLifetime(block: CompletableDeferred<ByteArray>): ByteArray {
        val job = currentCoroutineContext()[Job]!!
        val revoked = lifetime.invokeOnCompletion { job.cancel() }
        try { return block.await() } finally { revoked.dispose() }
    }

    /**
     * Fills the window one request at a time, earliest missing block first, and stops when the
     * window is full or a request fails. A failed block is retried when playback reaches it, and
     * any successful request makes the remaining failed blocks eligible for read-ahead again.
     */
    private suspend fun readAhead() {
        while (true) {
            val run: List<Pair<Long, CompletableDeferred<ByteArray>?>> = state.withLock {
                // A restart cancels this job under the same lock; checking here keeps a superseded
                // read-ahead from claiming the new window's blocks.
                currentCoroutineContext().ensureActive()
                fetching.clear()
                val windowEnd = minOf(lengthBytes, readPosition + ReadAheadBytes)
                var first = readPosition
                while (first < windowEnd) {
                    val waiting = blocks[first]
                    // A block playback already waits for may reach the saved copy through a request
                    // that was superseded: hand it over, or the waiter would never be answered.
                    if (waiting != null && !waiting.isCompleted && capture?.has(first) == true) {
                        capture.read(first)?.let(waiting::complete)
                    }
                    val satisfied = if (waiting != null) waiting.isCompleted else capture?.has(first) == true
                    if (!satisfied) break
                    first += BLOCK_SIZE
                }
                if (first >= windowEnd) {
                    // Playback has its window: spend the idle connection on the blocks the saved
                    // copy still lacks, so the file completes without a second download (#830).
                    val missing = capture?.firstMissing(readPosition) ?: return
                    val starts = mutableListOf(missing)
                    while (starts.size < REQUEST_BLOCKS) {
                        val next = starts.last() + BLOCK_SIZE
                        if (next >= lengthBytes || blocks[next] != null || capture.has(next)) break
                        starts += next
                    }
                    return@withLock starts.map { start -> start to CompletableDeferred<ByteArray>().also { filling[start] = it } }
                }
                // A block playback is already waiting for is fetched alone, so it arrives soonest.
                val demanded = blocks[first] != null
                val starts = mutableListOf(first)
                while (!demanded && starts.size < REQUEST_BLOCKS) {
                    val next = starts.last() + BLOCK_SIZE
                    if (next >= windowEnd || blocks[next] != null || capture?.has(next) == true) break
                    starts += next
                }
                fetching += starts
                starts.map { start -> start to blocks.getOrPut(start) { CompletableDeferred() } }
            }
            val first = run.first().first
            val size = minOf(run.size * BLOCK_SIZE, lengthBytes - first)
            var published = 0
            try {
                fetch(first, size) { bytes, received ->
                    // Each block is usable as soon as its own bytes have arrived.
                    while (published < run.size && received >= minOf((published + 1) * BLOCK_SIZE, size)) {
                        val from = published * BLOCK_SIZE.toInt()
                        val block = bytes.copyOfRange(from, minOf(from + BLOCK_SIZE.toInt(), size.toInt()))
                        // A block fetched only for the saved copy is not kept in memory unless playback
                        // reached it while it was arriving.
                        run[published].second?.complete(block)
                        capture?.offer(run[published].first, block)
                        published++
                    }
                }
                state.withLock {
                    blocks.entries.removeAll { it.value.isCompleted && it.value.getCompletionExceptionOrNull() != null }
                }
            } catch (cancelled: CancellationException) {
                run.drop(published).forEach { (_, block) -> block?.cancel(cancelled) }
                throw cancelled
            } catch (failure: Exception) {
                run.drop(published).forEach { (_, block) -> block?.completeExceptionally(failure) }
                return
            } finally {
                // Only this request's entries: a newer request may already have claimed others.
                withContext(NonCancellable) {
                    state.withLock { run.forEach { (start, block) -> if (filling[start] === block) filling.remove(start) } }
                }
            }
        }
    }

    /** Fetches one range, reporting the buffer and the bytes received so far after each chunk. */
    private suspend fun fetch(start: Long, size: Long, onReceived: suspend (ByteArray, Int) -> Unit = { _, _ -> }): ByteArray {
        val end = start + size - 1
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
                    onReceived(bytes, received)
                },
            )
            check(completed && accepted && received == bytes.size)
            return bytes
        } finally { revoked.dispose() }
    }

    companion object {
        internal const val BlockBytes = 131_072L
        private const val REQUEST_BLOCKS = 4
        /** Large enough that the per-request round trip costs little of a slow link's throughput. */
        internal const val MaxRequestBytes = REQUEST_BLOCKS * BlockBytes
        internal const val ReadAheadBytes = 32 * BlockBytes
        private const val RETAINED_BEHIND_BYTES = MaxRequestBytes
        private const val RECENT_BLOCKS = 2
        internal const val RetainedBytes = ReadAheadBytes + RETAINED_BEHIND_BYTES + RECENT_BLOCKS * BlockBytes
        private const val BLOCK_SIZE = BlockBytes
        suspend fun open(provider: MediaProvider, request: StreamRequest, lifetime: Job,
            onProbe: (ProviderMediaByteResponse) -> Unit = {},
            dispatcher: CoroutineDispatcher = Dispatchers.Default,
            capture: (lengthBytes: Long) -> NaviampPlaybackStreamCapture? = { null },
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
                return if (completed) total?.let { NaviampProviderRandomAccessSource(provider, request, it, lifetime, isCurrentProvider, dispatcher, capture(it)) } else null
            } finally { revoked.dispose() }
        }
    }
}
