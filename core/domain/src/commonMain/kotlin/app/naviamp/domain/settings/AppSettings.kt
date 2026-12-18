package app.naviamp.domain.settings

import app.naviamp.domain.Album
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistCredit
import app.naviamp.domain.ArtistId
import app.naviamp.domain.AudioInfo
import app.naviamp.domain.AudioCodec
import app.naviamp.domain.InternetRadioStation
import app.naviamp.domain.StreamQuality
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.playback.EqualizerSettings
import app.naviamp.domain.playback.MaxAudioPrefetchDepth
import app.naviamp.domain.playback.PlaybackEngine
import app.naviamp.domain.playback.ReplayGainPlaybackEngine
import app.naviamp.domain.playback.ReplayGainMode
import app.naviamp.domain.queue.PlaybackQueueGroup
import app.naviamp.domain.radio.internetRadioTrack
import app.naviamp.domain.radio.RadioDjPreset
import app.naviamp.domain.radio.RadioDjPresetRepository
import app.naviamp.domain.radio.RadioTuningSettings
import app.naviamp.domain.provider.ProviderIdNavidrome
import app.naviamp.domain.provider.providerDescriptor
import app.naviamp.domain.source.ConnectionHeaderDefinition
import app.naviamp.domain.source.ConnectionSecondaryUrl
import app.naviamp.domain.source.normalizedMusicFolderIds
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KeepGeneratedSerializer
import kotlinx.serialization.Serializable

@Serializable
data class ConnectionFormSecondaryUrl(
    val url: String = "",
    val label: String = "",
)

@Serializable
data class ConnectionFormHeader(
    val name: String = "",
    val value: String = "",
    val valueIsSecret: Boolean = false,
)

@Serializable
data class ConnectionFormMusicFolder(
    val id: String,
    val name: String,
    val defaultSelected: Boolean = false,
)

@Serializable
data class ConnectionFormState(
    val providerId: String = ProviderIdNavidrome,
    val displayName: String = "",
    val serverUrl: String = "",
    val username: String = "",
    val password: String = "",
    val skipTlsVerification: Boolean = false,
    val customCertificatePath: String = "",
    val clientCertificatePath: String = "",
    val clientCertificatePassword: String = "",
    val secondaryUrls: List<ConnectionFormSecondaryUrl> = emptyList(),
    val customHeaders: List<ConnectionFormHeader> = emptyList(),
    val selectedMusicFolderIds: List<String> = emptyList(),
    val apiKey: String = "",
    val authenticationMode: String = app.naviamp.domain.source.SubsonicAuthToken,
    val aurralCompanion: app.naviamp.domain.source.AurralCompanion? = null,
)

fun ConnectionFormState.selectProvider(providerId: String): ConnectionFormState {
    val current = providerDescriptor(this.providerId)
    val selected = providerDescriptor(providerId)
    if (!selected.selectable || selected.id == current.id) return this
    // An explicit reclassification of this same OpenSubsonic server retains its account/library scope.
    if (setOf(current.id, selected.id) == setOf(
            app.naviamp.domain.provider.ProviderIdSubsonic, app.naviamp.domain.provider.ProviderIdAurral,
        ) && authenticationMode != app.naviamp.domain.source.SubsonicAuthApiKey
    ) return copy(providerId = selected.id)
    val nextServerUrl = when {
        selected.fixedServerUrl != null -> selected.fixedServerUrl
        current.fixedServerUrl != null && serverUrl == current.fixedServerUrl -> ""
        else -> serverUrl
    }
    return copy(
        providerId = selected.id,
        serverUrl = nextServerUrl,
        password = "",
        apiKey = "",
        authenticationMode = app.naviamp.domain.source.SubsonicAuthToken,
        selectedMusicFolderIds = emptyList(),
    )
}

fun List<ConnectionFormSecondaryUrl>.toConnectionSecondaryUrls(): List<ConnectionSecondaryUrl> =
    mapNotNull { entry ->
        ConnectionSecondaryUrl(
            url = entry.url,
            label = entry.label,
        ).normalized()
    }.distinctBy { it.url }

fun List<ConnectionFormHeader>.toConnectionHeaderDefinitions(): List<ConnectionHeaderDefinition> =
    mapNotNull { header ->
        ConnectionHeaderDefinition(
            name = header.name,
            value = header.value,
            valueIsSecret = header.valueIsSecret,
        ).normalized()
    }.distinctBy { it.name.lowercase() }

fun List<String>.toSelectedMusicFolderIds(): List<String> =
    normalizedMusicFolderIds(this)

fun connectionFormMusicFolders(folders: List<Pair<String, String>>): List<ConnectionFormMusicFolder> =
    folders.mapIndexed { index, folder ->
        ConnectionFormMusicFolder(
            id = folder.first,
            name = folder.second,
            defaultSelected = index == 0,
        )
    }

fun defaultSelectedMusicFolderIds(
    selectedIds: List<String>,
    availableFolders: List<ConnectionFormMusicFolder>,
): List<String> =
    selectedIds.takeIf { it.isNotEmpty() }
        ?: availableFolders.firstOrNull()?.let { listOf(it.id) }
        ?: emptyList()

fun List<String>.toggleSelectedMusicFolderId(
    id: String,
    requireOne: Boolean,
): List<String> =
    if (id in this) {
        if (requireOne && size <= 1) this else filterNot { it == id }
    } else {
        (this + id).distinct()
    }

fun selectedMusicFolderLabels(
    selectedIds: List<String>,
    availableFolders: List<ConnectionFormMusicFolder>,
): List<String> {
    val folderNameById = availableFolders.associate { it.id to it.name }
    return selectedIds.mapNotNull(folderNameById::get)
}

fun selectedMusicFolderSummary(
    selectedIds: List<String>,
    availableFolders: List<ConnectionFormMusicFolder>,
    emptyLabel: String = "All accessible libraries",
): String = if (selectedIds.isEmpty()) {
    emptyLabel
} else {
    selectedMusicFolderLabels(selectedIds, availableFolders).joinToString(", ")
}

@Serializable
enum class ApplicationUpdateChannel {
    Stable,
    Beta,
}

