package app.naviamp.ios

import app.naviamp.domain.playback.NamedMediaKind
import app.naviamp.domain.playback.NamedMediaRequest
import app.naviamp.domain.playback.VoicePlayIntent
import app.naviamp.domain.playback.interpretVoicePlayRequest
import app.naviamp.presentation.NaviampNamedMediaStatus
import platform.Intents.INMediaItemTypeAlbum
import platform.Intents.INMediaItemTypeArtist
import platform.Intents.INMediaItemTypePodcastShow
import platform.Intents.INMediaItemTypeAudioBook
import platform.Intents.INMediaItemTypeMusicStation
import platform.Intents.INMediaItemTypePlaylist
import platform.Intents.INMediaItemTypeSong
import platform.Intents.INMediaItemTypeUnknown
import platform.Intents.INPlayMediaIntentResponseCodeFailure
import platform.Intents.INPlayMediaIntentResponseCodeFailureUnknownMediaType
import platform.Intents.INPlayMediaIntentResponseCodeSuccess
import kotlin.test.Test
import kotlin.test.assertEquals

class IosSiriMediaRequestTest {
    private fun first(type: Long, name: String?, artist: String? = null, album: String? = null, genre: String? = null) =
        (interpretVoicePlayRequest(iosVoicePlayRequest(type, name, artist, album, genre)) as VoicePlayIntent.Named).primary

    @Test fun siriMediaTypesBecomeSharedKinds() {
        assertEquals(NamedMediaRequest(NamedMediaKind.Artist, "CamelPhat"), first(INMediaItemTypeArtist, "CamelPhat"))
        assertEquals(NamedMediaRequest(NamedMediaKind.ArtistRadio, "CamelPhat"), first(INMediaItemTypeMusicStation, "CamelPhat"))
        assertEquals(NamedMediaRequest(NamedMediaKind.Playlist, "Road Trip"), first(INMediaItemTypePlaylist, "Road Trip"))
        assertEquals(NamedMediaRequest(NamedMediaKind.Album, "Discovery", artist = "Daft Punk"),
            first(INMediaItemTypeAlbum, "Discovery", artist = "Daft Punk"))
        assertEquals(NamedMediaRequest(NamedMediaKind.Track, "Home", artist = "Justice"),
            first(INMediaItemTypeSong, "Home", artist = "Justice"))
    }

    @Test fun anUnknownTypeLeavesTheKindToCore() {
        assertEquals(NamedMediaRequest(NamedMediaKind.Any, "Discovery"), first(INMediaItemTypeUnknown, "Discovery"))
        assertEquals(NamedMediaRequest(NamedMediaKind.Any, "Discovery", artist = "Daft Punk"),
            first(INMediaItemTypeUnknown, "Discovery", artist = "Daft Punk"))
        assertEquals(NamedMediaKind.Genre, first(INMediaItemTypeUnknown, null, genre = "Jazz").kind)
        assertEquals(VoicePlayIntent.Resume, interpretVoicePlayRequest(iosVoicePlayRequest(INMediaItemTypeUnknown, null, null, null, null)))
    }

    @Test fun aTypeNaviampCannotPlayIsReportedUnsupported() {
        assertEquals(VoicePlayIntent.Unsupported,
            interpretVoicePlayRequest(iosVoicePlayRequest(INMediaItemTypePodcastShow, "Home", null, null, null)))
        assertEquals(VoicePlayIntent.Unsupported,
            interpretVoicePlayRequest(iosVoicePlayRequest(INMediaItemTypeAudioBook, "Home", null, null, null)))
        // Song with only an artist plays the artist instead of resuming the queue.
        assertEquals(NamedMediaRequest(NamedMediaKind.Artist, "Justice", "", exactOnly = true),
            (interpretVoicePlayRequest(iosVoicePlayRequest(INMediaItemTypeSong, null, "Justice", null, null)) as VoicePlayIntent.Named).primary)
    }

    @Test fun outcomesBecomeSiriResponseCodes() {
        assertEquals(INPlayMediaIntentResponseCodeSuccess, NaviampNamedMediaStatus.Started.siriResponseCode())
        assertEquals(INPlayMediaIntentResponseCodeSuccess, NaviampNamedMediaStatus.Resumed.siriResponseCode())
        assertEquals(INPlayMediaIntentResponseCodeFailureUnknownMediaType, NaviampNamedMediaStatus.Unsupported.siriResponseCode())
        assertEquals(INPlayMediaIntentResponseCodeFailure, NaviampNamedMediaStatus.NoMatch.siriResponseCode())
    }
}
