package app.naviamp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import app.naviamp.domain.playback.OutputReconnectResumeWindowMinutes
import app.naviamp.domain.playback.ReplayGainMode
import app.naviamp.domain.playback.SleepTimerFadeMinuteOptions
import app.naviamp.domain.settings.DefaultCrossfadeSeconds
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.PlaybackCrossfadeLengths
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.domain.settings.PlaybackTransitionChange
import app.naviamp.domain.settings.PlaybackTransitionMode
import app.naviamp.domain.settings.PlaybackTransitionResolution
import app.naviamp.domain.settings.PreviousButtonBehavior
import app.naviamp.domain.settings.UpNextSelectionBehavior
import app.naviamp.domain.settings.proposeCrossfadeSeconds
import app.naviamp.domain.settings.proposeTransitionMode
import app.naviamp.domain.settings.resolve
import app.naviamp.domain.settings.transitionMode
import app.naviamp.ui.generated.resources.*
import kotlin.math.abs
import org.jetbrains.compose.resources.stringResource

internal val PreampDbOptions = listOf(6f, 5f, 4f, 3f, 2f, 1f, 0f, -1f, -2f, -3f, -4f, -5f, -6f, -9f, -12f)

@Composable
internal fun NaviampSettingsPlaybackPage(
    context: NaviampSettingsContext,
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
    onInterfaceSettingsChanged: (InterfaceSettings) -> Unit,
    onOpenNested: (NaviampSettingId) -> Unit,
    onOpenLinkedCategory: (NaviampSettingsCategory) -> Unit,
) {
    val playback = context.playback
    val interfaceSettings = context.interfaceSettings
    val propose = rememberTransitionProposer(playback, onPlaybackSettingsChanged)
    var albumDefaultsOpen by remember { mutableStateOf(false) }
    // The length Crossfade comes back to after another transition, which stores a length of zero.
    var lastCrossfadeSeconds by rememberSaveable { mutableStateOf(DefaultCrossfadeSeconds) }
    if (playback.crossfadeDurationSeconds > 0) {
        SideEffect { lastCrossfadeSeconds = playback.crossfadeDurationSeconds }
    }

    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        NaviampSettingsSectionCards(NaviampSettingsCategory.Playback, context) { setting ->
            val id = setting.id
            val title = stringResource(setting.title)
            val enabled = setting.enabled(context)
            val summary = when {
                !enabled -> stringResource(Res.string.settings_equalizer_unavailable_subtitle)
                id == NaviampSettingIds.PlaybackResumeOnOutputReconnect ->
                    stringResource(Res.string.settings_player_resume_on_reconnect_subtitle, OutputReconnectResumeWindowMinutes)
                else -> setting.summary?.let { stringResource(it) }
            }
            when (id) {
                NaviampSettingIds.PlaybackTransition -> NaviampSettingChoiceRow(
                    id, title, summary,
                    options = offeredTransitionModes(context.capabilities),
                    selected = playback.transitionMode,
                    label = { it.settingLabel().resolve() },
                    enabled = enabled,
                ) { propose(playback.proposeTransitionMode(it, lastCrossfadeSeconds)) }

                NaviampSettingIds.PlaybackCrossfadeLength -> NaviampSettingSliderRow(
                    id, title, summary,
                    value = playback.crossfadeDurationSeconds,
                    steps = PlaybackCrossfadeLengths,
                    valueLabel = { crossfadeLengthSettingLabel(it).resolve() },
                    enabled = enabled,
                ) { propose(playback.proposeCrossfadeSeconds(it)) }

                NaviampSettingIds.PlaybackSleepTimerFade -> NaviampSettingChoiceRow(
                    id, title, summary,
                    options = SleepTimerFadeMinuteOptions,
                    selected = playback.sleepTimerFadeMinutes,
                    label = { sleepTimerFadeLabel(it) },
                ) { onPlaybackSettingsChanged(playback.copy(sleepTimerFadeMinutes = it)) }

                NaviampSettingIds.PlaybackLoudnessLeveling -> NaviampSettingChoiceRow(
                    id, title, summary,
                    options = ReplayGainMode.entries,
                    selected = playback.replayGainMode,
                    label = { it.label().resolve() },
                    enabled = enabled,
                    description = { stringResource(it.explanation) },
                ) { onPlaybackSettingsChanged(playback.copy(replayGainMode = it)) }

                NaviampSettingIds.PlaybackReplayGainPreamp -> NaviampSettingChoiceRow(
                    id, title, summary,
                    options = PreampDbOptions,
                    // An import can hold a level between the offered ones, which is shown as it is.
                    selected = playback.replayGainPreampDb.let { stored ->
                        PreampDbOptions.firstOrNull { abs(it - stored) < 0.05f } ?: stored
                    },
                    label = { it.preampLabel() },
                    enabled = enabled,
                    description = { if (it == 0f) stringResource(Res.string.common_default) else null },
                ) { onPlaybackSettingsChanged(playback.copy(replayGainPreampDb = it)) }

                NaviampSettingIds.PlaybackReplayGainInspector -> NaviampSettingToggleRow(
                    id, title, summary, playback.replayGainInspectorEnabled, enabled,
                ) { onPlaybackSettingsChanged(playback.copy(replayGainInspectorEnabled = it)) }

                // The editor stays open to look at where the engine cannot use it.
                NaviampSettingIds.PlaybackEqualizer -> NaviampSettingActionRow(
                    id, title, summary, setting.value(context)?.resolve(),
                ) { onOpenNested(id) }

                NaviampSettingIds.PlaybackAlbumDefaults -> NaviampSettingActionRow(
                    id, title, summary, setting.value(context)?.resolve(),
                ) { albumDefaultsOpen = true }

                NaviampSettingIds.PlaybackRemovePlayedTracks -> NaviampSettingToggleRow(
                    id, title, summary, playback.removePlayedTracksFromQueue,
                ) { onPlaybackSettingsChanged(playback.copy(removePlayedTracksFromQueue = it)) }

                NaviampSettingIds.PlaybackPreviousButton -> NaviampSettingChoiceRow(
                    id, title, summary,
                    options = PreviousButtonBehavior.entries,
                    selected = playback.previousButtonBehavior,
                    label = { it.settingLabel().resolve() },
                    description = { behavior ->
                        // The restart threshold isn't obvious from the option name alone.
                        if (behavior == PreviousButtonBehavior.RestartThenPrevious) {
                            stringResource(Res.string.settings_previous_restart_first_description)
                        } else {
                            null
                        }
                    },
                ) { onPlaybackSettingsChanged(playback.copy(previousButtonBehavior = it)) }

                NaviampSettingIds.PlaybackUpNextSelection -> NaviampSettingChoiceRow(
                    id, title, summary,
                    options = UpNextSelectionBehavior.entries,
                    selected = playback.upNextSelectionBehavior,
                    label = { it.settingLabel().resolve() },
                    description = { stringResource(it.explanation) },
                ) { onPlaybackSettingsChanged(playback.copy(upNextSelectionBehavior = it)) }

                NaviampSettingIds.PlaybackResumeOnOutputReconnect -> NaviampSettingToggleRow(
                    id, title, summary, playback.resumeOnOutputReconnect,
                ) { onPlaybackSettingsChanged(playback.copy(resumeOnOutputReconnect = it)) }

                NaviampSettingIds.PlaybackStartOnLaunch -> NaviampSettingToggleRow(
                    id, title, summary, interfaceSettings.startPlayingOnLaunch,
                ) { onInterfaceSettingsChanged(interfaceSettings.copy(startPlayingOnLaunch = it)) }
            }
        }
        NaviampSettingLinkRow(
            NaviampSettingsCategory.AudioQuality,
            NaviampSettingsCatalog.definition(NaviampSettingIds.AudioQualityWifi)?.value?.invoke(context)?.resolve(),
        ) { onOpenLinkedCategory(NaviampSettingsCategory.AudioQuality) }
    }

    if (albumDefaultsOpen) {
        AlbumPlaybackDefaultsDialog(
            colors = LocalNaviampSettingsColors.current,
            playbackSettings = playback,
            onPlaybackSettingsChanged = onPlaybackSettingsChanged,
            onDismissRequest = { albumDefaultsOpen = false },
        )
    }
}