@OptIn(ExperimentalSerializationApi::class)
@KeepGeneratedSerializer
@Serializable(with = InterfaceSettingsSerializer::class)
data class InterfaceSettings(
    val favoriteArtistSort: FavoriteArtistSort = FavoriteArtistSort.Name,
    val language: InterfaceLanguage = InterfaceLanguage.System,
    val checkForUpdates: Boolean = true,
    val applicationUpdateChannel: ApplicationUpdateChannel? = null,
    val startPlayingOnLaunch: Boolean = false,
    val keepScreenAwake: Boolean = false,
    val showDesktopTooltips: Boolean = true,
    val showArtistInformation: Boolean = true,
    val showArtistPlaylists: Boolean = true,
    val artistPlaylistLayout: AlbumCollectionLayout = AlbumCollectionLayout.List,
    val artistAppearanceAlbumLayout: AlbumCollectionLayout = AlbumCollectionLayout.List,
    val showArtistTopTracks: Boolean = true,
    val artistTopTracksLimit: Int = DefaultArtistTopTracksLimit,
    val showAlbumInformation: Boolean = true,
    val squareAlbumArtwork: Boolean = false,
    val appBackgroundStyle: AppBackgroundStyle = AppBackgroundStyle.Aurora,
    val auroraTone: AuroraTone = AuroraTone.Dark,
    val auroraColorSteps: Int = 3,
    val auroraAngleDegrees: Int = 45,
    val albumBlurRadiusDp: Int = DefaultAlbumBlurRadiusDp,
    val singleColorHex: String = DefaultSingleColorHex,
    val albumCollectionLayout: AlbumCollectionLayout = AlbumCollectionLayout.List,
    val albumSortOrder: AlbumSortOrder = AlbumSortOrder.ReleaseYearAscending,
    val libraryAlbumSortOrder: LibraryAlbumSortOrder = LibraryAlbumSortOrder.Title,
    val groupAlbumsByReleaseType: Boolean = true,
    val generalFontSize: InterfaceFontSize = InterfaceFontSize.Standard,
    val nowPlayingFontSize: InterfaceFontSize = InterfaceFontSize.Standard,
    val fontFamily: InterfaceFontFamily = InterfaceFontFamily.NunitoSans,
    /** An installed font family name; it syncs with the other font settings and falls back where missing. */
    val installedFontFamily: String? = null,
    val homeSectionPresentations: Map<String, HomeSectionPresentationSettings> = emptyMap(),
    val homeSectionOrder: List<String> = emptyList(),
    val globalKeyboardShortcuts: GlobalKeyboardShortcutSettings = GlobalKeyboardShortcutSettings(),
    val nowPlaying: NowPlayingDisplaySettings = NowPlayingDisplaySettings(),
    val artistPage: ArtistPageDisplaySettings = ArtistPageDisplaySettings(),
    val albumArtworkOverrides: List<AlbumArtworkOverride> = emptyList(),
    val trackSwipes: TrackSwipeSettings = TrackSwipeSettings(),
) {
    fun normalized(): InterfaceSettings = copy(
        artistTopTracksLimit = normalizedArtistTopTracksLimit(artistTopTracksLimit),
        auroraColorSteps = auroraColorSteps.coerceIn(2, 5),
        auroraAngleDegrees = auroraAngleDegrees.coerceIn(0, 180),
        albumBlurRadiusDp = albumBlurRadiusDp.coerceIn(MinAlbumBlurRadiusDp, MaxAlbumBlurRadiusDp),
        singleColorHex = normalizedSingleColorHex(singleColorHex),
        nowPlaying = nowPlaying.normalized(),
        artistPage = artistPage.normalized(),
        albumArtworkOverrides = albumArtworkOverrides.mapNotNull(AlbumArtworkOverride::normalized)
            .distinctBy { it.sourceId to it.albumId },
        homeSectionPresentations = homeSectionPresentations
            .filterKeys { it.isNotBlank() }
            .map { (id, presentation) -> id.trim() to presentation.normalized(id.trim()) }
            .toMap(),
        homeSectionOrder = homeSectionOrder.map(String::trim).filter(String::isNotBlank).distinct(),
        globalKeyboardShortcuts = globalKeyboardShortcuts.normalized(),
        generalFontSize = generalFontSize.normalized(),
        nowPlayingFontSize = nowPlayingFontSize.normalized(),
        installedFontFamily = normalizedInstalledFontFamily(installedFontFamily),
    )
}

const val DefaultArtistTopTracksLimit = 10
val ArtistTopTracksLimits = (5..50 step 5).toList()
fun normalizedArtistTopTracksLimit(value: Int): Int = ((value.coerceIn(5, 50) + 2) / 5) * 5

@Serializable
enum class HomeSectionLayout(val label: String) {
    List("List"),
    Grid("Grid"),
    Carousel("Carousel"),
}

@Serializable
enum class HomeSectionPageLayout(val label: String) {
    List("List"),
    Grid("Grid"),
}

@Serializable
data class HomeSectionPresentationSettings(
    val homeLayout: HomeSectionLayout = HomeSectionLayout.Carousel,
    val pageLayout: HomeSectionPageLayout = HomeSectionPageLayout.Grid,
    val homeItemLimit: Int? = null,
    val visible: Boolean = true,
)

val RecentRadioHomeItemLimits = listOf(5, 10, 20, 50)
const val DefaultRecentRadioHomeItemLimit = 10

private fun HomeSectionPresentationSettings.normalized(sectionId: String): HomeSectionPresentationSettings =
    copy(
        homeItemLimit = if (sectionId == HomeSectionIds.RecentRadio) {
            homeItemLimit?.takeIf { it in RecentRadioHomeItemLimits } ?: DefaultRecentRadioHomeItemLimit
        } else {
            null
        },
    )

fun InterfaceSettings.homeSectionPresentation(sectionId: String): HomeSectionPresentationSettings =
    (homeSectionPresentations[sectionId] ?: defaultHomeSectionPresentation(sectionId)).normalized(sectionId)

fun defaultHomeSectionPresentation(sectionId: String): HomeSectionPresentationSettings =
    HomeSectionPresentationSettings(
        homeLayout = if (sectionId in setOf(
            HomeSectionIds.FavoriteArtists, HomeSectionIds.MixesForYou, HomeSectionIds.MixBuilders,
            HomeSectionIds.RecentlyAdded, HomeSectionIds.RecentPlaylists, HomeSectionIds.NavibeatMixes,
        )) {
            HomeSectionLayout.Carousel
        } else {
            HomeSectionLayout.List
        },
        homeItemLimit = if (sectionId == HomeSectionIds.RecentRadio) DefaultRecentRadioHomeItemLimit else null,
    )

