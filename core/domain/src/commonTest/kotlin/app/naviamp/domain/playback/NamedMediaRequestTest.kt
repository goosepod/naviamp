package app.naviamp.domain.playback

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NamedMediaRequestTest {
    private fun attempts(query: String, hints: NamedMediaHints = NamedMediaHints(), kind: NamedMediaKind? = null) =
        assertIs<VoicePlayIntent.Named>(interpretVoicePlayRequest(VoicePlayRequest(query, hints, kind))).attempts

    private fun NamedMediaRequest.shape() = Triple(kind, name, exactOnly)

    @Test fun spokenNamesMatchWithoutTheirAccents() {
        // Speech recognition usually returns names without accents.
        assertEquals("los del rio".namedMediaKey(), "Los del Río".namedMediaKey())
        assertEquals("Beyonce".namedMediaKey(), "Beyoncé".namedMediaKey())
        assertEquals("Motley Crue".namedMediaKey(), "Mötley Crüe".namedMediaKey())
        assertEquals("Sigur Ros".namedMediaKey(), "Sigur Rós".namedMediaKey())
        assertEquals("Mylo Strasse".namedMediaKey(), "Mylo Straße".namedMediaKey())
        assertTrue(namedMediaArtistMatches("Celine Dion", "Céline Dion & Andrea Bocelli"))
        // Letters outside the Latin accents are kept as they are.
        assertEquals("宇多田ヒカル", "宇多田ヒカル".namedMediaKey())
        assertFalse("Rio".namedMediaKey() == "Rin".namedMediaKey())
    }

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
        assertEquals(NamedMediaRequest(NamedMediaKind.Station, "KEXP", "play KEXP radio station on Naviamp"),
            attempts("play KEXP radio station on Naviamp").first())
        // A saved station first, then anything named exactly the whole phrase.
        assertEquals(listOf(Triple(NamedMediaKind.Station, "KEXP", false), Triple(NamedMediaKind.Any, "KEXP station", true)),
            attempts("play KEXP station").map { it.shape() })
        // "X radio": generated artist radio first, then genre radio, then a saved station, then
        // anything named exactly that, and only then radio for an artist whose name contains X.
        assertEquals(
            listOf(
                Triple(NamedMediaKind.ArtistRadio, "CamelPhat", true),
                Triple(NamedMediaKind.Genre, "CamelPhat", true),
                Triple(NamedMediaKind.Station, "CamelPhat radio", false),
                Triple(NamedMediaKind.Station, "CamelPhat", true),
                Triple(NamedMediaKind.Any, "CamelPhat radio", true),
                Triple(NamedMediaKind.ArtistRadio, "CamelPhat", false),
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

    @Test fun typeWordsOutrankStationAndRadioInsideTheName() {
        assertEquals(Triple(NamedMediaKind.Album, "Station to Station", true),
            attempts("play the album Station to Station").first().shape())
        assertEquals(Triple(NamedMediaKind.Track, "Pirate Radio", true),
            attempts("play the song Pirate Radio on Naviamp").first().shape())
        assertEquals(Triple(NamedMediaKind.Playlist, "Radio Hits", true),
            attempts("play my Radio Hits playlist").first().shape())
        // Without a type word, a station reading still falls back to the whole name.
        assertEquals(
            listOf(Triple(NamedMediaKind.Station, "to Station", false), Triple(NamedMediaKind.Any, "Station to Station", true)),
            attempts("play Station to Station").map { it.shape() },
        )
        // "artist X radio" and "genre X radio" remain radio.
        assertEquals(Triple(NamedMediaKind.ArtistRadio, "CamelPhat", true), attempts("play artist CamelPhat radio").first().shape())
    }

    @Test fun titlesThatBeginWithRequestWordsAreTriedWhole() {
        // Assistants often send only the name, with no "play" in front.
        assertEquals(
            listOf(Triple(NamedMediaKind.Any, "Start Me Up", true), Triple(NamedMediaKind.Any, "Me Up", false)),
            attempts("Start Me Up").map { it.shape() },
        )
        assertEquals(Triple(NamedMediaKind.Any, "My Way", true), attempts("My Way").first().shape())
        assertEquals(Triple(NamedMediaKind.Any, "Some Nights", true), attempts("play Some Nights").first().shape())
        // "Play" and "the" are not kept: they would only add a failed lookup to almost every request.
        assertEquals(listOf(Triple(NamedMediaKind.Any, "Daft Punk", false)), attempts("play Daft Punk").map { it.shape() })
        assertEquals(listOf(Triple(NamedMediaKind.Any, "Beatles", false)), attempts("play the Beatles").map { it.shape() })
    }

    @Test fun genericWordsThatAreAlsoTitlesAreSearchedExactlyThenResume() {
        for (query in listOf("Something", "Anything", "Listen to the Music", "play the music")) {
            val intent = assertIs<VoicePlayIntent.Named>(interpretVoicePlayRequest(VoicePlayRequest(query)), query)
            assertTrue(intent.resumeIfMissing, query)
            // Only the whole phrase, exactly: "play the music" must not play an album merely containing "music".
            assertEquals(listOf(Triple(NamedMediaKind.Any, query, true)), intent.attempts.map { it.shape() }, query)
        }
        for (query in listOf("start something", "put on some music", "music", "play some songs")) {
            assertEquals(VoicePlayIntent.Resume, interpretVoicePlayRequest(VoicePlayRequest(query)), query)
        }
        assertEquals(false, assertIs<VoicePlayIntent.Named>(interpretVoicePlayRequest(VoicePlayRequest("play Daft Punk"))).resumeIfMissing)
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
        // The artist narrows the search first; the name alone follows in case the artist was misheard.
        assertEquals(
            listOf(
                NamedMediaRequest(NamedMediaKind.Any, "Discovery", "Discovery", artist = "Daft Punk"),
                NamedMediaRequest(NamedMediaKind.Any, "Discovery", "Discovery"),
            ),
            attempts("Discovery", NamedMediaHints(title = "Discovery", artist = "Daft Punk")),
        )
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
        assertEquals(VoicePlayIntent.NotMusic,
            interpretVoicePlayRequest(VoicePlayRequest("Home", NamedMediaHints(title = "Home"), notMusic = true)))
        assertEquals(VoicePlayIntent.NotMusic, interpretVoicePlayRequest(VoicePlayRequest("", notMusic = true)))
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

    @Test fun aSpokenShuffleIsAnOptionNotPartOfTheName() {
        assertEquals(VoicePlayOptions(shuffle = true), VoicePlayRequest("shuffle Daft Punk").options())
        assertEquals(VoicePlayOptions(shuffle = true), VoicePlayRequest("hey Siri, shuffle the album Discovery").options())
        assertEquals(VoicePlayOptions(), VoicePlayRequest("play Daft Punk").options())
        assertEquals(VoicePlayOptions(placement = VoiceQueuePlacement.Next),
            VoicePlayRequest("Daft Punk", placement = VoiceQueuePlacement.Next).options())
        val named = assertIs<VoicePlayIntent.Named>(interpretVoicePlayRequest(VoicePlayRequest("shuffle Daft Punk")))
        assertTrue(named.attempts.any { it.name == "Daft Punk" })
        // "Shuffle" alone may be the song "Shuffle": tried exactly, resuming shuffled when nothing has that name.
        val shuffle = assertIs<VoicePlayIntent.Named>(interpretVoicePlayRequest(VoicePlayRequest("shuffle")))
        assertEquals(listOf(Triple(NamedMediaKind.Any, "shuffle", true)), shuffle.attempts.map { it.shape() })
        assertTrue(shuffle.resumeIfMissing)
        assertEquals(VoicePlayOptions(shuffle = true), VoicePlayRequest("shuffle").options())
        assertEquals(VoicePlayIntent.Resume, interpretVoicePlayRequest(VoicePlayRequest("shuffle my music")))
    }

    @Test fun anAmbiguousMatchKeepsOneCandidatePerItem() {
        data class Album(val title: String, val artist: String)
        val match = namedMediaMatch(
            "Era",
            listOf(Album("Era Vulgaris", "QOTSA"), Album("Era Vulgaris", "QOTSA"), Album("Era Extraordinary", "QOTSA")),
            sameItem = { "${it.title}|${it.artist}" },
            name = Album::title,
        )
        assertEquals(NamedMediaMatchStatus.Ambiguous, match.status)
        assertEquals(listOf("Era Vulgaris", "Era Extraordinary"), match.candidates.map { it.title })
    }

    @Test fun aSongCalledShuffleIsSearchedNotResumed() {
        val named = assertIs<VoicePlayIntent.Named>(interpretVoicePlayRequest(VoicePlayRequest("play Shuffle")))
        assertEquals(listOf(Triple(NamedMediaKind.Any, "Shuffle", true)), named.attempts.map { it.shape() })
        assertTrue(named.resumeIfMissing)
        assertEquals(VoicePlayOptions(), VoicePlayRequest("play Shuffle").options())
    }

    @Test fun aTitleThatStartsWithShuffleIsNotAShuffleRequest() {
        assertEquals(VoicePlayOptions(), VoicePlayRequest("Shuffle the Deck", nameOnly = true).options())
        assertEquals(VoicePlayOptions(), VoicePlayRequest("Shuffle the Deck", structuredKind = NamedMediaKind.Album).options())
        assertEquals(VoicePlayOptions(shuffle = true), VoicePlayRequest("Shuffle the Deck", nameOnly = true, shuffle = true).options())
    }

    @Test fun anAssistantArtistBesideAnUnqualifiedNameFallsBackToTheNameAlone() {
        val named = assertIs<VoicePlayIntent.Named>(
            interpretVoicePlayRequest(VoicePlayRequest("Discovery by Daft Punk", NamedMediaHints(artist = "Daft Punk"))),
        )
        val tried = named.attempts.map { Triple(it.name, it.artist, it.exactOnly) }
        assertEquals(Triple("Discovery by Daft Punk", "Daft Punk", false), tried.first())
        assertTrue(Triple("Discovery by Daft Punk", null, false) in tried)
        assertTrue(Triple("Discovery", "Daft Punk", false) in tried)
        val lucky = assertIs<VoicePlayIntent.Named>(
            interpretVoicePlayRequest(VoicePlayRequest("Get Lucky", NamedMediaHints(artist = "Daft Pank"), nameOnly = true)),
        )
        assertTrue(lucky.attempts.any { it.name == "Get Lucky" && it.artist == null })
    }

    @Test fun aShuffleTitleTheAssistantNamedIsNotShuffled() {
        // Google Assistant sends the album title as both the query and the album field.
        val google = VoicePlayRequest("Shuffle the Deck", NamedMediaHints(NamedMediaKind.Album, album = "Shuffle the Deck"))
        assertEquals(VoicePlayOptions(), google.options())
        assertEquals(VoicePlayOptions(shuffle = true),
            VoicePlayRequest("shuffle Shuffle the Deck", NamedMediaHints(NamedMediaKind.Album, album = "Shuffle the Deck")).options())
    }

    @Test fun aNameTheAssistantExtractedIsKeptWhole() {
        val named = assertIs<VoicePlayIntent.Named>(interpretVoicePlayRequest(VoicePlayRequest("Shuffle the Deck", nameOnly = true)))
        assertTrue(named.attempts.all { it.name == "Shuffle the Deck" }, named.attempts.toString())
        val myWay = assertIs<VoicePlayIntent.Named>(interpretVoicePlayRequest(VoicePlayRequest("My Way", nameOnly = true)))
        assertTrue(myWay.attempts.all { it.name == "My Way" }, myWay.attempts.toString())
    }

    @Test fun musicByAnArtistPlaysThatArtist() {
        // Siri's "Music" by Madonna may be her song "Music": that is tried before her catalog.
        val siri = interpretVoicePlayRequest(VoicePlayRequest("Music", NamedMediaHints(artist = "Madonna"), nameOnly = true))
        assertEquals(
            listOf(Triple(NamedMediaKind.Track, "Music", true), Triple(NamedMediaKind.Artist, "Madonna", true)),
            assertIs<VoicePlayIntent.Named>(siri).attempts.map { it.shape() },
        )
        assertEquals("Madonna", assertIs<VoicePlayIntent.Named>(siri).attempts.first().artist)
        val android = interpretVoicePlayRequest(VoicePlayRequest("play some music", NamedMediaHints(artist = "Madonna")))
        assertEquals(listOf(Triple(NamedMediaKind.Artist, "Madonna", true)), assertIs<VoicePlayIntent.Named>(android).attempts.map { it.shape() })
    }

    @Test fun aKindTheAssistantGuessedWrongStillFindsTheName() {
        // Siri calls "Discovery" a song; the library only has the album.
        val siri = attempts("Discovery", NamedMediaHints(NamedMediaKind.Track, title = "Discovery"))
        assertEquals(listOf(Triple(NamedMediaKind.Track, "Discovery", false), Triple(NamedMediaKind.Any, "Discovery", false)),
            siri.map { it.shape() })
    }

    @Test fun aKindWithNoNameIsNamedByAnotherField() {
        assertEquals(Triple(NamedMediaKind.Genre, "Jazz", false), attempts("", NamedMediaHints(NamedMediaKind.Track, genre = "Jazz")).first().shape())
        assertEquals(Triple(NamedMediaKind.Album, "Discovery", false), attempts("", NamedMediaHints(NamedMediaKind.Track, album = "Discovery")).first().shape())
        assertEquals(Triple(NamedMediaKind.Genre, "Jazz", false), attempts("", NamedMediaHints(NamedMediaKind.Station, genre = "Jazz")).first().shape())
        // An artist alone still plays that artist, and nothing named still resumes.
        assertEquals(Triple(NamedMediaKind.Artist, "Justice", true), attempts("", NamedMediaHints(NamedMediaKind.Track, artist = "Justice")).first().shape())
        assertEquals(VoicePlayIntent.Resume, interpretVoicePlayRequest(VoicePlayRequest("", NamedMediaHints(NamedMediaKind.Track))))
    }

    @Test fun assistantRadioTriesWhatSpokenRadioTries() {
        val spoken = attempts("CamelPhat radio").map { it.kind }
        for (name in listOf("CamelPhat", "CamelPhat radio")) {
            val siri = attempts(name, NamedMediaHints(NamedMediaKind.ArtistRadio, artist = name))
            assertEquals(Triple(NamedMediaKind.ArtistRadio, "CamelPhat", true), siri.first().shape(), name)
            assertEquals(spoken.toSet(), siri.map { it.kind }.toSet(), name)
            assertTrue(siri.any { it.kind == NamedMediaKind.Genre && it.name == "CamelPhat" }, name)
        }
    }

    @Test fun shuffleThatBeganTheTitleFoundIsNotShuffle() {
        val deck = VoicePlayRequest("Shuffle the Deck")
        val named = assertIs<VoicePlayIntent.Named>(interpretVoicePlayRequest(deck))
        assertEquals(VoicePlayOptions(), deck.options(named.attempts.first { it.name == "Shuffle the Deck" }))
        val daftPunk = VoicePlayRequest("shuffle Daft Punk")
        assertEquals(VoicePlayOptions(shuffle = true), daftPunk.options(NamedMediaRequest(NamedMediaKind.Any, "Daft Punk")))
        // The assistant's own shuffle flag always counts.
        assertEquals(VoicePlayOptions(shuffle = true),
            VoicePlayRequest("Shuffle the Deck", shuffle = true).options(NamedMediaRequest(NamedMediaKind.Any, "Shuffle the Deck")))
    }

    @Test fun theAnyKindFallbackKeepsTheArtistAsked() {
        val home = attempts("Home", NamedMediaHints(NamedMediaKind.Track, title = "Home", artist = "Justice"))
        assertEquals(listOf(NamedMediaKind.Track to "Justice", NamedMediaKind.Any to "Justice"), home.map { it.kind to it.artist })
    }

    @Test fun typeWordsInsideASiriNameAreTitles() {
        for (name in listOf("Song 2", "The White Album", "Station to Station", "Pirate Radio", "Album Leaf Playlist")) {
            val named = assertIs<VoicePlayIntent.Named>(interpretVoicePlayRequest(VoicePlayRequest(name, nameOnly = true)), name)
            assertTrue(named.attempts.all { it.kind == NamedMediaKind.Any && it.name == name }, "$name: ${named.attempts}")
        }
        // Spoken, the same words still pick the kind.
        assertEquals(Triple(NamedMediaKind.Track, "2", true), attempts("song 2").first().shape())
    }

    @Test fun aGenericWordSiriExtractedIsSearchedAsATitleBeforeResuming() {
        for (name in listOf("Music", "Songs", "Play", "Something")) {
            val named = assertIs<VoicePlayIntent.Named>(interpretVoicePlayRequest(VoicePlayRequest(name, nameOnly = true)), name)
            assertEquals(listOf(Triple(NamedMediaKind.Any, name, true)), named.attempts.map { it.shape() }, name)
            assertTrue(named.resumeIfMissing, name)
        }
        // Spoken, "music" alone still asks for any music, and Siri's "some music" names nothing.
        assertEquals(VoicePlayIntent.Resume, interpretVoicePlayRequest(VoicePlayRequest("music")))
        assertEquals(VoicePlayIntent.Resume, interpretVoicePlayRequest(VoicePlayRequest("some music", nameOnly = true)))
    }

    @Test fun aNameHeardInOneFieldIsFiledUnderTheKindReported() {
        assertEquals(NamedMediaHints(NamedMediaKind.Album, title = "Discovery", album = "Discovery"),
            NamedMediaHints.heardAs(NamedMediaKind.Album, "Discovery", null, null, null))
        assertEquals(NamedMediaHints(NamedMediaKind.ArtistRadio, title = "Justice", artist = "Justice"),
            NamedMediaHints.heardAs(NamedMediaKind.ArtistRadio, "Justice", null, null, null))
        assertEquals(NamedMediaHints(NamedMediaKind.Playlist, title = "Chill", playlist = "Chill"),
            NamedMediaHints.heardAs(NamedMediaKind.Playlist, "Chill", null, null, null))
        // A field the assistant filled itself is kept, and an unknown kind files the name nowhere else.
        assertEquals(NamedMediaHints(NamedMediaKind.Track, title = "Home", artist = "Justice"),
            NamedMediaHints.heardAs(NamedMediaKind.Track, "Home", "Justice", null, null))
        assertEquals(NamedMediaHints(null, title = "Jazz", genre = "Bebop"), NamedMediaHints.heardAs(null, "Jazz", null, null, "Bebop"))
    }

    @Test fun aGenericWordSiriFiledUnderAKindIsAnExactTitleOrResumes() {
        val songs = interpretVoicePlayRequest(VoicePlayRequest(
            "Songs", NamedMediaHints.heardAs(NamedMediaKind.Track, "Songs", null, null, null), nameOnly = true))
        val named = assertIs<VoicePlayIntent.Named>(songs)
        assertEquals(
            listOf(Triple(NamedMediaKind.Track, "Songs", true), Triple(NamedMediaKind.Any, "Songs", true)),
            named.attempts.map { it.shape() },
        )
        assertTrue(named.resumeIfMissing)
        // With an artist, the request never falls back to unrelated music.
        val byArtist = interpretVoicePlayRequest(VoicePlayRequest(
            "Music", NamedMediaHints.heardAs(NamedMediaKind.Track, "Music", "Madonna", null, null), nameOnly = true))
        assertFalse(assertIs<VoicePlayIntent.Named>(byArtist).resumeIfMissing)
    }

    /** The first interpretation of a request that names something. */
    private fun namedMediaRequest(query: String, hintedKind: NamedMediaKind? = null, hintedName: String? = null): NamedMediaRequest? {
        val hints = when (hintedKind) {
            null -> NamedMediaHints()
            NamedMediaKind.Album -> NamedMediaHints(hintedKind, album = hintedName)
            NamedMediaKind.Playlist -> NamedMediaHints(hintedKind, playlist = hintedName)
            else -> NamedMediaHints(hintedKind, artist = hintedName)
        }
        return (interpretVoicePlayRequest(VoicePlayRequest(query, hints)) as? VoicePlayIntent.Named)?.attempts?.firstOrNull()
    }
}
