package app.naviamp.presentation

import app.naviamp.domain.provider.isDiscoveryPreview

import app.naviamp.domain.playback.withPlaybackId
import app.naviamp.domain.playback.withAudioStreamOffsetSupport
import app.naviamp.domain.playback.playingQuality
import app.naviamp.domain.playback.originalFileCandidateLength
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import app.naviamp.domain.playback.withMeasuredBitrate
import app.naviamp.domain.playback.measuredBitrateApplies
import app.naviamp.domain.playback.withExpectedOriginalFile
import app.naviamp.domain.playback.withServerTranscoding
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

import app.naviamp.domain.playback.AudioOutputDevicePlaybackEngine
import app.naviamp.domain.playback.DownloadFallbackAwarePlaybackEngine
import app.naviamp.domain.playback.AudioPrefetchCompletionLedger
import app.naviamp.domain.playback.DefaultVisualizerFrameIntervalMillis
import app.naviamp.domain.playback.EqualizerPlaybackEngine
import app.naviamp.domain.playback.PlaybackEngine
import app.naviamp.domain.playback.PlaybackFailureReason
import app.naviamp.domain.playback.PlaybackProgress
import app.naviamp.domain.playback.PlaybackRequest
import app.naviamp.domain.playback.PlaybackAudioAssetRepository
import app.naviamp.domain.playback.PlaybackLocalAudio
import app.naviamp.domain.playback.PlaybackSidecarPrepResult
import app.naviamp.domain.playback.PlaybackQueueNavigationCommand
import app.naviamp.domain.playback.PlaybackReplayGain
import app.naviamp.domain.playback.PlaybackSource
import app.naviamp.domain.playback.PlaybackState
import app.naviamp.domain.playback.PlaybackStreamMetadata
import app.naviamp.domain.playback.PlaybackEngineDiagnostics
import app.naviamp.domain.playback.QueueAwarePlaybackEngine
import app.naviamp.domain.playback.NetworkCertificateVerificationPlaybackEngine
import app.naviamp.domain.playback.ReplayGainPlaybackEngine
import app.naviamp.domain.playback.ReplayGainSource
import app.naviamp.domain.playback.RestartOnSeekPlaybackEngine
import app.naviamp.domain.playback.SampleRateConverterPlaybackEngine
import app.naviamp.domain.playback.SampleRateMatchingPlaybackEngine
import app.naviamp.domain.playback.OutputReconnectResumePlaybackEngine
import app.naviamp.domain.playback.StereoDownmixPlaybackEngine
import app.naviamp.domain.playback.VisualizerPlaybackEngine
import app.naviamp.ui.NaviampLyricsStatus
import app.naviamp.domain.playback.emptyPlaybackAudioAssetRepository
import app.naviamp.domain.playback.planAudioPrefetchWork
import app.naviamp.domain.playback.planPrepareNextPlayback
import app.naviamp.domain.media.RelatedTracksSource
import app.naviamp.domain.playback.planPlaylistTrackStartWork
import app.naviamp.domain.playback.fallbackPlaybackUrl
import app.naviamp.domain.playback.resolvedForPlaybackUrl
import app.naviamp.domain.playback.playbackStreamUrl
import app.naviamp.domain.playback.cachedPlaybackAudioSourcePlan
import app.naviamp.domain.playback.providerPlaybackAudioSourcePlan
import app.naviamp.domain.playback.resolvePlaybackAudioSource
import app.naviamp.domain.playback.runAudioPrefetch
import app.naviamp.domain.playback.withProviderStartOffset
import app.naviamp.domain.provider.effectiveStreamingQuality
import app.naviamp.domain.queue.PlaybackQueue
import app.naviamp.domain.queue.RepeatMode
import app.naviamp.domain.queue.groupAt
import app.naviamp.domain.queue.groupForTransition
import app.naviamp.domain.radio.internetRadioTrack
import app.naviamp.domain.InternetRadioStation
import app.naviamp.domain.AudioCodec
import app.naviamp.domain.StreamQuality
import app.naviamp.domain.isOriginalFileLength
import app.naviamp.domain.TrackId
import app.naviamp.domain.settings.AudioOutputDeviceMode
import app.naviamp.domain.settings.CacheSettings
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.domain.settings.effectiveForEngine
import app.naviamp.domain.settings.normalized
import app.naviamp.domain.settings.effectiveLyricsDisplayTimingPreference
import app.naviamp.domain.settings.effectiveLyricsTimingPreference
import app.naviamp.domain.settings.effectiveSonicSimilarityEnabled
import app.naviamp.domain.settings.allowMismatchedCachedAudioForNetwork
import app.naviamp.domain.settings.streamQualityForNetwork
import app.naviamp.domain.playback.resolvePlaybackProfile
import app.naviamp.domain.audio.AudioMetadataSidecarService
import app.naviamp.domain.lyrics.LyricsOffsetController
import app.naviamp.domain.lyrics.LyricsSidecarService
import app.naviamp.domain.lyrics.LyricsTiming
import app.naviamp.domain.waveform.AudioWaveformService
import app.naviamp.ui.radioArtworkNeedsTrackLookup
import app.naviamp.ui.radioTrackArtworkKey
import app.naviamp.ui.radioTrackArtworkMatch
import app.naviamp.ui.radioTrackArtworkQuery
import app.naviamp.domain.network.NetworkMeteringSource
import app.naviamp.domain.settings.audioPrefetchDepthFor
import kotlinx.coroutines.CancellationException
import app.naviamp.app.NaviampPlaybackStreamRelay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.CoroutineContext

/**
 * The one playback-engine adapter used by every Naviamp host.
 *
 * Hosts create a native [PlaybackEngine]. Core owns provider URL resolution, queue navigation,
 * prepared-next behavior, callbacks, and settings application through this class.
 */
