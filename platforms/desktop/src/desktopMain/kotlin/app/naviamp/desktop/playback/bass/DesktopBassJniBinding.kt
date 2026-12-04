package app.naviamp.desktop.playback.bass

import app.naviamp.domain.bass.bassPluginLoadDiagnostic
import app.naviamp.domain.bass.BassInternetStreamPolicy

import app.naviamp.domain.bass.BassCodecPluginInventory
import app.naviamp.domain.playback.planEqualizer
import app.naviamp.domain.playback.toNativeEqualizerParameters
import java.io.File

class DesktopBassJniBinding private constructor(
    val libraryDirectory: File,
    private val platform: BassPlatform,
) {
    private val loadedPlugins: MutableMap<String, DesktopBassJniPlugin> = mutableMapOf()

    val version: Int
        get() = nativeBassVersion()

    val mixerVersion: Int
        get() = nativeMixerVersion()

    val lastErrorCode: Int
        get() = nativeLastErrorCode()

    fun init(): Boolean = nativeInit()

    fun reinitializeOutput(stream: Int): Boolean = nativeReinitializeOutput(stream)

    fun bufferedOutputSeconds(stream: Int): Double? = nativeBufferedOutputSeconds(stream).takeIf { it >= 0.0 }

    fun init(deviceId: String?): Boolean = nativeInitDevice(deviceId)

    fun init(deviceId: String?, sampleRateHz: Int): Boolean = nativeInitDeviceAtSampleRate(deviceId, sampleRateHz)

    fun configurePlaybackBuffers(
        playbackBufferMillis: Int,
        updatePeriodMillis: Int,
        deviceBufferMillis: Int,
    ): Boolean = nativeConfigurePlaybackBuffers(
        playbackBufferMillis,
        updatePeriodMillis,
        deviceBufferMillis,
    )

    fun free() = nativeFree()

    fun outputDevices(): Array<String> = nativeOutputDevices()

    fun setOutputDevice(deviceId: String?): Boolean = nativeSetOutputDevice(deviceId)

    fun setStreamOutputDevice(stream: Int, deviceId: String?): Boolean =
        nativeSetStreamOutputDevice(stream, deviceId)

    fun configureInternetStreams(policy: BassInternetStreamPolicy): Boolean = nativeConfigureInternetStreams(
        policy.playlistsEnabled, policy.metadataEnabled, policy.playlistDepth, policy.bufferMillis,
        policy.prebufferPercent, policy.connectionTimeoutMillis, policy.readTimeoutMillis, policy.userAgent,
    )

    fun createUrlStream(url: String): Int = nativeCreateUrlStream(url)

    fun createRandomAccessStream(callbacks: app.naviamp.domain.playback.BassFileCallbacks, decode: Boolean): Int =
        nativeCreateRandomAccessStream(callbacks, decode)

    fun createFileStream(path: String): Int = nativeCreateFileStream(path)

    fun createUrlDecodeStream(url: String, bounded: Boolean = false): Int =
        nativeCreateUrlDecodeStream(url, bounded)

    fun createFileDecodeStream(path: String): Int = nativeCreateFileDecodeStream(path)

    fun createMixer(frequency: Int, channels: Int, queueSources: Boolean): Int =
        nativeCreateMixer(frequency, channels, queueSources)

    fun channelInfoFrequency(stream: Int): Int = nativeChannelInfoFrequency(stream)

    fun channelInfoChannels(stream: Int): Int = nativeChannelInfoChannels(stream)

    fun addMixerChannel(mixer: Int, stream: Int): Boolean = nativeAddMixerChannel(mixer, stream)

    fun addMixerChannelWithMatrix(mixer: Int, stream: Int, matrix: FloatArray): Boolean =
        nativeAddMixerChannelWithMatrix(mixer, stream, matrix)

    fun removeMixerChannel(stream: Int): Boolean = nativeRemoveMixerChannel(stream)

    fun setEndSync(stream: Int, callback: (Int) -> Unit): Int =
        nativeSetEndSync(stream, app.naviamp.domain.playback.BassEndSyncCallback(callback))

    val endSyncRegistrationCount: Int get() = nativeEndSyncRegistrationCount()

    fun play(stream: Int): Boolean = nativePlay(stream)

    fun pause(stream: Int): Boolean = nativePause(stream)

    fun stop(stream: Int): Boolean = nativeStop(stream)

    fun freeStream(stream: Int): Boolean = nativeFreeStream(stream)

    fun activeState(stream: Int): Int = nativeActiveState(stream)

    fun setVolume(stream: Int, volume: Float): Boolean = nativeSetVolume(stream, volume)

    fun slideVolume(stream: Int, volume: Float, millis: Int): Boolean = nativeSlideVolume(stream, volume, millis)

    fun applyEqualizer(stream: Int, bandsDb: FloatArray): Boolean {
        val frequency = nativeChannelInfoFrequency(stream)
        if (frequency <= 0) return false
        return nativeApplyEqualizer(stream, planEqualizer(bandsDb.toList(), frequency).toNativeEqualizerParameters())
    }

    fun seek(stream: Int, seconds: Double): Boolean = nativeSeek(stream, seconds)

    fun positionSeconds(stream: Int): Double? = nativePositionSeconds(stream).takeIf { it >= 0.0 }
    fun setSampleRateConverterQuality(quality: Int): Boolean = nativeSetSampleRateConverterQuality(quality)

    fun mixerSourcePositionSeconds(stream: Int): Double? =
        nativeMixerSourcePositionSeconds(stream).takeIf { it.isFinite() && it >= 0.0 }

    fun durationSeconds(stream: Int): Double? = nativeDurationSeconds(stream).takeIf { it > 0.0 }

    fun filePosition(stream: Int, mode: Int): Long? = nativeFilePosition(stream, mode).takeIf { it >= 0L }

    fun lengthBytes(stream: Int): Long? = nativeLengthBytes(stream).takeIf { it > 0L }

    fun streamTags(stream: Int): Array<String> = nativeStreamTags(stream)

    fun fft(stream: Int, bins: Int): FloatArray = nativeFft(stream, bins)

    fun monoRmsLevel(stream: Int, seconds: Float): Float? =
        nativeMonoRmsLevel(stream, seconds).takeIf { it.isFinite() }

    fun readFloatData(stream: Int, buffer: FloatArray): Int = nativeReadFloatData(stream, buffer)

    fun loadAvailablePlugins(): List<DesktopBassJniPlugin> =
        BassCodecPluginInventory.stems.mapNotNull { stem ->
            val cached = loadedPlugins[stem]
            if (cached != null) return@mapNotNull cached

            val file = File(libraryDirectory, platform.libraryName(stem))
            if (!file.isFile) return@mapNotNull null

            val handle = nativeLoadPlugin(file.absolutePath)
            val diagnostic = bassPluginLoadDiagnostic(stem, handle != 0, if (handle == 0) lastErrorCode else null)
            DesktopBassJniPlugin(
                stem = stem,
                file = file,
                handle = handle,
                loaded = diagnostic.loaded,
                errorCode = diagnostic.errorCode,
            ).also { loadedPlugins[stem] = it }
        }

    private external fun nativeBassVersion(): Int
    private external fun nativeMixerVersion(): Int
    private external fun nativeLastErrorCode(): Int
    private external fun nativeInit(): Boolean
    private external fun nativeReinitializeOutput(stream: Int): Boolean
    private external fun nativeBufferedOutputSeconds(stream: Int): Double
    private external fun nativeInitDevice(deviceId: String?): Boolean
    private external fun nativeInitDeviceAtSampleRate(deviceId: String?, sampleRateHz: Int): Boolean
    private external fun nativeConfigurePlaybackBuffers(
        playbackBufferMillis: Int,
        updatePeriodMillis: Int,
        deviceBufferMillis: Int,
    ): Boolean
    private external fun nativeFree()
    private external fun nativeOutputDevices(): Array<String>
    private external fun nativeSetOutputDevice(deviceId: String?): Boolean
    private external fun nativeSetStreamOutputDevice(stream: Int, deviceId: String?): Boolean
    private external fun nativeConfigureInternetStreams(
        playlists: Boolean, metadata: Boolean, depth: Int, bufferMillis: Int,
        prebufferPercent: Int, timeoutMillis: Int, readTimeoutMillis: Int, userAgent: String,
    ): Boolean
    private external fun nativeCreateUrlStream(url: String): Int
    private external fun nativeCreateRandomAccessStream(callbacks: app.naviamp.domain.playback.BassFileCallbacks, decode: Boolean): Int
    private external fun nativeCreateFileStream(path: String): Int
    private external fun nativeCreateUrlDecodeStream(url: String, bounded: Boolean): Int
    private external fun nativeCreateFileDecodeStream(path: String): Int
    private external fun nativeCreateMixer(frequency: Int, channels: Int, queueSources: Boolean): Int
    private external fun nativeChannelInfoFrequency(stream: Int): Int
    private external fun nativeChannelInfoChannels(stream: Int): Int
    private external fun nativeAddMixerChannel(mixer: Int, stream: Int): Boolean
    private external fun nativeAddMixerChannelWithMatrix(mixer: Int, stream: Int, matrix: FloatArray): Boolean
    private external fun nativeRemoveMixerChannel(stream: Int): Boolean
    private external fun nativeSetEndSync(stream: Int, callback: app.naviamp.domain.playback.BassEndSyncCallback): Int
    private external fun nativeEndSyncRegistrationCount(): Int
    private external fun nativePlay(stream: Int): Boolean
    private external fun nativePause(stream: Int): Boolean
    private external fun nativeStop(stream: Int): Boolean
    private external fun nativeFreeStream(stream: Int): Boolean
    private external fun nativeActiveState(stream: Int): Int
    private external fun nativeSetVolume(stream: Int, volume: Float): Boolean
    private external fun nativeSlideVolume(stream: Int, volume: Float, millis: Int): Boolean
    private external fun nativeApplyEqualizer(stream: Int, bandsDb: FloatArray): Boolean
    private external fun nativeSeek(stream: Int, seconds: Double): Boolean
    private external fun nativePositionSeconds(stream: Int): Double
    private external fun nativeSetSampleRateConverterQuality(quality: Int): Boolean
    private external fun nativeMixerSourcePositionSeconds(stream: Int): Double
    private external fun nativeDurationSeconds(stream: Int): Double
    private external fun nativeLengthBytes(stream: Int): Long
    private external fun nativeFilePosition(stream: Int, mode: Int): Long
    private external fun nativeStreamTags(stream: Int): Array<String>
    private external fun nativeFft(stream: Int, bins: Int): FloatArray
    private external fun nativeMonoRmsLevel(stream: Int, seconds: Float): Float
    private external fun nativeReadFloatData(stream: Int, buffer: FloatArray): Int
    private external fun nativeLoadPlugin(path: String): Int

    companion object {
        fun load(libraryName: String = "naviamp_bass"): Result<DesktopBassJniBinding> =
            runCatching {
                val directory = DesktopBassLibraryResolver().resolveWithLibraries("bass", libraryName)
                    ?: error("Could not find BASS library directory with ${BassPlatform.current().libraryName(libraryName)}.")
                loadFrom(directory, BassPlatform.current(), libraryName).getOrThrow()
            }

        fun loadFrom(
            directory: File,
            platform: BassPlatform = BassPlatform.current(),
            libraryName: String = "naviamp_bass",
        ): Result<DesktopBassJniBinding> =
            runCatching {
                if (platform.id.startsWith("windows-")) {
                    System.load(File(directory, platform.libraryName("bass")).absolutePath)
                    System.load(File(directory, platform.libraryName("bassmix")).absolutePath)
                    // Windows DX8 PARAMEQ cannot represent the shared low-frequency bands.
                    System.load(File(directory, platform.libraryName("bass_fx")).absolutePath)
                }
                System.load(File(directory, platform.libraryName(libraryName)).absolutePath)
                DesktopBassJniBinding(directory, platform)
            }
    }
}

data class DesktopBassJniPlugin(
    val stem: String,
    val file: File,
    val handle: Int,
    val loaded: Boolean,
    val errorCode: Int?,
)
