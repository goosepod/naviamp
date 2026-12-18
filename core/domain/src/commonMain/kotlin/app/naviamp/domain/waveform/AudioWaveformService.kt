package app.naviamp.domain.waveform

import app.naviamp.domain.StreamQuality
import app.naviamp.domain.Track
import app.naviamp.domain.cache.AudioWaveformStorageRepository
import app.naviamp.domain.network.NetworkMetering
import app.naviamp.domain.network.NetworkMeteringSource
import app.naviamp.domain.playback.PlaybackAudioAssetRepository
import app.naviamp.domain.playback.PlaybackLocalAudio
import app.naviamp.domain.playback.PlaybackSource
import app.naviamp.domain.playback.playbackStreamUrl
import app.naviamp.domain.playback.resolvePlaybackAudioSource
import app.naviamp.domain.playback.waveformStatus
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.settings.DefaultWaveformBucketCount
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

data class AudioWaveformServiceResult(
    val waveform: AudioWaveform?,
    val localAudio: PlaybackLocalAudio?,
    val cachedWaveformAvailable: Boolean,
    val generatedWaveformAvailable: Boolean,
    val audioAvailable: Boolean,
    val playbackSource: PlaybackSource,
) {
    val available: Boolean
        get() = waveform != null

    fun status(audioCachingEnabled: Boolean): String =
        waveformStatus(
            cachedWaveformAvailable = cachedWaveformAvailable,
            generatedWaveformAvailable = generatedWaveformAvailable,
            audioAvailable = audioAvailable,
            audioCachingEnabled = audioCachingEnabled,
        )
}