fun InterfaceSettings.withHomeSectionPresentation(
    sectionId: String,
    presentation: HomeSectionPresentationSettings,
): InterfaceSettings = copy(
    homeSectionPresentations = homeSectionPresentations + (sectionId to presentation.normalized(sectionId)),
).normalized()

fun InterfaceSettings.resolvedHomeSectionOrder(
    availableSectionIds: List<String> = DefaultHomeSectionOrder,
): List<String> {
    val newAurralEntry = if (HomeSectionIds.Aurral in availableSectionIds && HomeSectionIds.Aurral !in homeSectionOrder)
        listOf(HomeSectionIds.Aurral) else emptyList()
    return (newAurralEntry + homeSectionOrder + availableSectionIds).distinct()
}

fun InterfaceSettings.withHomeSectionOrder(order: List<String>): InterfaceSettings =
    copy(homeSectionOrder = order).normalized()

@Serializable
enum class FavoriteArtistSort { Name, DateFavorited, LastRadioPlayed }

object HomeSectionIds {
    const val Aurral = "aurral"
    const val FavoriteArtists = "favorite-artists"
    const val MixesForYou = "mixes-for-you"
    const val NavibeatMixes = "navibeat-mixes"
    const val RecentRadio = "recent-radio"
    const val RecentlyPlayed = "recently-played"
    const val MixBuilders = "mix-builders"
    const val MoreLikeRecentPlays = "more-like-recent-plays"
    const val SonicDeepCuts = "sonic-deep-cuts"
    const val SimilarToStarredTracks = "similar-to-starred-tracks"
    const val RecentlyAdded = "recently-added"
    const val RecentPlaylists = "recent-playlists"
    const val RecentInternetRadio = "recent-internet-radio"
    const val Stations = "stations"
    const val RecentAlbums = "recent-albums"
    const val FrequentlyPlayedAlbums = "frequently-played-albums"
    const val RandomAlbums = "random-albums"
    const val GenreSpotlight = "genre-spotlight"
    const val Decade = "decade"
}

val DefaultHomeSectionOrder = listOf(
    HomeSectionIds.Aurral,
    HomeSectionIds.FavoriteArtists,
    HomeSectionIds.MixesForYou,
    HomeSectionIds.NavibeatMixes,
    HomeSectionIds.RecentRadio,
    HomeSectionIds.RecentlyPlayed,
    HomeSectionIds.MixBuilders,
    HomeSectionIds.MoreLikeRecentPlays,
    HomeSectionIds.SonicDeepCuts,
    HomeSectionIds.SimilarToStarredTracks,
    HomeSectionIds.RecentlyAdded,
    HomeSectionIds.RecentPlaylists,
    HomeSectionIds.RecentInternetRadio,
    HomeSectionIds.Stations,
    HomeSectionIds.RecentAlbums,
    HomeSectionIds.FrequentlyPlayedAlbums,
    HomeSectionIds.RandomAlbums,
    HomeSectionIds.GenreSpotlight,
    HomeSectionIds.Decade,
)

@Serializable
enum class AppBackgroundStyle(val label: String) {
    Aurora("Aurora"),
    AlbumBlur("Album Blur"),
    SingleColor("Single Color"),
}

@Serializable
enum class AuroraTone(val label: String) {
    Light("Light"),
    // Preserve the serialized name and original appearance of existing settings.
    Dark("Balanced"),
    DeepDark("Dark"),
}

const val DefaultSingleColorHex = "#32253F"
const val MinAlbumBlurRadiusDp = 8
const val MaxAlbumBlurRadiusDp = 48
const val DefaultAlbumBlurRadiusDp = 28

fun normalizedSingleColorHex(value: String): String {
    val digits = value.trim().removePrefix("#")
    return if (digits.length == 6 && digits.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
        "#${digits.uppercase()}"
    } else {
        DefaultSingleColorHex
    }
}

@Serializable
enum class AlbumCollectionLayout(val label: String) {
    List("List"),
    Grid("Grid"),
}

@Serializable
enum class AlbumSortOrder(val label: String) {
    ReleaseYearAscending("Release year - oldest first"),
    ReleaseYearDescending("Release year - newest first"),
    Title("Title"),
}

@Serializable
enum class LibraryAlbumSortOrder {
    Title,
    RecentlyAdded,
}

@Serializable
data class TrackSwipeSettings(
    val libraryRight: TrackSwipeAction = TrackSwipeAction.PlayNext,
    val libraryLeft: TrackSwipeAction = TrackSwipeAction.None,
    val queueRight: TrackSwipeAction = TrackSwipeAction.PlayNext,
    val queueLeft: TrackSwipeAction = TrackSwipeAction.Remove,
    val relatedRight: TrackSwipeAction = TrackSwipeAction.PlayNext,
    val relatedLeft: TrackSwipeAction = TrackSwipeAction.None,
    val playlistEditRight: TrackSwipeAction = TrackSwipeAction.None,
    val playlistEditLeft: TrackSwipeAction = TrackSwipeAction.None,
    val downloadsRight: TrackSwipeAction = TrackSwipeAction.Play,
    val downloadsLeft: TrackSwipeAction = TrackSwipeAction.Remove,
)

@Serializable
enum class TrackSwipeAction {
    None,
    Play,
    PlayNext,
    AddToQueue,
    AddToPlaylist,
    Download,
    StartRadio,
    ToggleFavorite,
    GoToAlbum,
    GoToArtist,
    Remove,
    MoveUp,
    MoveDown,
    MoveToTop,
    MoveToBottom,
}

val PlaylistEditSwipeActions: List<TrackSwipeAction> = listOf(
    TrackSwipeAction.None,
    TrackSwipeAction.Remove,
    TrackSwipeAction.MoveUp,
    TrackSwipeAction.MoveDown,
    TrackSwipeAction.MoveToTop,
    TrackSwipeAction.MoveToBottom,
)

