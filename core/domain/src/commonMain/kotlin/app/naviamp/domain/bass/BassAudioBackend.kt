package app.naviamp.domain.bass

import app.naviamp.domain.playback.PreparedMixerTransitionPlan
import app.naviamp.domain.playback.AudioMixingMatrix
import app.naviamp.domain.playback.AudioOutputDevice
import app.naviamp.domain.playback.PlaybackVisualizerFrame
import app.naviamp.domain.playback.PlaybackProgress
import app.naviamp.domain.playback.PlaybackStreamMetadata
import app.naviamp.domain.playback.planBassMixerCreation
import app.naviamp.domain.playback.planStereoDownmix
import app.naviamp.domain.playback.planPreparedMixerTransition
import app.naviamp.domain.playback.playbackSourceHandle
import app.naviamp.domain.playback.playbackVisualizerFrameFromFft
import app.naviamp.domain.playback.playbackVolumeApplicationPlan
import kotlin.jvm.JvmInline

@JvmInline
value class BassStreamHandle(val value: Int)

object BassActiveState {
    const val Stopped: Int = 0
    const val Playing: Int = 1
    const val Stalled: Int = 2
    const val Paused: Int = 3
}

fun bassActiveStateLabel(activeState: Int): String =
    when (activeState) {
        BassActiveState.Stopped -> "Stopped"
        BassActiveState.Playing -> "Playing"
        BassActiveState.Stalled -> "Stalled"
        BassActiveState.Paused -> "Paused"
        else -> "Unknown ($activeState)"
    }

fun bassVersionLabel(version: Int): String {
    val major = version ushr 24 and 0xff
    val minor = version ushr 16 and 0xff
    val revision = version ushr 8 and 0xff
    val build = version and 0xff
    return "$major.$minor.$revision.$build"
}

fun bassErrorMessage(code: Int): String =
    when (code) {
        0 -> "no error"
        1 -> "memory error"
        2 -> "file open error"
        3 -> "driver error"
        4 -> "buffer lost"
        5 -> "invalid handle"
        6 -> "unsupported sample format"
        7 -> "invalid position"
        8 -> "BASS_Init has not been called"
        9 -> "BASS_Start has not been called"
        14 -> "already initialized"
        18 -> "no available channel"
        19 -> "illegal type"
        20 -> "illegal parameter"
        21 -> "no 3D support"
        22 -> "no EAX support"
        23 -> "illegal device"
        24 -> "not playing"
        25 -> "illegal sample rate"
        27 -> "not a file stream"
        29 -> "no hardware voices"
        31 -> "empty file"
        32 -> "non-internet file"
        33 -> "could not create file"
        34 -> "no effects available"
        37 -> "requested data/action is not available"
        38 -> "channel is decoding"
        39 -> "channel is not a decoding channel"
        40 -> "connection timed out"
        41 -> "unsupported file format"
        42 -> "speaker unavailable"
        43 -> "BASS version mismatch"
        44 -> "codec unavailable"
        45 -> "ended"
        46 -> "device busy"
        47 -> "unstreamable file"
        48 -> "unsupported protocol"
        49 -> "access denied"
        50 -> "SSL unavailable"
        -1 -> "unknown BASS error"
        else -> "BASS error $code"
    }

fun bassPlaybackFailureReason(code: Int?): app.naviamp.domain.playback.PlaybackFailureReason? =
    when (code) {
        47 -> app.naviamp.domain.playback.PlaybackFailureReason.UnstreamableNetworkSource
        41, 44 -> app.naviamp.domain.playback.PlaybackFailureReason.UnsupportedFormat
        else -> null
    }

fun BassAudioBackend.bassFailureMessage(prefix: String): String =
    "$prefix: ${lastErrorCode?.let(::bassErrorMessage) ?: "unknown BASS error"}"

fun BassAudioBackend.bassStreamActiveStateLabel(
    stream: Int,
    noStreamLabel: String,
): String =
    stream
        .takeIf { it != 0 }
        ?.let { bassActiveStateLabel(activeState(it)) }
        ?: noStreamLabel

