package app.naviamp.presentation

import app.naviamp.app.NaviampPlaybackExecution
import app.naviamp.domain.InternetRadioStation
import app.naviamp.domain.Lyrics
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.StreamQuality
import app.naviamp.domain.StreamRequest
import app.naviamp.domain.audio.AudioTag
import app.naviamp.domain.media.RelatedTracksSource
import app.naviamp.domain.lyrics.LyricsTiming
import app.naviamp.domain.playback.PlaybackQueueNavigationCommand
import app.naviamp.domain.playback.PlaybackProgress
import app.naviamp.domain.playback.PlaybackSource
import app.naviamp.domain.playback.PlaybackState
import app.naviamp.domain.playback.PlaybackStreamMetadata
import app.naviamp.domain.playback.PlaybackVisualizerFrame
import app.naviamp.domain.queue.PlaybackQueue
import app.naviamp.domain.queue.RepeatMode
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.domain.waveform.AudioWaveform
import app.naviamp.ui.NaviampVisualizer

data class NaviampCorePlaybackCapabilities(
    val engineName: String = "Playback engine",
    val supportsPause: Boolean = true,
    val supportsSeek: Boolean = true,
    val supportsSoftwareVolume: Boolean = true,
    val supportsVisualizer: Boolean = false,
    val supportsDownloadedOnly: Boolean = false,
)

/** Native audio boundary. Queue and navigation policy have already been resolved by Core. */
interface NaviampCorePlaybackEffectPort : NaviampPlaybackExecution {
    val capabilities: NaviampCorePlaybackCapabilities
    val downloadedOnlyQueue: Boolean get() = false
    val playbackSource: PlaybackSource
    val playbackQuality: StreamQuality?
        get() = null

    /** The server stream that is playing; null while a local file or an external stream plays. */
    val playbackStream: StreamRequest?
        get() = null

    /** Connects native engine observations to Core without giving the host product-state access. */
    fun attach(observer: NaviampCorePlaybackObserver) = Unit

    /** Enables expensive native FFT sampling only while shared UI has a visualizer consumer. */
    fun setVisualizerFramesEnabled(enabled: Boolean) = Unit

    /** Quiesce pending main loads before a separate preview can take audio output. */
    fun prepareForPreview() = Unit

    /** Scales audible output without touching the saved volume; outputs that cannot fade ignore it. */
    fun setOutputFadeFactor(factor: Float) = Unit

    /** While set, the engine must not prepare, join or crossfade into the next queue item. */
    fun setStopAfterCurrent(enabled: Boolean) = Unit

    fun applyQueue(queue: PlaybackQueue, clearPreparedNext: Boolean)
    /** A successful explicit provider-radio intent may preserve current audio while changing upcoming sources. */
    fun applyProviderQueue(queue: PlaybackQueue, clearPreparedNext: Boolean) = applyQueue(queue, clearPreparedNext)
    /** Like [applyQueue], for a queue that from now on plays only downloaded files. */
    fun applyDownloadedQueue(queue: PlaybackQueue, clearPreparedNext: Boolean) = applyQueue(queue, clearPreparedNext)
    fun restoreQueue(queue: PlaybackQueue, startPositionSeconds: Double?) {
        applyQueue(queue, clearPreparedNext = true)
    }
    fun restoreInternetRadio(station: InternetRadioStation) = Unit
    fun applyNavigation(command: PlaybackQueueNavigationCommand)
    fun applyAutomaticNavigation(command: PlaybackQueueNavigationCommand) = applyNavigation(command)
    fun applyRepeatMode(mode: RepeatMode)
    /** Hosts without the common engine adapter fail closed for local-only playback. */
    fun playDownloadedQueueSelection(queue: PlaybackQueue, index: Int) = Unit
    /** Existing queue navigation retains the current audio-source intent. */
    fun selectExistingQueueItem(queue: PlaybackQueue, index: Int) = playQueueSelection(queue, index)
    fun playQueueSelection(queue: PlaybackQueue, index: Int)
    fun diagnostics(): List<Pair<String, String>> = emptyList()
}

interface NaviampCorePlaybackObserver {
    fun onStateChanged(state: PlaybackState)
    fun onProgressChanged(progress: PlaybackProgress)
    fun onMetadataChanged(metadata: PlaybackStreamMetadata)
    fun onSourceChanged(source: PlaybackSource, quality: StreamQuality?) = Unit
    fun onVisualizerFrameChanged(frame: PlaybackVisualizerFrame?) = Unit
}

data class NaviampCoreNowPlayingSidecars(
    val trackId: app.naviamp.domain.TrackId? = null,
    val album: app.naviamp.domain.Album? = null,
    val waveform: AudioWaveform? = null,
    val audioTags: List<AudioTag>? = null,
    val fileAudioInfo: app.naviamp.domain.AudioInfo? = null,
    val lyrics: Lyrics? = null,
    val lyricsAvailableTiming: LyricsTiming? = null,
    val lyricsStatus: app.naviamp.ui.NaviampLabel? = null,
    val streamMetadata: PlaybackStreamMetadata = PlaybackStreamMetadata(),
    val visualizerFrame: PlaybackVisualizerFrame? = null,
    val relatedTracks: List<Track> = emptyList(),
    val relatedTracksSource: RelatedTracksSource = RelatedTracksSource.None,
    val relatedTracksStatus: NaviampCoreRelatedTracksStatus = NaviampCoreRelatedTracksStatus.NotRequested,
    val relatedSimilarityByTrackId: Map<TrackId, Double> = emptyMap(),
    val internetRadioStations: List<InternetRadioStation> = emptyList(),
    val currentInternetRadioStationId: String? = null,
    val radioTrackArtworkByKey: Map<String, String?> = emptyMap(),
)

enum class NaviampCoreRelatedTracksStatus {
    NotRequested,
    Disabled,
    Unsupported,
    Loaded,
    Empty,
    Failed,
}

/** Cache/provider sidecar work; Core owns visibility and when these effects are requested. */
interface NaviampCoreNowPlayingSidecarPort {
    fun snapshot(): NaviampCoreNowPlayingSidecars
    suspend fun loadForTrack(track: Track)
    suspend fun loadLyrics(track: Track)
    suspend fun changeLyricsOffset(track: Track, offsetMillis: Int)
    fun updateStreamMetadata(metadata: PlaybackStreamMetadata) = Unit
    suspend fun loadInternetRadioArtwork(
        station: InternetRadioStation,
        metadata: PlaybackStreamMetadata,
    ) = Unit
    fun updateVisualizerFrame(frame: PlaybackVisualizerFrame?) = Unit
}

fun interface NaviampCorePlaybackSettingsPort {
    fun apply(settings: PlaybackSettings, redownload: Boolean): PlaybackSettings
}

interface NaviampCoreVisualizerSettingsPort {
    fun save(visualizer: NaviampVisualizer)
}