@Serializable
data class NowPlayingDisplaySettings(
    val wideLayout: WideNowPlayingLayout = WideNowPlayingLayout.Split,
    val splitPaneBackgroundOpacityPercent: Int = DefaultSplitPaneBackgroundOpacityPercent,
    val showAlbumYear: Boolean = true,
    val albumYearPreference: NowPlayingAlbumYearPreference = NowPlayingAlbumYearPreference.Original,
    val showTrackCover: Boolean = false,
    val showAudioInfo: Boolean = true,
    val showPlaybackSource: Boolean = false,
    val showVolumeBar: Boolean = true,
    val scrollTrackTitle: Boolean = true,
    val scrollArtistName: Boolean = false,
    val scrollAlbumName: Boolean = false,
    val keepTelevisionControlsVisible: Boolean = false,
    val fillArtworkArea: Boolean = false,
) {
    fun normalized(): NowPlayingDisplaySettings = copy(
        splitPaneBackgroundOpacityPercent = splitPaneBackgroundOpacityPercent.coerceIn(0, 100),
    )
}

const val DefaultSplitPaneBackgroundOpacityPercent = 88

@Serializable
enum class WideNowPlayingLayout { Split, Full }

@Serializable
enum class NowPlayingAlbumYearPreference {
    Original,
    Release,
}

@Serializable
enum class InterfaceLanguage(
    val languageTag: String?,
) {
    System(languageTag = null),
    English(languageTag = "en"),
    Spanish(languageTag = "es"),
    Arabic(languageTag = "ar"),
    ChineseSimplified(languageTag = "zh-CN"),
    Dutch(languageTag = "nl"),
    French(languageTag = "fr"),
    German(languageTag = "de"),
    Hindi(languageTag = "hi"),
    Indonesian(languageTag = "id"),
    Italian(languageTag = "it"),
    Japanese(languageTag = "ja"),
    Korean(languageTag = "ko"),
    Polish(languageTag = "pl"),
    PortugueseBrazil(languageTag = "pt-BR"),
    Russian(languageTag = "ru"),
    Turkish(languageTag = "tr"),
    Ukrainian(languageTag = "uk"),
}

@Serializable
data class PlaybackSettings(
    val replayGainMode: ReplayGainMode = ReplayGainMode.Off,
    val replayGainPreampDb: Float = 0f,
    val replayGainInspectorEnabled: Boolean = false,
    val outputDevice: AudioOutputDevicePreference = AudioOutputDevicePreference(),
    val sampleRateMatching: SampleRateMatching = SampleRateMatching.Disabled,
    val sampleRateConverter: SampleRateConverter = SampleRateConverter.Sinc16,
    val stereoDownmixEnabled: Boolean = false,
    val gaplessEnabled: Boolean = true,
    val crossfadeDurationSeconds: Int = 0,
    val equalizer: EqualizerSettings = EqualizerSettings(),
    val volumePercent: Int = 100,
    val debugLoggingEnabled: Boolean = false,
    val lrclibLyricsEnabled: Boolean = false,
    val lyricsTimingPreference: LyricsTimingPreference = LyricsTimingPreference.FirstAvailable,
    val lyricsDisplayPreference: LyricsDisplayPreference = LyricsDisplayPreference.MatchDownload,
    // Retained so existing v2 settings migrate without silently losing the user's preference.
    val preferSyncedLyrics: Boolean = false,
    val preferWordSyncedLyrics: Boolean = false,
    val lyricsSearchOrder: List<LyricsSourcePreference> = DefaultLyricsSearchOrder,
    val sonicSimilarityEnabled: Boolean = false,
    /** Retained for older clients; Radio always exports an explicit method choice. */
    val sonicSimilarityPreferenceConfigured: Boolean = true,
    val sonicAutoplayEnabled: Boolean = false,
    val radioMinimumTracks: Int = app.naviamp.domain.radio.DefaultRadioMinimumTracks,
    val sonicAutoplayMinimumTracks: Int = app.naviamp.domain.radio.DefaultRadioMinimumTracks,
    val previousButtonBehavior: PreviousButtonBehavior = PreviousButtonBehavior.RestartThenPrevious,
    val upNextSelectionBehavior: UpNextSelectionBehavior = UpNextSelectionBehavior.MoveSelectedToCurrent,
    val removePlayedTracksFromQueue: Boolean = false,
    /** Resume when an output connects shortly after a disconnect paused playback. Off by default. */
    val resumeOnOutputReconnect: Boolean = false,
    val radioTuning: RadioTuningSettings = RadioTuningSettings(),
    val radioDjs: List<RadioDjPreset> = emptyList(),
    val activeRadioDjId: String? = null,
    val wifiStreamingQuality: StreamQualityPreference = StreamQualityPreference(),
    val mobileStreamingQuality: StreamQualityPreference = StreamQualityPreference(
        mode = StreamQualityMode.Transcode,
        codec = StreamingCodec.Opus,
        bitrateKbps = 192,
    ),
    val upgradeCachedAudioOnWifi: Boolean = false,
    val downloadQuality: StreamQualityPreference = StreamQualityPreference(),
    val downloadedTrackPlayback: DownloadedTrackPlayback = DownloadedTrackPlayback.PreferDownloaded,
    val allowMobileDownloads: Boolean = false,
    /** Minutes over which a duration sleep timer fades out; 0 stops without fading. */
    val sleepTimerFadeMinutes: Int = 0,
    /** Album playback defaults, between global settings and individual album profiles. */
    val albumDefaults: app.naviamp.domain.playback.PlaybackProfile = app.naviamp.domain.playback.PlaybackProfile(),
)

fun PlaybackSettings.normalized(): PlaybackSettings =
    copy(
        albumDefaults = albumDefaults.normalized(),
        sleepTimerFadeMinutes = app.naviamp.domain.playback.normalizedSleepTimerFadeMinutes(sleepTimerFadeMinutes),
        replayGainPreampDb = replayGainPreampDb.coerceIn(MinReplayGainPreampDb, MaxReplayGainPreampDb),
        crossfadeDurationSeconds = crossfadeDurationSeconds.coerceIn(0, 12),
        volumePercent = volumePercent.coerceIn(0, 100),
        sonicSimilarityPreferenceConfigured = true,
        radioMinimumTracks = app.naviamp.domain.radio.normalizedRadioMinimumTracks(radioMinimumTracks),
        sonicAutoplayMinimumTracks = app.naviamp.domain.radio.normalizedRadioMinimumTracks(sonicAutoplayMinimumTracks),
        lyricsTimingPreference = effectiveLyricsTimingPreference(),
        preferSyncedLyrics = false,
        preferWordSyncedLyrics = false,
        lyricsSearchOrder = lyricsSearchOrder.normalizedLyricsSearchOrder(),
        radioDjs = radioDjs.map { it.normalized() },
        outputDevice = outputDevice.normalized(),
        equalizer = equalizer.normalized(),
        wifiStreamingQuality = wifiStreamingQuality.normalized(),
        mobileStreamingQuality = mobileStreamingQuality.normalized(),
        downloadQuality = downloadQuality.normalized(),
    )

