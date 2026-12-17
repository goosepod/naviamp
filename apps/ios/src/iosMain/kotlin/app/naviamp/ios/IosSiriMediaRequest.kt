package app.naviamp.ios

import app.naviamp.domain.playback.NamedMediaHints
import app.naviamp.domain.playback.NamedMediaKind
import app.naviamp.domain.playback.VoicePlayRequest
import app.naviamp.presentation.NaviampNamedMediaStatus
import platform.Intents.INMediaItemType
import platform.Intents.INMediaItemTypeAlbum
import platform.Intents.INMediaItemTypeAlgorithmicRadioStation
import platform.Intents.INMediaItemTypeArtist
import platform.Intents.INMediaItemTypeGenre
import platform.Intents.INMediaItemTypeMusicStation
import platform.Intents.INMediaItemTypePlaylist
import platform.Intents.INMediaItemTypeRadioStation
import platform.Intents.INMediaItemTypeSong
import platform.Intents.INMediaItemTypeStation
import platform.Intents.INMediaItemTypeUnknown
import platform.Intents.INPlayMediaIntentResponseCode
import platform.Intents.INPlayMediaIntentResponseCodeFailure
import platform.Intents.INPlayMediaIntentResponseCodeFailureNoUnplayedContent
import platform.Intents.INPlayMediaIntentResponseCodeFailureUnknownMediaType
import platform.Intents.INPlayMediaIntentResponseCodeSuccess

/**
 * Translates SiriKit's media search (INMediaSearch) into the host-neutral request. Siri puts the
 * spoken name in one field whatever was asked for, so it is also filed under the kind Siri reported.
 * Interpretation, matching and fallbacks are Core's; only SiriKit constants are mapped here.
 */
internal fun iosVoicePlayRequest(
    type: INMediaItemType,
    name: String?,
    artist: String?,
    album: String?,
    genre: String?,
): VoicePlayRequest {
    val focus = when (type) {
        INMediaItemTypeSong -> NamedMediaKind.Track
        INMediaItemTypeAlbum -> NamedMediaKind.Album
        INMediaItemTypeArtist -> NamedMediaKind.Artist
        INMediaItemTypePlaylist -> NamedMediaKind.Playlist
        INMediaItemTypeGenre -> NamedMediaKind.Genre
        INMediaItemTypeMusicStation, INMediaItemTypeAlgorithmicRadioStation -> NamedMediaKind.ArtistRadio
        INMediaItemTypeStation, INMediaItemTypeRadioStation -> NamedMediaKind.Station
        else -> null
    }
    return VoicePlayRequest(
        query = name.orEmpty(),
        // Podcasts, audiobooks, music videos and the like: only an unknown type is left to Core to guess.
        unsupportedKind = focus == null && type != INMediaItemTypeUnknown,
        hints = NamedMediaHints(
            focus = focus,
            title = name,
            artist = artist ?: name.takeIf { focus == NamedMediaKind.Artist || focus == NamedMediaKind.ArtistRadio },
            album = album ?: name.takeIf { focus == NamedMediaKind.Album },
            playlist = name.takeIf { focus == NamedMediaKind.Playlist },
            genre = genre ?: name.takeIf { focus == NamedMediaKind.Genre },
        ),
    )
}

/** The SiriKit response for a finished request; Siri speaks its own sentence for each code. */
internal fun NaviampNamedMediaStatus.siriResponseCode(): INPlayMediaIntentResponseCode = when (this) {
    NaviampNamedMediaStatus.Started, NaviampNamedMediaStatus.Resumed -> INPlayMediaIntentResponseCodeSuccess
    NaviampNamedMediaStatus.Unsupported -> INPlayMediaIntentResponseCodeFailureUnknownMediaType
    NaviampNamedMediaStatus.Empty -> INPlayMediaIntentResponseCodeFailureNoUnplayedContent
    else -> INPlayMediaIntentResponseCodeFailure
}
