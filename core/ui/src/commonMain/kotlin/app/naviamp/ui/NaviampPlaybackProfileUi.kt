package app.naviamp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.naviamp.domain.playback.DefaultPlaybackProfileCrossfadeSeconds
import app.naviamp.domain.playback.MaxPlaybackProfileCrossfadeSeconds
import app.naviamp.domain.playback.MinPlaybackProfileCrossfadeSeconds
import app.naviamp.domain.playback.PlaybackProfile
import app.naviamp.domain.playback.PlaybackReplayGainMode
import app.naviamp.domain.playback.PlaybackTransitionMode
import app.naviamp.domain.settings.AlbumArtworkPreference
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.domain.settings.SampleRateMatching
import app.naviamp.ui.generated.resources.*
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

@Composable
fun PlaybackProfileDialog(
    title: String,
    initialProfile: PlaybackProfile,
    colors: NaviampColors,
    onDismissRequest: () -> Unit,
    onSave: (PlaybackProfile) -> Unit,
    initialArtworkPreference: AlbumArtworkPreference? = null,
    onSaveArtworkPreference: ((AlbumArtworkPreference) -> Unit)? = null,
    description: String = stringResource(Res.string.ui2_playback_profile_description),
    inheritedFrom: PlaybackProfileInheritance = PlaybackProfileInheritance.Standard,
    /** False when [onSave] may need a follow-up question and closes the dialog itself. */
    dismissOnSave: Boolean = true,
) {
    val transitionInheritLabel = inheritedFrom.inheritLabel(
        inheritedFrom.albumDefaults?.transitionMode?.takeUnless { it == PlaybackTransitionMode.Inherit }?.let { transitionLabel(it) },
    )
    val replayGainInheritLabel = inheritedFrom.inheritLabel(
        inheritedFrom.albumDefaults?.replayGainMode?.takeUnless { it == PlaybackReplayGainMode.Inherit }?.let { replayGainLabel(it) },
    )
    val normalized = initialProfile.normalized()
    var transition by remember(title, normalized) { mutableStateOf(normalized.transitionMode) }
    var replayGain by remember(title, normalized) { mutableStateOf(normalized.replayGainMode) }
    var crossfadeSeconds by remember(title, normalized) {
        mutableStateOf(normalized.crossfadeDurationSeconds ?: DefaultPlaybackProfileCrossfadeSeconds)
    }
    var artworkPreference by remember(title, initialArtworkPreference) {
        mutableStateOf(initialArtworkPreference ?: AlbumArtworkPreference.Inherit)
    }

    NaviampPopupPresence()

    NaviampAlertDialog(
        onDismissRequest = onDismissRequest,
        containerColor = colors.controlSurface,
        title = { Text(title, color = colors.primaryText) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(
                    description,
                    color = colors.secondaryText,
                    fontSize = 12.sp,
                )
                ProfileChoiceSection(
                    label = stringResource(Res.string.ui2_playback_transitions),
                    choices = PlaybackTransitionMode.entries.map { mode ->
                        mode to if (mode == PlaybackTransitionMode.Inherit) transitionInheritLabel else transitionLabel(mode)
                    },
                    selected = transition,
                    colors = colors,
                    onSelected = { transition = it },
                )
                if (transition == PlaybackTransitionMode.Crossfade) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(stringResource(Res.string.ui2_crossfade_duration), color = colors.secondaryText, fontSize = 13.sp)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(
                                enabled = crossfadeSeconds > MinPlaybackProfileCrossfadeSeconds,
                                onClick = { crossfadeSeconds-- },
                            ) { Text("−") }
                            Text(pluralStringResource(Res.plurals.tv_seconds, crossfadeSeconds, crossfadeSeconds), color = colors.primaryText, fontSize = 13.sp)
                            TextButton(
                                enabled = crossfadeSeconds < MaxPlaybackProfileCrossfadeSeconds,
                                onClick = { crossfadeSeconds++ },
                            ) { Text("+") }
                        }
                    }
                }
                ProfileChoiceSection(
                    label = stringResource(Res.string.tv_replaygain),
                    choices = PlaybackReplayGainMode.entries.map { mode ->
                        mode to if (mode == PlaybackReplayGainMode.Inherit) replayGainInheritLabel else replayGainLabel(mode)
                    },
                    selected = replayGain,
                    colors = colors,
                    onSelected = { replayGain = it },
                )
                if (initialArtworkPreference != null) {
                    ProfileChoiceSection(
                        label = stringResource(Res.string.album_artwork_preference),
                        choices = listOf(
                            AlbumArtworkPreference.Inherit to stringResource(Res.string.album_artwork_inherit),
                            AlbumArtworkPreference.Track to stringResource(Res.string.album_artwork_track),
                            AlbumArtworkPreference.Album to stringResource(Res.string.album_artwork_album),
                        ),
                        selected = artworkPreference,
                        colors = colors,
                        onSelected = { artworkPreference = it },
                    )
                }
            }
        },
        dismissButton = {
            Row {
                TextButton(
                    onClick = {
                        if (initialArtworkPreference != null && initialArtworkPreference != AlbumArtworkPreference.Inherit) {
                            onSaveArtworkPreference?.invoke(AlbumArtworkPreference.Inherit)
                        }
                        onSave(PlaybackProfile())
                        onDismissRequest()
                    },
                ) {
                    Text(
                        stringResource(
                            if (inheritedFrom is PlaybackProfileInheritance.AlbumDefaults) {
                                Res.string.ui2_use_album_defaults
                            } else {
                                Res.string.ui2_use_global_settings
                            },
                        ),
                    )
                }
                TextButton(onClick = onDismissRequest) { Text(stringResource(Res.string.common_cancel)) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (initialArtworkPreference != null && artworkPreference != initialArtworkPreference) {
                        onSaveArtworkPreference?.invoke(artworkPreference)
                    }
                    onSave(
                        PlaybackProfile(
                            transitionMode = transition,
                            crossfadeDurationSeconds = crossfadeSeconds.takeIf {
                                transition == PlaybackTransitionMode.Crossfade
                            },
                            replayGainMode = replayGain,
                        ),
                    )
                    if (dismissOnSave) onDismissRequest()
                },
            ) { Text(stringResource(Res.string.common_save)) }
        },
    )
}