/** The stored preference is explicit; unconfigured documents default to Instant Mix. */
fun PlaybackSettings.effectiveSonicSimilarityEnabled(): Boolean =
    sonicSimilarityEnabled

@Serializable
enum class DownloadedTrackPlayback(
    val label: String,
    val subtitle: String,
) {
    PreferDownloaded(
        label = "Prefer downloads",
        subtitle = "Play saved files first and stream only when no download is available.",
    ),
    PreferServer(
        label = "Prefer server",
        subtitle = "Stream first and fall back to a saved file if streaming fails.",
    ),
}

@Serializable
enum class SampleRateConverter(val bassQuality: Int, val label: String, val subtitle: String) {
    Linear(0, "Linear", "Fast but rough"),
    Sinc8(1, "8 point sinc", "Balanced fidelity"),
    Sinc16(2, "16 point sinc", "High quality"),
    Sinc32(3, "32 point sinc", "Audiophile quality"),
    Sinc64(4, "64 point sinc", "Highest accuracy"),
}

@Serializable
enum class SampleRateMatching(val label: String, val subtitle: String) {
    Disabled("Disabled", "Sample rates are fixed"),
    Smart("Smart", "Sample rates are adjusted when playback is idle"),
    Strict("Strict", "Sample rates are adjusted for each track as needed"),
}

@Serializable
enum class LyricsSourcePreference {
    Provider,
    Embedded,
    Online,
    // Legacy serialized values mapped to Online by normalizedLyricsSearchOrder().
    Download,
    WordSynced,
}

val DefaultLyricsSearchOrder: List<LyricsSourcePreference> = listOf(
    LyricsSourcePreference.Provider,
    LyricsSourcePreference.Embedded,
    LyricsSourcePreference.Online,
)

fun List<LyricsSourcePreference>.normalizedLyricsSearchOrder(): List<LyricsSourcePreference> =
    (map { source ->
        when (source) {
            LyricsSourcePreference.Download,
            LyricsSourcePreference.WordSynced,
            -> LyricsSourcePreference.Online
            else -> source
        }
    } + DefaultLyricsSearchOrder).distinct()

@Serializable
enum class LyricsTimingPreference {
    FirstAvailable,
    Plain,
    LineSynced,
    WordSynced,
}

@Serializable
enum class LyricsDisplayPreference {
    MatchDownload,
    Plain,
    LineSynced,
    WordSynced,
}

fun PlaybackSettings.effectiveLyricsTimingPreference(): LyricsTimingPreference =
    when {
        lyricsTimingPreference != LyricsTimingPreference.FirstAvailable -> lyricsTimingPreference
        preferWordSyncedLyrics -> LyricsTimingPreference.WordSynced
        preferSyncedLyrics -> LyricsTimingPreference.LineSynced
        else -> LyricsTimingPreference.FirstAvailable
    }

fun PlaybackSettings.effectiveLyricsDisplayTimingPreference(): LyricsTimingPreference =
    when (lyricsDisplayPreference) {
        LyricsDisplayPreference.MatchDownload -> effectiveLyricsTimingPreference()
        LyricsDisplayPreference.Plain -> LyricsTimingPreference.Plain
        LyricsDisplayPreference.LineSynced -> LyricsTimingPreference.LineSynced
        LyricsDisplayPreference.WordSynced -> LyricsTimingPreference.WordSynced
    }

@Serializable
data class AudioOutputDevicePreference(
    val mode: AudioOutputDeviceMode = AudioOutputDeviceMode.FollowSystem,
    val deviceId: String? = null,
    val deviceName: String? = null,
) {
    fun normalized(): AudioOutputDevicePreference {
        val normalizedDeviceId = deviceId?.trim()?.takeIf { it.isNotEmpty() }
        val normalizedDeviceName = deviceName?.trim()?.takeIf { it.isNotEmpty() }
        return when (mode) {
            AudioOutputDeviceMode.FollowSystem -> AudioOutputDevicePreference()
            AudioOutputDeviceMode.Pinned -> if (normalizedDeviceId == null) {
                AudioOutputDevicePreference()
            } else {
                copy(deviceId = normalizedDeviceId, deviceName = normalizedDeviceName)
            }
        }
    }
}

@Serializable
enum class AudioOutputDeviceMode {
    FollowSystem,
    Pinned,
}

data class PlaybackSettingsChange(
    val settings: PlaybackSettings,
    val shouldReloadLyricsSidecars: Boolean,
)

fun PlaybackSettings.effectiveForEngine(playbackEngine: PlaybackEngine): PlaybackSettings {
    val effectiveGapless = playbackEngine.supportsGapless && gaplessEnabled
    return copy(
        radioMinimumTracks = app.naviamp.domain.radio.normalizedRadioMinimumTracks(radioMinimumTracks),
        sonicAutoplayMinimumTracks = app.naviamp.domain.radio.normalizedRadioMinimumTracks(sonicAutoplayMinimumTracks),
        replayGainMode = if (playbackEngine.supportsReplayGain) {
            replayGainMode
        } else {
            ReplayGainMode.Off
        },
        replayGainInspectorEnabled = playbackEngine.supportsReplayGain && replayGainInspectorEnabled,
        replayGainPreampDb = if (playbackEngine.supportsReplayGain) {
            replayGainPreampDb.coerceIn(MinReplayGainPreampDb, MaxReplayGainPreampDb)
        } else {
            0f
        },
        gaplessEnabled = effectiveGapless,
        stereoDownmixEnabled = stereoDownmixEnabled &&
            (playbackEngine as? app.naviamp.domain.playback.StereoDownmixPlaybackEngine)?.supportsStereoDownmix == true,
        crossfadeDurationSeconds = if (playbackEngine.supportsCrossfade) {
            if (effectiveGapless) 0 else crossfadeDurationSeconds.coerceIn(0, 12)
        } else {
            0
        },
        volumePercent = if (playbackEngine.supportsSoftwareVolume) {
            volumePercent.coerceIn(0, 100)
        } else {
            100
        },
        outputDevice = outputDevice.normalized(),
        equalizer = equalizer.normalized(),
        wifiStreamingQuality = wifiStreamingQuality.normalized(),
        mobileStreamingQuality = mobileStreamingQuality.normalized(),
        downloadQuality = downloadQuality.normalized(),
    )
}