class AudioWaveformService(
    private val waveformRepository: AudioWaveformStorageRepository,
    private val audioAssets: PlaybackAudioAssetRepository,
    private val analyzer: AudioWaveformAnalyzer,
    private val waveformsEnabled: () -> Boolean = { true },
    private val waveformBucketCount: () -> Int = { DefaultWaveformBucketCount },
    private val cacheAudioBeforeAnalysis: () -> Boolean = { true },
    private val prepareAnalysis: suspend () -> Unit = {},
    private val workContext: CoroutineContext = EmptyCoroutineContext,
    private val cacheAudioForWaveform: suspend (
        sourceId: String,
        provider: MediaProvider,
        track: Track,
        quality: StreamQuality,
    ) -> PlaybackLocalAudio? = { _, _, _, _ -> null },
    /**
     * Asked before audio that is not already on the device is fetched for analysis, whether as a
     * cache download or a streamed read. Either is a second transfer of a track that may be
     * playing, so the policy may suspend until it no longer competes with playback, or return
     * false to skip the waveform (#829).
     */
    private val remoteAudioAllowed: suspend (Track) -> Boolean = { true },
    /**
     * Whether the track's own playback stream was saved as its cached copy. It suspends while that
     * stream is still arriving, so the waveform is drawn from the bytes playback downloads instead
     * of a second transfer (#830). False when the stream is not being saved.
     */
    private val streamedAudioCached: suspend (Track) -> Boolean = { false },
) {
    private val inFlightMutex = Mutex()
    private val inFlightWaveforms = mutableMapOf<String, CompletableDeferred<AudioWaveformServiceResult>>()

    suspend fun loadOrCreateWaveform(
        sourceId: String?,
        provider: MediaProvider,
        track: Track,
        quality: StreamQuality,
        audioCachingEnabled: Boolean,
    ): AudioWaveformServiceResult = withContext(workContext) {
        val bucketCount = waveformBucketCount().coerceAtLeast(1)
        if (!waveformsEnabled()) {
            return@withContext AudioWaveformServiceResult(
                waveform = null,
                localAudio = null,
                cachedWaveformAvailable = false,
                generatedWaveformAvailable = false,
                audioAvailable = true,
                playbackSource = PlaybackSource.CachedFile,
            )
        }

        if (sourceId != null) {
            waveformRepository.cachedAudioWaveform(sourceId, track.id, quality, bucketCount)?.let { waveform ->
                return@withContext AudioWaveformServiceResult(
                    waveform = waveform,
                    localAudio = null,
                    cachedWaveformAvailable = true,
                    generatedWaveformAvailable = false,
                    audioAvailable = true,
                    playbackSource = PlaybackSource.CachedFile,
                )
            }
        }

        val inFlightKey = waveformInFlightKey(sourceId, track, quality, bucketCount)
        while (true) {
            var ownsAnalysis = false
            val inFlightResult = inFlightMutex.withLock {
                inFlightWaveforms[inFlightKey] ?: CompletableDeferred<AudioWaveformServiceResult>()
                    .also { deferred ->
                        inFlightWaveforms[inFlightKey] = deferred
                        ownsAnalysis = true
                    }
            }
            if (!ownsAnalysis) {
                try {
                    return@withContext inFlightResult.await()
                } catch (error: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    inFlightMutex.withLock {
                        if (inFlightWaveforms[inFlightKey] === inFlightResult && inFlightResult.isCancelled) {
                            inFlightWaveforms.remove(inFlightKey)
                        }
                    }
                    continue
                }
            }

            try {
                val result = loadOrCreateWaveformAfterCacheLookup(
                    sourceId = sourceId,
                    provider = provider,
                    track = track,
                    quality = quality,
                    audioCachingEnabled = audioCachingEnabled,
                    bucketCount = bucketCount,
                )
                inFlightResult.complete(result)
                return@withContext result
            } catch (error: Throwable) {
                inFlightResult.completeExceptionally(error)
                throw error
            } finally {
                inFlightMutex.withLock {
                    if (inFlightWaveforms[inFlightKey] === inFlightResult) {
                        inFlightWaveforms.remove(inFlightKey)
                    }
                }
            }
        }
        error("Waveform analysis retry loop exited unexpectedly")
    }

    private suspend fun loadOrCreateWaveformAfterCacheLookup(
        sourceId: String?,
        provider: MediaProvider,
        track: Track,
        quality: StreamQuality,
        audioCachingEnabled: Boolean,
        bucketCount: Int,
    ): AudioWaveformServiceResult {
        suspend fun resolve() = resolvePlaybackAudioSource(
            sourceId = sourceId,
            track = track,
            quality = quality,
            audioCachingEnabled = audioCachingEnabled,
            audioAssets = audioAssets,
        )
        val uncached = resolve()
        // The playing stream may be saving this track right now: wait for that copy and use it.
        val plan = if (uncached.localAudio == null && sourceId != null && audioCachingEnabled && streamedAudioCached(track)) {
            resolve()
        } else {
            uncached
        }
        val cachedOrDownloadedAudio = plan.localAudio
        if (cachedOrDownloadedAudio == null && !remoteAudioAllowed(track)) {
            return AudioWaveformServiceResult(
                waveform = null,
                localAudio = null,
                cachedWaveformAvailable = false,
                generatedWaveformAvailable = false,
                audioAvailable = false,
                playbackSource = plan.source,
            )
        }
        val generatedAudio = if (
            cachedOrDownloadedAudio == null &&
            sourceId != null &&
            audioCachingEnabled &&
            cacheAudioBeforeAnalysis()
        ) {
            try {
                cacheAudioForWaveform(sourceId, provider, track, quality)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                // A cache write is an optimization. A transient provider or storage failure must
                // not prevent waveform analysis from falling back to the provider stream.
                null
            }
        } else {
            null
        }
        val localAudio = cachedOrDownloadedAudio ?: generatedAudio
        val playbackSource = when {
            cachedOrDownloadedAudio != null -> plan.source
            generatedAudio != null -> PlaybackSource.CachedFile
            else -> plan.source
        }

        if (sourceId != null && localAudio != null) {
            waveformRepository.cachedAudioWaveform(sourceId, track.id, quality, bucketCount)?.let { waveform ->
                return AudioWaveformServiceResult(
                    waveform = waveform,
                    localAudio = localAudio,
                    cachedWaveformAvailable = true,
                    generatedWaveformAvailable = false,
                    audioAvailable = true,
                    playbackSource = playbackSource,
                )
            }
        }

        prepareAnalysis()
        val streamUrl = plan.copy(localAudio = localAudio).playbackStreamUrl(
            providerStreamUrl = { target -> provider.streamUrl(target.providerStreamRequest) },
        )
        val waveform = analyzer.analyze(
            AudioWaveformAnalysisSource(
                cacheKey = track.id.value,
                streamUrl = streamUrl,
                bucketCount = bucketCount,
                expectedDurationSeconds = track.durationSeconds?.toDouble(),
            ),
        )
        val storedWaveform = if (waveform != null && sourceId != null) {
            waveformRepository.storeAudioWaveform(
                sourceId = sourceId,
                trackId = track.id,
                quality = quality,
                audioFilePath = localAudio?.path,
                waveform = waveform,
            )
        } else {
            waveform
        }

        return AudioWaveformServiceResult(
            waveform = storedWaveform,
            localAudio = localAudio,
            cachedWaveformAvailable = false,
            generatedWaveformAvailable = storedWaveform != null,
            audioAvailable = localAudio != null,
            playbackSource = playbackSource,
        )
    }
}

private fun waveformInFlightKey(
    sourceId: String?,
    track: Track,
    quality: StreamQuality,
    bucketCount: Int,
): String =
    "${sourceId.orEmpty()}:${track.id.value}:${quality.waveformCacheKey()}:$bucketCount"

/**
 * Whether uncached audio may be fetched to draw a waveform. Fetching it is a second full transfer
 * of the track, so it never happens on a metered or unclassified network, and otherwise waits
 * until the track's own stream has started (#829). A host that cannot observe metering is treated
 * as unmetered, as for audio prefetch.
 */
suspend fun waveformRemoteAudioAllowed(
    metering: NetworkMeteringSource?,
    awaitStreamStarted: suspend () -> Unit,
): Boolean {
    fun unmetered() = (metering?.current() ?: NetworkMetering.Unmetered) == NetworkMetering.Unmetered
    if (!unmetered()) return false
    awaitStreamStarted()
    // The network can change while the stream starts, for example from Wi-Fi to mobile data.
    return unmetered()
}
