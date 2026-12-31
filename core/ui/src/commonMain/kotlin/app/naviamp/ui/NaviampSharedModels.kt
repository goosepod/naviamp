package app.naviamp.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import app.naviamp.domain.playback.PlaybackState
import app.naviamp.domain.playback.PlaybackProfile
import app.naviamp.domain.playback.PlaybackVisualizerFrame
import app.naviamp.domain.playback.AudioOutputDevice
import app.naviamp.domain.cache.StorageCacheStats
import app.naviamp.domain.radio.RadioDjPreset
import app.naviamp.domain.settings.ConnectionFormMusicFolder
import app.naviamp.domain.settings.ConnectionFormState
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.domain.settings.CacheSettings
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.LibraryAlbumSortOrder
import app.naviamp.domain.settings.DesktopShortcutPlatform
import app.naviamp.domain.settings.GlobalShortcutAction
import app.naviamp.domain.settings.HomeSectionLayout
import app.naviamp.domain.settings.HomeSectionPageLayout
import app.naviamp.domain.smartplaylist.SmartPlaylistDefinition
import app.naviamp.domain.smartplaylist.SmartPlaylistEditingResult
import app.naviamp.domain.smartplaylist.editingResult
import app.naviamp.domain.waveform.AudioWaveform
import app.naviamp.domain.media.AlbumReleaseSection
import app.naviamp.ui.generated.resources.*
import org.jetbrains.compose.resources.StringResource

data class NaviampColors(
    val background: Color = Color(0xFF101114),
    val backgroundWarm: Color = Color(0xFF52231F),
    val backgroundOlive: Color = Color(0xFF11190B),
    val primaryText: Color = Color.White,
    val secondaryText: Color = Color(0xFFD7CADF),
    val mutedText: Color = Color(0xFF8F96A3),
    val border: Color = Color(0xFF59606D),
    val accent: Color = Color(0xFF315D9E),
    val onAccent: Color = Color.White,
    val controlSurface: Color = Color(0xFF201921),
    val albumArtPlaceholder: Color = Color(0xFF43536B),
    val favorite: Color = Color(0xFFEF5350),
) {
    companion object {
        val Dark = NaviampColors(
            background = Color(0xFF101114),
            primaryText = Color.White,
            secondaryText = Color(0xFFB9BDC7),
            mutedText = Color(0xFF8F96A3),
            border = Color(0xFF59606D),
            accent = Color(0xFF315D9E),
            onAccent = Color.White,
            albumArtPlaceholder = Color(0xFF43536B),
        )

        val Light = NaviampColors(
            background = Color(0xFFF8F9FB),
            backgroundWarm = Color(0xFFEAE1DC),
            backgroundOlive = Color(0xFFE9EEE4),
            primaryText = Color(0xFF171A21),
            secondaryText = Color(0xFF4F5663),
            mutedText = Color(0xFF727A86),
            border = Color(0xFFBAC1CC),
            accent = Color(0xFF315D9E),
            onAccent = Color.White,
            controlSurface = Color(0xFFFFFFFF),
            albumArtPlaceholder = Color(0xFFD3DBE8),
        )
    }
}

/** [label] is the stable English name used for ordering and probes; [labelResource] is what users see. */
enum class NaviampVisualizer(val label: String, val labelResource: StringResource) {
    AlbumArtReactive("Album Art", Res.string.visualizer_album_art_reactive),
    AnalogSignalFailure("Analog Signal Failure", Res.string.visualizer_analog_signal_failure),
    AudioSphere("Audio Sphere", Res.string.visualizer_audio_sphere),
    AudioTunnel("Audio Tunnel", Res.string.visualizer_audio_tunnel),
    FluidGradient("Fluid Gradient", Res.string.visualizer_fluid_gradient),
    FrequencyTerrain("Frequency Terrain", Res.string.visualizer_frequency_terrain),
    FftMountain("Mountains", Res.string.visualizer_fft_mountain),
    FluidicNebulae("Fluidic Nebulae", Res.string.visualizer_fluidic_nebulae),
    LyricMirrorTunnel("Lyric Mirror Tunnel", Res.string.visualizer_lyric_mirror_tunnel),
    OceanHorizon("Ocean Horizon", Res.string.visualizer_ocean_horizon),
    OceanOfInk("Ocean Of Ink", Res.string.visualizer_ocean_of_ink),
    ParticleField("Particle Field", Res.string.visualizer_particle_field),
    ParticleGalaxy("Particle Galaxy", Res.string.visualizer_particle_galaxy),
    PixelMountain("Pixel Mountains", Res.string.visualizer_pixel_mountain),
    PixelRidge("Pixel Ridge", Res.string.visualizer_pixel_ridge),
    RaymarchedSphereLiquid("Liquid Sphere", Res.string.visualizer_raymarched_sphere_liquid),
    ReactiveBars("Reactive Bars", Res.string.visualizer_reactive_bars),
    RibbonTrail("Ribbon Trail", Res.string.visualizer_ribbon_trail),
    SpectrumBars("Spectrum Bars", Res.string.visualizer_spectrum_bars),
    SpectralRidge("Spectral Ridge", Res.string.visualizer_spectral_ridge),
    WaveInterference("Wave Interference", Res.string.visualizer_wave_interference),
    VinylGroove("Vinyl Groove", Res.string.visualizer_vinyl_groove),
}

enum class VisualizerCycleDirection { Previous, Next }

val orderedNaviampVisualizers: List<NaviampVisualizer> = NaviampVisualizer.entries.sortedBy { it.label }

fun cycleNaviampVisualizer(
    current: NaviampVisualizer,
    direction: VisualizerCycleDirection,
    available: List<NaviampVisualizer> = orderedNaviampVisualizers,
): NaviampVisualizer? {
    val choices = available.distinct()
    if (choices.size < 2) return null
    val index = choices.indexOf(current)
    if (index < 0) return if (direction == VisualizerCycleDirection.Next) choices.first() else choices.last()
    val step = if (direction == VisualizerCycleDirection.Next) 1 else -1
    return choices[(index + step + choices.size) % choices.size]
}

fun naviampVisualizerFromName(name: String?): NaviampVisualizer =
    NaviampVisualizer.entries.firstOrNull { visualizer -> visualizer.name == name }
        ?: NaviampVisualizer.AudioSphere

fun isNaviampVisualizerVisible(
    requestedVisible: Boolean,
    playbackState: PlaybackState,
): Boolean =
    requestedVisible &&
        (playbackState == PlaybackState.Playing || playbackState == PlaybackState.Loading)

typealias ConnectionFormState = app.naviamp.domain.settings.ConnectionFormState
typealias PlaybackSettings = app.naviamp.domain.settings.PlaybackSettings
typealias CacheSettings = app.naviamp.domain.settings.CacheSettings

data class SharedTrackRowUi(
    val id: String,
    val title: String,
    val subtitle: String,
    val coverArtUrl: String? = null,
    val meta: String = "",
    val durationLabel: String = "",
    val ratingLabel: String? = null,
    val popular: Boolean = false,
    val favoriteActive: Boolean = false,
    val canToggleFavorite: Boolean = true,
    val hasAlbum: Boolean = false,
    val hasArtist: Boolean = false,
    val artistCredits: List<SharedArtistCreditUi> = emptyList(),
    val albumTitle: String? = null,
    val detailSections: List<NaviampDetailSectionUi> = emptyList(),
    val trackNumber: Int? = null,
    val canStartRadio: Boolean = false,
    /** A saved offline row whose audio is not currently playable on this device. */
    val unavailableOffline: Boolean = false,
)

data class SharedArtistCreditUi(
    val id: String?,
    val name: String,
)

enum class SharedTrackRowAction {
    Select,
    PlayNext,
    PlayNextTrack,
    StartRadio,
    PlayTrackRadioNext,
    AddTrackRadioToQueue,
    AddToQueue,
    Download,
    AddToPlaylist,
    CreatePlaylistAndAdd,
    ToggleFavorite,
    GoToAlbum,
    GoToArtist,
}

data class SharedTrackRowActionRequest(
    val track: SharedTrackRowUi,
    val action: SharedTrackRowAction,
    val playlistChoice: NaviampPlaylistChoiceUi? = null,
    val playlistName: String? = null,
    val artistId: String? = null,
    val artistName: String? = null,
)

enum class SharedTrackGroupAction {
    Play,
    StartRadio,
    AddToQueue,
}

data class SharedTrackGroupActionRequest(
    val tracks: List<SharedTrackRowUi>,
    val action: SharedTrackGroupAction,
)

data class SharedTrackRowActionHandlers(
    val onSelect: (SharedTrackRowUi) -> Unit,
    val onPlayNext: (SharedTrackRowUi) -> Unit,
    val onStartRadio: (SharedTrackRowUi) -> Unit,
    val onPlayTrackRadioNext: (SharedTrackRowUi) -> Unit,
    val onAddTrackRadioToQueue: (SharedTrackRowUi) -> Unit,
    val onAddToQueue: (SharedTrackRowUi) -> Unit,
    val onDownload: (SharedTrackRowUi) -> Unit,
    val onAddToPlaylist: (SharedTrackRowUi, NaviampPlaylistChoiceUi?) -> Unit,
    val onCreatePlaylistAndAdd: (SharedTrackRowUi, String) -> Unit,
    val onToggleFavorite: (SharedTrackRowUi) -> Unit,
    val onGoToAlbum: (SharedTrackRowUi) -> Unit,
    val onGoToArtist: (SharedTrackRowUi) -> Unit,
)

fun handleSharedTrackRowAction(
    request: SharedTrackRowActionRequest,
    handlers: SharedTrackRowActionHandlers,
) {
    when (request.action) {
        SharedTrackRowAction.Select -> handlers.onSelect(request.track)
        SharedTrackRowAction.PlayNext -> handlers.onPlayNext(request.track)
        SharedTrackRowAction.PlayNextTrack -> handlers.onPlayNext(request.track)
        SharedTrackRowAction.StartRadio -> handlers.onStartRadio(request.track)
        SharedTrackRowAction.PlayTrackRadioNext -> handlers.onPlayTrackRadioNext(request.track)
        SharedTrackRowAction.AddTrackRadioToQueue -> handlers.onAddTrackRadioToQueue(request.track)
        SharedTrackRowAction.AddToQueue -> handlers.onAddToQueue(request.track)
        SharedTrackRowAction.Download -> handlers.onDownload(request.track)
        SharedTrackRowAction.AddToPlaylist -> handlers.onAddToPlaylist(request.track, request.playlistChoice)
        SharedTrackRowAction.CreatePlaylistAndAdd ->
            request.playlistName?.let { name -> handlers.onCreatePlaylistAndAdd(request.track, name) }
        SharedTrackRowAction.ToggleFavorite -> handlers.onToggleFavorite(request.track)
        SharedTrackRowAction.GoToAlbum -> handlers.onGoToAlbum(request.track)
        SharedTrackRowAction.GoToArtist -> handlers.onGoToArtist(request.track)
    }
}