data class BassStreamInfo(
    val frequency: Int,
    val channels: Int,
)

data class BassPluginDiagnostic(
    val stem: String,
    val loaded: Boolean,
    val errorCode: Int? = null,
)

/** BASS_PluginLoad's BASS_ERROR_ALREADY: the plugin is already registered in this process. */
const val BassErrorAlready: Int = 14

/**
 * Interprets one BASS_PluginLoad attempt. BASS registers plugins per process, so a plugin that an
 * earlier engine already loaded reports BASS_ERROR_ALREADY but remains usable.
 */
fun bassPluginLoadDiagnostic(stem: String, loaded: Boolean, errorCode: Int?): BassPluginDiagnostic =
    if (loaded || errorCode == BassErrorAlready) BassPluginDiagnostic(stem, loaded = true)
    else BassPluginDiagnostic(stem, loaded = false, errorCode = errorCode)

/**
 * BASS add-ons that extend the standard stream creation APIs through BASS_PluginLoad.
 *
 * Hosts translate these stable stems into native filenames and only attempt the entries that are
 * bundled for that operating system. Feature libraries such as BASSmix, BASS FX, BASSloud, and
 * BASS_SSL deliberately do not belong in this inventory.
 */
object BassCodecPluginInventory {
    val stems: List<String> = listOf(
        "bass_aac",
        "bass_ac3",
        "bassflac",
        "bassopus",
        "bassalac",
        "bassape",
        "bassdsd",
        "bass_mpc",
        "basshls",
        "basswebm",
        "bassmidi",
        "basswv",
        "bass_spx",
        "basswma",
    )
}

data class BassCreatedPlayback(
    val playbackHandle: Int,
    val sourceHandle: Int,
    val replayGainFactor: Float,
)

/** Raw BASS file-position modes; unavailable native values are represented as null. */
enum class BassFilePosition(val nativeValue: Int) { Current(0), Download(1), End(2), Start(3), Connected(4), Size(8) }

data class BassPlaybackSnapshot(
    val activeState: Int,
    val sourceActiveState: Int?,
    val progress: PlaybackProgress,
    val metadata: PlaybackStreamMetadata,
    val bufferedOutputSeconds: Double? = null,
)

/** Core-owned native buffering policy translated by each BASS host adapter. */
data class BassPlaybackBufferPolicy(
    val playbackBufferMillis: Int = 1_500,
    val updatePeriodMillis: Int = 100,
    val deviceBufferMillis: Int = 60,
)

data class BassPreparedSource(
    val sourceHandle: Int,
    val crossfadeActive: Boolean,
)

interface BassAudioBackend {
    val supportsOutputDeviceSelection: Boolean
        get() = false

    val version: Int?
        get() = null

    val mixerVersion: Int?
        get() = null

    val lastErrorCode: Int?
        get() = null

    val mixerError: String?
        get() = null

    val libraryDirectory: String?
        get() = null

    val pluginDiagnostics: List<BassPluginDiagnostic>
        get() = emptyList()

    val supportsMixer: Boolean
        get() = false

    fun configurePlaybackBuffers(policy: BassPlaybackBufferPolicy): Result<Unit> = Result.success(Unit)

    fun init(): Result<Unit> = unsupportedBassOperation("BASS init")

    fun init(deviceId: String?): Result<Unit> = init()

    fun init(deviceId: String?, sampleRateHz: Int): Result<Unit> = init(deviceId)

    /** Reopens only this channel's native output device, retaining all existing channels. */
    fun reinitializeOutput(stream: BassStreamHandle): Result<Unit> = unsupportedBassOperation("BASS init")

    /** Duration already queued for this output, queried without consuming any audio. */
    fun bufferedOutputSeconds(stream: BassStreamHandle): Double? = null

    fun free(): Result<Unit> = unsupportedBassOperation("BASS free")

