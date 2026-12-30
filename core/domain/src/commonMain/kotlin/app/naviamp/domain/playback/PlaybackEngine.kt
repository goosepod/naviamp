package app.naviamp.domain.playback

import app.naviamp.domain.ReplayGain
import app.naviamp.domain.settings.SampleRateMatching
import kotlinx.coroutines.CoroutineScope

interface PlaybackEngine {
    val name: String
    val supportsPause: Boolean
    val supportsSeek: Boolean
    val supportsGapless: Boolean
    val supportsCrossfade: Boolean
    val supportsReplayGain: Boolean
    val supportsSoftwareVolume: Boolean
    val prefersOriginalStream: Boolean

    fun play(
        scope: CoroutineScope,
        request: PlaybackRequest,
        onStateChanged: (PlaybackState) -> Unit,
        onProgressChanged: (PlaybackProgress) -> Unit,
        onMetadataChanged: (PlaybackStreamMetadata) -> Unit = {},
    )

    fun pause()

    fun resume()

    fun seek(positionSeconds: Double)

    fun setVolume(percent: Int)

    fun stop()
}

/**
 * A gain applied after the user's volume and ReplayGain, so a timed fade never rewrites the saved
 * volume and carries across track changes, crossfades and seeks.
 */
interface OutputFadePlaybackEngine : PlaybackEngine {
    fun setOutputFadeFactor(factor: Float)
}

/** Native engines whose buffered timeline requires rebuilding the current stream for exact seeks. */
interface RestartOnSeekPlaybackEngine : PlaybackEngine

/** Optional one-way host shutdown contract for engines that own native resources. */
interface ReleasablePlaybackEngine : PlaybackEngine {
    fun release()
}

/** An independent short-audio channel. It never replaces or observes the main playback stream. */
interface PreviewPlaybackEngine {
    fun playPreview(scope: CoroutineScope, request: PlaybackRequest, verifyNetworkCertificates: Boolean,
        volumePercent: Int, onStateChanged: (PlaybackState) -> Unit)
    fun pausePreview()
    fun resumePreview()
    fun stopPreview()
}

interface QueueAwarePlaybackEngine : PlaybackEngine {
    fun setCrossfadeDuration(seconds: Int)

    fun prepareNext(request: PlaybackRequest)

    fun clearPreparedNext()
}

interface VisualizerPlaybackEngine : PlaybackEngine {
    val supportsVisualizer: Boolean

    fun visualizerFrame(): PlaybackVisualizerFrame?
}

interface EqualizerPlaybackEngine : PlaybackEngine {
    val supportsEqualizer: Boolean

    fun setEqualizer(settings: EqualizerSettings)
}

interface ReplayGainPlaybackEngine : PlaybackEngine {
    fun setReplayGain(mode: ReplayGainMode, preampDb: Float)
}

interface SampleRateConverterPlaybackEngine : PlaybackEngine {
    fun setSampleRateConverter(converter: app.naviamp.domain.settings.SampleRateConverter)
}

interface SampleRateMatchingPlaybackEngine : PlaybackEngine {
    fun setSampleRateMatching(mode: app.naviamp.domain.settings.SampleRateMatching)
}

interface StereoDownmixPlaybackEngine : PlaybackEngine {
    val supportsStereoDownmix: Boolean get() = true

    fun setStereoDownmixEnabled(enabled: Boolean)
}

/**
 * An engine whose host reports audio outputs going away and coming back, so playback that an
 * output loss paused can resume when an output returns. The rules are shared; see
 * [PlaybackFocusController].
 */
interface OutputReconnectResumePlaybackEngine : PlaybackEngine {
    fun setResumeOnOutputReconnect(enabled: Boolean)

    /**
     * Who resumes playback for a reconnected output, as if Play were pressed. The player passes
     * its own resume so a pause the receiver sent just before it disconnected is cleared there too.
     * Without a handler the engine resumes its own stream.
     */
    fun setOutputReconnectResumeHandler(handler: (() -> Unit)?) {}
}

/** Optional native-network effect controlled by Core for the stream about to be opened. */
interface NetworkCertificateVerificationPlaybackEngine : PlaybackEngine {
    fun setNetworkCertificateVerification(enabled: Boolean)
}

/** Reports when an engine switches from a provider request to its saved-file fallback. */
interface DownloadFallbackAwarePlaybackEngine : PlaybackEngine {
    fun setDownloadFallbackListener(listener: (() -> Unit)?)
}