data class NaviampDownloadedTrackUi(
    val id: String,
    val track: SharedTrackRowUi,
    val sizeBytes: Long,
    val qualityLabel: String = "",
)

data class NaviampOfflineDashboardUi(
    val audioCacheCount: Long = 0L,
    val audioCacheBytes: Long = 0L,
    val maxAudioCacheBytes: Long = 0L,
    val pendingProviderActionCount: Long = 0L,
)

enum class DownloadedTrackAction {
    Select,
    AddToPlaylist,
    CreatePlaylistAndAdd,
    Remove,
}

data class DownloadedTrackActionRequest(
    val download: NaviampDownloadedTrackUi,
    val action: DownloadedTrackAction,
    val playlistChoice: NaviampPlaylistChoiceUi? = null,
    val playlistName: String? = null,
)

data class DownloadedTrackActionHandlers(
    val onSelect: (NaviampDownloadedTrackUi) -> Unit,
    val onAddToPlaylist: (NaviampDownloadedTrackUi, NaviampPlaylistChoiceUi?) -> Unit,
    val onCreatePlaylistAndAdd: (NaviampDownloadedTrackUi, String) -> Unit,
    val onRemove: (NaviampDownloadedTrackUi) -> Unit,
)

fun handleDownloadedTrackAction(
    request: DownloadedTrackActionRequest,
    handlers: DownloadedTrackActionHandlers,
) {
    when (request.action) {
        DownloadedTrackAction.Select -> handlers.onSelect(request.download)
        DownloadedTrackAction.AddToPlaylist -> handlers.onAddToPlaylist(request.download, request.playlistChoice)
        DownloadedTrackAction.CreatePlaylistAndAdd ->
            request.playlistName?.let { name -> handlers.onCreatePlaylistAndAdd(request.download, name) }
        DownloadedTrackAction.Remove -> handlers.onRemove(request.download)
    }
}

data class SharedMediaItemUi(
    val id: String,
    val title: String,
    val subtitle: String,
    val meta: String = "",
    val releaseYear: Int? = null,
    val trackCount: Int? = null,
    val coverArtUrl: String? = null,
    val fallbackCoverArtUrl: String? = null,
    val coverArtUrls: List<String> = emptyList(),
    val isSmartPlaylist: Boolean = false,
    val canEditPlaylist: Boolean = true,
    val canManagePlaylist: Boolean = canEditPlaylist,
    /** The server could not yet confirm whether this playlist is smart; offer a reconnect instead of management. */
    val playlistKindUnresolved: Boolean = false,
    val keepDownloadedActive: Boolean = false,
    val favoriteActive: Boolean = false,
    val canFavorite: Boolean = false,
    /** Present only while this item is shown from its saved offline copy. */
    val offlineAvailability: NaviampOfflineAvailabilityUi? = null,
    /** Subtitle in the selected language, such as "Artist" or a track count, shown instead of [subtitle] when set. */
    val subtitleLabel: NaviampLabel? = null,
)

data class NaviampOfflineAvailabilityUi(val availableCount: Int, val totalCount: Int)

enum class SharedMediaItemKind {
    Unknown,
    Album,
    Artist,
    Playlist,
    RadioStation,
    MixBuilder,
    Track,
    /** A full-bleed artist header image; never a portrait, so never circular. */
    ArtistBackdrop,
}

/** Logo and backdrop for the Immersive artist page, already resolved in source order. */
data class SharedArtistArtworkUi(
    val logoUrl: String? = null,
    val backdropUrl: String? = null,
    val backdropFallbackUrl: String? = null,
)

data class SharedAlbumDetailUi(
    val album: SharedMediaItemUi,
    val tracks: List<SharedTrackRowUi>,
    val totalDurationLabel: NaviampLabel? = null,
    val information: String? = null,
    val artist: SharedMediaItemUi? = null,
    val discSections: List<SharedAlbumDiscSectionUi> = emptyList(),
)

data class SharedAlbumDiscSectionUi(
    val number: Int,
    val title: String?,
    val tracks: List<SharedTrackRowUi>,
    val coverArtUrl: String? = null,
    val fallbackCoverArtUrl: String? = null,
)

/** A download job's state; the Downloads page words it in the selected language. */
data class NaviampDownloadJobUi(
    val id: String,
    val label: String,
    /** The kind of collection the job keeps downloaded, when it is one. */
    val keptCollectionKind: app.naviamp.domain.cache.KeepDownloadedCollectionKind? = null,
    val status: app.naviamp.domain.cache.DownloadJobStatus,
    val completedCount: Int,
    val totalCount: Int,
    val progress: Float,
    val canCancel: Boolean,
    val canRetry: Boolean,
    val activeTrackTitle: String? = null,
    val failedTrackTitle: String? = null,
    /** The provider's reason, when it gave one. */
    val failureMessage: String? = null,
)

data class NaviampDownloadsScreenUi(
    val downloads: List<NaviampDownloadedTrackUi> = emptyList(),
    val status: NaviampDownloadsStatus? = null,
    val jobs: List<NaviampDownloadJobUi> = emptyList(),
    val downloadBytes: Long = 0L,
    val maxDownloadBytes: Long = 0L,
    val offlineDashboard: NaviampOfflineDashboardUi = NaviampOfflineDashboardUi(),
    val keepFavoritesDownloaded: Boolean = false,
    val keptAlbumIds: Set<String> = emptySet(),
    val keptArtistIds: Set<String> = emptySet(),
    val collectionPreview: NaviampCollectionDownloadPreviewUi? = null,
    val collectionRemoval: NaviampCollectionDownloadRemovalUi? = null,
    val budgetPrompt: NaviampDownloadBudgetPromptUi? = null,
)

/**
 * Shown before a download whose estimate does not fit the space left in the download budget.
 * [estimatedBytes] includes [assumedTrackCount] tracks whose size had to be assumed.
 * [fittingTrackCount] of [newTrackCount] new tracks are expected to fit, in order.
 * [allowPartial] offers to save what fits; collections kept downloaded never save part of themselves.
 * [offersSaveWhatFits] shows that choice: some tracks are expected to fit, or space remains and the
 * first track's size is only assumed, so the storage limit decides with the real file.
 */
data class NaviampDownloadBudgetPromptUi(
    val subject: NaviampDownloadsCollection,
    val newTrackCount: Int,
    val estimatedBytes: Long,
    val assumedTrackCount: Int,
    val remainingBudgetBytes: Long,
    val fittingTrackCount: Int,
    val allowPartial: Boolean,
    val offersSaveWhatFits: Boolean = allowPartial && fittingTrackCount > 0,
)

enum class NaviampCollectionDownloadKind { Album, Artist }

enum class NaviampCollectionDownloadPreviewError { TooLarge, Unsupported, Empty, StorageLimit }

data class NaviampCollectionDownloadRemovalUi(val title: String, val kind: NaviampCollectionDownloadKind)

data class NaviampCollectionDownloadPreviewUi(
    val title: String,
    val kind: NaviampCollectionDownloadKind,
    val artistAlbumScope: app.naviamp.domain.cache.ArtistAlbumScope? = null,
    val albumCount: Int = 0,
    val trackCount: Int = 0,
    val alreadyDownloadedCount: Int = 0,
    val estimatedNewBytes: Long = 0L,
    /** Tracks whose size [estimatedNewBytes] had to assume. */
    val assumedTrackCount: Int = 0,
    val remainingBudgetBytes: Long = 0L,
    val error: NaviampCollectionDownloadPreviewError? = null,
)

data class NaviampDownloadsActions(
    val onTrackAction: (DownloadedTrackActionRequest) -> Unit,
    val onCancelJob: (String) -> Unit,
    val onRetryJob: (String) -> Unit,
    val onRefresh: () -> Unit,
    val onToggleKeepFavoritesDownloaded: () -> Unit,
    val onDeleteAll: () -> Unit,
    val onConfirmCollection: () -> Unit = {},
    val onArtistScopeChanged: (app.naviamp.domain.cache.ArtistAlbumScope) -> Unit = {},
    val onStopCollection: (Boolean) -> Unit = {},
    val onDismissCollection: () -> Unit = {},
    val onDownloadWhatFits: () -> Unit = {},
    val onDismissBudget: () -> Unit = {},
    /** Leaves the prompt for Downloads, where saved music can be removed to free space. */
    val onFreeDownloadSpace: () -> Unit = {},
    /** Leaves the prompt for the download storage limit setting. */
    val onChangeDownloadLimit: () -> Unit = {},
)

data class NaviampInternetRadioStationUi(
    val item: SharedMediaItemUi,
    val streamUrl: String,
    val homePageUrl: String? = null,
)

data class NaviampInternetRadioStationEditUi(
    val id: String? = null,
    val name: String = "",
    val streamUrl: String = "",
    val homePageUrl: String? = null,
)

data class NaviampInternetRadioScreenUi(
    val stations: List<NaviampInternetRadioStationUi> = emptyList(),
    val status: NaviampLabel? = null,
    val refreshing: Boolean = false,
)

data class NaviampInternetRadioActions(
    val onRefresh: () -> Unit,
    val onStationAction: (StationRowActionRequest) -> Unit,
    val onSaveStation: (NaviampInternetRadioStationEditUi) -> Unit,
)

data class NaviampAlbumDetailScreenUi(
    val selectedAlbum: SharedMediaItemUi? = null,
    val detail: SharedAlbumDetailUi? = null,
    val status: NaviampLabel? = null,
    val playbackProfile: PlaybackProfile = PlaybackProfile(),
    val playbackProfileStatus: NaviampLabel? = null,
    /** How this album's last download from its page ended when it needs saying, such as a partial save. */
    val downloadStatus: NaviampLabel? = null,
)

sealed interface NaviampAlbumDetailCommand {
    data class Play(val shuffle: Boolean) : NaviampAlbumDetailCommand
    data object StartRadio : NaviampAlbumDetailCommand
    data object Download : NaviampAlbumDetailCommand
    data object AddToQueue : NaviampAlbumDetailCommand
    data class AddToPlaylist(val choice: NaviampPlaylistChoiceUi) : NaviampAlbumDetailCommand
    data class CreatePlaylistAndAdd(val name: String) : NaviampAlbumDetailCommand
    data object ToggleFavorite : NaviampAlbumDetailCommand
    data class SavePlaybackProfile(val profile: PlaybackProfile) : NaviampAlbumDetailCommand
    data class SaveArtworkPreference(
        val preference: app.naviamp.domain.settings.AlbumArtworkPreference,
    ) : NaviampAlbumDetailCommand
}

data class NaviampAlbumDetailActionRequest(
    val album: SharedMediaItemUi,
    val command: NaviampAlbumDetailCommand,
)

