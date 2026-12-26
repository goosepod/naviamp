package app.naviamp.ui

import androidx.compose.ui.graphics.vector.ImageVector
import app.naviamp.domain.settings.CacheSettings
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.ui.generated.resources.*
import kotlin.jvm.JvmInline
import org.jetbrains.compose.resources.StringResource

enum class NaviampSettingsGroup(val title: StringResource) {
    Listening(Res.string.settings3_group_listening),
    Personalization(Res.string.settings3_group_personalization),
    System(Res.string.settings3_group_system),
}

/** The Settings categories in display order; [id] is stable across releases and languages. */
enum class NaviampSettingsCategory(
    val id: String,
    val group: NaviampSettingsGroup,
    val title: StringResource,
    val subtitle: StringResource,
    val icon: ImageVector,
) {
    Playback(
        "playback", NaviampSettingsGroup.Listening,
        Res.string.settings_category_playback_title, Res.string.settings3_category_playback_subtitle,
        NaviampTransportIcons.Play,
    ),
    AudioQuality(
        "audio_quality", NaviampSettingsGroup.Listening,
        Res.string.settings3_category_audio_quality_title, Res.string.settings3_category_audio_quality_subtitle,
        NaviampTransportIcons.Volume,
    ),
    DownloadsCache(
        "downloads_cache", NaviampSettingsGroup.Listening,
        Res.string.settings3_category_downloads_cache_title, Res.string.settings3_category_downloads_cache_subtitle,
        NaviampIcons.Downloads,
    ),
    Appearance(
        "appearance", NaviampSettingsGroup.Personalization,
        Res.string.settings3_category_appearance_title, Res.string.settings3_category_appearance_subtitle,
        NaviampIcons.Experience,
    ),
    NowPlayingLyrics(
        "now_playing_lyrics", NaviampSettingsGroup.Personalization,
        Res.string.settings3_category_now_playing_lyrics_title, Res.string.settings3_category_now_playing_lyrics_subtitle,
        NaviampTransportIcons.Lyrics,
    ),
    LibraryRadio(
        "library_radio", NaviampSettingsGroup.Personalization,
        Res.string.settings3_category_library_radio_title, Res.string.settings3_category_library_radio_subtitle,
        NaviampIcons.Library,
    ),
    ServersLibraries(
        "servers_libraries", NaviampSettingsGroup.System,
        Res.string.settings3_category_servers_libraries_title, Res.string.settings3_category_servers_libraries_subtitle,
        NaviampIcons.Cache,
    ),
    ConnectedDevices(
        "connected_devices", NaviampSettingsGroup.System,
        Res.string.settings3_category_connected_devices_title, Res.string.settings3_category_connected_devices_subtitle,
        NaviampIcons.Player,
    ),
    AppLanguage(
        "app_language", NaviampSettingsGroup.System,
        Res.string.settings3_category_app_language_title, Res.string.settings3_category_app_language_subtitle,
        NaviampIcons.Globe,
    ),
    AboutDiagnostics(
        "about_diagnostics", NaviampSettingsGroup.System,
        Res.string.settings3_category_about_diagnostics_title, Res.string.settings3_category_about_diagnostics_subtitle,
        NaviampIcons.Info,
    ),
}

internal data class NaviampSettingsSection(
    val id: String,
    val category: NaviampSettingsCategory,
    val title: StringResource?,
    /** Its settings are on a page of their own below the category page, headed by [title]. */
    val ownPage: Boolean = false,
)

/** Identifies one setting for search, focus, highlight and parity checks. Never reuse or rename a value. */
@JvmInline
value class NaviampSettingId(val value: String)

enum class NaviampSettingControl { Toggle, Choice, Slider, TextField, Action, Destination, Info }

/** What the running device and its connections offer beyond the shell capabilities. Everything is absent by default. */
internal data class NaviampSettingsHostState(
    val connecting: Boolean = false,
    val connected: Boolean = false,
    val sourceStatus: Boolean = false,
    val serverVersion: Boolean = false,
    val outputDeviceSelection: Boolean = false,
    val downloadLocations: Boolean = false,
    val cacheLocations: Boolean = false,
    val similarityTestSupported: Boolean = false,
    val similarityTestRunning: Boolean = false,
    val connectProblem: Boolean = false,
    val canAdvertise: Boolean = false,
    val canDiscover: Boolean = false,
    val controllingDevice: Boolean = false,
    val trustedDevices: Boolean = false,
    val debugReport: Boolean = false,
    val statsForNerds: Boolean = false,
    val updateOffer: Boolean = false,
)

