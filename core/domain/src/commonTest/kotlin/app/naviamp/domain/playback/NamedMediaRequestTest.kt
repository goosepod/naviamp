package app.naviamp.domain.playback

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NamedMediaRequestTest {
    private fun attempts(query: String, hints: NamedMediaHints = NamedMediaHints(), kind: NamedMediaKind? = null) =
        assertIs<VoicePlayIntent.Named>(interpretVoicePlayRequest(VoicePlayRequest(query, hints, kind))).attempts

    private fun NamedMediaRequest.shape() = Triple(kind, name, exactOnly)

    @Test fun explicitKindsRemainDistinct() {
        assertEquals(NamedMediaRequest(NamedMediaKind.ArtistRadio, "CamelPhat", "play CamelPhat radio on Naviamp", exactOnly = true),
            namedMediaRequest("play CamelPhat radio on Naviamp"))
        assertEquals(NamedMediaKind.Artist, namedMediaRequest("play the artist CamelPhat on Naviamp")?.kind)
        assertEquals(NamedMediaKind.Album, namedMediaRequest("play the album Discovery on Naviamp")?.kind)
        assertEquals(NamedMediaKind.Playlist, namedMediaRequest("start the playlist Road Trip on Naviamp")?.kind)
        assertEquals(NamedMediaKind.Track, namedMediaRequest("play the song Halcyon on Naviamp")?.kind)
        assertEquals(NamedMediaKind.Genre, namedMediaRequest("play genre jazz")?.kind)
        assertEquals(NamedMediaKind.Station, namedMediaRequest("play the station KEXP on Naviamp")?.kind)
        assertEquals("The Album Leaf", namedMediaRequest("play the artist The Album Leaf on Naviamp")?.name)
        assertEquals("Album", namedMediaRequest("play the album Album on Naviamp")?.name)
    }

    @Test fun stationsAndArtistRadioAreDifferentRequests() {
        assertEquals(listOf(NamedMediaRequest(NamedMediaKind.Station, "KEXP", "play KEXP radio station on Naviamp")),
            attempts("play KEXP radio station on Naviamp"))
        assertEquals(NamedMediaKind.Station, attempts("play KEXP station").single().kind)
        // "X radio": generated artist radio first, then genre radio, then a saved station, then anything.
        assertEquals(
            listOf(
                Triple(NamedMediaKind.ArtistRadio, "CamelPhat", true),
                Triple(NamedMediaKind.Genre, "CamelPhat", true),
                Triple(NamedMediaKind.Station, "CamelPhat radio", false),
                Triple(NamedMediaKind.Station, "CamelPhat", true),
                Triple(NamedMediaKind.ArtistRadio, "CamelPhat", false),
                Triple(NamedMediaKind.Any, "CamelPhat radio", true),
            ),
            attempts("Hey Google, play CamelPhat radio on Naviamp").map { it.shape() },
        )
        assertEquals("CamelPhat", attempts("play artist CamelPhat radio").first().name)
    }

    @Test fun typeWordsInsideNamesFallBackToTheWholeName() {
        // "The Album Leaf" is an artist; the typed reading is tried exactly before the whole name.
        assertEquals(
            listOf(
                Triple(NamedMediaKind.Album, "Leaf", true),
                Triple(NamedMediaKind.Any, "Album Leaf", true),
                Triple(NamedMediaKind.Album, "Leaf", false),
            ),
            attempts("play The Album Leaf").map { it.shape() },
        )
        assertEquals(
            listOf(
                Triple(NamedMediaKind.Playlist, "Road Trip", true),
                Triple(NamedMediaKind.Any, "Road Trip playlist", true),
                Triple(NamedMediaKind.Playlist, "Road Trip", false),
            ),
            attempts("play my Road Trip playlist").map { it.shape() },
        )
    }

    @Test fun unqualifiedNamesSearchEveryKindAndSplitArtistCredits() {
        assertEquals(listOf(Triple(NamedMediaKind.Any, "Daft Punk", false)), attempts("play Daft Punk").map { it.shape() })
        val split = attempts("play Discovery by Daft Punk")
        assertEquals(NamedMediaRequest(NamedMediaKind.Any, "Discovery by Daft Punk", "play Discovery by Daft Punk"), split[0])
        assertEquals("Discovery", split[1].name)
        assertEquals("Daft Punk", split[1].artist)
        // Artist and playlist names are never split.
        assertTrue(attempts("play the artist Stand by Me").none { it.artist != null })
        assertTrue(attempts("play the playlist Stand by Me").none { it.artist != null })
    }

    @Test fun unnamedRequestsResumeAndEmptyStructuredRequestsAreUnrecognized() {
        for (query in listOf("", "  ", "play", "play music", "Hey Google, play music on Naviamp", "play something")) {
            assertEquals(VoicePlayIntent.Resume, interpretVoicePlayRequest(VoicePlayRequest(query)), query)
        }
        assertEquals(VoicePlayIntent.Unrecognized,
            interpretVoicePlayRequest(VoicePlayRequest("", structuredKind = NamedMediaKind.Album)))
        assertNull(namedMediaRequest("play"))
    }

    @Test fun structuredRequestsKeepTheirKindAndName() {
        assertEquals(listOf(Triple(NamedMediaKind.Artist, "The Album Leaf", false)),
            attempts("The Album Leaf", kind = NamedMediaKind.Artist).map { it.shape() })
        assertEquals(listOf(Triple(NamedMediaKind.ArtistRadio, "CamelPhat", false)),
            attempts("CamelPhat", kind = NamedMediaKind.ArtistRadio).map { it.shape() })
    }

    @Test fun nativeHintAppliesOnlyWhenSpeechHasNoExplicitType() {
        assertEquals(NamedMediaRequest(NamedMediaKind.Album, "Discovery", "Discovery"),
            namedMediaRequest("Discovery", NamedMediaKind.Album))
        assertEquals(NamedMediaKind.ArtistRadio,
            namedMediaRequest("CamelPhat radio", NamedMediaKind.Artist, "CamelPhat")?.kind)
        assertEquals(NamedMediaRequest(NamedMediaKind.Artist, "The Album Leaf", "The Album Leaf"),
            namedMediaRequest("The Album Leaf", NamedMediaKind.Artist, "The Album Leaf"))
        assertEquals("CamelPhat", namedMediaRequest("CamelPhat", NamedMediaKind.ArtistRadio)?.name)
        assertEquals("Road Trip", namedMediaRequest("Road Trip", NamedMediaKind.Playlist)?.name)
        // A hint with the album's artist narrows the album; an empty query with a hinted name still plays.
        val album = attempts("", NamedMediaHints(NamedMediaKind.Album, album = "Discovery", artist = "Daft Punk")).first()
        assertEquals(NamedMediaRequest(NamedMediaKind.Album, "Discovery", "", artist = "Daft Punk"), album)
        // A mislabelled hint keeps the spoken words available as an unqualified fallback.
        val genre = attempts("Kind of Blue", NamedMediaHints(NamedMediaKind.Genre, genre = "Jazz"))
        assertEquals(Triple(NamedMediaKind.Genre, "Jazz", false), genre.first().shape())
        assertEquals(Triple(NamedMediaKind.Any, "Kind of Blue", false), genre.last().shape())
    }

    @Test fun structuredFieldsWithoutAKindStillNameSomething() {
        // Siri and Android may send an artist beside the name without saying what the name is.
        assertEquals(listOf(NamedMediaRequest(NamedMediaKind.Any, "Discovery", "Discovery", artist = "Daft Punk")),
            attempts("Discovery", NamedMediaHints(title = "Discovery", artist = "Daft Punk")))
        // The artist's own name is not a qualifier of itself.
        assertEquals(null, attempts("Daft Punk", NamedMediaHints(title = "Daft Punk", artist = "Daft Punk")).first().artist)
        // No spoken text at all: the populated field says what was named.
        assertEquals(Triple(NamedMediaKind.Genre, "Jazz", false), attempts("", NamedMediaHints(genre = "Jazz")).first().shape())
        assertEquals(NamedMediaRequest(NamedMediaKind.Album, "Discovery", "", artist = "Daft Punk"),
            attempts("", NamedMediaHints(album = "Discovery", artist = "Daft Punk")).first())
        assertEquals(VoicePlayIntent.Resume, interpretVoicePlayRequest(VoicePlayRequest("", NamedMediaHints())))
    }

    @Test fun aSpokenTypeKeepsTheAssistantsArtist() {
        val attempts = attempts("song Home", NamedMediaHints(NamedMediaKind.Track, title = "Home", artist = "Justice"))
        // Every interpretation that could match a song stays limited to Justice.
        assertEquals(listOf("Justice", "Justice", "Justice"), attempts.map { it.artist })
        assertEquals(listOf(NamedMediaKind.Track, NamedMediaKind.Any, NamedMediaKind.Track), attempts.map { it.kind })
        assertEquals("Home", attempts.first().name)
        // Without an artist hint the typed request is unchanged.
        assertEquals(listOf(null, null, null), attempts("song Home").map { it.artist })
    }

    @Test fun aKindNaviampCannotPlayIsUnsupportedNotGuessed() {
        // A podcast named Home must not play the album or song called Home.
        assertEquals(VoicePlayIntent.Unsupported,
            interpretVoicePlayRequest(VoicePlayRequest("Home", NamedMediaHints(title = "Home"), unsupportedKind = true)))
        assertEquals(VoicePlayIntent.Unsupported, interpretVoicePlayRequest(VoicePlayRequest("", unsupportedKind = true)))
    }

    @Test fun aSongOrAlbumWithOnlyAnArtistPlaysThatArtistNotTheQueue() {
        for (kind in listOf(NamedMediaKind.Track, NamedMediaKind.Album)) {
            val intent = interpretVoicePlayRequest(VoicePlayRequest("", NamedMediaHints(kind, artist = "Justice")))
            assertEquals(VoicePlayIntent.Named(listOf(NamedMediaRequest(NamedMediaKind.Artist, "Justice", "", exactOnly = true))), intent)
        }
        // Nothing named at all still resumes.
        assertEquals(VoicePlayIntent.Resume, interpretVoicePlayRequest(VoicePlayRequest("", NamedMediaHints(NamedMediaKind.Track))))
    }

    @Test fun tiesNeverSelectAnUnrelatedItem() {
        assertEquals(NamedMediaMatchStatus.Matched,
            namedMediaMatch("Chemical Brothers", listOf("The Chemical Brothers", "Chemical Brothers Live")) { it }.status)
        assertEquals(NamedMediaMatchStatus.Ambiguous,
            namedMediaMatch("Discovery", listOf("Discovery", "Discovery")) { it }.status)
        assertEquals(NamedMediaMatchStatus.Missing,
            namedMediaMatch("Unknown", listOf("Discovery")) { it }.status)
        assertEquals(NamedMediaMatchStatus.Missing,
            namedMediaMatch("", listOf("Discovery")) { it }.status)
    }

    @Test fun matchQualityAndEditionsOfOneItem() {
        assertEquals(0, namedMediaMatch("Road Trip", listOf("Road Trip", "Road Trip Two")) { it }.quality)
        assertEquals(1, namedMediaMatch("Road", listOf("Road Trip")) { it }.quality)
        assertEquals(2, namedMediaMatch("Trip", listOf("Road Trip")) { it }.quality)
        assertEquals(NamedMediaMatchStatus.Missing, namedMediaMatch("Road", listOf("Road Trip"), exactOnly = true) { it }.status)
        // Two editions of one album by one artist are the same answer; by different artists they are a question.
        val editions = listOf("Discovery" to "Daft Punk", "Discovery" to "Daft Punk")
        assertEquals(NamedMediaMatchStatus.Matched,
            namedMediaMatch("Discovery", editions, sameItem = { it.second }) { it.first }.status)
        val different = listOf("Discovery" to "Daft Punk", "Discovery" to "Electric Light Orchestra")
        assertEquals(NamedMediaMatchStatus.Ambiguous,
            namedMediaMatch("Discovery", different, sameItem = { it.second }) { it.first }.status)
        assertTrue(namedMediaArtistMatches("Daft Punk", "Daft Punk feat. Pharrell Williams"))
        assertTrue(!namedMediaArtistMatches("Daft Punk", "Justice"))
    }

    @Test fun artistQualifiersMatchWholeCreditedNames() {
        assertTrue(namedMediaArtistMatches("Queen", "Queen & David Bowie"))
        assertTrue(namedMediaArtistMatches("David Bowie", "Queen & David Bowie"))
        assertTrue(namedMediaArtistMatches("The Beatles", "Beatles"))
        assertTrue(namedMediaArtistMatches("Earth, Wind and Fire", "Earth, Wind & Fire"))
        assertTrue(namedMediaArtistMatches("Pharrell Williams", "Daft Punk", credits = listOf("Daft Punk", "Pharrell Williams")))
        // A name inside another artist's name is a different artist, in either direction.
        assertTrue(!namedMediaArtistMatches("Queen", "Queens of the Stone Age"))
        assertTrue(!namedMediaArtistMatches("Queens of the Stone Age", "Queen"))
        assertTrue(!namedMediaArtistMatches("", "Queen"))
    }
}
