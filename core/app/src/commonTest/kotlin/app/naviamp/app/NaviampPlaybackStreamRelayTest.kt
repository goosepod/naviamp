package app.naviamp.app

import app.naviamp.domain.AudioCodec
import app.naviamp.domain.StreamQuality
import app.naviamp.domain.StreamRequest
import app.naviamp.domain.TrackId
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.ProviderMediaByteResponse
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.readFully
import io.ktor.utils.io.readUTF8Line
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NaviampPlaybackStreamRelayTest {
    private val request = StreamRequest(TrackId("private-track"), StreamQuality.Original)

    @Test fun startsDeliveringBeforeTheUpstreamCompletesAndForwardsRangesAndHead() = runTest {
        withContext(Dispatchers.Default) {
            coroutineScope {
                val finish = CompletableDeferred<Unit>()
                var observedRange: String? = null
                var observedHead = false
                val provider = provider { range, head, respond, write ->
                    observedRange = range; observedHead = head
                    respond(ProviderMediaByteResponse(if (range == null) 200 else 206, "audio/wav", 6, range?.let { "bytes 0-5/100" }))
                    if (!head) {
                        write("abc".encodeToByteArray(), 3)
                        finish.await()
                        write("def".encodeToByteArray(), 3)
                    }
                    true
                }
                val relay = NaviampPlaybackStreamRelay(this) { it === provider }
                try {
                    val url = relay.url(NaviampPlaybackStreamRelay.Slot.Current, provider, request)
                    assertFalse(url.contains("private-track"))
                    wire(url, range = "bytes=0-5") { code, headers, body ->
                        assertEquals(206, code)
                        assertEquals("bytes 0-5/100", headers["content-range"])
                        val prefix = ByteArray(3); body.readFully(prefix)
                        assertEquals("abc", prefix.decodeToString())
                        assertFalse(finish.isCompleted)
                        finish.complete(Unit)
                        val suffix = ByteArray(3); body.readFully(suffix)
                        assertEquals("def", suffix.decodeToString())
                    }
                    assertEquals("bytes=0-5", observedRange)
                    wire(url, method = "HEAD") { code, headers, _ ->
                        assertEquals(200, code); assertEquals("6", headers["content-length"])
                    }
                    assertTrue(observedHead)
                } finally { finish.complete(Unit); relay.close() }
            }
        }
    }

    @Test fun expectedOriginalFileGetsRandomAccessOnlyWhenTheServerSendsByteRanges() = runTest {
        withContext(Dispatchers.Default) {
            coroutineScope {
                val requested = StreamRequest(TrackId("private-track"), StreamQuality.Transcoded(AudioCodec.Mp3, 320),
                    expectsOriginalFile = true)
                var observed: StreamRequest? = null
                for ((serverSendsOriginal, transcodeEstablished) in listOf(true to false, false to true)) {
                    val provider = object : MediaProvider by RecordingProvider(false) {
                        override suspend fun streamTrackBytes(request: StreamRequest, rangeHeader: String?, headOnly: Boolean,
                            onResponse: suspend (ProviderMediaByteResponse) -> Unit, writeChunk: suspend (ByteArray, Int) -> Unit): Boolean {
                            observed = request
                            // A transcoding server ignores the range and answers 200 without Content-Range.
                            onResponse(if (serverSendsOriginal) ProviderMediaByteResponse(206, "audio/mpeg", 1, "bytes 0-0/1000", "bytes")
                                else ProviderMediaByteResponse(200, "audio/mpeg", null, null, "none"))
                            return true
                        }
                    }
                    val relay = NaviampPlaybackStreamRelay(this) { it === provider }
                    try {
                        val url = relay.url(NaviampPlaybackStreamRelay.Slot.Current, provider, requested)
                        assertEquals(serverSendsOriginal, relay.randomAccessSource(url) != null)
                        assertEquals(transcodeEstablished, relay.probeShowsLiveTranscode(url))
                        // The wire request keeps the requested format and bit rate.
                        assertEquals(requested, observed)
                    } finally { relay.close() }
                }
            }
        }
    }

    @Test fun repeatedPlaybackSharesAnOriginalFileButNeverAForwardedTranscode() = runTest {
        withContext(Dispatchers.Default) {
            coroutineScope {
                val provider = provider { _, _, _, _ -> true }
                val relay = NaviampPlaybackStreamRelay(this) { it === provider }
                try {
                    for ((quality, shared) in listOf(StreamQuality.Original to true, StreamQuality.Transcoded(AudioCodec.Mp3, 192) to false)) {
                        val playing = StreamRequest(TrackId("track"), quality, playbackId = "play-1")
                        val repeated = playing.copy(playbackId = "play-2")
                        val current = relay.url(NaviampPlaybackStreamRelay.Slot.Current, provider, playing)
                        val next = relay.url(NaviampPlaybackStreamRelay.Slot.PreparedNext, provider, repeated)
                        assertEquals(shared, current == next)
                        assertEquals(playing, relay.request(current))
                        assertEquals(if (shared) playing else repeated, relay.request(next))
                    }
                } finally { relay.close() }
            }
        }
    }

    @Test fun revokesOldCurrentStreamsAndPreparedLeasesWithoutRevokingPromotedPlayback() = runTest {
        withContext(Dispatchers.Default) {
            coroutineScope {
                var calls = 0
                val cancelled = CompletableDeferred<Unit>()
                val provider = provider { _, _, respond, write ->
                    calls++
                    respond(ProviderMediaByteResponse(200, "audio/wav", 100, null))
                    write(byteArrayOf(1), 1)
                    try { awaitCancellation() } finally { cancelled.complete(Unit) }
                }
                val relay = NaviampPlaybackStreamRelay(this) { it === provider }
                try {
                    val current = relay.url(NaviampPlaybackStreamRelay.Slot.Current, provider, request)
                    val next = relay.url(NaviampPlaybackStreamRelay.Slot.PreparedNext, provider, request.copy(trackId = TrackId("next")))
                    wire(current) { code, _, body ->
                        assertEquals(200, code); body.readFully(ByteArray(1))
                        assertEquals(next, relay.url(NaviampPlaybackStreamRelay.Slot.Current, provider, request.copy(trackId = TrackId("next"))))
                        withTimeout(3_000) { cancelled.await() }
                    }
                    relay.clearPrepared()
                    wire(current) { code, _, _ -> assertEquals(404, code) }
                    // Clearing prepared-next must retain the same lease after it becomes current.
                    assertEquals(next, relay.url(NaviampPlaybackStreamRelay.Slot.Current, provider, request.copy(trackId = TrackId("next"))))
                    assertEquals(1, calls)
                } finally { relay.close() }
            }
        }
    }

    @Test fun rejectsUnauthorizedRequestsAndSourceChangesBeforeContactingTheProvider() = runTest {
        withContext(Dispatchers.Default) {
            coroutineScope {
                var calls = 0
                var current = true
                val provider = provider { _, _, _, _ -> calls++; false }
                val relay = NaviampPlaybackStreamRelay(this) { current }
                try {
                    val url = relay.url(NaviampPlaybackStreamRelay.Slot.Current, provider, request)
                    wire(url + "wrong") { code, _, _ -> assertEquals(404, code) }
                    wire(url, host = "attacker.example") { code, _, _ -> assertEquals(404, code) }
                    wire(url, method = "POST") { code, _, _ -> assertEquals(405, code) }
                    wire(url, range = "bytes=1-2,3-4") { code, _, _ -> assertEquals(416, code) }
                    current = false
                    wire(url) { code, _, _ -> assertEquals(404, code) }
                    assertEquals(0, calls)
                    current = true
                    wire(url) { code, _, _ -> assertEquals(502, code) }
                    assertEquals(1, calls)
                } finally { relay.close() }
            }
        }
    }

    @Test fun validatesRangeBoundsAndRejectsHeaderInjection() {
        for (range in listOf("bytes=0-", "bytes=0-5", "bytes=-20")) assertTrue(validPlaybackByteRange(range))
        for (range in listOf("bytes=-0", "bytes=2-1", "bytes=9223372036854775808-", "bytes=0-1,2-3", "bytes=--1", "bytes=-", "items=1-2")) {
            assertFalse(validPlaybackByteRange(range), range)
        }
        assertFalse(safePlaybackHeader("audio/wav\r\nInjected: yes"))
        assertTrue(safePlaybackHeader("audio/flac"))
    }

    @Test fun aSpooledTranscodeIsDownloadedOnceAheadOfThePlayer() = runTest {
        withContext(Dispatchers.Default) {
            coroutineScope {
                val transcode = StreamRequest(TrackId("private-track"), StreamQuality.Transcoded(AudioCodec.Opus, 128))
                val audio = ByteArray(300_000) { (it % 199).toByte() }
                var downloads = 0
                val provider = provider { range, _, respond, write ->
                    downloads++
                    assertEquals(null, range)
                    respond(ProviderMediaByteResponse(200, "audio/ogg", null, null, "none"))
                    for (start in audio.indices step 50_000) write(audio.copyOfRange(start, start + 50_000), 50_000)
                    true
                }
                val file = MemoryRangeFile(0)
                val spool = NaviampPlaybackStreamSpool()
                val saved = async {
                    val length = spool.collect(file)
                    val committed = file.bytes.copyOf()
                    file.closed = true
                    spool.saved { offset, count -> committed.copyOfRange(offset.toInt(), minOf(offset.toInt() + count, committed.size)) }
                    length
                }
                val relay = NaviampPlaybackStreamRelay(this) { it === provider }
                try {
                    val url = relay.url(NaviampPlaybackStreamRelay.Slot.Current, provider, transcode, spool = { spool })
                    // Nothing has connected yet: the copy completes without a player pulling it.
                    assertEquals(audio.size.toLong(), withTimeout(5_000) { saved.await() })
                    assertContentEquals(audio, file.bytes)
                    repeat(2) {
                        // A range cannot be honoured for a stream of unknown length: it restarts at zero.
                        wire(url, range = if (it == 1) "bytes=1000-" else null) { code, headers, body ->
                            assertEquals(200, code)
                            assertEquals("audio/ogg", headers["content-type"])
                            assertEquals("none", headers["accept-ranges"])
                            assertEquals(null, headers["content-length"])
                            assertContentEquals(audio, body.readAll())
                        }
                    }
                    // A repeat reads the same download, so its reports must name that stream too.
                    val repeated = relay.url(NaviampPlaybackStreamRelay.Slot.PreparedNext, provider, transcode.copy(playbackId = "repeat"))
                    assertEquals(url, repeated)
                    assertEquals(transcode, relay.request(repeated))
                    assertEquals(1, downloads)
                } finally { relay.close() }
            }
        }
    }

    @Test fun aStreamCutOffByTheServerIsReportedAndACompleteOneIsNot() = runTest {
        withContext(Dispatchers.Default) {
            for (saved in listOf(true, false)) for (ending in listOf("complete", "failed", "short")) {
                coroutineScope {
                    val transcode = StreamRequest(TrackId("private-track"), StreamQuality.Transcoded(AudioCodec.Opus, 128))
                    val provider = provider { _, _, respond, write ->
                        respond(ProviderMediaByteResponse(200, "audio/ogg", null, null, "none"))
                        write("abcdef".encodeToByteArray(), 6)
                        if (ending == "failed") error("Request timeout has expired")
                        ending == "complete"
                    }
                    val spool = NaviampPlaybackStreamSpool()
                    val file = MemoryRangeFile(0)
                    val collected = async {
                        runCatching {
                            spool.collect(file)
                            spool.saved { offset, count -> file.bytes.copyOfRange(offset.toInt(), minOf(offset.toInt() + count, file.bytes.size)) }
                        }
                    }
                    val relay = NaviampPlaybackStreamRelay(this) { it === provider }
                    try {
                        val url = relay.url(NaviampPlaybackStreamRelay.Slot.Current, provider, transcode, spool = { spool.takeIf { saved } })
                        val interruption = relay.interruption(url)!!
                        assertFalse(interruption.isInterrupted)
                        wire(url) { code, _, body -> assertEquals(200, code); body.readAll() }
                        assertEquals(ending != "complete", interruption.isInterrupted, "saved=$saved $ending")
                        assertEquals(null, relay.interruption("http://127.0.0.1:1/playback/other"))
                    } finally { spool.abandon(); collected.await(); relay.close() }
                }
            }
        }
    }

    @Test fun aPlayerThatStopsReadingDoesNotReportACutOffStream() = runTest {
        withContext(Dispatchers.Default) {
            coroutineScope {
                val transcode = StreamRequest(TrackId("private-track"), StreamQuality.Transcoded(AudioCodec.Opus, 128))
                val left = CompletableDeferred<Unit>()
                val provider = provider { _, _, respond, write ->
                    respond(ProviderMediaByteResponse(200, "audio/ogg", null, null, "none"))
                    val chunk = ByteArray(65_536)
                    // Far more than the sockets buffer, but bounded: a platform that reports the
                    // closed connection late must not keep this test writing forever.
                    try {
                        repeat(512) { currentCoroutineContext().ensureActive(); write(chunk, chunk.size) }
                    } finally { left.complete(Unit) }
                    true
                }
                val relay = NaviampPlaybackStreamRelay(this) { it === provider }
                try {
                    val url = relay.url(NaviampPlaybackStreamRelay.Slot.Current, provider, transcode)
                    val interruption = relay.interruption(url)!!
                    wire(url) { code, _, body -> assertEquals(200, code); body.readFully(ByteArray(1_000)) }
                    withTimeout(5_000) { left.await() }
                    // The relay sees the failed write only after the provider has let go of it.
                    delay(200)
                    assertFalse(interruption.isInterrupted)
                } finally { relay.close() }
            }
        }
    }

    @Test fun anAdoptedStreamStaysUntilAnotherTrackStarts() = runTest {
        withContext(Dispatchers.Default) {
            coroutineScope {
                val provider = provider { _, _, respond, write ->
                    respond(ProviderMediaByteResponse(200, "audio/ogg", null, null, "none"))
                    write(byteArrayOf(1), 1)
                    true
                }
                val relay = NaviampPlaybackStreamRelay(this) { it === provider }
                suspend fun assertServes(url: String, code: Int) = wire(url) { actual, _, _ -> assertEquals(code, actual) }
                try {
                    val next = TrackId("next")
                    val prepared = relay.url(NaviampPlaybackStreamRelay.Slot.PreparedNext, provider,
                        StreamRequest(next, StreamQuality.Transcoded(AudioCodec.Opus, 128)))
                    assertFalse(relay.adoptPrepared(TrackId("other")))
                    assertTrue(relay.adoptPrepared(next))
                    relay.clearPrepared()
                    relay.clearCurrent(keepAdopted = true)
                    // Starting the same track again must not cut off the stream the engine continues with.
                    relay.releaseAdopted(startingTrackId = next)
                    assertServes(prepared, 200)
                    relay.releaseAdopted(startingTrackId = TrackId("other"))
                    assertServes(prepared, 404)
                } finally { relay.close() }
            }
        }
    }

    @Test fun aSpoolStillWaitingForItsFileIsAbandonedWhenPlaybackMovesOn() = runTest {
        withContext(Dispatchers.Default) {
            coroutineScope {
                val transcode = StreamRequest(TrackId("private-track"), StreamQuality.Transcoded(AudioCodec.Opus, 128))
                var downloads = 0
                val provider = provider { _, _, respond, write ->
                    downloads++
                    respond(ProviderMediaByteResponse(200, "audio/ogg", null, null, "none"))
                    write("abcdef".encodeToByteArray(), 6)
                    true
                }
                val spool = NaviampPlaybackStreamSpool()
                val asked = CompletableDeferred<Unit>()
                val relay = NaviampPlaybackStreamRelay(this) { it === provider }
                try {
                    relay.url(NaviampPlaybackStreamRelay.Slot.Current, provider, transcode, spool = { asked.complete(Unit); spool })
                    // The store is slow to open the file, and the track is skipped meanwhile.
                    withTimeout(5_000) { asked.await() }
                    relay.clearCurrent()
                    // The file opens late: its writer must not wait for a download that never starts.
                    val collected = async { runCatching { spool.collect(MemoryRangeFile(0)) } }
                    assertTrue(withTimeout(5_000) { collected.await() }.isFailure)
                    assertEquals(0, downloads)
                } finally { relay.close() }
            }
        }
    }

    @Test fun aTranscodeThatCannotBeSavedIsForwardedAsBefore() = runTest {
        withContext(Dispatchers.Default) {
            coroutineScope {
                val transcode = StreamRequest(TrackId("private-track"), StreamQuality.Transcoded(AudioCodec.Opus, 128))
                var downloads = 0
                val provider = provider { _, _, respond, write ->
                    downloads++
                    respond(ProviderMediaByteResponse(if (downloads == 3) 503 else 200, "audio/ogg", null, null, "none"))
                    write("abcdef".encodeToByteArray(), 6)
                    true
                }
                val relay = NaviampPlaybackStreamRelay(this) { it === provider }
                try {
                    // The store opened no file, for example because a copy already exists.
                    val unsaved = NaviampPlaybackStreamSpool().also { it.abandon() }
                    val url = relay.url(NaviampPlaybackStreamRelay.Slot.Current, provider, transcode, spool = { unsaved })
                    wire(url) { code, _, body -> assertEquals(200, code); assertEquals("abcdef", body.readAll().decodeToString()) }
                    assertEquals(1, downloads, "Nothing is downloaded until the player asks")
                    // No collector at all.
                    relay.clearCurrent()
                    val plain = relay.url(NaviampPlaybackStreamRelay.Slot.Current, provider, transcode)
                    wire(plain) { code, _, body -> assertEquals(200, code); assertEquals("abcdef", body.readAll().decodeToString()) }
                    assertEquals(2, downloads)
                    // A server error reaches the player as that status, and nothing is saved.
                    relay.clearCurrent()
                    val spool = NaviampPlaybackStreamSpool()
                    val collected = async { runCatching { spool.collect(MemoryRangeFile(0)) } }
                    val failing = relay.url(NaviampPlaybackStreamRelay.Slot.Current, provider, transcode, spool = { spool })
                    wire(failing) { code, _, _ -> assertEquals(503, code) }
                    assertTrue(withTimeout(5_000) { collected.await() }.isFailure)
                } finally { relay.close() }
            }
        }
    }

    private suspend fun ByteReadChannel.readAll(): ByteArray {
        var all = ByteArray(0)
        val buffer = ByteArray(16_384)
        while (true) {
            val read = readAvailable(buffer, 0, buffer.size)
            if (read < 0) return all
            all += buffer.copyOf(read)
        }
    }

    private fun provider(stream: suspend (String?, Boolean, suspend (ProviderMediaByteResponse) -> Unit, suspend (ByteArray, Int) -> Unit) -> Boolean) =
        object : MediaProvider by RecordingProvider(false) {
            override suspend fun streamTrackBytes(request: StreamRequest, rangeHeader: String?, headOnly: Boolean,
                onResponse: suspend (ProviderMediaByteResponse) -> Unit, writeChunk: suspend (ByteArray, Int) -> Unit): Boolean =
                stream(rangeHeader, headOnly, onResponse, writeChunk)
        }

    private suspend fun wire(url: String, method: String = "GET", range: String? = null, host: String? = null,
        receive: suspend (Int, Map<String, String>, ByteReadChannel) -> Unit) = withTimeout(5_000) {
        val authority = url.removePrefix("http://").substringBefore('/')
        val path = url.removePrefix("http://$authority")
        val manager = SelectorManager(Dispatchers.Default)
        try {
            val socket = aSocket(manager).tcp().connect("127.0.0.1", authority.substringAfter(':').toInt())
            try {
                socket.openWriteChannel(autoFlush = true).apply {
                    writeStringUtf8("$method $path HTTP/1.1\r\nHost: ${host ?: authority}\r\n" +
                        (range?.let { "Range: $it\r\n" } ?: "") + "\r\n")
                    flush()
                }
                val input = socket.openReadChannel()
                val code = input.readUTF8Line()!!.split(' ')[1].toInt()
                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = input.readUTF8Line()!!
                    if (line.isEmpty()) break
                    headers[line.substringBefore(':').lowercase()] = line.substringAfter(':').trim()
                }
                receive(code, headers, input)
            } finally { socket.close() }
        } finally { manager.close() }
    }
}
