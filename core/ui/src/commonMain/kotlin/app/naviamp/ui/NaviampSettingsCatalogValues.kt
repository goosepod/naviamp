package app.naviamp.ui

import app.naviamp.domain.network.NaviampAppVersion
import app.naviamp.domain.radio.RadioSimilarityMethod
import app.naviamp.domain.settings.AlbumCollectionLayout
import app.naviamp.domain.settings.AlbumSortOrder
import app.naviamp.domain.settings.AppBackgroundStyle
import app.naviamp.domain.settings.ApplicationUpdateChannel
import app.naviamp.domain.settings.ArtistPageStyle
import app.naviamp.domain.settings.AudioOutputDeviceMode
import app.naviamp.domain.settings.AudioOutputDevicePreference
import app.naviamp.domain.settings.AuroraTone
import app.naviamp.domain.settings.DownloadedTrackPlayback
import app.naviamp.domain.settings.InterfaceFontFamily
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.LyricsDisplayPreference
import app.naviamp.domain.settings.LyricsTimingPreference
import app.naviamp.domain.settings.NowPlayingAlbumYearPreference
import app.naviamp.domain.settings.PlaybackTransitionMode
import app.naviamp.domain.settings.PreviousButtonBehavior
import app.naviamp.domain.settings.SampleRateConverter
import app.naviamp.domain.settings.SampleRateMatching
import app.naviamp.domain.settings.StreamBitrateKbpsOptions
import app.naviamp.domain.settings.StreamQualityMode
import app.naviamp.domain.settings.StreamQualityPreference
import app.naviamp.domain.settings.StreamingCodec
import app.naviamp.domain.settings.TrackSwipeAction
import app.naviamp.domain.settings.UpNextSelectionBehavior
import app.naviamp.ui.generated.resources.*
import kotlin.math.roundToInt

/*
 * The one wording of each setting value, shared by the Settings definitions and the pages that show them.
 * The TV sheet words album sorting, lyrics timing, crossfade length and the balanced Aurora tone its own way.
 */

internal fun onOffLabel(on: Boolean): NaviampLabel = naviampLabel(if (on) Res.string.tv_on else Res.string.common_off)

internal fun sleepTimerFadeSettingLabel(minutes: Int): NaviampLabel =
    if (minutes == 0) naviampLabel(Res.string.common_off) else naviampLabel(Res.string.settings_minutes_short, minutes)

internal fun crossfadeLengthSettingLabel(seconds: Int): NaviampLabel = naviampLabel(Res.string.settings_seconds_short, seconds)

internal fun prefetchDepthSettingLabel(depth: Int): NaviampLabel =
    if (depth == 0) naviampLabel(Res.string.common_off) else naviampLabel(Res.string.settings_tracks_count, depth)

internal fun PlaybackTransitionMode.settingLabel(): NaviampLabel = naviampLabel(
    when (this) {
        PlaybackTransitionMode.Off -> Res.string.common_off
        PlaybackTransitionMode.Gapless -> Res.string.settings_gapless_title
        PlaybackTransitionMode.Crossfade -> Res.string.settings_crossfade_title
    },
)

internal fun PreviousButtonBehavior.settingLabel(): NaviampLabel = naviampLabel(
    when (this) {
        PreviousButtonBehavior.RestartThenPrevious -> Res.string.settings_previous_restart_first
        PreviousButtonBehavior.AlwaysPrevious -> Res.string.settings_previous_always_previous
    },
)

internal fun UpNextSelectionBehavior.settingLabel(): NaviampLabel = naviampLabel(
    when (this) {
        UpNextSelectionBehavior.MoveSelectedToCurrent -> Res.string.settings_up_next_move_selected
        UpNextSelectionBehavior.SkipToSelected -> Res.string.settings_up_next_skip_selected
    },
)

internal fun StreamQualityPreference.settingLabel(): NaviampLabel = normalized().let { quality ->
    when (quality.mode) {
        StreamQualityMode.Original -> naviampLabel(Res.string.settings_quality_maximum)
        StreamQualityMode.Transcode -> naviampLabel(
            Res.string.smart_playlist_summary_predicate,
            NaviampLabel.Resolved(quality.codec.label),
            naviampLabel(Res.string.settings_quality_kbps, quality.bitrateKbps),
        )
    }
}

internal fun AudioOutputDevicePreference.settingLabel(): NaviampLabel = normalized().let { preference ->
    when (preference.mode) {
        AudioOutputDeviceMode.FollowSystem -> naviampLabel(Res.string.common_default)
        AudioOutputDeviceMode.Pinned ->
            preference.deviceName?.let(NaviampLabel::Resolved) ?: naviampLabel(Res.string.settings_output_pinned)
    }
}