@OptIn(ExperimentalAtomicApi::class)
class NaviampCorePlaybackEngineAdapter(
    private val scope: CoroutineScope,
    private val engine: PlaybackEngine,
    private val providerSource: NaviampCoreMediaProviderSource,
    private val settings: () -> PlaybackSettings,
    private val isMobileData: () -> Boolean = { false },
    private val networkMetering: NetworkMeteringSource? = null,
    private val activeSourceId: () -> String? = { null },
    private val verifyProviderNetworkCertificates: () -> Boolean = { true },
    private val cacheSettings: () -> CacheSettings = {
        CacheSettings(audioCachingEnabled = false)
    },
    private val audioAssets: PlaybackAudioAssetRepository = emptyPlaybackAudioAssetRepository(),
    private val cacheAudio: suspend (
        sourceId: String,
        provider: app.naviamp.domain.provider.MediaProvider,
        track: app.naviamp.domain.Track,
        quality: app.naviamp.domain.StreamQuality,
    ) -> PlaybackLocalAudio? = { _, _, _, _ -> null },
    /**
     * Saves the bytes a stream is already delivering as the track's cached copy (#830). Returns
     * whether a complete copy was stored; [feed] is not called when one cannot be.
     */
    private val cacheStreamedAudio: suspend (
        sourceId: String,
        track: app.naviamp.domain.Track,
        quality: app.naviamp.domain.StreamQuality,
        expectedLengthBytes: Long?,
        feed: suspend (app.naviamp.domain.cache.AudioRangeFile) -> Long,
    ) -> app.naviamp.domain.cache.AudioRangeReader? = { _, _, _, _, _ -> null },
    private val preparePrefetchedSidecars: suspend (
        sourceId: String,
        provider: app.naviamp.domain.provider.MediaProvider,
        track: app.naviamp.domain.Track,
        quality: app.naviamp.domain.StreamQuality,
        cachedAudio: PlaybackLocalAudio?,
    ) -> PlaybackSidecarPrepResult = { _, _, _, _, _ -> PlaybackSidecarPrepResult() },
    private val visualizerFrameIntervalMillis: Long = DefaultVisualizerFrameIntervalMillis,
    private val visualizerWorkContext: CoroutineContext = Dispatchers.Default,
) : NaviampCorePlaybackEffectPort, NaviampCoreInternetRadioPlaybackPort, NaviampCoreActivePlaybackProfile {
    // Native polling can deliver Playing after an explicit pause. Preserve the user's intent
    // independently of reported state, including when seeking restarts the native execution.
    private val pauseRequested = AtomicBoolean(false)

    init {
        // A reconnected output resumes as if Play were pressed, so a Pause the receiver sent just
        // before it disconnected cannot keep playback paused here (#855).
        (engine as? OutputReconnectResumePlaybackEngine)?.setOutputReconnectResumeHandler(::resume)
    }

    override val capabilities = NaviampCorePlaybackCapabilities(
        engineName = engine.name,
        supportsDownloadedOnly = true,
        supportsPause = engine.supportsPause,
        supportsSeek = engine.supportsSeek,
        supportsSoftwareVolume = engine.supportsSoftwareVolume,
        supportsVisualizer = (engine as? VisualizerPlaybackEngine)?.supportsVisualizer == true,
    )
    override var playbackSource: PlaybackSource = PlaybackSource.Unknown
        private set
    override var playbackQuality: StreamQuality? = null
        private set
    override var playbackStream: app.naviamp.domain.StreamRequest? = null
        private set
    /** What the engine holds for a gapless transition; [request] is null when that is a local file. */
    private class PreparedStream(val trackId: TrackId, val request: app.naviamp.domain.StreamRequest?)
    private var preparedStream: PreparedStream? = null

    private var observer: NaviampCorePlaybackObserver? = null
    private var queue = PlaybackQueue()
    private var downloadedOnly = false
    override val downloadedOnlyQueue: Boolean get() = downloadedOnly

    /**
     * Saved files only: a downloaded-only queue, or Offline Mode ("Only use downloaded tracks while
     * Offline Mode is enabled"). Read per resolution so turning it on applies to the next track.
     */
    private fun downloadsOnly(): Boolean = downloadedOnly || cacheSettings().offlineModeEnabled
    private var repeatMode = RepeatMode.Off
    private var resolutionJob: Job? = null
    private var unstreamableRecoveryJob: Job? = null
    private var prefetchJob: Job? = null
    /** The current track while its stream has been requested but has not started yet (#829). */
    private val startingTrackId = kotlinx.coroutines.flow.MutableStateFlow<TrackId?>(null)
    private val completedAudioPrefetch = AudioPrefetchCompletionLedger()
    private val completedSidecarPrefetch = AudioPrefetchCompletionLedger()
    private val preparedNextBarrier = PreparedNextPlaybackBarrier(scope)
    private var prefetchGeneration = 0L
    private var generation = 0L
    private var preparedForGeneration = -1L
    private var observedPreparedNextSettings: PreparedNextSettings? = null
    private var playbackState: PlaybackState = PlaybackState.Stopped
    private var resumePositionSeconds: Double? = null
    // Restored metadata and interrupted preview preparation have no runnable native stream yet.
    private var deferredStart = false
    private var visualizerFramesEnabled = false
    private var visualizerSamplingJob: Job? = null
    private val externalStreamUrls = mutableMapOf<TrackId, String>()
    private var stopAfterCurrent = false
    private var authenticatedStreams: NaviampPlaybackStreamRelay? = null
    /**
     * Streams being saved as cached copies while they play, by track (#830). A finished outcome is
     * kept for the current playback selection, so a waiter that arrives after a fast copy completes
     * still learns it was saved; a new selection or stop replaces it.
     */
    private val streamCaptures =
        kotlinx.coroutines.flow.MutableStateFlow<Map<TrackId, kotlinx.coroutines.Deferred<Boolean>>>(emptyMap())
    private val liveTranscodes = app.naviamp.domain.playback.PlaybackLiveTranscodeMemory()
    /** Original file sizes looked up for tracks whose metadata had none, by server and track. */
    private val lookedUpOriginalSizes = kotlinx.coroutines.flow.MutableStateFlow<Map<String, Long?>>(emptyMap())

    override fun attach(observer: NaviampCorePlaybackObserver) {
        this.observer = observer
    }

    override fun setVisualizerFramesEnabled(enabled: Boolean) {
        if (visualizerFramesEnabled == enabled) return
        visualizerFramesEnabled = enabled
        if (enabled) {
            startVisualizerSampling()
        } else {
            visualizerSamplingJob?.cancel()
            visualizerSamplingJob = null
            observer?.onVisualizerFrameChanged(null)
        }
    }

    private fun startVisualizerSampling() {
        if (visualizerSamplingJob?.isActive == true) return
        val visualizerEngine = engine as? VisualizerPlaybackEngine ?: return
        if (!visualizerEngine.supportsVisualizer) return
        visualizerSamplingJob = scope.launch(visualizerWorkContext) {
            while (visualizerFramesEnabled) {
                if (playbackState == PlaybackState.Playing) {
                    observer?.onVisualizerFrameChanged(visualizerEngine.visualizerFrame())
                }
                delay(visualizerFrameIntervalMillis.coerceAtLeast(1L))
            }
        }
    }

    override fun prepareForPreview() {
        val nativeLoading = playbackState == PlaybackState.Loading
        if (resolutionJob?.isActive != true && unstreamableRecoveryJob?.isActive != true && !nativeLoading) return
        // Invalidate even non-cancellable URL resolution and recovery callbacks. Keep the logical
        // queue/seek position so only a later explicit main Resume restarts the deferred track.
        generation++
        // The invalidated engine callback can no longer end the start, so end it here.
        startingTrackId.value = null
        resolutionJob?.cancel()
        resolutionJob = null
        unstreamableRecoveryJob?.cancel()
        unstreamableRecoveryJob = null
        cancelAudioPrefetch()
        clearAudioPrefetchCompletions()
        deferredStart = true
        pauseRequested.store(true)
        if (nativeLoading) engine.stop() else engine.pause()
        playbackState = PlaybackState.Paused
        observer?.onStateChanged(playbackState)
    }

    override fun pause() {
        pauseRequested.store(true)
        engine.pause()
    }
    override fun resume() {
        pauseRequested.store(false)
        if (deferredStart) startCurrent(resumePositionSeconds) else engine.resume()
    }

    override fun startOrRestore(): Boolean {
        queue.currentIndex.takeIf { it in queue.tracks.indices } ?: return false
        val position = resumePositionSeconds
        startCurrent(position)
        return true
    }

    override fun seek(positionSeconds: Double) {
        if (seekBeforeDeferredStart(positionSeconds)) return
        if (engine is RestartOnSeekPlaybackEngine) {
            val preservePausedState = pauseRequested.load() || playbackState == PlaybackState.Paused
            clearPreparedTransition()
            authenticatedStreams?.clearCurrent()
            startCurrent(positionSeconds, pauseWhenStarted = preservePausedState)
        } else {
            // Seeking inside the loaded stream discards what the engine prepared to follow it.
            preparedStream = null
            engine.seek(positionSeconds)
        }
    }

    override fun replayCurrent(positionSeconds: Double) {
        if (seekBeforeDeferredStart(positionSeconds)) return
        startCurrent(positionSeconds, pauseWhenStarted = pauseRequested.load() || playbackState == PlaybackState.Paused)
    }

    private fun seekBeforeDeferredStart(positionSeconds: Double): Boolean {
        if (!deferredStart) return false
        resumePositionSeconds = positionSeconds
        observer?.onProgressChanged(PlaybackProgress(positionSeconds, queue.current?.durationSeconds?.toDouble()))
        return true
    }

    override fun setVolume(percent: Int) {
        engine.setVolume(percent)
    }

    override fun stop() {
        deferredStart = false
        pauseRequested.store(false)
        resumePositionSeconds = null
        generation += 1
        // The invalidated engine callback can no longer end the start, so end it here.
        startingTrackId.value = null
        replaceStreamCaptureOutcomes(keep = null)
        resolutionJob?.cancel()
        resolutionJob = null
        unstreamableRecoveryJob?.cancel()
        unstreamableRecoveryJob = null
        cancelAudioPrefetch()
        clearAudioPrefetchCompletions()
        preparedStream = null
        (engine as? QueueAwarePlaybackEngine)?.clearPreparedNext()
        (engine as? DownloadFallbackAwarePlaybackEngine)?.setDownloadFallbackListener(null)
        authenticatedStreams?.close()
        authenticatedStreams = null
        engine.stop()
        playbackState = PlaybackState.Stopped
        publishPlaybackSource(PlaybackSource.Unknown, null)
        // Stop invalidates the old engine callbacks above; publish the terminal state ourselves
        // so Core and native media sessions cannot retain the previous Playing/Paused state.
        observer?.onProgressChanged(PlaybackProgress.Unknown)
        observer?.onStateChanged(playbackState)
    }

    override fun applyProviderQueue(queue: PlaybackQueue, clearPreparedNext: Boolean) {
        downloadedOnly = false
        applyQueue(queue, clearPreparedNext)
    }

    override fun applyDownloadedQueue(queue: PlaybackQueue, clearPreparedNext: Boolean) {
        downloadedOnly = true
        applyQueue(queue, clearPreparedNext)
    }

    override fun applyQueue(queue: PlaybackQueue, clearPreparedNext: Boolean) {
        this.queue = queue
        cancelAudioPrefetch()
        clearAudioPrefetchCompletions()
        if (clearPreparedNext) {
            preparedStream = null
            (engine as? QueueAwarePlaybackEngine)?.clearPreparedNext()
            authenticatedStreams?.clearPrepared()
            preparedForGeneration = -1L
        }
        // While the current track is starting, its start callback begins prefetch (#829). The
        // reported state can still be the previous track's Playing during URL resolution.
        if (
            startingTrackId.value == null &&
            (playbackState == PlaybackState.Playing || playbackState == PlaybackState.Paused)
        ) {
            providerSource.current()?.let { provider ->
                startAudioPrefetch(
                    provider = provider,
                    quality = provider.capabilities.effectiveStreamingQuality(
                        effectivePlaybackSettingsForTrack(queue.currentIndex).streamQualityForNetwork(isMobileData()),
                    ),
                    requestGeneration = generation,
                )
            }
        }
    }

    override fun restoreQueue(queue: PlaybackQueue, startPositionSeconds: Double?) {
        downloadedOnly = false
        cancelAudioPrefetch()
        clearAudioPrefetchCompletions()
        this.queue = queue
        resumePositionSeconds = startPositionSeconds
        deferredStart = true
        pauseRequested.store(true)
        preparedStream = null
        (engine as? QueueAwarePlaybackEngine)?.clearPreparedNext()
        authenticatedStreams?.clearPrepared()
        preparedForGeneration = -1L
    }

    override fun restoreInternetRadio(station: InternetRadioStation) {
        downloadedOnly = false
        cancelAudioPrefetch()
        clearAudioPrefetchCompletions()
        val track = internetRadioTrack(station)
        externalStreamUrls[track.id] = station.streamUrl
        queue = PlaybackQueue(listOf(track), 0)
        resumePositionSeconds = null
    }

    override fun applyNavigation(command: PlaybackQueueNavigationCommand) {
        applyNavigation(command, preservePreparedTransition = false)
    }

    override fun applyAutomaticNavigation(command: PlaybackQueueNavigationCommand) {
        applyNavigation(command, preservePreparedTransition = true)
    }

    private fun applyNavigation(
        command: PlaybackQueueNavigationCommand,
        preservePreparedTransition: Boolean,
    ) {
        resumePositionSeconds = null
        when (command) {
            PlaybackQueueNavigationCommand.Previous -> queue = queue.previous(repeatMode)
            PlaybackQueueNavigationCommand.Next -> queue = queue.next(repeatMode)
            is PlaybackQueueNavigationCommand.JumpTo -> queue = queue.jumpTo(command.index)
            PlaybackQueueNavigationCommand.RestartCurrent -> {
                engine.seek(0.0)
                return
            }
            PlaybackQueueNavigationCommand.None -> return
        }
        if (!preservePreparedTransition) clearPreparedTransition()
        cancelAudioPrefetch()
        startCurrent(startPositionSeconds = null, stopCurrentPlayback = !preservePreparedTransition)
    }

    override fun applyRepeatMode(mode: RepeatMode) {
        repeatMode = mode
    }

    override fun playQueueSelection(queue: PlaybackQueue, index: Int) {
        downloadedOnly = false
        selectQueue(queue, index)
    }

    override fun playDownloadedQueueSelection(queue: PlaybackQueue, index: Int) {
        downloadedOnly = true
        selectQueue(queue, index)
    }

    override fun selectExistingQueueItem(queue: PlaybackQueue, index: Int) = selectQueue(queue, index)

    private fun selectQueue(queue: PlaybackQueue, index: Int) {
        if (index !in queue.tracks.indices) return
        cancelAudioPrefetch()
        clearAudioPrefetchCompletions()
        resumePositionSeconds = null
        this.queue = queue.jumpTo(index)
        clearPreparedTransition()
        startCurrent(startPositionSeconds = null)
    }

    private fun clearPreparedTransition() {
        schedulePreparedNextInvalidation()
    }

    private fun schedulePreparedNextInvalidation() {
        preparedStream = null
        authenticatedStreams?.clearPrepared()
        val queueEngine = engine as? QueueAwarePlaybackEngine ?: return
        preparedForGeneration = -1L
        preparedNextBarrier.invalidate {
            queueEngine.clearPreparedNext()
        }
    }

    override suspend fun play(station: InternetRadioStation) {
        val track = internetRadioTrack(station)
        externalStreamUrls[track.id] = station.streamUrl
        playQueueSelection(PlaybackQueue(listOf(track), 0), 0)
    }

    override fun diagnostics(): List<Pair<String, String>> =
        (engine as? PlaybackEngineDiagnostics)?.statsRows().orEmpty()

    private fun reportResolutionFailure(requestGeneration: Long, failure: Throwable) {
        if (failure is kotlinx.coroutines.CancellationException) throw failure
        if (requestGeneration != generation) return
        startingTrackId.value = null
        authenticatedStreams?.clearCurrent()
        authenticatedStreams?.clearPrepared()
        engine.stop()
        playbackState = PlaybackState.Error(
            if (failure is app.naviamp.domain.playback.DownloadedAudioUnavailableException) {
                app.naviamp.domain.playback.PlaybackTrackNotDownloaded
            } else {
                failure.message.orEmpty()
            },
        )
        observer?.onStateChanged(playbackState)
    }

    private fun startCurrent(
        startPositionSeconds: Double?,
        pauseWhenStarted: Boolean = false,
        recoveryLocalAudio: PlaybackLocalAudio? = null,
        recoveryQuality: StreamQuality? = null,
        stopCurrentPlayback: Boolean = false,
        /** Start prefetch once this stream plays; a retry inherits the attempt it replaces. */
        prefetchOnStart: Boolean = true,
    ) {
        val track = queue.current ?: return
        deferredStart = false
        pauseRequested.store(pauseWhenStarted)
        if (recoveryLocalAudio == null) {
            unstreamableRecoveryJob?.cancel()
            unstreamableRecoveryJob = null
        }
        resumePositionSeconds = startPositionSeconds
        val requestGeneration = ++generation
        replaceStreamCaptureOutcomes(keep = track.id)
        startingTrackId.value = track.id
        // The engine continues with a stream it prepared for this track, whatever is requested now.
        val adopted = preparedStream?.takeIf {
            it.trackId == track.id && (startPositionSeconds ?: 0.0) <= 0.0 &&
                recoveryLocalAudio == null && recoveryQuality == null
        }
        preparedStream = null
        val continuesAdopted = adopted != null && authenticatedStreams?.adoptPrepared(track.id) == true
        val preparedNextInvalidation = preparedNextBarrier.currentInvalidation()
        resolutionJob?.cancel()
        // Invalidate callbacks first, then stop before a dispatcher can start the next stream inline.
        // Automatic advance retains the prepared transition and never takes this manual-skip path.
        if (stopCurrentPlayback) engine.stop()
        resolutionJob = scope.launch {
            preparedNextInvalidation?.join()
            if (requestGeneration != generation) return@launch
            val provider = providerSource.current()
            val externalStreamUrl = externalStreamUrls[track.id].takeUnless { downloadsOnly() }
            val playbackSettings = effectivePlaybackSettingsForTrack(queue.currentIndex)
            val transitionSettings = effectivePlaybackSettingsForTransition()
            applyProfileEngineSettings(playbackSettings, transitionSettings)
            val mobileData = isMobileData()
            val requestedQuality = recoveryQuality ?: playbackSettings.streamQualityForNetwork(mobileData)
            val quality = provider?.capabilities?.effectiveStreamingQuality(requestedQuality)
                ?: requestedQuality
            val sourcePlan = try { if (externalStreamUrl != null) {
                null
            } else if (recoveryQuality != null) {
                providerPlaybackAudioSourcePlan(
                    track = track,
                    quality = quality,
                    startPositionSeconds = startPositionSeconds,
                ).withExpectedOriginalFile(provider?.sendsOriginalFile(track, quality) == true)
                    .withAudioStreamOffsetSupport(provider?.capabilities?.supportsAudioStreamOffset == true)
            } else if (recoveryLocalAudio != null) {
                cachedPlaybackAudioSourcePlan(
                    track = track,
                    quality = quality,
                    startPositionSeconds = startPositionSeconds,
                    localAudio = recoveryLocalAudio,
                )
            } else {
                resolvePlaybackAudioSource(
                    sourceId = activeSourceId(),
                    track = track,
                    quality = quality,
                    audioCachingEnabled = cacheSettings().audioCachingEnabled,
                    audioAssets = audioAssets,
                    downloadedTrackPlayback = playbackSettings.downloadedTrackPlayback,
                    downloadedOnly = downloadsOnly(),
                    allowMismatchedCachedAudio = playbackSettings.allowMismatchedCachedAudioForNetwork(mobileData),
                    startPositionSeconds = startPositionSeconds,
                ).withExpectedOriginalFile(provider?.sendsOriginalFile(track, quality) == true)
                    .withAudioStreamOffsetSupport(provider?.capabilities?.supportsAudioStreamOffset == true)
            } } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                reportResolutionFailure(requestGeneration, failure)
                return@launch
            }
            val plannedAudioSource = sourcePlan?.withPlaybackIdContinuing(adopted?.request)
            var openedStream: app.naviamp.domain.StreamRequest? = null
            var usesProviderTransport = false
            var randomAccess: app.naviamp.domain.playback.PlaybackRandomAccessSource? = null
            var resolvedAudioSource = plannedAudioSource
            val streamUrl = externalStreamUrl ?: runCatching {
                requireNotNull(plannedAudioSource).playbackStreamUrl { _ ->
                    val resolved = resolveProviderStream(
                        provider ?: throw IllegalStateException(app.naviamp.domain.playback.PlaybackStreamRequiresConnection),
                        plannedAudioSource,
                        NaviampPlaybackStreamRelay.Slot.Current,
                        track,
                    )
                    usesProviderTransport = resolved.usesProviderTransport
                    randomAccess = resolved.randomAccess
                    resolvedAudioSource = resolved.plan
                    openedStream = resolved.request
                    resolved.url
                }
            }.getOrElse { failure ->
                reportResolutionFailure(requestGeneration, failure)
                return@launch
            }
            val audioSource = resolvedAudioSource?.resolvedForPlaybackUrl(streamUrl)
            // A range-capable response or a saved copy is the original only when its length is the
            // original size: a server can also serve a stored transcode with byte ranges.
            val originalFileLength = audioSource?.originalFileCandidateLength(randomAccess?.lengthBytes)
            val originalFileConfirmed = originalFileLength != null && track.isOriginalFileLength(originalFileLength)
            // A transcode can arrive below the requested bit rate, for example under a server-side
            // player cap, so measure what actually plays and show that instead. Only bytes known to
            // be a server transcode are measured: a variable-rate original never gives a true reading.
            val provenTranscode = (plannedAudioSource?.target?.providerStreamRequest?.expectsOriginalFile == true &&
                audioSource?.target?.providerStreamRequest?.expectsOriginalFile == false) ||
                (originalFileLength != null && (track.audioInfo?.sizeBytes ?: 0L) > 0L && !originalFileConfirmed)
            val meterApplies = AtomicBoolean(false)
            if (requestGeneration != generation) return@launch
            if (!usesProviderTransport) authenticatedStreams?.clearCurrent(keepAdopted = true)
            playbackStream = when {
                externalStreamUrl != null -> null
                adopted != null -> adopted.request
                else -> openedStream
            }
            if (audioSource == null) {
                publishPlaybackSource(PlaybackSource.ProviderStream, null)
            } else {
                publishPlaybackSource(audioSource.source, audioSource.playingQuality(originalFileConfirmed))
                if (provider != null && originalFileLength != null && track.audioInfo?.sizeBytes == null) {
                    // Older metadata has no size. Look it up without holding playback, which may be
                    // a local file with the server unreachable, and update the badge if it matches.
                    scope.launch {
                        val originalSize = lookedUpOriginalFileLength(provider, track, audioSource) ?: return@launch
                        if (requestGeneration != generation || playbackSource != audioSource.source) return@launch
                        if (originalSize == originalFileLength) {
                            publishPlaybackSource(audioSource.source, audioSource.playingQuality(true))
                        } else {
                            // Not the original after all: the bytes are a server transcode.
                            meterApplies.store(true)
                        }
                    }
                }
            }
            val meteredSource = audioSource?.source
            val meteredQuality = playbackQuality.takeIf { audioSource != null } as? StreamQuality.Transcoded
            val bitrateMeter = meteredQuality?.let { app.naviamp.domain.playback.PlaybackBitrateMeter() }
            if (meteredQuality != null && track.measuredBitrateApplies(meteredQuality, provenTranscode)) {
                meterApplies.store(true)
            }

            val request = if (externalStreamUrl != null) {
                PlaybackRequest(
                    url = streamUrl,
                    isLive = true,
                    mediaId = track.id.value,
                    replayGainMode = app.naviamp.domain.playback.ReplayGainMode.Off,
                )
            } else planPlaylistTrackStartWork(
                sessionId = requestGeneration,
                track = track,
                playbackSource = requireNotNull(audioSource).source,
                streamUrl = streamUrl,
                fallbackStreamUrl = audioSource.fallbackPlaybackUrl(),
                replayGainMode = playbackSettings.replayGainMode,
                replayGainPreampDb = playbackSettings.replayGainPreampDb,
                replayGain = track.replayGain?.let { PlaybackReplayGain(it, ReplayGainSource.Provider) },
                supportsReplayGain = engine.supportsReplayGain,
                engineStartPositionSeconds = requireNotNull(audioSource).target.engineStartPositionSeconds,
                coverArtUrl = track.coverArtId?.let { provider?.coverArtUrl(it) },
            ).request.copy(randomAccess = randomAccess, interruption = authenticatedStreams?.interruption(streamUrl))
            // Upcoming downloads wait until this stream is playing: started together, they compete
            // with its first buffer and cause a slow start and dropouts on uncached tracks (#829).
            val prefetchAfterStart = AtomicBoolean(provider != null && prefetchOnStart)
            // A recovery transcode is for this track only; upcoming tracks keep the queue's quality.
            val prefetchQuality = provider?.capabilities?.effectiveStreamingQuality(playbackSettings.streamQualityForNetwork(mobileData))
            (engine as? NetworkCertificateVerificationPlaybackEngine)
                ?.setNetworkCertificateVerification(
                    enabled = externalStreamUrl != null || verifyProviderNetworkCertificates(),
                )
            observedPreparedNextSettings = preparedNextSettings()
            (engine as? DownloadFallbackAwarePlaybackEngine)?.setDownloadFallbackListener(
                audioSource?.fallbackLocalAudio?.let { fallback ->
                    {
                        if (requestGeneration == generation) {
                            playbackStream = null
                            publishPlaybackSource(
                                audioSource.fallbackSource,
                                fallback.playingQuality ?: quality,
                            )
                        }
                    }
                },
            )
            val executionFinished = AtomicBoolean(false)
            // A stream adopted for the previous track plays until this one replaces it.
            if (!continuesAdopted) authenticatedStreams?.releaseAdopted(track.id)
            engine.play(
                scope = scope,
                request = request,
                onStateChanged = { state ->
                    if (requestGeneration == generation && !executionFinished.load()) {
                        // End-sync and native polling share one execution. Once completion has
                        // been delivered, a late Playing/Loading callback must not cancel Core's
                        // pending Autoplay or cause the same queue item to finish twice.
                        if (state == PlaybackState.Finished && !executionFinished.compareAndSet(false, true)) return@play
                        if (state is PlaybackState.Error) {
                            authenticatedStreams?.clearCurrent()
                            // Nothing follows a track that failed, so what was prepared must not play on.
                            clearPreparedTransition()
                            app.naviamp.domain.diagnostics.NaviampLog.error(
                                "playback.error",
                                "reason" to app.naviamp.domain.diagnostics.NaviampLogField.TypeName(state.reason?.name ?: "Unknown"),
                                "code" to app.naviamp.domain.diagnostics.NaviampLogField.Code(
                                    app.naviamp.domain.diagnostics.NaviampDiagnosticCode.PlaybackError,
                                ),
                            )
                        }
                        if (
                            state is PlaybackState.Error &&
                            state.reason == PlaybackFailureReason.UnsupportedFormat &&
                            !downloadsOnly() &&
                            recoveryQuality == null &&
                            externalStreamUrl == null &&
                            provider?.capabilities?.supportsStreamingTranscode == true
                        ) {
                            playbackState = PlaybackState.Loading
                            observer?.onStateChanged(playbackState)
                            startCurrent(
                                startPositionSeconds = startPositionSeconds,
                                pauseWhenStarted = pauseRequested.load(),
                                recoveryQuality = StreamQuality.Transcoded(AudioCodec.Mp3, 320),
                                prefetchOnStart = prefetchAfterStart.load(),
                            )
                            return@play
                        }
                        if (
                            state is PlaybackState.Error &&
                            state.reason == PlaybackFailureReason.UnstreamableNetworkSource &&
                            recoveryLocalAudio == null &&
                            !track.id.isDiscoveryPreview() &&
                            externalStreamUrl == null &&
                            audioSource?.source in setOf(
                                PlaybackSource.ProviderStream,
                                PlaybackSource.ProviderStreamCacheDisabled,
                            )
                        ) {
                            val sourceId = activeSourceId()
                            if (provider != null && sourceId != null && unstreamableRecoveryJob?.isActive != true) {
                                playbackState = PlaybackState.Loading
                                observer?.onStateChanged(playbackState)
                                unstreamableRecoveryJob = scope.launch {
                                    val cachedAudio = try {
                                        cacheAudio(sourceId, provider, track, quality)
                                    } catch (cancellation: kotlinx.coroutines.CancellationException) {
                                        throw cancellation
                                    } catch (_: Throwable) {
                                        null
                                    }
                                    if (requestGeneration != generation) return@launch
                                    unstreamableRecoveryJob = null
                                    if (cachedAudio != null) {
                                        startCurrent(
                                            startPositionSeconds = startPositionSeconds,
                                            pauseWhenStarted = pauseRequested.load(),
                                            recoveryLocalAudio = cachedAudio,
                                            prefetchOnStart = prefetchAfterStart.load(),
                                        )
                                    } else {
                                        startingTrackId.compareAndSet(track.id, null)
                                        playbackState = state
                                        observer?.onStateChanged(state)
                                    }
                                }
                                return@play
                            }
                        }
                        // Past the recovery paths above, which restart this same track: any state
                        // but Loading ends the start, so waiters for it may proceed (#829).
                        if (state != PlaybackState.Loading) startingTrackId.compareAndSet(track.id, null)
                        if (
                            (state == PlaybackState.Playing || state == PlaybackState.Paused) &&
                            prefetchAfterStart.compareAndSet(true, false)
                        ) {
                            startAudioPrefetch(requireNotNull(provider), requireNotNull(prefetchQuality), requestGeneration)
                        }
                        if (pauseRequested.load() && state == PlaybackState.Playing) {
                            engine.pause()
                            return@play
                        }
                        playbackState = state
                        if (state == PlaybackState.Finished || state == PlaybackState.Stopped) resumePositionSeconds = null
                        observer?.onStateChanged(state)
                    }
                },
                onProgressChanged = { progress ->
                    // A deferred start means the loaded stream is no longer the queue's current track.
                    if (requestGeneration == generation && !deferredStart && !executionFinished.load() &&
                        playbackState !is PlaybackState.Error) {
                        val timelineProgress = progress.withProviderStartOffset(
                            providerStartPositionSeconds = audioSource
                                ?.target
                                ?.providerStreamRequest
                                ?.startPositionSeconds,
                            trackDurationSeconds = track.durationSeconds,
                        )
                        val currentPlaybackSettings = effectivePlaybackSettingsForTrack(queue.currentIndex)
                        val currentTransitionSettings = effectivePlaybackSettingsForTransition()
                        applyProfileEngineSettings(currentPlaybackSettings, currentTransitionSettings)
                        invalidatePreparedNextWhenSettingsChange(preparedNextSettings())
                        if (playbackState == PlaybackState.Playing || playbackState == PlaybackState.Paused) {
                            timelineProgress.positionSeconds?.takeIf { it.isFinite() && it >= 0.0 }
                                ?.let { resumePositionSeconds = it }
                        }
                        observer?.onProgressChanged(timelineProgress)
                        if (bitrateMeter != null && meteredQuality != null && playbackState == PlaybackState.Playing &&
                            playbackSource == meteredSource && playbackQuality is StreamQuality.Transcoded &&
                            meterApplies.load()) {
                            (engine as? app.naviamp.domain.playback.StreamByteSamplingPlaybackEngine)
                                ?.currentStreamByteSample()
                                ?.let { sample -> meteredQuality.withMeasuredBitrate(bitrateMeter.accept(sample)) }
                                ?.takeIf { it != playbackQuality }
                                ?.let { measured -> publishPlaybackSource(playbackSource, measured) }
                        }
                        if (
                            playbackState == PlaybackState.Playing &&
                            provider != null &&
                            preparedForGeneration != requestGeneration &&
                            shouldPrepareNext(timelineProgress, currentTransitionSettings)
                        ) {
                            preparedForGeneration = requestGeneration
                            val cancelledPrefetch = cancelAudioPrefetch()
                            preparedNextBarrier.launchPreparation {
                                cancelledPrefetch?.join()
                                prepareNext(provider, requestGeneration)
                            }
                        }
                    }
                },
                onMetadataChanged = { metadata ->
                    if (requestGeneration == generation && !executionFinished.load()) observer?.onMetadataChanged(metadata)
                },
            )
        }
    }

    private fun publishPlaybackSource(source: PlaybackSource, quality: StreamQuality?) {
        playbackSource = source
        playbackQuality = quality
        observer?.onSourceChanged(source, quality)
    }

    private fun startAudioPrefetch(
        provider: app.naviamp.domain.provider.MediaProvider,
        quality: app.naviamp.domain.StreamQuality,
        requestGeneration: Long,
    ) {
        if (downloadsOnly()) return
        val activePrefetchGeneration = ++prefetchGeneration
        prefetchJob?.cancel()
        prefetchJob = null
        val configured = cacheSettings()
        val work = planAudioPrefetchWork(
            sourceId = activeSourceId(),
            provider = provider,
            quality = quality,
            queue = queue,
            enabled = configured.audioCachingEnabled,
            configuredDepth = configured.audioPrefetchDepthFor(networkMetering),
            completedAudio = completedAudioPrefetch,
            completedSidecars = completedSidecarPrefetch,
        ) ?: return
        prefetchJob = scope.launch {
            runAudioPrefetch(
                stats = work.stats,
                items = work.items,
                isActive = {
                    requestGeneration == generation && activePrefetchGeneration == prefetchGeneration
                },
                currentDepth = { cacheSettings().audioPrefetchDepthFor(networkMetering) },
                cacheAudio = { track ->
                    val plan = resolvePlaybackAudioSource(
                        sourceId = work.sourceId,
                        track = track,
                        quality = work.quality,
                        audioCachingEnabled = true,
                        audioAssets = audioAssets,
                        downloadedTrackPlayback = settings().downloadedTrackPlayback,
                        allowMismatchedCachedAudio = settings().allowMismatchedCachedAudioForNetwork(isMobileData()),
                    )
                    plan.localAudio ?: cacheAudio(work.sourceId, work.provider, track, work.quality)
                },
                prepareSidecars = { track, cachedAudio ->
                    preparePrefetchedSidecars(
                        work.sourceId,
                        work.provider,
                        track,
                        work.quality,
                        cachedAudio,
                    )
                },
                onAudioCached = { key ->
                    if (requestGeneration == generation && activePrefetchGeneration == prefetchGeneration) {
                        completedAudioPrefetch.record(key)
                    }
                },
                onSidecarsPrepared = { key ->
                    if (requestGeneration == generation && activePrefetchGeneration == prefetchGeneration) {
                        completedSidecarPrefetch.record(key)
                    }
                },
            )
        }
    }

    /**
     * Suspends while [trackId] is the current track and its stream has not started, so other
     * transfers of the same track wait instead of competing with its first buffer (#829).
     */
    suspend fun awaitStreamStarted(trackId: TrackId) {
        startingTrackId.first { it != trackId }
    }

    /**
     * Whether [trackId]'s own stream was saved as its cached copy. Suspends until the stream has
     * started and, when it is being saved, until every byte has arrived; false when the stream is
     * not being saved or playback moved on first.
     */
    suspend fun awaitStreamedAudioCached(trackId: TrackId): Boolean {
        awaitStreamStarted(trackId)
        return streamCaptures.value[trackId]?.await() == true
    }

    /** Whether [track]'s stream for [request] may be saved as its cached copy. */
    private fun savesStream(track: app.naviamp.domain.Track, request: app.naviamp.domain.StreamRequest): Boolean =
        activeSourceId() != null && cacheSettings().audioCachingEnabled && !track.id.isDiscoveryPreview() &&
            // Only a stream from the start of the track is the track: one that begins at an offset is not.
            (request.startPositionSeconds ?: 0.0) <= 0.0 && streamCaptures.value[track.id]?.isActive != true

    /**
     * Has [collector] save [track]'s stream as its cached copy, or returns null when the stream must
     * not be saved. [expectedLengthBytes] is null for a stream whose length is known only at its end.
     */
    private fun <T : app.naviamp.app.NaviampPlaybackStreamCollector> saveStream(
        track: app.naviamp.domain.Track,
        request: app.naviamp.domain.StreamRequest,
        expectedLengthBytes: Long?,
        collector: T,
    ): T? {
        val sourceId = activeSourceId() ?: return null
        if (!savesStream(track, request)) return null
        val saved = scope.async {
            try {
                val reader = cacheStreamedAudio(sourceId, track, request.quality, expectedLengthBytes, collector::collect)
                if (reader != null) collector.saved(reader)
                reader != null
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                // Abandoned because playback moved on; only this scope's own cancellation propagates.
                currentCoroutineContext().ensureActive()
                false
            } catch (_: Exception) {
                false
            } finally {
                collector.abandon()
            }
        }
        // Registered before the relay hands the stream to the engine (a spool) or before its first
        // byte (a capture), so before playback can report that the start has ended. The outcome stays
        // until the selection changes, even once it completes.
        streamCaptures.update { it + (track.id to saved) }
        return collector
    }

    /** Drops finished capture outcomes of every track but [keep]; captures still saving stay. */
    private fun replaceStreamCaptureOutcomes(keep: TrackId?) {
        streamCaptures.update { captures -> captures.filter { (id, saved) -> saved.isActive || id == keep } }
    }

    private fun cancelAudioPrefetch(): Job? {
        prefetchGeneration += 1
        val cancelled = prefetchJob
        cancelled?.cancel()
        prefetchJob = null
        return cancelled
    }

    private fun clearAudioPrefetchCompletions() {
        completedAudioPrefetch.clear()
        completedSidecarPrefetch.clear()
    }

    override fun setStopAfterCurrent(enabled: Boolean) {
        if (stopAfterCurrent == enabled) return
        stopAfterCurrent = enabled
        if (enabled) schedulePreparedNextInvalidation()
    }

    private fun shouldPrepareNext(progress: app.naviamp.domain.playback.PlaybackProgress, settings: PlaybackSettings): Boolean {
        if (stopAfterCurrent) return false
        val nextIndex = queue.nextIndex(repeatMode, repeatTrack = true)
        return planPrepareNextPlayback(
            progress = progress,
            nextQueueIndex = nextIndex,
            alreadyPreparedNext = preparedForGeneration == generation,
            gaplessEnabled = settings.gaplessEnabled,
            supportsGapless = engine.supportsGapless,
            crossfadeDurationSeconds = settings.crossfadeDurationSeconds,
            supportsCrossfade = engine.supportsCrossfade,
            gaplessPrepareWindowSeconds = CoreGaplessPrepareWindowSeconds,
        ).shouldPrepare
    }

    override fun globalPreparedNextSettingsChanged(global: PlaybackSettings) {
        invalidatePreparedNextWhenSettingsChange(preparedNextSettings(global))
    }

    private fun invalidatePreparedNextWhenSettingsChange(current: PreparedNextSettings) {
        val previous = observedPreparedNextSettings
        observedPreparedNextSettings = current
        if (previous == null || previous == current) return
        schedulePreparedNextInvalidation()
    }

    /** What a prepared next stream captures: its transition and its own resolved ReplayGain. */
    private fun preparedNextSettings(global: PlaybackSettings = settings()): PreparedNextSettings {
        val transition = effectivePlaybackSettingsForTransition(global)
        val next = queue.nextIndex(repeatMode, repeatTrack = true)
            ?.let { effectivePlaybackSettingsForTrack(it, global) }
        return PreparedNextSettings(
            gaplessEnabled = transition.gaplessEnabled,
            crossfadeDurationSeconds = transition.crossfadeDurationSeconds,
            replayGainMode = next?.replayGainMode,
            replayGainPreampDb = next?.replayGainPreampDb,
        )
    }

    private suspend fun prepareNext(
        provider: app.naviamp.domain.provider.MediaProvider,
        requestGeneration: Long,
    ) {
        val queueEngine = engine as? QueueAwarePlaybackEngine ?: return
        val nextIndex = queue.nextIndex(repeatMode, repeatTrack = true) ?: return
        val next = queue.tracks.getOrNull(nextIndex) ?: return
        val playbackSettings = effectivePlaybackSettingsForTrack(nextIndex)
        val mobileData = isMobileData()
        val nextQuality = provider.capabilities.effectiveStreamingQuality(
            playbackSettings.streamQualityForNetwork(mobileData),
        )
        val audioSource = try { resolvePlaybackAudioSource(
            sourceId = activeSourceId(),
            track = next,
            quality = nextQuality,
            startPositionSeconds = null,
            audioCachingEnabled = cacheSettings().audioCachingEnabled,
            audioAssets = audioAssets,
            downloadedTrackPlayback = playbackSettings.downloadedTrackPlayback,
            downloadedOnly = downloadsOnly(),
            allowMismatchedCachedAudio = playbackSettings.allowMismatchedCachedAudioForNetwork(mobileData),
        ).withExpectedOriginalFile(provider.sendsOriginalFile(next, nextQuality))
            .withPlaybackIdContinuing(null)
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (_: Exception) { return }
        var randomAccess: app.naviamp.domain.playback.PlaybackRandomAccessSource? = null
        var openedStream: app.naviamp.domain.StreamRequest? = null
        val streamUrl = runCatching {
            audioSource.playbackStreamUrl { _ ->
                resolveProviderStream(provider, audioSource, NaviampPlaybackStreamRelay.Slot.PreparedNext, next).let { resolved ->
                    randomAccess = resolved.randomAccess
                    openedStream = resolved.request
                    resolved.url
                }
            }
        }.getOrNull() ?: return
        if (requestGeneration != generation) return
        (engine as? NetworkCertificateVerificationPlaybackEngine)
            ?.setNetworkCertificateVerification(verifyProviderNetworkCertificates())
        val work = planPlaylistTrackStartWork(
            sessionId = requestGeneration,
            track = next,
            playbackSource = audioSource.source,
            streamUrl = streamUrl,
            fallbackStreamUrl = audioSource.fallbackPlaybackUrl(),
            replayGainMode = playbackSettings.replayGainMode,
            replayGainPreampDb = playbackSettings.replayGainPreampDb,
            replayGain = next.replayGain?.let { PlaybackReplayGain(it, ReplayGainSource.Provider) },
            supportsReplayGain = engine.supportsReplayGain,
            engineStartPositionSeconds = audioSource.target.engineStartPositionSeconds,
            coverArtUrl = next.coverArtId?.let(provider::coverArtUrl),
        )
        preparedStream = PreparedStream(next.id, openedStream)
        queueEngine.prepareNext(work.request.copy(
            randomAccess = randomAccess, interruption = authenticatedStreams?.interruption(streamUrl)))
    }

    /**
     * Names the server stream of a new playback. One that continues the [prepared] stream keeps its
     * name, so the provider returns the same stream; a changed request is another stream.
     */
    @OptIn(kotlin.uuid.ExperimentalUuidApi::class)
    private fun app.naviamp.domain.playback.PlaybackAudioSourcePlan.withPlaybackIdContinuing(
        prepared: app.naviamp.domain.StreamRequest?,
    ): app.naviamp.domain.playback.PlaybackAudioSourcePlan =
        withPlaybackId(
            prepared?.playbackId?.takeIf { prepared.copy(playbackId = null) == target.providerStreamRequest }
                ?: kotlin.uuid.Uuid.random().toString(),
        )

    private class ResolvedProviderStream(
        val url: String,
        /** The request that opened the stream at [url]. */
        val request: app.naviamp.domain.StreamRequest,
        val usesProviderTransport: Boolean,
        val randomAccess: app.naviamp.domain.playback.PlaybackRandomAccessSource?,
        val plan: app.naviamp.domain.playback.PlaybackAudioSourcePlan,
    )

    /**
     * Opens the provider stream for [plan]. When the provider expected the original file but the
     * range probe establishes a live transcode, for example because of a server-side player bit-rate
     * cap, request it again as a transcode so the server applies the start position. An inconclusive
     * probe, such as a proxy that ignores the range for an original file, keeps the local seek.
     * Once a source of [sourceBitrateKbps] was transcoded, higher-rate sources starting at the
     * beginning skip the probe, which would only start a transcode on the server and discard it. A
     * start position always probes: the server cap may have changed, and a wrong guess would send an
     * offset the server ignores for an original file, restarting playback at zero.
     */
    private suspend fun resolveProviderStream(
        provider: app.naviamp.domain.provider.MediaProvider,
        plan: app.naviamp.domain.playback.PlaybackAudioSourcePlan,
        slot: NaviampPlaybackStreamRelay.Slot,
        track: app.naviamp.domain.Track,
    ): ResolvedProviderStream {
        val sourceBitrateKbps = track.audioInfo?.bitrateKbps
        val request = plan.target.providerStreamRequest
        val serverKey = provider.liveTranscodeKey()
        val startsAtBeginning = (plan.target.engineStartPositionSeconds ?: 0.0) <= 0.0
        if (request.expectsOriginalFile && startsAtBeginning &&
            liveTranscodes.isKnownTranscode(serverKey, request.quality, sourceBitrateKbps)) {
            return resolveProviderStream(
                provider,
                plan.withServerTranscoding(provider.capabilities.supportsAudioStreamOffset),
                slot,
                track,
            )
        }
        val (url, usesTransport) = playbackStreamUrl(provider, request, slot, track)
        val randomAccess = if (usesTransport) authenticatedStreams?.randomAccessSource(url) else null
        if (request.expectsOriginalFile && randomAccess == null &&
            authenticatedStreams?.probeShowsLiveTranscode(url) == true) {
            liveTranscodes.recordTranscode(serverKey, request.quality, sourceBitrateKbps)
            return resolveProviderStream(
                provider,
                plan.withServerTranscoding(provider.capabilities.supportsAudioStreamOffset),
                slot,
                track,
            )
        }
        val opened = if (usesTransport) authenticatedStreams?.request(url) else null
        return ResolvedProviderStream(url, opened ?: request, usesTransport, randomAccess, plan)
    }

    private fun app.naviamp.domain.provider.MediaProvider.liveTranscodeKey(): String =
        "${id.value}|$cacheNamespace"

    /**
     * The original file size for a track whose metadata has none, for example an index, history or
     * queue entry saved before sizes were kept. It is looked up once per session, and only from a
     * provider that predicts original files for this quality.
     */
    private suspend fun lookedUpOriginalFileLength(
        provider: app.naviamp.domain.provider.MediaProvider,
        track: app.naviamp.domain.Track,
        plan: app.naviamp.domain.playback.PlaybackAudioSourcePlan,
    ): Long? {
        val quality = plan.localAudio?.quality ?: plan.target.providerStreamRequest.quality
        if (!provider.sendsOriginalFile(track, quality)) return null
        val key = "${provider.liveTranscodeKey()}|${track.id.value}"
        if (key in lookedUpOriginalSizes.value) return lookedUpOriginalSizes.value[key]
        val size = try {
            provider.track(track.id)?.audioInfo?.sizeBytes?.takeIf { it > 0L }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return null
        }
        lookedUpOriginalSizes.update { it + (key to size) }
        return size
    }

    private suspend fun playbackStreamUrl(
        provider: app.naviamp.domain.provider.MediaProvider,
        request: app.naviamp.domain.StreamRequest,
        slot: NaviampPlaybackStreamRelay.Slot,
        track: app.naviamp.domain.Track,
    ): Pair<String, Boolean> {
        // The next track is normally saved by audio prefetch; saving its prepared original file as
        // well would download it twice, so that is saved only when prefetch is off.
        val saveStream = slot == NaviampPlaybackStreamRelay.Slot.Current ||
            cacheSettings().audioPrefetchDepthFor(networkMetering) == 0
        if (!provider.usesProviderPlaybackTransport(request)) return provider.streamUrl(request) to false
        val relay = authenticatedStreams ?: NaviampPlaybackStreamRelay(scope) { candidate ->
            providerSource.current() === candidate
        }.also { authenticatedStreams = it }
        return relay.url(slot, provider, request,
            capture = { lengthBytes ->
                if (saveStream) saveStream(track, request, lengthBytes, app.naviamp.app.NaviampPlaybackStreamCapture(lengthBytes)) else null
            },
            // Preparing the next track stops prefetch, so a transcode that is not saved by then is
            // saved from its prepared stream.
            spool = { saveStream(track, request, null, app.naviamp.app.NaviampPlaybackStreamSpool()) },
        ) to true
    }

    /**
     * Whether the relay fetches the stream for the player. Only the relay can tell that a live
     * transcode, which has no declared length, was cut off rather than complete.
     */
    private fun app.naviamp.domain.provider.MediaProvider.usesProviderPlaybackTransport(
        request: app.naviamp.domain.StreamRequest,
    ): Boolean = requiresAuthenticatedPlaybackTransport ||
        (supportsPlaybackByteTransport && !request.trackId.isDiscoveryPreview())

    private fun effectivePlaybackSettingsForTrack(index: Int, global: PlaybackSettings = settings()): PlaybackSettings {
        return resolvePlaybackProfile(queue.groupAt(index), global).settings.effectiveForEngine(engine)
    }

    private fun effectivePlaybackSettingsForTransition(global: PlaybackSettings = settings()): PlaybackSettings {
        val nextIndex = queue.nextIndex(repeatMode, repeatTrack = true)
        val group = nextIndex?.let { queue.groupForTransition(toIndex = it) }
        return resolvePlaybackProfile(group, global).settings.effectiveForEngine(engine)
    }

    override fun resolve(global: PlaybackSettings) = NaviampCoreActiveEngineSettings(
        track = effectivePlaybackSettingsForTrack(queue.currentIndex, global),
        transition = effectivePlaybackSettingsForTransition(global),
    )

    private fun applyProfileEngineSettings(
        trackSettings: PlaybackSettings,
        transitionSettings: PlaybackSettings,
    ) {
        (engine as? QueueAwarePlaybackEngine)?.setCrossfadeDuration(transitionSettings.crossfadeDurationSeconds)
        (engine as? ReplayGainPlaybackEngine)?.setReplayGain(
            trackSettings.replayGainMode,
            trackSettings.replayGainPreampDb,
        )
    }
}

