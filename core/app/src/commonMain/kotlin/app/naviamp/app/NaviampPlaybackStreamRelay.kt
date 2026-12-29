package app.naviamp.app

import app.naviamp.domain.StreamRequest
import app.naviamp.domain.StreamQuality
import app.naviamp.domain.TrackId
import app.naviamp.domain.playback.PlaybackRandomAccessSource
import app.naviamp.domain.playback.PlaybackStreamInterruption
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.ProviderMediaByteResponse
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.ServerSocket
import io.ktor.network.sockets.Socket
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.network.sockets.port
import io.ktor.utils.io.readUTF8Line
import io.ktor.utils.io.writeFully
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Local playback transport. The provider owns upstream authentication; this owner forwards bytes
 * with backpressure. It keeps no track itself: a caller may supply a collector that saves the
 * stream as it plays. Only current/prepared streams have leases.
 * Ktor's common socket API supplies the same loopback-only boundary on every host.
 */
class NaviampPlaybackStreamRelay(
    scope: CoroutineScope,
    private val isCurrentProvider: (MediaProvider) -> Boolean,
) {
    /** [Adopted] is a prepared stream that the engine plays on as the current one: see [adoptPrepared]. */
    enum class Slot { Current, PreparedNext, Adopted }

    private data class Delivery(val request: Job, val cutOff: Boolean = false)

    private class Lease(
        val provider: MediaProvider,
        val request: StreamRequest,
        val token: String,
        val job: Job,
        val captureFor: (lengthBytes: Long) -> NaviampPlaybackStreamCapture?,
        val spoolFor: () -> NaviampPlaybackStreamSpool?,
    ) : PlaybackStreamInterruption {
        /** The newest request for the stream's bytes: a player that reconnects starts over. */
        private val delivery = MutableStateFlow<Delivery?>(null)
        override val isInterrupted: Boolean get() = delivery.value?.cutOff == true
        fun deliveryStarted(request: Job) { delivery.value = Delivery(request) }
        fun deliveryCutOff(request: Job) {
            // Revoking the lease or closing the player's connection also ends a request early.
            if (job.isActive && request.isActive) delivery.update { if (it?.request === request) it.copy(cutOff = true) else it }
        }
        var capture: NaviampPlaybackStreamCapture? = null
        var spoolAsked = false
        var spool: NaviampPlaybackStreamSpool? = null
        /** The upstream response behind [spool]; null when the request failed before one arrived. */
        val spoolResponse = CompletableDeferred<ProviderMediaByteResponse?>()
        val preparation = Mutex()
        var source: PlaybackRandomAccessSource? = null
        var prepared = false
        var probe: ProviderMediaByteResponse? = null

        /**
         * Whether [other] can read this lease. Another playback of the same stream may, except of a
         * transcode that is only forwarded: each playback then has its own transcode on the server.
         */
        fun serves(other: StreamRequest): Boolean = request == other ||
            (request.copy(playbackId = other.playbackId) == other && (other.requestsOriginalFile || spool != null))
    }
    private data class State(val epoch: Long = 0, val preparedEpoch: Long = 0, val slots: Map<Slot, Lease> = emptyMap())
    private val state = MutableStateFlow(State())
    private val lifetime = SupervisorJob(scope.coroutineContext[Job])
    private val workers = CoroutineScope(scope.coroutineContext + lifetime + Dispatchers.Default)
    private val startup = Mutex()
    private val connections = Semaphore(8)
    private var listener: ServerSocket? = null
    private var selector: SelectorManager? = null

    @OptIn(ExperimentalUuidApi::class)
    /**
     * [capture] may supply a collector for the stream's bytes once its length is known. It is asked
     * only for a stream read through [randomAccessSource], and abandoned when the lease ends.
     * [spool] may supply one for a stream that is not an original file and so has no known length:
     * its single download then starts at once and playback reads the spooled bytes.
     */
    suspend fun url(
        slot: Slot,
        provider: MediaProvider,
        request: StreamRequest,
        capture: (lengthBytes: Long) -> NaviampPlaybackStreamCapture? = { null },
        spool: () -> NaviampPlaybackStreamSpool? = { null },
    ): String {
        val before = state.value
        return startup.withLock {
            currentCoroutineContext().ensureActive()
            lifetime.ensureActive()
            val server = listener ?: withContext(Dispatchers.Default) {
                val manager = SelectorManager(Dispatchers.Default)
                try {
                    val bound = aSocket(manager).tcp().bind("127.0.0.1", 0)
                    selector = manager
                    listener = bound
                    workers.launch {
                        try {
                            while (true) {
                                val socket = bound.accept()
                                if (!connections.tryAcquire()) { socket.close(); continue }
                                launch {
                                    try { serve(socket, bound.port) }
                                    finally { socket.close(); connections.release() }
                                }
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            lifetime.cancel(CancellationException("Playback stream listener closed", failure))
                        } finally { bound.close(); manager.close() }
                    }.invokeOnCompletion { bound.close(); manager.close() }
                    bound
                } catch (failure: Throwable) { manager.close(); throw failure }
            }
            val snapshot = state.value
            if (snapshot.epoch != before.epoch ||
                (slot == Slot.PreparedNext && snapshot.preparedEpoch != before.preparedEpoch)) throw CancellationException("Stream relay slot was superseded")
            val lease = snapshot.slots.values.firstOrNull { it.provider === provider && it.serves(request) }
                ?: Lease(provider, request, Uuid.random().toString() + Uuid.random().toString(), SupervisorJob(lifetime), capture, spool)
            val next = snapshot.copy(slots = snapshot.slots + (slot to lease))
            if (!state.compareAndSet(snapshot, next)) {
                if (lease !in snapshot.slots.values) lease.job.cancel()
                throw CancellationException("Stream relay slot changed concurrently")
            }
            releaseUnused(snapshot, next)
            // The download behind a spooled stream does not wait for the player to connect.
            if (!request.requestsOriginalFile) workers.launch(lease.job) { spooled(lease) }
            "http://127.0.0.1:${server.port}/playback/${lease.token}"
        }
    }

    /** The provider request behind [url], which can be an earlier playback's when its lease is shared. */
    fun request(url: String): StreamRequest? =
        state.value.slots.values.firstOrNull { url.endsWith("/playback/${it.token}") }?.request

    fun clearPrepared() {
        val previous = state.getAndUpdate { it.copy(preparedEpoch = it.preparedEpoch + 1, slots = it.slots - Slot.PreparedNext) }
        releaseUnused(previous, state.value)
    }

    suspend fun randomAccessSource(url: String): PlaybackRandomAccessSource? {
        val lease = state.value.slots.values.firstOrNull { url.endsWith("/playback/${it.token}") } ?: return null
        if (!lease.request.requestsOriginalFile) return null
        return lease.preparation.withLock {
            lease.job.ensureActive()
            if (!lease.prepared) {
                lease.source = NaviampProviderRandomAccessSource.open(lease.provider, lease.request, lease.job,
                    onProbe = { response -> lease.probe = response },
                    capture = { length -> lease.captureFor(length)?.also { lease.capture = it; abandonWithLease(lease, it) } },
                    isCurrentProvider = isCurrentProvider)
                lease.prepared = true
            }
            lease.source
        }
    }

    /**
     * Whether the range probe behind [randomAccessSource] established that the stream at [url] is a
     * live transcode. False when the probe was inconclusive, for example a proxy that ignored the range.
     */
    fun probeShowsLiveTranscode(url: String): Boolean =
        state.value.slots.values.firstOrNull { url.endsWith("/playback/${it.token}") }?.probe?.isLiveTranscode == true

    /** Reports whether the stream at [url] was cut off; null when [url] is not one of this relay's. */
    fun interruption(url: String): PlaybackStreamInterruption? =
        state.value.slots.values.firstOrNull { url.endsWith("/playback/${it.token}") }

    /**
     * The engine continues with the stream prepared for [trackId], whatever is requested for that
     * track now, so its lease stays until [releaseAdopted] or [clearCurrent]. False when the relay
     * holds no stream prepared for that track.
     */
    fun adoptPrepared(trackId: TrackId): Boolean {
        while (true) {
            val before = state.value
            val lease = before.slots[Slot.PreparedNext]?.takeIf { it.request.trackId == trackId } ?: return false
            val next = before.copy(preparedEpoch = before.preparedEpoch + 1,
                slots = before.slots - Slot.PreparedNext + (Slot.Adopted to lease))
            if (!state.compareAndSet(before, next)) continue
            releaseUnused(before, next)
            return true
        }
    }

    /**
     * The engine is about to start [startingTrackId]. An adopted stream of that same track stays:
     * when an automatic advance is started again, the engine still continues with it.
     */
    fun releaseAdopted(startingTrackId: TrackId) {
        val previous = state.getAndUpdate {
            if (it.slots[Slot.Adopted]?.request?.trackId == startingTrackId) it
            else it.copy(slots = it.slots - Slot.Adopted)
        }
        releaseUnused(previous, state.value)
    }

    /** Releases the current stream; [keepAdopted] when only the one requested for it is unused. */
    fun clearCurrent(keepAdopted: Boolean = false) {
        val previous = state.getAndUpdate {
            it.copy(slots = if (keepAdopted) it.slots - Slot.Current else it.slots - Slot.Current - Slot.Adopted)
        }
        releaseUnused(previous, state.value)
    }

    fun close() {
        val previous = state.getAndUpdate { State(epoch = it.epoch + 1) }
        previous.slots.values.forEach { it.job.cancel(); it.capture?.abandon(); it.spool?.abandon() }
        lifetime.cancel()
        listener?.close()
        selector?.close()
    }

    /**
     * Abandons [collector] when [lease] ends. A collector created while the lease is being released
     * would otherwise miss [releaseUnused], and its writer would wait for bytes that never come.
     */
    private fun abandonWithLease(lease: Lease, collector: NaviampPlaybackStreamCollector) {
        lease.job.invokeOnCompletion { collector.abandon() }
    }

    private fun releaseUnused(previous: State, next: State) {
        previous.slots.values.filter { it !in next.slots.values }.forEach { it.job.cancel(); it.capture?.abandon(); it.spool?.abandon() }
    }

    /**
     * The spool [lease]'s stream is read from, starting its one upstream download on first use; null
     * when the stream is not being saved, and each request is then forwarded on its own.
     */
    private suspend fun spooled(lease: Lease): NaviampPlaybackStreamSpool? = lease.preparation.withLock {
        lease.job.ensureActive()
        if (lease.spoolAsked) return@withLock lease.spool
        lease.spoolAsked = true
        if (lease.request.requestsOriginalFile) return@withLock null
        val spool = lease.spoolFor() ?: return@withLock null
        // From here on the lease's end abandons the spool, including a skip while the file opens.
        abandonWithLease(lease, spool)
        // Playback must not wait on a slow store: without a file in time the stream is only forwarded.
        if (withTimeoutOrNull(SpoolFileWaitMillis) { spool.awaitFile() } != true) {
            spool.abandon()
            return@withLock null
        }
        lease.spool = spool
        workers.launch(lease.job) {
            try {
                val success = lease.provider.streamTrackBytes(lease.request, null, false,
                    onResponse = { upstream ->
                        check(isCurrentProvider(lease.provider))
                        lease.spoolResponse.complete(upstream)
                        check(upstream.statusCode == 200)
                    },
                    writeChunk = { bytes, count ->
                        check(count in 0..bytes.size && isCurrentProvider(lease.provider))
                        spool.append(bytes, count)
                    },
                )
                if (success) spool.finish() else spool.abandon()
            } catch (cancelled: CancellationException) {
                spool.abandon()
                throw cancelled
            } catch (_: Exception) {
                spool.abandon()
            } finally {
                lease.spoolResponse.complete(null)
            }
        }
        spool
    }

    private suspend fun serve(socket: Socket, port: Int) {
        val output = socket.openWriteChannel(autoFlush = true)
        var started = false
        suspend fun begin(code: Int, headers: Map<String, String> = emptyMap()) {
            check(!started)
            started = true
            output.writeStringUtf8("HTTP/1.1 $code Response\r\nConnection: close\r\n")
            headers.forEach { (name, value) -> output.writeStringUtf8("$name: $value\r\n") }
            output.writeStringUtf8("\r\n")
            output.flush()
        }
        try {
            val parsed = withTimeout(5_000) {
                val input = socket.openReadChannel()
                val first = input.readUTF8Line(2_048)?.split(' ') ?: return@withTimeout null
                if (first.size != 3 || first[2] !in setOf("HTTP/1.0", "HTTP/1.1")) return@withTimeout null
                val headers = mutableMapOf<String, String>()
                var remaining = 8_192
                while (true) {
                    val line = input.readUTF8Line(minOf(remaining, 2_048)) ?: return@withTimeout null
                    remaining -= line.length + 2
                    if (remaining <= 0) return@withTimeout null
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon <= 0) return@withTimeout null
                    val key = line.substring(0, colon).lowercase()
                    if (key in headers) return@withTimeout null
                    headers[key] = line.substring(colon + 1).trim()
                }
                Triple(first[0], first[1], headers)
            }
            if (parsed == null) { begin(400); return }
            val (method, path, headers) = parsed
            if (headers["host"] != "127.0.0.1:$port") { begin(404); return }
            if (method !in setOf("GET", "HEAD")) { begin(405, mapOf("Allow" to "GET, HEAD")); return }
            if (headers["transfer-encoding"] != null || headers["content-length"]?.let { it != "0" } == true) {
                begin(400); return
            }
            val lease = state.value.slots.values.firstOrNull { path == "/playback/${it.token}" }
            if (lease == null || !isCurrentProvider(lease.provider)) { begin(404); return }
            val range = headers["range"]
            if (range != null && !validPlaybackByteRange(range)) { begin(416); return }
            // Link cancellation to both the accepted socket request and its revocable playback lease.
            val requestJob = currentCoroutineContext()[Job]!!
            val revocation = lease.job.invokeOnCompletion { requestJob.cancel() }
            if (method != "HEAD") lease.deliveryStarted(requestJob)
            try {
                val spool = spooled(lease)
                if (spool != null) {
                    // A stream of unknown length has no ranges: every request gets it from the start.
                    val upstream = lease.spoolResponse.await()
                    if (upstream == null) { begin(502); return }
                    if (upstream.statusCode != 200) { begin(upstream.statusCode); return }
                    begin(200, buildMap {
                        put("Accept-Ranges", "none")
                        upstream.contentType?.takeIf(::safePlaybackHeader)?.let { put("Content-Type", it) }
                    })
                    var offset = 0L
                    while (method != "HEAD") {
                        val bytes = try { spool.read(offset, SpoolReadBytes) } catch (failure: Throwable) {
                            lease.deliveryCutOff(requestJob)
                            throw failure
                        }
                        if (bytes.isEmpty()) break
                        check(isCurrentProvider(lease.provider))
                        output.writeFully(bytes, 0, bytes.size)
                        output.flush()
                        offset += bytes.size
                    }
                    return
                }
                var playerLeft = false
                val success = try { lease.provider.streamTrackBytes(lease.request, range, method == "HEAD",
                    onResponse = { upstream ->
                        check(isCurrentProvider(lease.provider) && lease.job.isActive)
                        check(upstream.statusCode in 200..599)
                        begin(upstream.statusCode, buildMap {
                            put("Accept-Ranges", "bytes")
                            upstream.contentType?.takeIf(::safePlaybackHeader)?.let { put("Content-Type", it) }
                            upstream.contentLength?.takeIf { it >= 0 }?.let { put("Content-Length", it.toString()) }
                            upstream.contentRange?.takeIf(::safePlaybackHeader)?.let { put("Content-Range", it) }
                        })
                    },
                    writeChunk = { bytes, count ->
                        check(started && count in 0..bytes.size && isCurrentProvider(lease.provider))
                        if (method != "HEAD") {
                            try { output.writeFully(bytes, 0, count); output.flush() }
                            catch (failure: Throwable) { playerLeft = true; throw failure }
                        }
                    },
                ) } catch (failure: Throwable) {
                    if (!playerLeft) lease.deliveryCutOff(requestJob)
                    throw failure
                }
                if (!success) { if (started) lease.deliveryCutOff(requestJob) else begin(502) }
            } finally { revocation.dispose() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (!started) runCatching { begin(502) }
        } finally { runCatching { output.flushAndClose() } }
    }
}

private const val SpoolFileWaitMillis = 2_000L
private const val SpoolReadBytes = 65_536

internal fun safePlaybackHeader(value: String): Boolean = value.length <= 1_024 && value.all { it.code in 32..126 }

internal fun validPlaybackByteRange(value: String): Boolean {
    if (!value.startsWith("bytes=")) return false
    val parts = value.removePrefix("bytes=").split('-', limit = 2)
    if (parts.size != 2 || parts.any { part -> part.any { it !in '0'..'9' } }) return false
    if (parts[0].isEmpty()) return parts[1].toLongOrNull()?.let { it > 0 } == true
    val first = parts[0].toLongOrNull() ?: return false
    return parts[1].isEmpty() || parts[1].toLongOrNull()?.let { it >= first } == true
}