    fun outputDevices(): List<AudioOutputDevice> = emptyList()

    fun setOutputDevice(deviceId: String?): Result<Unit> =
        unsupportedBassOperation("BASS output device selection")

    fun setStreamOutputDevice(
        stream: BassStreamHandle,
        deviceId: String?,
    ): Result<Unit> = setOutputDevice(deviceId)

    fun setVerifyNet(verify: Boolean): Result<Unit> = Result.success(Unit)

    fun configureInternetStreams(): Result<Unit> = configureInternetStreams(BassInternetStreamPolicy())

    fun configureInternetStreams(policy: BassInternetStreamPolicy): Result<Unit> = Result.success(Unit)

    fun setSampleRateConverterQuality(quality: Int): Result<Unit> =
        unsupportedBassOperation("BASS sample-rate converter quality")

    fun createFileStream(path: String): Result<BassStreamHandle> =
        unsupportedBassOperation("BASS file stream creation")

    fun createUrlStream(url: String): Result<BassStreamHandle> =
        unsupportedBassOperation("BASS URL stream creation")

    fun createRandomAccessStream(source: app.naviamp.domain.playback.PlaybackRandomAccessSource, decode: Boolean): Result<BassStreamHandle> =
        unsupportedBassOperation("BASS random-access stream creation")

    fun createFileDecodeStream(path: String): Result<BassStreamHandle>

    fun createFilePlaybackDecodeStream(path: String): Result<BassStreamHandle> =
        createFileDecodeStream(path)

    fun createUrlDecodeStream(url: String): Result<BassStreamHandle>

    /**
     * Creates a sequential network decoder whose download buffer stays bounded.
     *
     * Waveform analysis reads from beginning to end and does not need the full remote file retained
     * for seeking. Backends should map this to their native small-block streaming facility.
     */
    fun createBoundedUrlDecodeStream(url: String): Result<BassStreamHandle> =
        createUrlDecodeStream(url)

    fun channelInfo(stream: BassStreamHandle): Result<BassStreamInfo> =
        unsupportedBassOperation("BASS channel info")

    fun createMixer(
        frequency: Int,
        channels: Int,
        queueSources: Boolean,
    ): Result<BassStreamHandle> = unsupportedBassOperation("BASS mixer creation")

    fun addMixerChannel(
        mixer: BassStreamHandle,
        stream: BassStreamHandle,
    ): Result<Unit> = unsupportedBassOperation("BASS mixer channel add")

    fun addMixerChannelWithMatrix(
        mixer: BassStreamHandle,
        stream: BassStreamHandle,
        matrix: AudioMixingMatrix,
    ): Result<Unit> = unsupportedBassOperation("BASS matrix mixer channel add")

    fun removeMixerChannel(stream: BassStreamHandle): Result<Unit> =
        unsupportedBassOperation("BASS mixer channel remove")

    fun setEndSync(
        stream: BassStreamHandle,
        callback: (BassStreamHandle) -> Unit,
    ): Result<Int> = unsupportedBassOperation("BASS end sync")

    fun play(stream: BassStreamHandle): Result<Unit> = unsupportedBassOperation("BASS play")

    fun pause(stream: BassStreamHandle): Result<Unit> = unsupportedBassOperation("BASS pause")

    fun stop(stream: BassStreamHandle): Result<Unit> = unsupportedBassOperation("BASS stop")

    fun activeState(stream: BassStreamHandle): Int? = null

    fun setVolume(stream: BassStreamHandle, volume: Float): Result<Unit> =
        unsupportedBassOperation("BASS volume")

    fun slideVolume(
        stream: BassStreamHandle,
        volume: Float,
        durationMillis: Int,
    ): Result<Unit> = unsupportedBassOperation("BASS volume slide")

    fun applyEqualizer(stream: BassStreamHandle, bandsDb: List<Float>): Result<Unit> =
        unsupportedBassOperation("BASS equalizer")

    fun seek(stream: BassStreamHandle, seconds: Double): Result<Unit> =
        unsupportedBassOperation("BASS seek")