private const val CoreGaplessPrepareWindowSeconds = 8.0

private data class PreparedNextSettings(
    val gaplessEnabled: Boolean,
    val crossfadeDurationSeconds: Int,
    val replayGainMode: app.naviamp.domain.playback.ReplayGainMode?,
    val replayGainPreampDb: Float?,
)

private fun PlaybackSettings.preparedNextInputs() = listOf(
    gaplessEnabled,
    crossfadeDurationSeconds,
    replayGainMode,
    replayGainPreampDb,
    albumDefaults,
)

/** Engine values for the active queue position after its playback profile overrides global settings. */
data class NaviampCoreActiveEngineSettings(
    val track: PlaybackSettings,
    val transition: PlaybackSettings,
)

/** Resolves global settings against the playback profile of the queue the engine is playing. */
interface NaviampCoreActivePlaybackProfile {
    fun resolve(global: PlaybackSettings): NaviampCoreActiveEngineSettings

    /**
     * Global transition or ReplayGain settings changed. The owner of next-track preparation decides
     * whether the prepared stream is still valid under the queue's profile, and re-prepares it if not.
     */
    fun globalPreparedNextSettingsChanged(global: PlaybackSettings)
}

/** Shared playback-settings owner and complete engine application policy. */
class NaviampCorePlaybackEngineSettings(
    private val engine: PlaybackEngine,
    initial: PlaybackSettings = PlaybackSettings(),
    private val persist: (PlaybackSettings) -> Unit = {},
) : NaviampCorePlaybackSettingsPort {
    private var current = initial.normalized()

    /**
     * The engine adapter's profile resolution. A global apply can land while the adapter is still
     * resolving a stream, so writing global crossfade or ReplayGain here would replace the active
     * album or playlist override at the moment the engine creates or prepares audio.
     */
    var activeProfile: NaviampCoreActivePlaybackProfile? = null

    init {
        applyToEngine(current.effectiveForEngine(engine))
    }

    fun current(): PlaybackSettings = current

    override fun apply(settings: PlaybackSettings, redownload: Boolean): PlaybackSettings {
        val normalized = settings.normalized()
        val effective = normalized.effectiveForEngine(engine)
        // A prepared next stream keeps the transition and ReplayGain it was created with.
        val preparedNextChanged = current.effectiveForEngine(engine).preparedNextInputs() != effective.preparedNextInputs()
        persist(normalized)
        current = normalized
        if (preparedNextChanged) {
            // Clearing the engine behind the adapter's back left its preparation bookkeeping saying
            // "already prepared", so nothing prepared the next track again (#665).
            activeProfile?.globalPreparedNextSettingsChanged(current)
                ?: (engine as? QueueAwarePlaybackEngine)?.clearPreparedNext()
        }
        applyToEngine(effective)
        return current
    }

    private fun applyToEngine(settings: PlaybackSettings) {
        val active = activeProfile?.resolve(current)
        val transition = active?.transition ?: settings
        val track = active?.track ?: settings
        engine.setVolume(settings.volumePercent)
        (engine as? QueueAwarePlaybackEngine)?.setCrossfadeDuration(transition.crossfadeDurationSeconds)
        (engine as? EqualizerPlaybackEngine)?.setEqualizer(settings.equalizer)
        (engine as? ReplayGainPlaybackEngine)?.setReplayGain(
            track.replayGainMode,
            track.replayGainPreampDb,
        )
        (engine as? SampleRateConverterPlaybackEngine)?.setSampleRateConverter(settings.sampleRateConverter)
        (engine as? SampleRateMatchingPlaybackEngine)?.setSampleRateMatching(settings.sampleRateMatching)
        (engine as? StereoDownmixPlaybackEngine)?.setStereoDownmixEnabled(settings.stereoDownmixEnabled)
        (engine as? OutputReconnectResumePlaybackEngine)?.setResumeOnOutputReconnect(settings.resumeOnOutputReconnect)
        (engine as? AudioOutputDevicePlaybackEngine)?.let { output ->
            val deviceId = settings.outputDevice.deviceId
                .takeIf { settings.outputDevice.mode == AudioOutputDeviceMode.Pinned }
            output.setAudioOutputDevice(deviceId)
        }
    }
}

