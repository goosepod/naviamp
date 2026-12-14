package app.naviamp.app

import app.naviamp.domain.StreamQuality
import app.naviamp.domain.StreamRequest
import app.naviamp.domain.TrackId
import app.naviamp.domain.playback.BassFileCallbacks
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.ProviderMediaByteResponse
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import app.naviamp.domain.playback.PlaybackRandomAccessSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalAtomicApi::class)
class NaviampProviderRandomAccessSourceTest {
    private val request = StreamRequest(TrackId("track"), StreamQuality.Original)

    @Test fun closingANativeFileCursorCancelsItsBlockedReadWithoutRevokingOtherCursors() = runTest {
        withContext(Dispatchers.Default) {
            val entered = CompletableDeferred<Unit>()
            val source = object : PlaybackRandomAccessSource {
                override val lengthBytes = 100L
                override suspend fun read(offset: Long, count: Int): ByteArray {
                    entered.complete(Unit)
                    awaitCancellation()
                }
            }
            val cursor = BassFileCallbacks(source)
            val reader = async { cursor.read(1) }
            withTimeout(3_000) { entered.await() }
            cursor.close()
            assertTrue(withTimeout(3_000) { reader.await() }.isEmpty())
            assertTrue(BassFileCallbacks(source).seek(80), "Closing one native cursor must not close its shared source")
        }
    }

    @Test fun nativeFileCursorReadsAndSeeksUsingBoundedAuthenticatedRanges() = runTest {
        val bytes = ByteArray(3_000_000) { (it % 251).toByte() }
        // Read-ahead records from another thread, so keep only the widest range span.
        val widestRange = AtomicLong(0)
        val provider = object : MediaProvider by RecordingProvider(false) {
            override suspend fun streamTrackBytes(request: StreamRequest, rangeHeader: String?, headOnly: Boolean,
                onResponse: suspend (ProviderMediaByteResponse) -> Unit, writeChunk: suspend (ByteArray, Int) -> Unit): Boolean {
                val range = requireNotNull(rangeHeader)
                val first = range.substringAfter('=').substringBefore('-').toInt()
                val last = range.substringAfter('-').toInt()
                widestRange.update { maxOf(it, (last - first + 1).toLong()) }
                onResponse(ProviderMediaByteResponse(206, "audio/flac", (last - first + 1).toLong(), "bytes $first-$last/${bytes.size}"))
                if (!headOnly) writeChunk(bytes.copyOfRange(first, last + 1), last - first + 1)
                return true
            }
        }
        val lifetime = Job()
        try {
            val source = assertNotNull(NaviampProviderRandomAccessSource.open(provider, request, lifetime) { true })
            val cursor = BassFileCallbacks(source)
            assertEquals(bytes.size.toLong(), cursor.length())
            assertContentEquals(bytes.copyOfRange(0, 20), cursor.read(20))
            assertTrue(cursor.seek(2_900_000))
            assertContentEquals(bytes.copyOfRange(2_900_000, 2_900_020), cursor.read(20))
            assertTrue(cursor.seek(0))
            assertEquals(65_536, cursor.read(2_000_000).size, "Large decoder requests must use bounded transfer arrays")
            assertTrue(widestRange.load() <= NaviampProviderRandomAccessSource.MaxRequestBytes)
            assertContentEquals(bytes.copyOfRange(1_500_000, 1_500_100), source.read(1_500_000, 100))
            lifetime.cancel()
            assertFailsWith<CancellationException> { source.read(0, 1) }
        } finally { lifetime.cancel() }
    }

