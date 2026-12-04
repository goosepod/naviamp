package app.naviamp.desktop.playback.bass

import app.naviamp.domain.playback.CoreBassPlaybackEngine
import app.naviamp.domain.playback.PlaybackProgress
import app.naviamp.domain.playback.PlaybackRequest
import app.naviamp.domain.playback.PlaybackState
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Real BASS acceptance for a start position beyond the downloaded audio, from a server that
 * ignores byte ranges and sends the original file slowly. Reaching 90 s takes longer than a
 * fixed eight-second retry window, so the seek must wait while the download advances.
 */
class DesktopSlowRangeIgnoringSeekIntegrationTest {
    @Test fun startSeekBeyondTheDownloadedAudioWaitsForASlowRangeIgnoringServer() {
        assumeTrue("A real output device is required for the moving native-clock probe",
            System.getProperty("naviamp.bass.test.outputDevice") != "0")
        val wave = silentWave(seconds = 100)
        val ranges = mutableListOf<String?>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val executor = Executors.newCachedThreadPool { work -> Thread(work, "slow-seek-fixture").apply { isDaemon = true } }
        server.executor = executor
        server.createContext("/original.wav") { exchange ->
            ranges += exchange.requestHeaders.getFirst("Range")
            // Ignore any Range header: answer 200 with the whole file, throttled to about 64 KB/s.
            exchange.responseHeaders.add("Content-Type", "audio/wav")
            exchange.sendResponseHeaders(200, wave.size.toLong())
            runCatching {
                exchange.responseBody.use { body ->
                    var offset = 0
                    while (offset < wave.size) {
                        val count = minOf(ThrottleChunkBytes, wave.size - offset)
                        body.write(wave, offset, count)
                        body.flush()
                        offset += count
                        Thread.sleep(ThrottleChunkDelayMillis)
                    }
                }
            }
            exchange.close()
        }
        server.start()
        val engine = CoreBassPlaybackEngine(
            Result.success(DesktopBassAudioBackend(DesktopBassJniBinding.load().getOrThrow())),
            DesktopBassPlaybackEngineRuntime(),
        )
        try {
            runBlocking {
                val state = MutableStateFlow<PlaybackState>(PlaybackState.Idle)
                val progress = MutableStateFlow(PlaybackProgress.Unknown)
                engine.setVolume(0)
                val startedAt = System.nanoTime()
                engine.play(this, PlaybackRequest(
                    url = "http://127.0.0.1:${server.address.port}/original.wav",
                    startPositionSeconds = 90.0,
                ), { state.value = it }, { progress.value = it })
                try {
                    withTimeout(40_000) {
                        combine(state, progress) { current, clock ->
                            check(current !is PlaybackState.Error) { "Start seek failed: $current" }
                            current to clock
                        }.first { (current, clock) -> current == PlaybackState.Playing && (clock.positionSeconds ?: 0.0) >= 89.5 }
                    }
                } finally {
                    engine.stop()
                }
                val waitedSeconds = (System.nanoTime() - startedAt) / 1e9
                // The fixture must actually exceed the old fixed eight-second window.
                assertTrue(waitedSeconds > 8.0, "Fixture delivered 90 s of audio too fast: ${waitedSeconds}s")
                assertTrue((progress.value.positionSeconds ?: 0.0) < 95.0, "Playback did not start near 90 s: ${progress.value}")
            }
        } finally {
            engine.release()
            server.stop(0)
            executor.shutdownNow()
        }
    }

    private fun silentWave(seconds: Int): ByteArray {
        val sampleRate = 8_000
        val dataSize = sampleRate * seconds
        return ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".encodeToByteArray()); putInt(36 + dataSize); put("WAVE".encodeToByteArray())
            put("fmt ".encodeToByteArray()); putInt(16); putShort(1); putShort(1)
            putInt(sampleRate); putInt(sampleRate); putShort(1); putShort(8)
            put("data".encodeToByteArray()); putInt(dataSize)
            repeat(dataSize) { put(0x80.toByte()) }
        }.array()
    }

    private companion object {
        const val ThrottleChunkBytes = 8_192
        const val ThrottleChunkDelayMillis = 125L
    }
}