/** Thread-safe enough for callback publication: immutable snapshots are replaced atomically. */
class NaviampCoreMutableNowPlayingSidecars : NaviampCoreNowPlayingSidecarPort {
    private var state = NaviampCoreNowPlayingSidecars()

    override fun snapshot(): NaviampCoreNowPlayingSidecars = state

    override suspend fun loadForTrack(track: app.naviamp.domain.Track) {
        state = NaviampCoreNowPlayingSidecars(trackId = track.id)
    }

    override suspend fun loadLyrics(track: app.naviamp.domain.Track) = Unit

    override suspend fun changeLyricsOffset(track: app.naviamp.domain.Track, offsetMillis: Int) = Unit

    override fun updateStreamMetadata(metadata: PlaybackStreamMetadata) {
        state = state.copy(streamMetadata = metadata)
    }

    override fun updateVisualizerFrame(frame: app.naviamp.domain.playback.PlaybackVisualizerFrame?) {
        state = state.copy(visualizerFrame = frame)
    }

    fun updateWaveform(waveform: app.naviamp.domain.waveform.AudioWaveform?) {
        state = state.copy(waveform = waveform)
    }

    fun updateTrackSidecars(
        album: app.naviamp.domain.Album?,
        waveform: app.naviamp.domain.waveform.AudioWaveform?,
        audioTags: List<app.naviamp.domain.audio.AudioTag>?,
        fileAudioInfo: app.naviamp.domain.AudioInfo? = null,
        relatedTracks: List<app.naviamp.domain.Track>,
        relatedTracksSource: RelatedTracksSource,
        relatedTracksStatus: NaviampCoreRelatedTracksStatus,
        relatedSimilarityByTrackId: Map<TrackId, Double>,
    ) {
        state = state.copy(
            album = album,
            waveform = waveform,
            audioTags = audioTags,
            fileAudioInfo = fileAudioInfo,
            relatedTracks = relatedTracks,
            relatedTracksSource = relatedTracksSource,
            relatedTracksStatus = relatedTracksStatus,
            relatedSimilarityByTrackId = relatedSimilarityByTrackId,
        )
    }

