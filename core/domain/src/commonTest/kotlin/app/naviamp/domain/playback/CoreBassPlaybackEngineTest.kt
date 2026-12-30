package app.naviamp.domain.playback

import app.naviamp.domain.bass.BassFilePosition
import app.naviamp.domain.bass.BassAudioBackend
import app.naviamp.domain.bass.BassActiveState
import app.naviamp.domain.bass.BassPlaybackBufferPolicy
import app.naviamp.domain.bass.BassStreamHandle
import app.naviamp.domain.settings.SampleRateConverter
import app.naviamp.domain.settings.SampleRateMatching
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertNull

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class CoreBassPlaybackEngineTest {
    @Test fun authenticatedSourceFailureCannotBeMisclassifiedAsANativeCodecFailure() = runTest {
        for (failedTransport in listOf(true, false)) {
            val source = object : PlaybackRandomAccessSource {
                override val lengthBytes = 1_000L
                override val failure = if (failedTransport) IllegalStateException("Authenticated range failed") else null
                override suspend fun read(offset: Long, count: Int) = byteArrayOf()
            }
            val backend = object : BassAudioBackend by RecordingPlaybackBackend() {
                override val lastErrorCode = 41
                override fun createRandomAccessStream(source: PlaybackRandomAccessSource, decode: Boolean): Result<BassStreamHandle> =
                    Result.failure(IllegalStateException("Native decoder could not open the source"))
            }
            val engine = CoreBassPlaybackEngine(Result.success(backend), FakeBassPlaybackEngineRuntime)
            val states = mutableListOf<PlaybackState>()
            try {
                engine.play(this, PlaybackRequest("http://127.0.0.1/fixture", randomAccess = source), states::add, {})
                advanceUntilIdle()
                val error = states.last() as PlaybackState.Error
                if (failedTransport) {
                    assertEquals("Authenticated range failed", error.message)
                    assertNull(error.reason, "A failed range must not trigger codec/transcode recovery")
                } else assertEquals(PlaybackFailureReason.UnsupportedFormat, error.reason)
                assertFalse(PlaybackState.Playing in states || PlaybackState.Finished in states)
            } finally { engine.release() }
        }
    }

    @Test
    fun mixerFreeBackendRetainsDirectPlaybackAndOnlyAdvertisesAvailableFeatures() = runTest {
        val backend = RecordingPlaybackBackend()
        val engine = CoreBassPlaybackEngine(Result.success(backend), FakeBassPlaybackEngineRuntime)
        assertFalse(engine.supportsGapless)
        assertFalse(engine.supportsCrossfade)
        assertFalse(engine.supportsStereoDownmix)
        assertTrue(engine.supportsReplayGain)
        assertTrue(engine.supportsEqualizer)
        val states = mutableListOf<PlaybackState>()
        engine.play(this, PlaybackRequest("file:///fixture.wav"), states::add, {})
        advanceUntilIdle()
        assertTrue(PlaybackState.Playing in states)
        assertTrue(PlaybackState.Finished in states)
        assertEquals(1, backend.playCalls)
        engine.release()
        assertEquals(listOf(BassStreamHandle(41)), backend.releasedHandles)
    }

    @Test
    fun failedAuthenticatedReadsNeverPublishFinishedFromSyncOrPolling() = runTest {
        for (sync in listOf(false, true)) {
            var transportFailure: Throwable? = null
            val source = object : PlaybackRandomAccessSource {
                override val lengthBytes = 1_000L
                override val failure: Throwable? get() = transportFailure
                override suspend fun read(offset: Long, count: Int) = byteArrayOf()
            }
            val delegate = RecordingPlaybackBackend(emitEndSync = sync)
            val backend = object : BassAudioBackend by delegate {
                override fun createRandomAccessStream(source: PlaybackRandomAccessSource, decode: Boolean) =
                    delegate.createFileStream("fixture")
                override fun setEndSync(stream: BassStreamHandle, callback: (BassStreamHandle) -> Unit) =
                    delegate.setEndSync(stream) { channel ->
                        transportFailure = IllegalStateException("Authenticated range failed")
                        callback(channel)
                    }
                override fun activeState(stream: BassStreamHandle): Int = delegate.activeState(stream).also {
                    if (!sync && it == BassActiveState.Stopped) transportFailure = IllegalStateException("Authenticated range failed")
                }
            }
            val engine = CoreBassPlaybackEngine(Result.success(backend), FakeBassPlaybackEngineRuntime)
            val states = mutableListOf<PlaybackState>()
            engine.play(this, PlaybackRequest("http://127.0.0.1/fixture", randomAccess = source), states::add, {})
            advanceUntilIdle()
            assertTrue(states.any { it is PlaybackState.Error && it.message == "Authenticated range failed" })
            assertFalse(PlaybackState.Finished in states)
            engine.release()
        }
    }

    @Test
    fun classifiesUnstreamableNativeUrlFailuresForCoreRecovery() = runTest {
        val engine = CoreBassPlaybackEngine(
            backendResult = Result.success(UnstreamableUrlPlaybackBackend()),
            runtime = FakeBassPlaybackEngineRuntime,
        )
        val states = mutableListOf<PlaybackState>()

        engine.play(
            scope = this,
            request = PlaybackRequest(url = "https://example.test/sample.m4a", mediaId = "sample"),
            onStateChanged = states::add,
            onProgressChanged = {},
        )
        advanceUntilIdle()

        assertEquals(
            PlaybackFailureReason.UnstreamableNetworkSource,
            (states.last() as PlaybackState.Error).reason,
        )
    }

    @Test
    fun truncatedDownloadsNeverPublishFinishedFromSyncOrPolling() = runTest {
        for (endSync in listOf(false, true)) {
            val backend = RecordingPlaybackBackend(truncatedDownload = true, emitEndSync = endSync)
            val engine = CoreBassPlaybackEngine(Result.success(backend), FakeBassPlaybackEngineRuntime)
            val states = mutableListOf<PlaybackState>()
            engine.play(this, PlaybackRequest(url = "file:///fixture.wav"), states::add, {})
            advanceUntilIdle()
            assertTrue(states.any { it is PlaybackState.Error })
            assertFalse(PlaybackState.Finished in states)
            engine.release()
        }
    }

    @Test
    fun liveEndNeverAdvancesTheQueueEvenWithoutByteCounters() = runTest {
        for (endSync in listOf(false, true)) {
            val backend = RecordingPlaybackBackend(emitEndSync = endSync)
            val engine = CoreBassPlaybackEngine(Result.success(backend), FakeBassPlaybackEngineRuntime)
            val states = mutableListOf<PlaybackState>()
            engine.play(this, PlaybackRequest(url = "file:///fixture.wav", isLive = true), states::add, {})
            advanceUntilIdle()
            assertTrue(states.any { it is PlaybackState.Error })
            assertFalse(PlaybackState.Finished in states)
            engine.stop()
            assertEquals(PlaybackState.Stopped, states.last())
            engine.release()
        }
    }

    @Test
    fun aCutOffStreamOfUnknownLengthNeverAdvancesTheQueue() = runTest {
        for (endSync in listOf(false, true)) for (cutOff in listOf(true, false)) {
            val backend = RecordingPlaybackBackend(emitEndSync = endSync)
            val engine = CoreBassPlaybackEngine(Result.success(backend), FakeBassPlaybackEngineRuntime)
            val states = mutableListOf<PlaybackState>()
            val interruption = object : PlaybackStreamInterruption { override val isInterrupted = cutOff }
            engine.play(this, PlaybackRequest(url = "file:///fixture.wav", interruption = interruption), states::add, {})
            advanceUntilIdle()
            assertEquals(cutOff, states.any { it is PlaybackState.Error })
            assertEquals(!cutOff, PlaybackState.Finished in states)
            engine.release()
        }
    }

    @Test
    fun aCutOffTrackDoesNotHandOverToThePreparedNextOne() = runTest {
        for (cutOff in listOf(true, false)) {
            val backend = MixerPlaybackBackend()
            val engine = CoreBassPlaybackEngine(Result.success(backend), FakeBassPlaybackEngineRuntime)
            val states = mutableListOf<PlaybackState>()
            engine.play(this, PlaybackRequest(url = "https://one", mediaId = "one", interruption = Interruption(cutOff)), states::add, {})
            runCurrent()
            engine.prepareNext(PlaybackRequest(url = "https://two", mediaId = "two"))
            val prepared = backend.sources.getValue("https://two")
            backend.end("https://one")
            // The mixer may play on, so its polling has no end to wait for.
            advanceTimeBy(3_000)
            assertEquals(cutOff, states.last() is PlaybackState.Error)
            assertEquals(cutOff, prepared in backend.released, "A prepared track must not play on behind an error")
            engine.release()
        }
    }

    @Test
    fun anAdoptedTrackIsCheckedAgainstTheStreamThatWasPrepared() = runTest {
        for (cutOff in listOf(true, false)) {
            val backend = MixerPlaybackBackend()
            val engine = CoreBassPlaybackEngine(Result.success(backend), FakeBassPlaybackEngineRuntime)
            engine.play(this, PlaybackRequest(url = "https://one", mediaId = "one"), {}, {})
            runCurrent()
            engine.prepareNext(PlaybackRequest(url = "https://two", mediaId = "two", interruption = Interruption(cutOff)))
            backend.end("https://one")
            // The mixer may play on, so its polling has no end to wait for.
            advanceTimeBy(3_000)
            // As when the network, and so the quality, changed since the track was prepared.
            val states = mutableListOf<PlaybackState>()
            engine.play(this, PlaybackRequest(url = "https://two-other-quality", mediaId = "two", interruption = Interruption(!cutOff)), states::add, {})
            runCurrent()
            assertFalse("https://two-other-quality" in backend.sources, "The prepared stream plays on")
            backend.end("https://two")
            // The mixer may play on, so its polling has no end to wait for.
            advanceTimeBy(3_000)
            assertEquals(cutOff, states.last() is PlaybackState.Error)
            assertEquals(!cutOff, PlaybackState.Finished in states)
            engine.release()
        }
    }

    @Test
    fun finiteSourcesWithoutCountersStillCompleteNormally() = runTest {
        for (endSync in listOf(false, true)) {
            val backend = RecordingPlaybackBackend(emitEndSync = endSync)
            val engine = CoreBassPlaybackEngine(Result.success(backend), FakeBassPlaybackEngineRuntime)
            val states = mutableListOf<PlaybackState>()
            engine.play(this, PlaybackRequest(url = "file:///fixture.wav"), states::add, {})
            advanceUntilIdle()
            assertTrue(PlaybackState.Finished in states)
            assertFalse(states.any { it is PlaybackState.Error })
            engine.release()
        }
    }

    @Test
    fun stopPublishesStoppedStateAndUnknownProgress() = runTest {
        val engine = CoreBassPlaybackEngine(
            backendResult = Result.failure(IllegalStateException("BASS unavailable")),
            runtime = FakeBassPlaybackEngineRuntime,
        )
        val states = mutableListOf<PlaybackState>()
        val progress = mutableListOf<PlaybackProgress>()
        engine.play(
            scope = this,
            request = PlaybackRequest(url = "file:///track.flac", mediaId = "track-1"),
            onStateChanged = states::add,
            onProgressChanged = progress::add,
        )
        states.clear()
        progress.clear()

        engine.stop()

        assertEquals(listOf<PlaybackState>(PlaybackState.Stopped), states)
        assertEquals(listOf(PlaybackProgress.Unknown), progress)
    }

    @Test
    fun outputFadeScalesTheUserVolumeAndCarriesIntoTheNextTrack() = runTest {
        val backend = SteadyPlaybackBackend()
        val engine = CoreBassPlaybackEngine(
            backendResult = Result.success(backend),
            runtime = FakeBassPlaybackEngineRuntime,
        )
        engine.setVolume(50)
        val states = mutableListOf<PlaybackState>()
        engine.play(this, PlaybackRequest(url = "file:///music/one.flac", mediaId = "one"), states::add, {})
        runCurrent()
        assertEquals(0.5f, backend.volumes.lastOrNull(), states.toString())

        engine.setOutputFadeFactor(0.5f)
        assertEquals(0.25f, backend.volumes.last())
        engine.setVolume(80)
        assertEquals(0.4f, backend.volumes.last())

        engine.play(this, PlaybackRequest(url = "file:///music/two.flac", mediaId = "two"), {}, {})
        runCurrent()
        assertEquals(0.4f, backend.volumes.last())

        engine.setOutputFadeFactor(1f)
        assertEquals(0.8f, backend.volumes.last())
        engine.stop()
    }

    @Test
    fun releaseFreesTheNativeBackendOnlyOnce() {
        val backend = RecordingReleaseBackend()
        val engine = CoreBassPlaybackEngine(
            backendResult = Result.success(backend),
            runtime = FakeBassPlaybackEngineRuntime,
        )

        engine.release()
        engine.release()

        assertEquals(1, backend.freeCalls)
    }

    @Test
    fun runsPlaybackLifecycleAgainstANativeFreeBackend() = runTest {
        val backend = RecordingPlaybackBackend()
        val engine = CoreBassPlaybackEngine(
            backendResult = Result.success(backend),
            runtime = FakeBassPlaybackEngineRuntime,
        )
        val states = mutableListOf<PlaybackState>()

        engine.play(
            scope = this,
            request = PlaybackRequest(url = "file:///music/track.flac", mediaId = "track-1"),
            onStateChanged = states::add,
            onProgressChanged = {},
        )
        advanceUntilIdle()

        assertTrue(PlaybackState.Loading in states)
        assertTrue(PlaybackState.Playing in states)
        assertTrue(PlaybackState.Finished in states)
        assertEquals("/music/track.flac", backend.openedPath)
        assertEquals(BassPlaybackBufferPolicy(), backend.bufferPolicy)
        assertEquals(1, backend.playCalls)
        assertTrue(backend.releasedHandles.contains(BassStreamHandle(41)))
    }

    @Test
    fun reportsWhenProviderPlaybackSwitchesToDownloadedFallback() = runTest {
        val backend = RecordingPlaybackBackend()
        val engine = CoreBassPlaybackEngine(
            backendResult = Result.success(backend),
            runtime = FakeBassPlaybackEngineRuntime,
        )
        var fallbackNotifications = 0
        engine.setDownloadFallbackListener { fallbackNotifications += 1 }

        engine.play(
            scope = this,
            request = PlaybackRequest(
                url = "https://offline.example/track.flac",
                fallbackUrl = "file:///downloads/track.opus",
                mediaId = "track-1",
            ),
            onStateChanged = {},
            onProgressChanged = {},
        )
        advanceUntilIdle()

        assertEquals(1, fallbackNotifications)
        assertEquals("/downloads/track.opus", backend.openedPath)
    }

    @Test
    fun diagnosticsReportSampleRatePolicyAndActiveOutput() = runTest {
        val backend = RecordingPlaybackBackend()
        val engine = CoreBassPlaybackEngine(
            backendResult = Result.success(backend),
            runtime = FakeBassPlaybackEngineRuntime,
        )
        engine.setSampleRateConverter(SampleRateConverter.Sinc64)
        engine.setSampleRateMatching(SampleRateMatching.Strict)

        engine.play(
            scope = this,
            request = PlaybackRequest(
                url = "file:///music/hi-res.flac",
                mediaId = "track-hi-res",
                samplingRateHz = 96_000,
            ),
            onStateChanged = {},
            onProgressChanged = {},
        )
        advanceUntilIdle()

        val diagnostics = engine.statsRows().toMap()
        assertEquals("Strict", diagnostics["Sample-rate matching"])
        assertEquals("64 point sinc (BASS quality 4)", diagnostics["Sample-rate converter"])
        assertEquals("96 kHz (96000 Hz)", diagnostics["Track source sample rate"])
        assertEquals("96 kHz (96000 Hz)", diagnostics["Requested output sample rate"])
        assertEquals("96 kHz (96000 Hz)", diagnostics["Active output sample rate"])
        assertEquals(96_000, backend.initializedSampleRateHz)
        assertEquals(4, backend.sampleRateConverterQuality)
    }

    @Test
    fun diagnosticsNeverRetainPlaybackRequestValues() = runTest {
        val engine = CoreBassPlaybackEngine(
            backendResult = Result.failure(IllegalStateException("BASS unavailable")),
            runtime = FakeBassPlaybackEngineRuntime,
        )
        val syntheticUsername = "diagnostic-user"
        val syntheticToken = "synthetic-token-value"
        val syntheticSalt = "synthetic-salt-value"

        engine.play(
            scope = this,
            request = PlaybackRequest(
                url = "https://embedded-user:embedded-password@example.test/rest/stream.view" +
                    "?u=$syntheticUsername&t=$syntheticToken&s=$syntheticSalt&id=track-123" +
                    "#synthetic-fragment-secret",
                mediaId = "track-123",
            ),
            onStateChanged = {},
            onProgressChanged = {},
        )

        val lastRequest = engine.statsRows().toMap().getValue("Last request")
        assertEquals(
            "https://<redacted>@example.test/rest/stream.view" +
                "?u=<redacted>&t=<redacted>&s=<redacted>&id=<redacted>#<redacted>",
            lastRequest,
        )
        listOf(
            syntheticUsername,
            syntheticToken,
            syntheticSalt,
            "embedded-user",
            "embedded-password",
            "track-123",
            "synthetic-fragment-secret",
        ).forEach { secret ->
            assertFalse(secret in lastRequest)
        }
    }
}