internal data class NaviampSettingsContext(
    val capabilities: NaviampShellCapabilitiesUi,
    val television: Boolean,
    val connectAvailable: Boolean,
    val screenAwakeAvailable: Boolean,
    val interfaceSettings: InterfaceSettings,
    val playback: PlaybackSettings,
    val cache: CacheSettings,
    val host: NaviampSettingsHostState = NaviampSettingsHostState(),
) {
    val settingsSyncAvailable: Boolean
        get() = capabilities.settingsImportExport && capabilities.fileSelection
}

/**
 * One control in Settings. Pages stay hand-built; this is the index that search, restore, highlight and
 * parity checks read. A setting that is not [available] does not exist on this device and account; one that
 * is not [visible] exists, but its page hides it for now; one that is not [enabled] is shown but cannot be used.
 */
internal data class NaviampSettingDefinition(
    val id: NaviampSettingId,
    val section: NaviampSettingsSection,
    val title: StringResource,
    val summary: StringResource? = null,
    val aliases: List<StringResource> = emptyList(),
    val control: NaviampSettingControl,
    /** Sits inside a section that starts collapsed. */
    val advanced: Boolean = false,
    /** Holds a secret, an address or text the user typed: [value] stays null and must never be indexed. */
    val private: Boolean = false,
    /** Where the TV sheet lists this setting; null when TV does not have it. */
    val televisionCategory: TelevisionSettingsCategory? = null,
    val dependsOn: NaviampSettingId? = null,
    /** Says what [dependsOn] must be set to; its one argument is the title of that setting. */
    val dependencyExplanation: StringResource? = null,
    /** Depends on capabilities, platform, connection and host state only, never on another setting's value. */
    val available: (NaviampSettingsContext) -> Boolean = { true },
    /** False while the current value of [dependsOn] makes the page hide this setting. */
    val visible: (NaviampSettingsContext) -> Boolean = { true },
    val enabled: (NaviampSettingsContext) -> Boolean = { true },
    val value: (NaviampSettingsContext) -> NaviampLabel? = { null },
    /** The wording of every option a choice offers here, so that search finds it. Never the stored one alone. */
    val options: (NaviampSettingsContext) -> List<NaviampLabel> = { emptyList() },
)

internal object NaviampSettingsCatalog {
    /** Every setting, in category, section and row order. */
    val definitions: List<NaviampSettingDefinition> = listOf(
        playbackSettingDefinitions(),
        audioQualitySettingDefinitions(),
        downloadsCacheSettingDefinitions(),
        appearanceSettingDefinitions(),
        nowPlayingLyricsSettingDefinitions(),
        libraryRadioSettingDefinitions(),
        serversLibrariesSettingDefinitions(),
        connectedDevicesSettingDefinitions(),
        appLanguageSettingDefinitions(),
        aboutDiagnosticsSettingDefinitions(),
    ).flatten()

    private val byId = definitions.associateBy { it.id }

    fun definition(id: NaviampSettingId): NaviampSettingDefinition? = byId[id]

    /** Categories with at least one available setting. */
    fun categories(context: NaviampSettingsContext): List<NaviampSettingsCategory> {
        val present = available(context).mapTo(mutableSetOf()) { it.section.category }
        return NaviampSettingsCategory.entries.filter { it in present }
    }

    /** Every setting that exists here, including those a page hides for now. Search indexes these. */
    fun available(context: NaviampSettingsContext): List<NaviampSettingDefinition> =
        definitions.filter { it.available(context) }

    fun inCategory(category: NaviampSettingsCategory, context: NaviampSettingsContext): List<NaviampSettingDefinition> =
        available(context).filter { it.section.category == category }

    /** The settings the page of [category] shows now. */
    fun shown(category: NaviampSettingsCategory, context: NaviampSettingsContext): List<NaviampSettingDefinition> =
        inCategory(category, context).filter { it.visible(context) }
}