data class NaviampAlbumDetailActions(
    val onBack: () -> Unit,
    val onAlbumAction: (NaviampAlbumDetailActionRequest) -> Unit,
    val onTrackAction: (SharedTrackRowActionRequest) -> Unit,
    val onArtistSelected: (SharedMediaItemUi) -> Unit = {},
    val onKeepDownloaded: (SharedMediaItemUi) -> Unit = {},
)

data class SharedArtistDetailUi(
    val artist: SharedMediaItemUi,
    val albums: List<SharedMediaItemUi>,
    val albumSections: List<SharedAlbumSectionUi> = emptyList(),
    val appearanceAlbums: List<SharedMediaItemUi> = emptyList(),
    val appearanceTracks: List<SharedTrackRowUi> = emptyList(),
    val appearanceLoadFailed: Boolean = false,
    val appearancesTruncated: Boolean = false,
    val sourceContextLabel: String = "",
    val biography: String? = null,
    val popularTracks: List<SharedTrackRowUi> = emptyList(),
    val popularTracksVisible: Boolean = true,
    val popularTracksStatus: NaviampLabel? = null,
    val similarArtists: List<SharedSimilarArtistUi> = emptyList(),
    val similarArtistsStatus: NaviampLabel? = null,
    val similarArtistsExpanded: Boolean = false,
    val playlistsVisible: Boolean = true,
    val playlists: SharedArtistPlaylistsUi = SharedArtistPlaylistsUi(),
    val aurralSourceId: String? = null,
    val artwork: SharedArtistArtworkUi = SharedArtistArtworkUi(),
)

data class SharedArtistPlaylistsUi(
    val items: List<SharedMediaItemUi> = emptyList(),
    val loading: Boolean = false,
    val failed: Boolean = false,
    val truncated: Boolean = false,
)

data class NaviampArtistDetailScreenUi(
    val selectedArtist: SharedMediaItemUi? = null,
    val detail: SharedArtistDetailUi? = null,
    val status: NaviampLabel? = null,
)

sealed interface NaviampArtistDetailCommand {
    data class PlayCatalog(
        val albums: List<SharedMediaItemUi>,
        val shuffle: Boolean,
    ) : NaviampArtistDetailCommand
    data object StartRadio : NaviampArtistDetailCommand
    data object AddToQueue : NaviampArtistDetailCommand
    data class AddToPlaylist(val choice: NaviampPlaylistChoiceUi) : NaviampArtistDetailCommand
    data class CreatePlaylistAndAdd(val name: String) : NaviampArtistDetailCommand
    data object ToggleFavorite : NaviampArtistDetailCommand
    data object PlayPopular : NaviampArtistDetailCommand
    data object StartPopularRadio : NaviampArtistDetailCommand
    data object AddPopularToQueue : NaviampArtistDetailCommand
    data object FindSimilar : NaviampArtistDetailCommand
    data class SelectSimilar(val artist: SharedSimilarArtistUi) : NaviampArtistDetailCommand
    data class OpenSimilarExternal(val url: String) : NaviampArtistDetailCommand
}

data class NaviampArtistDetailActionRequest(
    val artist: SharedMediaItemUi,
    val command: NaviampArtistDetailCommand,
)

sealed interface NaviampArtistAlbumCommand {
    data object Select : NaviampArtistAlbumCommand
    data object StartRadio : NaviampArtistAlbumCommand
    data object Download : NaviampArtistAlbumCommand
    data object AddToQueue : NaviampArtistAlbumCommand
    data class AddToPlaylist(val choice: NaviampPlaylistChoiceUi) : NaviampArtistAlbumCommand
    data class CreatePlaylistAndAdd(val name: String) : NaviampArtistAlbumCommand
    data object ToggleFavorite : NaviampArtistAlbumCommand
}

data class NaviampArtistAlbumActionRequest(
    val album: SharedMediaItemUi,
    val command: NaviampArtistAlbumCommand,
)

data class NaviampArtistDetailActions(
    val onBack: () -> Unit,
    val onArtistAction: (NaviampArtistDetailActionRequest) -> Unit,
    val onAlbumAction: (NaviampArtistAlbumActionRequest) -> Unit,
    val onPopularTrackAction: (SharedTrackRowActionRequest) -> Unit,
    val onKeepDownloaded: (SharedMediaItemUi) -> Unit = {},
    val onPlaylistSelected: (SharedMediaItemUi) -> Unit = {},
    val onPlaylistsRefresh: (String) -> Unit = {},
    val onFindInAurral: (String, String) -> Unit = { _, _ -> },
)

data class SharedAlbumSectionUi(
    val releaseSection: AlbumReleaseSection,
    val albums: List<SharedMediaItemUi>,
)

data class SharedSimilarArtistUi(
    val id: String,
    val title: String,
    val imageUrl: String? = null,
    val localArtistId: String? = null,
    val externalUrl: String? = null,
)

data class SharedPlaylistDetailUi(
    val playlist: SharedMediaItemUi,
    val tracks: List<SharedTrackRowUi>,
)

data class NaviampPlaylistsScreenUi(
    val playlists: List<SharedMediaItemUi> = emptyList(),
    val recentPlaylistIds: List<String> = emptyList(),
    val sortMode: SharedPlaylistSortMode = SharedPlaylistSortMode.Alphabetical,
    val status: NaviampLabel? = null,
    val refreshing: Boolean = false,
    val availableLibraries: List<ConnectionFormMusicFolder> = emptyList(),
    val selectedConnectionLibraryIds: List<String> = emptyList(),
    val genreCatalog: List<app.naviamp.domain.smartplaylist.SmartPlaylistGenreOption> = emptyList(),
)

typealias NaviampSmartPlaylistSync = suspend (suspend (app.naviamp.domain.library.LibrarySyncProgress) -> Unit) -> Unit

data class NaviampSmartPlaylistActions(
    val onReferences: suspend () -> List<app.naviamp.domain.smartplaylist.SmartPlaylistReference> = { emptyList() },
    val onSyncLibrary: NaviampSmartPlaylistSync? = null,
    val onPreview: suspend (SmartPlaylistDefinition) -> app.naviamp.domain.smartplaylist.SmartPlaylistPreview = {
        app.naviamp.domain.smartplaylist.SmartPlaylistPreview(message = naviampString(Res.string.smart_playlist_preview_unavailable))
    },
    val onSave: suspend (SmartPlaylistDefinition) -> Unit,
    val onUpdate: suspend (SharedMediaItemUi, SmartPlaylistDefinition) -> Unit,
    val onSaveWithPassword: suspend (SmartPlaylistDefinition, String) -> Unit,
    val onUpdateWithPassword: suspend (SharedMediaItemUi, SmartPlaylistDefinition, String) -> Unit,
    val onLoad: suspend (SharedMediaItemUi) -> SmartPlaylistDefinition,
    val onLoadWithPassword: suspend (SharedMediaItemUi, String) -> SmartPlaylistDefinition,
    val onInspect: suspend (SharedMediaItemUi) -> SmartPlaylistEditingResult = { onLoad(it).editingResult() },
    val onInspectWithPassword: suspend (SharedMediaItemUi, String) -> SmartPlaylistEditingResult = { item, password ->
        onLoadWithPassword(item, password).editingResult()
    },
    /** Renews smart-playlist access with the account password, then reloads playlist kinds. */
    val onReconnect: suspend (String) -> Unit = {},
)

data class NaviampPlaylistsActions(
    val onRefresh: () -> Unit,
    val onSortModeChanged: (SharedPlaylistSortMode) -> Unit,
    val smartPlaylist: NaviampSmartPlaylistActions,
)

data class PlaylistTrackCapabilities(
    val canStartRadio: Boolean = false,
    val canDownload: Boolean = false,
    val canAddToQueue: Boolean = false,
    val canAddToPlaylist: Boolean = false,
)

data class NaviampPlaylistDetailScreenUi(
    val trackCapabilities: PlaylistTrackCapabilities = PlaylistTrackCapabilities(),
    val selectedPlaylist: SharedMediaItemUi? = null,
    val detail: SharedPlaylistDetailUi? = null,
    val status: NaviampLabel? = null,
    val availableLibraries: List<ConnectionFormMusicFolder> = emptyList(),
    val selectedConnectionLibraryIds: List<String> = emptyList(),
    val genreCatalog: List<app.naviamp.domain.smartplaylist.SmartPlaylistGenreOption> = emptyList(),
    val playbackProfile: PlaybackProfile = PlaybackProfile(),
    val playbackProfileStatus: NaviampLabel? = null,
)

sealed interface NaviampPlaylistDetailCommand {
    data class Play(val shuffle: Boolean) : NaviampPlaylistDetailCommand
    data object AddToQueue : NaviampPlaylistDetailCommand
    data class Download(val value: String? = null) : NaviampPlaylistDetailCommand
    data class AddToPlaylist(val choice: NaviampPlaylistChoiceUi) : NaviampPlaylistDetailCommand
    data class CreatePlaylistAndAdd(val name: String) : NaviampPlaylistDetailCommand
    data class Copy(val name: String, val deduplicate: Boolean) : NaviampPlaylistDetailCommand
    data class Rename(val name: String) : NaviampPlaylistDetailCommand
    data object Delete : NaviampPlaylistDetailCommand
    data class SavePlaybackProfile(val profile: PlaybackProfile) : NaviampPlaylistDetailCommand
}

data class NaviampPlaylistDetailActionRequest(
    val playlist: SharedMediaItemUi,
    val command: NaviampPlaylistDetailCommand,
)

data class NaviampPlaylistDetailActions(
    val onBack: () -> Unit,
    val onPlaylistAction: (NaviampPlaylistDetailActionRequest) -> Unit,
    val onUpdateStandardPlaylist: suspend (SharedMediaItemUi, List<SharedTrackRowUi>, List<SharedTrackRowUi>) -> Unit,
    val onTrackAction: (SharedTrackRowActionRequest) -> Unit,
)