private object FakeBassPlaybackEngineRuntime : BassPlaybackEngineRuntime {
    override val workContext: CoroutineContext = EmptyCoroutineContext

    override fun localFilePath(url: String): String? =
        url.removePrefix("file://").takeIf { url.startsWith("file://") }

    override fun nowEpochMillis(): Long = 1_000L

    override fun <T> withPreparedPlaybackLock(block: () -> T): T = block()
}

private class UnstreamableUrlPlaybackBackend : BassAudioBackend {
    override val lastErrorCode: Int = 47

    override fun init(): Result<Unit> = Result.success(Unit)
    override fun configurePlaybackBuffers(policy: BassPlaybackBufferPolicy): Result<Unit> = Result.success(Unit)
    override fun configureInternetStreams(): Result<Unit> = Result.success(Unit)
    override fun free(): Result<Unit> = Result.success(Unit)
    override fun createUrlStream(url: String): Result<BassStreamHandle> =
        Result.failure(IllegalStateException("BASS URL stream creation failed: unstreamable file"))
    override fun createFileDecodeStream(path: String): Result<BassStreamHandle> = error("Not used")
    override fun createUrlDecodeStream(url: String): Result<BassStreamHandle> = error("Not used")
    override fun lengthBytes(stream: BassStreamHandle): Long? = null
    override fun readFloatData(stream: BassStreamHandle, buffer: FloatArray): Result<Int> = Result.success(0)
    override fun freeStream(stream: BassStreamHandle): Result<Unit> = Result.success(Unit)
}