/** Builds a definition; a setting without a [televisionCategory] is never available on TV. */
internal fun setting(
    id: NaviampSettingId,
    section: NaviampSettingsSection,
    title: StringResource,
    control: NaviampSettingControl,
    summary: StringResource? = null,
    aliases: List<StringResource> = emptyList(),
    advanced: Boolean = false,
    private: Boolean = false,
    televisionCategory: TelevisionSettingsCategory? = null,
    dependsOn: NaviampSettingId? = null,
    dependencyExplanation: StringResource? = null,
    available: (NaviampSettingsContext) -> Boolean = { true },
    visible: (NaviampSettingsContext) -> Boolean = { true },
    enabled: (NaviampSettingsContext) -> Boolean = { true },
    value: (NaviampSettingsContext) -> NaviampLabel? = { null },
    options: (NaviampSettingsContext) -> List<NaviampLabel> = { emptyList() },
) = NaviampSettingDefinition(
    id = id,
    section = section,
    title = title,
    summary = summary,
    aliases = aliases,
    control = control,
    advanced = advanced,
    private = private,
    televisionCategory = televisionCategory,
    dependsOn = dependsOn,
    dependencyExplanation = dependencyExplanation,
    available = { context -> (!context.television || televisionCategory != null) && available(context) },
    visible = visible,
    enabled = enabled,
    value = value,
    options = options,
)

internal object NaviampSettingsSections {
    val BetweenSongs = NaviampSettingsSection("playback.between_songs", NaviampSettingsCategory.Playback, Res.string.settings3_section_between_songs)
    val VolumeSound = NaviampSettingsSection("playback.volume_sound", NaviampSettingsCategory.Playback, Res.string.settings3_section_volume_sound)
    val PlaybackDefaults = NaviampSettingsSection("playback.playback_defaults", NaviampSettingsCategory.Playback, Res.string.settings3_section_playback_defaults)
    val QueueControls = NaviampSettingsSection("playback.queue_controls", NaviampSettingsCategory.Playback, Res.string.settings3_section_queue_controls)
    val StreamingQuality = NaviampSettingsSection("audio_quality.streaming_quality", NaviampSettingsCategory.AudioQuality, Res.string.settings3_section_streaming_quality)
    val AudioOutput = NaviampSettingsSection("audio_quality.audio_output", NaviampSettingsCategory.AudioQuality, Res.string.settings3_section_audio_output)
    val AdvancedAudio = NaviampSettingsSection("audio_quality.advanced_audio", NaviampSettingsCategory.AudioQuality, Res.string.settings3_section_advanced_audio)
    val Downloads = NaviampSettingsSection("downloads_cache.downloads", NaviampSettingsCategory.DownloadsCache, Res.string.settings_downloads_title)
    val TemporaryCache = NaviampSettingsSection("downloads_cache.temporary_cache", NaviampSettingsCategory.DownloadsCache, Res.string.settings3_section_temporary_cache)
    val Background = NaviampSettingsSection("appearance.background", NaviampSettingsCategory.Appearance, Res.string.tv_background)
    val Font = NaviampSettingsSection("appearance.font", NaviampSettingsCategory.Appearance, Res.string.settings_font_title)
    val Artwork = NaviampSettingsSection("appearance.artwork", NaviampSettingsCategory.Appearance, Res.string.settings_about_artwork_title)
    val Desktop = NaviampSettingsSection("appearance.desktop", NaviampSettingsCategory.Appearance, Res.string.settings3_section_desktop)
    val NowPlayingDisplay = NaviampSettingsSection("now_playing_lyrics.now_playing_display", NaviampSettingsCategory.NowPlayingLyrics, Res.string.settings3_section_now_playing_display)
    val Waveforms = NaviampSettingsSection("now_playing_lyrics.waveforms", NaviampSettingsCategory.NowPlayingLyrics, Res.string.settings_waveforms_title)
    val Lyrics = NaviampSettingsSection("now_playing_lyrics.lyrics", NaviampSettingsCategory.NowPlayingLyrics, Res.string.settings_lyrics_title)
    val SwipeActions = NaviampSettingsSection("now_playing_lyrics.swipe_actions", NaviampSettingsCategory.NowPlayingLyrics, Res.string.settings2_swipe_actions_title, ownPage = true)
    val Home = NaviampSettingsSection("library_radio.home", NaviampSettingsCategory.LibraryRadio, Res.string.home_music_title)
    val Albums = NaviampSettingsSection("library_radio.albums", NaviampSettingsCategory.LibraryRadio, Res.string.library_view_albums)
    val ArtistDetails = NaviampSettingsSection("library_radio.artist_details", NaviampSettingsCategory.LibraryRadio, Res.string.settings_experience_artist_details_title)
    val Radio = NaviampSettingsSection("library_radio.radio", NaviampSettingsCategory.LibraryRadio, Res.string.settings_experience_related_tracks_title)
    val Connections = NaviampSettingsSection("servers_libraries.connections", NaviampSettingsCategory.ServersLibraries, Res.string.settings_source_connections_title)
    val ThisDevice = NaviampSettingsSection("connected_devices.this_device", NaviampSettingsCategory.ConnectedDevices, Res.string.connect_this_device)
    val YourDevices = NaviampSettingsSection("connected_devices.your_devices", NaviampSettingsCategory.ConnectedDevices, Res.string.connect_your_devices)
    val Language = NaviampSettingsSection("app_language.language", NaviampSettingsCategory.AppLanguage, Res.string.settings_language_title)
    val KeyboardShortcuts = NaviampSettingsSection("app_language.keyboard_shortcuts", NaviampSettingsCategory.AppLanguage, Res.string.settings2_keyboard_shortcuts_title)
    val Updates = NaviampSettingsSection("app_language.updates", NaviampSettingsCategory.AppLanguage, Res.string.settings3_section_updates)
    val SettingsTransfer = NaviampSettingsSection("app_language.settings_transfer", NaviampSettingsCategory.AppLanguage, Res.string.settings3_section_settings_transfer)
    val Display = NaviampSettingsSection("app_language.display", NaviampSettingsCategory.AppLanguage, Res.string.tv_display)
    val About = NaviampSettingsSection("about_diagnostics.about", NaviampSettingsCategory.AboutDiagnostics, Res.string.settings_category_about_title)
    val Diagnostics = NaviampSettingsSection("about_diagnostics.diagnostics", NaviampSettingsCategory.AboutDiagnostics, Res.string.tv_diagnostics)
    val LocalData = NaviampSettingsSection("about_diagnostics.local_data", NaviampSettingsCategory.AboutDiagnostics, Res.string.settings_local_data_title)
}