/** What a profile editor's Inherit choice falls back to. */
sealed interface PlaybackProfileInheritance {
    /** A playlist profile: Inherit follows global settings. */
    data object Standard : PlaybackProfileInheritance

    /** The album playback defaults editor: Inherit uses the global setting. */
    data object GlobalSettings : PlaybackProfileInheritance

    /** An individual album profile: Inherit uses the album playback defaults. */
    data class AlbumDefaults(val defaults: PlaybackProfile) : PlaybackProfileInheritance
}

private val PlaybackProfileInheritance.albumDefaults: PlaybackProfile?
    get() = (this as? PlaybackProfileInheritance.AlbumDefaults)?.defaults?.normalized()

@Composable
private fun PlaybackProfileInheritance.inheritLabel(albumDefaultValue: String?): String = when (this) {
    PlaybackProfileInheritance.Standard -> stringResource(Res.string.album_artwork_inherit)
    PlaybackProfileInheritance.GlobalSettings -> stringResource(Res.string.settings_album_playback_use_global)
    is PlaybackProfileInheritance.AlbumDefaults -> stringResource(
        Res.string.ui2_album_default_value,
        albumDefaultValue ?: stringResource(Res.string.ui2_album_default_global),
    )
}

@Composable
private fun transitionLabel(mode: PlaybackTransitionMode): String = stringResource(
    when (mode) {
        PlaybackTransitionMode.Inherit -> Res.string.album_artwork_inherit
        PlaybackTransitionMode.Gapless -> Res.string.settings_gapless_title
        PlaybackTransitionMode.Crossfade -> Res.string.settings_crossfade_title
        PlaybackTransitionMode.Pause -> Res.string.ui2_transition_pause
    },
)

@Composable
private fun replayGainLabel(mode: PlaybackReplayGainMode): String = stringResource(
    when (mode) {
        PlaybackReplayGainMode.Inherit -> Res.string.album_artwork_inherit
        PlaybackReplayGainMode.Off -> Res.string.common_off
        PlaybackReplayGainMode.Track -> Res.string.tv_track
        PlaybackReplayGainMode.Album -> Res.string.tv_album
    },
)