/**
 * Complete platform-neutral feature contract for every Naviamp BASS engine.
 *
 * Native hosts supply library loading, audio-session/lifecycle integration, and the
 * [app.naviamp.domain.bass.BassAudioBackend]. BASS transport, queue preparation, visualizer,
 * equalizer, ReplayGain, and sample-rate behavior must remain feature-identical through this
 * contract and are being consolidated into one shared implementation.
 */
interface BassPlaybackEngine :
    QueueAwarePlaybackEngine,
    VisualizerPlaybackEngine,
    EqualizerPlaybackEngine,
    ReplayGainPlaybackEngine,
    SampleRateConverterPlaybackEngine,
    SampleRateMatchingPlaybackEngine,
    StereoDownmixPlaybackEngine,
    NetworkCertificateVerificationPlaybackEngine,
    ReleasablePlaybackEngine

/** The current stream's decoder byte cursor against the seconds of audio it has decoded. */
data class PlaybackStreamByteSample(val fileBytePosition: Long, val decodedSeconds: Double)

/** An engine that can report [PlaybackStreamByteSample]s, so shared code can measure the bit rate. */
interface StreamByteSamplingPlaybackEngine : PlaybackEngine {
    fun currentStreamByteSample(): PlaybackStreamByteSample?
}

/** Optional engine diagnostics consumed by shared or host-native diagnostic presentation. */
interface PlaybackEngineDiagnostics {
    fun statsRows(): List<Pair<String, String>>
}

fun targetOutputSampleRate(
    mode: SampleRateMatching,
    requestedSampleRateHz: Int?,
    startingFromIdle: Boolean,
): Int? {
    val requested = requestedSampleRateHz
        ?.takeIf { it in 8_000..768_000 }
        ?: return null
    return when (mode) {
        SampleRateMatching.Disabled -> null
        SampleRateMatching.Smart -> requested.takeIf { startingFromIdle }
        SampleRateMatching.Strict -> requested
    }
}

interface AudioOutputDevicePlaybackEngine : PlaybackEngine {
    val supportsAudioOutputDeviceSelection: Boolean

    fun outputDevices(): List<AudioOutputDevice>

    fun setAudioOutputDevice(deviceId: String?): Result<Unit>
}

@kotlinx.serialization.Serializable
data class AudioOutputDevice(
    val id: String,
    val name: String,
    val isDefault: Boolean = false,
    val isEnabled: Boolean = true,
    val isInitialized: Boolean = false,
) {
    fun normalized(): AudioOutputDevice? {
        val normalizedId = id.trim()
        val normalizedName = name.trim()
        if (normalizedId.isBlank() || normalizedName.isBlank()) return null
        return copy(
            id = normalizedId,
            name = normalizedName,
        )
    }
}

@kotlinx.serialization.Serializable
data class EqualizerSettings(
    val enabled: Boolean = false,
    val preset: EqualizerPreset = EqualizerPreset.Flat,
    val bandsDb: List<Float> = FlatEqualizerBandsDb,
    val profileId: String? = null,
    val savedProfiles: List<EqualizerProfile> = emptyList(),
) {
    fun normalized(): EqualizerSettings {
        val normalizedBands = EqualizerBandFrequencies.mapIndexed { index, _ ->
            (bandsDb.getOrNull(index) ?: 0f).coerceIn(MinEqualizerGainDb, MaxEqualizerGainDb)
        }
        val normalizedProfiles = savedProfiles
            .mapNotNull { it.normalized().takeIf { profile -> profile.name.isNotBlank() } }
            .distinctBy { it.id }
            .take(MaxEqualizerSavedProfiles)
        val activeProfileId = profileId?.takeIf { id -> normalizedProfiles.any { it.id == id } }
        return copy(
            enabled = enabled && normalizedBands.any { it != 0f },
            bandsDb = normalizedBands,
            profileId = activeProfileId,
            savedProfiles = normalizedProfiles,
        )
    }

    fun withPreset(preset: EqualizerPreset): EqualizerSettings =
        copy(
            enabled = preset != EqualizerPreset.Flat,
            preset = preset,
            bandsDb = equalizerPresetBandsDb(preset),
            profileId = null,
        ).normalized()

    fun withBandGain(index: Int, gainDb: Float): EqualizerSettings =
        copy(
            enabled = true,
            preset = EqualizerPreset.Custom,
            profileId = null,
            bandsDb = EqualizerBandFrequencies.mapIndexed { bandIndex, _ ->
                if (bandIndex == index) gainDb else bandsDb.getOrNull(bandIndex) ?: 0f
            },
        ).normalized()

    fun withProfile(profile: EqualizerProfile): EqualizerSettings =
        copy(
            enabled = true,
            preset = EqualizerPreset.Custom,
            bandsDb = profile.normalized().bandsDb,
            profileId = profile.id,
        ).normalized()

    fun savedAsProfile(name: String): EqualizerSettings {
        val profile = EqualizerProfile(
            id = equalizerProfileId(name),
            name = name.trim(),
            bandsDb = bandsDb,
        ).normalized()
        if (profile.name.isBlank()) return normalized()
        return copy(
            enabled = true,
            preset = EqualizerPreset.Custom,
            profileId = profile.id,
            savedProfiles = (savedProfiles.filterNot { it.id == profile.id || it.id == profileId } + profile),
        ).normalized()
    }
}

