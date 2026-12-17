package app.naviamp.app

import app.naviamp.domain.StreamQuality
import app.naviamp.domain.StreamRequest
import app.naviamp.domain.TrackId
import app.naviamp.domain.cache.AudioRangeFile
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.ProviderMediaByteResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NaviampPlaybackStreamCaptureTest {
    private class MemoryRangeFile(size: Int) : AudioRangeFile {
        val bytes = ByteArray(size)
        var failWrites = false
        override suspend fun write(offset: Long, bytes: ByteArray, count: Int) {
            if (failWrites) error("disk full")
            bytes.copyInto(this.bytes, offset.toInt(), 0, count)
        }
        override suspend fun read(offset: Long, count: Int) = bytes.copyOfRange(offset.toInt(), offset.toInt() + count)
    }

    /** Serves byte ranges of [bytes] and records each range's first byte and length. */
    private class RangeServer(val bytes: ByteArray) : MediaProvider by RecordingProvider(false) {
        private val lock = Mutex()
        val ranges = mutableListOf<Pair<Int, Int>>()
        override suspend fun streamTrackBytes(request: StreamRequest, rangeHeader: String?, headOnly: Boolean,
            onResponse: suspend (ProviderMediaByteResponse) -> Unit, writeChunk: suspend (ByteArray, Int) -> Unit): Boolean {
            val range = requireNotNull(rangeHeader)
            val first = range.substringAfter('=').substringBefore('-').toInt()
            val last = range.substringAfter('-').toInt()
            onResponse(ProviderMediaByteResponse(206, "audio/flac", (last - first + 1).toLong(), "bytes $first-$last/${bytes.size}"))
            if (!headOnly) {
                lock.withLock { ranges += first to (last - first + 1) }
                writeChunk(bytes.copyOfRange(first, last + 1), last - first + 1)
            }
            return true
        }
        suspend fun fetchedBytes() = lock.withLock { ranges.sumOf { it.second.toLong() } }
    }

    @Test fun blocksInAnyOrderCompleteTheFileOnce() = runTest {
        val capture = NaviampPlaybackStreamCapture(lengthBytes = 10, blockBytes = 4)
        val file = MemoryRangeFile(10)
        // The first blocks can arrive before the store has opened the file.
        capture.offer(8, byteArrayOf(9, 10))
        assertFalse(capture.has(8))
        capture.attach(file)
        assertTrue(capture.has(8))
        assertEquals(0L, capture.firstMissing(8), "The search wraps to the holes before the position")
        capture.offer(4, byteArrayOf(5, 6, 7))
        assertFalse(capture.has(4), "A partial block is not a block")
        capture.offer(4, byteArrayOf(5, 6, 7, 8))
        capture.offer(4, byteArrayOf(0, 0, 0, 0))
        assertFalse(capture.completed.isCompleted)
        assertEquals(0L, capture.firstMissing(4))
        assertNull(capture.read(0))
        capture.offer(0, byteArrayOf(1, 2, 3, 4))
        capture.completed.await()
        assertContentEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10), file.bytes)
        assertContentEquals(byteArrayOf(9, 10), capture.read(8))
        assertNull(capture.firstMissing(0))
        // Abandoning a finished capture leaves it finished.
        capture.abandon()
        capture.completed.await()
    }

    @Test fun anAbandonedOrFailingCaptureStopsCollecting() = runTest {
        val abandoned = NaviampPlaybackStreamCapture(lengthBytes = 8, blockBytes = 4)
        val file = MemoryRangeFile(8)
        abandoned.attach(file)
        abandoned.offer(0, byteArrayOf(1, 2, 3, 4))
        abandoned.abandon()
        abandoned.offer(4, byteArrayOf(5, 6, 7, 8))
        assertFailsWith<CancellationException> { abandoned.completed.await() }
        assertFalse(abandoned.has(0))
        assertNull(abandoned.read(0))
        assertNull(abandoned.firstMissing(0))
        assertContentEquals(byteArrayOf(1, 2, 3, 4, 0, 0, 0, 0), file.bytes)

        val failing = NaviampPlaybackStreamCapture(lengthBytes = 8, blockBytes = 4)
        failing.attach(MemoryRangeFile(8).also { it.failWrites = true })
        failing.offer(0, byteArrayOf(1, 2, 3, 4))
        assertFailsWith<IllegalStateException> { failing.completed.await() }
        assertNull(failing.firstMissing(0))
    }

    @Test fun playbackAndTheSavedCopyShareOneDownload() = runTest {
        withContext(Dispatchers.Default) {
            val block = NaviampProviderRandomAccessSource.BlockBytes.toInt()
            // Longer than the read-ahead window, so the end is fetched only for the saved copy.
            val bytes = ByteArray(NaviampProviderRandomAccessSource.ReadAheadBytes.toInt() + 12 * block + 1_000) { (it % 251).toByte() }
            val server = RangeServer(bytes)
            val file = MemoryRangeFile(bytes.size)
            var capture: NaviampPlaybackStreamCapture? = null
            val lifetime = Job()
            try {
                val source = assertNotNull(NaviampProviderRandomAccessSource.open(
                    server, StreamRequest(TrackId("track"), StreamQuality.Original), lifetime,
                    capture = { length -> NaviampPlaybackStreamCapture(length).also { capture = it } },
                ) { true })
                val collector = assertNotNull(capture)
                collector.attach(file)
                // A decoder opens the file by reading its end for tags, then plays from the start.
                val tail = bytes.size - 100
                assertContentEquals(bytes.copyOfRange(tail, bytes.size), source.read(tail.toLong(), 100))
                assertContentEquals(bytes.copyOfRange(0, 4_096), source.read(0, 4_096))
                // Playback stops reading here; the rest arrives without it.
                withTimeout(10_000) { collector.completed.await() }
                assertContentEquals(bytes, file.bytes)
                assertEquals(bytes.size.toLong(), server.fetchedBytes(), "Every byte is downloaded exactly once")
                // Later reads and seeks come from the saved copy, not the network.
                val middle = 20 * block + 7
                assertContentEquals(bytes.copyOfRange(middle, middle + 5_000), source.read(middle.toLong(), 5_000))
                assertContentEquals(bytes.copyOfRange(tail, bytes.size), source.read(tail.toLong(), 100))
                assertEquals(bytes.size.toLong(), server.fetchedBytes())
            } finally { lifetime.cancel() }
        }
    }

    @Test fun aSeekLeavesNoHoleInTheSavedCopy() = runTest {
        withContext(Dispatchers.Default) {
            val block = NaviampProviderRandomAccessSource.BlockBytes.toInt()
            val bytes = ByteArray(2 * NaviampProviderRandomAccessSource.ReadAheadBytes.toInt() + 3 * block) { (it % 241).toByte() }
            val server = RangeServer(bytes)
            val file = MemoryRangeFile(bytes.size)
            var capture: NaviampPlaybackStreamCapture? = null
            val lifetime = Job()
            try {
                val source = assertNotNull(NaviampProviderRandomAccessSource.open(
                    server, StreamRequest(TrackId("track"), StreamQuality.Original), lifetime,
                    capture = { length -> NaviampPlaybackStreamCapture(length).also { capture = it } },
                ) { true })
                val collector = assertNotNull(capture)
                collector.attach(file)
                source.read(0, 1_000)
                // Jump far past the read-ahead window: the skipped part is still fetched for the copy.
                val target = (NaviampProviderRandomAccessSource.ReadAheadBytes + 20 * block).toInt()
                assertContentEquals(bytes.copyOfRange(target, target + 1_000), source.read(target.toLong(), 1_000))
                withTimeout(10_000) { collector.completed.await() }
                assertContentEquals(bytes, file.bytes)
            } finally { lifetime.cancel() }
        }
    }
}
