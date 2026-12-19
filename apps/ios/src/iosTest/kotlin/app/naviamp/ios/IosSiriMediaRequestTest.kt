package app.naviamp.ios

import app.naviamp.domain.playback.NamedMediaKind
import app.naviamp.domain.playback.NamedMediaRequest
import app.naviamp.domain.playback.VoicePlayIntent
import app.naviamp.domain.playback.interpretVoicePlayRequest
import app.naviamp.domain.playback.VoicePlayOptions
import app.naviamp.domain.playback.VoiceQueuePlacement
import app.naviamp.domain.playback.options
import app.naviamp.presentation.NaviampVoiceAnswer
import app.naviamp.presentation.NaviampVoiceItem
import app.naviamp.presentation.NaviampVoiceItemReference
import app.naviamp.presentation.NaviampVoiceResolution
import platform.Foundation.NSNumber
import app.naviamp.presentation.NaviampNamedMediaStatus
import platform.Intents.INMediaItemTypeAlbum
import platform.Intents.INMediaItemTypeArtist
import platform.Intents.INMediaItemTypePodcastShow
import platform.Intents.INMediaItemTypeAudioBook
import platform.Intents.INMediaItemTypeMusic
import platform.Intents.INMediaItemTypeMusicStation
import platform.Intents.INMediaItemTypePlaylist
import platform.Intents.INMediaItemTypeSong
import platform.Intents.INMediaItemTypeUnknown
import platform.Intents.INPlayMediaIntentResponseCodeFailure
import platform.Intents.INPlayMediaIntentResponseCodeFailureNoUnplayedContent
import platform.Intents.INPlayMediaIntentResponseCodeFailureRequiringAppLaunch
import platform.Intents.INPlayMediaIntentResponseCodeFailureUnknownMediaType
import platform.Intents.INPlayMediaIntentResponseCodeSuccess
import platform.Intents.INMediaItem
import platform.Intents.INMediaItemType
import platform.Intents.INMediaItemTypeGenre
import platform.Intents.INMediaItemTypeStation
import platform.Intents.INMediaReferenceUnknown
import platform.Intents.INMediaSearch
import platform.Intents.INMediaSortOrderUnknown
import platform.Intents.INPlayMediaIntent
import platform.Intents.INPlaybackQueueLocation
import platform.Intents.INPlaybackQueueLocationLater
import platform.Intents.INPlaybackQueueLocationNext
import platform.Intents.INPlaybackQueueLocationUnknown
import platform.Intents.INPlayMediaIntentResponseCodeHandleInApp
import platform.Intents.INPlayMediaMediaItemUnsupportedReasonUnsupportedMediaType
import platform.Intents.INPlaybackRepeatModeUnknown
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IosSiriMediaRequestTest {
    private fun first(type: Long, name: String?, artist: String? = null, album: String? = null, genre: String? = null) =
        (interpretVoicePlayRequest(iosVoicePlayRequest(type, name, artist, album, genre)) as VoicePlayIntent.Named).primary

    @Test fun siriMediaTypesBecomeSharedKinds() {
        assertEquals(NamedMediaRequest(NamedMediaKind.Artist, "CamelPhat"), first(INMediaItemTypeArtist, "CamelPhat"))
        assertEquals(NamedMediaRequest(NamedMediaKind.ArtistRadio, "CamelPhat", exactOnly = true), first(INMediaItemTypeMusicStation, "CamelPhat"))
        assertEquals(NamedMediaRequest(NamedMediaKind.Playlist, "Road Trip"), first(INMediaItemTypePlaylist, "Road Trip"))
        assertEquals(NamedMediaRequest(NamedMediaKind.Album, "Discovery", artist = "Daft Punk"),
            first(INMediaItemTypeAlbum, "Discovery", artist = "Daft Punk"))
        assertEquals(NamedMediaRequest(NamedMediaKind.Track, "Home", artist = "Justice"),
            first(INMediaItemTypeSong, "Home", artist = "Justice"))
    }

    private fun intent(
        search: INMediaSearch?,
        container: INMediaItem? = null,
        items: List<INMediaItem>? = null,
        shuffled: Boolean? = null,
        location: INPlaybackQueueLocation = INPlaybackQueueLocationUnknown,
    ) =
        INPlayMediaIntent(
            mediaItems = items,
            mediaContainer = container,
            playShuffled = shuffled?.let { NSNumber(bool = it) },
            playbackRepeatMode = INPlaybackRepeatModeUnknown,
            resumePlayback = null,
            playbackQueueLocation = location,
            playbackSpeed = null,
            mediaSearch = search,
        )

    private fun search(type: INMediaItemType, name: String?, artist: String? = null, album: String? = null, genre: String? = null) =
        INMediaSearch(
            mediaType = type,
            sortOrder = INMediaSortOrderUnknown,
            mediaName = name,
            artistName = artist,
            albumName = album,
            genreNames = genre?.let { listOf(it) },
            moodNames = null,
            releaseDate = null,
            reference = INMediaReferenceUnknown,
            mediaIdentifier = null,
        )

    private fun named(intent: INPlayMediaIntent) =
        (interpretVoicePlayRequest(iosVoicePlayRequest(intent)) as VoicePlayIntent.Named).primary

    /** The issue's spoken examples, as SiriKit delivers them in a real INPlayMediaIntent. */
    @Test fun siriIntentsReachTheSharedRequest() {
        assertEquals(NamedMediaRequest(NamedMediaKind.ArtistRadio, "CamelPhat", exactOnly = true), named(intent(search(INMediaItemTypeMusicStation, "CamelPhat"))))
        assertEquals(NamedMediaRequest(NamedMediaKind.Artist, "CamelPhat"), named(intent(search(INMediaItemTypeArtist, "CamelPhat"))))
        assertEquals(NamedMediaRequest(NamedMediaKind.Album, "Discovery", artist = "Daft Punk"),
            named(intent(search(INMediaItemTypeAlbum, "Discovery", artist = "Daft Punk"))))
        assertEquals(NamedMediaRequest(NamedMediaKind.Playlist, "Road Trip"), named(intent(search(INMediaItemTypePlaylist, "Road Trip"))))
        assertEquals(NamedMediaRequest(NamedMediaKind.Track, "Home", artist = "Justice"),
            named(intent(search(INMediaItemTypeSong, "Home", artist = "Justice"))))
        assertEquals(NamedMediaKind.Station, named(intent(search(INMediaItemTypeStation, "Radio Paradise"))).kind)
        assertEquals(NamedMediaKind.Genre, named(intent(search(INMediaItemTypeGenre, "Jazz"))).kind)
        assertEquals(NamedMediaRequest(NamedMediaKind.Any, "Discovery"), named(intent(search(INMediaItemTypeUnknown, "Discovery"))))
    }

    @Test fun aResolvedItemFillsInWhatTheSearchLacks() {
        val album = INMediaItem(identifier = null, title = "Discovery", type = INMediaItemTypeAlbum, artwork = null, artist = "Daft Punk")
        assertEquals(NamedMediaRequest(NamedMediaKind.Album, "Discovery", artist = "Daft Punk"), named(intent(null, container = album)))
        assertEquals(NamedMediaRequest(NamedMediaKind.Album, "Discovery", artist = "Daft Punk"), named(intent(null, items = listOf(album))))
        assertEquals(NamedMediaKind.Album, named(intent(search(INMediaItemTypeUnknown, null), container = album)).kind)
        assertEquals(VoicePlayIntent.Resume, interpretVoicePlayRequest(iosVoicePlayRequest(intent(null))))
        assertEquals(VoicePlayIntent.NotMusic,
            interpretVoicePlayRequest(iosVoicePlayRequest(intent(search(INMediaItemTypePodcastShow, "Home")))))
    }

    @Test fun anUnknownTypeLeavesTheKindToCore() {
        assertEquals(NamedMediaRequest(NamedMediaKind.Any, "Discovery"), first(INMediaItemTypeUnknown, "Discovery"))
        assertEquals(NamedMediaRequest(NamedMediaKind.Any, "Discovery", artist = "Daft Punk"),
            first(INMediaItemTypeUnknown, "Discovery", artist = "Daft Punk"))
        assertEquals(NamedMediaKind.Genre, first(INMediaItemTypeUnknown, null, genre = "Jazz").kind)
        assertEquals(VoicePlayIntent.Resume, interpretVoicePlayRequest(iosVoicePlayRequest(INMediaItemTypeUnknown, null, null, null, null)))
    }

    @Test fun aTypeThatIsNotMusicIsReportedAsSuch() {
        assertEquals(VoicePlayIntent.NotMusic,
            interpretVoicePlayRequest(iosVoicePlayRequest(INMediaItemTypePodcastShow, "Home", null, null, null)))
        assertEquals(VoicePlayIntent.NotMusic,
            interpretVoicePlayRequest(iosVoicePlayRequest(INMediaItemTypeAudioBook, "Home", null, null, null)))
        // Siri's general music type is music: "play jazz music" is searched, not refused.
        assertEquals(NamedMediaRequest(NamedMediaKind.Any, "Discovery"),
            (interpretVoicePlayRequest(iosVoicePlayRequest(INMediaItemTypeMusic, "Discovery", null, null, null)) as VoicePlayIntent.Named).primary)
        // Song with only an artist plays the artist instead of resuming the queue.
        assertEquals(NamedMediaRequest(NamedMediaKind.Artist, "Justice", "", exactOnly = true),
            (interpretVoicePlayRequest(iosVoicePlayRequest(INMediaItemTypeSong, null, "Justice", null, null)) as VoicePlayIntent.Named).primary)
    }

    @Test fun outcomesBecomeSiriResponseCodes() {
        assertEquals(INPlayMediaIntentResponseCodeSuccess, siriResponseCode(NaviampNamedMediaStatus.Started))
        assertEquals(INPlayMediaIntentResponseCodeSuccess, siriResponseCode(NaviampNamedMediaStatus.Resumed))
        assertEquals(INPlayMediaIntentResponseCodeSuccess, siriResponseCode(NaviampNamedMediaStatus.Superseded))
        assertEquals(INPlayMediaIntentResponseCodeFailureUnknownMediaType, siriResponseCode(NaviampNamedMediaStatus.NotMusic))
        // Artist radio this server cannot build is music, not an unknown media type.
        assertEquals(INPlayMediaIntentResponseCodeFailure, siriResponseCode(NaviampNamedMediaStatus.Unsupported))
        assertEquals(INPlayMediaIntentResponseCodeFailureNoUnplayedContent, siriResponseCode(NaviampNamedMediaStatus.Empty))
        assertEquals(INPlayMediaIntentResponseCodeFailureRequiringAppLaunch, siriResponseCode(NaviampNamedMediaStatus.NoSource))
        assertEquals(INPlayMediaIntentResponseCodeFailureRequiringAppLaunch, siriResponseCode(null))
        assertEquals(INPlayMediaIntentResponseCodeFailure, siriResponseCode(NaviampNamedMediaStatus.NoMatch))
        assertEquals(INPlayMediaIntentResponseCodeFailure, siriResponseCode(NaviampNamedMediaStatus.Ambiguous))
        assertEquals(INPlayMediaIntentResponseCodeFailure, siriResponseCode(NaviampNamedMediaStatus.CatalogUnavailable))
    }

    @Test fun siriNamesAreNamesNotSentences() {
        val request = iosVoicePlayRequest(intent(search(INMediaItemTypeAlbum, "Shuffle the Deck")))
        assertTrue(request.nameOnly)
        assertEquals(VoicePlayOptions(), request.options())
    }

    @Test fun shuffleAndQueuePositionReachCore() {
        val album = search(INMediaItemTypeAlbum, "Discovery")
        assertEquals(VoicePlayOptions(shuffle = true, placement = VoiceQueuePlacement.Next),
            iosVoicePlayRequest(intent(album, shuffled = true, location = INPlaybackQueueLocationNext)).options())
        assertEquals(VoiceQueuePlacement.Later, iosVoicePlayRequest(intent(album, location = INPlaybackQueueLocationLater)).placement)
        assertEquals(VoicePlayOptions(), iosVoicePlayRequest(intent(album)).options())
    }

    @Test fun coreResolutionsBecomeSiriResolveAnswers() {
        val spoken = INMediaItem(identifier = null, title = "Discovery", type = INMediaItemTypeUnknown, artwork = null, artist = null)
        val item = NaviampVoiceItem("naviamp-voice:1", NamedMediaKind.Album, "Discovery", "Daft Punk")
        val found = siriMediaResolution(listOf(spoken), NaviampVoiceResolution.Found(item))
        assertTrue(found.succeeded)
        assertEquals("naviamp-voice:1", found.items.single().identifier)
        assertEquals(INMediaItemTypeAlbum, found.items.single().type)
        val choices = siriMediaResolution(listOf(spoken),
            NaviampVoiceResolution.Choices(listOf(item, item.copy(id = "naviamp-voice:2"))))
        assertTrue(choices.needsChoice)
        assertEquals(2, choices.items.size)
        val notMusic = siriMediaResolution(listOf(spoken),
            NaviampVoiceResolution.Failed(NaviampNamedMediaStatus.NotMusic))
        assertEquals(INPlayMediaMediaItemUnsupportedReasonUnsupportedMediaType, notMusic.unsupportedReason)
        // Nothing named, too slow, or the app not running: what Siri heard is confirmed and Core searches when playing.
        assertEquals(listOf(spoken), siriMediaResolution(listOf(spoken), NaviampVoiceResolution.Unnamed).items)
        assertTrue(siriMediaResolution(emptyList(), NaviampVoiceResolution.Unnamed).succeeded)
        assertEquals(emptyList(), siriHeardItems(intent(null)))
    }

    @Test fun aSlowPlayIsHandedToTheApp() {
        assertEquals(INPlayMediaIntentResponseCodeHandleInApp, siriHandleCode(NaviampVoiceAnswer.StillWorking))
        assertEquals(INPlayMediaIntentResponseCodeSuccess, siriHandleCode(NaviampVoiceAnswer.Finished(NaviampNamedMediaStatus.Queued)))
        val confirmed = INMediaItem(identifier = "naviamp-voice:3", title = "Discovery", type = INMediaItemTypeAlbum, artwork = null, artist = null)
        assertEquals(NaviampVoiceItemReference("naviamp-voice:3", "Discovery"), siriConfirmedItem(intent(null, items = listOf(confirmed))))
        // Items Siri already holds are what a resolve step confirms when Core has nothing better in time.
        assertEquals(listOf(confirmed), siriHeardItems(intent(search(INMediaItemTypeAlbum, "Disco"), items = listOf(confirmed))))
        assertEquals("Disco", siriHeardItems(intent(search(INMediaItemTypeAlbum, "Disco"))).single().title)
    }
}
