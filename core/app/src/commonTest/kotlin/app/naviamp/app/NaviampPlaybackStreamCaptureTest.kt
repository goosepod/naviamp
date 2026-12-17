package app.naviamp.app

import app.naviamp.domain.StreamQuality
import app.naviamp.domain.StreamRequest
import app.naviamp.domain.TrackId
import app.naviamp.domain.cache.AudioRangeFile
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.ProviderMediaByteResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.yield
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

/** A file in memory; [closed] makes every use fail, as a handle the store has closed would. */
internal class MemoryRangeFile(size: Int) : AudioRangeFile {
    var bytes = ByteArray(size)
    var failWrites = false
    var closed = false
    override suspend fun write(offset: Long, bytes: ByteArray, count: Int) {
        check(!closed) { "closed" }
        if (failWrites) error("disk full")
        if (offset.toInt() + count > this.bytes.size) this.bytes = this.bytes.copyOf(offset.toInt() + count)
        bytes.copyInto(this.bytes, offset.toInt(), 0, count)
    }
    override suspend fun read(offset: Long, count: Int): ByteArray {
        check(!closed) { "closed" }
        return bytes.copyOfRange(minOf(offset.toInt(), bytes.size), minOf(offset.toInt() + count, bytes.size))
    }
}

class NaviampPlaybackStreamCaptureTest {
    @Test fun theTemporaryFileIsNotTouchedAfterTheStoreTakesItBack() = runTest {
        val capture = NaviampPlaybackStreamCapture(lengthBytes = 8, blockBytes = 4)
        val file = MemoryRangeFile(8)
        val collected = async { capture.collect(file) }
        capture.offer(0, byteArrayOf(1, 2, 3, 4))
        while (!capture.has(0)) yield()
        capture.offer(4, byteArrayOf(5, 6, 7, 8))
        assertEquals(8L, collected.await())
        // The store validates, closes and renames the file; until it reports back nothing is read.
        file.closed = true
        assertFalse(capture.has(0))
        assertNull(capture.read(0))
        capture.offer(0, byteArrayOf(9, 9, 9, 9))
        val committed = file.bytes.copyOf()
        capture.saved { offset, count -> committed.copyOfRange(offset.toInt(), offset.toInt() + count) }
        assertTrue(capture.has(4))
        assertContentEquals(byteArrayOf(5, 6, 7, 8), capture.read(4))
        // Abandoning after the copy was saved keeps it readable.
        capture.abandon()
        assertContentEquals(byteArrayOf(1, 2, 3, 4), capture.read(0))

        // A capture abandoned mid-way lets go of the file as well.
        val dropped = NaviampPlaybackStreamCapture(lengthBytes = 8, blockBytes = 4)
        val partial = MemoryRangeFile(8)
        val collecting = async { runCatching { dropped.collect(partial) } }
        dropped.offer(0, byteArrayOf(1, 2, 3, 4))
        while (!dropped.has(0)) yield()
        dropped.abandon()
        assertTrue(collecting.await().isFailure)
        partial.closed = true
        dropped.offer(4, byteArrayOf(5, 6, 7, 8))
        assertNull(dropped.read(0))
    }

    @Test fun aSpooledStreamIsReadBehindItsOwnDownload() = runTest {
        val spool = NaviampPlaybackStreamSpool()
        val file = MemoryRangeFile(0)
        val collected = async { spool.collect(file) }
        assertTrue(spool.awaitFile())
        val waiting = async { spool.read(0, 100) }
        yield()
        assertFalse(waiting.isCompleted, "A read waits for bytes that have not arrived")
        spool.append(byteArrayOf(1, 2, 3, 0), 3)
        assertContentEquals(byteArrayOf(1, 2, 3), waiting.await())
        spool.append(byteArrayOf(4, 5), 2)
        assertContentEquals(byteArrayOf(2, 3), spool.read(1, 2))
        spool.finish()
        assertEquals(5L, collected.await())
        // The store has the file now: the reader waits for the committed copy, then continues.
        file.closed = true
        val afterCommit = async { spool.read(3, 100) }
        yield()
        assertFalse(afterCommit.isCompleted)
        val committed = file.bytes.copyOf()
        spool.saved { offset, count -> committed.copyOfRange(offset.toInt(), minOf(offset.toInt() + count, committed.size)) }
        assertContentEquals(byteArrayOf(4, 5), afterCommit.await())
        assertEquals(0, spool.read(5, 100).size, "The end of the stream is an empty read")
        spool.abandon()
        assertContentEquals(byteArrayOf(1, 2, 3, 4, 5), spool.read(0, 100))
    }