/**
 * Takes a page's transition and sample rate matching changes. One that applies is written if it changes
 * anything; one that conflicts is asked about first, and then resolved against the settings as they are
 * when the user chooses.
 */
@Composable
internal fun rememberTransitionProposer(
    playback: PlaybackSettings,
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
): (PlaybackTransitionChange) -> Unit {
    var conflict by remember { mutableStateOf<PlaybackTransitionChange.NeedsChoice?>(null) }
    conflict?.let { change ->
        NaviampTransitionConflictDialog(
            change,
            onResolve = { resolution ->
                conflict = null
                onPlaybackSettingsChanged(change.resolve(playback, resolution))
            },
            onCancel = { conflict = null },
        )
    }
    return { change ->
        when (change) {
            is PlaybackTransitionChange.Apply -> if (change.settings != playback) onPlaybackSettingsChanged(change.settings)
            is PlaybackTransitionChange.NeedsChoice -> conflict = change
        }
    }
}

private val PlaybackTransitionChange.NeedsChoice.turnsCrossfadeOff: Boolean
    get() = PlaybackTransitionResolution.TurnCrossfadeOff in options

internal val PlaybackTransitionChange.NeedsChoice.title
    get() = if (turnsCrossfadeOff) {
        Res.string.settings_sample_rate_matching_strict_crossfade_title
    } else {
        Res.string.settings_crossfade_strict_rate_matching_title
    }