    fun updateLyrics(
        lyrics: app.naviamp.domain.Lyrics?,
        availableTiming: LyricsTiming?,
        status: app.naviamp.ui.NaviampLabel?,
    ) {
        state = state.copy(
            lyrics = lyrics,
            lyricsAvailableTiming = availableTiming,
            lyricsStatus = status,
        )
    }

    fun updateInternetRadioArtwork(
        station: InternetRadioStation,
        key: String,
        artworkUrl: String?,
    ) {
        state = state.copy(
            internetRadioStations = (state.internetRadioStations + station).distinctBy { it.id },
            currentInternetRadioStationId = station.id,
            radioTrackArtworkByKey = state.radioTrackArtworkByKey + (key to artworkUrl),
        )
    }
}

/** Core-owned provider sidecar loading; hosts supply repositories and native analyzers only. */
class NaviampCoreProviderNowPlayingSidecars(
    private val providerSource: NaviampCoreMediaProviderSource,
    private val sourceId: () -> String? = { null },
    private val waveformService: AudioWaveformService,
    private val playbackSettings: () -> PlaybackSettings,
    private val audioCachingEnabled: () -> Boolean,
    private val isMobileData: () -> Boolean = { false },
    private val audioMetadataSidecarService: AudioMetadataSidecarService? = null,
    private val lyricsSidecarService: LyricsSidecarService? = null,
    private val lyricsOffsetController: LyricsOffsetController? = null,
    private val delegate: NaviampCoreMutableNowPlayingSidecars = NaviampCoreMutableNowPlayingSidecars(),
    /** Offline, album details and similar tracks are not asked of the server. */
    private val offline: () -> Boolean = { false },
) : NaviampCoreNowPlayingSidecarPort by delegate {
    private var loadGeneration = 0L

    override suspend fun loadForTrack(track: app.naviamp.domain.Track) {
        val generation = ++loadGeneration
        val previousAlbum = delegate.snapshot().album?.takeIf { it.id == track.albumId }
        delegate.loadForTrack(track)
        if (track.id.isDiscoveryPreview()) return
        val provider = providerSource.current() ?: return
        val activeSourceId = sourceId() ?: provider.cacheNamespace
        val settings = playbackSettings()
        val quality = provider.capabilities.effectiveStreamingQuality(
            settings.streamQualityForNetwork(isMobileData()),
        )
        val loaded = coroutineScope {
            val album = async {
                previousAlbum ?: track.albumId?.takeUnless { offline() }?.let { albumId ->
                    runCatching { provider.album(albumId).album }.getOrNull()
                }
            }
            val waveform = async {
                runCatching {
                    waveformService.loadOrCreateWaveform(
                        sourceId = activeSourceId,
                        provider = provider,
                        track = track,
                        quality = quality,
                        audioCachingEnabled = audioCachingEnabled(),
                    )
                }.getOrNull()
            }
            val related = async {
                if (offline()) LoadedRelatedTracks()
                else loadCoreRelatedTracks(provider, track, settings.effectiveSonicSimilarityEnabled())
            }
            val waveformResult = waveform.await()
            val metadata = audioMetadataSidecarService?.metadataForTrack(
                sourceId = activeSourceId,
                provider = provider,
                track = track,
                quality = quality,
                audioCachingEnabled = audioCachingEnabled(),
                localAudio = waveformResult?.localAudio,
            )
            LoadedTrackSidecars(album.await(), waveformResult?.waveform, metadata?.tags,
                related.await(), metadata?.audioInfo)
        }
        if (generation == loadGeneration) {
            delegate.updateTrackSidecars(
                album = loaded.album,
                waveform = loaded.waveform,
                audioTags = loaded.audioTags,
                fileAudioInfo = loaded.fileAudioInfo,
                relatedTracks = loaded.related.tracks,
                relatedTracksSource = loaded.related.source,
                relatedTracksStatus = loaded.related.status,
                relatedSimilarityByTrackId = loaded.related.similarityByTrackId,
            )
        }
    }

    override suspend fun loadLyrics(track: app.naviamp.domain.Track) {
        val generation = loadGeneration
        if (delegate.snapshot().trackId != track.id) return
        delegate.updateLyrics(null, null, null)
        if (track.id.isDiscoveryPreview()) return
        val provider = providerSource.current()
        val service = lyricsSidecarService
        if (provider == null || service == null) {
            if (generation == loadGeneration) delegate.updateLyrics(null, null, NaviampLyricsStatus.Unavailable)
            return
        }
        val settings = playbackSettings()
        val activeSourceId = sourceId() ?: provider.cacheNamespace
        val quality = provider.capabilities.effectiveStreamingQuality(
            settings.streamQualityForNetwork(isMobileData()),
        )
        runCatching {
            coroutineScope {
                val loadingStatus = launch {
                    delay(CoreLyricsLoadingStatusDelayMillis)
                    if (generation == loadGeneration) {
                        delegate.updateLyrics(
                            lyrics = null,
                            availableTiming = null,
                            status = NaviampLyricsStatus.Loading(settings.lrclibLyricsEnabled),
                        )
                    }
                }
                try {
                    service.loadLyrics(
                        sourceId = activeSourceId,
                        provider = provider,
                        track = track,
                        quality = quality,
                        audioCachingEnabled = audioCachingEnabled(),
                        onlineLyricsEnabled = settings.lrclibLyricsEnabled,
                        timingPreference = settings.effectiveLyricsTimingPreference(),
                        displayTimingPreference = settings.effectiveLyricsDisplayTimingPreference(),
                        searchOrder = settings.lyricsSearchOrder,
                    )
                } finally {
                    loadingStatus.cancel()
                }
            }
        }.onSuccess { loaded ->
            if (generation == loadGeneration) {
                val lyrics = lyricsOffsetController?.withSavedOffset(
                    sourceId = activeSourceId,
                    track = track,
                    lyrics = loaded.lyrics,
                ) ?: loaded.lyrics
                delegate.updateLyrics(
                    lyrics = lyrics,
                    availableTiming = loaded.availableTiming,
                    status = if (lyrics == null) NaviampLyricsStatus.Unavailable else null,
                )
            }
        }.onFailure { error ->
            if (generation == loadGeneration) {
                delegate.updateLyrics(null, null, NaviampLyricsStatus.Failed(error.message))
            }
        }
    }

    override suspend fun changeLyricsOffset(track: app.naviamp.domain.Track, offsetMillis: Int) {
        val provider = providerSource.current() ?: return
        val activeSourceId = sourceId() ?: provider.cacheNamespace
        val updated = lyricsOffsetController?.saveOffset(
            sourceId = activeSourceId,
            track = track,
            lyrics = delegate.snapshot().lyrics,
            offsetMillis = offsetMillis,
        ) ?: delegate.snapshot().lyrics?.copy(offsetMillis = offsetMillis)
        delegate.updateLyrics(
            updated,
            delegate.snapshot().lyricsAvailableTiming,
            delegate.snapshot().lyricsStatus,
        )
    }

    override suspend fun loadInternetRadioArtwork(
        station: InternetRadioStation,
        metadata: PlaybackStreamMetadata,
    ) {
        if (!radioArtworkNeedsTrackLookup(station, metadata.title, metadata.properties)) return
        val key = radioTrackArtworkKey(station, metadata.title) ?: return
        if (delegate.snapshot().radioTrackArtworkByKey.containsKey(key)) return
        val provider = providerSource.current() ?: return
        val query = radioTrackArtworkQuery(metadata.title) ?: return
        val artworkUrl = runCatching {
            // The Subsonic default page size: the announced song is not always the first hit, and some
            // servers only add songs from outside the library to a full-size search.
            radioTrackArtworkMatch(provider.search(query, limit = 20).tracks, metadata.title)
                ?.coverArtId
                ?.let(provider::coverArtUrl)
        }.getOrNull()
        delegate.updateInternetRadioArtwork(station, key, artworkUrl)
    }
}