private class RecordingReleaseBackend : BassAudioBackend {
    var freeCalls = 0

    override fun free(): Result<Unit> {
        freeCalls += 1
        return Result.success(Unit)
    }

    override fun createFileDecodeStream(path: String): Result<BassStreamHandle> = error("Not used")
    override fun createUrlDecodeStream(url: String): Result<BassStreamHandle> = error("Not used")
    override fun lengthBytes(stream: BassStreamHandle): Long? = error("Not used")
    override fun readFloatData(stream: BassStreamHandle, buffer: FloatArray): Result<Int> = error("Not used")
    override fun freeStream(stream: BassStreamHandle): Result<Unit> = error("Not used")
}

private class RecordingPlaybackBackend(
    private val truncatedDownload: Boolean = false,
    private val emitEndSync: Boolean = false,
) : BassAudioBackend {
    private var endCallback: ((BassStreamHandle) -> Unit)? = null
    override fun setEndSync(stream: BassStreamHandle, callback: (BassStreamHandle) -> Unit): Result<Int> {
        endCallback = callback
        return Result.success(1)
    }
    override fun filePosition(stream: BassStreamHandle, position: BassFilePosition): Long? =
        if (!truncatedDownload) null else when (position) {
            BassFilePosition.Download -> 128L
            BassFilePosition.End -> 1000L
            BassFilePosition.Size -> 1044L
            BassFilePosition.Start -> 44L
            BassFilePosition.Connected -> 0L
            BassFilePosition.Current -> 64L
        }

    var openedPath: String? = null
    var bufferPolicy: BassPlaybackBufferPolicy? = null
    var playCalls: Int = 0
    var initializedSampleRateHz: Int? = null
    var sampleRateConverterQuality: Int? = null
    val releasedHandles = mutableListOf<BassStreamHandle>()
    private var activeStateCalls: Int = 0

    override fun init(): Result<Unit> = Result.success(Unit)

    override fun init(deviceId: String?): Result<Unit> = Result.success(Unit)

    override fun init(deviceId: String?, sampleRateHz: Int): Result<Unit> {
        initializedSampleRateHz = sampleRateHz
        return Result.success(Unit)
    }

    override fun configurePlaybackBuffers(policy: BassPlaybackBufferPolicy): Result<Unit> {
        bufferPolicy = policy
        return Result.success(Unit)
    }

    override fun configureInternetStreams(): Result<Unit> = Result.success(Unit)

    override fun setSampleRateConverterQuality(quality: Int): Result<Unit> {
        sampleRateConverterQuality = quality
        return Result.success(Unit)
    }

    override fun createFileStream(path: String): Result<BassStreamHandle> {
        openedPath = path
        return Result.success(BassStreamHandle(41))
    }

    override fun createFileDecodeStream(path: String): Result<BassStreamHandle> =
        Result.success(BassStreamHandle(42))

    override fun createUrlDecodeStream(url: String): Result<BassStreamHandle> =
        Result.success(BassStreamHandle(42))

    override fun play(stream: BassStreamHandle): Result<Unit> {
        playCalls += 1
        return Result.success(Unit)
    }

    override fun stop(stream: BassStreamHandle): Result<Unit> = Result.success(Unit)

    override fun activeState(stream: BassStreamHandle): Int {
        if (activeStateCalls++ == 0) return BassActiveState.Playing
        if (emitEndSync) endCallback?.invoke(stream)
        return BassActiveState.Stopped
    }

    override fun setVolume(stream: BassStreamHandle, volume: Float): Result<Unit> = Result.success(Unit)

    override fun positionSeconds(stream: BassStreamHandle): Double = activeStateCalls.toDouble()

    override fun audiblePositionSeconds(
        playbackStream: BassStreamHandle,
        sourceStream: BassStreamHandle,
    ): Double = positionSeconds(sourceStream)

    override fun durationSeconds(stream: BassStreamHandle): Double = 2.0

    override fun lengthBytes(stream: BassStreamHandle): Long = 0L

    override fun readFloatData(stream: BassStreamHandle, buffer: FloatArray): Result<Int> =
        Result.success(0)

    override fun freeStream(stream: BassStreamHandle): Result<Unit> {
        releasedHandles += stream
        return Result.success(Unit)
    }
}