fun playbackSettingsChange(
    requested: PlaybackSettings,
    playbackEngine: PlaybackEngine,
    previous: PlaybackSettings?,
): PlaybackSettingsChange {
    val effective = requested.effectiveForEngine(playbackEngine)
    return PlaybackSettingsChange(
        settings = effective,
        shouldReloadLyricsSidecars = previous == null ||
            previous.lrclibLyricsEnabled != effective.lrclibLyricsEnabled ||
            previous.effectiveLyricsTimingPreference() != effective.effectiveLyricsTimingPreference() ||
            previous.effectiveLyricsDisplayTimingPreference() != effective.effectiveLyricsDisplayTimingPreference() ||
            previous.lyricsSearchOrder.normalizedLyricsSearchOrder() != effective.lyricsSearchOrder.normalizedLyricsSearchOrder(),
    )
}

class PlaybackSettingsMaintenanceController(
    private val playbackEngine: PlaybackEngine,
    private val playbackSettings: () -> PlaybackSettings,
    private val setPlaybackSettings: (PlaybackSettings) -> Unit,
    private val savePlaybackSettings: (PlaybackSettings) -> Unit,
    private val reloadLyricsSidecars: () -> Unit,
    private val radioDjPresetRepository: RadioDjPresetRepository? = null,
    private val downloadedTracks: () -> List<Track> = { emptyList() },
    private val redownloadTracks: (List<Track>, String) -> Unit = { _, _ -> },
) {
    fun applyPlaybackSettings(settings: PlaybackSettings): PlaybackSettings {
        val change = playbackSettingsChange(settings, playbackEngine, previous = playbackSettings())
        radioDjPresetRepository?.replaceRadioDjPresets(change.settings.radioDjs)
        val effectiveSettings = radioDjPresetRepository
            ?.let { change.settings.copy(radioDjs = it.radioDjPresets()) }
            ?: change.settings
        setPlaybackSettings(effectiveSettings)
        savePlaybackSettings(
            if (radioDjPresetRepository == null) {
                effectiveSettings
            } else {
                effectiveSettings.copy(radioDjs = emptyList())
            },
        )
        if (change.shouldReloadLyricsSidecars) {
            reloadLyricsSidecars()
        }
        (playbackEngine as? ReplayGainPlaybackEngine)?.setReplayGain(
            mode = effectiveSettings.replayGainMode,
            preampDb = effectiveSettings.replayGainPreampDb,
        )
        (playbackEngine as? app.naviamp.domain.playback.SampleRateConverterPlaybackEngine)
            ?.setSampleRateConverter(effectiveSettings.sampleRateConverter)
        (playbackEngine as? app.naviamp.domain.playback.SampleRateMatchingPlaybackEngine)
            ?.setSampleRateMatching(effectiveSettings.sampleRateMatching)
        (playbackEngine as? app.naviamp.domain.playback.StereoDownmixPlaybackEngine)
            ?.setStereoDownmixEnabled(effectiveSettings.stereoDownmixEnabled)
        (playbackEngine as? app.naviamp.domain.playback.OutputReconnectResumePlaybackEngine)
            ?.setResumeOnOutputReconnect(effectiveSettings.resumeOnOutputReconnect)
        return effectiveSettings
    }

    fun applyPlaybackSettingsAndRedownload(settings: PlaybackSettings): PlaybackSettings {
        val tracksToRedownload = downloadedTracks()
        val effectiveSettings = applyPlaybackSettings(settings)
        if (tracksToRedownload.isNotEmpty()) {
            redownloadTracks(tracksToRedownload, "downloads")
        }
        return effectiveSettings
    }
}

@Serializable
data class StreamQualityPreference(
    val mode: StreamQualityMode = StreamQualityMode.Original,
    val codec: StreamingCodec = StreamingCodec.Mp3,
    val bitrateKbps: Int = 192,
) {
    fun normalized(): StreamQualityPreference =
        copy(
            bitrateKbps = bitrateKbps.takeIf { it in StreamBitrateKbpsOptions } ?: 192,
        )

    fun toStreamQuality(): StreamQuality =
        when (mode) {
            StreamQualityMode.Original -> StreamQuality.Original
            StreamQualityMode.Transcode -> StreamQuality.Transcoded(
                codec = codec.toAudioCodec(),
                bitrateKbps = normalized().bitrateKbps,
            )
        }
}

@Serializable
enum class StreamQualityMode {
    Original,
    Transcode,
}

@Serializable
enum class StreamingCodec {
    Mp3,
    Aac,
    Opus,
}

val StreamBitrateKbpsOptions: List<Int> = listOf(128, 192, 256, 320)

fun StreamingCodec.toAudioCodec(): AudioCodec =
    when (this) {
        StreamingCodec.Mp3 -> AudioCodec.Mp3
        StreamingCodec.Aac -> AudioCodec.Aac
        StreamingCodec.Opus -> AudioCodec.Opus
    }

fun PlaybackSettings.streamQualityForNetwork(isMobileData: Boolean): StreamQuality =
    (if (isMobileData) mobileStreamingQuality else wifiStreamingQuality)
        .normalized()
        .toStreamQuality()

fun PlaybackSettings.allowMismatchedCachedAudioForNetwork(isMobileData: Boolean): Boolean =
    isMobileData || !upgradeCachedAudioOnWifi

fun PlaybackSettings.downloadStreamQuality(): StreamQuality =
    downloadQuality.normalized().toStreamQuality()

@Serializable
enum class PreviousButtonBehavior {
    AlwaysPrevious,
    RestartThenPrevious,
}

