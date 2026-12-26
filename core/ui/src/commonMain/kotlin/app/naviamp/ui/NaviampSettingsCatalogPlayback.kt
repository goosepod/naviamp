package app.naviamp.ui

import app.naviamp.domain.playback.ReplayGainMode
import app.naviamp.domain.playback.SleepTimerFadeMinuteOptions
import app.naviamp.domain.settings.PlaybackTransitionMode
import app.naviamp.domain.settings.PreviousButtonBehavior
import app.naviamp.domain.settings.UpNextSelectionBehavior
import app.naviamp.domain.settings.transitionMode
import app.naviamp.ui.generated.resources.*

internal fun playbackSettingDefinitions(): List<NaviampSettingDefinition> =
    listOf(
        setting(
            NaviampSettingIds.PlaybackTransition, NaviampSettingsSections.BetweenSongs,
            Res.string.settings3_transition_title, NaviampSettingControl.Choice,
            aliases = listOf(Res.string.settings3_search_alias_transition, Res.string.settings3_search_alias_gapless, Res.string.settings3_search_alias_crossfade, Res.string.settings_gapless_title, Res.string.settings_crossfade_title),
            summary = Res.string.settings3_transition_summary,
            televisionCategory = TelevisionSettingsCategory.Playback,
            available = { !it.television || it.capabilities.gapless },
            enabled = { it.capabilities.gapless || it.capabilities.crossfade },
            value = { it.playback.transitionMode.settingLabel() },
            options = { context -> offeredTransitionModes(context.capabilities).map { it.settingLabel() } },
        ),
        // The TV sheet keeps its own crossfade choice, which also turns crossfade on.
        setting(
            NaviampSettingIds.PlaybackCrossfadeLength, NaviampSettingsSections.BetweenSongs,
            Res.string.settings3_crossfade_length_title, NaviampSettingControl.Slider,
            aliases = listOf(Res.string.settings3_search_alias_crossfade, Res.string.settings_crossfade_title),
            summary = Res.string.settings3_crossfade_length_summary,
            televisionCategory = TelevisionSettingsCategory.Playback,
            dependsOn = NaviampSettingIds.PlaybackTransition,
            dependencyExplanation = Res.string.settings3_requires_crossfade,
            available = { it.capabilities.crossfade },
            visible = { it.television || it.playback.transitionMode == PlaybackTransitionMode.Crossfade },
            value = { crossfadeLengthSettingLabel(it.playback.crossfadeDurationSeconds) },
        ),
        setting(
            NaviampSettingIds.PlaybackSleepTimerFade, NaviampSettingsSections.BetweenSongs,
            Res.string.settings_sleep_timer_fade_title, NaviampSettingControl.Choice,
            televisionCategory = TelevisionSettingsCategory.Playback,
            value = { sleepTimerFadeSettingLabel(it.playback.sleepTimerFadeMinutes) },
            options = { SleepTimerFadeMinuteOptions.map(::sleepTimerFadeSettingLabel) },
        ),
        setting(
            NaviampSettingIds.PlaybackLoudnessLeveling, NaviampSettingsSections.VolumeSound,
            Res.string.settings3_loudness_leveling_title, NaviampSettingControl.Choice,
            aliases = listOf(Res.string.settings3_search_alias_normalize, Res.string.settings3_search_alias_replaygain, Res.string.settings3_search_alias_volume_leveling),
            summary = Res.string.settings3_loudness_leveling_summary,
            televisionCategory = TelevisionSettingsCategory.Playback,
            available = { !it.television || it.capabilities.replayGain },
            enabled = { it.capabilities.replayGain },
            value = { it.playback.replayGainMode.label() },
            options = { ReplayGainMode.entries.map { it.label() } },
        ),
        setting(
            NaviampSettingIds.PlaybackReplayGainPreamp, NaviampSettingsSections.VolumeSound,
            Res.string.settings_replay_gain_preamp_title, NaviampSettingControl.Choice,
            summary = Res.string.settings_replay_gain_preamp_row_subtitle,
            enabled = { it.capabilities.replayGain },
            value = { NaviampLabel.Resolved(it.playback.replayGainPreampDb.preampLabel()) },
            options = { PreampDbOptions.map { NaviampLabel.Resolved(it.preampLabel()) } },
        ),
        setting(
            NaviampSettingIds.PlaybackReplayGainInspector, NaviampSettingsSections.VolumeSound,
            Res.string.settings_replay_gain_inspector, NaviampSettingControl.Toggle,
            summary = Res.string.settings_replay_gain_inspector_subtitle,
            enabled = { it.capabilities.replayGain },
            value = { onOffLabel(it.playback.replayGainInspectorEnabled) },
        ),
        setting(
            NaviampSettingIds.PlaybackEqualizer, NaviampSettingsSections.VolumeSound,
            Res.string.settings_playback_equalizer_title, NaviampSettingControl.Destination,
            enabled = { it.capabilities.equalizer },
            value = { onOffLabel(it.playback.equalizer.enabled) },
        ),
        setting(
            NaviampSettingIds.PlaybackAlbumDefaults, NaviampSettingsSections.PlaybackDefaults,
            Res.string.settings_album_playback_title, NaviampSettingControl.Destination,
            aliases = listOf(Res.string.settings3_search_alias_transition, Res.string.settings3_search_alias_gapless, Res.string.settings3_search_alias_crossfade, Res.string.settings3_search_alias_replaygain, Res.string.settings_gapless_title, Res.string.settings_crossfade_title),
            summary = Res.string.settings_album_playback_subtitle,
            televisionCategory = TelevisionSettingsCategory.Playback,
            value = { albumPlaybackDefaultsLabel(it.playback.albumDefaults) },
        ),
        setting(
            NaviampSettingIds.PlaybackRemovePlayedTracks, NaviampSettingsSections.QueueControls,
            Res.string.settings_player_remove_played, NaviampSettingControl.Toggle,
            televisionCategory = TelevisionSettingsCategory.Playback,
            value = { onOffLabel(it.playback.removePlayedTracksFromQueue) },
        ),
        setting(
            NaviampSettingIds.PlaybackPreviousButton, NaviampSettingsSections.QueueControls,
            Res.string.settings_player_previous_click_title, NaviampSettingControl.Choice,
            value = { it.playback.previousButtonBehavior.settingLabel() },
            options = { PreviousButtonBehavior.entries.map { it.settingLabel() } },
        ),
        setting(
            NaviampSettingIds.PlaybackUpNextSelection, NaviampSettingsSections.QueueControls,
            Res.string.settings_player_up_next_title, NaviampSettingControl.Choice,
            summary = Res.string.settings_player_up_next_subtitle,
            value = { it.playback.upNextSelectionBehavior.settingLabel() },
            options = { UpNextSelectionBehavior.entries.map { it.settingLabel() } },
        ),
        setting(
            NaviampSettingIds.PlaybackResumeOnOutputReconnect, NaviampSettingsSections.QueueControls,
            Res.string.settings_player_resume_on_reconnect, NaviampSettingControl.Toggle,
            available = { it.capabilities.resumeOnOutputReconnect },
            value = { onOffLabel(it.playback.resumeOnOutputReconnect) },
        ),
        setting(
            NaviampSettingIds.PlaybackStartOnLaunch, NaviampSettingsSections.QueueControls,
            Res.string.settings_start_playing_on_launch, NaviampSettingControl.Toggle,
            value = { onOffLabel(it.interfaceSettings.startPlayingOnLaunch) },
        ),
    )