data class SharedHomeUi(
    val mixBuilders: List<SharedMixBuilderUi> = emptyList(),
    val collectionSections: List<SharedHomeCollectionSectionUi> = emptyList(),
    val navibeatMixes: List<SharedNavibeatMixUi> = emptyList(),
    val sonicDiscoveryRows: List<SharedHomeDiscoveryTrackRowUi> = emptyList(),
    val recentlyAddedAlbums: List<SharedMediaItemUi> = emptyList(),
    val mixAlbums: List<SharedMediaItemUi> = emptyList(),
    val recentAlbums: List<SharedMediaItemUi> = emptyList(),
    val frequentAlbums: List<SharedMediaItemUi> = emptyList(),
    val randomAlbums: List<SharedMediaItemUi> = emptyList(),
    val playlists: List<SharedMediaItemUi> = emptyList(),
    val recentRadioStreams: List<SharedMediaItemUi> = emptyList(),
    val recentlyPlayedTracks: List<SharedTrackRowUi> = emptyList(),
    val radioStations: List<SharedMediaItemUi> = emptyList(),
    val stations: List<SharedHomeStationUi> = emptyList(),
    val genreSpotlightTitle: String? = null,
    val genreSpotlightAlbums: List<SharedMediaItemUi> = emptyList(),
    val decadeLabel: String = "Decade",
    val decadeAlbums: List<SharedMediaItemUi> = emptyList(),
    val homeSectionOrder: List<String> = app.naviamp.domain.settings.DefaultHomeSectionOrder,
    val aurralHomeVisible: Boolean = true,
) {
    val isEmpty: Boolean
        get() = mixBuilders.isEmpty() &&
            collectionSections.isEmpty() &&
            navibeatMixes.isEmpty() &&
            sonicDiscoveryRows.isEmpty() &&
            recentlyAddedAlbums.isEmpty() &&
            mixAlbums.isEmpty() &&
            recentAlbums.isEmpty() &&
            frequentAlbums.isEmpty() &&
            randomAlbums.isEmpty() &&
            playlists.isEmpty() &&
            recentRadioStreams.isEmpty() &&
            recentlyPlayedTracks.isEmpty() &&
            radioStations.isEmpty() &&
            stations.isEmpty() &&
            genreSpotlightAlbums.isEmpty() &&
            decadeAlbums.isEmpty()
}

data class SharedNavibeatMixUi(
    val playlist: SharedMediaItemUi,
    val kind: String,
    val description: String,
    val statusLabel: NaviampLabel,
)

enum class SharedHomeCollectionArtwork {
    CoverArt,
    NavibeatGenerated,
    StationGenerated,
    MixBuilderGenerated,
}

enum class SharedHomeCollectionItemAction {
    OpenArtist,
    PlayAlbum,
    PlayAlbumMix,
    OpenAlbum,
    PlayPlaylist,
    OpenPlaylist,
    SelectRecentRadio,
    SelectInternetRadio,
    SelectStation,
    SelectMixBuilder,
    SelectRecentTrack,
    SelectSonicTrack,
}

data class SharedHomeCollectionItemUi(
    val mediaItem: SharedMediaItemUi,
    val mediaKind: SharedMediaItemKind,
    val title: String = mediaItem.title,
    val subtitle: String = mediaItem.subtitle,
    /** Title and subtitle in the selected language, shown instead of [title] and [subtitle] when set. */
    val titleLabel: NaviampLabel? = null,
    val subtitleLabel: NaviampLabel? = mediaItem.subtitleLabel,
    val artwork: SharedHomeCollectionArtwork = SharedHomeCollectionArtwork.CoverArt,
    val artworkKey: String? = null,
    val action: SharedHomeCollectionItemAction,
    val track: SharedTrackRowUi? = null,
    val discoveryRowId: String? = null,
    val mixBuilder: SharedMixBuilderUi? = null,
    val station: SharedHomeStationUi? = null,
)

enum class SharedHomeCollectionTitleResource {
    FavoriteArtists,
}

data class SharedHomeCollectionSectionUi(
    val id: String,
    val title: String,
    val items: List<SharedHomeCollectionItemUi>,
    val titleResource: SharedHomeCollectionTitleResource? = null,
    val titleArgument: String? = null,
    val favoriteArtistSort: app.naviamp.domain.settings.FavoriteArtistSort? = null,
    val favoriteArtistsStatus: app.naviamp.domain.home.FavoriteArtistsStatus? = null,
    val visible: Boolean = true,
    val supportedHomeLayouts: Set<HomeSectionLayout> = HomeSectionLayout.entries.toSet(),
    val homeLayout: HomeSectionLayout = HomeSectionLayout.Carousel,
    val homeItemLimit: Int? = null,
    val supportedPageLayouts: Set<HomeSectionPageLayout> = HomeSectionPageLayout.entries.toSet(),
    val defaultPageLayout: HomeSectionPageLayout = HomeSectionPageLayout.Grid,
)

data class SharedHomeCollectionPageUi(
    val section: SharedHomeCollectionSectionUi,
    val layout: HomeSectionPageLayout = section.defaultPageLayout,
)

object SharedHomeCollectionSectionIds {
    const val MixesForYou = app.naviamp.domain.settings.HomeSectionIds.MixesForYou
    const val NavibeatMixes = app.naviamp.domain.settings.HomeSectionIds.NavibeatMixes
}

data class SharedHomeDiscoveryTrackRowUi(
    val id: String,
    val title: String,
    val tracks: List<SharedTrackRowUi>,
)

data class SharedHomeDiscoveryTrackActionRequest(
    val rowId: String,
    val track: SharedTrackRowUi,
    val action: SharedTrackRowAction,
    val artistId: String? = null,
    val artistName: String? = null,
)

data class SharedMixBuilderUi(
    val id: String,
    val title: String,
    val subtitle: String,
    /** Translated title and subtitle; [title] and [subtitle] remain stable English fallbacks. */
    val titleResource: StringResource? = null,
    val subtitleResource: StringResource? = null,
)

data class SharedHomeStationUi(
    val id: String,
    val title: String,
    val subtitle: String,
    /** Title and subtitle in the selected language; [title] and [subtitle] serve surfaces outside composition. */
    val titleLabel: NaviampLabel = NaviampLabel.Resolved(title),
    val subtitleLabel: NaviampLabel = NaviampLabel.Resolved(subtitle),
)

enum class StationRowAction {
    Select,
    Edit,
    Delete,
}

data class StationRowActionRequest(
    val station: SharedMediaItemUi,
    val action: StationRowAction,
)

data class StationRowActionHandlers(
    val onSelect: (SharedMediaItemUi) -> Unit,
    val onEdit: (SharedMediaItemUi) -> Unit,
    val onDelete: (SharedMediaItemUi) -> Unit,
)

fun handleStationRowAction(
    request: StationRowActionRequest,
    handlers: StationRowActionHandlers,
) {
    when (request.action) {
        StationRowAction.Select -> handlers.onSelect(request.station)
        StationRowAction.Edit -> handlers.onEdit(request.station)
        StationRowAction.Delete -> handlers.onDelete(request.station)
    }
}

data class SharedSearchResultsUi(
    val artists: List<SharedMediaItemUi> = emptyList(),
    val albums: List<SharedMediaItemUi> = emptyList(),
    val tracks: List<SharedTrackRowUi> = emptyList(),
) {
    val isEmpty: Boolean
        get() = artists.isEmpty() && albums.isEmpty() && tracks.isEmpty()
}

data class NaviampSearchScreenUi(
    val query: String = "",
    val results: SharedSearchResultsUi = SharedSearchResultsUi(),
    val status: app.naviamp.domain.provider.SearchStatus? = null,
    val searching: Boolean = false,
)

data class NaviampSearchActions(
    val onQueryChanged: (String) -> Unit,
    val onSearch: () -> Unit,
    val onClear: () -> Unit,
)

enum class NaviampLibraryView {
    Artists,
    Albums,
    Songs,
}

data class NaviampLibraryCatalogUi(
    val pendingJump: Char? = null,
    val jumpFailed: Boolean = false,
    val query: String = "",
    /** The loaded rows; of a saved list only those around the visible ones. */
    val items: List<SharedMediaItemUi> = emptyList(),
    /** Where the first of [items] stands in the list. */
    val itemsStart: Int = 0,
    /** The length of the list, also of what is not loaded. */
    val itemsTotal: Int = items.size,
    /** The saved list is being read, so having no items does not mean that the library is empty. */
    val opening: Boolean = false,
    val tracks: List<SharedTrackRowUi> = emptyList(),
    val syncStatus: NaviampLibrarySyncStatusUi = NaviampLibrarySyncStatusUi(),
    /** A query lookup is separate from refreshing the browsable library. */
    val searching: Boolean = false,
    /** Provider-selected matches are authoritative only for this exact query. */
    val resultsQuery: String? = null,
    /** How [items] are sorted. */
    val albumSortOrder: LibraryAlbumSortOrder = LibraryAlbumSortOrder.Title,
    /** Changes after an explicit refresh or another order, which show the first row; automatic loads preserve the viewport. */
    val refreshGeneration: Long = 0L,
    /** What refreshes added to a complete list and the viewer has not seen yet; never a guess. */
    val addedItems: NaviampLibraryAddedItems? = null,
    /** Changes whenever additions are reported, so an automatic refresh never moves the viewport. */
    val addedItemsGeneration: Long = 0L,
) {
    /** The item at a position of the list, or null when it is not loaded. */
    fun itemAt(index: Int): SharedMediaItemUi? = items.getOrNull(index - itemsStart)

    /** Replaces the loaded rows; without [total] they are the whole list. */
    fun withItems(items: List<SharedMediaItemUi>, start: Int = 0, total: Int = items.size): NaviampLibraryCatalogUi =
        copy(items = items, itemsStart = start, itemsTotal = total)
}

/** Added items in list order; [firstIndex] is the position of the first one. */
data class NaviampLibraryAddedItems(val ids: List<String>, val firstIndex: Int) {
    val count: Int get() = ids.size
    val firstId: String get() = ids.first()
}

data class NaviampLibraryScreenUi(
    val selectedView: NaviampLibraryView = NaviampLibraryView.Artists,
    val artists: NaviampLibraryCatalogUi = NaviampLibraryCatalogUi(),
    val albums: NaviampLibraryCatalogUi = NaviampLibraryCatalogUi(),
    val songs: NaviampLibraryCatalogUi = NaviampLibraryCatalogUi(),
    val jumpRequest: NaviampLibraryJumpUi? = null,
    val sourcePicker: NaviampLibrarySourcePickerUi = NaviampLibrarySourcePickerUi(),
) {
    fun catalog(view: NaviampLibraryView): NaviampLibraryCatalogUi = when (view) {
        NaviampLibraryView.Artists -> artists
        NaviampLibraryView.Albums -> albums
        NaviampLibraryView.Songs -> songs
    }

    val selectedCatalog: NaviampLibraryCatalogUi
        get() = catalog(selectedView)
}

data class NaviampLibrarySourcePickerUi(
    val visible: Boolean = false,
    val libraries: List<ConnectionFormMusicFolder> = emptyList(),
    val selectedIds: List<String> = emptyList(),
    val loading: Boolean = false,
    val saving: Boolean = false,
    val errorKind: NaviampLibrarySourcePickerError? = null,
)

enum class NaviampLibrarySourcePickerError {
    ConnectionRequired,
    LoadFailed,
    SaveFailed,
}

data class NaviampLibraryJumpUi(
    val view: NaviampLibraryView,
    val letter: Char,
    val generation: Long,
    /** The position in the list to show. */
    val index: Int,
)

