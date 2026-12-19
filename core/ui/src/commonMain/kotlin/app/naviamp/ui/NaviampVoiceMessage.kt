package app.naviamp.ui

import app.naviamp.ui.generated.resources.Res
import app.naviamp.ui.generated.resources.connect_remote_unavailable
import app.naviamp.ui.generated.resources.offline_playlist_action_unavailable
import app.naviamp.ui.generated.resources.voice_ambiguous
import app.naviamp.ui.generated.resources.voice_empty
import app.naviamp.ui.generated.resources.voice_no_match
import app.naviamp.ui.generated.resources.voice_not_music
import app.naviamp.ui.generated.resources.voice_no_source
import app.naviamp.ui.generated.resources.voice_playback_failed
import app.naviamp.ui.generated.resources.voice_unsupported
import org.jetbrains.compose.resources.StringResource

/** Why a hands-free request played nothing. Each has one sentence a driver can act on. */
enum class NaviampVoiceFailure {
    NoSource, NoMatch, Ambiguous, Unsupported, PlaybackFailed,
    /** The named album, playlist or artist was found but has nothing to play; retrying will not help. */
    Empty,
    /** The music source is connected but its catalog could not be read. */
    CatalogUnavailable,
    /** Playback is directed at another device that cannot be reached. */
    RemoteUnavailable,
    /** The request was for something other than music, such as a podcast or audiobook. */
    NotMusic,
}

fun naviampVoiceMessageResource(failure: NaviampVoiceFailure): StringResource = when (failure) {
    NaviampVoiceFailure.NoSource -> Res.string.voice_no_source
    NaviampVoiceFailure.NoMatch -> Res.string.voice_no_match
    NaviampVoiceFailure.Ambiguous -> Res.string.voice_ambiguous
    NaviampVoiceFailure.Unsupported -> Res.string.voice_unsupported
    NaviampVoiceFailure.PlaybackFailed -> Res.string.voice_playback_failed
    NaviampVoiceFailure.Empty -> Res.string.voice_empty
    NaviampVoiceFailure.CatalogUnavailable -> Res.string.offline_playlist_action_unavailable
    NaviampVoiceFailure.RemoteUnavailable -> Res.string.connect_remote_unavailable
    NaviampVoiceFailure.NotMusic -> Res.string.voice_not_music
}

/** In the selected interface language, for media sessions and assistants outside any composition. */
suspend fun naviampVoiceMessage(failure: NaviampVoiceFailure): String =
    naviampString(naviampVoiceMessageResource(failure))
