package app.naviamp.ios

import app.naviamp.domain.playback.NamedMediaHints
import app.naviamp.domain.playback.NamedMediaKind
import app.naviamp.domain.playback.VoicePlayRequest
import app.naviamp.domain.playback.VoiceQueuePlacement
import app.naviamp.presentation.NaviampNamedMediaStatus
import app.naviamp.presentation.NaviampVoiceAnswer
import app.naviamp.presentation.NaviampVoiceItem
import app.naviamp.presentation.NaviampVoiceResolution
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
import platform.Intents.INPlayMediaIntentResponseCodeHandleInApp
import platform.Intents.INPlayMediaIntentResponseCodeSuccess
import platform.Intents.INPlayMediaMediaItemUnsupportedReasonLoginRequired
import platform.Intents.INPlayMediaMediaItemUnsupportedReasonServiceUnavailable
import platform.Intents.INPlayMediaMediaItemUnsupportedReasonUnsupportedMediaType
import platform.Intents.INPlaybackQueueLocation
import platform.Intents.INPlaybackQueueLocationLater
import platform.Intents.INPlaybackQueueLocationNext
import platform.Intents.INPlaybackQueueLocationUnknown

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
        shuffle = intent.playShuffled?.boolValue == true,
        queueLocation = intent.playbackQueueLocation,
    )
}

/** The item Siri's resolve step confirmed, when it is one Core found; Core forgets it after a while. */
internal fun siriResolvedItemId(intent: INPlayMediaIntent): String? =
    (intent.mediaItems?.firstOrNull() as? INMediaItem)?.identifier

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
    shuffle: Boolean = false,
    queueLocation: INPlaybackQueueLocation = INPlaybackQueueLocationUnknown,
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
        // Siri sends the name it took out of the sentence; its own shuffle flag says whether to shuffle.
        nameOnly = true,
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
        shuffle = shuffle,
        placement = when (queueLocation) {
            INPlaybackQueueLocationNext -> VoiceQueuePlacement.Next
            INPlaybackQueueLocationLater -> VoiceQueuePlacement.Later
            else -> VoiceQueuePlacement.Now
        },
    )
}

/**
 * Siri's resolve-step answer, read by the Swift handler: [succeeded] confirms [items], [needsChoice]
 * asks the listener to pick one of [items], and otherwise the request is unsupported for
 * [unsupportedReason] (an INPlayMediaMediaItemUnsupportedReason raw value, 0 for none given).
 */
class IosSiriMediaResolution internal constructor(
    val succeeded: Boolean,
    val needsChoice: Boolean,
    val items: List<INMediaItem>,
    val unsupportedReason: Long = 0,
)

/**
 * Translates Core's resolution into SiriKit terms. Without one in time, or with nothing named, the
 * spoken words ([spoken]) are confirmed as heard and Core searches when Siri asks it to play.
 */
internal fun siriMediaResolution(
    spoken: INMediaItem,
    answer: NaviampVoiceAnswer<NaviampVoiceResolution>,
): IosSiriMediaResolution = when (val resolution = (answer as? NaviampVoiceAnswer.Finished)?.value) {
    null, NaviampVoiceResolution.Unnamed -> IosSiriMediaResolution(succeeded = true, needsChoice = false, items = listOf(spoken))
    is NaviampVoiceResolution.Found ->
        IosSiriMediaResolution(succeeded = true, needsChoice = false, items = listOf(resolution.item.siriItem()))
    is NaviampVoiceResolution.Choices ->
        IosSiriMediaResolution(succeeded = false, needsChoice = true, items = resolution.items.map { it.siriItem() })
    is NaviampVoiceResolution.Failed -> IosSiriMediaResolution(
        succeeded = false,
        needsChoice = false,
        items = emptyList(),
        unsupportedReason = when (resolution.status) {
            NaviampNamedMediaStatus.NotMusic -> INPlayMediaMediaItemUnsupportedReasonUnsupportedMediaType
            NaviampNamedMediaStatus.NoSource -> INPlayMediaMediaItemUnsupportedReasonLoginRequired
            NaviampNamedMediaStatus.CatalogUnavailable, NaviampNamedMediaStatus.RemoteUnavailable ->
                INPlayMediaMediaItemUnsupportedReasonServiceUnavailable
            else -> 0
        },
    )
}

/** What Siri heard, as an item, for a resolve step that confirms the words unchanged. */
internal fun siriSpokenItem(intent: INPlayMediaIntent): INMediaItem {
    val search = intent.mediaSearch
    return INMediaItem(
        identifier = null,
        title = search?.mediaName,
        type = search?.mediaType ?: INMediaItemTypeUnknown,
        artwork = null,
        artist = search?.artistName,
    )
}

private fun NaviampVoiceItem.siriItem() = INMediaItem(
    identifier = id,
    title = title,
    type = when (kind) {
        NamedMediaKind.Artist -> INMediaItemTypeArtist
        NamedMediaKind.ArtistRadio -> INMediaItemTypeMusicStation
        NamedMediaKind.Album -> INMediaItemTypeAlbum
        NamedMediaKind.Track -> INMediaItemTypeSong
        NamedMediaKind.Playlist -> INMediaItemTypePlaylist
        NamedMediaKind.Station -> INMediaItemTypeRadioStation
        NamedMediaKind.Genre -> INMediaItemTypeGenre
        NamedMediaKind.Any -> INMediaItemTypeUnknown
    },
    artwork = null,
    artist = artist,
)

/**
 * The play step's answer. A request still running at Core's deadline is handed to the app
 * (handle in app); iOS then asks the app delegate for the outcome, which Core already has under way.
 */
internal fun siriHandleCode(answer: NaviampVoiceAnswer<NaviampNamedMediaStatus>): INPlayMediaIntentResponseCode =
    when (answer) {
        NaviampVoiceAnswer.StillWorking -> INPlayMediaIntentResponseCodeHandleInApp
        is NaviampVoiceAnswer.Finished -> siriResponseCode(answer.value)
    }

/**
 * The SiriKit response for a finished request; Siri speaks its own localized sentence for each
 * code. A null status means the app could not start, which, like a missing source, needs the app
 * opened, so Siri offers to open it. An overtaken request reports success: it stays silent, as Core
 * reports it on every host.
 */
internal fun siriResponseCode(status: NaviampNamedMediaStatus?): INPlayMediaIntentResponseCode = when (status) {
    null, NaviampNamedMediaStatus.NoSource -> INPlayMediaIntentResponseCodeFailureRequiringAppLaunch
    NaviampNamedMediaStatus.Started, NaviampNamedMediaStatus.Resumed, NaviampNamedMediaStatus.Queued,
    NaviampNamedMediaStatus.Superseded,
    ->
        INPlayMediaIntentResponseCodeSuccess
    NaviampNamedMediaStatus.NotMusic -> INPlayMediaIntentResponseCodeFailureUnknownMediaType
    NaviampNamedMediaStatus.Empty -> INPlayMediaIntentResponseCodeFailureNoUnplayedContent
    else -> INPlayMediaIntentResponseCodeFailure
}