data class NaviampLibraryActions(
    val onViewChanged: (NaviampLibraryView) -> Unit,
    val onQueryChanged: (String) -> Unit,
    val onRefresh: () -> Unit,
    val onLoadMore: () -> Unit,
    /** The first and last position on screen, whenever they change, so that those rows get loaded. */
    val onShowRange: (NaviampLibraryView, Int, Int) -> Unit = { _, _, _ -> },
    val onJumpToLetter: (Char) -> Unit,
    val onAlbumSortOrderChanged: (LibraryAlbumSortOrder) -> Unit = {},
    val onTrackAction: (SharedTrackRowActionRequest) -> Unit,
    val onOpenSourcePicker: () -> Unit = {},
    val onToggleSource: (String) -> Unit = {},
    val onSaveSources: () -> Unit = {},
    val onCancelSources: () -> Unit = {},
    val onRetrySources: () -> Unit = {},
    /** Show or dismiss: clears the report with this generation. */
    val onAddedItemsDismissed: (NaviampLibraryView, Long) -> Unit = { _, _ -> },
    /** Items that are on screen while additions are reported. */
    val onAddedItemsSeen: (NaviampLibraryView, Set<String>) -> Unit = { _, _ -> },
)

data class SharedArtistMixBuilderUi(
    val query: String = "",
    val selectedArtists: List<SharedMediaItemUi> = emptyList(),
    val suggestedArtists: List<SharedMediaItemUi> = emptyList(),
    val status: NaviampLabel? = null,
    val loading: Boolean = false,
)

data class SharedArtistMixBuilderActions(
    val onQueryChanged: (String) -> Unit,
    val onSearch: () -> Unit,
    val onArtistSelected: (SharedMediaItemUi) -> Unit,
    val onArtistRemoved: (SharedMediaItemUi) -> Unit,
    val onReset: () -> Unit,
    val onPlay: () -> Unit,
)

data class SharedAlbumMixBuilderUi(
    val query: String = "",
    val selectedAlbums: List<SharedMediaItemUi> = emptyList(),
    val suggestedAlbums: List<SharedMediaItemUi> = emptyList(),
    val status: NaviampLabel? = null,
    val loading: Boolean = false,
)

data class SharedAlbumMixBuilderActions(
    val onQueryChanged: (String) -> Unit,
    val onSearch: () -> Unit,
    val onAlbumSelected: (SharedMediaItemUi) -> Unit,
    val onAlbumRemoved: (SharedMediaItemUi) -> Unit,
    val onReset: () -> Unit,
    val onPlay: () -> Unit,
)

data class SharedGenreMixBuilderUi(
    val query: String = "",
    val selectedGenres: List<SharedGenreMixItemUi> = emptyList(),
    val suggestedGenres: List<SharedGenreMixItemUi> = emptyList(),
    val treeRows: List<SharedGenreMixTreeRowUi> = emptyList(),
    val unmatchedGenres: List<SharedGenreMixItemUi> = emptyList(),
    val status: NaviampLabel? = null,
    val loading: Boolean = false,
    val initialized: Boolean = false,
    val canBrowseSongs: Boolean = false,
    val songs: List<SharedTrackRowUi> = emptyList(),
    val songsOpened: Boolean = false,
    val songsLoading: Boolean = false,
    val songsFailed: Boolean = false,
    val songsHaveMore: Boolean = false,
)

data class SharedGenreMixBuilderActions(
    val onQueryChanged: (String) -> Unit,
    val onSearch: () -> Unit,
    val onGenreSelected: (SharedGenreMixItemUi) -> Unit,
    val onGenreRemoved: (SharedGenreMixItemUi) -> Unit,
    val onBranchToggled: (String) -> Unit,
    val onBranchSelected: (String) -> Unit,
    val onReset: () -> Unit,
    val onPlay: () -> Unit,
    val onBrowseSongs: () -> Unit = {},
    val onSongSelected: (SharedTrackRowUi) -> Unit = {},
)

data class SharedSonicPathBuilderUi(
    val startQuery: String = "",
    val endQuery: String = "",
    val startTrack: SharedTrackRowUi? = null,
    val endTrack: SharedTrackRowUi? = null,
    val startSuggestions: List<SharedTrackRowUi> = emptyList(),
    val endSuggestions: List<SharedTrackRowUi> = emptyList(),
    val pathTracks: List<SharedTrackRowUi> = emptyList(),
    val count: Int = 25,
    val status: NaviampLabel? = null,
    val loading: Boolean = false,
) {
    val canBuild: Boolean
        get() = startTrack != null && endTrack != null && startTrack.id != endTrack.id

    val hasPath: Boolean
        get() = pathTracks.isNotEmpty()
}

data class NaviampHomeScreenUi(
    val content: SharedHomeUi = SharedHomeUi(),
    val refreshing: Boolean = false,
    val collectionPage: SharedHomeCollectionPageUi? = null,
    val providerDiscovery: SharedProviderDiscoveryUi? = null,
    val samplePlayback: DiscoverySamplePlaybackUi = DiscoverySamplePlaybackUi(),
)

data class SharedProviderDiscoveryUi(
    val providerId: String,
    val feed: app.naviamp.domain.provider.ProviderDiscoveryFeed = app.naviamp.domain.provider.ProviderDiscoveryFeed(),
    val loading: Boolean = false,
    val artistDetail: SharedProviderDiscoveryArtistUi? = null,
    val browser: app.naviamp.domain.provider.DiscoveryBrowserState? = null,
    val artistPage: Boolean = false,
    val artistBackStack: List<SharedProviderDiscoveryArtistUi> = emptyList(),
    val releasePage: SharedDiscoveryReleaseUi? = null,
    val sourceId: String? = null,
    val originRoute: SharedRoute? = null,
    val sourceGeneration: Long = 0,
    val requestsOpen: Boolean = false,
    val acquisitions: List<app.naviamp.domain.provider.DiscoveryAcquisitionRecord> = emptyList(),
    val requestActivity: app.naviamp.domain.provider.ProviderDiscoveryActivities = app.naviamp.domain.provider.ProviderDiscoveryActivities(),
    val requestsLoading: Boolean = false,
    val requestsStatus: app.naviamp.domain.provider.ProviderDiscoveryStatus? = null,
    val contextQuery: String? = null,
    val isCompanion: Boolean = false,
    /** The library artist page these discovery pages were opened from; Back returns to it. */
    val origin: SharedDiscoveryOriginUi? = null,
    /** True while a discovery page opened from a library detail page shows above that page. */
    val aboveDetail: Boolean = false,
)

data class SharedDiscoveryOriginUi(val route: SharedRoute, val artist: SharedMediaItemUi)

/** Whether any discovery destination is open, visible or not. */
val SharedProviderDiscoveryUi.pageOpen: Boolean
    get() = requestsOpen || (artistPage && artistDetail != null) || browser != null

/** Library detail pages normally show above the selected route; discovery opened from one covers it. */
fun NaviampAppShellUiState.discoveryCoversDetail(): Boolean =
    shellChrome.selectedRoute == SharedRoute.Home &&
        home.providerDiscovery?.let { it.aboveDetail && it.pageOpen } == true

internal fun NaviampAppShellUiState.withoutCoveredDetails(): NaviampAppShellUiState =
    if (!discoveryCoversDetail()) this else copy(albumDetail = NaviampAlbumDetailScreenUi(),
        artistDetail = NaviampArtistDetailScreenUi(), playlistDetail = NaviampPlaylistDetailScreenUi())

data class SharedDiscoveryReleaseUi(
    val release: app.naviamp.domain.provider.ProviderDiscoveryRelease,
    val loading: Boolean = true,
    val result: app.naviamp.domain.provider.ProviderDiscoveryReleaseDetails? = null,
    val tracksLoading: Boolean = true,
    val tracks: app.naviamp.domain.provider.ProviderDiscoveryReleaseTracks? = null,
    val ownershipLoading: Boolean = true,
    val ownership: app.naviamp.domain.provider.ProviderDiscoveryReleaseOwnership? = null,
    val requestContext: app.naviamp.domain.provider.ProviderDiscoveryReleaseContext? = null,
)

data class DiscoverySamplePlaybackUi(val trackId: String? = null, val playing: Boolean = false,
    val canToggle: Boolean = true, val failed: Boolean = false)

data class SharedProviderDiscoveryArtistUi(
    val artist: app.naviamp.domain.provider.ProviderDiscoveryArtist,
    val loading: Boolean = true,
    val status: app.naviamp.domain.provider.ProviderDiscoveryStatus = app.naviamp.domain.provider.ProviderDiscoveryStatus.Ready,
    val details: app.naviamp.domain.provider.ProviderDiscoveryArtistDetails? = null,
    val savingFeedback: Boolean = false,
    val feedbackFailed: Boolean = false,
    val actionBusy: Boolean = false,
    val samples: List<app.naviamp.domain.provider.ProviderDiscoverySample> = emptyList(),
    val samplesStatus: app.naviamp.domain.provider.ProviderDiscoveryStatus? = null,
    val samplesLoading: Boolean = false,
    val operationStatus: app.naviamp.domain.provider.ProviderDiscoveryOperationStatus? = null,
    val blockedActions: Set<app.naviamp.domain.provider.ProviderDiscoveryAction> = emptySet(),
    val pendingAction: app.naviamp.domain.provider.ProviderDiscoveryAction? = null,
    val requestOperations: Map<app.naviamp.domain.provider.ProviderDiscoveryAction, app.naviamp.domain.provider.ProviderDiscoveryOperation> = emptyMap(),
    val acquisitions: Map<app.naviamp.domain.provider.ProviderDiscoveryAction, app.naviamp.domain.provider.DiscoveryAcquisitionRecord> = emptyMap(),
    val similar: app.naviamp.domain.provider.ProviderDiscoverySimilarArtists? = null,
    val similarLoading: Boolean = false,
    val firstVisibleItem: Int = 0,
    val firstVisibleOffset: Int = 0,
    val releaseSection: app.naviamp.domain.media.AlbumReleaseSection? = null,
)

