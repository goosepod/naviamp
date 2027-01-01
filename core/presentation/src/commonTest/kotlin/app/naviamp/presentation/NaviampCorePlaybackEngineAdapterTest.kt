package app.naviamp.presentation

import kotlinx.coroutines.flow.update
import app.naviamp.domain.network.NetworkMetering
import app.naviamp.domain.network.NetworkMeteringSource
import app.naviamp.domain.playback.PlaybackEngine
import app.naviamp.domain.playback.OutputReconnectResumePlaybackEngine
import app.naviamp.domain.playback.DownloadFallbackAwarePlaybackEngine
import app.naviamp.domain.playback.PlaybackProgress
import app.naviamp.domain.playback.PlaybackRequest
import app.naviamp.domain.playback.PlaybackState
import app.naviamp.domain.playback.PlaybackStreamMetadata
import app.naviamp.domain.playback.PlaybackVisualizerFrame
import app.naviamp.domain.playback.PlaybackQueueNavigationCommand
import app.naviamp.domain.playback.QueueAwarePlaybackEngine
import app.naviamp.domain.playback.NetworkCertificateVerificationPlaybackEngine
import app.naviamp.domain.playback.StereoDownmixPlaybackEngine
import app.naviamp.domain.playback.VisualizerPlaybackEngine
import app.naviamp.ui.NaviampLyricsStatus
import app.naviamp.domain.TrackId
import app.naviamp.domain.InternetRadioStation
import app.naviamp.domain.AudioCodec
import app.naviamp.domain.LyricLine
import app.naviamp.domain.Lyrics
import app.naviamp.domain.LyricsSource
import app.naviamp.domain.StreamQuality
import app.naviamp.domain.audio.AudioMetadataSidecarService
import app.naviamp.domain.audio.AudioTag
import app.naviamp.domain.cache.AudioWaveformStorageRepository
import app.naviamp.domain.cache.LyricsOffsetRepository
import app.naviamp.domain.cache.LyricsSidecarRepository
import app.naviamp.domain.lyrics.LyricsOffsetController
import app.naviamp.domain.lyrics.LyricsSidecarService
import app.naviamp.domain.playback.PlaybackAudioAssetRepository
import app.naviamp.domain.playback.PlaybackLocalAudio
import app.naviamp.domain.playback.PlaybackSource
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.queue.PlaybackQueue
import app.naviamp.domain.queue.PlaybackQueueGroup
import app.naviamp.domain.playback.PlaybackProfile
import app.naviamp.domain.playback.PlaybackReplayGainMode
import app.naviamp.domain.playback.ReplayGainMode
import app.naviamp.domain.playback.PlaybackProfileTarget
import app.naviamp.domain.playback.PlaybackProfileTargetType
import app.naviamp.domain.playback.PlaybackTransitionMode
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.domain.settings.CacheSettings
import app.naviamp.domain.settings.DownloadedTrackPlayback
import app.naviamp.domain.media.RelatedTracksSource
import app.naviamp.domain.waveform.AudioWaveform
import app.naviamp.domain.waveform.AudioWaveformAnalysisSource
import app.naviamp.domain.waveform.AudioWaveformAnalyzer
import app.naviamp.domain.waveform.AudioWaveformService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertFalse
import kotlinx.coroutines.async
import kotlin.test.assertTrue

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class NaviampCorePlaybackEngineAdapterTest {
    private fun localAssets(available: Set<String>) = object : PlaybackAudioAssetRepository {
        override suspend fun downloadedAudio(sourceId: String, trackId: TrackId) =
            if (trackId.value in available) PlaybackLocalAudio("/downloads/${trackId.value}", "file:///downloads/${trackId.value}", quality = StreamQuality.Original) else null
        override suspend fun downloadedAudio(sourceId: String, trackId: TrackId, quality: StreamQuality) = downloadedAudio(sourceId, trackId)
        override suspend fun cachedAudio(sourceId: String, trackId: TrackId, quality: StreamQuality): PlaybackLocalAudio? = error("Local-only intent read the audio cache")
    }

    @Test fun downloadedOnlyQueueIgnoresServerPreferenceAndRetainsLocalIntentAcrossNextAndPreparedAudio() = runTest {
        val provider = FakeCoreMediaProvider()
        val tracks = listOf(provider.track, provider.track.copy(id = TrackId("next")))
        val engine = RecordingPlaybackEngine()
        var caching = true
        val adapter = NaviampCorePlaybackEngineAdapter(this, engine, NaviampCoreMediaProviderSource { provider },
            { PlaybackSettings(downloadedTrackPlayback = DownloadedTrackPlayback.PreferServer, gaplessEnabled = true) },
            activeSourceId = { "source" }, audioAssets = localAssets(tracks.map { it.id.value }.toSet()),
            cacheSettings = { CacheSettings(audioCachingEnabled = caching, unmeteredAudioPrefetchDepth = 4, meteredAudioPrefetchDepth = 4) },
            cacheAudio = { _, _, _, _ -> error("Downloaded-only queue started network prefetch") })
        adapter.playDownloadedQueueSelection(PlaybackQueue(tracks, 0), 0)
        runCurrent()
        assertEquals("file:///downloads/core-track", engine.request?.url)
        engine.emitProgress(PlaybackProgress(175.0, 180.0))
        runCurrent()
        assertEquals("file:///downloads/next", engine.preparedRequest?.url)
        adapter.selectExistingQueueItem(PlaybackQueue(tracks, 1), 1)
        runCurrent()
        assertEquals("file:///downloads/next", engine.request?.url)
        adapter.applyNavigation(PlaybackQueueNavigationCommand.Previous)
        runCurrent()
        assertEquals("file:///downloads/core-track", engine.request?.url)
        adapter.applyNavigation(PlaybackQueueNavigationCommand.Next)
        runCurrent()
        assertEquals("file:///downloads/next", engine.request?.url)
        assertEquals(PlaybackSource.DownloadedFile, adapter.playbackSource)
        assertTrue(provider.streamRequests.isEmpty())
        // An ordinary new selection restores the saved streaming preference.
        caching = false
        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track), 0), 0)
        runCurrent()
        assertEquals("https://example.test/core-track", engine.request?.url)
        assertEquals(1, provider.streamRequests.size)
    }

    @Test fun offlineModePlaysOnlySavedFilesEvenFromAnOrdinaryQueueAndAppliesWithoutANewSelection() = runTest {
        val provider = FakeCoreMediaProvider(supportsStreamingTranscode = true)
        val saved = provider.track.copy(id = TrackId("saved"))
        val notSaved = provider.track.copy(id = TrackId("not-saved"))
        val engine = RecordingPlaybackEngine()
        val states = mutableListOf<PlaybackState>()
        var offlineMode = false
        val adapter = NaviampCorePlaybackEngineAdapter(this, engine, NaviampCoreMediaProviderSource { provider },
            { PlaybackSettings(downloadedTrackPlayback = DownloadedTrackPlayback.PreferServer, gaplessEnabled = true) },
            activeSourceId = { "source" }, audioAssets = localAssets(setOf(saved.id.value)),
            cacheSettings = { CacheSettings(audioCachingEnabled = false, offlineModeEnabled = offlineMode,
                unmeteredAudioPrefetchDepth = 4, meteredAudioPrefetchDepth = 4) },
            cacheAudio = { _, _, _, _ -> if (offlineMode) error("Offline Mode started network prefetch") else null })
        adapter.attach(object : NaviampCorePlaybackObserver {
            override fun onStateChanged(state: PlaybackState) { states += state }
            override fun onProgressChanged(progress: PlaybackProgress) = Unit
            override fun onMetadataChanged(metadata: PlaybackStreamMetadata) = Unit
            override fun onSourceChanged(source: PlaybackSource, quality: StreamQuality?) = Unit
        })
        val queue = PlaybackQueue(listOf(notSaved, saved), 0)
        adapter.playQueueSelection(queue, 0)
        runCurrent()
        assertEquals("https://example.test/not-saved", engine.request?.url, "Online, the server streams it")
        val streamed = provider.streamRequests.size

        // Turned on mid-session: the ordinary queue now plays only what is saved.
        offlineMode = true
        adapter.playQueueSelection(queue, 0)
        runCurrent()
        assertEquals(
            PlaybackState.Error(app.naviamp.domain.playback.PlaybackTrackNotDownloaded),
            states.last(),
            "A track that is not saved does not stream",
        )
        adapter.applyNavigation(PlaybackQueueNavigationCommand.Next)
        runCurrent()
        assertEquals("file:///downloads/saved", engine.request?.url)
        assertEquals(PlaybackSource.DownloadedFile, adapter.playbackSource)
        assertEquals(streamed, provider.streamRequests.size, "No server request while Offline Mode is on")
        assertFalse(adapter.downloadedOnlyQueue, "The queue itself is unchanged; turning it off streams again")
    }

    @Test fun downloadedOnlyMissingFileAndUnsupportedCodecNeverRequestServerFallbackOrTranscoding() = runTest {
        val provider = FakeCoreMediaProvider(supportsStreamingTranscode = true)
        val missing = provider.track.copy(id = TrackId("missing"))
        val engine = RecordingPlaybackEngine()
        val states = mutableListOf<PlaybackState>()
        val adapter = NaviampCorePlaybackEngineAdapter(this, engine, NaviampCoreMediaProviderSource { provider },
            { PlaybackSettings(downloadedTrackPlayback = DownloadedTrackPlayback.PreferServer) },
            activeSourceId = { "source" }, audioAssets = localAssets(setOf(provider.track.id.value)))
        adapter.attach(object : NaviampCorePlaybackObserver {
            override fun onStateChanged(state: PlaybackState) { states += state }
            override fun onProgressChanged(progress: PlaybackProgress) = Unit
            override fun onMetadataChanged(metadata: PlaybackStreamMetadata) = Unit
            override fun onSourceChanged(source: PlaybackSource, quality: StreamQuality?) = Unit
        })
        adapter.playDownloadedQueueSelection(PlaybackQueue(listOf(provider.track, missing), 0), 0)
        runCurrent()
        engine.emitState(PlaybackState.Error("Unsupported", app.naviamp.domain.playback.PlaybackFailureReason.UnsupportedFormat))
        runCurrent()
        assertEquals(1, engine.requests.size)
        adapter.applyNavigation(PlaybackQueueNavigationCommand.Next)
        runCurrent()
        assertEquals(1, engine.requests.size)
        assertTrue(states.last() is PlaybackState.Error)
        assertTrue(provider.streamRequests.isEmpty())
    }

    @Test fun downloadedOnlyPlaybackNeedsNoProviderAndDoesNotChangeSavedPlaybackSettings() = runTest {
        val track = FakeCoreMediaProvider().track
        val engine = RecordingPlaybackEngine()
        val saved = PlaybackSettings(downloadedTrackPlayback = DownloadedTrackPlayback.PreferServer)
        val adapter = NaviampCorePlaybackEngineAdapter(this, engine, NaviampCoreMediaProviderSource { null }, { saved },
            activeSourceId = { "source" }, audioAssets = localAssets(setOf(track.id.value)))
        adapter.playDownloadedQueueSelection(PlaybackQueue(listOf(track), 0), 0)
        runCurrent()
        assertEquals("file:///downloads/core-track", engine.request?.url)
        assertEquals(DownloadedTrackPlayback.PreferServer, saved.downloadedTrackPlayback)
        assertEquals(null, engine.request?.fallbackUrl)
    }

    /** The server is being deleted: the shown queue has moved, and only the engine's start is refused. */
    @Test fun aRefusedSelectionLeavesTheDownloadedOnlyIntentOfTheShownQueue() = runTest {
        val provider = FakeCoreMediaProvider()
        val before = PlaybackQueue(listOf(provider.track), 0)
        val next = PlaybackQueue(listOf(provider.track.copy(id = TrackId("next"))), 0)
        for (downloaded in listOf(true, false)) {
            val engine = RecordingPlaybackEngine()
            val adapter = NaviampCorePlaybackEngineAdapter(this, engine, NaviampCoreMediaProviderSource { provider }, { PlaybackSettings() },
                activeSourceId = { "source" }, audioAssets = localAssets(setOf(provider.track.id.value, "next")))
            val routed = NaviampCoreOutputPlaybackEffects(adapter, app.naviamp.app.NaviampPlaybackOutputSelectionController(),
                shownQueue = { next })
            fun select(queue: PlaybackQueue, downloadedOnly: Boolean) =
                if (downloadedOnly) routed.playDownloadedQueueSelection(queue, 0) else routed.playQueueSelection(queue, 0)
            select(before, downloadedOnly = !downloaded)
            runCurrent()
            val starts = engine.requests.size

            routed.startsRefused = { true }
            select(next, downloadedOnly = downloaded)
            assertEquals(downloaded, routed.downloadedOnlyQueue)
            routed.applyNavigation(PlaybackQueueNavigationCommand.Next)
            routed.selectExistingQueueItem(next, 0)
            runCurrent()

            assertEquals(downloaded, routed.downloadedOnlyQueue, "Moving in the queue keeps its intent")
            assertEquals(starts, engine.requests.size)
        }
    }

    @Test fun explicitProviderQueueIntentReleasesLocalOnlyModeWithoutRestartingThePlayingSeed() = runTest {
        val provider = FakeCoreMediaProvider()
        val next = provider.track.copy(id = TrackId("next"))
        val queue = PlaybackQueue(listOf(provider.track, next), 0)
        val engine = RecordingPlaybackEngine()
        val adapter = NaviampCorePlaybackEngineAdapter(this, engine, NaviampCoreMediaProviderSource { provider },
            { PlaybackSettings(downloadedTrackPlayback = DownloadedTrackPlayback.PreferServer) },
            activeSourceId = { "source" }, audioAssets = localAssets(setOf(provider.track.id.value, next.id.value)))
        adapter.playDownloadedQueueSelection(queue, 0)
        runCurrent()
        assertTrue(adapter.downloadedOnlyQueue)
        assertEquals(1, engine.requests.size)
        adapter.applyProviderQueue(queue, clearPreparedNext = true)
        runCurrent()
        assertTrue(!adapter.downloadedOnlyQueue)
        assertEquals(1, engine.requests.size, "Changing upcoming intent must not restart the retained seed")
        assertTrue(provider.streamRequests.isEmpty())
        adapter.applyNavigation(PlaybackQueueNavigationCommand.Next)
        runCurrent()
        assertEquals("https://example.test/next", engine.request?.url)
    }

    @Test fun restoredSeeksWaitForExplicitPlayOnEveryEngine() = runTest {
        for (restartOnSeek in listOf(false, true)) {
            val provider = FakeCoreMediaProvider()
            val engine = RecordingPlaybackEngine()
            val native: PlaybackEngine = if (restartOnSeek) engine else object : PlaybackEngine by engine {}
            val adapter = NaviampCorePlaybackEngineAdapter(this, native,
                NaviampCoreMediaProviderSource { provider }, settings = { PlaybackSettings() })
            adapter.restoreQueue(PlaybackQueue(listOf(provider.track), 0), 37.0)
            adapter.seek(60.0)
            adapter.seek(90.0)
            advanceUntilIdle()
            assertEquals(emptyList(), engine.requests, "A restored seek must not open an audio stream")
            assertEquals(emptyList(), engine.seeks, "No native stream exists to seek yet")
            adapter.startOrRestore()
            advanceUntilIdle()
            assertEquals(90.0, engine.request?.startPositionSeconds)
            adapter.stop()
        }
    }

    @Test fun restoredReplaySeekWaitsForExplicitResume() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine()
        val adapter = NaviampCorePlaybackEngineAdapter(this, engine,
            NaviampCoreMediaProviderSource { provider }, settings = { PlaybackSettings() })
        adapter.restoreQueue(PlaybackQueue(listOf(provider.track), 0), 37.0)
        adapter.replayCurrent(95.0)
        advanceUntilIdle()
        assertEquals(emptyList(), engine.requests)
        adapter.resume()
        advanceUntilIdle()
        assertEquals(95.0, engine.request?.startPositionSeconds)
        adapter.stop()
    }

    @Test fun previewCancelsNativeLoadingAndRestartsOnlyOnExplicitResume() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine()
        val adapter = NaviampCorePlaybackEngineAdapter(this, engine,
            NaviampCoreMediaProviderSource { provider }, settings = { PlaybackSettings() })
        val states = mutableListOf<PlaybackState>()
        adapter.attach(object : NaviampCorePlaybackObserver {
            override fun onStateChanged(state: PlaybackState) { states += state }
            override fun onProgressChanged(progress: PlaybackProgress) = Unit
            override fun onMetadataChanged(metadata: PlaybackStreamMetadata) = Unit
        })
        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track), 0), 0)
        runCurrent()
        engine.emitProgress(PlaybackProgress(37.0, 180.0))
        engine.emitState(PlaybackState.Loading)
        adapter.prepareForPreview()
        assertEquals(1, engine.stopCalls, "Cancel the native open before preview starts")
        assertEquals(PlaybackState.Paused, states.last())
        engine.emitState(PlaybackState.Playing)
        engine.emitProgress(PlaybackProgress(0.0, 180.0))
        assertEquals(PlaybackState.Paused, states.last(), "Ignore the canceled native open")
        assertEquals(1, engine.requests.size)
        adapter.resume()
        runCurrent()
        assertEquals(2, engine.requests.size)
        assertEquals(37.0, engine.request?.startPositionSeconds)
        assertEquals(PlaybackState.Playing, states.last())
        adapter.stop()
    }

    @Test fun discoverySamplesReachTheSharedEngineWithoutAudioCacheWrites() = runTest {
        val base = FakeCoreMediaProvider()
        val preview = app.naviamp.domain.provider.ProviderDiscoverySample("42", "Sample").playbackTrack("Artist")
        val provider = object : MediaProvider by base {
            override suspend fun streamUrl(request: app.naviamp.domain.StreamRequest): String {
                assertEquals(preview.id, request.trackId)
                return "https://sample.test/audio.mp3"
            }
        }
        val engine = RecordingPlaybackEngine()
        var writes = 0
        val adapter = NaviampCorePlaybackEngineAdapter(scope = this, engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider }, settings = { PlaybackSettings() },
            activeSourceId = { "source" }, cacheSettings = { CacheSettings(audioCachingEnabled = true, unmeteredAudioPrefetchDepth = 2, meteredAudioPrefetchDepth = 2) },
            cacheAudio = { _, _, _, _ -> writes++; error("Samples must not be cached as owned tracks") })
        adapter.playQueueSelection(PlaybackQueue(listOf(preview), 0), 0)
        advanceUntilIdle()
        assertEquals("https://sample.test/audio.mp3", engine.request?.url)
        assertEquals(0, writes)
        adapter.stop()
    }

    @Test
    fun explicitPauseSurvivesLatePlayingCallbacksAndRestartedSeekUntilResume() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine()
        val adapter = NaviampCorePlaybackEngineAdapter(scope = this, engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider }, settings = { PlaybackSettings() })
        val states = mutableListOf<PlaybackState>()
        adapter.attach(object : NaviampCorePlaybackObserver {
            override fun onStateChanged(state: PlaybackState) { states += state }
            override fun onMetadataChanged(metadata: PlaybackStreamMetadata) = Unit
            override fun onProgressChanged(progress: PlaybackProgress) = Unit
        })
        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track), 0), 0)
        advanceUntilIdle()
        adapter.pause()
        engine.emitState(PlaybackState.Playing)
        assertEquals(PlaybackState.Paused, states.last(), "A stale native poll must not undo explicit pause")
        adapter.seek(30.0)
        advanceUntilIdle()
        assertEquals(30.0, engine.request?.startPositionSeconds)
        assertEquals(PlaybackState.Paused, states.last())
        engine.emitState(PlaybackState.Playing)
        assertEquals(PlaybackState.Paused, states.last(), "Pause survives duplicate startup/poll callbacks")
        adapter.replayCurrent(45.0)
        advanceUntilIdle()
        assertEquals(45.0, engine.request?.startPositionSeconds)
        assertEquals(PlaybackState.Paused, states.last(), "Provider-offset replay seeks retain pause intent too")
        adapter.resume()
        engine.emitState(PlaybackState.Playing)
        assertEquals(PlaybackState.Playing, states.last())
        adapter.pause()
        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track), 0), 0)
        advanceUntilIdle()
        assertEquals(PlaybackState.Playing, states.last(), "A new explicit play clears the previous pause intent")
    }

    @Test
    fun anOutputReconnectResumeClearsTheEarlierPauseLikePressingPlay() = runTest {
        // A Bluetooth receiver often sends Pause just before it powers off (#855). When the engine
        // later resumes for a reconnected output, that pause must not hold playback paused.
        val provider = FakeCoreMediaProvider()
        val recording = RecordingPlaybackEngine()
        var reconnectResume: (() -> Unit)? = null
        val engine = object : PlaybackEngine by recording, OutputReconnectResumePlaybackEngine {
            override fun setResumeOnOutputReconnect(enabled: Boolean) = Unit
            override fun setOutputReconnectResumeHandler(handler: (() -> Unit)?) { reconnectResume = handler }
        }
        val adapter = NaviampCorePlaybackEngineAdapter(scope = this, engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider }, settings = { PlaybackSettings() })
        val states = mutableListOf<PlaybackState>()
        adapter.attach(object : NaviampCorePlaybackObserver {
            override fun onStateChanged(state: PlaybackState) { states += state }
            override fun onMetadataChanged(metadata: PlaybackStreamMetadata) = Unit
            override fun onProgressChanged(progress: PlaybackProgress) = Unit
        })
        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track), 0), 0)
        advanceUntilIdle()
        adapter.pause()
        assertEquals(PlaybackState.Paused, states.last())
        requireNotNull(reconnectResume) { "the adapter must own the engine's reconnect resume" }()
        recording.emitState(PlaybackState.Playing)
        assertEquals(PlaybackState.Playing, states.last())
    }

    @Test
    fun aTranscodeBelowTheRequestedBitRateShowsTheMeasuredBitRate() = runTest {
        // (bytes per second delivered, badge bit rate) — a server player cap lowers a 320 kbps request.
        for ((bytesPerSecond, shownKbps) in listOf(16_000L to 128, 40_000L to 320)) {
            val provider = FakeCoreMediaProvider(supportsStreamingTranscode = true)
            val engine = RecordingPlaybackEngine()
            val adapter = NaviampCorePlaybackEngineAdapter(scope = this, engine = engine,
                providerSource = NaviampCoreMediaProviderSource { provider },
                settings = { PlaybackSettings(wifiStreamingQuality = app.naviamp.domain.settings.StreamQualityPreference(
                    mode = app.naviamp.domain.settings.StreamQualityMode.Transcode,
                    codec = app.naviamp.domain.settings.StreamingCodec.Mp3, bitrateKbps = 320)) },
                isMobileData = { false },
                cacheSettings = { CacheSettings(audioCachingEnabled = false, unmeteredAudioPrefetchDepth = 0, meteredAudioPrefetchDepth = 0) })
            // A FLAC source can only arrive as a server transcode, which is encoded at a constant rate.
            val flac = provider.track.copy(audioInfo = app.naviamp.domain.AudioInfo(codec = "FLAC", bitrateKbps = 900, contentType = "audio/flac"))
            adapter.playQueueSelection(PlaybackQueue(listOf(flac), 0), 0)
            advanceUntilIdle()
            engine.emitState(PlaybackState.Playing)
            val requested = StreamQuality.Transcoded(AudioCodec.Mp3, 320)
            assertEquals(requested, adapter.playbackQuality)
            // Three agreeing eight-second windows settle the measurement.
            for (second in 0..25) {
                // The decoder starts 2 KB in, past tags, and the timeline runs from a server offset.
                engine.byteSample = app.naviamp.domain.playback.PlaybackStreamByteSample(
                    fileBytePosition = 2_048L + bytesPerSecond * second, decodedSeconds = second.toDouble())
                engine.emitProgress(PlaybackProgress(90.0 + second, 180.0))
            }
            assertEquals(StreamQuality.Transcoded(AudioCodec.Mp3, shownKbps), adapter.playbackQuality)
            adapter.stop()
        }
    }

    @Test
    fun finishedExecutionRejectsLateNativeStateAndProgressUntilANewPlayOrExplicitStop() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine()
        val adapter = NaviampCorePlaybackEngineAdapter(scope = this, engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider }, settings = { PlaybackSettings() })
        val states = mutableListOf<PlaybackState>()
        val progress = mutableListOf<PlaybackProgress>()
        adapter.attach(object : NaviampCorePlaybackObserver {
            override fun onStateChanged(state: PlaybackState) { states += state }
            override fun onMetadataChanged(metadata: PlaybackStreamMetadata) = Unit
            override fun onProgressChanged(value: PlaybackProgress) { progress += value }
        })
        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track), 0), 0)
        advanceUntilIdle()
        engine.emitProgress(PlaybackProgress(180.0, 180.0))
        engine.emitState(PlaybackState.Finished)
        val completedStates = states.toList()
        val completedProgress = progress.toList()
        // Native end-sync and polling can deliver overlapping callbacks for one execution.
        engine.emitState(PlaybackState.Playing)
        engine.emitState(PlaybackState.Loading)
        engine.emitState(PlaybackState.Finished)
        engine.emitProgress(PlaybackProgress.Unknown)
        assertEquals(completedStates, states)
        assertEquals(completedProgress, progress)
        adapter.startOrRestore()
        advanceUntilIdle()
        engine.emitState(PlaybackState.Playing)
        assertEquals(PlaybackState.Playing, states.last())
        adapter.stop()
        assertEquals(PlaybackState.Stopped, states.last())
    }
    @Test
    fun predictedOriginalFileKeepsTheLocalSeekUnlessTheProbeEstablishesATranscode() = runTest {
        // (probe response, server transcodes) — an HTTP server or proxy may ignore the range for an original file.
        // A 206 whose total is the original size confirms the original file; the badge must then show the
        // file's own quality. A server can also serve a stored transcode with ranges: that one keeps the
        // local seek but is not the original.
        val confirmedOriginal = app.naviamp.domain.provider.ProviderMediaByteResponse(206, "audio/mpeg", 1, "bytes 0-0/1000", "bytes")
        val storedTranscode = app.naviamp.domain.provider.ProviderMediaByteResponse(206, "audio/mpeg", 1, "bytes 0-0/600", "bytes")
        val cases = listOf(
            confirmedOriginal to false,
            storedTranscode to false,
            app.naviamp.domain.provider.ProviderMediaByteResponse(200, "audio/mpeg", 1_000, null, "bytes") to false,
            app.naviamp.domain.provider.ProviderMediaByteResponse(200, "audio/mpeg", 1_000, null, null) to false,
            app.naviamp.domain.provider.ProviderMediaByteResponse(200, "audio/mpeg", null, null, "none") to true,
        )
        for ((probe, transcodes) in cases) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                val fixture = FakeCoreMediaProvider(supportsStreamingTranscode = true)
                val byteRequests = mutableListOf<app.naviamp.domain.StreamRequest>()
                val provider = object : MediaProvider by fixture {
                    override val capabilities = fixture.capabilities.copy(supportsAudioStreamOffset = true)
                    override val supportsPlaybackByteTransport = true
                    override fun sendsOriginalFile(track: app.naviamp.domain.Track, quality: StreamQuality) = true
                    override suspend fun streamTrackBytes(request: app.naviamp.domain.StreamRequest, rangeHeader: String?, headOnly: Boolean,
                        onResponse: suspend (app.naviamp.domain.provider.ProviderMediaByteResponse) -> Unit,
                        writeChunk: suspend (ByteArray, Int) -> Unit): Boolean {
                        byteRequests += request
                        onResponse(probe)
                        return true
                    }
                }
                val engine = RecordingPlaybackEngine()
                val mp3At320 = StreamQuality.Transcoded(AudioCodec.Mp3, 320)
                val adapter = NaviampCorePlaybackEngineAdapter(
                    scope = this,
                    engine = engine,
                    providerSource = NaviampCoreMediaProviderSource { provider },
                    settings = { PlaybackSettings(wifiStreamingQuality = app.naviamp.domain.settings.StreamQualityPreference(
                        mode = app.naviamp.domain.settings.StreamQualityMode.Transcode,
                        codec = app.naviamp.domain.settings.StreamingCodec.Mp3, bitrateKbps = 320)) },
                    isMobileData = { false },
                    cacheSettings = { CacheSettings(audioCachingEnabled = false, unmeteredAudioPrefetchDepth = 0, meteredAudioPrefetchDepth = 0) },
                )
                try {
                    val track = fixture.track.copy(audioInfo = app.naviamp.domain.AudioInfo(
                        codec = "MP3", bitrateKbps = 192, contentType = "audio/mpeg", sizeBytes = 1_000))
                    adapter.restoreQueue(PlaybackQueue(listOf(track), 0), 90.0)
                    adapter.startOrRestore()
                    kotlinx.coroutines.withTimeout(5_000) { while (engine.request == null) kotlinx.coroutines.delay(10) }
                    val probed = byteRequests.first()
                    assertEquals(mp3At320, probed.quality, "The probe keeps the requested format and bit rate")
                    assertTrue(probed.expectsOriginalFile)
                    assertEquals(if (probe == confirmedOriginal) StreamQuality.Original else mp3At320, adapter.playbackQuality,
                        "Only a confirmed original file shows its own codec and bit rate")
                    if (transcodes) {
                        assertEquals(90.0, adapter.playbackStream?.startPositionSeconds,
                            "An established transcode lets the server apply the offset")
                        assertEquals(mp3At320, adapter.playbackStream?.quality)
                        assertEquals(false, engine.request?.interruption?.isInterrupted, "Resuming keeps cut-off detection")
                        assertEquals(null, engine.request?.startPositionSeconds)
                    } else {
                        assertEquals(90.0, engine.request?.startPositionSeconds,
                            "An inconclusive probe must keep the local seek, or an ignored offset restarts at zero")
                        assertEquals(null, adapter.playbackStream?.startPositionSeconds)
                    }
                } finally { adapter.stop() }
            }
        }
    }

    @Test
    fun aTrackWithoutAKnownSizeLooksUpTheOriginalSizeOnce() = runTest {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val fixture = FakeCoreMediaProvider(supportsStreamingTranscode = true)
            val original = app.naviamp.domain.provider.ProviderMediaByteResponse(206, "audio/mpeg", 1, "bytes 0-0/1000", "bytes")
            val audio = app.naviamp.domain.AudioInfo(codec = "MP3", bitrateKbps = 192, contentType = "audio/mpeg")
            var lookups = 0
            val provider = object : MediaProvider by fixture {
                override val capabilities = fixture.capabilities.copy(supportsAudioStreamOffset = true)
                override val supportsPlaybackByteTransport = true
                override fun sendsOriginalFile(track: app.naviamp.domain.Track, quality: StreamQuality) = true
                override suspend fun track(trackId: app.naviamp.domain.TrackId): app.naviamp.domain.Track? {
                    lookups += 1
                    return fixture.track.copy(audioInfo = audio.copy(sizeBytes = 1_000))
                }
                override suspend fun streamTrackBytes(request: app.naviamp.domain.StreamRequest, rangeHeader: String?, headOnly: Boolean,
                    onResponse: suspend (app.naviamp.domain.provider.ProviderMediaByteResponse) -> Unit,
                    writeChunk: suspend (ByteArray, Int) -> Unit): Boolean {
                    onResponse(original)
                    return true
                }
            }
            val engine = RecordingPlaybackEngine()
            val adapter = mp3At320Adapter(this, engine, provider)
            try {
                // Index, history and saved-queue entries from before sizes were kept have no size.
                val track = fixture.track.copy(audioInfo = audio)
                repeat(2) {
                    engine.request = null
                    adapter.restoreQueue(PlaybackQueue(listOf(track), 0), 30.0)
                    adapter.startOrRestore()
                    kotlinx.coroutines.withTimeout(5_000) { while (engine.request == null) kotlinx.coroutines.delay(10) }
                    // The lookup runs after playback starts and then updates the badge.
                    kotlinx.coroutines.withTimeout(5_000) {
                        while (adapter.playbackQuality != StreamQuality.Original) kotlinx.coroutines.delay(10)
                    }
                }
                assertEquals(1, lookups, "The looked-up size is reused for the session")
            } finally { adapter.stop() }
        }
    }

    @Test
    fun anEstablishedTranscodeSkipsTheProbeForSourcesAtOrAboveItsBitRate() = runTest {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val fixture = FakeCoreMediaProvider(supportsStreamingTranscode = true)
            val probes = mutableListOf<app.naviamp.domain.TrackId>()
            val provider = object : MediaProvider by fixture {
                override val capabilities = fixture.capabilities.copy(supportsAudioStreamOffset = true)
                override val supportsPlaybackByteTransport = true
                override fun sendsOriginalFile(track: app.naviamp.domain.Track, quality: StreamQuality) = true
                override suspend fun streamTrackBytes(request: app.naviamp.domain.StreamRequest, rangeHeader: String?, headOnly: Boolean,
                    onResponse: suspend (app.naviamp.domain.provider.ProviderMediaByteResponse) -> Unit,
                    writeChunk: suspend (ByteArray, Int) -> Unit): Boolean {
                    probes += request.trackId
                    // A player bit-rate cap: the server transcodes and answers like a live transcode.
                    onResponse(app.naviamp.domain.provider.ProviderMediaByteResponse(200, "audio/mpeg", null, null, "none"))
                    return true
                }
            }
            val engine = RecordingPlaybackEngine()
            val adapter = mp3At320Adapter(this, engine, provider)
            fun at(id: String, kbps: Int) = fixture.track.copy(id = app.naviamp.domain.TrackId(id),
                audioInfo = app.naviamp.domain.AudioInfo(codec = "MP3", bitrateKbps = kbps, contentType = "audio/mpeg", sizeBytes = 1_000))
            try {
                // (track, start position): a start position always probes, because the cap may have been
                // removed and an ignored offset would restart an original file at zero.
                for ((track, start) in listOf(at("first", 192) to 60.0, at("higher", 256) to 0.0,
                    at("resumed", 256) to 60.0, at("lower", 160) to 0.0)) {
                    engine.request = null
                    adapter.restoreQueue(PlaybackQueue(listOf(track), 0), start)
                    adapter.startOrRestore()
                    kotlinx.coroutines.withTimeout(5_000) { while (engine.request == null) kotlinx.coroutines.delay(10) }
                    if (start > 0.0) {
                        assertEquals(start, adapter.playbackStream?.startPositionSeconds, "The server applies the offset")
                    }
                    assertEquals(track.id, adapter.playbackStream?.trackId)
                    assertEquals(null, engine.request?.startPositionSeconds?.takeIf { it > 0.0 })
                }
                assertEquals(listOf("first", "resumed", "lower"), probes.map { it.value },
                    "A source at or above a transcoded rate starting at zero is not probed again")
            } finally { adapter.stop() }
        }
    }

    @Test
    fun aLocalCopyStartsWithoutWaitingForTheOriginalSizeLookup() = runTest {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val fixture = FakeCoreMediaProvider(supportsStreamingTranscode = true)
            val mp3At320 = StreamQuality.Transcoded(AudioCodec.Mp3, 320)
            val serverAnswers = kotlinx.coroutines.CompletableDeferred<app.naviamp.domain.Track?>()
            val provider = object : MediaProvider by fixture {
                override fun sendsOriginalFile(track: app.naviamp.domain.Track, quality: StreamQuality) = true
                // An unreachable server: the lookup does not answer until the test lets it.
                override suspend fun track(trackId: app.naviamp.domain.TrackId) = serverAnswers.await()
            }
            val engine = RecordingPlaybackEngine()
            val local = app.naviamp.domain.playback.PlaybackLocalAudio("/cache/a.mp3", "file:///cache/a.mp3", 1_000, mp3At320)
            val adapter = NaviampCorePlaybackEngineAdapter(
                scope = this,
                engine = engine,
                providerSource = NaviampCoreMediaProviderSource { provider },
                settings = { PlaybackSettings(wifiStreamingQuality = app.naviamp.domain.settings.StreamQualityPreference(
                    mode = app.naviamp.domain.settings.StreamQualityMode.Transcode,
                    codec = app.naviamp.domain.settings.StreamingCodec.Mp3, bitrateKbps = 320)) },
                isMobileData = { false },
                cacheSettings = { CacheSettings(audioCachingEnabled = true, unmeteredAudioPrefetchDepth = 0, meteredAudioPrefetchDepth = 0) },
                audioAssets = object : app.naviamp.domain.playback.PlaybackAudioAssetRepository {
                    override suspend fun downloadedAudio(sourceId: String, trackId: app.naviamp.domain.TrackId) = null
                    override suspend fun downloadedAudio(sourceId: String, trackId: app.naviamp.domain.TrackId, quality: StreamQuality) = null
                    override suspend fun cachedAudio(sourceId: String, trackId: app.naviamp.domain.TrackId, quality: StreamQuality) = local
                    override suspend fun cachedAudio(sourceId: String, trackId: app.naviamp.domain.TrackId) = local
                },
                activeSourceId = { "source" },
            )
            try {
                val track = fixture.track.copy(audioInfo = app.naviamp.domain.AudioInfo(
                    codec = "MP3", bitrateKbps = 192, contentType = "audio/mpeg"))
                adapter.restoreQueue(PlaybackQueue(listOf(track), 0), 0.0)
                adapter.startOrRestore()
                kotlinx.coroutines.withTimeout(5_000) { while (engine.request == null) kotlinx.coroutines.delay(10) }
                assertEquals("file:///cache/a.mp3", engine.request?.url)
                assertEquals(mp3At320, adapter.playbackQuality)
                serverAnswers.complete(track.copy(audioInfo = track.audioInfo?.copy(sizeBytes = 1_000)))
                kotlinx.coroutines.withTimeout(5_000) {
                    while (adapter.playbackQuality != StreamQuality.Original) kotlinx.coroutines.delay(10)
                }
            } finally { adapter.stop() }
        }
    }

    @Test
    fun aPossiblyOriginalVariableRateMp3IsNeverMeasured() = runTest {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val fixture = FakeCoreMediaProvider(supportsStreamingTranscode = true)
            val provider = object : MediaProvider by fixture {
                override val capabilities = fixture.capabilities.copy(supportsAudioStreamOffset = true)
                override val supportsPlaybackByteTransport = true
                override fun sendsOriginalFile(track: app.naviamp.domain.Track, quality: StreamQuality) = true
                // The original size cannot be found, so the original file is never confirmed.
                override suspend fun track(trackId: app.naviamp.domain.TrackId): app.naviamp.domain.Track? = null
                override suspend fun streamTrackBytes(request: app.naviamp.domain.StreamRequest, rangeHeader: String?, headOnly: Boolean,
                    onResponse: suspend (app.naviamp.domain.provider.ProviderMediaByteResponse) -> Unit,
                    writeChunk: suspend (ByteArray, Int) -> Unit): Boolean {
                    onResponse(app.naviamp.domain.provider.ProviderMediaByteResponse(206, "audio/mpeg", 1, "bytes 0-0/1000", "bytes"))
                    return true
                }
            }
            val engine = RecordingPlaybackEngine()
            val adapter = mp3At320Adapter(this, engine, provider)
            val mp3At320 = StreamQuality.Transcoded(AudioCodec.Mp3, 320)
            try {
                val track = fixture.track.copy(audioInfo = app.naviamp.domain.AudioInfo(
                    codec = "MP3", bitrateKbps = 192, contentType = "audio/mpeg"))
                adapter.restoreQueue(PlaybackQueue(listOf(track), 0), 0.0)
                adapter.startOrRestore()
                kotlinx.coroutines.withTimeout(5_000) { while (engine.request == null) kotlinx.coroutines.delay(10) }
                engine.emitState(PlaybackState.Playing)
                // A sustained quiet passage of a VBR original reads a steady 37 kbps.
                for (second in 0..40) {
                    engine.byteSample = app.naviamp.domain.playback.PlaybackStreamByteSample(
                        fileBytePosition = 4_600L * second, decodedSeconds = second.toDouble())
                    engine.emitProgress(PlaybackProgress(second.toDouble(), 180.0))
                }
                kotlinx.coroutines.delay(200)
                assertEquals(mp3At320, adapter.playbackQuality, "A possibly original file keeps the requested quality")
            } finally { adapter.stop() }
        }
    }

    private fun mp3At320Adapter(scope: kotlinx.coroutines.CoroutineScope, engine: RecordingPlaybackEngine, provider: MediaProvider) =
        NaviampCorePlaybackEngineAdapter(
            scope = scope,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings(wifiStreamingQuality = app.naviamp.domain.settings.StreamQualityPreference(
                mode = app.naviamp.domain.settings.StreamQualityMode.Transcode,
                codec = app.naviamp.domain.settings.StreamingCodec.Mp3, bitrateKbps = 320)) },
            isMobileData = { false },
            cacheSettings = { CacheSettings(audioCachingEnabled = false, unmeteredAudioPrefetchDepth = 0, meteredAudioPrefetchDepth = 0) },
        )

    @Test
    fun aLiveTranscodeIsSavedFromItsOwnStreamWhenCachingIsOn() = runTest {
        for (caching in listOf(true, false)) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                val fixture = FakeCoreMediaProvider(supportsStreamingTranscode = true)
                val audio = ByteArray(200_000) { (it % 211).toByte() }
                val downloads = kotlinx.coroutines.flow.MutableStateFlow(0)
                val provider = object : MediaProvider by fixture {
                    override val supportsPlaybackByteTransport = true
                    override suspend fun streamTrackBytes(request: app.naviamp.domain.StreamRequest, rangeHeader: String?, headOnly: Boolean,
                        onResponse: suspend (app.naviamp.domain.provider.ProviderMediaByteResponse) -> Unit,
                        writeChunk: suspend (ByteArray, Int) -> Unit): Boolean {
                        downloads.update { it + 1 }
                        onResponse(app.naviamp.domain.provider.ProviderMediaByteResponse(200, "audio/mpeg", null, null, "none"))
                        for (start in audio.indices step 50_000) writeChunk(audio.copyOfRange(start, start + 50_000), 50_000)
                        return true
                    }
                }
                val engine = RecordingPlaybackEngine()
                var saved: ByteArray? = null
                var savedQuality: StreamQuality? = null
                var expectedLength: Long? = -1
                val adapter = NaviampCorePlaybackEngineAdapter(
                    scope = this,
                    engine = engine,
                    providerSource = NaviampCoreMediaProviderSource { provider },
                    settings = { PlaybackSettings(wifiStreamingQuality = app.naviamp.domain.settings.StreamQualityPreference(
                        mode = app.naviamp.domain.settings.StreamQualityMode.Transcode,
                        codec = app.naviamp.domain.settings.StreamingCodec.Mp3, bitrateKbps = 320)) },
                    isMobileData = { false },
                    activeSourceId = { "source" },
                    cacheSettings = { CacheSettings(audioCachingEnabled = caching, unmeteredAudioPrefetchDepth = 0, meteredAudioPrefetchDepth = 0) },
                    cacheAudio = { _, _, _, _ -> error("The track must not be downloaded a second time") },
                    cacheStreamedAudio = { _, _, quality, expected, feed ->
                        savedQuality = quality
                        expectedLength = expected
                        var bytes = ByteArray(0)
                        val length = feed(object : app.naviamp.domain.cache.AudioRangeFile {
                            override suspend fun write(offset: Long, chunk: ByteArray, count: Int) {
                                bytes = bytes.copyOf(maxOf(bytes.size, offset.toInt() + count))
                                chunk.copyInto(bytes, offset.toInt(), 0, count)
                            }
                            override suspend fun read(offset: Long, count: Int) =
                                bytes.copyOfRange(offset.toInt(), minOf(offset.toInt() + count, bytes.size))
                        })
                        saved = bytes.copyOf(length.toInt())
                        app.naviamp.domain.cache.AudioRangeReader { offset, count ->
                            bytes.copyOfRange(offset.toInt(), minOf(offset.toInt() + count, bytes.size))
                        }
                    },
                )
                val flac = fixture.track.copy(audioInfo = app.naviamp.domain.AudioInfo(codec = "FLAC", bitrateKbps = 900, contentType = "audio/flac"))
                try {
                    adapter.playQueueSelection(PlaybackQueue(listOf(flac), 0), 0)
                    val url = kotlinx.coroutines.withTimeout(5_000) {
                        while (engine.request == null) kotlinx.coroutines.delay(5)
                        engine.request!!.url
                    }
                    assertTrue(url.startsWith("http://127.0.0.1:"), "The relay sees how a transcode ends")
                    assertEquals(false, engine.request!!.interruption?.isInterrupted, "The player can ask whether it was cut off")
                    assertTrue(fixture.streamRequests.isEmpty())
                    if (caching) {
                        // The copy completes at network speed, without the player having read a byte,
                        // and here before playback even reports Playing: its outcome must outlive that.
                        kotlinx.coroutines.withTimeout(5_000) { while (saved == null) kotlinx.coroutines.delay(5) }
                        kotlinx.coroutines.delay(50)
                        engine.emitState(PlaybackState.Playing)
                        assertTrue(kotlinx.coroutines.withTimeout(5_000) { adapter.awaitStreamedAudioCached(flac.id) })
                        // A later look-up, such as the waveform's second try, sees the same outcome.
                        assertTrue(adapter.awaitStreamedAudioCached(flac.id))
                        // A new selection replaces it: a track that is no longer chosen has no outcome.
                        adapter.stop()
                        assertFalse(adapter.awaitStreamedAudioCached(flac.id))
                        assertContentEquals(audio, saved)
                        assertEquals(StreamQuality.Transcoded(AudioCodec.Mp3, 320), savedQuality)
                        assertEquals(null, expectedLength)
                        assertEquals(1, downloads.value)
                    } else {
                        // Nothing is saved, so the download waits for the player to connect.
                        kotlinx.coroutines.delay(50)
                        assertEquals(0, downloads.value)
                        assertEquals(null, saved)
                    }
                } finally { adapter.stop() }
            }
        }
    }

    @Test
    fun aPreparedTranscodeCanReportACutOffAndOutlivesItsPreparation() = runTest {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val fixture = FakeCoreMediaProvider(supportsStreamingTranscode = true)
            val nextOpened = kotlinx.coroutines.CompletableDeferred<Unit>()
            val nextClosed = kotlinx.coroutines.CompletableDeferred<Unit>()
            val provider = object : MediaProvider by fixture {
                override val supportsPlaybackByteTransport = true
                override suspend fun streamTrackBytes(request: app.naviamp.domain.StreamRequest, rangeHeader: String?, headOnly: Boolean,
                    onResponse: suspend (app.naviamp.domain.provider.ProviderMediaByteResponse) -> Unit,
                    writeChunk: suspend (ByteArray, Int) -> Unit): Boolean {
                    onResponse(app.naviamp.domain.provider.ProviderMediaByteResponse(200, "audio/mpeg", null, null, "none"))
                    writeChunk(byteArrayOf(1, 2, 3), 3)
                    if (request.trackId.value != "next" || !nextOpened.complete(Unit)) return true
                    try { kotlinx.coroutines.awaitCancellation() } finally { nextClosed.complete(Unit) }
                }
            }
            val engine = RecordingPlaybackEngine()
            var settings = TranscodedGaplessSettings
            val adapter = NaviampCorePlaybackEngineAdapter(
                scope = this,
                engine = engine,
                providerSource = NaviampCoreMediaProviderSource { provider },
                settings = { settings },
                isMobileData = { false },
                activeSourceId = { "source" },
                // Prefetch is on, but the next track could not be saved in time.
                cacheSettings = { CacheSettings(audioCachingEnabled = true, unmeteredAudioPrefetchDepth = 1, meteredAudioPrefetchDepth = 1) },
                cacheAudio = { _, _, _, _ -> null },
                cacheStreamedAudio = { _, _, _, _, feed ->
                    feed(object : app.naviamp.domain.cache.AudioRangeFile {
                        override suspend fun write(offset: Long, chunk: ByteArray, count: Int) = Unit
                        override suspend fun read(offset: Long, count: Int) = ByteArray(0)
                    })
                    null
                },
            )
            suspend fun eventually(condition: () -> Boolean) =
                kotlinx.coroutines.withTimeout(5_000) { while (!condition()) kotlinx.coroutines.delay(5) }
            val next = fixture.track.copy(id = TrackId("next"))
            val last = fixture.track.copy(id = TrackId("last"))
            val queue = PlaybackQueue(listOf(fixture.track, next, last), 0)
            try {
                adapter.playQueueSelection(queue, 0)
                eventually { engine.request != null }
                engine.emitProgress(PlaybackProgress(175.0, 180.0))
                eventually { engine.preparedRequest != null }
                val prepared = engine.preparedRequest!!
                assertTrue(prepared.url.startsWith("http://127.0.0.1:"), "The relay sees how the prepared stream ends")
                assertEquals(false, assertNotNull(prepared.interruption).isInterrupted)
                kotlinx.coroutines.withTimeout(5_000) { nextOpened.await() }

                // The engine keeps the prepared stream although another quality is requested now.
                settings = settings.copy(wifiStreamingQuality = app.naviamp.domain.settings.StreamQualityPreference())
                adapter.applyAutomaticNavigation(PlaybackQueueNavigationCommand.Next)
                eventually { engine.requests.size == 2 }
                adapter.applyQueue(queue.next(app.naviamp.domain.queue.RepeatMode.Off), clearPreparedNext = true)
                engine.emitProgress(PlaybackProgress(175.0, 180.0))
                eventually { engine.preparedRequest?.mediaId == "last" }
                kotlinx.coroutines.delay(100)
                assertFalse(nextClosed.isCompleted, "Preparing or editing what follows must not cut off what plays")

                adapter.applyNavigation(PlaybackQueueNavigationCommand.Next)
                kotlinx.coroutines.withTimeout(5_000) { nextClosed.await() }
            } finally { adapter.stop() }
        }
    }

    @Test
    fun anErrorDiscardsTheTrackPreparedToFollow() = runTest {
        val provider = FakeCoreMediaProvider(supportsStreamingTranscode = true)
        val engine = RecordingPlaybackEngine()
        val adapter = playbackStreamAdapter(provider, engine)
        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track, provider.track.copy(id = TrackId("next"))), 0), 0)
        runCurrent()
        engine.emitProgress(PlaybackProgress(175.0, 180.0))
        runCurrent()
        assertEquals("next", engine.preparedRequest?.mediaId)

        engine.emitState(PlaybackState.Error("BASS playback failed."))
        runCurrent()

        assertEquals(null, engine.preparedRequest)
        adapter.startOrRestore()
        runCurrent()
        engine.emitProgress(PlaybackProgress(175.0, 180.0))
        runCurrent()
        assertEquals("next", engine.preparedRequest?.mediaId, "Resuming prepares it again")
    }

    @Test
    fun providerBytePlaybackAndSeekUseTheSharedRelayWithoutCachingAudio() = runTest {
        for (authenticated in listOf(true, false)) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                val fixture = FakeCoreMediaProvider()
                val provider = object : MediaProvider by fixture {
                    override val requiresAuthenticatedPlaybackTransport = authenticated
                    override val supportsPlaybackByteTransport = true
                    override suspend fun streamTrackBytes(request: app.naviamp.domain.StreamRequest, rangeHeader: String?, headOnly: Boolean,
                        onResponse: suspend (app.naviamp.domain.provider.ProviderMediaByteResponse) -> Unit,
                        writeChunk: suspend (ByteArray, Int) -> Unit): Boolean = false
                }
                val engine = RecordingPlaybackEngine()
                val requests = kotlinx.coroutines.channels.Channel<PlaybackRequest>(kotlinx.coroutines.channels.Channel.UNLIMITED)
                val adapter = NaviampCorePlaybackEngineAdapter(
                    scope = this,
                    engine = engine,
                    providerSource = NaviampCoreMediaProviderSource { provider },
                    settings = { PlaybackSettings() },
                    cacheSettings = { CacheSettings(audioCachingEnabled = false, unmeteredAudioPrefetchDepth = 0, meteredAudioPrefetchDepth = 0) },
                    cacheAudio = { _, _, _, _ -> error("Authenticated playback must not wait for a full download") },
                )
                adapter.attach(object : NaviampCorePlaybackObserver {
                    override fun onStateChanged(state: PlaybackState) {
                        if (state == PlaybackState.Playing) engine.request?.let { requests.trySend(it) }
                    }
                    override fun onProgressChanged(progress: PlaybackProgress) = Unit
                    override fun onMetadataChanged(metadata: PlaybackStreamMetadata) = Unit
                })
                try {
                    adapter.playQueueSelection(PlaybackQueue(listOf(fixture.track), 0), 0)
                    val initial = kotlinx.coroutines.withTimeout(5_000) { requests.receive() }
                    assertTrue(initial.url.startsWith("http://127.0.0.1:"))
                    assertTrue(fixture.streamRequests.isEmpty())
                    adapter.seek(12.0)
                    val resumed = kotlinx.coroutines.withTimeout(5_000) { requests.receive() }
                    assertTrue(resumed.url.startsWith("http://127.0.0.1:"))
                    assertTrue(initial.url != resumed.url, "A restarted seek must revoke the previous native reader")
                    assertEquals(PlaybackSource.ProviderStreamCacheDisabled, adapter.playbackSource)
                } finally { adapter.stop(); requests.close() }
            }
        }
    }

    @Test
    fun wifiUpgradePreservesCurrentTrackAndUsesCachedFallbackAfterFailure() = runTest {
        val provider = FakeCoreMediaProvider(supportsStreamingTranscode = true)
        val engine = RecordingPlaybackEngine()
        val lowQuality = StreamQuality.Transcoded(AudioCodec.Opus, 128)
        var mobile = true
        val assets = object : PlaybackAudioAssetRepository {
            override suspend fun downloadedAudio(sourceId: String, trackId: TrackId) = null
            override suspend fun downloadedAudio(sourceId: String, trackId: TrackId, quality: StreamQuality) = null
            override suspend fun cachedAudio(sourceId: String, trackId: TrackId, quality: StreamQuality) = null
            override suspend fun cachedAudio(sourceId: String, trackId: TrackId) =
                PlaybackLocalAudio("/cache/${trackId.value}", "file:///cache/${trackId.value}", quality = lowQuality)
        }
        val writes = mutableListOf<StreamQuality>()
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this, engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings(upgradeCachedAudioOnWifi = true) },
            activeSourceId = { "source" }, isMobileData = { mobile }, audioAssets = assets,
            cacheSettings = { CacheSettings(audioCachingEnabled = true, unmeteredAudioPrefetchDepth = 2, meteredAudioPrefetchDepth = 2) },
            cacheAudio = { _, _, _, quality -> writes += quality; error("Upgrade interrupted") },
        )
        val next = provider.track.copy(id = TrackId("next"))
        val queue = PlaybackQueue(listOf(provider.track, next, provider.track.copy(id = TrackId("later"))), 0)
        adapter.playQueueSelection(queue, 0)
        advanceUntilIdle()
        assertEquals("file:///cache/core-track", engine.request?.url)
        assertTrue(writes.isEmpty())
        mobile = false
        advanceUntilIdle()
        assertEquals(1, engine.requests.size)
        adapter.playQueueSelection(queue, 1)
        advanceUntilIdle()
        assertTrue(writes.isNotEmpty())
        assertTrue(writes.all { it == StreamQuality.Original })
        assertEquals(StreamQuality.Original, adapter.playbackQuality)
        assertEquals("file:///cache/next", engine.request?.fallbackUrl)
        engine.emitDownloadFallback()
        assertEquals(PlaybackSource.CachedFile, adapter.playbackSource)
        assertEquals(lowQuality, adapter.playbackQuality)
    }

    @Test
    fun unsupportedProviderFormatIsRetriedAsACompatibleServerTranscode() = runTest {
        val provider = FakeCoreMediaProvider(supportsStreamingTranscode = true)
        val engine = RecordingPlaybackEngine()
        val states = mutableListOf<PlaybackState>()
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings() },
            activeSourceId = { "source" },
        )
        adapter.attach(object : NaviampCorePlaybackObserver {
            override fun onStateChanged(state: PlaybackState) { states += state }
            override fun onProgressChanged(progress: PlaybackProgress) = Unit
            override fun onMetadataChanged(metadata: PlaybackStreamMetadata) = Unit
        })

        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track), 0), 0)
        advanceUntilIdle()
        engine.emitState(
            PlaybackState.Error(
                message = "BASS URL stream creation failed: unsupported file format",
                reason = app.naviamp.domain.playback.PlaybackFailureReason.UnsupportedFormat,
            ),
        )
        advanceUntilIdle()

        assertEquals(2, engine.requests.size)
        assertEquals(
            StreamQuality.Transcoded(AudioCodec.Mp3, 320),
            provider.streamRequests.last().quality,
        )
        assertEquals(PlaybackSource.ProviderStream, adapter.playbackSource)
        assertTrue(states.none { it is PlaybackState.Error })
        assertEquals(PlaybackState.Playing, states.last())
    }

    @Test
    fun unstreamableProviderTrackIsCachedAndRetriedFromItsLocalFile() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine()
        val cachedTracks = mutableListOf<TrackId>()
        val states = mutableListOf<PlaybackState>()
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings() },
            activeSourceId = { "source" },
            cacheAudio = { _, _, track, _ ->
                cachedTracks += track.id
                PlaybackLocalAudio(
                    path = "/cache/${track.id.value}.m4a",
                    uri = "file:///cache/${track.id.value}.m4a",
                    quality = StreamQuality.Original,
                )
            },
        )
        adapter.attach(object : NaviampCorePlaybackObserver {
            override fun onStateChanged(state: PlaybackState) { states += state }
            override fun onProgressChanged(progress: PlaybackProgress) = Unit
            override fun onMetadataChanged(metadata: PlaybackStreamMetadata) = Unit
        })

        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track), 0), 0)
        advanceUntilIdle()
        engine.emitState(
            PlaybackState.Error(
                message = "BASS URL stream creation failed: unstreamable file",
                reason = app.naviamp.domain.playback.PlaybackFailureReason.UnstreamableNetworkSource,
            ),
        )
        advanceUntilIdle()

        assertEquals(listOf(provider.track.id), cachedTracks)
        assertEquals(
            listOf("https://example.test/core-track", "file:///cache/core-track.m4a"),
            engine.requests.map(PlaybackRequest::url),
        )
        assertEquals(PlaybackSource.CachedFile, adapter.playbackSource)
        assertTrue(states.none { it is PlaybackState.Error })
        assertEquals(PlaybackState.Playing, states.last())
    }

    @Test
    fun failedUnstreamableRecoveryPublishesOriginalErrorWithoutRetrying() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine()
        val states = mutableListOf<PlaybackState>()
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings() },
            activeSourceId = { "source" },
            cacheAudio = { _, _, _, _ -> null },
        )
        adapter.attach(object : NaviampCorePlaybackObserver {
            override fun onStateChanged(state: PlaybackState) { states += state }
            override fun onProgressChanged(progress: PlaybackProgress) = Unit
            override fun onMetadataChanged(metadata: PlaybackStreamMetadata) = Unit
        })
        val error = PlaybackState.Error(
            message = "BASS URL stream creation failed: unstreamable file",
            reason = app.naviamp.domain.playback.PlaybackFailureReason.UnstreamableNetworkSource,
        )

        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track), 0), 0)
        advanceUntilIdle()
        engine.emitState(error)
        advanceUntilIdle()

        assertEquals(1, engine.requests.size)
        assertEquals(error, states.last())
    }

    @Test
    fun stoppingPlaybackCancelsAnUnstreamableRecoveryDownload() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine()
        val cacheStarted = CompletableDeferred<Unit>()
        val finishCache = CompletableDeferred<Unit>()
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings() },
            activeSourceId = { "source" },
            cacheAudio = { _, _, track, _ ->
                cacheStarted.complete(Unit)
                finishCache.await()
                PlaybackLocalAudio("/cache/${track.id.value}.m4a", "file:///cache/${track.id.value}.m4a")
            },
        )

        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track), 0), 0)
        advanceUntilIdle()
        engine.emitState(
            PlaybackState.Error(
                message = "unstreamable",
                reason = app.naviamp.domain.playback.PlaybackFailureReason.UnstreamableNetworkSource,
            ),
        )
        cacheStarted.await()
        adapter.stop()
        finishCache.complete(Unit)
        advanceUntilIdle()

        assertEquals(1, engine.requests.size)
    }

    @Test
    fun explicitStopPublishesStoppedAndRejectsLateEngineCallbacks() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine()
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this, engine = engine, providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings() },
        )
        val states = mutableListOf<PlaybackState>()
        val progress = mutableListOf<PlaybackProgress>()
        adapter.attach(object : NaviampCorePlaybackObserver {
            override fun onStateChanged(state: PlaybackState) { states += state }
            override fun onProgressChanged(value: PlaybackProgress) { progress += value }
            override fun onMetadataChanged(metadata: PlaybackStreamMetadata) = Unit
        })
        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track), 0), 0)
        advanceUntilIdle()
        assertEquals(PlaybackState.Playing, states.last())

        adapter.stop()

        assertEquals(PlaybackState.Stopped, states.last())
        assertEquals(PlaybackProgress.Unknown, progress.last())
        val stoppedStates = states.toList()
        val stoppedProgress = progress.toList()
        engine.emitState(PlaybackState.Playing)
        engine.emitProgress(PlaybackProgress(25.0, 180.0))
        engine.emitState(PlaybackState.Stopped)
        assertEquals(stoppedStates, states)
        assertEquals(stoppedProgress, progress)
    }

    @Test
    fun downloadedPlaybackPublishesItsEffectiveQualityAndPreparesDownloadedNext() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine().apply {
            emittedProgress = PlaybackProgress(173.0, 180.0)
        }
        val downloadedQuality = StreamQuality.Transcoded(AudioCodec.Opus, 128)
        val audioAssets = object : PlaybackAudioAssetRepository {
            override suspend fun downloadedAudio(sourceId: String, trackId: TrackId) =
                PlaybackLocalAudio(
                    path = "/downloads/${trackId.value}.ogg",
                    uri = "file:///downloads/${trackId.value}.ogg",
                    quality = downloadedQuality,
                )

            override suspend fun downloadedAudio(sourceId: String, trackId: TrackId, quality: StreamQuality) =
                downloadedAudio(sourceId, trackId)

            override suspend fun cachedAudio(sourceId: String, trackId: TrackId, quality: StreamQuality) = null
        }
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = {
                PlaybackSettings(
                    gaplessEnabled = true,
                    downloadedTrackPlayback = DownloadedTrackPlayback.PreferDownloaded,
                )
            },
            activeSourceId = { "source" },
            audioAssets = audioAssets,
        )
        val sourceEvents = mutableListOf<Pair<PlaybackSource, StreamQuality?>>()
        adapter.attach(object : NaviampCorePlaybackObserver {
            override fun onStateChanged(state: PlaybackState) = Unit
            override fun onProgressChanged(progress: PlaybackProgress) = Unit
            override fun onMetadataChanged(metadata: PlaybackStreamMetadata) = Unit
            override fun onSourceChanged(source: PlaybackSource, quality: StreamQuality?) {
                sourceEvents += source to quality
            }
        })
        val next = provider.track.copy(id = TrackId("next"), title = "Next")

        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track, next), 0), 0)
        advanceUntilIdle()

        assertEquals("file:///downloads/core-track.ogg", engine.request?.url)
        assertEquals("file:///downloads/next.ogg", engine.preparedRequest?.url)
        assertEquals(PlaybackSource.DownloadedFile, adapter.playbackSource)
        assertEquals(downloadedQuality, adapter.playbackQuality)
        val expectedSourceEvents: List<Pair<PlaybackSource, StreamQuality?>> =
            listOf(PlaybackSource.DownloadedFile to downloadedQuality)
        assertEquals(expectedSourceEvents, sourceEvents)
    }

    @Test
    fun serverPreferredPlaybackPublishesDownloadedQualityWhenEngineUsesFallback() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine()
        val downloadedQuality = StreamQuality.Transcoded(AudioCodec.Opus, 128)
        val audioAssets = object : PlaybackAudioAssetRepository {
            override suspend fun downloadedAudio(sourceId: String, trackId: TrackId) =
                PlaybackLocalAudio(
                    path = "/downloads/${trackId.value}.ogg",
                    uri = "file:///downloads/${trackId.value}.ogg",
                    quality = downloadedQuality,
                )

            override suspend fun downloadedAudio(sourceId: String, trackId: TrackId, quality: StreamQuality) =
                downloadedAudio(sourceId, trackId)

            override suspend fun cachedAudio(sourceId: String, trackId: TrackId, quality: StreamQuality) = null
        }
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = {
                PlaybackSettings(downloadedTrackPlayback = DownloadedTrackPlayback.PreferServer)
            },
            activeSourceId = { "source" },
            audioAssets = audioAssets,
        )
        val sourceEvents = mutableListOf<Pair<PlaybackSource, StreamQuality?>>()
        adapter.attach(object : NaviampCorePlaybackObserver {
            override fun onStateChanged(state: PlaybackState) = Unit
            override fun onProgressChanged(progress: PlaybackProgress) = Unit
            override fun onMetadataChanged(metadata: PlaybackStreamMetadata) = Unit
            override fun onSourceChanged(source: PlaybackSource, quality: StreamQuality?) {
                sourceEvents += source to quality
            }
        })

        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track), 0), 0)
        advanceUntilIdle()
        assertEquals(StreamQuality.Original, adapter.playbackQuality)

        engine.emitDownloadFallback()

        assertEquals(PlaybackSource.DownloadedFile, adapter.playbackSource)
        assertEquals(downloadedQuality, adapter.playbackQuality)
        assertEquals(
            PlaybackSource.DownloadedFile to downloadedQuality,
            sourceEvents.last(),
        )
    }

    @Test
    fun downloadedPlaybackDoesNotRequireAnOnlineProviderSession() = runTest {
        val engine = RecordingPlaybackEngine()
        val track = FakeCoreMediaProvider().track
        val audioAssets = object : PlaybackAudioAssetRepository {
            override suspend fun downloadedAudio(sourceId: String, trackId: TrackId) =
                PlaybackLocalAudio(
                    path = "/downloads/${trackId.value}.mp3",
                    uri = "file:///downloads/${trackId.value}.mp3",
                    quality = StreamQuality.Original,
                )

            override suspend fun downloadedAudio(sourceId: String, trackId: TrackId, quality: StreamQuality) =
                downloadedAudio(sourceId, trackId)

            override suspend fun cachedAudio(sourceId: String, trackId: TrackId, quality: StreamQuality) = null
        }
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { null },
            settings = { PlaybackSettings(downloadedTrackPlayback = DownloadedTrackPlayback.PreferDownloaded) },
            activeSourceId = { "source" },
            audioAssets = audioAssets,
        )

        adapter.playQueueSelection(PlaybackQueue(listOf(track), 0), 0)
        advanceUntilIdle()

        assertEquals("file:///downloads/core-track.mp3", engine.request?.url)
        assertEquals(PlaybackSource.DownloadedFile, adapter.playbackSource)
    }

    @Test
    fun serverPreferredPlaybackKeepsDownloadedAudioAsItsOfflineFallback() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine()
        val localAudio = PlaybackLocalAudio(
            path = "/downloads/${provider.track.id.value}.mp3",
            uri = "file:///downloads/${provider.track.id.value}.mp3",
            quality = StreamQuality.Original,
        )
        val audioAssets = object : PlaybackAudioAssetRepository {
            override suspend fun downloadedAudio(sourceId: String, trackId: TrackId) = localAudio

            override suspend fun downloadedAudio(
                sourceId: String,
                trackId: TrackId,
                quality: StreamQuality,
            ) = localAudio

            override suspend fun cachedAudio(
                sourceId: String,
                trackId: TrackId,
                quality: StreamQuality,
            ): PlaybackLocalAudio? = null
        }
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings(downloadedTrackPlayback = DownloadedTrackPlayback.PreferServer) },
            activeSourceId = { "source" },
            audioAssets = audioAssets,
        )

        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track), 0), 0)
        advanceUntilIdle()

        assertEquals(
            provider.streamUrl(app.naviamp.domain.StreamRequest(provider.track.id, StreamQuality.Original)),
            engine.request?.url,
        )
        assertEquals(localAudio.uri, engine.request?.fallbackUrl)
        assertEquals(PlaybackSource.ProviderStreamCacheDisabled, adapter.playbackSource)
    }

    @Test
    fun providerCertificatePolicyIsAppliedBeforeNativeStreamPlayback() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine().apply { recordCertificatePolicy = true }
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings() },
            verifyProviderNetworkCertificates = { false },
        )

        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track), 0), 0)
        advanceUntilIdle()

        assertEquals(listOf("verify:false", "play:core-track"), engine.events.takeLast(2))
    }

    @Test
    fun nativeVisualizerSamplingRunsOnlyWhileSharedDisplayRequestsFrames() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine()
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings() },
            visualizerFrameIntervalMillis = 33L,
            visualizerWorkContext = StandardTestDispatcher(testScheduler),
        )
        val frames = mutableListOf<PlaybackVisualizerFrame?>()
        adapter.attach(object : NaviampCorePlaybackObserver {
            override fun onStateChanged(state: PlaybackState) = Unit
            override fun onProgressChanged(progress: PlaybackProgress) = Unit
            override fun onMetadataChanged(metadata: PlaybackStreamMetadata) = Unit
            override fun onVisualizerFrameChanged(frame: PlaybackVisualizerFrame?) { frames += frame }
        })

        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track), 0), 0)
        advanceUntilIdle()
        assertEquals(0, engine.visualizerReads)

        adapter.setVisualizerFramesEnabled(true)
        runCurrent()
        assertEquals(1, engine.visualizerReads)
        advanceTimeBy(99L)
        runCurrent()
        assertEquals(4, engine.visualizerReads)
        assertEquals(
            List<PlaybackVisualizerFrame?>(4) { PlaybackVisualizerFrame(listOf(0.5f), 1L) },
            frames,
        )

        adapter.setVisualizerFramesEnabled(false)
        advanceTimeBy(99L)
        runCurrent()
        assertEquals(4, engine.visualizerReads)
        assertEquals(null, frames.last())
    }

    @Test
    fun startingPlaybackPrefetchesTheConfiguredUpcomingQueueDepth() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine()
        val cachedTrackIds = mutableListOf<String>()
        val preparedSidecarIds = mutableListOf<String>()
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings() },
            activeSourceId = { "source" },
            cacheSettings = { CacheSettings(audioCachingEnabled = true, unmeteredAudioPrefetchDepth = 2, meteredAudioPrefetchDepth = 2) },
            cacheAudio = { _, _, track, _ ->
                cachedTrackIds += track.id.value
                PlaybackLocalAudio("/cache/${track.id.value}", "file:///cache/${track.id.value}")
            },
            preparePrefetchedSidecars = { _, _, track, _, _ ->
                preparedSidecarIds += track.id.value
                app.naviamp.domain.playback.PlaybackSidecarPrepResult()
            },
        )
        val nextOne = provider.track.copy(id = TrackId("next-1"), title = "Next One")
        val nextTwo = provider.track.copy(id = TrackId("next-2"), title = "Next Two")
        val later = provider.track.copy(id = TrackId("later"), title = "Later")

        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track, nextOne, nextTwo, later), 0), 0)
        advanceUntilIdle()

        assertEquals(listOf("next-1", "next-2"), cachedTrackIds)
        assertEquals(listOf("next-1"), preparedSidecarIds)
    }

    @Test
    fun prefetchWaitsUntilTheCurrentStreamIsPlaying() = runTest {
        // #829: downloading upcoming tracks while the first stream fills its buffer starves it.
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine(startsLoading = true)
        val cachedTrackIds = mutableListOf<String>()
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings() },
            activeSourceId = { "source" },
            cacheSettings = { CacheSettings(audioCachingEnabled = true, unmeteredAudioPrefetchDepth = 2, meteredAudioPrefetchDepth = 2) },
            cacheAudio = { _, _, track, _ ->
                cachedTrackIds += track.id.value
                PlaybackLocalAudio("/cache/${track.id.value}", "file:///cache/${track.id.value}")
            },
        )
        val queue = PlaybackQueue(
            listOf(provider.track) + (1..2).map { provider.track.copy(id = TrackId("next-$it")) },
            0,
        )

        adapter.playQueueSelection(queue, 0)
        advanceUntilIdle()
        assertEquals(provider.track.id.value, engine.request?.mediaId, "The current stream starts at once")
        assertEquals(emptyList(), cachedTrackIds, "No prefetch download competes with the starting stream")

        engine.emitState(PlaybackState.Playing)
        advanceUntilIdle()
        assertEquals(listOf("next-1", "next-2"), cachedTrackIds)
    }

    @Test
    fun streamStartWaitsOnlyForTheCurrentTrackWhileItLoads() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine(startsLoading = true)
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings() },
            activeSourceId = { "source" },
        )
        val other = provider.track.copy(id = TrackId("other"))
        adapter.awaitStreamStarted(provider.track.id) // Nothing is starting yet.

        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track, other), 0), 0)
        advanceUntilIdle()
        adapter.awaitStreamStarted(other.id) // Only the starting track waits.
        val waiting = async { adapter.awaitStreamStarted(provider.track.id) }
        advanceUntilIdle()
        assertFalse(waiting.isCompleted, "Waits while the first buffer fills")

        engine.emitState(PlaybackState.Playing)
        advanceUntilIdle()
        assertTrue(waiting.isCompleted)
    }

    @Test
    fun streamStartWaitEndsWhenTheStreamFails() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine(startsLoading = true)
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings() },
            activeSourceId = { "source" },
        )
        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track), 0), 0)
        advanceUntilIdle()
        val waiting = async { adapter.awaitStreamStarted(provider.track.id) }
        advanceUntilIdle()

        engine.emitState(PlaybackState.Error("network"))
        advanceUntilIdle()
        assertTrue(waiting.isCompleted, "A failed start never leaves a waiter hanging")
    }

    @Test
    fun stoppingOrPreviewingDuringLoadingReleasesStreamStartWaiters() = runTest {
        for (abandon in listOf<(NaviampCorePlaybackEngineAdapter) -> Unit>({ it.stop() }, { it.prepareForPreview() })) {
            val provider = FakeCoreMediaProvider()
            val engine = RecordingPlaybackEngine(startsLoading = true)
            val adapter = NaviampCorePlaybackEngineAdapter(
                scope = this,
                engine = engine,
                providerSource = NaviampCoreMediaProviderSource { provider },
                settings = { PlaybackSettings() },
                activeSourceId = { "source" },
            )
            adapter.playQueueSelection(PlaybackQueue(listOf(provider.track), 0), 0)
            advanceUntilIdle()
            val waiting = async { adapter.awaitStreamStarted(provider.track.id) }
            advanceUntilIdle()
            assertFalse(waiting.isCompleted)

            abandon(adapter)
            advanceUntilIdle()
            assertTrue(waiting.isCompleted, "An abandoned start never leaves a waiter hanging")
        }
    }

    @Test
    fun queueEditWhileTheNextTrackResolvesDoesNotStartPrefetchEarly() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine()
        val cachedTrackIds = mutableListOf<String>()
        val second = provider.track.copy(id = TrackId("second"))
        var holdResolution: CompletableDeferred<Unit>? = null
        val assets = object : app.naviamp.domain.playback.PlaybackAudioAssetRepository by
            app.naviamp.domain.playback.emptyPlaybackAudioAssetRepository() {
            override suspend fun downloadedAudio(sourceId: String, trackId: TrackId): PlaybackLocalAudio? {
                if (trackId == second.id) holdResolution?.await()
                return null
            }
        }
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings() },
            activeSourceId = { "source" },
            cacheSettings = { CacheSettings(audioCachingEnabled = true, unmeteredAudioPrefetchDepth = 1, meteredAudioPrefetchDepth = 1) },
            audioAssets = assets,
            cacheAudio = { _, _, track, _ ->
                cachedTrackIds += track.id.value
                PlaybackLocalAudio("/cache/${track.id.value}", "file:///cache/${track.id.value}")
            },
        )
        val third = provider.track.copy(id = TrackId("third"))
        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track, second, third), 0), 0)
        advanceUntilIdle()
        cachedTrackIds.clear()

        holdResolution = CompletableDeferred()
        adapter.applyNavigation(PlaybackQueueNavigationCommand.Next)
        advanceUntilIdle()
        val edited = PlaybackQueue(listOf(provider.track, second, third, provider.track.copy(id = TrackId("fourth"))), 1)
        adapter.applyQueue(edited, clearPreparedNext = false)
        advanceUntilIdle()
        assertEquals(emptyList(), cachedTrackIds, "The previous track's Playing does not count for the starting one")

        holdResolution!!.complete(Unit)
        advanceUntilIdle()
        assertEquals("second", engine.request?.mediaId)
        assertEquals(listOf("third"), cachedTrackIds)
    }

    @Test
    fun transcodeRetryStartsTheOriginalAttemptsPrefetchAtTheQueuesQuality() = runTest {
        val provider = FakeCoreMediaProvider(supportsStreamingTranscode = true)
        val engine = RecordingPlaybackEngine(startsLoading = true)
        val prefetched = mutableListOf<Pair<String, StreamQuality>>()
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings() },
            activeSourceId = { "source" },
            cacheSettings = { CacheSettings(audioCachingEnabled = true, unmeteredAudioPrefetchDepth = 1, meteredAudioPrefetchDepth = 1) },
            cacheAudio = { _, _, track, quality ->
                prefetched += track.id.value to quality
                PlaybackLocalAudio("/cache/${track.id.value}", "file:///cache/${track.id.value}")
            },
        )
        val next = provider.track.copy(id = TrackId("next"))
        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track, next), 0), 0)
        advanceUntilIdle()
        val queueQuality = provider.streamRequests.first().quality

        engine.emitState(PlaybackState.Error("Unsupported", app.naviamp.domain.playback.PlaybackFailureReason.UnsupportedFormat))
        advanceUntilIdle()
        assertEquals(2, engine.requests.size, "The transcode retry started")
        assertEquals(emptyList(), prefetched, "Nothing competes with the retry's first buffer")

        engine.emitState(PlaybackState.Playing)
        engine.emitState(PlaybackState.Playing)
        advanceUntilIdle()
        assertEquals(listOf("next" to queueQuality), prefetched, "Started once, at the queue's quality")
    }

    @Test
    fun prefetchDepthFollowsTheNetworkAndSwitchesWhenTheNetworkChanges() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine()
        val cachedTrackIds = mutableListOf<String>()
        var network = NetworkMetering.Unmetered
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings() },
            networkMetering = NetworkMeteringSource { network },
            activeSourceId = { "source" },
            cacheSettings = { CacheSettings(unmeteredAudioPrefetchDepth = 2, meteredAudioPrefetchDepth = 0) },
            cacheAudio = { _, _, track, _ ->
                cachedTrackIds += track.id.value
                PlaybackLocalAudio("/cache/${track.id.value}", "file:///cache/${track.id.value}")
            },
        )
        val queue = PlaybackQueue(
            listOf(provider.track) + (1..3).map { provider.track.copy(id = TrackId("next-$it")) },
            0,
        )

        adapter.playQueueSelection(queue, 0)
        advanceUntilIdle()
        assertEquals(listOf("next-1", "next-2"), cachedTrackIds)

        network = NetworkMetering.Metered
        adapter.applyAutomaticNavigation(PlaybackQueueNavigationCommand.Next)
        advanceUntilIdle()
        assertEquals(listOf("next-1", "next-2"), cachedTrackIds, "Mobile depth 0 starts no new prefetch work")
        assertEquals("next-1", engine.request?.mediaId, "Playback continues after leaving Wi-Fi")
        assertEquals(0, engine.stopCalls)

        network = NetworkMetering.Unmetered
        adapter.applyAutomaticNavigation(PlaybackQueueNavigationCommand.Next)
        advanceUntilIdle()
        assertEquals(listOf("next-1", "next-2", "next-3"), cachedTrackIds)
    }

    @Test
    fun hostWithoutMeteringUsesTheWifiDepthAndObservedUnknownUsesTheMobileDepth() = runTest {
        suspend fun cachedWith(source: NetworkMeteringSource?): List<String> {
            val provider = FakeCoreMediaProvider()
            val cached = mutableListOf<String>()
            val adapter = NaviampCorePlaybackEngineAdapter(
                scope = this,
                engine = RecordingPlaybackEngine(),
                providerSource = NaviampCoreMediaProviderSource { provider },
                settings = { PlaybackSettings() },
                networkMetering = source,
                activeSourceId = { "source" },
                cacheSettings = { CacheSettings(unmeteredAudioPrefetchDepth = 2, meteredAudioPrefetchDepth = 1) },
                cacheAudio = { _, _, track, _ ->
                    cached += track.id.value
                    PlaybackLocalAudio("/cache/${track.id.value}", "file:///cache/${track.id.value}")
                },
            )
            adapter.playQueueSelection(
                PlaybackQueue(listOf(provider.track) + (1..3).map { provider.track.copy(id = TrackId("next-$it")) }, 0),
                0,
            )
            advanceUntilIdle()
            return cached
        }

        assertEquals(listOf("next-1", "next-2"), cachedWith(null))
        assertEquals(listOf("next-1"), cachedWith(NetworkMeteringSource { NetworkMetering.Unknown }))
    }

    @Test
    fun leavingWifiDuringPrefetchKeepsTheInFlightTrackAndStopsWorkBeyondTheMobileDepth() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine()
        val cachedTrackIds = mutableListOf<String>()
        var network = NetworkMetering.Unmetered
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings() },
            networkMetering = NetworkMeteringSource { network },
            activeSourceId = { "source" },
            cacheSettings = { CacheSettings(unmeteredAudioPrefetchDepth = 10, meteredAudioPrefetchDepth = 1) },
            cacheAudio = { _, _, track, _ ->
                network = NetworkMetering.Metered
                cachedTrackIds += track.id.value
                PlaybackLocalAudio("/cache/${track.id.value}", "file:///cache/${track.id.value}")
            },
        )
        val queue = PlaybackQueue(
            listOf(provider.track) + (1..3).map { provider.track.copy(id = TrackId("next-$it")) },
            0,
        )

        adapter.playQueueSelection(queue, 0)
        advanceUntilIdle()

        assertEquals(listOf("next-1"), cachedTrackIds)
        assertEquals(provider.track.id.value, engine.request?.mediaId)
    }

    @Test
    fun automaticTransitionsReusePrefetchedAudioAndAdvanceTheSidecarHorizon() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine()
        val cachedTrackIds = mutableListOf<String>()
        val preparedSidecarIds = mutableListOf<String>()
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings() },
            activeSourceId = { "source" },
            cacheSettings = { CacheSettings(audioCachingEnabled = true, unmeteredAudioPrefetchDepth = 2, meteredAudioPrefetchDepth = 2) },
            cacheAudio = { _, _, track, _ ->
                cachedTrackIds += track.id.value
                PlaybackLocalAudio("/cache/${track.id.value}", "file:///cache/${track.id.value}")
            },
            preparePrefetchedSidecars = { _, _, track, _, _ ->
                preparedSidecarIds += track.id.value
                app.naviamp.domain.playback.PlaybackSidecarPrepResult()
            },
        )
        val nextOne = provider.track.copy(id = TrackId("next-1"), title = "Next One")
        val nextTwo = provider.track.copy(id = TrackId("next-2"), title = "Next Two")
        val nextThree = provider.track.copy(id = TrackId("next-3"), title = "Next Three")
        val queue = PlaybackQueue(listOf(provider.track, nextOne, nextTwo, nextThree), 0)

        adapter.playQueueSelection(queue, 0)
        advanceUntilIdle()
        adapter.applyAutomaticNavigation(PlaybackQueueNavigationCommand.Next)
        advanceUntilIdle()

        assertEquals(listOf("next-1", "next-2", "next-3"), cachedTrackIds)
        assertEquals(listOf("next-1", "next-2"), preparedSidecarIds)
    }

    private fun kotlinx.coroutines.test.TestScope.playbackStreamAdapter(
        provider: FakeCoreMediaProvider,
        engine: RecordingPlaybackEngine,
        settings: () -> PlaybackSettings = { TranscodedGaplessSettings },
        savedTrackIds: Set<String> = emptySet(),
    ) = NaviampCorePlaybackEngineAdapter(
        scope = this,
        engine = engine,
        providerSource = NaviampCoreMediaProviderSource { provider },
        settings = settings,
        activeSourceId = { "source" },
        audioAssets = if (savedTrackIds.isEmpty()) {
            app.naviamp.domain.playback.emptyPlaybackAudioAssetRepository()
        } else {
            localAssets(savedTrackIds)
        },
    )

    @Test
    fun everyPlaybackNamesItsOwnStreamAndAPreparedStreamKeepsItsName() = runTest {
        val provider = FakeCoreMediaProvider(supportsStreamingTranscode = true)
        val engine = RecordingPlaybackEngine()
        val adapter = playbackStreamAdapter(provider, engine)
        adapter.applyRepeatMode(app.naviamp.domain.queue.RepeatMode.Track)
        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track), 0), 0)
        runCurrent()
        val first = assertNotNull(adapter.playbackStream)
        assertNotNull(first.playbackId)
        assertEquals(provider.streamRequests.single(), first)

        engine.emitProgress(PlaybackProgress(175.0, 180.0))
        runCurrent()
        val prepared = provider.streamRequests.last()
        assertEquals(first.trackId, prepared.trackId)
        assertTrue(prepared.playbackId != first.playbackId, "A repeat is another playback")
        assertEquals(first, adapter.playbackStream, "Preparing must not rename what still plays")

        adapter.replayCurrent(0.0)
        runCurrent()
        assertEquals(prepared, adapter.playbackStream)

        adapter.seek(60.0)
        runCurrent()
        val sought = assertNotNull(adapter.playbackStream)
        assertEquals(provider.streamRequests.last(), sought)
        assertTrue(sought.playbackId !in setOf(first.playbackId, prepared.playbackId))
    }

    @Test
    fun anAdoptedPreparedStreamIsReportedAtTheQualityItWasRequestedWith() = runTest {
        val provider = FakeCoreMediaProvider(supportsStreamingTranscode = true)
        val engine = RecordingPlaybackEngine()
        var settings = TranscodedGaplessSettings
        val adapter = playbackStreamAdapter(provider, engine, settings = { settings })
        val next = provider.track.copy(id = TrackId("next"))
        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track, next), 0), 0)
        runCurrent()
        engine.emitProgress(PlaybackProgress(175.0, 180.0))
        runCurrent()
        val prepared = provider.streamRequests.last()

        // As when the network changes between preparing and playing: the engine keeps its stream.
        settings = settings.copy(wifiStreamingQuality = app.naviamp.domain.settings.StreamQualityPreference())
        adapter.applyAutomaticNavigation(PlaybackQueueNavigationCommand.Next)
        runCurrent()

        assertEquals(prepared, adapter.playbackStream)
        assertTrue(provider.streamRequests.last().playbackId != prepared.playbackId)
    }

    @Test
    fun anAutomaticAdvanceRequestsThePreparedStreamAgainInsteadOfAnother() = runTest {
        val provider = FakeCoreMediaProvider(supportsStreamingTranscode = true)
        val engine = RecordingPlaybackEngine()
        val adapter = playbackStreamAdapter(provider, engine)
        val next = provider.track.copy(id = TrackId("next"))
        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track, next), 0), 0)
        runCurrent()
        engine.emitProgress(PlaybackProgress(175.0, 180.0))
        runCurrent()
        val prepared = provider.streamRequests.last()

        adapter.applyAutomaticNavigation(PlaybackQueueNavigationCommand.Next)
        runCurrent()

        assertEquals(prepared, adapter.playbackStream)
        assertEquals(prepared, provider.streamRequests.last())
        assertEquals(3, provider.streamRequests.size)
    }

    @Test
    fun aManualSkipDoesNotReportTheDiscardedPreparedStream() = runTest {
        val provider = FakeCoreMediaProvider(supportsStreamingTranscode = true)
        val engine = RecordingPlaybackEngine()
        val adapter = playbackStreamAdapter(provider, engine)
        val next = provider.track.copy(id = TrackId("next"))
        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track, next), 0), 0)
        runCurrent()
        engine.emitProgress(PlaybackProgress(175.0, 180.0))
        runCurrent()
        val prepared = provider.streamRequests.last()

        adapter.applyNavigation(PlaybackQueueNavigationCommand.Next)
        runCurrent()

        assertEquals(TrackId("next"), adapter.playbackStream?.trackId)
        assertTrue(adapter.playbackStream?.playbackId != prepared.playbackId)
        assertEquals(provider.streamRequests.last(), adapter.playbackStream)
    }

    @Test
    fun localAudioHasNoPlaybackStream() = runTest {
        val provider = FakeCoreMediaProvider(supportsStreamingTranscode = true)
        val engine = RecordingPlaybackEngine()
        val adapter = playbackStreamAdapter(provider, engine, savedTrackIds = setOf("saved"))
        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track.copy(id = TrackId("saved"))), 0), 0)
        runCurrent()

        assertEquals("file:///downloads/saved", engine.request?.url)
        assertEquals(null, adapter.playbackStream)
    }

    @Test
    fun preparedNextPlaybackCancelsLowerPriorityPrefetchWork() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine()
        var prefetchStarted = false
        var prefetchCancelled = false
        val allowPrefetchToReleaseNativeWork = CompletableDeferred<Unit>()
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings(gaplessEnabled = true) },
            activeSourceId = { "source" },
            cacheSettings = { CacheSettings(audioCachingEnabled = true, unmeteredAudioPrefetchDepth = 1, meteredAudioPrefetchDepth = 1) },
            cacheAudio = { _, _, _, _ ->
                prefetchStarted = true
                try {
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) {
                        prefetchCancelled = true
                        allowPrefetchToReleaseNativeWork.await()
                    }
                }
            },
        )
        val next = provider.track.copy(id = TrackId("next"), title = "Next")

        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track, next), 0), 0)
        runCurrent()
        assertTrue(prefetchStarted)

        engine.emitProgress(PlaybackProgress(173.0, 180.0))
        runCurrent()

        assertTrue(prefetchCancelled)
        assertEquals(null, engine.preparedRequest)

        allowPrefetchToReleaseNativeWork.complete(Unit)
        advanceUntilIdle()

        assertEquals("next", engine.preparedRequest?.mediaId)
    }

    @Test
    fun replacingThePlaybackQueueCancelsObsoletePrefetchSidecars() = runTest {
        val provider = FakeCoreMediaProvider()
        val cachedTrackIds = mutableListOf<String>()
        val preparedSidecarIds = mutableListOf<String>()
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = RecordingPlaybackEngine(),
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings() },
            activeSourceId = { "source" },
            cacheSettings = { CacheSettings(audioCachingEnabled = true, unmeteredAudioPrefetchDepth = 1, meteredAudioPrefetchDepth = 1) },
            cacheAudio = { _, _, track, _ ->
                cachedTrackIds += track.id.value
                if (track.id.value == "obsolete-next") awaitCancellation()
                PlaybackLocalAudio("/cache/${track.id.value}", "file:///cache/${track.id.value}")
            },
            preparePrefetchedSidecars = { _, _, track, _, _ ->
                preparedSidecarIds += track.id.value
                app.naviamp.domain.playback.PlaybackSidecarPrepResult()
            },
        )
        val obsoleteNext = provider.track.copy(id = TrackId("obsolete-next"), title = "Obsolete")
        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track, obsoleteNext), 0), 0)
        runCurrent()

        val replacement = provider.track.copy(id = TrackId("replacement"), title = "Replacement")
        val replacementNext = provider.track.copy(id = TrackId("replacement-next"), title = "Replacement Next")
        adapter.playQueueSelection(PlaybackQueue(listOf(replacement, replacementNext), 0), 0)
        advanceUntilIdle()

        assertEquals(listOf("obsolete-next", "replacement-next"), cachedTrackIds)
        assertEquals(listOf("replacement-next"), preparedSidecarIds)
    }

    @Test
    fun playbackUsesAnAlreadyPrefetchedFileInsteadOfRequestingTheServerAgain() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine()
        val cached = PlaybackLocalAudio("/cache/core-track.flac", "file:///cache/core-track.flac")
        val audioAssets = object : PlaybackAudioAssetRepository {
            override suspend fun downloadedAudio(sourceId: String, trackId: TrackId) = null
            override suspend fun downloadedAudio(
                sourceId: String,
                trackId: TrackId,
                quality: StreamQuality,
            ) = null

            override suspend fun cachedAudio(
                sourceId: String,
                trackId: TrackId,
                quality: StreamQuality,
            ) = cached
        }
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings() },
            activeSourceId = { "source" },
            cacheSettings = { CacheSettings(audioCachingEnabled = true) },
            audioAssets = audioAssets,
        )

        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track), 0), 0)
        advanceUntilIdle()

        assertEquals("file:///cache/core-track.flac", engine.request?.url)
    }

    @Test
    fun failedRestoredStreamCanRetryAtItsSavedPositionAfterReconnection() = runTest {
        val provider = FakeCoreMediaProvider()
        var connected = false
        val engine = RecordingPlaybackEngine()
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this, engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider.takeIf { connected } },
            settings = { PlaybackSettings() },
        )
        adapter.restoreQueue(PlaybackQueue(listOf(provider.track), 0), 37.0)
        adapter.startOrRestore()
        advanceUntilIdle()
        assertEquals(null, engine.request)
        connected = true
        adapter.startOrRestore()
        advanceUntilIdle()
        assertEquals(37.0, engine.request?.startPositionSeconds)
    }

    @Test
    fun streamFailureRetainsLastPositionButStopAndTrackSelectionClearIt() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine()
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this, engine = engine, providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings() },
        )
        val observedPositions = mutableListOf<Double?>()
        adapter.attach(object : NaviampCorePlaybackObserver {
            override fun onStateChanged(state: PlaybackState) = Unit
            override fun onMetadataChanged(metadata: PlaybackStreamMetadata) = Unit
            override fun onProgressChanged(progress: PlaybackProgress) { observedPositions += progress.positionSeconds }
        })
        val queue = PlaybackQueue(listOf(provider.track, provider.track), 0)
        adapter.playQueueSelection(queue, 0)
        advanceUntilIdle()
        engine.emitProgress(PlaybackProgress(73.0, 180.0))
        engine.emitState(PlaybackState.Error("Connection lost"))
        engine.emitProgress(PlaybackProgress(0.0, 180.0)) // Late teardown callbacks must not erase recovery.
        assertEquals(73.0, observedPositions.last())
        adapter.startOrRestore()
        advanceUntilIdle()
        assertEquals(73.0, engine.request?.startPositionSeconds)
        adapter.playQueueSelection(queue, 1) // Same track, different occurrence.
        advanceUntilIdle()
        assertEquals(null, engine.request?.startPositionSeconds)
        engine.emitState(PlaybackState.Finished)
        adapter.startOrRestore()
        advanceUntilIdle()
        assertEquals(null, engine.request?.startPositionSeconds)
        adapter.stop()
        adapter.startOrRestore()
        advanceUntilIdle()
        assertEquals(null, engine.request?.startPositionSeconds)
    }

    @Test
    fun restoredQueueWaitsForPlayAndResumesAtTheSavedPosition() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine()
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings() },
        )

        adapter.restoreQueue(PlaybackQueue(listOf(provider.track), 0), startPositionSeconds = 37.0)
        assertEquals(null, engine.request)

        adapter.startOrRestore()
        advanceUntilIdle()

        assertEquals(37.0, engine.request?.startPositionSeconds)
    }

    @Test
    fun internetRadioUsesTheStationStreamWithoutProviderResolution() = runTest {
        val engine = RecordingPlaybackEngine()
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { null },
            settings = { PlaybackSettings() },
        )

        adapter.play(
            InternetRadioStation(
                id = "radio-1",
                name = "Radio One",
                streamUrl = "https://radio.example/live",
            ),
        )
        advanceUntilIdle()

        assertEquals(true, engine.request?.isLive)
        assertEquals(null, engine.request?.startPositionSeconds)
        assertEquals("https://radio.example/live", engine.request?.url)
        assertEquals("internet-radio:radio-1", engine.request?.mediaId)
        engine.emitProgress(PlaybackProgress(73.0, null))
        engine.emitState(PlaybackState.Error("Connection lost"))
        adapter.startOrRestore()
        advanceUntilIdle()
        assertEquals(true, engine.request?.isLive)
        assertEquals(null, engine.request?.startPositionSeconds)
        assertEquals("internet-radio:radio-1", engine.request?.mediaId)
    }

    @Test
    fun coreResolvesProviderPlaybackAndPublishesNativeObservations() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine()
        val states = mutableListOf<PlaybackState>()
        val progressEvents = mutableListOf<PlaybackProgress>()
        val metadataEvents = mutableListOf<PlaybackStreamMetadata>()
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings() },
        )
        adapter.attach(object : NaviampCorePlaybackObserver {
            override fun onStateChanged(state: PlaybackState) { states += state }
            override fun onProgressChanged(progress: PlaybackProgress) { progressEvents += progress }
            override fun onMetadataChanged(metadata: PlaybackStreamMetadata) { metadataEvents += metadata }
        })

        val next = provider.track.copy(id = TrackId("next"), title = "Next")
        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track, next), 0), 0)
        advanceUntilIdle()

        assertEquals("https://example.test/core-track", engine.request?.url)
        assertEquals(listOf<PlaybackState>(PlaybackState.Playing), states)
        assertEquals(12.0, progressEvents.single().positionSeconds)
        assertEquals("Core Stream", metadataEvents.single().title)
        assertEquals(null, engine.preparedRequest)
        assertEquals(listOf("clear", "play:core-track"), engine.events)
    }

    @Test
    fun nextTrackIsPreparedOnlyInsideTheSharedTransitionWindow() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine().apply {
            emittedProgress = PlaybackProgress(173.0, 180.0)
        }
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings(gaplessEnabled = true) },
        )
        val next = provider.track.copy(id = TrackId("next"), title = "Next")

        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track, next), 0), 0)
        advanceUntilIdle()

        assertEquals("next", engine.preparedRequest?.mediaId)
        assertEquals(listOf("clear", "play:core-track", "prepare:next"), engine.events)
    }

    @Test
    fun queueGroupOverridesTransitionOnlyWithinItsBoundary() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine().apply {
            emittedProgress = PlaybackProgress(173.0, 180.0)
        }
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 6) },
        )
        val second = provider.track.copy(id = TrackId("second"), title = "Second")
        val outside = provider.track.copy(id = TrackId("outside"), title = "Outside")
        val queue = PlaybackQueue(
            tracks = listOf(provider.track, second, outside),
            currentIndex = 0,
            groups = listOf(
                PlaybackQueueGroup(
                    id = "album",
                    target = PlaybackProfileTarget(PlaybackProfileTargetType.Album, "album"),
                    label = "Album",
                    startIndex = 0,
                    endIndexExclusive = 2,
                    profile = PlaybackProfile(transitionMode = PlaybackTransitionMode.Gapless),
                ),
            ),
        )

        adapter.playQueueSelection(queue, 0)
        advanceUntilIdle()
        assertEquals(0, engine.crossfadeSeconds)

        adapter.applyNavigation(PlaybackQueueNavigationCommand.Next)
        advanceUntilIdle()
        assertEquals(6, engine.crossfadeSeconds)
    }

    @Test
    fun seekingAfterBoundaryCrossfadePreparationRestartsAtTheRequestedSongPosition() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine().apply {
            emittedProgress = PlaybackProgress(173.0, 180.0)
        }
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 8) },
        )
        val outside = provider.track.copy(id = TrackId("outside"), title = "Outside")
        val queue = PlaybackQueue(
            tracks = listOf(provider.track, outside),
            currentIndex = 0,
            groups = listOf(
                PlaybackQueueGroup(
                    id = "album",
                    target = PlaybackProfileTarget(PlaybackProfileTargetType.Album, "album"),
                    label = "Album",
                    startIndex = 0,
                    endIndexExclusive = 1,
                    profile = PlaybackProfile(transitionMode = PlaybackTransitionMode.Gapless),
                ),
            ),
        )

        adapter.playQueueSelection(queue, 0)
        advanceUntilIdle()
        assertEquals("outside", engine.preparedRequest?.mediaId)

        adapter.seek(74.5)
        advanceUntilIdle()

        assertEquals(emptyList(), engine.seeks)
        assertEquals("core-track", engine.request?.mediaId)
        assertEquals(74.5, engine.request?.startPositionSeconds)
        assertEquals(
            listOf("clear", "play:core-track", "prepare:outside", "clear", "play:core-track", "prepare:outside"),
            engine.events,
        )
    }

    @Test
    fun bassStyleSeekingWithoutPreparedNextRestartsExactlyAndPreservesPause() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine().apply {
            emittedProgress = PlaybackProgress(142.0, 389.0)
        }
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings(gaplessEnabled = true) },
        )
        val next = provider.track.copy(id = TrackId("next"), title = "Next")

        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track, next), 0), 0)
        advanceUntilIdle()
        assertEquals(null, engine.preparedRequest)
        engine.emitState(PlaybackState.Paused)

        adapter.seek(194.5)
        advanceUntilIdle()

        assertEquals(emptyList(), engine.seeks)
        assertEquals(194.5, engine.request?.startPositionSeconds)
        assertEquals(1, engine.pauseCalls)
        assertEquals(
            listOf("clear", "play:core-track", "clear", "play:core-track", "pause"),
            engine.events,
        )
    }

    @Test
    fun stopAfterCurrentPreventsGaplessAndCrossfadeIntoTheNextTrack() = runTest {
        for (settings in listOf(
            PlaybackSettings(gaplessEnabled = true),
            PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 8),
        )) {
            val provider = FakeCoreMediaProvider()
            val engine = RecordingPlaybackEngine().apply { emittedProgress = PlaybackProgress(173.0, 180.0) }
            val adapter = NaviampCorePlaybackEngineAdapter(
                scope = this,
                engine = engine,
                providerSource = NaviampCoreMediaProviderSource { provider },
                settings = { settings },
            )
            val next = provider.track.copy(id = TrackId("next"), title = "Next")
            adapter.playQueueSelection(PlaybackQueue(listOf(provider.track, next), 0), 0)
            advanceUntilIdle()
            assertEquals("next", engine.preparedRequest?.mediaId)

            adapter.setStopAfterCurrent(true)
            advanceUntilIdle()
            assertEquals(null, engine.preparedRequest)
            engine.emitProgress(PlaybackProgress(176.0, 180.0))
            advanceUntilIdle()
            assertEquals(null, engine.preparedRequest)

            adapter.setStopAfterCurrent(false)
            engine.emitProgress(PlaybackProgress(177.0, 180.0))
            advanceUntilIdle()
            assertEquals("next", engine.preparedRequest?.mediaId)
        }
    }

    @Test
    fun pausedNearEndSeekDoesNotReprepareNextUntilPlaybackResumes() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine().apply {
            emittedProgress = PlaybackProgress(173.0, 180.0)
        }
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings(gaplessEnabled = true) },
        )
        val next = provider.track.copy(id = TrackId("next"), title = "Next")

        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track, next), 0), 0)
        advanceUntilIdle()
        assertEquals("next", engine.preparedRequest?.mediaId)
        engine.emitState(PlaybackState.Paused)

        adapter.seek(175.0)
        advanceUntilIdle()

        assertEquals(175.0, engine.request?.startPositionSeconds)
        assertEquals(null, engine.preparedRequest)
        assertEquals(1, engine.pauseCalls)
        assertEquals(
            listOf("clear", "play:core-track", "prepare:next", "clear", "play:core-track", "pause"),
            engine.events,
        )

        adapter.resume()
        engine.emitState(PlaybackState.Playing)
        engine.emitProgress(PlaybackProgress(175.0, 180.0))
        advanceUntilIdle()

        assertEquals("next", engine.preparedRequest?.mediaId)
    }

    @Test
    fun changingTransitionSettingsReplacesPreparedNextWithoutStartingANewQueue() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine().apply {
            emittedProgress = PlaybackProgress(173.0, 180.0)
        }
        var playbackSettings = PlaybackSettings(gaplessEnabled = true)
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { playbackSettings },
        )
        val next = provider.track.copy(id = TrackId("next"), title = "Next")

        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track, next), 0), 0)
        advanceUntilIdle()
        assertEquals("next", engine.preparedRequest?.mediaId)

        playbackSettings = PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 0)
        engine.emitProgress(PlaybackProgress(173.0, 180.0))
        advanceUntilIdle()
        assertEquals(null, engine.preparedRequest)

        playbackSettings = PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 8)
        engine.emitProgress(PlaybackProgress(173.0, 180.0))
        advanceUntilIdle()

        assertEquals("next", engine.preparedRequest?.mediaId)
        assertEquals(
            listOf("clear", "play:core-track", "prepare:next", "clear", "clear", "prepare:next"),
            engine.events,
        )
    }

    @Test
    fun manualNextClearsPreparedGaplessPlaybackAndStartsTheTrackFromItsOwnBeginning() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine().apply {
            emittedProgress = PlaybackProgress(173.0, 180.0)
        }
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings(gaplessEnabled = true, crossfadeDurationSeconds = 0) },
        )
        val next = provider.track.copy(id = TrackId("next"), title = "Next")
        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track, next), 0), 0)
        advanceUntilIdle()

        adapter.applyNavigation(PlaybackQueueNavigationCommand.Next)
        advanceUntilIdle()

        assertEquals("next", engine.request?.mediaId)
        assertEquals(null, engine.preparedRequest)
        assertEquals(
            listOf("clear", "play:core-track", "prepare:next", "clear", "play:next"),
            engine.events,
        )
    }

    @Test
    fun immediateNextResolutionIsNotStoppedAfterItStarts() = runTest(UnconfinedTestDispatcher()) {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine().apply { recordStopEvents = true }
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this, engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings() },
        )
        val next = provider.track.copy(id = TrackId("next"), title = "Next")
        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track, next), 0), 0)
        advanceUntilIdle()
        engine.events.clear()

        adapter.applyNavigation(PlaybackQueueNavigationCommand.Next)
        advanceUntilIdle()

        assertEquals(listOf("clear", "stop", "play:next"), engine.events)
        adapter.stop()
    }

    @Test
    fun rapidDoubleNextWithSlowStreamResolutionPlaysOnlyTheLastTrack() = runTest {
        val base = FakeCoreMediaProvider()
        val provider = object : MediaProvider by base {
            override suspend fun streamUrl(request: app.naviamp.domain.StreamRequest): String {
                if (request.trackId.value != "core-track") kotlinx.coroutines.delay(5_000)
                return base.streamUrl(request)
            }
        }
        val engine = RecordingPlaybackEngine()
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this, engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings() },
        )
        val b = base.track.copy(id = TrackId("b"), title = "B")
        val c = base.track.copy(id = TrackId("c"), title = "C")
        adapter.playQueueSelection(PlaybackQueue(listOf(base.track, b, c), 0), 0)
        advanceUntilIdle()
        adapter.applyNavigation(PlaybackQueueNavigationCommand.Next)
        runCurrent()
        adapter.applyNavigation(PlaybackQueueNavigationCommand.Next)
        advanceUntilIdle()

        assertEquals(listOf("core-track", "c"), engine.requests.map { it.mediaId })
        adapter.stop()
    }

    @Test
    fun manualNextSilencesTheOldStreamBeforeASlowNextStreamResolves() = runTest {
        val base = FakeCoreMediaProvider()
        val provider = object : MediaProvider by base {
            override suspend fun streamUrl(request: app.naviamp.domain.StreamRequest): String {
                if (request.trackId.value == "b") kotlinx.coroutines.delay(5_000)
                return base.streamUrl(request)
            }
        }
        val engine = RecordingPlaybackEngine()
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this, engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = { PlaybackSettings() },
        )
        val b = base.track.copy(id = TrackId("b"), title = "B")
        adapter.playQueueSelection(PlaybackQueue(listOf(base.track, b), 0), 0)
        advanceUntilIdle()
        val stopsBefore = engine.stopCalls

        adapter.applyNavigation(PlaybackQueueNavigationCommand.Next)
        runCurrent()

        assertEquals(stopsBefore + 1, engine.stopCalls, "old stream must be silenced while B resolves")
        assertEquals(listOf("core-track"), engine.requests.map { it.mediaId })
        advanceUntilIdle()
        assertEquals("b", engine.request?.mediaId)
        adapter.stop()
    }

    @Test
    fun coreAppliesEffectiveSettingsToEveryEngine() {
        val engine = RecordingPlaybackEngine()
        val settings = NaviampCorePlaybackEngineSettings(engine)

        val effective = settings.apply(
            PlaybackSettings(volumePercent = 140, stereoDownmixEnabled = true),
            redownload = false,
        )

        assertEquals(100, effective.volumePercent)
        assertEquals(100, engine.appliedVolume)
        assertTrue(engine.appliedStereoDownmixEnabled)
    }

    @Test
    fun failedSettingsPersistenceDoesNotChangeNativeEffectsOrCurrentPreferences() {
        val engine = RecordingPlaybackEngine()
        val initial = PlaybackSettings(volumePercent = 40, gaplessEnabled = true)
        val settings = NaviampCorePlaybackEngineSettings(engine, initial) { error("storage rejected") }
        kotlin.test.assertFailsWith<IllegalStateException> {
            settings.apply(initial.copy(volumePercent = 90, gaplessEnabled = false), redownload = false)
        }
        assertEquals(initial, settings.current())
        assertEquals(40, engine.appliedVolume)
        assertEquals(emptyList(), engine.events)
    }

    @Test
    fun changingGlobalCrossfadeInsideAProfileGroupKeepsTheNextTrackPrepared() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine().apply { emittedProgress = PlaybackProgress(173.0, 180.0) }
        val settings = NaviampCorePlaybackEngineSettings(engine, PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 6))
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = settings::current,
        )
        settings.activeProfile = adapter
        val second = provider.track.copy(id = TrackId("second"), title = "Second")
        val queue = PlaybackQueue(
            tracks = listOf(provider.track, second),
            currentIndex = 0,
            groups = listOf(PlaybackQueueGroup(
                id = "album",
                target = PlaybackProfileTarget(PlaybackProfileTargetType.Album, "album"),
                label = "Album",
                startIndex = 0,
                endIndexExclusive = 2,
                profile = PlaybackProfile(transitionMode = PlaybackTransitionMode.Gapless),
            )),
        )
        adapter.playQueueSelection(queue, 0)
        advanceUntilIdle()
        assertEquals("second", engine.preparedRequest?.mediaId)

        settings.apply(settings.current().copy(crossfadeDurationSeconds = 10), redownload = false)
        advanceUntilIdle()
        engine.emitProgress(PlaybackProgress(174.0, 180.0))
        advanceUntilIdle()

        // The album's Gapless profile still decides this transition, so the next track must stay ready.
        assertEquals("second", engine.preparedRequest?.mediaId)
        assertEquals(0, engine.crossfadeSeconds)
    }

    @Test
    fun changingGlobalCrossfadeMidTrackPreparesTheNextTrackAgainWithTheNewSetting() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine().apply { emittedProgress = PlaybackProgress(173.0, 180.0) }
        val settings = NaviampCorePlaybackEngineSettings(engine, PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 8))
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = settings::current,
        )
        settings.activeProfile = adapter
        val next = provider.track.copy(id = TrackId("next"), title = "Next")
        adapter.playQueueSelection(PlaybackQueue(listOf(provider.track, next), 0), 0)
        advanceUntilIdle()
        assertEquals("next", engine.preparedRequest?.mediaId)
        engine.events.clear()

        settings.apply(settings.current().copy(crossfadeDurationSeconds = 10), redownload = false)
        advanceUntilIdle()
        assertEquals(null, engine.preparedRequest, "The stream prepared for the old crossfade is discarded")
        engine.emitProgress(PlaybackProgress(174.0, 180.0))
        advanceUntilIdle()

        assertEquals("next", engine.preparedRequest?.mediaId)
        assertEquals(10, engine.crossfadeSeconds)
        assertEquals(listOf("clear", "prepare:next"), engine.events)
    }

    @Test
    fun albumDefaultGaplessAppliesInsideAlbumGroup() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine().apply { emittedProgress = PlaybackProgress(173.0, 180.0) }
        val settings = NaviampCorePlaybackEngineSettings(
            engine,
            PlaybackSettings(
                gaplessEnabled = false,
                crossfadeDurationSeconds = 6,
                albumDefaults = PlaybackProfile(transitionMode = PlaybackTransitionMode.Gapless),
            ),
        )
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = settings::current,
        )
        settings.activeProfile = adapter
        val second = provider.track.copy(id = TrackId("second"), title = "Second")
        val after = provider.track.copy(id = TrackId("after"), title = "After")
        val queue = PlaybackQueue(
            tracks = listOf(provider.track, second, after),
            currentIndex = 0,
            groups = listOf(PlaybackQueueGroup(
                id = "album",
                target = PlaybackProfileTarget(PlaybackProfileTargetType.Album, "album"),
                label = "Album",
                startIndex = 0,
                endIndexExclusive = 2,
            )),
        )
        adapter.playQueueSelection(queue, 0)
        advanceUntilIdle()
        assertEquals(0, engine.crossfadeSeconds, "The album default keeps the in-album transition gapless")

        adapter.playQueueSelection(queue.copy(currentIndex = 1), 1)
        advanceUntilIdle()
        assertEquals(6, engine.crossfadeSeconds, "Leaving the album uses the global crossfade")
    }

    @Test
    fun albumDefaultsChangeInvalidatesPreparedTransition() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine().apply { emittedProgress = PlaybackProgress(173.0, 180.0) }
        val settings = NaviampCorePlaybackEngineSettings(engine, PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 8))
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = settings::current,
        )
        settings.activeProfile = adapter
        val second = provider.track.copy(id = TrackId("second"), title = "Second")
        adapter.playQueueSelection(
            PlaybackQueue(
                tracks = listOf(provider.track, second),
                currentIndex = 0,
                groups = listOf(PlaybackQueueGroup(
                    id = "album",
                    target = PlaybackProfileTarget(PlaybackProfileTargetType.Album, "album"),
                    label = "Album",
                    startIndex = 0,
                    endIndexExclusive = 2,
                )),
            ),
            0,
        )
        advanceUntilIdle()
        assertEquals("second", engine.preparedRequest?.mediaId, "prepared before change")
        assertEquals(8, engine.crossfadeSeconds)

        settings.apply(
            settings.current().copy(albumDefaults = PlaybackProfile(transitionMode = PlaybackTransitionMode.Gapless)),
            redownload = false,
        )
        advanceUntilIdle()
        assertEquals(null, engine.preparedRequest, "The stream prepared for the old transition is discarded")
        engine.emitProgress(PlaybackProgress(174.0, 180.0))
        advanceUntilIdle()

        assertEquals("second", engine.preparedRequest?.mediaId, "prepared again after change")
        assertEquals(0, engine.crossfadeSeconds)
    }

    @Test
    fun albumReplayGainDefaultChangeReplacesPreparedNextGain() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine(supportsReplayGain = true).apply {
            emittedProgress = PlaybackProgress(173.0, 180.0)
        }
        val settings = NaviampCorePlaybackEngineSettings(
            engine,
            PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 8, replayGainMode = ReplayGainMode.Track),
        )
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = settings::current,
        )
        settings.activeProfile = adapter
        val second = provider.track.copy(id = TrackId("second"), title = "Second")
        adapter.playQueueSelection(
            PlaybackQueue(
                tracks = listOf(provider.track, second),
                currentIndex = 0,
                groups = listOf(PlaybackQueueGroup(
                    id = "album",
                    target = PlaybackProfileTarget(PlaybackProfileTargetType.Album, "album"),
                    label = "Album",
                    startIndex = 0,
                    endIndexExclusive = 2,
                )),
            ),
            0,
        )
        advanceUntilIdle()
        assertEquals(ReplayGainMode.Track, engine.preparedRequest?.replayGainMode, "prepared with the old gain")

        settings.apply(
            settings.current().copy(albumDefaults = PlaybackProfile(replayGainMode = PlaybackReplayGainMode.Album)),
            redownload = false,
        )
        advanceUntilIdle()
        assertEquals(null, engine.preparedRequest, "The stream prepared with the old gain is discarded")
        engine.emitProgress(PlaybackProgress(174.0, 180.0))
        advanceUntilIdle()

        assertEquals("second", engine.preparedRequest?.mediaId)
        assertEquals(ReplayGainMode.Album, engine.preparedRequest?.replayGainMode, "prepared again with the new gain")
    }

    @Test
    fun globalReplayGainChangeReplacesPreparedNextGain() = runTest {
        val provider = FakeCoreMediaProvider()
        val engine = RecordingPlaybackEngine(supportsReplayGain = true).apply {
            emittedProgress = PlaybackProgress(173.0, 180.0)
        }
        val settings = NaviampCorePlaybackEngineSettings(
            engine,
            PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 8, replayGainMode = ReplayGainMode.Track),
        )
        val adapter = NaviampCorePlaybackEngineAdapter(
            scope = this,
            engine = engine,
            providerSource = NaviampCoreMediaProviderSource { provider },
            settings = settings::current,
        )
        settings.activeProfile = adapter
        val second = provider.track.copy(id = TrackId("second"), title = "Second")
        adapter.playQueueSelection(PlaybackQueue(tracks = listOf(provider.track, second), currentIndex = 0), 0)
        advanceUntilIdle()
        assertEquals(ReplayGainMode.Track, engine.preparedRequest?.replayGainMode)

        settings.apply(settings.current().copy(replayGainPreampDb = 3f), redownload = false)
        advanceUntilIdle()
        assertEquals(null, engine.preparedRequest)
        engine.emitProgress(PlaybackProgress(174.0, 180.0))
        advanceUntilIdle()

        assertEquals(3f, engine.preparedRequest?.replayGainPreampDb)
    }

    @Test
    fun changingTransitionSettingsImmediatelyInvalidatesPreparedNext() {
        val engine = RecordingPlaybackEngine()
        val settings = NaviampCorePlaybackEngineSettings(
            engine = engine,
            initial = PlaybackSettings(gaplessEnabled = true),
        )

        settings.apply(
            PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 8),
            redownload = false,
        )

        assertEquals(listOf("clear"), engine.events)
    }

    @Test
    fun unavailableMixerPreferencesSurviveEditsPersistenceAndACapableEngineRestart() {
        val recorder = RecordingPlaybackEngine()
        val direct = object : QueueAwarePlaybackEngine by recorder, StereoDownmixPlaybackEngine {
            override val supportsGapless = false
            override val supportsCrossfade = false
            override val supportsStereoDownmix = false
            override fun setStereoDownmixEnabled(enabled: Boolean) = recorder.setStereoDownmixEnabled(enabled)
        }
        val saved = PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 8, stereoDownmixEnabled = true)
        var persisted: PlaybackSettings? = null
        val settings = NaviampCorePlaybackEngineSettings(direct, saved) { persisted = it }
        assertEquals(8, settings.current().crossfadeDurationSeconds)
        assertEquals(0, recorder.crossfadeSeconds)
        assertFalse(recorder.appliedStereoDownmixEnabled)
        val edited = settings.apply(settings.current().copy(volumePercent = 55), redownload = false)
        assertEquals(8, edited.crossfadeDurationSeconds)
        assertTrue(edited.stereoDownmixEnabled)
        assertEquals(edited, persisted)
        NaviampCorePlaybackEngineSettings(recorder, edited)
        assertEquals(8, recorder.crossfadeSeconds)
        assertTrue(recorder.appliedStereoDownmixEnabled)
    }

    @Test
    fun sharedSidecarLoaderPublishesSonicRelatedTracksAndScores() = runTest {
        val provider = FakeCoreMediaProvider(supportsSonicSimilarity = true)

        val related = loadCoreRelatedTracks(provider, provider.track, sonicSimilarityEnabled = true)

        assertEquals(RelatedTracksSource.SonicSimilarity, related.source)
        assertEquals(NaviampCoreRelatedTracksStatus.Loaded, related.status)
        assertEquals(listOf("sonic-related"), related.tracks.map { it.id.value })
        assertEquals(0.87, related.similarityByTrackId[TrackId("sonic-related")])
    }

    @Test
    fun sharedSidecarLoaderReportsDisabledEmptyAndFailedSonicResults() = runTest {
        val supported = FakeCoreMediaProvider(supportsSonicSimilarity = true)
        val empty = object : MediaProvider by supported {
            override suspend fun sonicSimilarTrackMatches(trackId: TrackId, count: Int) = emptyList<app.naviamp.domain.provider.SonicSimilarTrack>()
        }
        val failed = object : MediaProvider by supported {
            override suspend fun sonicSimilarTrackMatches(trackId: TrackId, count: Int): List<app.naviamp.domain.provider.SonicSimilarTrack> =
                error("Sonic request failed")
        }

        assertEquals(
            NaviampCoreRelatedTracksStatus.Disabled,
            loadCoreRelatedTracks(supported, supported.track, sonicSimilarityEnabled = false).status,
        )
        assertEquals(
            NaviampCoreRelatedTracksStatus.Empty,
            loadCoreRelatedTracks(empty, supported.track, sonicSimilarityEnabled = true).status,
        )
        assertEquals(
            NaviampCoreRelatedTracksStatus.Failed,
            loadCoreRelatedTracks(failed, supported.track, sonicSimilarityEnabled = true).status,
        )
        assertEquals(
            NaviampCoreRelatedTracksStatus.Unsupported,
            loadCoreRelatedTracks(FakeCoreMediaProvider(), supported.track, sonicSimilarityEnabled = true).status,
        )
    }

    @Test
    fun offlineNowPlayingDetailsDoNotAskTheServerForTheAlbumOrSimilarTracks() = runTest {
        val supported = FakeCoreMediaProvider(supportsSonicSimilarity = true)
        var serverCalls = 0
        val provider = object : MediaProvider by supported {
            override suspend fun album(albumId: app.naviamp.domain.AlbumId): app.naviamp.domain.AlbumDetails {
                serverCalls++
                return supported.album(albumId)
            }
            override suspend fun sonicSimilarTrackMatches(trackId: TrackId, count: Int): List<app.naviamp.domain.provider.SonicSimilarTrack> {
                serverCalls++
                return supported.sonicSimilarTrackMatches(trackId, count)
            }
        }
        val noAudio = object : PlaybackAudioAssetRepository {
            override suspend fun downloadedAudio(sourceId: String, trackId: TrackId) = null
            override suspend fun downloadedAudio(sourceId: String, trackId: TrackId, quality: StreamQuality) = null
            override suspend fun cachedAudio(sourceId: String, trackId: TrackId, quality: StreamQuality) = null
        }
        val noWaveforms = object : AudioWaveformStorageRepository {
            override suspend fun cachedAudioWaveform(sourceId: String, trackId: TrackId, quality: StreamQuality, bucketCount: Int): AudioWaveform? = null
            override suspend fun storeAudioWaveform(sourceId: String, trackId: TrackId, quality: StreamQuality, audioFilePath: String?, waveform: AudioWaveform) = waveform
        }
        var offline = true
        val sidecars = NaviampCoreProviderNowPlayingSidecars(
            providerSource = NaviampCoreMediaProviderSource { provider },
            waveformService = AudioWaveformService(
                waveformRepository = noWaveforms,
                audioAssets = noAudio,
                analyzer = object : AudioWaveformAnalyzer {
                    override suspend fun analyze(source: AudioWaveformAnalysisSource) = null
                },
            ),
            playbackSettings = { PlaybackSettings(sonicSimilarityEnabled = true) },
            audioCachingEnabled = { false },
            offline = { offline },
        )

        sidecars.loadForTrack(supported.track)
        assertEquals(0, serverCalls, "Offline, now-playing details stay off the server")
        assertEquals(null, sidecars.snapshot().album)

        offline = false
        sidecars.loadForTrack(supported.track)
        assertEquals(2, serverCalls, "Online, the album and similar tracks are loaded as before")
        assertEquals(supported.album.id, sidecars.snapshot().album?.id)
    }

    @Test
    fun sharedSidecarLoaderPublishesTagsLyricsAndPersistentOffsets() = runTest {
        val provider = FakeCoreMediaProvider()
        val localAudio = PlaybackLocalAudio("/music/core.flac", "file:///music/core.flac")
        val audioAssets = object : PlaybackAudioAssetRepository {
            override suspend fun downloadedAudio(sourceId: String, trackId: TrackId) = localAudio
            override suspend fun downloadedAudio(sourceId: String, trackId: TrackId, quality: StreamQuality) = localAudio
            override suspend fun cachedAudio(sourceId: String, trackId: TrackId, quality: StreamQuality) = null
        }
        val metadata = AudioMetadataSidecarService(audioAssets) {
            listOf(AudioTag("GENRE", "Electronic"), AudioTag("LABEL", "Core Records"))
        }
        val expectedLyrics = Lyrics(
            source = LyricsSource.Provider,
            synced = false,
            lines = listOf(LyricLine(null, "Core lyric")),
        )
        val lyricSourceIds = mutableListOf<String>()
        val lyricsRepository = object : LyricsSidecarRepository {
            override val onlineProviders = emptyList<app.naviamp.domain.lyrics.LyricsProvider>()
            override suspend fun providerLyrics(
                sourceId: String,
                provider: MediaProvider,
                trackId: TrackId,
                acceptedTimings: Set<app.naviamp.domain.lyrics.LyricsTiming>,
            ): Lyrics {
                lyricSourceIds += sourceId
                kotlinx.coroutines.delay(200L)
                return expectedLyrics
            }
            override suspend fun cacheEmbeddedLyrics(sourceId: String, trackId: TrackId, lyrics: Lyrics) = lyrics
            override suspend fun cachedLyrics(sourceId: String, trackId: TrackId) = null
            override suspend fun cachedOnlineLyrics(sourceId: String, trackId: TrackId, providerId: String) = null
            override suspend fun onlineLyrics(
                sourceId: String,
                track: app.naviamp.domain.Track,
                provider: app.naviamp.domain.lyrics.LyricsProvider,
                acceptedTimings: Set<app.naviamp.domain.lyrics.LyricsTiming>,
            ) = null
        }
        var savedOffset = 125
        val offsetSourceIds = mutableListOf<String>()
        val offsets = object : LyricsOffsetRepository {
            override fun lyricsOffsetMillis(sourceId: String, trackId: TrackId): Int {
                offsetSourceIds += sourceId
                return savedOffset
            }
            override fun saveLyricsOffsetMillis(sourceId: String, trackId: TrackId, offsetMillis: Int) {
                offsetSourceIds += sourceId
                savedOffset = offsetMillis
            }
        }
        val waveformSourceIds = mutableListOf<String>()
        val waveformQualities = mutableListOf<StreamQuality>()
        val waveformRepository = object : AudioWaveformStorageRepository {
            override suspend fun cachedAudioWaveform(
                sourceId: String,
                trackId: TrackId,
                quality: StreamQuality,
                bucketCount: Int,
            ): AudioWaveform? {
                waveformSourceIds += sourceId
                waveformQualities += quality
                return null
            }

            override suspend fun storeAudioWaveform(
                sourceId: String,
                trackId: TrackId,
                quality: StreamQuality,
                audioFilePath: String?,
                waveform: AudioWaveform,
            ) = waveform
        }
        val delegate = NaviampCoreMutableNowPlayingSidecars()
        val sidecars = NaviampCoreProviderNowPlayingSidecars(
            providerSource = NaviampCoreMediaProviderSource { provider },
            sourceId = { "saved-source" },
            waveformService = AudioWaveformService(
                waveformRepository = waveformRepository,
                audioAssets = audioAssets,
                analyzer = object : AudioWaveformAnalyzer {
                    override suspend fun analyze(source: AudioWaveformAnalysisSource) = null
                },
            ),
            playbackSettings = { PlaybackSettings(lrclibLyricsEnabled = true) },
            audioCachingEnabled = { true },
            isMobileData = { true },
            audioMetadataSidecarService = metadata,
            lyricsSidecarService = LyricsSidecarService(lyricsRepository, audioAssets, metadata),
            lyricsOffsetController = LyricsOffsetController(offsets),
            delegate = delegate,
        )

        sidecars.loadForTrack(provider.track)
        assertEquals(
            listOf(AudioTag("GENRE", "Electronic"), AudioTag("LABEL", "Core Records")),
            sidecars.snapshot().audioTags,
        )
        assertEquals(listOf("saved-source", "saved-source"), waveformSourceIds)
        assertEquals(
            listOf<StreamQuality>(
                StreamQuality.Original,
                StreamQuality.Original,
            ),
            waveformQualities,
        )

        val lyricsLoad = launch { sidecars.loadLyrics(provider.track) }
        runCurrent()
        assertEquals(null, sidecars.snapshot().lyricsStatus)
        advanceTimeBy(151L)
        runCurrent()
        assertEquals(NaviampLyricsStatus.Loading(online = true), sidecars.snapshot().lyricsStatus)
        lyricsLoad.join()
        assertEquals("Core lyric", sidecars.snapshot().lyrics?.lines?.single()?.text)
        assertEquals(125, sidecars.snapshot().lyrics?.offsetMillis)
        assertEquals(null, sidecars.snapshot().lyricsStatus)
        assertEquals(listOf("saved-source"), lyricSourceIds)
        assertEquals(listOf("saved-source"), offsetSourceIds)

        val nextTrack = provider.track.copy(id = TrackId("next-track"), title = "Next Track")
        sidecars.loadForTrack(nextTrack)
        delegate.updateLyrics(expectedLyrics.copy(offsetMillis = 125), null, null)
        val lyricsReload = launch(start = CoroutineStart.UNDISPATCHED) { sidecars.loadLyrics(nextTrack) }
        runCurrent()
        assertEquals(null, sidecars.snapshot().lyrics)
        assertEquals(null, sidecars.snapshot().lyricsStatus)
        advanceTimeBy(151L)
        runCurrent()
        assertEquals(null, sidecars.snapshot().lyrics)
        assertEquals(NaviampLyricsStatus.Loading(online = true), sidecars.snapshot().lyricsStatus)
        lyricsReload.join()
        assertEquals("Core lyric", sidecars.snapshot().lyrics?.lines?.single()?.text)

        sidecars.changeLyricsOffset(nextTrack, 375)
        assertEquals(375, savedOffset)
        assertEquals(listOf("saved-source", "saved-source", "saved-source"), offsetSourceIds)
        assertEquals(375, sidecars.snapshot().lyrics?.offsetMillis)
    }
}