private class Interruption(override val isInterrupted: Boolean) : PlaybackStreamInterruption

/** A mixer whose sources play until [end] is called for their URL. */
private class MixerPlaybackBackend : BassAudioBackend {
    override val supportsMixer = true
    val sources = mutableMapOf<String, BassStreamHandle>()
    val released = mutableListOf<BassStreamHandle>()
    private val ended = mutableSetOf<BassStreamHandle>()
    private val endCallbacks = mutableMapOf<BassStreamHandle, (BassStreamHandle) -> Unit>()
    private var nextHandle = 100
    fun end(url: String) {
        val source = sources.getValue(url)
        ended += source
        endCallbacks[source]?.invoke(source)
    }
    override fun init(): Result<Unit> = Result.success(Unit)
    override fun createFileDecodeStream(path: String): Result<BassStreamHandle> = error("Not used")
    override fun setSampleRateConverterQuality(quality: Int): Result<Unit> = Result.success(Unit)
    override fun createUrlDecodeStream(url: String): Result<BassStreamHandle> =
        Result.success(BassStreamHandle(nextHandle++).also { sources[url] = it })
    override fun channelInfo(stream: BassStreamHandle): Result<app.naviamp.domain.bass.BassStreamInfo> =
        Result.success(app.naviamp.domain.bass.BassStreamInfo(44_100, 2))
    override fun createMixer(frequency: Int, channels: Int, queueSources: Boolean): Result<BassStreamHandle> =
        Result.success(BassStreamHandle(1))
    override fun addMixerChannel(mixer: BassStreamHandle, stream: BassStreamHandle): Result<Unit> = Result.success(Unit)
    override fun removeMixerChannel(stream: BassStreamHandle): Result<Unit> = Result.success(Unit)
    override fun setEndSync(stream: BassStreamHandle, callback: (BassStreamHandle) -> Unit): Result<Int> {
        endCallbacks[stream] = callback
        return Result.success(1)
    }
    override fun play(stream: BassStreamHandle): Result<Unit> = Result.success(Unit)
    override fun stop(stream: BassStreamHandle): Result<Unit> = Result.success(Unit)
    override fun activeState(stream: BassStreamHandle): Int =
        if (stream in ended || (stream.value == 1 && ended.size == sources.size)) BassActiveState.Stopped else BassActiveState.Playing
    override fun setVolume(stream: BassStreamHandle, volume: Float): Result<Unit> = Result.success(Unit)
    override fun positionSeconds(stream: BassStreamHandle): Double = 1.0
    override fun durationSeconds(stream: BassStreamHandle): Double = 180.0
    override fun lengthBytes(stream: BassStreamHandle): Long? = null
    override fun readFloatData(stream: BassStreamHandle, buffer: FloatArray): Result<Int> = Result.success(0)
    override fun freeStream(stream: BassStreamHandle): Result<Unit> {
        released += stream
        return Result.success(Unit)
    }
}