data class NaviampHomeActions(
    val onRefresh: () -> Unit,
    val onRecentRadioSelected: (SharedMediaItemUi) -> Unit,
    val onInternetRadioStationSelected: (SharedMediaItemUi) -> Unit,
    val onMixBuilderSelected: (SharedMixBuilderUi) -> Unit,
    val onStationSelected: (SharedHomeStationUi) -> Unit,
    val onSonicDiscoveryTrackAction: (SharedHomeDiscoveryTrackActionRequest) -> Unit,
    val onRecentlyPlayedTrackAction: (SharedTrackRowActionRequest) -> Unit,
    val onCollectionSelected: (String) -> Unit,
    val onCollectionBack: () -> Unit,
    val onCollectionPageLayoutChanged: (String, HomeSectionPageLayout) -> Unit,
    val onFavoriteArtistSortChanged: (app.naviamp.domain.settings.FavoriteArtistSort) -> Unit = {},
    val onDiscoveryArtistSelected: (String) -> Unit = {},
    val onDiscoveryArtistDetails: (String) -> Unit = {},
    val onDiscoveryArtistDismiss: () -> Unit = {},
    val onDiscoveryFeedback: (String, app.naviamp.domain.provider.ProviderDiscoveryFeedbackAction) -> Unit = { _, _ -> },
    val onDiscoveryLibraryArtist: (String) -> Unit = {},
    val onDiscoveryAction: (String, app.naviamp.domain.provider.ProviderDiscoveryAction) -> Unit = { _, _ -> },
    val onDiscoveryRelease: (String) -> Unit = {},
    val onDiscoveryLibraryRelease: (String?, Long, String) -> Unit = { _, _, _ -> },
    val onDiscoveryReleaseAction: (String?, Long, String, app.naviamp.domain.provider.ProviderDiscoveryAction) -> Unit = { _, _, _, _ -> },
    val onDiscoveryViewport: (Int, Int, app.naviamp.domain.media.AlbumReleaseSection?) -> Unit = { _, _, _ -> },
    val onDiscoveryBrowse: (app.naviamp.domain.provider.DiscoveryBrowseAction) -> Unit = {},
    val onDiscoveryRequests: () -> Unit = {},
    val onDiscoveryRequestsDismiss: () -> Unit = {},
    val onDiscoveryRequestsRefresh: () -> Unit = {},
    val onDiscoveryRequestSelected: (String?, Long, String) -> Unit = { _, _, _ -> },
    val onDiscoveryRequestsExternal: (String?, Long) -> Unit = { _, _ -> },
)

data class NaviampMediaActions(
    val onTrackAction: (SharedTrackRowActionRequest) -> Unit,
    val onMediaItemAction: (NaviampMediaItemActionRequest) -> Unit,
)

data class NaviampMediaCapabilities(
    val album: NaviampAlbumMediaCapabilities,
    val artist: NaviampArtistMediaCapabilities,
    val playlist: NaviampPlaylistMediaCapabilities,
)

data class NaviampAlbumMediaCapabilities(
    val canStartRadio: Boolean,
    val canDownload: Boolean,
    val canAddToQueue: Boolean,
    val canAddToPlaylist: Boolean,
    val canToggleFavorite: Boolean,
)

data class NaviampArtistMediaCapabilities(
    val canStartRadio: Boolean,
    val canFindSimilar: Boolean,
    val canAddToQueue: Boolean,
    val canAddToPlaylist: Boolean,
    val canToggleFavorite: Boolean,
)

data class NaviampPlaylistMediaCapabilities(
    val canDownload: Boolean,
    val canKeepDownloaded: Boolean,
    val canAddToQueue: Boolean,
    val canAddToPlaylist: Boolean,
    val canRename: Boolean,
    val canEditSmartPlaylist: Boolean,
    val canDelete: Boolean,
)

val NaviampSharedMediaCapabilities = NaviampMediaCapabilities(
    album = NaviampAlbumMediaCapabilities(
        canStartRadio = true,
        canDownload = true,
        canAddToQueue = true,
        canAddToPlaylist = true,
        canToggleFavorite = true,
    ),
    artist = NaviampArtistMediaCapabilities(
        canStartRadio = true,
        canFindSimilar = true,
        canAddToQueue = true,
        canAddToPlaylist = true,
        canToggleFavorite = true,
    ),
    playlist = NaviampPlaylistMediaCapabilities(
        canDownload = true,
        canKeepDownloaded = true,
        canAddToQueue = true,
        canAddToPlaylist = true,
        canRename = true,
        canEditSmartPlaylist = true,
        canDelete = true,
    ),
)

data class NaviampShellNavigationActions(
    val onRouteSelected: (SharedRoute) -> Unit,
    val onOpenNowPlaying: () -> Unit,
    val onCloseNowPlaying: () -> Unit,
    val onPlayerDockedChanged: (Boolean) -> Unit = {},
)

data class NaviampShellChromeUi(
    val selectedRoute: SharedRoute = SharedRoute.Home,
    val nowPlayingOpen: Boolean = false,
    val playerDocked: Boolean = false,
    val supportsDownloads: Boolean = false,
    val supportsApplicationUpdates: Boolean = false,
    val selectedVisualizer: NaviampVisualizer = NaviampVisualizer.AudioSphere,
)

data class NaviampAppShellUiState(
    val capabilities: NaviampShellCapabilitiesUi = NaviampShellCapabilitiesUi(),
    val connectionSettings: NaviampConnectionSettingsUi = NaviampConnectionSettingsUi(),
    val general: NaviampGeneralSettingsUi = NaviampGeneralSettingsUi(),
    val playback: NaviampPlaybackSettingsUi = NaviampPlaybackSettingsUi(),
    val cache: NaviampCacheSettingsUi = NaviampCacheSettingsUi(),
    val shellChrome: NaviampShellChromeUi = NaviampShellChromeUi(),
    val search: NaviampSearchScreenUi = NaviampSearchScreenUi(),
    val home: NaviampHomeScreenUi = NaviampHomeScreenUi(),
    val artistMixBuilder: SharedArtistMixBuilderUi = SharedArtistMixBuilderUi(),
    val albumMixBuilder: SharedAlbumMixBuilderUi = SharedAlbumMixBuilderUi(),
    val genreMixBuilder: SharedGenreMixBuilderUi = SharedGenreMixBuilderUi(),
    val sonicPathBuilder: SharedSonicPathBuilderUi = SharedSonicPathBuilderUi(),
    val sonicMixBuilder: SharedSonicMixBuilderUi = SharedSonicMixBuilderUi(),
    val library: NaviampLibraryScreenUi = NaviampLibraryScreenUi(),
    val downloads: NaviampDownloadsScreenUi = NaviampDownloadsScreenUi(),
    val playlists: NaviampPlaylistsScreenUi = NaviampPlaylistsScreenUi(),
    val playlistChoices: List<NaviampPlaylistChoiceUi> = emptyList(),
    val radio: NaviampInternetRadioScreenUi = NaviampInternetRadioScreenUi(),
    val albumDetail: NaviampAlbumDetailScreenUi = NaviampAlbumDetailScreenUi(),
    val artistDetail: NaviampArtistDetailScreenUi = NaviampArtistDetailScreenUi(),
    val playlistDetail: NaviampPlaylistDetailScreenUi = NaviampPlaylistDetailScreenUi(),
    val nowPlaying: NowPlayingUi? = null,
    val connect: NaviampConnectSettingsUi = NaviampConnectSettingsUi(),
    val playlistMembership: NaviampTrackPlaylistMembershipUi? = null,
    val debugLog: NaviampDebugLogSummaryUi = NaviampDebugLogSummaryUi(),
)

data class NaviampAppShellActions(
    val navigationActions: NaviampShellNavigationActions,
    val connectionActions: NaviampConnectionSettingsActions,
    val valueActions: NaviampSettingsValueActions,
    val maintenanceActions: NaviampSettingsMaintenanceActions,
    val searchActions: NaviampSearchActions,
    val artistMixActions: SharedArtistMixBuilderActions,
    val albumMixActions: SharedAlbumMixBuilderActions,
    val genreMixActions: SharedGenreMixBuilderActions,
    val sonicPathActions: SharedSonicPathBuilderActions,
    val sonicMixActions: SharedSonicMixBuilderActions,
    val downloadsActions: NaviampDownloadsActions,
    val libraryActions: NaviampLibraryActions,
    val playlistsActions: NaviampPlaylistsActions,
    val radioActions: NaviampInternetRadioActions,
    val albumDetailActions: NaviampAlbumDetailActions,
    val artistDetailActions: NaviampArtistDetailActions,
    val playlistDetailActions: NaviampPlaylistDetailActions,
    val homeActions: NaviampHomeActions,
    val mediaActions: NaviampMediaActions,
    val nowPlayingActions: NaviampNowPlayingActions,
    val connectActions: NaviampConnectSettingsActions? = null,
)

data class SharedSonicPathBuilderActions(
    val onStartQueryChanged: (String) -> Unit,
    val onEndQueryChanged: (String) -> Unit,
    val onStartSearch: () -> Unit,
    val onEndSearch: () -> Unit,
    val onStartTrackSelected: (SharedTrackRowUi) -> Unit,
    val onEndTrackSelected: (SharedTrackRowUi) -> Unit,
    val onStartTrackCleared: () -> Unit,
    val onEndTrackCleared: () -> Unit,
    val onCountChanged: (Int) -> Unit,
    val onBuild: () -> Unit,
    val onReset: () -> Unit,
    val onPlay: () -> Unit,
    val onAddToQueue: () -> Unit,
    val onSaveAsPlaylist: (String) -> Unit,
)

data class SharedSonicMixBuilderUi(
    val query: String = "",
    val selectedTracks: List<SharedTrackRowUi> = emptyList(),
    val suggestedTracks: List<SharedTrackRowUi> = emptyList(),
    val mixTracks: List<SharedTrackRowUi> = emptyList(),
    val targetLength: Int = 50,
    val bias: SharedSonicMixBiasUi = SharedSonicMixBiasUi.Balanced,
    val includeSeeds: Boolean = false,
    val status: NaviampLabel? = null,
    val loading: Boolean = false,
) {
    val canBuild: Boolean
        get() = selectedTracks.size >= 2

    val hasMix: Boolean
        get() = mixTracks.isNotEmpty()
}

data class SharedSonicMixBuilderActions(
    val onQueryChanged: (String) -> Unit,
    val onSearch: () -> Unit,
    val onTrackSelected: (SharedTrackRowUi) -> Unit,
    val onTrackRemoved: (SharedTrackRowUi) -> Unit,
    val onTargetLengthChanged: (Int) -> Unit,
    val onBiasChanged: (SharedSonicMixBiasUi) -> Unit,
    val onIncludeSeedsChanged: (Boolean) -> Unit,
    val onBuild: () -> Unit,
    val onReset: () -> Unit,
    val onPlay: () -> Unit,
    val onAddToQueue: () -> Unit,
    val onSaveAsPlaylist: (String) -> Unit,
)

enum class SharedSonicMixBiasUi(val label: String) {
    Balanced("Balanced"),
    Favorites("Favorites"),
    Unplayed("Unplayed"),
    Recent("Recent"),
}

data class SharedGenreMixItemUi(
    val id: String,
    val title: String,
    val albumCount: Int? = null,
    val trackCount: Int? = null,
)

data class SharedGenreMixTreeRowUi(
    val ontologyId: String,
    val title: String,
    /** Provider genre names the group covers; shown when it is not a multi-genre group. */
    val providerGenreNames: List<String> = emptyList(),
    val trackCount: Int? = null,
    val albumCount: Int? = null,
    val depth: Int,
    val expandable: Boolean,
    val expanded: Boolean,
    val selectableGenreCount: Int = 0,
    val selectedGenreCount: Int = 0,
    val selected: Boolean = false,
)