private val TranscodedGaplessSettings = PlaybackSettings(
    gaplessEnabled = true,
    wifiStreamingQuality = app.naviamp.domain.settings.StreamQualityPreference(
        app.naviamp.domain.settings.StreamQualityMode.Transcode),
)

private class RecordingPlaybackEngine(
    override val supportsReplayGain: Boolean = false,
    /** Report Loading on play, like a native engine still filling its first network buffer. */
    private val startsLoading: Boolean = false,
) :
    app.naviamp.domain.playback.RestartOnSeekPlaybackEngine,
    QueueAwarePlaybackEngine,
    VisualizerPlaybackEngine,
    StereoDownmixPlaybackEngine,
    NetworkCertificateVerificationPlaybackEngine,
    DownloadFallbackAwarePlaybackEngine,
    app.naviamp.domain.playback.StreamByteSamplingPlaybackEngine {
    override val name = "Recording"
    var byteSample: app.naviamp.domain.playback.PlaybackStreamByteSample? = null
    override fun currentStreamByteSample() = byteSample
    override val supportsPause = true
    override val supportsSeek = true
    override val supportsGapless = true
    override val supportsCrossfade = true
    override val supportsSoftwareVolume = true
    override val prefersOriginalStream = true
    override val supportsVisualizer = true
    var request: PlaybackRequest? = null
    val requests = mutableListOf<PlaybackRequest>()
    var preparedRequest: PlaybackRequest? = null
    var appliedVolume = -1
    var emittedProgress = PlaybackProgress(12.0, 180.0)
    var crossfadeSeconds = -1
    var appliedStereoDownmixEnabled = false
    val seeks = mutableListOf<Double>()
    var pauseCalls = 0
    var stopCalls = 0
    private var stateCallback: ((PlaybackState) -> Unit)? = null
    private var progressCallback: ((PlaybackProgress) -> Unit)? = null
    private var downloadFallbackListener: (() -> Unit)? = null
    var visualizerReads = 0
    var recordCertificatePolicy = false
    var recordStopEvents = false
    val events = mutableListOf<String>()

    override fun play(
        scope: CoroutineScope,
        request: PlaybackRequest,
        onStateChanged: (PlaybackState) -> Unit,
        onProgressChanged: (PlaybackProgress) -> Unit,
        onMetadataChanged: (PlaybackStreamMetadata) -> Unit,
    ) {
        this.request = request
        requests += request
        events += "play:${request.mediaId}"
        stateCallback = onStateChanged
        onStateChanged(if (startsLoading) PlaybackState.Loading else PlaybackState.Playing)
        progressCallback = onProgressChanged
        onProgressChanged(emittedProgress)
        onMetadataChanged(PlaybackStreamMetadata(title = "Core Stream"))
    }

    override fun pause() {
        pauseCalls += 1
        events += "pause"
        stateCallback?.invoke(PlaybackState.Paused)
    }
    override fun resume() = Unit
    override fun seek(positionSeconds: Double) { seeks += positionSeconds }
    override fun setVolume(percent: Int) { appliedVolume = percent }
    override fun stop() {
        stopCalls++
        if (recordStopEvents) events += "stop"
    }
    override fun setNetworkCertificateVerification(enabled: Boolean) {
        if (recordCertificatePolicy) events += "verify:$enabled"
    }
    override fun setDownloadFallbackListener(listener: (() -> Unit)?) {
        downloadFallbackListener = listener
    }
    override fun visualizerFrame(): PlaybackVisualizerFrame {
        visualizerReads += 1
        return PlaybackVisualizerFrame(listOf(0.5f), 1L)
    }
    override fun setCrossfadeDuration(seconds: Int) {
        crossfadeSeconds = seconds
    }
    override fun setStereoDownmixEnabled(enabled: Boolean) {
        appliedStereoDownmixEnabled = enabled
    }
    override fun prepareNext(request: PlaybackRequest) {
        preparedRequest = request
        events += "prepare:${request.mediaId}"
    }
    override fun clearPreparedNext() {
        preparedRequest = null
        events += "clear"
    }

    fun emitProgress(progress: PlaybackProgress) {
        progressCallback?.invoke(progress)
    }

    fun emitState(state: PlaybackState) {
        stateCallback?.invoke(state)
    }

    fun emitDownloadFallback() {
        downloadFallbackListener?.invoke()
    }
}