object NaviampSettingIds {
    val PlaybackTransition = NaviampSettingId("playback.transition")
    val PlaybackCrossfadeLength = NaviampSettingId("playback.crossfade_length")
    val PlaybackSleepTimerFade = NaviampSettingId("playback.sleep_timer_fade")
    val PlaybackLoudnessLeveling = NaviampSettingId("playback.loudness_leveling")
    val PlaybackReplayGainPreamp = NaviampSettingId("playback.replay_gain_preamp")
    val PlaybackReplayGainInspector = NaviampSettingId("playback.replay_gain_inspector")
    val PlaybackEqualizer = NaviampSettingId("playback.equalizer")
    val PlaybackAlbumDefaults = NaviampSettingId("playback.album_defaults")
    val PlaybackRemovePlayedTracks = NaviampSettingId("playback.remove_played_tracks")
    val PlaybackPreviousButton = NaviampSettingId("playback.previous_button")
    val PlaybackUpNextSelection = NaviampSettingId("playback.up_next_selection")
    val PlaybackResumeOnOutputReconnect = NaviampSettingId("playback.resume_on_output_reconnect")
    val PlaybackStartOnLaunch = NaviampSettingId("playback.start_on_launch")

    val AudioQualityWifi = NaviampSettingId("audio_quality.wifi")
    val AudioQualityMobileData = NaviampSettingId("audio_quality.mobile_data")
    val AudioQualityUpgradeCached = NaviampSettingId("audio_quality.upgrade_cached")
    val AudioQualityOutputDevice = NaviampSettingId("audio_quality.output_device")
    val AudioQualityStereoDownmix = NaviampSettingId("audio_quality.stereo_downmix")
    val AudioQualitySampleRateMatching = NaviampSettingId("audio_quality.sample_rate_matching")
    val AudioQualityResamplingQuality = NaviampSettingId("audio_quality.resampling_quality")

    val DownloadsQuality = NaviampSettingId("downloads.quality")
    val DownloadsPlaybackPreference = NaviampSettingId("downloads.playback_preference")
    val DownloadsMobileData = NaviampSettingId("downloads.mobile_data")
    val DownloadsOfflineMode = NaviampSettingId("downloads.offline_mode")
    val DownloadsStorageBudget = NaviampSettingId("downloads.storage_budget")
    val DownloadsLocation = NaviampSettingId("downloads.location")
    val DownloadsStorageSummary = NaviampSettingId("downloads.storage_summary")
    val CacheEnabled = NaviampSettingId("cache.enabled")
    val CachePrefetchUnmetered = NaviampSettingId("cache.prefetch_unmetered")
    val CachePrefetchMetered = NaviampSettingId("cache.prefetch_metered")
    val CacheStorageBudget = NaviampSettingId("cache.storage_budget")
    val CacheLocation = NaviampSettingId("cache.location")
    val CacheStorageSummary = NaviampSettingId("cache.storage_summary")