@kotlinx.serialization.Serializable
data class EqualizerProfile(
    val id: String,
    val name: String,
    val bandsDb: List<Float>,
) {
    fun normalized(): EqualizerProfile =
        copy(
            id = id.ifBlank { equalizerProfileId(name) },
            name = name.trim(),
            bandsDb = EqualizerBandFrequencies.mapIndexed { index, _ ->
                (bandsDb.getOrNull(index) ?: 0f).coerceIn(MinEqualizerGainDb, MaxEqualizerGainDb)
            },
        )
}

@kotlinx.serialization.Serializable
enum class EqualizerPreset(
    val displayName: String,
) {
    Flat("Flat"),
    BassBoost("Bass Boost"),
    TrebleBoost("Treble Boost"),
    Rock("Rock"),
    Pop("Pop"),
    Jazz("Jazz"),
    Classical("Classical"),
    DanceElectronic("Dance/Electronic"),
    HipHop("Hip Hop"),
    Vocal("Vocal"),
    Acoustic("Acoustic"),
    Custom("Custom"),
}

val EqualizerBandFrequencies: List<Int> =
    listOf(31, 62, 125, 250, 500, 1_000, 2_000, 4_000, 8_000, 16_000)

val FlatEqualizerBandsDb: List<Float> =
    List(EqualizerBandFrequencies.size) { 0f }

const val MinEqualizerGainDb: Float = -12f
const val MaxEqualizerGainDb: Float = 12f
const val MaxEqualizerSavedProfiles: Int = 24

fun equalizerProfileId(name: String): String =
    name
        .trim()
        .lowercase()
        .replace(Regex("[^a-z0-9]+"), "-")
        .trim('-')
        .ifBlank { "custom" }

fun equalizerPresetBandsDb(preset: EqualizerPreset): List<Float> =
    when (preset) {
        EqualizerPreset.Flat,
        EqualizerPreset.Custom,
        -> FlatEqualizerBandsDb
        EqualizerPreset.BassBoost -> listOf(7f, 6f, 4f, 2f, 0f, 0f, 0f, 0f, 0f, 0f)
        EqualizerPreset.TrebleBoost -> listOf(0f, 0f, 0f, 0f, 0f, 1f, 3f, 5f, 6f, 7f)
        EqualizerPreset.Rock -> listOf(5f, 4f, 3f, 1f, -2f, -1f, 2f, 4f, 5f, 5f)
        EqualizerPreset.Pop -> listOf(-1f, 2f, 4f, 5f, 3f, 0f, -1f, -1f, 1f, 2f)
        EqualizerPreset.Jazz -> listOf(3f, 2f, 1f, 2f, -1f, -1f, 1f, 2f, 3f, 4f)
        EqualizerPreset.Classical -> listOf(4f, 3f, 2f, 1f, 0f, 0f, 1f, 2f, 3f, 4f)
        EqualizerPreset.DanceElectronic -> listOf(6f, 5f, 3f, 0f, -2f, -1f, 1f, 3f, 5f, 6f)
        EqualizerPreset.HipHop -> listOf(7f, 6f, 4f, 2f, -1f, -1f, 1f, 2f, 3f, 4f)
        EqualizerPreset.Vocal -> listOf(-2f, -2f, -1f, 1f, 3f, 4f, 3f, 1f, 0f, -1f)
        EqualizerPreset.Acoustic -> listOf(3f, 2f, 1f, 2f, 3f, 2f, 1f, 2f, 3f, 2f)
    }

data class PlaybackVisualizerFrame(
    val bands: List<Float>,
    val timestampMillis: Long,
)

data class PlaybackRequest(
    val url: String,
    val fallbackUrl: String? = null,
    val mediaId: String? = null,
    val samplingRateHz: Int? = null,
    val replayGainMode: ReplayGainMode = ReplayGainMode.Off,
    val replayGainPreampDb: Float = 0f,
    val replayGain: PlaybackReplayGain? = null,
    val startPositionSeconds: Double? = null,
    /** A live source has no successful natural end; retry reconnects at the live edge. */
    val isLive: Boolean = false,
    val randomAccess: PlaybackRandomAccessSource? = null,
    /** Tells a stream that was cut off from one that ended; null when nothing can tell. */
    val interruption: PlaybackStreamInterruption? = null,
)