internal fun SampleRateMatching.settingLabel(): NaviampLabel = naviampLabel(
    when (this) {
        SampleRateMatching.Disabled -> Res.string.tv_disabled
        SampleRateMatching.Smart -> Res.string.tv_smart
        SampleRateMatching.Strict -> Res.string.tv_strict
    },
)

internal fun SampleRateConverter.settingLabel(): NaviampLabel = when (this) {
    SampleRateConverter.Linear -> naviampLabel(Res.string.settings2_converter_linear)
    SampleRateConverter.Sinc8 -> naviampLabel(Res.string.settings2_converter_sinc, 8)
    SampleRateConverter.Sinc16 -> naviampLabel(Res.string.settings2_converter_sinc, 16)
    SampleRateConverter.Sinc32 -> naviampLabel(Res.string.settings2_converter_sinc, 32)
    SampleRateConverter.Sinc64 -> naviampLabel(Res.string.settings2_converter_sinc, 64)
}

internal fun DownloadedTrackPlayback.settingLabel(): NaviampLabel = naviampLabel(
    when (this) {
        DownloadedTrackPlayback.PreferDownloaded -> Res.string.settings2_prefer_downloads
        DownloadedTrackPlayback.PreferServer -> Res.string.settings2_prefer_server
    },
)

internal fun AppBackgroundStyle.settingLabel(): NaviampLabel = naviampLabel(
    when (this) {
        AppBackgroundStyle.Aurora -> Res.string.tv_aurora
        AppBackgroundStyle.AlbumBlur -> Res.string.tv_album_blur
        AppBackgroundStyle.SingleColor -> Res.string.tv_single_color_uppercase
    },
)

internal fun AuroraTone.settingLabel(): NaviampLabel = naviampLabel(
    when (this) {
        AuroraTone.Light -> Res.string.aurora_tone_light
        AuroraTone.Dark -> Res.string.aurora_tone_balanced
        AuroraTone.DeepDark -> Res.string.aurora_tone_dark
    },
)

internal fun backgroundHueLabel(degrees: Int): NaviampLabel = naviampLabel(Res.string.aurora_angle_value, degrees)

/** Saturation and brightness are both read as a percentage. */
internal fun backgroundPercentLabel(percent: Int): NaviampLabel = naviampLabel(Res.string.tv_percentage_value, percent)

internal fun InterfaceSettings.backgroundHueLabel(): NaviampLabel? =
    backgroundHsv()?.let { backgroundHueLabel((it[0] * 360f).roundToInt()) }

internal fun InterfaceSettings.backgroundSaturationLabel(): NaviampLabel? =
    backgroundHsv()?.let { backgroundPercentLabel((it[1] * 100f).roundToInt()) }

internal fun InterfaceSettings.backgroundBrightnessLabel(): NaviampLabel? =
    backgroundHsv()?.let { backgroundPercentLabel((it[2] * 100f).roundToInt()) }

private fun InterfaceSettings.backgroundHsv(): FloatArray? =
    naviampColorFromHex(normalized().singleColorHex)?.let(::naviampColorToHsv)

/** The stored typeface; the Font page itself says when an installed font is missing on this device. */
internal fun InterfaceSettings.fontSettingLabel(): NaviampLabel =
    normalized().installedFontFamily?.let(NaviampLabel::Resolved) ?: fontFamily.settingLabel()

internal fun InterfaceFontFamily.settingLabel(): NaviampLabel = when (this) {
    // Typeface names are proper names and stay untranslated.
    InterfaceFontFamily.NunitoSans -> NaviampLabel.Resolved("Nunito Sans")
    InterfaceFontFamily.Inter -> NaviampLabel.Resolved("Inter")
    InterfaceFontFamily.System -> naviampLabel(Res.string.settings_font_system)
}

internal fun NowPlayingAlbumYearPreference.settingLabel(): NaviampLabel = naviampLabel(
    when (this) {
        NowPlayingAlbumYearPreference.Original -> Res.string.settings_now_playing_year_original
        NowPlayingAlbumYearPreference.Release -> Res.string.settings_now_playing_year_release
    },
)

internal fun LyricsTimingPreference.settingLabel(): NaviampLabel = naviampLabel(
    when (this) {
        LyricsTimingPreference.FirstAvailable -> Res.string.settings_lyrics_timing_first
        LyricsTimingPreference.Plain -> Res.string.settings_lyrics_timing_plain
        LyricsTimingPreference.LineSynced -> Res.string.settings_lyrics_timing_synced
        LyricsTimingPreference.WordSynced -> Res.string.settings_lyrics_timing_word
    },
)

