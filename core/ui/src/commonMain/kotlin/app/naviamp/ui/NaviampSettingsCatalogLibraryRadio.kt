package app.naviamp.ui

import app.naviamp.domain.radio.RadioSimilarityMethod
import app.naviamp.domain.radio.normalizedRadioMinimumTracks
import app.naviamp.domain.radio.radioSimilarityMethod
import app.naviamp.domain.settings.AlbumCollectionLayout
import app.naviamp.domain.settings.AlbumSortOrder
import app.naviamp.domain.settings.ArtistPageStyle
import app.naviamp.ui.generated.resources.*

internal fun libraryRadioSettingDefinitions(): List<NaviampSettingDefinition> =
    listOf(
        setting(
            NaviampSettingIds.LibraryHomeSections, NaviampSettingsSections.Home,
            Res.string.settings2_home_screen_title, NaviampSettingControl.Destination,
            televisionCategory = TelevisionSettingsCategory.Home,
            value = { naviampLabel(Res.string.settings2_home_sections_count, HomeScreenSectionOptions.size) },
        ),
        setting(
            NaviampSettingIds.LibraryAlbumPresentation, NaviampSettingsSections.Albums,
            Res.string.settings2_album_presentation_title, NaviampSettingControl.Choice,
            value = { it.interfaceSettings.albumCollectionLayout.settingLabel() },
            options = { AlbumCollectionLayout.entries.map { it.settingLabel() } },
        ),
        setting(
            NaviampSettingIds.LibraryAlbumSortOrder, NaviampSettingsSections.Albums,
            Res.string.tv_album_sort_order, NaviampSettingControl.Choice,
            televisionCategory = TelevisionSettingsCategory.Display,
            value = { it.interfaceSettings.albumSortOrder.settingLabel() },
            options = { AlbumSortOrder.entries.map { it.settingLabel() } },
        ),
        setting(
            NaviampSettingIds.LibrarySeparateReleaseTypes, NaviampSettingsSections.Albums,
            Res.string.settings2_separate_release_types, NaviampSettingControl.Toggle,
            summary = Res.string.settings2_separate_release_types_subtitle,
            televisionCategory = TelevisionSettingsCategory.Display,
            value = { onOffLabel(it.interfaceSettings.groupAlbumsByReleaseType) },
        ),
        setting(
            NaviampSettingIds.LibraryAlbumInformation, NaviampSettingsSections.Albums,
            Res.string.settings_show_album_information, NaviampSettingControl.Toggle,
            summary = Res.string.settings_show_album_information_subtitle,
            value = { onOffLabel(it.interfaceSettings.showAlbumInformation) },
        ),
        setting(
            NaviampSettingIds.LibraryArtistInformation, NaviampSettingsSections.ArtistDetails,
            Res.string.settings_show_artist_information, NaviampSettingControl.Toggle,
            summary = Res.string.settings_show_artist_information_subtitle,
            value = { onOffLabel(it.interfaceSettings.showArtistInformation) },
        ),
        setting(
            NaviampSettingIds.LibraryArtistTopTracks, NaviampSettingsSections.ArtistDetails,
            Res.string.settings_show_artist_top_tracks, NaviampSettingControl.Toggle,
            value = { onOffLabel(it.interfaceSettings.showArtistTopTracks) },
        ),
        setting(
            NaviampSettingIds.LibraryArtistTopTracksLimit, NaviampSettingsSections.ArtistDetails,
            Res.string.settings_artist_top_tracks_limit, NaviampSettingControl.Slider,
            dependsOn = NaviampSettingIds.LibraryArtistTopTracks,
            dependencyExplanation = Res.string.settings3_requires_on,
            enabled = { it.interfaceSettings.showArtistTopTracks },
            value = { naviampLabel(Res.string.settings_artist_top_tracks_count, it.interfaceSettings.normalized().artistTopTracksLimit) },
        ),
        setting(
            NaviampSettingIds.LibraryArtistPlaylists, NaviampSettingsSections.ArtistDetails,
            Res.string.settings_show_artist_playlists, NaviampSettingControl.Toggle,
            summary = Res.string.settings_show_artist_playlists_subtitle,
            value = { onOffLabel(it.interfaceSettings.showArtistPlaylists) },
        ),
        setting(
            NaviampSettingIds.LibraryArtistPlaylistLayout, NaviampSettingsSections.ArtistDetails,
            Res.string.settings_artist_playlist_layout, NaviampSettingControl.Choice,
            dependsOn = NaviampSettingIds.LibraryArtistPlaylists,
            dependencyExplanation = Res.string.settings3_requires_on,
            enabled = { it.interfaceSettings.showArtistPlaylists },
            value = { it.interfaceSettings.artistPlaylistLayout.settingLabel() },
            options = { AlbumCollectionLayout.entries.map { it.settingLabel() } },
        ),
        setting(
            NaviampSettingIds.LibraryArtistAppearanceLayout, NaviampSettingsSections.ArtistDetails,
            Res.string.settings_artist_appearance_album_layout, NaviampSettingControl.Choice,
            value = { it.interfaceSettings.artistAppearanceAlbumLayout.settingLabel() },
            options = { AlbumCollectionLayout.entries.map { it.settingLabel() } },
        ),
        setting(
            NaviampSettingIds.LibraryArtistPageStyle, NaviampSettingsSections.ArtistDetails,
            Res.string.settings_artist_page_style, NaviampSettingControl.Choice,
            summary = Res.string.settings_artist_page_style_subtitle,
            televisionCategory = TelevisionSettingsCategory.Display,
            value = { it.interfaceSettings.artistPage.style.settingLabel() },
            options = { ArtistPageStyle.entries.map { it.settingLabel() } },
        ),
        setting(
            NaviampSettingIds.LibraryArtistLogos, NaviampSettingsSections.ArtistDetails,
            Res.string.settings_show_artist_logos, NaviampSettingControl.Toggle,
            televisionCategory = TelevisionSettingsCategory.Display,
            dependsOn = NaviampSettingIds.LibraryArtistPageStyle,
            dependencyExplanation = Res.string.settings3_requires_immersive,
            visible = { !it.television || it.interfaceSettings.artistPage.style == ArtistPageStyle.Immersive },
            enabled = { it.interfaceSettings.artistPage.style == ArtistPageStyle.Immersive },
            value = { onOffLabel(it.interfaceSettings.artistPage.showArtistLogos) },
        ),
        setting(
            NaviampSettingIds.LibraryFanartTvKey, NaviampSettingsSections.ArtistDetails,
            Res.string.settings_fanart_tv_personal_key, NaviampSettingControl.TextField,
            summary = Res.string.settings_fanart_tv_personal_key_subtitle,
            private = true,
            dependsOn = NaviampSettingIds.LibraryArtistPageStyle,
            dependencyExplanation = Res.string.settings3_requires_immersive,
            enabled = { it.interfaceSettings.artistPage.style == ArtistPageStyle.Immersive },
        ),
        setting(
            NaviampSettingIds.RadioMethod, NaviampSettingsSections.Radio,
            Res.string.settings3_radio_method_title, NaviampSettingControl.Choice,
            televisionCategory = TelevisionSettingsCategory.Playback,
            value = { it.playback.radioSimilarityMethod(it.capabilities.sonicSimilarity).settingLabel() },
            options = { RadioSimilarityMethod.entries.map { it.settingLabel() } },
        ),
        setting(
            NaviampSettingIds.RadioMinimumTracks, NaviampSettingsSections.Radio,
            Res.string.settings_related_radio_minimum, NaviampSettingControl.Slider,
            summary = Res.string.settings_related_radio_minimum_subtitle,
            televisionCategory = TelevisionSettingsCategory.Playback,
            value = { naviampLabel(Res.string.settings_tracks_count, normalizedRadioMinimumTracks(it.playback.radioMinimumTracks)) },
        ),
        setting(
            NaviampSettingIds.RadioAutoplay, NaviampSettingsSections.Radio,
            Res.string.settings_related_sonic_autoplay, NaviampSettingControl.Toggle,
            summary = Res.string.settings_related_sonic_autoplay_subtitle,
            televisionCategory = TelevisionSettingsCategory.Playback,
            value = { onOffLabel(it.playback.sonicAutoplayEnabled) },
        ),
        setting(
            NaviampSettingIds.RadioAutoplayMinimumTracks, NaviampSettingsSections.Radio,
            Res.string.settings_related_autoplay_minimum, NaviampSettingControl.Slider,
            summary = Res.string.settings_related_autoplay_minimum_subtitle,
            televisionCategory = TelevisionSettingsCategory.Playback,
            dependsOn = NaviampSettingIds.RadioAutoplay,
            dependencyExplanation = Res.string.settings3_requires_on,
            enabled = { it.playback.sonicAutoplayEnabled },
            value = { naviampLabel(Res.string.settings_tracks_count, normalizedRadioMinimumTracks(it.playback.sonicAutoplayMinimumTracks)) },
        ),
        setting(
            NaviampSettingIds.RadioSimilarityTest, NaviampSettingsSections.Radio,
            Res.string.similarity_test, NaviampSettingControl.Action,
            summary = Res.string.similarity_test_help,
            televisionCategory = TelevisionSettingsCategory.Playback,
            enabled = { it.host.similarityTestSupported && !it.host.similarityTestRunning },
        ),
        setting(
            NaviampSettingIds.LibraryRadioDjs, NaviampSettingsSections.Radio,
            Res.string.settings_playback_radio_djs_title, NaviampSettingControl.Destination,
            summary = Res.string.settings_playback_radio_djs_subtitle,
            value = { it.playback.radioDjs.size.takeIf { count -> count > 0 }?.let { count -> naviampLabel(Res.string.settings_source_saved_count, count) } },
        ),
    )