data class NaviampPlaylistMembershipRowUi(
    val playlist: NaviampPlaylistChoiceUi,
    val selected: Boolean,
    val originallySelected: Boolean,
    val failed: Boolean = false,
    val ruleBased: Boolean = false,
)

data class NaviampTrackPlaylistMembershipUi(
    val trackId: String,
    val trackTitle: String,
    val loadingFailed: Boolean = false,
    val creationFailed: Boolean = false,
    val rows: List<NaviampPlaylistMembershipRowUi> = emptyList(),
    val loading: Boolean = false,
    /** Saved memberships are shown and usable while the server copy is checked for changes. */
    val refreshing: Boolean = false,
    val saving: Boolean = false,
    val unavailable: Boolean = false,
    /** Unavailable because the session is offline; the editor asks the user to reconnect. */
    val offline: Boolean = false,
    val saved: Boolean = false,
    val truncated: Boolean = false,
)

data class NowPlayingUi(
    val id: String = "",
    val albumId: String? = null,
    val title: String,
    val subtitle: String,
    /** The artist line in the selected language, such as "Internet radio", shown instead of [subtitle] when set. */
    val subtitleLabel: NaviampLabel? = null,
    /** No track is queued; the UI shows its placeholders in place of [title] and [subtitle]. */
    val queueEmpty: Boolean = false,
    val artistCredits: List<SharedArtistCreditUi> = emptyList(),
    /** Text a remote output reports for its state; local playback publishes [playbackState] instead. */
    val stateLabel: String = "",
    val playbackState: app.naviamp.domain.playback.PlaybackState? = null,
    val queueContext: NowPlayingQueueContextUi? = null,
    val remoteOutputDeviceName: String? = null,
    val castAvailable: Boolean = false,
    val castSelected: Boolean = false,
    /** The "Play on" picker lists trusted Connect devices, so the cast button shows even without Cast. */
    val connectOutputsAvailable: Boolean = false,
    val playbackOutputs: List<NaviampPlaybackOutputUi> = emptyList(),
    val coverArtUrl: String? = null,
    val trackCoverArtUrl: String? = coverArtUrl,
    val albumCoverArtUrl: String? = null,
    val isLive: Boolean = false,
    val albumLine: String = "",
    val albumTitle: String = "",
    val albumYear: Int? = null,
    val albumReleaseYear: Int? = albumYear,
    val albumOriginalReleaseYear: Int? = null,
    val audioInfo: String = "",
    val waveform: AudioWaveform? = null,
    val visualizerFrame: PlaybackVisualizerFrame? = null,
    val bpm: Int? = null,
    val visualizerAvailable: Boolean = false,
    val visualizerVisible: Boolean = false,
    val positionSeconds: Double? = null,
    val durationSeconds: Double? = null,
    val volumePercent: Int = 100,
    val isPlaying: Boolean = false,
    val isPaused: Boolean = false,
    val canPlayPause: Boolean = true,
    val canSeek: Boolean = true,
    val canChangeVolume: Boolean = true,
    val hasPrevious: Boolean = false,
    val hasNext: Boolean = false,
    val shuffleEnabled: Boolean = false,
    val shuffleActive: Boolean = false,
    val repeatMode: NaviampRepeatMode = NaviampRepeatMode.Off,
    val canRepeat: Boolean = false,
    val canStartRadio: Boolean = false,
    val canAddToPlaylist: Boolean = false,
    val canSaveQueueAsPlaylist: Boolean = false,
    val sleepTimer: NaviampSleepTimerUi = NaviampSleepTimerUi(),
    val favoriteActive: Boolean = false,
    val canFavorite: Boolean = false,
    val userRating: Int? = null,
    val canRate: Boolean = false,
    val lyricsAvailable: Boolean = false,
    val lyricsVisible: Boolean = false,
    val lyricsStatus: NaviampLabel? = null,
    val lyricsOffsetMillis: Int = 0,
    val lyricsLines: List<NaviampLyricLineUi> = emptyList(),
    val lyricsAvailableTiming: app.naviamp.domain.lyrics.LyricsTiming? = null,
    val lyricsDisplayTiming: app.naviamp.domain.lyrics.LyricsTiming? = null,
    val menuEnabled: Boolean = false,
    val detailSections: List<NaviampDetailSectionUi> = emptyList(),
    val streamDetailSections: List<NaviampStreamDetailSection> = emptyList(),
    val playlistChoices: List<NaviampPlaylistChoiceUi> = emptyList(),
    val useInlinePlaylistPicker: Boolean = true,
    val playlistActionStatus: NaviampLabel? = null,
    val queueCurrentIndex: Int? = null,
    val queueSnapshot: app.naviamp.domain.queue.PlaybackQueue? = null,
    val queueManagementActionsOnly: Boolean = false,
    /** Enabled only by a session that routes membership commands to its active source. */
    val canEditPlaylistMembership: Boolean = false,
    val backTo: List<NaviampNowPlayingItemUi> = emptyList(),
    val upNext: List<NaviampNowPlayingItemUi> = emptyList(),
    val related: List<NaviampNowPlayingItemUi> = emptyList(),
    val relatedTabLabel: NaviampLabel = naviampLabel(Res.string.now_playing_related_tab),
    val relatedEmptyLabel: NaviampLabel = naviampLabel(Res.string.now_playing_related_empty),
    val radioStations: List<NaviampNowPlayingItemUi> = emptyList(),
    val radioDjs: List<RadioDjPreset> = emptyList(),
    val activeRadioDjId: String? = null,
    val aurralSourceId: String? = null,
    val aurralRadioMetadata: String? = null,
)

data class NowPlayingQueueContextUi(
    val source: app.naviamp.domain.playback.PlaybackProfileTargetType,
    val name: String,
)

fun nowPlayingQueueContext(
    source: app.naviamp.domain.playback.PlaybackProfileTargetType,
    label: String?,
    targetId: String,
    groupId: String,
): NowPlayingQueueContextUi? = label?.trim()
    ?.takeIf { it.isNotEmpty() && it != targetId.trim() && it != groupId.trim() }
    ?.let { NowPlayingQueueContextUi(source, it) }

data class NaviampPlaybackOutputUi(
    val deviceId: String?,
    val displayName: String,
    val selected: Boolean,
    val available: Boolean = true,
)

data class NaviampCastOutputUi(
    val available: Boolean = false,
    val selectedTargetName: String? = null,
    val selected: Boolean = false,
    val playbackActive: Boolean = false,
    val unavailable: Boolean = false,
)

data class NaviampSleepTimerUi(
    val active: Boolean = false,
    val label: NaviampLabel = naviampLabel(Res.string.action_sleep_timer),
)

data class NaviampConnectionCapabilitiesUi(
    val insecureServerVerification: Boolean = false,
    val customServerCertificates: Boolean = false,
    val clientCertificates: Boolean = false,
)

data class NaviampShellConnectionUi(
    val status: app.naviamp.domain.source.NaviampConnectionStatus? = null,
    val statusIsError: Boolean = false,
    val serverVersion: String? = null,
    val connected: Boolean = false,
    /** Counts failures; the same message failing again still brings the editor's error into view. */
    val errorOccurrence: Long = 0L,
    val editingConnection: Boolean = false,
    val editingSavedConnection: Boolean = false,
    val restoringConnection: Boolean = false,
    val isConnecting: Boolean = false,
    val form: ConnectionFormState = ConnectionFormState(),
    val availableMusicFolders: List<ConnectionFormMusicFolder> = emptyList(),
    val musicFoldersLoadFailed: Boolean = false,
    val savedConnections: List<NaviampSavedConnectionUi> = emptyList(),
    val hasSavedConnection: Boolean = false,
    val saveWithoutReconnect: Boolean = false,
    val offline: Boolean = false,
)

data class NaviampConnectionSettingsUi(
    val connection: NaviampShellConnectionUi = NaviampShellConnectionUi(),
    val capabilities: NaviampConnectionCapabilitiesUi = NaviampConnectionCapabilitiesUi(),
    val currentSourceId: String? = null,
    val accountSwitcher: NaviampAccountSwitcherUi = NaviampAccountSwitcherUi(),
    val accountSelectionGeneration: Long = 0L,
    /** The deletion the user is asked to confirm, with what it will remove. */
    val pendingDeletion: NaviampServerDeletionUi? = null,
    /** The saved sources being deleted right now, under every folder selection of their server. */
    val deletingSourceIds: Set<String> = emptySet(),
) {
    /** Its row may be gone from storage before the deletion ends, and saving anything for it would then fail. */
    val deletingCurrentSource: Boolean get() = currentSourceId in deletingSourceIds

    /** The current source, unless it is being deleted. */
    val writableSourceId: String? get() = currentSourceId.takeUnless { deletingCurrentSource }
}

data class NaviampServerDeletionUi(
    val connection: NaviampSavedConnectionUi,
    val downloadCount: Long,
    val downloadBytes: Long,
    val unsentChangeCount: Long,
)

enum class NaviampAccountSwitcherError { ConnectionFailed }

/** Transient shared account workflow; saved identities and credentials keep their existing owners. */
data class NaviampAccountSwitcherUi(
    val visible: Boolean = false,
    val addingAccount: Boolean = false,
    val connecting: Boolean = false,
    val switchingConnectionId: String? = null,
    val error: NaviampAccountSwitcherError? = null,
)

data class NaviampConnectionSettingsActions(
    val onFormChanged: (ConnectionFormState) -> Unit,
    val onConnect: () -> Unit,
    val onEditCurrentConnection: () -> Unit,
    val onNewConnection: () -> Unit,
    val onEditConnection: (NaviampSavedConnectionUi) -> Unit,
    val onRequestDeleteConnection: (NaviampSavedConnectionUi) -> Unit,
    val onCancelDeleteConnection: () -> Unit,
    val onDeleteConnection: (NaviampSavedConnectionUi) -> Unit,
    val onConnectSavedConnection: (NaviampSavedConnectionUi) -> Unit,
    val onCancelConnectionForm: () -> Unit,
    val onOpenAccounts: () -> Unit = {},
    val onCloseAccounts: () -> Unit = {},
    val onSwitchAccount: (NaviampSavedConnectionUi) -> Unit = {},
    val onAddAccount: () -> Unit = {},
    val onChooseServerCertificate: (() -> Unit)? = null,
    val onChooseCompanionServerCertificate: (() -> Unit)? = null,
    val onChooseCompanionClientCertificate: (() -> Unit)? = null,
    val onChooseClientCertificate: (() -> Unit)? = null,
) {
    fun updateForm(
        current: ConnectionFormState,
        transform: (ConnectionFormState) -> ConnectionFormState,
    ) {
        onFormChanged(transform(current))
    }
}