fun PlaybackRequest.downloadFallbackRequest(positionSeconds: Double? = null): PlaybackRequest? =
    fallbackUrl?.let { downloadedUrl ->
        copy(
            url = downloadedUrl,
            fallbackUrl = null,
            randomAccess = null,
            interruption = null,
            startPositionSeconds = positionSeconds ?: startPositionSeconds,
        )
    }

data class PlaybackReplayGain(
    val replayGain: ReplayGain,
    val source: ReplayGainSource,
)

enum class ReplayGainSource(
    val displayName: String,
) {
    Provider("Provider metadata"),
    LocalTags("Local file tags"),
}

data class PlaybackStreamMetadata(
    val title: String? = null,
    val properties: Map<String, String> = emptyMap(),
) {
    companion object {
        fun fromProperties(
            properties: Map<String, String>,
            fallbackTitle: String? = null,
        ): PlaybackStreamMetadata =
            PlaybackStreamMetadata(
                title = streamTitle(properties, fallbackTitle),
                properties = properties,
            )
    }
}

fun streamTitle(
    properties: Map<String, String>,
    fallbackTitle: String? = null,
): String? =
    listOfNotNull(
        properties.valueIgnoringCase("icy-title"),
        properties.valueIgnoringCase("StreamTitle"),
        properties.valueIgnoringCase("streamtitle"),
        properties.valueIgnoringCase("title"),
        fallbackTitle,
    ).firstOrNull { !it.isNullOrBlank() }?.trim()

private fun Map<String, String>.valueIgnoringCase(key: String): String? {
    get(key)?.let { return it }
    return entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value
}

enum class ReplayGainMode(
    val displayName: String,
) {
    Off("Off"),
    Track("Track"),
    Album("Album"),
}

data class CrossfadeSettings(
    val enabled: Boolean = false,
    val durationSeconds: Int = 0,
) {
    init {
        require(durationSeconds >= 0) { "Crossfade duration cannot be negative." }
    }

    val isActive: Boolean
        get() = enabled && durationSeconds > 0
}

data class PlaybackProgress(
    val positionSeconds: Double?,
    val durationSeconds: Double?,
    val decodedPositionSeconds: Double? = null,
    /** Incremented by the shared live owner for accepted seeks, including short forward seeks. */
    val seekGeneration: Long = 0L,
) {
    val fraction: Double
        get() {
            val position = positionSeconds ?: return 0.0
            val duration = durationSeconds ?: return 0.0
            if (duration <= 0.0) return 0.0
            return (position / duration).coerceIn(0.0, 1.0)
        }

    companion object {
        val Unknown = PlaybackProgress(
            positionSeconds = null,
            durationSeconds = null,
        )
    }
}

val PlaybackProgress.playbackPlanningPositionSeconds: Double?
    get() = decodedPositionSeconds ?: positionSeconds

fun PlaybackProgress.mergeWith(previous: PlaybackProgress): PlaybackProgress {
    val previousPosition = previous.positionSeconds
    val currentPosition = positionSeconds
    val previousDuration = previous.durationSeconds
    val currentDuration = durationSeconds

    return copy(
        positionSeconds = when {
            currentPosition == null -> previousPosition
            previousPosition == null -> currentPosition
            currentPosition >= previousPosition -> currentPosition
            previousPosition - currentPosition <= 1.0 -> currentPosition
            else -> previousPosition
        },
        durationSeconds = when {
            currentDuration == null -> previousDuration
            previousDuration == null -> currentDuration
            currentDuration >= previousDuration -> currentDuration
            else -> previousDuration
        },
    )
}

sealed interface PlaybackState {
    data object Idle : PlaybackState
    data object Loading : PlaybackState
    data object Playing : PlaybackState
    data object Paused : PlaybackState
    data object Stopped : PlaybackState
    data object Finished : PlaybackState

    data class Error(
        val message: String,
        val reason: PlaybackFailureReason? = null,
    ) : PlaybackState
}

enum class PlaybackFailureReason {
    UnstreamableNetworkSource,
    UnsupportedFormat,
}

/** The [PlaybackState.Error] message identity for a stream that needs a server connection; the UI words it. */
const val PlaybackStreamRequiresConnection = "playback_stream_requires_connection"

/**
 * The [PlaybackState.Error] message identity for a track that must play from a saved file (Offline Mode or
 * a downloaded-only queue) but has none; the UI words it and playback moves on to the next track.
 */
const val PlaybackTrackNotDownloaded = "playback_track_not_downloaded"
