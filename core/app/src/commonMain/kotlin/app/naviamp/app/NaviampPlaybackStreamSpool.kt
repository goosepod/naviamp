package app.naviamp.app

import app.naviamp.domain.cache.AudioRangeFile
import app.naviamp.domain.cache.AudioRangeReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Receives one playing stream's bytes so they become the track's cached copy (#830). */
interface NaviampPlaybackStreamCollector {
    /** Writes the stream into [file] and returns its length; [file] is not touched after this returns. */
    suspend fun collect(file: AudioRangeFile): Long

    /** The store committed the copy: [reader] replaces the temporary file for later reads. */
    suspend fun saved(reader: AudioRangeReader)

    fun abandon()
}

/**
 * A stream whose length is unknown until it ends, such as a live transcode, written to a file at
 * network speed while playback reads the same file behind it. One download serves both, and the
 * file is complete long before the track finishes playing (#830).
 *
 * The file is open only during [collect]. Between the end of the stream and [saved] the reader
 * waits; if the copy is rejected or the stream fails, [read] throws.
 */
class NaviampPlaybackStreamSpool : NaviampPlaybackStreamCollector {
    private val lock = Mutex()
    private var file: AudioRangeFile? = null
    private var source: AudioRangeReader? = null
    private var written = 0L
    private var lost = false
    private val ready = CompletableDeferred<Boolean>()
    private val done = CompletableDeferred<Long>()
    private val changes = MutableStateFlow(0)

    /** True once a file is open for the stream; false when none will be, and nothing may be appended. */
    suspend fun awaitFile(): Boolean = ready.await()

    override suspend fun collect(file: AudioRangeFile): Long {
        try {
            lock.withLock { this.file = file; source = file }
            ready.complete(true)
            return done.await()
        } finally {
            // The store closes the file when this returns: wait out any read or write using it.
            withContext(NonCancellable) { lock.withLock { this@NaviampPlaybackStreamSpool.file = null; source = null } }
            changes.update { it + 1 }
        }
    }

    override suspend fun saved(reader: AudioRangeReader) {
        lock.withLock { source = reader }
        changes.update { it + 1 }
    }

    override fun abandon() {
        ready.complete(false)
        // A stream that already ended keeps its length, but without a saved copy nothing is readable.
        if (!done.completeExceptionally(CancellationException("Playback stream spool abandoned"))) lost = true
        changes.update { it + 1 }
    }

    /** Appends the next [count] bytes of the stream. */
    suspend fun append(bytes: ByteArray, count: Int) {
        lock.withLock {
            val target = file ?: throw CancellationException("Playback stream spool closed")
            try {
                target.write(written, bytes, count)
            } catch (failure: Exception) {
                done.completeExceptionally(failure)
                throw failure
            }
            written += count
        }
        changes.update { it + 1 }
    }

    /** The stream ended cleanly: everything appended is the whole of it. */
    suspend fun finish() {
        lock.withLock { done.complete(written) }
        changes.update { it + 1 }
    }

    /** Up to [maxBytes] at [offset], waiting for bytes that have not arrived; empty at the end. */
    suspend fun read(offset: Long, maxBytes: Int): ByteArray {
        while (true) {
            val seen = changes.value
            val bytes = lock.withLock {
                if (done.isCompleted) done.getCompletionExceptionOrNull()?.let { throw it }
                if (done.isCompleted && offset >= written) return ByteArray(0)
                val reader = source
                when {
                    offset >= written -> null
                    reader != null -> reader.read(offset, minOf(maxBytes.toLong(), written - offset).toInt())
                        .also { check(it.isNotEmpty()) { "The saved playback stream is no longer readable." } }
                    lost -> throw CancellationException("Playback stream spool abandoned")
                    else -> null
                }
            }
            if (bytes != null) return bytes
            changes.first { it != seen }
        }
    }
}
