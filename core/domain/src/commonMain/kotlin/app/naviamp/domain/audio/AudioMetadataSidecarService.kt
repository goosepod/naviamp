package app.naviamp.domain.audio

import app.naviamp.domain.AudioInfo
import app.naviamp.domain.StreamRequest
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.isDiscoveryPreview
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import app.naviamp.domain.StreamQuality
import app.naviamp.domain.Track
import app.naviamp.domain.playback.PlaybackAudioAssetRepository
import app.naviamp.domain.playback.PlaybackLocalAudio
import app.naviamp.domain.playback.PlaybackReplayGain
import app.naviamp.domain.playback.ReplayGainMode
import app.naviamp.domain.playback.ReplayGainSource
import app.naviamp.domain.playback.resolvePlaybackAudioSource
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

fun interface AudioTagReader {
    suspend fun read(localAudio: PlaybackLocalAudio): List<AudioTag>
}

class AudioMetadataSidecarService(
    private val playbackAudioAssets: PlaybackAudioAssetRepository,
    private val audioTagReader: AudioTagReader,
) {
    private val tagCacheMutex = Mutex()
    private var cachedAudioPath: String? = null
    private var cachedTags: List<AudioTag> = emptyList()

    suspend fun audioTags(localAudio: PlaybackLocalAudio?): List<AudioTag> =
        localAudio?.let { audio ->
            tagCacheMutex.withLock {
                if (cachedAudioPath == audio.path) return@withLock cachedTags
                audioTagReader.read(audio).also { tags ->
                    cachedAudioPath = audio.path
                    cachedTags = tags
                }
            }
        }.orEmpty()

    suspend fun audioTagsForTrack(
        sourceId: String?,
        track: Track,
        quality: StreamQuality,
        audioCachingEnabled: Boolean,
    ): List<AudioTag> {
        val activeSourceId = sourceId ?: return emptyList()
        val localAudio = resolvePlaybackAudioSource(
            sourceId = activeSourceId,
            track = track,
            quality = quality,
            audioCachingEnabled = audioCachingEnabled,
            audioAssets = playbackAudioAssets,
        ).localAudio ?: return emptyList()
        return audioTags(localAudio)
    }

    /** Reads only the original file's tag ranges when no local tags or file properties are available.
     * This does not enable caching, download a complete track, or inspect discovery samples.
     */
    suspend fun metadataForTrack(
        sourceId: String,
        provider: MediaProvider,
        track: Track,
        quality: StreamQuality,
        audioCachingEnabled: Boolean,
        localAudio: PlaybackLocalAudio? = null,
    ): AudioFileMetadata {
        if (track.id.isDiscoveryPreview()) return AudioFileMetadata()
        val localTags = try {
            localAudio?.let { audioTags(it) } ?: audioTagsForTrack(
                sourceId, track, quality, audioCachingEnabled,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
        if (localTags.isNotEmpty() && track.audioInfo?.samplingRateHz != null && track.audioInfo.bitDepth != null) {
            return AudioFileMetadata(localTags)
        }
        if (!provider.supportsPlaybackByteTransport) return AudioFileMetadata(localTags)
        val key = Triple(sourceId, provider.cacheNamespace, track.id)
        val remote = probeMutex.withLock {
            if (cachedProbeKey == key) return@withLock cachedProbe
            val result = withTimeoutOrNull(10_000) { probeAudioFileMetadata(provider, track) }
            if (result?.cacheable == true) {
                cachedProbeKey = key
                cachedProbe = result.metadata
            }
            result?.metadata
        }
        return AudioFileMetadata(localTags.ifEmpty { remote?.tags.orEmpty() }, remote?.audioInfo)
    }

    private val probeMutex = Mutex()
    private var cachedProbeKey: Triple<String, String, app.naviamp.domain.TrackId>? = null
    private var cachedProbe: AudioFileMetadata? = null

    fun embeddedLyrics(tags: List<AudioTag>) =
        lyricsFromAudioTags(tags)

    fun replayGain(tags: List<AudioTag>) =
        replayGainFromAudioTags(tags)

    suspend fun replayGainForTrack(
        sourceId: String?,
        track: Track,
        quality: StreamQuality,
        audioCachingEnabled: Boolean,
        replayGainMode: ReplayGainMode,
    ): PlaybackReplayGain? {
        if (replayGainMode == ReplayGainMode.Off) return null
        track.replayGain?.takeIf { it.hasAnyValue() }?.let { replayGain ->
            return PlaybackReplayGain(replayGain, ReplayGainSource.Provider)
        }

        val activeSourceId = sourceId ?: return null
        val localAudio = resolvePlaybackAudioSource(
            sourceId = activeSourceId,
            track = track,
            quality = quality,
            audioCachingEnabled = audioCachingEnabled,
            audioAssets = playbackAudioAssets,
        ).localAudio ?: return null

        val replayGain = replayGain(audioTags(localAudio)) ?: return null
        return PlaybackReplayGain(replayGain, ReplayGainSource.LocalTags)
    }
}

private fun app.naviamp.domain.ReplayGain.hasAnyValue(): Boolean =
    trackGainDb != null || albumGainDb != null || trackPeak != null || albumPeak != null

/** Original file properties, distinct from the decoder's possibly transcoded stream format. */
data class AudioFileMetadata(
    val tags: List<AudioTag> = emptyList(),
    val audioInfo: AudioInfo? = null,
)