    /** A range server with a fixed per-request latency and optional bandwidth, in virtual time. */
    private class SlowRangeServer(
        val bytes: ByteArray,
        val latencyMillis: Long = 200,
        val bitsPerSecond: Long? = null,
        /** Like a stalled server: each response stops after this many bytes until the lease ends. */
        val stallAfterBytes: Int? = null,
    ) {
        val ranges = mutableListOf<LongRange>()
        var failNextRangeStartingAt: Long? = null
        val provider = object : MediaProvider by RecordingProvider(false) {
            override suspend fun streamTrackBytes(request: StreamRequest, rangeHeader: String?, headOnly: Boolean,
                onResponse: suspend (ProviderMediaByteResponse) -> Unit, writeChunk: suspend (ByteArray, Int) -> Unit): Boolean {
                val first = requireNotNull(rangeHeader).substringAfter('=').substringBefore('-').toInt()
                val last = rangeHeader.substringAfter('-').toInt()
                if (!headOnly) {
                    delay(latencyMillis)
                    ranges += first.toLong()..last.toLong()
                    if (failNextRangeStartingAt == first.toLong()) {
                        failNextRangeStartingAt = null
                        error("Connection reset")
                    }
                }
                onResponse(ProviderMediaByteResponse(206, "audio/flac", (last - first + 1).toLong(), "bytes $first-$last/${bytes.size}"))
                if (headOnly) return true
                // Delivered in 64 KiB chunks at the modeled bandwidth.
                var sent = first
                while (sent <= last) {
                    if (stallAfterBytes != null && sent - first >= stallAfterBytes) awaitCancellation()
                    val chunk = minOf(65_536, last - sent + 1)
                    bitsPerSecond?.let { delay(chunk * 8_000L / it) }
                    writeChunk(bytes.copyOfRange(sent, sent + chunk), chunk)
                    sent += chunk
                }
                return true
            }
        }
    }

    @Test fun sequentialPlaybackReadsAheadSoTheDecoderNeverWaitsOnARequest() = runTest {
        val server = SlowRangeServer(ByteArray(6_000_000) { (it % 251).toByte() })
        val lifetime = Job()
        try {
            val source = assertNotNull(NaviampProviderRandomAccessSource.open(server.provider, request, lifetime,
                isCurrentProvider = { true }, dispatcher = StandardTestDispatcher(testScheduler)))
            assertContentEquals(server.bytes.copyOfRange(0, 65_536), source.read(0, 65_536))
            advanceTimeBy(10_000)
            // About 15 s of a 1 Mbps FLAC stream: no read may wait on the network once the buffer has filled.
            val started = currentTime
            var position = 65_536
            while (position < 2_000_000) {
                val chunk = source.read(position.toLong(), 65_536)
                assertContentEquals(server.bytes.copyOfRange(position, position + chunk.size), chunk)
                position += chunk.size
            }
            assertEquals(started, currentTime, "Buffered reads must not wait for a range request")
        } finally { lifetime.cancel() }
    }

    @Test fun readAheadStaysWithinItsBoundedWindow() = runTest {
        val server = SlowRangeServer(ByteArray(20_000_000) { (it % 251).toByte() })
        val lifetime = Job()
        try {
            val source = assertNotNull(NaviampProviderRandomAccessSource.open(server.provider, request, lifetime,
                isCurrentProvider = { true }, dispatcher = StandardTestDispatcher(testScheduler)))
            source.read(0, 1)
            advanceTimeBy(60_000)
            val furthest = server.ranges.maxOf { it.last }
            assertTrue(furthest < NaviampProviderRandomAccessSource.ReadAheadBytes + NaviampProviderRandomAccessSource.BlockBytes,
                "Read-ahead must stop at its window, not download the whole file: $furthest")
            assertTrue(furthest >= NaviampProviderRandomAccessSource.ReadAheadBytes - 1, "Read-ahead must fill its window")
            assertTrue(server.ranges.all { it.last - it.first + 1 <= NaviampProviderRandomAccessSource.MaxRequestBytes })
        } finally { lifetime.cancel() }
    }