private const val CoreLyricsLoadingStatusDelayMillis = 150L

private data class LoadedTrackSidecars(
    val album: app.naviamp.domain.Album?,
    val waveform: app.naviamp.domain.waveform.AudioWaveform?,
    val audioTags: List<app.naviamp.domain.audio.AudioTag>?,
    val related: LoadedRelatedTracks,
    val fileAudioInfo: app.naviamp.domain.AudioInfo? = null,
)

internal data class LoadedRelatedTracks(
    val tracks: List<app.naviamp.domain.Track> = emptyList(),
    val source: RelatedTracksSource = RelatedTracksSource.None,
    val status: NaviampCoreRelatedTracksStatus = NaviampCoreRelatedTracksStatus.NotRequested,
    val similarityByTrackId: Map<TrackId, Double> = emptyMap(),
)

internal suspend fun loadCoreRelatedTracks(
    provider: app.naviamp.domain.provider.MediaProvider,
    track: app.naviamp.domain.Track,
    sonicSimilarityEnabled: Boolean,
): LoadedRelatedTracks {
    if (!sonicSimilarityEnabled) {
        return LoadedRelatedTracks(status = NaviampCoreRelatedTracksStatus.Disabled)
    }
    if (!provider.capabilities.supportsSonicSimilarity) {
        return LoadedRelatedTracks(status = NaviampCoreRelatedTracksStatus.Unsupported)
    }
    val matches = try {
        provider.sonicSimilarTrackMatches(track.id, count = CoreRelatedTrackLimit)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        return LoadedRelatedTracks(status = NaviampCoreRelatedTracksStatus.Failed)
    }
        .filterNot { it.track.id == track.id }
        .distinctBy { it.track.id }
    if (matches.isEmpty()) {
        return LoadedRelatedTracks(status = NaviampCoreRelatedTracksStatus.Empty)
    }
    return LoadedRelatedTracks(
        tracks = matches.map { it.track },
        source = RelatedTracksSource.SonicSimilarity,
        status = NaviampCoreRelatedTracksStatus.Loaded,
        similarityByTrackId = matches.mapNotNull { match ->
            match.similarity?.let { match.track.id to it }
        }.toMap(),
    )
}

private const val CoreRelatedTrackLimit = 50