    /** BASS_POS_BYTE cursor: playback for direct outputs, decoding for decode-only sources. */
    fun positionSeconds(stream: BassStreamHandle): Double? = null

    /** Native mixer history only; direct-output buffering and fallback decisions belong below. */
    fun mixerSourcePositionSeconds(stream: BassStreamHandle): Double? = null

    fun audiblePositionSeconds(
        playbackStream: BassStreamHandle,
        sourceStream: BassStreamHandle,
    ): Double? {
        val progressStream = sourceStream.takeIf { it.value != 0 } ?: playbackStream
        val mixerSource = progressStream != playbackStream
        if (mixerSource) {
            mixerSourcePositionSeconds(progressStream)
                ?.takeIf { it.isFinite() && it >= 0.0 }?.let { return it }
        }
        // A direct channel's native cursor already accounts for its playback buffer. Subtracting
        // that buffer again makes it jump forward on pause and backward when playback resumes.
        return positionSeconds(progressStream)?.takeIf { it.isFinite() && it >= 0.0 }
    }

    fun durationSeconds(stream: BassStreamHandle): Double? = null

    fun filePosition(stream: BassStreamHandle, position: BassFilePosition): Long? = null

    fun lengthBytes(stream: BassStreamHandle): Long?

    /** Consumes one mono RMS window from a decoder; the common waveform owner chooses its size. */
    fun readMonoRmsLevel(stream: BassStreamHandle, seconds: Float): Result<Float> =
        unsupportedBassOperation("BASS mono RMS read")

    fun waveformLevels(stream: BassStreamHandle, bucketCount: Int): Result<FloatArray> {
        val duration = durationSeconds(stream)
            ?: return Result.failure(IllegalStateException(bassFailureMessage("BASS waveform duration failed")))
        return analyzeBassWaveformLevels(
            durationSeconds = duration,
            bucketCount = bucketCount,
            rewind = { seek(stream, 0.0) },
            readRms = { seconds -> readMonoRmsLevel(stream, seconds) },
        )
    }

    fun readFloatData(stream: BassStreamHandle, buffer: FloatArray): Result<Int>

    fun fft(stream: BassStreamHandle, bins: Int): Result<FloatArray> =
        unsupportedBassOperation("BASS FFT")

    fun streamMetadata(stream: BassStreamHandle): Map<String, String> = emptyMap()

    fun freeStream(stream: BassStreamHandle): Result<Unit>
}

fun bassStreamHandlesForRelease(vararg handles: Int): List<BassStreamHandle> =
    handles
        .filter { it != 0 }
        .distinct()
        .map(::BassStreamHandle)

fun BassAudioBackend.releaseBassStream(stream: BassStreamHandle): Result<Unit> {
    if (supportsMixer) removeMixerChannel(stream)
    return freeStream(stream)
}

fun BassAudioBackend.releaseBassStream(stream: Int): Result<Unit> =
    releaseBassStream(BassStreamHandle(stream))

fun BassAudioBackend.releaseBassStreams(vararg handles: Int): List<Result<Unit>> =
    bassStreamHandlesForRelease(*handles).map(::releaseBassStream)

fun BassAudioBackend.stopAndReleaseBassPlayback(
    playbackHandle: Int,
    sourceHandle: Int,
    preparedHandle: Int,
): List<Result<Unit>> {
    val results = mutableListOf<Result<Unit>>()
    if (playbackHandle != 0) {
        results += stop(playbackHandle)
    }
    results += releaseBassStreams(playbackHandle, sourceHandle, preparedHandle)
    return results
}

fun BassAudioBackend.releaseReplacedBassSource(
    currentSourceHandle: Int,
    nextSourceHandle: Int,
): Result<Unit>? =
    currentSourceHandle
        .takeIf { it != 0 && it != nextSourceHandle }
        ?.let(::releaseBassStream)