    @Test fun seekingOutsideTheBufferRestartsReadAheadAtTheNewPosition() = runTest {
        val server = SlowRangeServer(ByteArray(12_000_000) { (it % 251).toByte() })
        val lifetime = Job()
        try {
            val source = assertNotNull(NaviampProviderRandomAccessSource.open(server.provider, request, lifetime,
                isCurrentProvider = { true }, dispatcher = StandardTestDispatcher(testScheduler)))
            source.read(0, 1)
            advanceTimeBy(60_000)
            server.ranges.clear()
            assertContentEquals(server.bytes.copyOfRange(10_000_000, 10_000_040), source.read(10_000_000, 40))
            advanceTimeBy(60_000)
            assertTrue(server.ranges.isNotEmpty() && server.ranges.all { it.first >= 10_000_000 - NaviampProviderRandomAccessSource.BlockBytes },
                "After a seek, read-ahead continues from the new position: ${server.ranges}")
            val started = currentTime
            assertContentEquals(server.bytes.copyOfRange(11_000_000, 11_000_040), source.read(11_000_000, 40))
            assertEquals(started, currentTime)
        } finally { lifetime.cancel() }
    }

    @Test fun aFailedReadAheadRequestIsRetriedWhenPlaybackReachesIt() = runTest {
        val server = SlowRangeServer(ByteArray(6_000_000) { (it % 251).toByte() })
        server.failNextRangeStartingAt = NaviampProviderRandomAccessSource.BlockBytes
        val lifetime = Job()
        try {
            val source = assertNotNull(NaviampProviderRandomAccessSource.open(server.provider, request, lifetime,
                isCurrentProvider = { true }, dispatcher = StandardTestDispatcher(testScheduler)))
            source.read(0, 1)
            advanceTimeBy(60_000)
            val offset = NaviampProviderRandomAccessSource.BlockBytes + 10
            assertContentEquals(server.bytes.copyOfRange(offset.toInt(), offset.toInt() + 40), source.read(offset, 40))
            assertNull(source.failure, "A read-ahead failure is not a playback failure")
        } finally { lifetime.cancel() }
    }

    @Test fun aReadWaitingOnAFailingReadAheadRequestRetriesItOnce() = runTest {
        val server = SlowRangeServer(ByteArray(6_000_000) { (it % 251).toByte() })
        val block = NaviampProviderRandomAccessSource.BlockBytes
        server.failNextRangeStartingAt = block
        val lifetime = Job()
        try {
            val source = assertNotNull(NaviampProviderRandomAccessSource.open(server.provider, request, lifetime,
                isCurrentProvider = { true }, dispatcher = StandardTestDispatcher(testScheduler)))
            source.read(0, 1)
            advanceTimeBy(100) // The read-ahead request for the next block is in flight.
            assertContentEquals(server.bytes.copyOfRange(block.toInt(), block.toInt() + 40), source.read(block, 40))
            assertNull(source.failure)
        } finally { lifetime.cancel() }
    }

    @Test fun aShortBackwardSeekRefillsTheBlockItEvictedFromTheWindow() = runTest {
        val server = SlowRangeServer(ByteArray(40_000_000) { (it % 251).toByte() })
        val block = NaviampProviderRandomAccessSource.BlockBytes
        val windowBlocks = (NaviampProviderRandomAccessSource.ReadAheadBytes / block).toInt()
        val lifetime = Job()
        try {
            val source = assertNotNull(NaviampProviderRandomAccessSource.open(server.provider, request, lifetime,
                isCurrentProvider = { true }, dispatcher = StandardTestDispatcher(testScheduler)))
            source.read(0, 1)
            advanceTimeBy(60_000)
            source.read(block, 1)
            advanceTimeBy(60_000)
            source.read(0, 1) // Back to the start: the block at the far edge leaves the window.
            advanceTimeBy(5_000)
            for (index in 1 until windowBlocks) {
                source.read(index * block, 1)
                advanceTimeBy(5_000)
            }
            val started = currentTime
            source.read(windowBlocks * block, 1)
            assertEquals(started, currentTime, "The evicted block must be read ahead again once it is back in the window")
        } finally { lifetime.cancel() }
    }