@Serializable
enum class UpNextSelectionBehavior {
    MoveSelectedToCurrent,
    SkipToSelected,
}

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@kotlinx.serialization.KeepGeneratedSerializer
@Serializable(with = CacheSettingsSerializer::class)
data class CacheSettings(
    val audioCachingEnabled: Boolean = true,
    val offlineModeEnabled: Boolean = false,
    val unmeteredAudioPrefetchDepth: Int = DefaultAudioPrefetchDepth,
    val meteredAudioPrefetchDepth: Int = DefaultMeteredAudioPrefetchDepth,
    val waveformsEnabled: Boolean = true,
    val waveformBucketCount: Int = DefaultWaveformBucketCount,
    val maxAudioCacheBytes: Long = DefaultAudioCacheBytes,
    val maxDownloadBytes: Long = DefaultDownloadStorageBytes,
    val customAudioCacheDirectory: String? = null,
    val customDownloadDirectory: String? = null,
) {
    fun normalized(): CacheSettings =
        copy(
            unmeteredAudioPrefetchDepth = unmeteredAudioPrefetchDepth.coerceIn(0, MaxAudioPrefetchDepth),
            meteredAudioPrefetchDepth = meteredAudioPrefetchDepth.coerceIn(0, MaxAudioPrefetchDepth),
            waveformBucketCount = waveformBucketCount.coerceIn(MinWaveformBucketCount, MaxWaveformBucketCount),
            maxAudioCacheBytes = maxAudioCacheBytes.coerceIn(DefaultAudioCacheBytes, 20L * 1024L * 1024L * 1024L),
            maxDownloadBytes = maxDownloadBytes.coerceIn(DefaultDownloadStorageBytes, 100L * 1024L * 1024L * 1024L),
            customAudioCacheDirectory = customAudioCacheDirectory?.trim()?.takeIf { it.isNotEmpty() },
            customDownloadDirectory = customDownloadDirectory?.trim()?.takeIf { it.isNotEmpty() },
        )
}

const val DefaultAudioPrefetchDepth = 2

/**
 * On mobile data only the next track is fetched ahead: enough for gapless playback, while the
 * playing stream shares the connection with one upcoming track instead of two (#830).
 */
const val DefaultMeteredAudioPrefetchDepth = 1
const val DefaultAudioCacheBytes = 256L * 1024L * 1024L
const val DefaultDownloadStorageBytes = 512L * 1024L * 1024L
const val DefaultWaveformBucketCount = 180
const val MinWaveformBucketCount = 150
const val MaxWaveformBucketCount = 500

@Serializable
data class VisualizerSettings(
    val selectedVisualizer: String = DefaultSelectedVisualizer,
)

const val MinReplayGainPreampDb = -12f
const val MaxReplayGainPreampDb = 12f

@Serializable
data class NavigationSettings(
    val route: String = "Home",
    val lastContentRoute: String = "Home",
)

@Serializable
data class SearchSettings(
    val query: String = "",
)

@Serializable
data class RecentRadioStream(
    val id: String,
    val label: String,
    val kind: RecentRadioKind,
    val artist: SavedArtist? = null,
    val album: SavedAlbum? = null,
    val track: SavedTrack? = null,
    val genre: String? = null,
    val fromYear: Int? = null,
    val toYear: Int? = null,
    val coverArtIds: List<String> = emptyList(),
    /** The media source that generated this session. Null identifies legacy seed-only history. */
    val sourceId: String? = null,
    /** Most recent successful start/replay, independent of the station identity. */
    val startedAtEpochMillis: Long? = null,
    /** The exact generated queue. Empty for history saved by older Naviamp versions. */
    val sessionTracks: List<SavedTrack> = emptyList(),
    /** Explicit multi-seed membership; older composite IDs are retained conservatively. */
    val stationSeedIds: List<String> = emptyList(),
    val generationOptions: app.naviamp.domain.radio.RecentRadioGenerationOptions? = null,
)

@Serializable
enum class RecentRadioKind {
    Library,
    RandomAlbum,
    Genre,
    Decade,
    Artist,
    Album,
    Track,
}

const val DefaultSelectedVisualizer = "AudioSphere"

@Serializable
data class SavedArtist(
    val id: String,
    val name: String,
    val favoritedAtIso8601: String? = null,
) {
    fun toArtist(): Artist =
        Artist(id = ArtistId(id), name = name, favoritedAtIso8601 = favoritedAtIso8601)

    companion object {
        fun fromArtist(artist: Artist): SavedArtist =
            SavedArtist(id = artist.id.value, name = artist.name, favoritedAtIso8601 = artist.favoritedAtIso8601)
    }
}

@Serializable
data class SavedAlbum(
    val id: String,
    val title: String,
    val artistName: String,
    val coverArtId: String? = null,
    val recentlyAddedAtIso8601: String? = null,
    val releaseYear: Int? = null,
    val originalReleaseYear: Int? = null,
    val favoritedAtIso8601: String? = null,
) {
    fun toAlbum(): Album =
        Album(
            id = AlbumId(id),
            title = title,
            artistName = artistName,
            coverArtId = coverArtId,
            recentlyAddedAtIso8601 = recentlyAddedAtIso8601,
            releaseYear = releaseYear,
            originalReleaseYear = originalReleaseYear,
            favoritedAtIso8601 = favoritedAtIso8601,
        )

    companion object {
        fun fromAlbum(album: Album): SavedAlbum =
            SavedAlbum(
                id = album.id.value,
                title = album.title,
                artistName = album.artistName,
                coverArtId = album.coverArtId,
                recentlyAddedAtIso8601 = album.recentlyAddedAtIso8601,
                releaseYear = album.releaseYear,
                originalReleaseYear = album.originalReleaseYear,
                favoritedAtIso8601 = album.favoritedAtIso8601,
            )
    }
}

@Serializable
data class SavedInternetRadioStation(
    val id: String,
    val name: String,
    val streamUrl: String,
    val homePageUrl: String? = null,
    /** The media source that owns this provider-defined station ID. Null identifies legacy data. */
    val sourceId: String? = null,
) {
    fun toStation(): InternetRadioStation =
        InternetRadioStation(
            id = id,
            name = name,
            streamUrl = streamUrl,
            homePageUrl = homePageUrl,
        )

    companion object {
        fun fromStation(station: InternetRadioStation, sourceId: String? = null): SavedInternetRadioStation =
            SavedInternetRadioStation(
                id = station.id,
                name = station.name,
                streamUrl = station.streamUrl,
                homePageUrl = station.homePageUrl,
                sourceId = sourceId,
            )
    }
}