private class SteadyPlaybackBackend : BassAudioBackend {
    val volumes = mutableListOf<Float>()
    override fun init(): Result<Unit> = Result.success(Unit)
    override fun init(deviceId: String?): Result<Unit> = Result.success(Unit)
    override fun init(deviceId: String?, sampleRateHz: Int): Result<Unit> = Result.success(Unit)
    override fun configurePlaybackBuffers(policy: BassPlaybackBufferPolicy): Result<Unit> = Result.success(Unit)
    override fun configureInternetStreams(): Result<Unit> = Result.success(Unit)
    override fun setSampleRateConverterQuality(quality: Int): Result<Unit> = Result.success(Unit)
    override fun createFileStream(path: String): Result<BassStreamHandle> = Result.success(BassStreamHandle(41))
    override fun createFileDecodeStream(path: String): Result<BassStreamHandle> = Result.success(BassStreamHandle(42))
    override fun createUrlDecodeStream(url: String): Result<BassStreamHandle> = Result.success(BassStreamHandle(42))
    override fun play(stream: BassStreamHandle): Result<Unit> = Result.success(Unit)
    override fun stop(stream: BassStreamHandle): Result<Unit> = Result.success(Unit)
    override fun activeState(stream: BassStreamHandle): Int = BassActiveState.Playing
    override fun setVolume(stream: BassStreamHandle, volume: Float): Result<Unit> {
        volumes += volume
        return Result.success(Unit)
    }
    override fun positionSeconds(stream: BassStreamHandle): Double = 1.0
    override fun durationSeconds(stream: BassStreamHandle): Double = 180.0
    override fun lengthBytes(stream: BassStreamHandle): Long = 0L
    override fun readFloatData(stream: BassStreamHandle, buffer: FloatArray): Result<Int> = Result.success(0)
    override fun freeStream(stream: BassStreamHandle): Result<Unit> = Result.success(Unit)
}