    @Test fun startingAndSeekingWaitOnlyForOneSmallBlock() = runTest {
        // 1.5 Mbps with 200 ms per request: the first read after opening or seeking must not wait
        // for a full read-ahead request.
        val server = SlowRangeServer(ByteArray(20_000_000) { (it % 251).toByte() }, bitsPerSecond = 1_500_000)
        val smallBlockMillis = 200 + 131_072L * 8_000 / 1_500_000
        val lifetime = Job()
        try {
            val source = assertNotNull(NaviampProviderRandomAccessSource.open(server.provider, request, lifetime,
                isCurrentProvider = { true }, dispatcher = StandardTestDispatcher(testScheduler)))
            var started = currentTime
            source.read(0, 65_536)
            assertTrue(currentTime - started <= smallBlockMillis, "Cold start waited ${currentTime - started} ms")
            advanceTimeBy(60_000)
            started = currentTime
            source.read(15_000_000, 65_536)
            assertTrue(currentTime - started <= smallBlockMillis, "Seek waited ${currentTime - started} ms")
        } finally { lifetime.cancel() }
    }

    @Test fun playbackUsesEachBlockAsSoonAsItArrives() = runTest {
        // 1.5 Mbps, 200 ms per request, a decoder consuming 1 Mbps from a cold start.
        val server = SlowRangeServer(ByteArray(20_000_000) { (it % 251).toByte() }, bitsPerSecond = 1_500_000)
        val lifetime = Job()
        try {
            val source = assertNotNull(NaviampProviderRandomAccessSource.open(server.provider, request, lifetime,
                isCurrentProvider = { true }, dispatcher = StandardTestDispatcher(testScheduler)))
            var position = 0L
            var longestWait = 0L
            while (position < 2_000_000) {
                val started = currentTime
                val chunk = source.read(position, 65_536)
                if (position > 0) longestWait = maxOf(longestWait, currentTime - started)
                assertContentEquals(server.bytes.copyOfRange(position.toInt(), position.toInt() + chunk.size), chunk)
                position += chunk.size
                advanceTimeBy(65_536L * 8_000 / 1_000_000)
            }
            assertTrue(longestWait < 100, "A connection faster than playback must not stall it after the start: $longestWait ms")
        } finally { lifetime.cancel() }
    }

    @Test fun aStalledReadAheadResponseStillServesTheBlocksItDelivered() = runTest {
        val block = NaviampProviderRandomAccessSource.BlockBytes
        val server = SlowRangeServer(ByteArray(12_000_000) { (it % 251).toByte() }, stallAfterBytes = 2 * block.toInt())
        val lifetime = Job()
        try {
            val source = assertNotNull(NaviampProviderRandomAccessSource.open(server.provider, request, lifetime,
                isCurrentProvider = { true }, dispatcher = StandardTestDispatcher(testScheduler)))
            source.read(6_000_000, 1)
            advanceTimeBy(1_000)
            val next = (6_000_000 / block + 1) * block
            val started = currentTime
            assertContentEquals(server.bytes.copyOfRange(next.toInt(), next.toInt() + 40), source.read(next, 40))
            assertEquals(started, currentTime, "The block after a seek arrived in the stalled response's first bytes")
        } finally { lifetime.cancel() }
    }

    @Test fun aRecoveredConnectionReadsAheadTheRestOfAFailedRequest() = runTest {
        val server = SlowRangeServer(ByteArray(6_000_000) { (it % 251).toByte() })
        val block = NaviampProviderRandomAccessSource.BlockBytes
        server.failNextRangeStartingAt = block
        val lifetime = Job()
        try {
            val source = assertNotNull(NaviampProviderRandomAccessSource.open(server.provider, request, lifetime,
                isCurrentProvider = { true }, dispatcher = StandardTestDispatcher(testScheduler)))
            source.read(0, 1)
            advanceTimeBy(1_000) // The request for blocks 1-4 fails.
            source.read(block, 1) // Playback's retry of block 1 succeeds.
            advanceTimeBy(5_000)
            val started = currentTime
            source.read(2 * block, 1)
            assertEquals(started, currentTime, "Read-ahead must fetch the failed request's other blocks once the connection works")
        } finally { lifetime.cancel() }
    }