    val AppearanceBackground = NaviampSettingId("appearance.background")
    val AppearanceAlbumBlur = NaviampSettingId("appearance.album_blur")
    val AppearanceAuroraTone = NaviampSettingId("appearance.aurora_tone")
    val AppearanceAuroraColorSteps = NaviampSettingId("appearance.aurora_color_steps")
    val AppearanceAuroraAngle = NaviampSettingId("appearance.aurora_angle")
    val AppearanceColorHex = NaviampSettingId("appearance.color_hex")
    val AppearanceColorHue = NaviampSettingId("appearance.color_hue")
    val AppearanceColorSaturation = NaviampSettingId("appearance.color_saturation")
    val AppearanceColorBrightness = NaviampSettingId("appearance.color_brightness")
    val AppearanceFont = NaviampSettingId("appearance.font")
    val AppearanceSquareAlbumArtwork = NaviampSettingId("appearance.square_album_artwork")
    val AppearanceHoverTooltips = NaviampSettingId("appearance.hover_tooltips")

    val NowPlayingFillArtwork = NaviampSettingId("now_playing.fill_artwork")
    val NowPlayingShowAlbumYear = NaviampSettingId("now_playing.show_album_year")
    val NowPlayingAlbumYearFormat = NaviampSettingId("now_playing.album_year_format")
    val NowPlayingShowTrackCover = NaviampSettingId("now_playing.show_track_cover")
    val NowPlayingShowAudioInfo = NaviampSettingId("now_playing.show_audio_info")
    val NowPlayingShowPlaybackSource = NaviampSettingId("now_playing.show_playback_source")
    val NowPlayingShowVolumeBar = NaviampSettingId("now_playing.show_volume_bar")
    val NowPlayingSplitBackgroundOpacity = NaviampSettingId("now_playing.split_background_opacity")
    val NowPlayingScrollTitle = NaviampSettingId("now_playing.scroll_title")
    val NowPlayingScrollArtist = NaviampSettingId("now_playing.scroll_artist")
    val NowPlayingScrollAlbum = NaviampSettingId("now_playing.scroll_album")
    val NowPlayingKeepTvControlsVisible = NaviampSettingId("now_playing.keep_tv_controls_visible")
    val NowPlayingWaveforms = NaviampSettingId("now_playing.waveforms")
    val NowPlayingWaveformDetail = NaviampSettingId("now_playing.waveform_detail")
    val LyricsOnline = NaviampSettingId("lyrics.online")
    val LyricsDownloadTiming = NaviampSettingId("lyrics.download_timing")
    val LyricsDisplayTiming = NaviampSettingId("lyrics.display_timing")
    val LyricsSearchOrder = NaviampSettingId("lyrics.search_order")
    val NowPlayingSwipeLibraryRight = NaviampSettingId("now_playing.swipe_library_right")
    val NowPlayingSwipeLibraryLeft = NaviampSettingId("now_playing.swipe_library_left")
    val NowPlayingSwipeQueueRight = NaviampSettingId("now_playing.swipe_queue_right")
    val NowPlayingSwipeQueueLeft = NaviampSettingId("now_playing.swipe_queue_left")
    val NowPlayingSwipeRelatedRight = NaviampSettingId("now_playing.swipe_related_right")
    val NowPlayingSwipeRelatedLeft = NaviampSettingId("now_playing.swipe_related_left")
    val NowPlayingSwipePlaylistEditRight = NaviampSettingId("now_playing.swipe_playlist_edit_right")
    val NowPlayingSwipePlaylistEditLeft = NaviampSettingId("now_playing.swipe_playlist_edit_left")
    val NowPlayingSwipeDownloadsRight = NaviampSettingId("now_playing.swipe_downloads_right")
    val NowPlayingSwipeDownloadsLeft = NaviampSettingId("now_playing.swipe_downloads_left")