data class NaviampSettingsSyncUi(
    val directoryPath: String? = null,
    val autoExportEnabled: Boolean = false,
    val status: NaviampLabel? = null,
    val available: Boolean = false,
    /** The saved settings location can no longer be reached and must be chosen again. */
    val locationNeedsReselection: Boolean = false,
)

data class NaviampSettingsSyncActions(
    val onDirectoryChanged: (String?) -> Unit,
    val onDirectorySelectedForImport: (String) -> Unit,
    val onAutoExportChanged: (Boolean) -> Unit,
    val onExport: () -> Unit,
    val onImport: () -> Unit,
    val onImportFile: (() -> Unit)? = null,
    val onChooseFolder: (() -> Unit)? = null,
    val onImportFolder: (() -> Unit)? = null,
    val onExportFolder: (() -> Unit)? = null,
)

data class NaviampSettingsValueActions(
    val onInterfaceSettingsChanged: (InterfaceSettings) -> Unit,
    val onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
    val onPlaybackSettingsChangedAndRedownload: (PlaybackSettings) -> Unit,
    val onCacheSettingsChanged: (CacheSettings) -> Unit,
    val onDownloadLocationChanged: (NaviampStorageLocationUi) -> Unit,
    val onAudioCacheLocationChanged: (NaviampStorageLocationUi) -> Unit,
)

data class NaviampSettingsMaintenanceActions(
    val onOpenStatsForNerds: () -> Unit,
    val onClearCache: () -> Unit,
    val onClearLibrary: () -> Unit,
    val onRefreshLibrary: () -> Unit,
    val onResetDatabase: () -> Unit,
    val onTestSimilarity: () -> Unit = {},
    val onCategoryRequestShown: () -> Unit = {},
    val onOpenDebugReport: () -> Unit = {},
    val onClearDebugLog: () -> Unit = {},
)

data class NaviampGeneralSettingsUi(
    val interfaceSettings: InterfaceSettings = InterfaceSettings(),
    val about: NaviampAboutUi = NaviampAboutUi(),
    val globalShortcutStatuses: Map<GlobalShortcutAction, GlobalShortcutRegistrationUi> = emptyMap(),
    /** A Settings page another screen asked to open; Settings reports it shown so it opens once. */
    val categoryRequest: NaviampSettingsRequest? = null,
    /** The action on local data that is running, by its setting; no other can start until it ends. */
    val runningMaintenance: NaviampSettingId? = null,
)

/** Asks Settings to open [category], pointing out [setting] when there is one. */
data class NaviampSettingsRequest(
    val category: NaviampSettingsCategory,
    val setting: NaviampSettingId? = null,
)

enum class GlobalShortcutRegistrationState { Registered, Conflict, Unavailable }

data class GlobalShortcutRegistrationUi(
    val state: GlobalShortcutRegistrationState,
    val detail: String = "",
)

data class NaviampPlaybackSettingsUi(
    val settings: PlaybackSettings = PlaybackSettings(),
    val replayGainAvailable: Boolean = false,
    val gaplessAvailable: Boolean = true,
    val crossfadeAvailable: Boolean = false,
    val stereoDownmixAvailable: Boolean = true,
    val resumeOnOutputReconnectAvailable: Boolean = false,
    val equalizerAvailable: Boolean = false,
    val audioOutputDeviceSelectionAvailable: Boolean = false,
    val audioOutputDevices: List<AudioOutputDevice> = emptyList(),
    val sonicSimilarityAvailable: Boolean = false,
    val softwareVolumeControlAvailable: Boolean = true,
    val hoverTooltipsAvailable: Boolean = false,
    val showMobileNetworkQuality: Boolean = false,
    val downloadBytes: Long = 0L,
    val similarityTest: NaviampSimilarityTestUi = NaviampSimilarityTestUi(),
    val radioDiagnostics: app.naviamp.domain.radio.RadioBuildDiagnostics? = null,
    val similarityDiagnosticsAvailable: Boolean = false,
)

data class NaviampCacheSettingsUi(
    val settings: CacheSettings = CacheSettings(),
    val diagnostics: NaviampDiagnosticsUi = NaviampDiagnosticsUi(),
    val downloadsDiagnostics: NaviampDiagnosticsUi = NaviampDiagnosticsUi(),
    val audioCacheDiagnostics: NaviampDiagnosticsUi = NaviampDiagnosticsUi(),
    val fileSelectionAvailable: Boolean = false,
    val downloadLocations: List<NaviampStorageLocationUi> = emptyList(),
    val audioCacheLocations: List<NaviampStorageLocationUi> = emptyList(),
    val selectedDownloadLocationId: String? = null,
    val selectedAudioCacheLocationId: String? = null,
)

data class NaviampShellCapabilitiesUi(
    val replayGain: Boolean = false,
    val gapless: Boolean = true,
    val crossfade: Boolean = false,
    val stereoDownmix: Boolean = true,
    val resumeOnOutputReconnect: Boolean = false,
    val equalizer: Boolean = false,
    val sonicSimilarity: Boolean = false,
    val softwareVolumeControl: Boolean = true,
    val hoverTooltips: Boolean = false,
    val downloads: Boolean = false,
    val settingsImportExport: Boolean = false,
    val applicationUpdates: Boolean = false,
    val fileSelection: Boolean = false,
    val showMobileNetworkQuality: Boolean = false,
    val desktopShortcutPlatform: DesktopShortcutPlatform? = null,
    val connection: NaviampConnectionCapabilitiesUi = NaviampConnectionCapabilitiesUi(),
)

fun NaviampShellConnectionUi.toConnectionSettingsUi(
    capabilities: NaviampShellCapabilitiesUi,
    currentSourceId: String? = null,
): NaviampConnectionSettingsUi =
    NaviampConnectionSettingsUi(
        connection = this,
        capabilities = capabilities.connection,
        currentSourceId = currentSourceId,
    )

fun settingsSyncUi(
    directoryPath: String?,
    autoExportEnabled: Boolean,
    status: NaviampLabel?,
    capabilities: NaviampShellCapabilitiesUi,
): NaviampSettingsSyncUi =
    NaviampSettingsSyncUi(
        directoryPath = directoryPath,
        autoExportEnabled = autoExportEnabled,
        status = status,
        available = capabilities.settingsImportExport && capabilities.fileSelection,
    )

fun InterfaceSettings.toGeneralSettingsUi(
    about: NaviampAboutUi,
): NaviampGeneralSettingsUi =
    NaviampGeneralSettingsUi(
        interfaceSettings = this,
        about = about,
    )

fun PlaybackSettings.toPlaybackSettingsUi(
    capabilities: NaviampShellCapabilitiesUi,
    audioOutputDeviceSelectionAvailable: Boolean = false,
    audioOutputDevices: List<AudioOutputDevice> = emptyList(),
    downloadBytes: Long = 0L,
): NaviampPlaybackSettingsUi =
    NaviampPlaybackSettingsUi(
        settings = this,
        replayGainAvailable = capabilities.replayGain,
        gaplessAvailable = capabilities.gapless,
        crossfadeAvailable = capabilities.crossfade,
        stereoDownmixAvailable = capabilities.stereoDownmix,
        resumeOnOutputReconnectAvailable = capabilities.resumeOnOutputReconnect,
        equalizerAvailable = capabilities.equalizer,
        audioOutputDeviceSelectionAvailable = audioOutputDeviceSelectionAvailable,
        audioOutputDevices = audioOutputDevices,
        sonicSimilarityAvailable = capabilities.sonicSimilarity,
        softwareVolumeControlAvailable = capabilities.softwareVolumeControl,
        hoverTooltipsAvailable = capabilities.hoverTooltips,
        showMobileNetworkQuality = capabilities.showMobileNetworkQuality,
        downloadBytes = downloadBytes,
    )

fun CacheSettings.toCacheSettingsUi(
    stats: StorageCacheStats,
    capabilities: NaviampShellCapabilitiesUi,
): NaviampCacheSettingsUi =
    NaviampCacheSettingsUi(
        settings = this,
        downloadsDiagnostics = NaviampDiagnosticsUi(
            sections = listOf(
                NaviampDiagnosticsSectionUi(
                    title = "Storage",
                    rows = listOf(
                        "Audio cache" to stats.audioBytes.storageBytesLabel(),
                        "Downloads" to stats.downloadBytes.storageBytesLabel(),
                        "Images" to stats.imageBytes.storageBytesLabel(),
                    ),
                ),
            ),
        ),
        audioCacheDiagnostics = NaviampDiagnosticsUi(
            sections = listOf(
                NaviampDiagnosticsSectionUi(
                    title = "Storage",
                    rows = listOf("Audio cache" to stats.audioBytes.storageBytesLabel()),
                ),
            ),
        ),
        fileSelectionAvailable = capabilities.fileSelection,
    )

data class NaviampLyricLineUi(
    val startMillis: Long?,
    val text: String,
    val endMillis: Long? = null,
    val agentId: String? = null,
    val cues: List<NaviampLyricCueUi> = emptyList(),
)

data class NaviampLyricCueUi(
    val startMillis: Long?,
    val endMillis: Long?,
    val text: String,
    val byteStart: Int? = null,
    val byteEnd: Int? = null,
)

data class NaviampDetailSectionUi(
    val title: String,
    val rows: List<Pair<String, String>>,
)

data class NaviampPlaylistChoiceUi(
    val id: String,
    val name: String,
    val trackCount: Int? = null,
)

enum class SharedRoute(val label: StringResource, val icon: ImageVector) {
    Home(Res.string.home_music_title, NaviampIcons.Home),
    Playlists(Res.string.playlists_title, NaviampIcons.Playlist),
    Library(Res.string.library_title, NaviampIcons.Library),
    Search(Res.string.search_title, NaviampIcons.Search),
    ArtistMix(Res.string.nav_artist_mix, NaviampTransportIcons.Radio),
    AlbumMix(Res.string.nav_album_mix, NaviampTransportIcons.Radio),
    GenreMix(Res.string.nav_genre_mix, NaviampTransportIcons.Radio),
    SonicPath(Res.string.sonic_path_title, NaviampIcons.Brain),
    SonicMix(Res.string.nav_sonic_mix, NaviampIcons.Brain),
    Radio(Res.string.settings_experience_related_tracks_title, NaviampIcons.InternetRadio),
    Downloads(Res.string.downloads_offline_title, NaviampIcons.Downloads),
    Settings(Res.string.nav_settings, NaviampIcons.Settings),
}

data class NaviampLibrarySyncStatusUi(
    val message: NaviampLibraryStatus? = null,
    val isSyncing: Boolean = false,
    val albumIndexCount: Int? = null,
    val albumIndexFailed: Boolean = false,
)

enum class SharedPlaylistSortMode(val label: String, val labelResource: StringResource) {
    Alphabetical("A-Z", Res.string.playlists_sort_alphabetical),
    RecentlyPlayed("Recent", Res.string.mix_bias_recent),
}