fun BassAudioBackend.adoptPreparedBassSource(
    playbackHandle: Int,
    currentSourceHandle: Int,
    nextSourceHandle: Int,
    userVolumeFactor: Float,
    replayGainFactor: Float,
): List<Result<Unit>> {
    val results = mutableListOf<Result<Unit>>()
    releaseReplacedBassSource(currentSourceHandle, nextSourceHandle)
        ?.let { results += it }
    results += applyBassPlaybackVolume(
        outputStream = playbackHandle,
        sourceStream = nextSourceHandle,
        userVolumeFactor = userVolumeFactor,
        replayGainFactor = replayGainFactor,
    )
    return results
}

fun BassAudioBackend.play(stream: Int): Result<Unit> =
    play(BassStreamHandle(stream))

fun BassAudioBackend.pause(stream: Int): Result<Unit> =
    pause(BassStreamHandle(stream))

fun BassAudioBackend.stop(stream: Int): Result<Unit> =
    stop(BassStreamHandle(stream))

fun BassAudioBackend.activeState(stream: Int): Int =
    activeState(BassStreamHandle(stream)) ?: BassActiveState.Stopped

fun BassAudioBackend.addMixerChannel(mixer: Int, stream: Int): Result<Unit> =
    addMixerChannel(BassStreamHandle(mixer), BassStreamHandle(stream))

fun BassAudioBackend.addMixerChannelWithOptionalStereoDownmix(
    mixer: BassStreamHandle,
    stream: BassStreamHandle,
    sourceChannels: Int,
    stereoDownmixEnabled: Boolean,
): Result<Unit> {
    val matrix = planStereoDownmix(sourceChannels).matrix.takeIf { stereoDownmixEnabled }
    return if (matrix != null) {
        addMixerChannelWithMatrix(mixer, stream, matrix)
    } else {
        addMixerChannel(mixer, stream)
    }
}

fun BassAudioBackend.setEndSync(
    stream: Int,
    callback: (BassStreamHandle) -> Unit,
): Result<Int> =
    setEndSync(BassStreamHandle(stream), callback)

fun BassAudioBackend.setVolume(stream: Int, volume: Float): Result<Unit> =
    setVolume(BassStreamHandle(stream), volume)

fun BassAudioBackend.slideVolume(stream: Int, volume: Float, durationMillis: Int): Result<Unit> =
    slideVolume(BassStreamHandle(stream), volume, durationMillis)

fun BassAudioBackend.applyEqualizer(stream: Int, bandsDb: List<Float>): Result<Unit> =
    applyEqualizer(BassStreamHandle(stream), bandsDb)

fun BassAudioBackend.seek(stream: Int, seconds: Double): Result<Unit> =
    seek(BassStreamHandle(stream), seconds)

fun BassAudioBackend.positionSeconds(stream: Int): Double? =
    positionSeconds(BassStreamHandle(stream))

fun BassAudioBackend.durationSeconds(stream: Int): Double? =
    durationSeconds(BassStreamHandle(stream))

fun BassAudioBackend.channelInfo(stream: Int): Result<BassStreamInfo> =
    channelInfo(BassStreamHandle(stream))

fun BassAudioBackend.fft(stream: Int, bins: Int): Result<FloatArray> =
    fft(BassStreamHandle(stream), bins)

fun BassAudioBackend.streamMetadata(stream: Int): Map<String, String> =
    streamMetadata(BassStreamHandle(stream))

fun BassAudioBackend.createPlaybackStream(
    localPath: String?,
    url: String,
    decode: Boolean,
    playbackDecode: Boolean = false,
    randomAccess: app.naviamp.domain.playback.PlaybackRandomAccessSource? = null,
): Result<BassStreamHandle> =
    if (randomAccess != null) {
        createRandomAccessStream(randomAccess, decode)
    } else if (localPath != null) {
        when {
            decode && playbackDecode -> createFilePlaybackDecodeStream(localPath)
            decode -> createFileDecodeStream(localPath)
            else -> createFileStream(localPath)
        }
    } else {
        if (decode) createUrlDecodeStream(url) else createUrlStream(url)
    }