    val LibraryHomeSections = NaviampSettingId("library.home_sections")
    val LibraryAlbumPresentation = NaviampSettingId("library.album_presentation")
    val LibraryAlbumSortOrder = NaviampSettingId("library.album_sort_order")
    val LibrarySeparateReleaseTypes = NaviampSettingId("library.separate_release_types")
    val LibraryAlbumInformation = NaviampSettingId("library.album_information")
    val LibraryArtistInformation = NaviampSettingId("library.artist_information")
    val LibraryArtistTopTracks = NaviampSettingId("library.artist_top_tracks")
    val LibraryArtistTopTracksLimit = NaviampSettingId("library.artist_top_tracks_limit")
    val LibraryArtistPlaylists = NaviampSettingId("library.artist_playlists")
    val LibraryArtistPlaylistLayout = NaviampSettingId("library.artist_playlist_layout")
    val LibraryArtistAppearanceLayout = NaviampSettingId("library.artist_appearance_layout")
    val LibraryArtistPageStyle = NaviampSettingId("library.artist_page_style")
    val LibraryArtistLogos = NaviampSettingId("library.artist_logos")
    val LibraryFanartTvKey = NaviampSettingId("library.fanart_tv_key")
    val RadioMethod = NaviampSettingId("radio.method")
    val RadioMinimumTracks = NaviampSettingId("radio.minimum_tracks")
    val RadioAutoplay = NaviampSettingId("radio.autoplay")
    val RadioAutoplayMinimumTracks = NaviampSettingId("radio.autoplay_minimum_tracks")
    val RadioSimilarityTest = NaviampSettingId("radio.similarity_test")
    val LibraryRadioDjs = NaviampSettingId("library.radio_djs")

    val ServersConnections = NaviampSettingId("servers.connections")
    val ServersNewConnection = NaviampSettingId("servers.new_connection")
    val ServersEditCurrent = NaviampSettingId("servers.edit_current")
    val ServersStatus = NaviampSettingId("servers.status")

    val DevicesDeviceName = NaviampSettingId("devices.device_name")
    val DevicesRecovery = NaviampSettingId("devices.recovery")
    val DevicesShowCode = NaviampSettingId("devices.show_code")
    val DevicesConnectDevice = NaviampSettingId("devices.connect_device")
    val DevicesStopControlling = NaviampSettingId("devices.stop_controlling")
    val DevicesTrustedDevices = NaviampSettingId("devices.trusted_devices")

    val AppLanguage = NaviampSettingId("app.language")
    val AppKeyboardShortcuts = NaviampSettingId("app.keyboard_shortcuts")
    val AppUpdateNotifications = NaviampSettingId("app.update_notifications")
    val AppUpdateChannel = NaviampSettingId("app.update_channel")
    val AppSyncAuto = NaviampSettingId("app.sync_auto")
    val AppSyncChooseFolder = NaviampSettingId("app.sync_choose_folder")
    val AppSyncNow = NaviampSettingId("app.sync_now")
    val AppSyncExportLocal = NaviampSettingId("app.sync_export_local")
    val AppSyncImport = NaviampSettingId("app.sync_import")
    val AppKeepScreenAwake = NaviampSettingId("app.keep_screen_awake")

    val AboutVersion = NaviampSettingId("about.version")
    val AboutInstallSource = NaviampSettingId("about.install_source")
    val AboutUpdateOffer = NaviampSettingId("about.update_offer")
    val AboutThanks = NaviampSettingId("about.thanks")
    val AboutLicenses = NaviampSettingId("about.licenses")
    val AboutChangelog = NaviampSettingId("about.changelog")
    val AboutFanartTvCredit = NaviampSettingId("about.fanart_tv_credit")
    val DiagnosticsDebugLogging = NaviampSettingId("diagnostics.debug_logging")
    val DiagnosticsDebugLog = NaviampSettingId("diagnostics.debug_log")
    val DiagnosticsClearDebugLog = NaviampSettingId("diagnostics.clear_debug_log")
    val DiagnosticsReport = NaviampSettingId("diagnostics.report")
    val DiagnosticsStatsForNerds = NaviampSettingId("diagnostics.stats_for_nerds")
    val DiagnosticsServerVersion = NaviampSettingId("diagnostics.server_version")
    val DiagnosticsConnectionStatus = NaviampSettingId("diagnostics.connection_status")
    val DiagnosticsRefreshLibrary = NaviampSettingId("diagnostics.refresh_library")
    val DiagnosticsClearCache = NaviampSettingId("diagnostics.clear_cache")
    val DiagnosticsClearLibrary = NaviampSettingId("diagnostics.clear_library")
    val DiagnosticsResetDatabase = NaviampSettingId("diagnostics.reset_database")
}