/** Short summary of album playback defaults for a settings row. */
@Composable
internal fun albumPlaybackDefaultsSummary(defaults: PlaybackProfile): String {
    val normalized = defaults.normalized()
    val transition = when (normalized.transitionMode) {
        PlaybackTransitionMode.Inherit -> null
        PlaybackTransitionMode.Crossfade -> stringResource(
            Res.string.settings_seconds_short,
            normalized.crossfadeDurationSeconds ?: DefaultPlaybackProfileCrossfadeSeconds,
        )
        else -> transitionLabel(normalized.transitionMode)
    }
    val replayGain = normalized.replayGainMode.takeUnless { it == PlaybackReplayGainMode.Inherit }
        ?.let { stringResource(Res.string.settings_album_playback_replaygain_summary, replayGainLabel(it)) }
    return when {
        transition != null && replayGain != null ->
            stringResource(Res.string.settings_album_playback_combined_summary, transition, replayGain)
        else -> transition ?: replayGain ?: stringResource(Res.string.settings_album_playback_use_global)
    }
}

/**
 * Edits album playback defaults. Choosing Crossfade while Strict sample-rate matching is on asks
 * to change sample-rate matching first, the same way the global crossfade setting does.
 */
@Composable
internal fun AlbumPlaybackDefaultsDialog(
    colors: NaviampColors,
    playbackSettings: PlaybackSettings,
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
    onDismissRequest: () -> Unit,
) {
    var pendingStrict by remember { mutableStateOf<PlaybackProfile?>(null) }
    val pending = pendingStrict
    if (pending == null) {
        PlaybackProfileDialog(
            title = stringResource(Res.string.settings_album_playback_title),
            description = stringResource(Res.string.settings_album_playback_subtitle),
            initialProfile = playbackSettings.albumDefaults,
            colors = colors,
            onDismissRequest = onDismissRequest,
            onSave = { profile ->
                if (profile.transitionMode == PlaybackTransitionMode.Crossfade &&
                    playbackSettings.sampleRateMatching == SampleRateMatching.Strict
                ) {
                    pendingStrict = profile
                } else {
                    onPlaybackSettingsChanged(playbackSettings.copy(albumDefaults = profile))
                    onDismissRequest()
                }
            },
            inheritedFrom = PlaybackProfileInheritance.GlobalSettings,
            dismissOnSave = false,
        )
        return
    }
    NaviampPopupPresence()
    NaviampAlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(stringResource(Res.string.settings_crossfade_strict_rate_matching_title)) },
        text = { Text(stringResource(Res.string.settings_crossfade_strict_rate_matching_message)) },
        confirmButton = {
            Row {
                TextButton(onClick = {
                    onPlaybackSettingsChanged(
                        playbackSettings.copy(albumDefaults = pending, sampleRateMatching = SampleRateMatching.Disabled),
                    )
                    onDismissRequest()
                }) { Text(stringResource(Res.string.settings_crossfade_strict_rate_matching_disabled)) }
                TextButton(onClick = {
                    onPlaybackSettingsChanged(
                        playbackSettings.copy(albumDefaults = pending, sampleRateMatching = SampleRateMatching.Smart),
                    )
                    onDismissRequest()
                }) { Text(stringResource(Res.string.settings_crossfade_strict_rate_matching_smart)) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) { Text(stringResource(Res.string.common_cancel)) }
        },
    )
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun <T> ProfileChoiceSection(
    label: String,
    choices: List<Pair<T, String>>,
    selected: T,
    colors: NaviampColors,
    onSelected: (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = colors.primaryText, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            choices.forEach { (value, choiceLabel) ->
                val isSelected = value == selected
                Text(
                    text = choiceLabel,
                    color = if (isSelected) colors.primaryText else colors.secondaryText,
                    fontSize = 12.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier
                        .background(
                            color = if (isSelected) colors.accent.copy(alpha = 0.34f) else Color.Transparent,
                            shape = RoundedCornerShape(6.dp),
                        )
                        .clickable { onSelected(value) }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                )
            }
        }
    }
}