fun BassAudioBackend.createQueuedBassSource(
    localPath: String?,
    url: String,
    playbackDecode: Boolean = false,
    randomAccess: app.naviamp.domain.playback.PlaybackRandomAccessSource? = null,
): Result<Int> =
    createPlaybackStream(
        localPath = localPath,
        url = url,
        decode = true,
        playbackDecode = playbackDecode,
        randomAccess = randomAccess,
    ).map { it.value }

fun BassAudioBackend.createDirectBassPlayback(
    localPath: String?,
    url: String,
    replayGainFactor: Float,
    randomAccess: app.naviamp.domain.playback.PlaybackRandomAccessSource? = null,
): Result<BassCreatedPlayback> =
    createPlaybackStream(
        localPath = localPath,
        url = url,
        decode = false,
        randomAccess = randomAccess,
    ).map { handle ->
        BassCreatedPlayback(
            playbackHandle = handle.value,
            sourceHandle = handle.value,
            replayGainFactor = replayGainFactor,
        )
    }

fun BassAudioBackend.createMixerBassPlayback(
    localPath: String?,
    url: String,
    crossfadeDurationSeconds: Int,
    replayGainFactor: Float,
    stereoDownmixEnabled: Boolean = false,
    playbackDecode: Boolean = false,
    randomAccess: app.naviamp.domain.playback.PlaybackRandomAccessSource? = null,
): Result<BassCreatedPlayback> {
    var source: BassStreamHandle? = null
    var mixer: BassStreamHandle? = null
    return runCatching {
        val createdSource = createPlaybackStream(
            localPath = localPath,
            url = url,
            decode = true,
            playbackDecode = playbackDecode,
            randomAccess = randomAccess,
        ).getOrThrow().also { source = it }
        val sourceInfo = channelInfo(createdSource).getOrThrow()
        val mixerPlan = planBassMixerCreation(
            sourceInfo = sourceInfo,
            crossfadeDurationSeconds = crossfadeDurationSeconds,
            stereoDownmixEnabled = stereoDownmixEnabled,
        )
        val createdMixer = createMixer(
            frequency = mixerPlan.frequency,
            channels = mixerPlan.channels,
            queueSources = mixerPlan.queueSources,
        ).getOrThrow().also { mixer = it }
        setVolume(createdSource, replayGainFactor)
        addMixerChannelWithOptionalStereoDownmix(
            mixer = createdMixer,
            stream = createdSource,
            sourceChannels = sourceInfo.channels,
            stereoDownmixEnabled = stereoDownmixEnabled,
        ).getOrThrow()
        BassCreatedPlayback(
            playbackHandle = createdMixer.value,
            sourceHandle = createdSource.value,
            replayGainFactor = replayGainFactor,
        )
    }.onFailure {
        mixer?.let(::releaseBassStream)
        source?.let(::releaseBassStream)
    }
}

fun BassAudioBackend.createBassPlayback(
    localPath: String?,
    url: String,
    useMixer: Boolean,
    crossfadeDurationSeconds: Int,
    replayGainFactor: Float,
    stereoDownmixEnabled: Boolean = false,
    playbackDecode: Boolean = false,
    randomAccess: app.naviamp.domain.playback.PlaybackRandomAccessSource? = null,
): Result<BassCreatedPlayback> =
    if (useMixer) {
        createMixerBassPlayback(
            localPath = localPath,
            url = url,
            crossfadeDurationSeconds = crossfadeDurationSeconds,
            replayGainFactor = replayGainFactor,
            stereoDownmixEnabled = stereoDownmixEnabled,
            playbackDecode = playbackDecode,
            randomAccess = randomAccess,
        )
    } else {
        createDirectBassPlayback(
            localPath = localPath,
            url = url,
            replayGainFactor = replayGainFactor,
            randomAccess = randomAccess,
        )
    }