    @Test fun readingTheEndOfTheFileAndReturningKeepsTheStartBuffered() = runTest {
        // Decoders read the file's end for tags when opening a stream, then continue from the start.
        val server = SlowRangeServer(ByteArray(6_000_000) { (it % 251).toByte() })
        val lifetime = Job()
        try {
            val source = assertNotNull(NaviampProviderRandomAccessSource.open(server.provider, request, lifetime,
                isCurrentProvider = { true }, dispatcher = StandardTestDispatcher(testScheduler)))
            source.read(0, 4_096)
            source.read(5_999_000, 1_000)
            val requests = server.ranges.size
            val started = currentTime
            assertContentEquals(server.bytes.copyOfRange(4_096, 8_192), source.read(4_096, 4_096))
            assertEquals(started, currentTime, "The start of the file must still be buffered")
            assertTrue(server.ranges.drop(requests).none { it.first == 0L })
        } finally { lifetime.cancel() }
    }

    @Test fun endingTheLeaseStopsReadAhead() = runTest {
        val server = SlowRangeServer(ByteArray(20_000_000) { (it % 251).toByte() })
        val lifetime = Job()
        val source = assertNotNull(NaviampProviderRandomAccessSource.open(server.provider, request, lifetime,
            isCurrentProvider = { true }, dispatcher = StandardTestDispatcher(testScheduler)))
        source.read(0, 1)
        advanceTimeBy(300)
        lifetime.cancel()
        val requests = server.ranges.size
        advanceTimeBy(60_000)
        assertEquals(requests, server.ranges.size)
    }

    @Test fun serversThatIgnoreRangeRequestsKeepTheSequentialStreamingPath() = runTest {
        val provider = object : MediaProvider by RecordingProvider(false) {
            override suspend fun streamTrackBytes(request: StreamRequest, rangeHeader: String?, headOnly: Boolean,
                onResponse: suspend (ProviderMediaByteResponse) -> Unit, writeChunk: suspend (ByteArray, Int) -> Unit): Boolean {
                onResponse(ProviderMediaByteResponse(200, "audio/mpeg", 100, null))
                return true
            }
        }
        val lifetime = Job()
        try { assertNull(NaviampProviderRandomAccessSource.open(provider, request, lifetime) { true }) }
        finally { lifetime.cancel() }
    }

    @Test fun rejectsWrongRangeMetadataBeforeAcceptingNativeFileBytes() = runTest {
        val provider = object : MediaProvider by RecordingProvider(false) {
            override suspend fun streamTrackBytes(request: StreamRequest, rangeHeader: String?, headOnly: Boolean,
                onResponse: suspend (ProviderMediaByteResponse) -> Unit, writeChunk: suspend (ByteArray, Int) -> Unit): Boolean {
                onResponse(ProviderMediaByteResponse(206, "audio/flac", 1, "bytes 0-0/1000000"))
                if (!headOnly) writeChunk(byteArrayOf(1), 1)
                return true
            }
        }
        val lifetime = Job()
        try {
            val source = assertNotNull(NaviampProviderRandomAccessSource.open(provider, request, lifetime) { true })
            assertFailsWith<IllegalStateException> { source.read(0, 20) }
            assertNotNull(source.failure)
        } finally { lifetime.cancel() }
    }

    @Test fun invalidProbeLengthsCannotAdvertiseRandomAccessSupport() = runTest {
        for (length in listOf(0L, 2L, 100L)) {
            val provider = object : MediaProvider by RecordingProvider(false) {
                override suspend fun streamTrackBytes(request: StreamRequest, rangeHeader: String?, headOnly: Boolean,
                    onResponse: suspend (ProviderMediaByteResponse) -> Unit, writeChunk: suspend (ByteArray, Int) -> Unit): Boolean {
                    assertTrue(headOnly)
                    onResponse(ProviderMediaByteResponse(206, "audio/wav", length, "bytes 0-0/100"))
                    return true
                }
            }
            val lifetime = Job()
            try { assertNull(NaviampProviderRandomAccessSource.open(provider, request, lifetime) { true }, "length=$length") }
            finally { lifetime.cancel() }
        }
    }

