package app.naviamp.ios

import app.naviamp.domain.playback.NamedMediaHints
import app.naviamp.domain.playback.NamedMediaKind
import app.naviamp.domain.playback.VoicePlayRequest
import app.naviamp.presentation.NaviampNamedMediaStatus
import platform.Intents.INMediaItem
import platform.Intents.INMediaItemType
import platform.Intents.INMediaItemTypeAlbum
import platform.Intents.INMediaItemTypeAlgorithmicRadioStation
import platform.Intents.INMediaItemTypeArtist
import platform.Intents.INMediaItemTypeGenre
import platform.Intents.INMediaItemTypeMusic
import platform.Intents.INMediaItemTypeMusicStation
import platform.Intents.INMediaItemTypePlaylist
import platform.Intents.INMediaItemTypeRadioStation
import platform.Intents.INMediaItemTypeSong
import platform.Intents.INMediaItemTypeStation
import platform.Intents.INMediaItemTypeUnknown
import platform.Intents.INPlayMediaIntent
import platform.Intents.INPlayMediaIntentResponseCode
import platform.Intents.INPlayMediaIntentResponseCodeFailure
import platform.Intents.INPlayMediaIntentResponseCodeFailureNoUnplayedContent
import platform.Intents.INPlayMediaIntentResponseCodeFailureRequiringAppLaunch
import platform.Intents.INPlayMediaIntentResponseCodeFailureUnknownMediaType
import platform.Intents.INPlayMediaIntentResponseCodeSuccess

/**
 * Reads a SiriKit play request. Siri normally fills the media search; a request it already resolved
 * to an item (a container or the first item) supplies the kind and name when the search has none.
 */
internal fun iosVoicePlayRequest(intent: INPlayMediaIntent): VoicePlayRequest {
    val search = intent.mediaSearch
    val item = intent.mediaContainer ?: intent.mediaItems?.firstOrNull() as? INMediaItem
    val searchType = search?.mediaType ?: INMediaItemTypeUnknown
    return iosVoicePlayRequest(
        type = if (searchType == INMediaItemTypeUnknown) item?.type ?: INMediaItemTypeUnknown else searchType,
        name = search?.mediaName ?: item?.title,
        artist = search?.artistName ?: item?.artist,
        album = search?.albumName,
        genre = search?.genreNames?.firstOrNull() as? String,
    )
}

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
        // A podcast, audiobook, video and the like is reported as not music. A general music request
        // ("play jazz music") and an unknown type are left to Core to interpret.
        notMusic = focus == null && type != INMediaItemTypeUnknown && type != INMediaItemTypeMusic,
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

/**
 * The SiriKit response for a finished request; Siri speaks its own localized sentence for each
 * code. A null status means the app could not start, which, like a missing source, needs the app
 * opened, so Siri offers to open it. An overtaken request reports success: it stays silent, as Core
 * reports it on every host.
 */
internal fun siriResponseCode(status: NaviampNamedMediaStatus?): INPlayMediaIntentResponseCode = when (status) {
    null, NaviampNamedMediaStatus.NoSource -> INPlayMediaIntentResponseCodeFailureRequiringAppLaunch
    NaviampNamedMediaStatus.Started, NaviampNamedMediaStatus.Resumed, NaviampNamedMediaStatus.Superseded ->
        INPlayMediaIntentResponseCodeSuccess
    NaviampNamedMediaStatus.NotMusic -> INPlayMediaIntentResponseCodeFailureUnknownMediaType
    NaviampNamedMediaStatus.Empty -> INPlayMediaIntentResponseCodeFailureNoUnplayedContent
    else -> INPlayMediaIntentResponseCodeFailure
}