fun BassAudioBackend.prepareNextBassMixerSource(
    localPath: String?,
    url: String,
    mixer: Int,
    currentSource: Int,
    currentSourceVolumeFactor: Float,
    crossfadeDurationSeconds: Int,
    replayGainFactor: Float,
    stereoDownmixEnabled: Boolean = false,
    playbackDecode: Boolean = false,
    randomAccess: app.naviamp.domain.playback.PlaybackRandomAccessSource? = null,
): Result<BassPreparedSource> {
    var source: Int = 0
    return runCatching {
        val createdSource = createQueuedBassSource(
            localPath = localPath,
            url = url,
            playbackDecode = playbackDecode,
            randomAccess = randomAccess,
        ).getOrThrow().also { source = it }
        val sourceChannels = channelInfo(createdSource).getOrThrow().channels
        val transition = planPreparedMixerTransition(crossfadeDurationSeconds, replayGainFactor)
        applyPreparedBassMixerTransition(
            mixer = mixer,
            nextSource = createdSource,
            currentSource = currentSource,
            currentSourceVolumeFactor = currentSourceVolumeFactor,
            transition = transition,
            nextSourceChannels = sourceChannels,
            stereoDownmixEnabled = stereoDownmixEnabled,
        ).getOrThrow()
        BassPreparedSource(
            sourceHandle = createdSource,
            crossfadeActive = transition.shouldCrossfade,
        )
    }.onFailure {
        source.takeIf { it != 0 }?.let(::releaseBassStream)
    }
}

fun BassAudioBackend.applyBassPlaybackVolume(
    outputStream: Int,
    sourceStream: Int,
    userVolumeFactor: Float,
    replayGainFactor: Float,
): List<Result<Unit>> {
    if (outputStream == 0) return emptyList()
    val hasSeparateSourceStream = sourceStream != 0 && outputStream != sourceStream
    val plan = playbackVolumeApplicationPlan(
        userVolumeFactor = userVolumeFactor,
        replayGainFactor = replayGainFactor,
        hasSeparateSourceStream = hasSeparateSourceStream,
    )
    return if (hasSeparateSourceStream) {
        listOf(
            setVolume(outputStream, plan.outputVolumeFactor),
            setVolume(sourceStream, plan.sourceReplayGainFactor ?: 1f),
        )
    } else {
        listOf(setVolume(outputStream, plan.directVolumeFactor))
    }
}

fun BassAudioBackend.setBassPlaybackMuted(
    outputStream: Int,
    sourceStream: Int,
    muted: Boolean,
    userVolumeFactor: Float,
    replayGainFactor: Float,
): List<Result<Unit>> {
    if (!muted) {
        return applyBassPlaybackVolume(
            outputStream = outputStream,
            sourceStream = sourceStream,
            userVolumeFactor = userVolumeFactor,
            replayGainFactor = replayGainFactor,
        )
    }
    return bassStreamHandlesForRelease(outputStream, sourceStream)
        .map { stream -> setVolume(stream, 0f) }
}

fun BassAudioBackend.bassPlaybackVisualizerFrame(
    stream: Int,
    bins: Int,
    timestampMillis: Long,
): Result<PlaybackVisualizerFrame?> =
    fft(stream, bins).map { fft ->
        playbackVisualizerFrameFromFft(
            fft = fft,
            timestampMillis = timestampMillis,
        )
    }