    @Test fun aSpoolWithoutASavedCopyFailsItsReader() = runTest {
        // The stream ended but the store rejected the copy.
        val rejected = NaviampPlaybackStreamSpool()
        val file = MemoryRangeFile(0)
        val collected = async { rejected.collect(file) }
        assertTrue(rejected.awaitFile())
        rejected.append(byteArrayOf(1, 2), 2)
        rejected.finish()
        collected.await()
        file.closed = true
        rejected.abandon()
        assertFailsWith<CancellationException> { rejected.read(0, 10) }

        // Playback moved on mid-stream.
        val dropped = NaviampPlaybackStreamSpool()
        val partial = MemoryRangeFile(0)
        val collecting = async { runCatching { dropped.collect(partial) } }
        assertTrue(dropped.awaitFile())
        dropped.append(byteArrayOf(1, 2), 2)
        dropped.abandon()
        assertTrue(collecting.await().isFailure)
        assertFailsWith<CancellationException> { dropped.read(0, 10) }
        assertFailsWith<CancellationException> { dropped.append(byteArrayOf(3), 1) }

        // No file was ever opened: nothing may be appended.
        val unopened = NaviampPlaybackStreamSpool()
        unopened.abandon()
        assertFalse(unopened.awaitFile())

        // A failing disk ends the stream for its reader too.
        val failing = NaviampPlaybackStreamSpool()
        val full = MemoryRangeFile(0).also { it.failWrites = true }
        val failed = async { runCatching { failing.collect(full) } }
        assertTrue(failing.awaitFile())
        assertFailsWith<IllegalStateException> { failing.append(byteArrayOf(1), 1) }
        assertTrue(failed.await().isFailure)
        assertFailsWith<IllegalStateException> { failing.read(0, 10) }
    }

    /** Serves byte ranges of [bytes] and records each range's first byte and length. */
    /** Serves ranges of [bytes]; a range matching [hold] waits for [released] before its bytes arrive. */
    private class RangeServer(
        val bytes: ByteArray,
        private val hold: (first: Int, size: Int) -> Boolean = { _, _ -> false },
    ) : MediaProvider by RecordingProvider(false) {
        private val lock = Mutex()
        val ranges = mutableListOf<Pair<Int, Int>>()
        val held = CompletableDeferred<Unit>()
        val released = CompletableDeferred<Unit>()
        override suspend fun streamTrackBytes(request: StreamRequest, rangeHeader: String?, headOnly: Boolean,
            onResponse: suspend (ProviderMediaByteResponse) -> Unit, writeChunk: suspend (ByteArray, Int) -> Unit): Boolean {
            val range = requireNotNull(rangeHeader)
            val first = range.substringAfter('=').substringBefore('-').toInt()
            val last = range.substringAfter('-').toInt()
            onResponse(ProviderMediaByteResponse(206, "audio/flac", (last - first + 1).toLong(), "bytes $first-$last/${bytes.size}"))
            if (!headOnly) {
                lock.withLock { ranges += first to (last - first + 1) }
                if (hold(first, last - first + 1)) {
                    held.complete(Unit)
                    released.await()
                }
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

    @Test fun aReadRacingTheSavedCopyIsAlwaysAnswered() = runTest {
        // The block playback asks for can arrive through the request that was filling the saved
        // copy, just after playback found it missing. Repeated, because the order is a race.
        withContext(Dispatchers.Default) {
            val block = NaviampProviderRandomAccessSource.BlockBytes.toInt()
            val bytes = ByteArray(6 * block + 500) { (it % 239).toByte() }
            repeat(200) {
                val server = RangeServer(bytes)
                var capture: NaviampPlaybackStreamCapture? = null
                val lifetime = Job()
                try {
                    val source = assertNotNull(NaviampProviderRandomAccessSource.open(
                        server, StreamRequest(TrackId("track"), StreamQuality.Original), lifetime,
                        capture = { length -> NaviampPlaybackStreamCapture(length).also { capture = it } },
                    ) { true })
                    assertNotNull(capture).attach(MemoryRangeFile(bytes.size))
                    val tail = bytes.size - 100
                    source.read(tail.toLong(), 100)
                    for (start in listOf(0, 3 * block, block, 5 * block, 2 * block)) {
                        assertContentEquals(bytes.copyOfRange(start, start + 64),
                            withTimeout(10_000) { source.read(start.toLong(), 64) })
                    }
                } finally { lifetime.cancel() }
            }
        }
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

    @Test fun playbackWaitsForTheSavedCopysRequestInsteadOfFetchingItsBlockAgain() = runTest {
        withContext(Dispatchers.Default) {
            val block = NaviampProviderRandomAccessSource.BlockBytes.toInt()
            val bytes = ByteArray(NaviampProviderRandomAccessSource.ReadAheadBytes.toInt() + 12 * block + 1_000) { (it % 251).toByte() }
            // Hold the idle request that fills the saved copy from the start of the file.
            val server = RangeServer(bytes) { first, size -> first == 0 && size > block }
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
                val tail = bytes.size - 100
                source.read(tail.toLong(), 100)
                withTimeout(10_000) { server.held.await() }
                // Playback reaches the start while that request is still downloading it.
                val start = async { source.read(0, 4_096) }
                delay(200)
                server.released.complete(Unit)
                assertContentEquals(bytes.copyOfRange(0, 4_096), withTimeout(10_000) { start.await() })
                withTimeout(10_000) { collector.completed.await() }
                assertContentEquals(bytes, file.bytes)
                assertEquals(1, server.ranges.count { it.first == 0 }, "The first block is requested once")
                assertEquals(bytes.size.toLong(), server.fetchedBytes(), "Every byte is downloaded exactly once")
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