internal val PlaybackTransitionChange.NeedsChoice.message
    get() = if (turnsCrossfadeOff) {
        Res.string.settings_sample_rate_matching_strict_crossfade_message
    } else {
        Res.string.settings_crossfade_strict_rate_matching_message
    }

/** Asks how to settle strict sample rate matching against crossfade. Nothing is written until a way out is chosen. */
@Composable
internal fun NaviampTransitionConflictDialog(
    change: PlaybackTransitionChange.NeedsChoice,
    onResolve: (PlaybackTransitionResolution) -> Unit,
    onCancel: () -> Unit,
) {
    NaviampPopupPresence()
    NaviampAlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(change.title)) },
        text = { Text(stringResource(change.message)) },
        confirmButton = {
            change.options.forEach { option ->
                TextButton(onClick = { onResolve(option) }) { Text(stringResource(option.label)) }
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(stringResource(Res.string.common_cancel)) }
        },
    )
}

internal val PlaybackTransitionResolution.label
    get() = when (this) {
        PlaybackTransitionResolution.TurnCrossfadeOff -> Res.string.settings_sample_rate_matching_strict_crossfade_confirm
        PlaybackTransitionResolution.MatchingSmart -> Res.string.settings_crossfade_strict_rate_matching_smart
        PlaybackTransitionResolution.MatchingDisabled -> Res.string.settings_crossfade_strict_rate_matching_disabled
    }

private val ReplayGainMode.explanation
    get() = when (this) {
        ReplayGainMode.Off -> Res.string.settings_replay_gain_off_description
        ReplayGainMode.Track -> Res.string.settings_replay_gain_track_description
        ReplayGainMode.Album -> Res.string.settings_replay_gain_album_description
    }

private val UpNextSelectionBehavior.explanation
    get() = when (this) {
        UpNextSelectionBehavior.MoveSelectedToCurrent -> Res.string.settings_up_next_move_selected_subtitle
        UpNextSelectionBehavior.SkipToSelected -> Res.string.settings_up_next_skip_selected_subtitle
    }
