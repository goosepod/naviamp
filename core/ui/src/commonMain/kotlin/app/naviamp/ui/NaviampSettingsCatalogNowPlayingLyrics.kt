package app.naviamp.ui

import app.naviamp.domain.settings.LyricsDisplayPreference
import app.naviamp.domain.settings.LyricsTimingPreference
import app.naviamp.domain.settings.NowPlayingAlbumYearPreference
import app.naviamp.domain.settings.effectiveLyricsTimingPreference
import app.naviamp.ui.generated.resources.*

internal fun nowPlayingLyricsSettingDefinitions(): List<NaviampSettingDefinition> =
    listOf(
        setting(
            NaviampSettingIds.NowPlayingFillArtwork, NaviampSettingsSections.NowPlayingDisplay,
            Res.string.settings_fill_now_playing_artwork, NaviampSettingControl.Toggle,
            summary = Res.string.settings_fill_now_playing_artwork_description,
            value = { onOffLabel(it.interfaceSettings.nowPlaying.fillArtworkArea) },
        ),
        setting(
            NaviampSettingIds.NowPlayingShowAlbumYear, NaviampSettingsSections.NowPlayingDisplay,
            Res.string.settings_now_playing_show_album_year, NaviampSettingControl.Toggle,
            televisionCategory = TelevisionSettingsCategory.Display,
            value = { onOffLabel(it.interfaceSettings.nowPlaying.showAlbumYear) },
        ),
        setting(
            NaviampSettingIds.NowPlayingAlbumYearFormat, NaviampSettingsSections.NowPlayingDisplay,
            Res.string.settings_now_playing_year_title, NaviampSettingControl.Choice,
            dependsOn = NaviampSettingIds.NowPlayingShowAlbumYear,
            dependencyExplanation = Res.string.settings3_requires_on,
            enabled = { it.interfaceSettings.nowPlaying.showAlbumYear },
            value = { it.interfaceSettings.nowPlaying.albumYearPreference.settingLabel() },
            options = { NowPlayingAlbumYearPreference.entries.map { it.settingLabel() } },
        ),
        setting(
            NaviampSettingIds.NowPlayingShowTrackCover, NaviampSettingsSections.NowPlayingDisplay,
            Res.string.settings_now_playing_show_track_cover, NaviampSettingControl.Toggle,
            summary = Res.string.settings_now_playing_show_track_cover_subtitle,
            televisionCategory = TelevisionSettingsCategory.Display,
            value = { onOffLabel(it.interfaceSettings.nowPlaying.showTrackCover) },
        ),
        setting(
            NaviampSettingIds.NowPlayingShowAudioInfo, NaviampSettingsSections.NowPlayingDisplay,
            Res.string.settings_now_playing_show_audio_info, NaviampSettingControl.Toggle,
            televisionCategory = TelevisionSettingsCategory.Display,
            value = { onOffLabel(it.interfaceSettings.nowPlaying.showAudioInfo) },
        ),
        setting(
            NaviampSettingIds.NowPlayingShowPlaybackSource, NaviampSettingsSections.NowPlayingDisplay,
            Res.string.settings_now_playing_show_playback_source, NaviampSettingControl.Toggle,
            summary = Res.string.settings_now_playing_show_playback_source_subtitle,
            televisionCategory = TelevisionSettingsCategory.Display,
            value = { onOffLabel(it.interfaceSettings.nowPlaying.showPlaybackSource) },
        ),
        setting(
            NaviampSettingIds.NowPlayingShowVolumeBar, NaviampSettingsSections.NowPlayingDisplay,
            Res.string.settings_now_playing_show_volume_bar, NaviampSettingControl.Toggle,
            available = { it.capabilities.softwareVolumeControl },
            value = { onOffLabel(it.interfaceSettings.nowPlaying.showVolumeBar) },
        ),
        setting(
            NaviampSettingIds.NowPlayingSplitBackgroundOpacity, NaviampSettingsSections.NowPlayingDisplay,
            Res.string.settings_now_playing_split_background_opacity, NaviampSettingControl.Slider,
            value = { naviampLabel(Res.string.settings_now_playing_split_background_opacity_value, it.interfaceSettings.normalized().nowPlaying.splitPaneBackgroundOpacityPercent) },
        ),
        setting(
            NaviampSettingIds.NowPlayingScrollTitle, NaviampSettingsSections.NowPlayingDisplay,
            Res.string.settings_now_playing_scroll_track, NaviampSettingControl.Toggle,
            value = { onOffLabel(it.interfaceSettings.nowPlaying.scrollTrackTitle) },
        ),
        setting(
            NaviampSettingIds.NowPlayingScrollArtist, NaviampSettingsSections.NowPlayingDisplay,
            Res.string.settings_now_playing_scroll_artist, NaviampSettingControl.Toggle,
            value = { onOffLabel(it.interfaceSettings.nowPlaying.scrollArtistName) },
        ),
        setting(
            NaviampSettingIds.NowPlayingScrollAlbum, NaviampSettingsSections.NowPlayingDisplay,
            Res.string.settings_now_playing_scroll_album, NaviampSettingControl.Toggle,
            value = { onOffLabel(it.interfaceSettings.nowPlaying.scrollAlbumName) },
        ),
        setting(
            NaviampSettingIds.NowPlayingKeepTvControlsVisible, NaviampSettingsSections.NowPlayingDisplay,
            Res.string.tv_keep_now_playing_controls_visible, NaviampSettingControl.Toggle,
            televisionCategory = TelevisionSettingsCategory.Display,
            available = { it.television },
            value = { onOffLabel(it.interfaceSettings.nowPlaying.keepTelevisionControlsVisible) },
        ),
        setting(
            NaviampSettingIds.NowPlayingWaveforms, NaviampSettingsSections.Waveforms,
            Res.string.settings_waveforms_generate, NaviampSettingControl.Toggle,
            value = { onOffLabel(it.cache.waveformsEnabled) },
        ),
        // The TV sheet has no waveform switch, so its row is never disabled.
        setting(
            NaviampSettingIds.NowPlayingWaveformDetail, NaviampSettingsSections.Waveforms,
            Res.string.settings_waveforms_detail_title, NaviampSettingControl.Choice,
            televisionCategory = TelevisionSettingsCategory.Display,
            dependsOn = NaviampSettingIds.NowPlayingWaveforms,
            dependencyExplanation = Res.string.settings3_requires_on,
            enabled = { it.television || it.cache.waveformsEnabled },
            value = { naviampLabel(Res.string.settings_steps_count, it.cache.normalized().waveformBucketCount) },
            options = { WaveformBucketCountOptions.map { naviampLabel(Res.string.settings_steps_count, it) } },
        ),
        setting(
            NaviampSettingIds.LyricsOnline, NaviampSettingsSections.Lyrics,
            Res.string.settings_lyrics_download, NaviampSettingControl.Toggle,
            televisionCategory = TelevisionSettingsCategory.Lyrics,
            value = { onOffLabel(it.playback.lrclibLyricsEnabled) },
        ),
        setting(
            NaviampSettingIds.LyricsDownloadTiming, NaviampSettingsSections.Lyrics,
            Res.string.settings_lyrics_download_timing, NaviampSettingControl.Choice,
            televisionCategory = TelevisionSettingsCategory.Lyrics,
            value = { it.playback.effectiveLyricsTimingPreference().settingLabel() },
            options = { LyricsTimingPreference.entries.map { it.settingLabel() } },
        ),
        setting(
            NaviampSettingIds.LyricsDisplayTiming, NaviampSettingsSections.Lyrics,
            Res.string.settings_lyrics_display_timing, NaviampSettingControl.Choice,
            televisionCategory = TelevisionSettingsCategory.Lyrics,
            value = { it.playback.lyricsDisplayPreference.settingLabel() },
            options = { LyricsDisplayPreference.entries.map { it.settingLabel() } },
        ),
        setting(
            NaviampSettingIds.LyricsSearchOrder, NaviampSettingsSections.Lyrics,
            Res.string.settings_lyrics_search_order, NaviampSettingControl.Destination,
        ),
        setting(
            NaviampSettingIds.NowPlayingSwipeLibraryRight, NaviampSettingsSections.SwipeActions,
            Res.string.settings2_swipe_library_right, NaviampSettingControl.Choice,
            summary = Res.string.settings2_swipe_library_subtitle,
            value = { it.interfaceSettings.trackSwipes.libraryRight.settingLabel() },
            options = { trackSwipeChoices(NaviampSettingIds.NowPlayingSwipeLibraryRight).map { it.settingLabel() } },
        ),
        setting(
            NaviampSettingIds.NowPlayingSwipeLibraryLeft, NaviampSettingsSections.SwipeActions,
            Res.string.settings2_swipe_library_left, NaviampSettingControl.Choice,
            summary = Res.string.settings2_swipe_library_subtitle,
            value = { it.interfaceSettings.trackSwipes.libraryLeft.settingLabel() },
            options = { trackSwipeChoices(NaviampSettingIds.NowPlayingSwipeLibraryLeft).map { it.settingLabel() } },
        ),
        setting(
            NaviampSettingIds.NowPlayingSwipeQueueRight, NaviampSettingsSections.SwipeActions,
            Res.string.settings2_swipe_queue_right, NaviampSettingControl.Choice,
            summary = Res.string.settings2_swipe_queue_subtitle,
            value = { it.interfaceSettings.trackSwipes.queueRight.settingLabel() },
            options = { trackSwipeChoices(NaviampSettingIds.NowPlayingSwipeQueueRight).map { it.settingLabel() } },
        ),
        setting(
            NaviampSettingIds.NowPlayingSwipeQueueLeft, NaviampSettingsSections.SwipeActions,
            Res.string.settings2_swipe_queue_left, NaviampSettingControl.Choice,
            summary = Res.string.settings2_swipe_queue_subtitle,
            value = { it.interfaceSettings.trackSwipes.queueLeft.settingLabel() },
            options = { trackSwipeChoices(NaviampSettingIds.NowPlayingSwipeQueueLeft).map { it.settingLabel() } },
        ),
        setting(
            NaviampSettingIds.NowPlayingSwipeRelatedRight, NaviampSettingsSections.SwipeActions,
            Res.string.settings2_swipe_related_right, NaviampSettingControl.Choice,
            summary = Res.string.settings2_swipe_related_subtitle,
            value = { it.interfaceSettings.trackSwipes.relatedRight.settingLabel() },
            options = { trackSwipeChoices(NaviampSettingIds.NowPlayingSwipeRelatedRight).map { it.settingLabel() } },
        ),
        setting(
            NaviampSettingIds.NowPlayingSwipeRelatedLeft, NaviampSettingsSections.SwipeActions,
            Res.string.settings2_swipe_related_left, NaviampSettingControl.Choice,
            summary = Res.string.settings2_swipe_related_subtitle,
            value = { it.interfaceSettings.trackSwipes.relatedLeft.settingLabel() },
            options = { trackSwipeChoices(NaviampSettingIds.NowPlayingSwipeRelatedLeft).map { it.settingLabel() } },
        ),
        setting(
            NaviampSettingIds.NowPlayingSwipePlaylistEditRight, NaviampSettingsSections.SwipeActions,
            Res.string.settings2_swipe_playlist_edit_right, NaviampSettingControl.Choice,
            summary = Res.string.settings2_swipe_playlist_edit_subtitle,
            value = { it.interfaceSettings.trackSwipes.playlistEditRight.settingLabel() },
            options = { trackSwipeChoices(NaviampSettingIds.NowPlayingSwipePlaylistEditRight).map { it.settingLabel() } },
        ),
        setting(
            NaviampSettingIds.NowPlayingSwipePlaylistEditLeft, NaviampSettingsSections.SwipeActions,
            Res.string.settings2_swipe_playlist_edit_left, NaviampSettingControl.Choice,
            summary = Res.string.settings2_swipe_playlist_edit_subtitle,
            value = { it.interfaceSettings.trackSwipes.playlistEditLeft.settingLabel() },
            options = { trackSwipeChoices(NaviampSettingIds.NowPlayingSwipePlaylistEditLeft).map { it.settingLabel() } },
        ),
        setting(
            NaviampSettingIds.NowPlayingSwipeDownloadsRight, NaviampSettingsSections.SwipeActions,
            Res.string.settings2_swipe_downloads_right, NaviampSettingControl.Choice,
            summary = Res.string.settings2_swipe_downloads_subtitle,
            value = { it.interfaceSettings.trackSwipes.downloadsRight.settingLabel() },
            options = { trackSwipeChoices(NaviampSettingIds.NowPlayingSwipeDownloadsRight).map { it.settingLabel() } },
        ),
        setting(
            NaviampSettingIds.NowPlayingSwipeDownloadsLeft, NaviampSettingsSections.SwipeActions,
            Res.string.settings2_swipe_downloads_left, NaviampSettingControl.Choice,
            summary = Res.string.settings2_swipe_downloads_subtitle,
            value = { it.interfaceSettings.trackSwipes.downloadsLeft.settingLabel() },
            options = { trackSwipeChoices(NaviampSettingIds.NowPlayingSwipeDownloadsLeft).map { it.settingLabel() } },
        ),
    )
