package app.naviamp.ui

import androidx.compose.runtime.Composable
import app.naviamp.domain.playback.PlaybackState
import app.naviamp.domain.playback.PlaybackStreamRequiresConnection
import app.naviamp.domain.playback.PlaybackTrackNotDownloaded
import app.naviamp.ui.generated.resources.*

/** The playback state in the selected language. An engine or provider error message is shown as it is. */
fun PlaybackState.label(): NaviampLabel = when (this) {
    PlaybackState.Idle -> naviampLabel(Res.string.misc2_nothing_playing)
    PlaybackState.Loading -> naviampLabel(Res.string.tv_loading)
    PlaybackState.Playing -> naviampLabel(Res.string.playback_state_playing)
    PlaybackState.Paused -> naviampLabel(Res.string.playback_state_paused)
    PlaybackState.Stopped -> naviampLabel(Res.string.playback_state_stopped)
    PlaybackState.Finished -> naviampLabel(Res.string.playback_state_finished)
    is PlaybackState.Error -> when (message) {
        PlaybackStreamRequiresConnection -> naviampLabel(Res.string.playback_status_stream_requires_connection)
        PlaybackTrackNotDownloaded -> naviampLabel(Res.string.offline_playlist_track_unavailable)
        else -> providerMessageOr(message) { naviampLabel(Res.string.playback_status_stream_failed) }
    }
}

/** The Now Playing state line: the local playback state, or the text a remote output reports. */
@Composable
fun NowPlayingUi.displayStateLabel(): String = playbackState?.label()?.resolve() ?: stateLabel

/** Why lyrics are not shown, worded in the selected language; a provider's own message is shown as it is. */
sealed class NaviampLyricsStatus : NaviampLabel.Status {
    /** Lyrics are being read; [online] also searches an online lyrics service. */
    data class Loading(val online: Boolean) : NaviampLyricsStatus() {
        override val label: NaviampLabel get() =
            naviampLabel(if (online) Res.string.lyrics_status_grabbing else Res.string.lyrics_status_loading)
    }
    data object Unavailable : NaviampLyricsStatus() {
        override val label: NaviampLabel get() = naviampLabel(Res.string.lyrics_status_unavailable)
    }
    data class Failed(val providerMessage: String? = null) : NaviampLyricsStatus() {
        override val label: NaviampLabel get() = providerMessageOr(providerMessage) { Unavailable.label }
    }
}

/** A message shown while a longer operation blocks the screen. */
enum class NaviampBusyMessage {
    LoadingTrackRadio,
    ;

    val label: NaviampLabel get() = when (this) {
        LoadingTrackRadio -> naviampLabel(Res.string.busy_loading_track_radio)
    }
}

/** The outcome of saving an album or playlist playback profile. */
enum class NaviampPlaybackProfileStatus : NaviampLabel.Status {
    ConnectionRequired,
    Saved,
    Cleared,
    ;

    override val label: NaviampLabel get() = naviampLabel(
        when (this) {
            ConnectionRequired -> Res.string.playback_profile_status_connection_required
            Saved -> Res.string.playback_profile_status_saved
            Cleared -> Res.string.playback_profile_status_cleared
        },
    )
}