internal fun LyricsDisplayPreference.settingLabel(): NaviampLabel = naviampLabel(
    when (this) {
        LyricsDisplayPreference.MatchDownload -> Res.string.settings_lyrics_display_match_download
        LyricsDisplayPreference.Plain -> Res.string.settings_lyrics_timing_plain
        LyricsDisplayPreference.LineSynced -> Res.string.settings_lyrics_timing_synced
        LyricsDisplayPreference.WordSynced -> Res.string.settings_lyrics_timing_word
    },
)

internal fun TrackSwipeAction.settingLabel(): NaviampLabel = naviampLabel(
    when (this) {
        TrackSwipeAction.None -> Res.string.settings2_swipe_no_action
        TrackSwipeAction.Play -> Res.string.transport_play
        TrackSwipeAction.PlayNext -> Res.string.tv_play_next
        TrackSwipeAction.AddToQueue -> Res.string.mix_add_to_queue
        TrackSwipeAction.AddToPlaylist -> Res.string.action_add_to_playlist
        TrackSwipeAction.Download -> Res.string.settings2_swipe_download
        TrackSwipeAction.StartRadio -> Res.string.tv_start_radio
        TrackSwipeAction.ToggleFavorite -> Res.string.settings2_swipe_toggle_favorite
        TrackSwipeAction.GoToAlbum -> Res.string.playlist_item_go_album
        TrackSwipeAction.GoToArtist -> Res.string.playlist_item_go_artist
        TrackSwipeAction.Remove -> Res.string.mix_remove
        TrackSwipeAction.MoveUp -> Res.string.home_settings_move_up
        TrackSwipeAction.MoveDown -> Res.string.home_settings_move_down
        TrackSwipeAction.MoveToTop -> Res.string.playlist_item_move_top
        TrackSwipeAction.MoveToBottom -> Res.string.playlist_item_move_bottom
    },
)

internal fun AlbumCollectionLayout.settingLabel(): NaviampLabel = naviampLabel(
    when (this) {
        AlbumCollectionLayout.List -> Res.string.settings_media_layout_list
        AlbumCollectionLayout.Grid -> Res.string.settings_media_layout_grid
    },
)

internal fun AlbumSortOrder.settingLabel(): NaviampLabel = naviampLabel(
    when (this) {
        AlbumSortOrder.ReleaseYearAscending -> Res.string.settings2_album_sort_oldest
        AlbumSortOrder.ReleaseYearDescending -> Res.string.settings2_album_sort_newest
        AlbumSortOrder.Title -> Res.string.tv_album_sort_title
    },
)

internal fun ArtistPageStyle.settingLabel(): NaviampLabel = naviampLabel(
    when (this) {
        ArtistPageStyle.Standard -> Res.string.settings_artist_page_style_standard
        ArtistPageStyle.Immersive -> Res.string.settings_artist_page_style_immersive
    },
)

internal fun RadioSimilarityMethod.settingLabel(): NaviampLabel = naviampLabel(
    when (this) {
        RadioSimilarityMethod.SonicSimilarity -> Res.string.settings_related_sonic_similarity
        RadioSimilarityMethod.InstantMix -> Res.string.radio_instant_mix
    },
)

internal fun ApplicationUpdateChannel.settingLabel(): NaviampLabel = naviampLabel(
    when (this) {
        ApplicationUpdateChannel.Stable -> Res.string.settings2_update_channel_stable
        ApplicationUpdateChannel.Beta -> Res.string.settings2_update_channel_beta
    },
)

internal fun InterfaceSettings.updateChannelLabel(): NaviampLabel =
    (applicationUpdateChannel ?: defaultApplicationUpdateChannel(NaviampAppVersion)).settingLabel()

internal fun offeredTransitionModes(capabilities: NaviampShellCapabilitiesUi): List<PlaybackTransitionMode> =
    PlaybackTransitionMode.entries.filter { mode ->
        when (mode) {
            PlaybackTransitionMode.Off -> true
            PlaybackTransitionMode.Gapless -> capabilities.gapless
            PlaybackTransitionMode.Crossfade -> capabilities.crossfade
        }
    }

/** What the quality editor offers: the original file, or a codec and a bitrate. */
internal fun streamQualityOptionLabels(): List<NaviampLabel> =
    listOf(naviampLabel(Res.string.settings_quality_maximum)) +
        StreamingCodec.entries.map { NaviampLabel.Resolved(it.label) } +
        StreamBitrateKbpsOptions.map { naviampLabel(Res.string.settings_quality_kbps, it) }

/** The storage locations Naviamp names itself; the others carry the device's own names. */
internal fun storageLocationOptionLabels(): List<NaviampLabel> =
    listOf(naviampLabel(Res.string.storage_location_app), naviampLabel(Res.string.storage_location_custom))