    @Test fun truncatedAndOversizedTransfersNeverCachePartialBlocksAndAReopenedSourceRecovers() = runTest {
        val bytes = ByteArray(300_000) { (it % 251).toByte() }
        var fault = "truncated"
        var bodyReads = 0
        val provider = object : MediaProvider by RecordingProvider(false) {
            override suspend fun streamTrackBytes(request: StreamRequest, rangeHeader: String?, headOnly: Boolean,
                onResponse: suspend (ProviderMediaByteResponse) -> Unit, writeChunk: suspend (ByteArray, Int) -> Unit): Boolean {
                val first = requireNotNull(rangeHeader).substringAfter('=').substringBefore('-').toInt()
                val last = rangeHeader.substringAfter('-').toInt()
                onResponse(ProviderMediaByteResponse(206, "audio/wav", (last-first+1).toLong(), "bytes $first-$last/${bytes.size}"))
                if (!headOnly) {
                    bodyReads++
                    val body = bytes.copyOfRange(first, last+1)
                    when (fault) {
                        "truncated" -> writeChunk(body, body.size/2)
                        "oversized" -> writeChunk(body + byteArrayOf(1), body.size+1)
                        else -> writeChunk(body, body.size)
                    }
                }
                return true
            }
        }
        val lifetime = Job()
        try {
            val failed = assertNotNull(NaviampProviderRandomAccessSource.open(provider, request, lifetime) { true })
            assertFailsWith<IllegalStateException> { failed.read(0, 20) }
            assertNotNull(failed.failure)
            fault = "oversized"
            assertFailsWith<IllegalStateException> { failed.read(0, 20) }
            assertEquals(2, bodyReads, "A failed partial block must not be cached")
            fault = "healthy"
            val recovered = assertNotNull(NaviampProviderRandomAccessSource.open(provider, request, lifetime) { true })
            assertContentEquals(bytes.copyOfRange(200_000, 200_040), recovered.read(200_000, 40))
            assertContentEquals(bytes.copyOfRange(0, 40), recovered.read(0, 40))
            assertNull(recovered.failure, "A fresh playback lease must not inherit an earlier transport failure")
        } finally { lifetime.cancel() }
    }

    @Test fun cachedBytesRemainRevocableAndCancellationIsNotATransportFailure() = runTest {
        var current = true
        val provider = object : MediaProvider by RecordingProvider(false) {
            override suspend fun streamTrackBytes(request: StreamRequest, rangeHeader: String?, headOnly: Boolean,
                onResponse: suspend (ProviderMediaByteResponse) -> Unit, writeChunk: suspend (ByteArray, Int) -> Unit): Boolean {
                val count = if (headOnly) 1 else 100
                onResponse(ProviderMediaByteResponse(206, "audio/wav", count.toLong(), "bytes 0-${count-1}/100"))
                if (!headOnly) writeChunk(ByteArray(100) { 7 }, 100)
                return true
            }
        }
        val lifetime = Job()
        try {
            val source = assertNotNull(NaviampProviderRandomAccessSource.open(provider, request, lifetime) { current })
            assertContentEquals(byteArrayOf(7), source.read(0, 1))
            lifetime.cancel()
            assertFailsWith<CancellationException> { source.read(0, 1) }
            assertNull(source.failure)
        } finally { lifetime.cancel() }
        val another = Job()
        try {
            val source = assertNotNull(NaviampProviderRandomAccessSource.open(provider, request, another) { current })
            source.read(0, 1)
            current = false
            assertFailsWith<IllegalStateException> { source.read(0, 1) }
        } finally { another.cancel() }
    }
}