fun BassAudioBackend.bassPlaybackSnapshot(
    playbackHandle: Int,
    sourceHandle: Int,
): BassPlaybackSnapshot {
    val progressHandle = playbackSourceHandle(playbackHandle, sourceHandle)
    val decodedPositionSeconds = positionSeconds(progressHandle)
    val playbackActiveState = activeState(playbackHandle)
    return BassPlaybackSnapshot(
        activeState = playbackActiveState,
        sourceActiveState = sourceHandle.takeIf { it != 0 }?.let(::activeState),
        progress = PlaybackProgress(
            positionSeconds = if (playbackActiveState == BassActiveState.Playing) {
                audiblePositionSeconds(
                    playbackStream = BassStreamHandle(playbackHandle),
                    sourceStream = BassStreamHandle(sourceHandle),
                ) ?: decodedPositionSeconds
            } else {
                decodedPositionSeconds
            },
            durationSeconds = durationSeconds(progressHandle),
            decodedPositionSeconds = decodedPositionSeconds,
        ),
        metadata = PlaybackStreamMetadata.fromProperties(streamMetadata(progressHandle)),
        bufferedOutputSeconds = if (playbackActiveState == BassActiveState.Playing) {
            bufferedOutputSeconds(BassStreamHandle(playbackHandle))
        } else null,
    )
}

fun BassAudioBackend.seekBassPlaybackSource(
    playbackHandle: Int,
    sourceHandle: Int,
    seconds: Double,
): Result<Unit> {
    val target = playbackSourceHandle(playbackHandle, sourceHandle)
    return if (target != 0) {
        seek(target, seconds)
    } else {
        Result.failure(IllegalStateException("No BASS stream available to seek."))
    }
}

fun BassAudioBackend.applyPreparedBassMixerTransition(
    mixer: BassStreamHandle,
    nextSource: BassStreamHandle,
    currentSource: BassStreamHandle?,
    currentSourceVolumeFactor: Float,
    transition: PreparedMixerTransitionPlan,
    nextSourceChannels: Int? = null,
    stereoDownmixEnabled: Boolean = false,
): Result<Unit> =
    runCatching {
        setVolume(nextSource, transition.initialNextSourceVolume).getOrThrow()
        if (nextSourceChannels != null) {
            addMixerChannelWithOptionalStereoDownmix(
                mixer = mixer,
                stream = nextSource,
                sourceChannels = nextSourceChannels,
                stereoDownmixEnabled = stereoDownmixEnabled,
            ).getOrThrow()
        } else {
            addMixerChannel(mixer, nextSource).getOrThrow()
        }
        if (!transition.shouldCrossfade) {
            return@runCatching
        }

        applyPreparedBassFadeIn(nextSource, transition).getOrThrow()
        if (currentSource != null && transition.shouldFadeCurrentSource) {
            applyPreparedBassFadeOut(currentSource, currentSourceVolumeFactor, transition).getOrThrow()
        }
    }

fun BassAudioBackend.applyPreparedBassMixerTransition(
    mixer: Int,
    nextSource: Int,
    currentSource: Int,
    currentSourceVolumeFactor: Float,
    transition: PreparedMixerTransitionPlan,
    nextSourceChannels: Int? = null,
    stereoDownmixEnabled: Boolean = false,
): Result<Unit> =
    applyPreparedBassMixerTransition(
        mixer = BassStreamHandle(mixer),
        nextSource = BassStreamHandle(nextSource),
        currentSource = currentSource.takeIf { it != 0 }?.let(::BassStreamHandle),
        currentSourceVolumeFactor = currentSourceVolumeFactor,
        transition = transition,
        nextSourceChannels = nextSourceChannels,
        stereoDownmixEnabled = stereoDownmixEnabled,
    )

private fun BassAudioBackend.applyPreparedBassFadeIn(
    nextSource: BassStreamHandle,
    transition: PreparedMixerTransitionPlan,
): Result<Unit> {
    setVolume(nextSource, 0f)
    return slideVolume(nextSource, transition.finalNextSourceVolume, transition.durationMillis)
}

private fun BassAudioBackend.applyPreparedBassFadeOut(
    currentSource: BassStreamHandle,
    currentSourceVolumeFactor: Float,
    transition: PreparedMixerTransitionPlan,
): Result<Unit> {
    setVolume(currentSource, currentSourceVolumeFactor)
    return slideVolume(currentSource, 0f, transition.durationMillis)
}

private fun <T> unsupportedBassOperation(name: String): Result<T> =
    Result.failure(UnsupportedOperationException("$name is not supported by this BASS backend."))