@Serializable
data class PlaybackSessionSettings(
    val tracks: List<SavedTrack> = emptyList(),
    val currentIndex: Int = -1,
    val playNextCount: Int = 0,
    val queueGroups: List<PlaybackQueueGroup> = emptyList(),
    val positionSeconds: Double? = null,
    val internetRadioStation: SavedInternetRadioStation? = null,
    val nowPlayingOpen: Boolean = false,
) {
    fun currentTrack(): Track? =
        tracks.getOrNull(currentIndex)?.toTrack() ?: internetRadioStation?.toTrack()

    fun toTracks(): List<Track> =
        tracks.map { it.toTrack() }

    companion object {
        fun fromTracks(
            tracks: List<Track>,
            currentIndex: Int,
            playNextCount: Int = 0,
            queueGroups: List<PlaybackQueueGroup> = emptyList(),
            positionSeconds: Double? = null,
        ): PlaybackSessionSettings? {
            if (tracks.isEmpty() || currentIndex !in tracks.indices) return null
            return PlaybackSessionSettings(
                tracks = tracks.map { SavedTrack.fromTrack(it) },
                currentIndex = currentIndex,
                playNextCount = playNextCount.coerceIn(0, tracks.size - currentIndex - 1),
                queueGroups = queueGroups.mapNotNull { it.normalized(tracks.size) },
                positionSeconds = positionSeconds?.takeIf { it > 0.0 },
            )
        }

        fun fromInternetRadioStation(station: InternetRadioStation): PlaybackSessionSettings =
            PlaybackSessionSettings(
                internetRadioStation = SavedInternetRadioStation.fromStation(station),
            )
    }
}

private fun SavedInternetRadioStation.toTrack(): Track =
    internetRadioTrack(toStation())

@Serializable
data class SavedTrack(
    val id: String,
    val title: String,
    val artistId: String? = null,
    val artistName: String,
    val albumId: String? = null,
    val albumTitle: String? = null,
    val albumReleaseYear: Int? = null,
    val originalReleaseYear: Int? = null,
    val durationSeconds: Int? = null,
    val coverArtId: String? = null,
    val audioInfo: SavedAudioInfo? = null,
    val favoritedAtIso8601: String? = null,
    val userRating: Int? = null,
    val bpm: Int? = null,
    val moods: List<String> = emptyList(),
    val genres: List<String> = emptyList(),
    val playCount: Int? = null,
    val lastPlayedAtIso8601: String? = null,
    val musicFolderId: String? = null,
    val discNumber: Int? = null,
    val trackNumber: Int? = null,
    val discTitle: String? = null,
    val discCoverArtId: String? = null,
    val artistCredits: List<SavedArtistCredit> = emptyList(),
) {
    fun toTrack(): Track =
        Track(
            id = TrackId(id),
            title = title,
            artistId = artistId?.let { ArtistId(it) },
            artistName = artistName,
            albumId = albumId?.let { AlbumId(it) },
            albumTitle = albumTitle,
            albumReleaseYear = albumReleaseYear,
            originalReleaseYear = originalReleaseYear,
            durationSeconds = durationSeconds,
            coverArtId = coverArtId,
            audioInfo = audioInfo?.toAudioInfo(),
            replayGain = null,
            favoritedAtIso8601 = favoritedAtIso8601,
            userRating = userRating,
            bpm = bpm,
            moods = moods,
            genres = genres,
            playCount = playCount,
            lastPlayedAtIso8601 = lastPlayedAtIso8601,
            musicFolderId = musicFolderId,
            discNumber = discNumber,
            trackNumber = trackNumber,
            discTitle = discTitle,
            discCoverArtId = discCoverArtId,
            artistCredits = artistCredits.map { it.toArtistCredit() },
        )

    companion object {
        fun fromTrack(track: Track): SavedTrack =
            SavedTrack(
                id = track.id.value,
                title = track.title,
                artistId = track.artistId?.value,
                artistName = track.artistName,
                albumId = track.albumId?.value,
                albumTitle = track.albumTitle,
                albumReleaseYear = track.albumReleaseYear,
                originalReleaseYear = track.originalReleaseYear,
                durationSeconds = track.durationSeconds,
                coverArtId = track.coverArtId,
                audioInfo = track.audioInfo?.let { SavedAudioInfo.fromAudioInfo(it) },
                favoritedAtIso8601 = track.favoritedAtIso8601,
                userRating = track.userRating,
                bpm = track.bpm,
                moods = track.moods,
                genres = track.genres,
                playCount = track.playCount,
                lastPlayedAtIso8601 = track.lastPlayedAtIso8601,
                musicFolderId = track.musicFolderId,
                discNumber = track.discNumber,
                trackNumber = track.trackNumber,
                discTitle = track.discTitle,
                discCoverArtId = track.discCoverArtId,
                artistCredits = track.artistCredits.map(SavedArtistCredit::fromArtistCredit),
            )
    }
}

@Serializable
data class SavedArtistCredit(
    val id: String? = null,
    val name: String,
) {
    fun toArtistCredit(): ArtistCredit = ArtistCredit(id?.let(::ArtistId), name)

    companion object {
        fun fromArtistCredit(credit: ArtistCredit): SavedArtistCredit =
            SavedArtistCredit(id = credit.id?.value, name = credit.name)
    }
}

@Serializable
data class SavedAudioInfo(
    val codec: String? = null,
    val bitrateKbps: Int? = null,
    val contentType: String? = null,
    val bitDepth: Int? = null,
    val samplingRateHz: Int? = null,
) {
    fun toAudioInfo(): AudioInfo =
        AudioInfo(
            codec = codec,
            bitrateKbps = bitrateKbps,
            contentType = contentType,
            bitDepth = bitDepth,
            samplingRateHz = samplingRateHz,
        )

    companion object {
        fun fromAudioInfo(audioInfo: AudioInfo): SavedAudioInfo =
            SavedAudioInfo(
                codec = audioInfo.codec,
                bitrateKbps = audioInfo.bitrateKbps,
                contentType = audioInfo.contentType,
                bitDepth = audioInfo.bitDepth,
                samplingRateHz = audioInfo.samplingRateHz,
            )
    }
}
