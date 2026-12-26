package app.naviamp.ui

import androidx.compose.runtime.Composable
import app.naviamp.domain.settings.*
import app.naviamp.domain.playback.ReplayGainMode
import app.naviamp.ui.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun televisionBackgroundLabel(value: AppBackgroundStyle): String = value.settingLabel().resolve()

/** TV words the balanced tone differently from the Appearance page in some languages. */
@Composable
internal fun televisionAuroraToneLabel(value: AuroraTone): String = when (value) {
    AuroraTone.Dark -> stringResource(Res.string.mix_bias_balanced)
    AuroraTone.Light, AuroraTone.DeepDark -> value.settingLabel().resolve()
}

@Composable
internal fun televisionReplayGainLabel(value: ReplayGainMode): String = value.label().resolve()

@Composable
internal fun televisionSampleRateLabel(value: SampleRateMatching): String = value.settingLabel().resolve()

@Composable
internal fun televisionDestinationLabel(value: NaviampTelevisionDestination): String = when (value) {
    NaviampTelevisionDestination.Home -> stringResource(Res.string.home_music_title)
    NaviampTelevisionDestination.Library -> stringResource(Res.string.library_title)
    NaviampTelevisionDestination.Playlists -> stringResource(Res.string.playlists_title)
    NaviampTelevisionDestination.Radio -> stringResource(Res.string.tv_library_internet_radio)
    NaviampTelevisionDestination.Search -> stringResource(Res.string.search_title)
    NaviampTelevisionDestination.NowPlaying -> stringResource(Res.string.tv_now_playing_uppercase)
    NaviampTelevisionDestination.Settings -> stringResource(Res.string.nav_settings)
}

@Composable
internal fun televisionPlaylistSortLabel(value: SharedPlaylistSortMode): String = when (value) {
    SharedPlaylistSortMode.Alphabetical -> stringResource(Res.string.tv_alphabetical_sort)
    SharedPlaylistSortMode.RecentlyPlayed -> stringResource(Res.string.mix_bias_recent)
}

@Composable
internal fun televisionSampleRateSubtitle(value: SampleRateMatching): String = stringResource(when (value) {
    SampleRateMatching.Disabled -> Res.string.tv_sample_rates_are_fixed
    SampleRateMatching.Smart -> Res.string.tv_sample_rates_are_adjusted_when_playback_is_idle
    SampleRateMatching.Strict -> Res.string.tv_sample_rates_are_adjusted_for_each_track_as_needed
})
