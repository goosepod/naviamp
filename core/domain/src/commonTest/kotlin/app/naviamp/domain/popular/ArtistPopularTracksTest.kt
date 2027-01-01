package app.naviamp.domain.popular

import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals

class ArtistPopularTracksTest {
    @Test fun artistPageCanExpandAnExistingCacheAndReuseShortCompleteResponses() = runTest {
        val repository = SessionArtistPopularTracksRepository()
        val artist = Artist(ArtistId("artist"), "Artist")
        val requests = mutableListOf<Int>()
        val client = object : ArtistPopularTracksClient {
            override val source = "test"
            override suspend fun popularTracks(artist: Artist, limit: Int): ArtistPopularTracksResult {
                requests += limit
                val count = if (limit == 50) 35 else limit
                val candidates = (1..count).map { ArtistPopularTrackCandidate(source, "$it", it, "Track $it") }
                return ArtistPopularTracksResult(source, candidates, candidates.associate { candidate ->
                    candidate.sourceTrackId to track(candidate.sourceTrackId, candidate.title, "Album", 180)
                })
            }
        }
        val service = ArtistPopularTracksService(repository, { _, _ -> emptyList() }, client)
        assertEquals(10, service.popularTracks("source", artist, 10).size)
        assertEquals(35, service.popularTracks("source", artist, 50, ensureRequestedLimit = true).size)
        assertEquals(35, service.popularTracks("source", artist, 50, ensureRequestedLimit = true).size)
        assertEquals(5, service.popularTracks("source", artist, 5, ensureRequestedLimit = true).size)
        assertEquals(listOf(10, 50), requests)
    }
    @Test fun heartsAreSavedOfTheServersTracksOnly() = runTest {
        val artist = Artist(ArtistId("artist"), "Artist")
        val candidates = listOf(ArtistPopularTrackCandidate("test", "1", 1, "Song"))
        val song = track("song", "Song", "Album", 180)
        var now = 1_000L
        var fromServer = mapOf("1" to song)
        val saved = mutableListOf<Triple<String, List<Track>, Long>>()
        val repository = object : ArtistPopularTracksRepository by SessionArtistPopularTracksRepository() {
            override fun replaceArtistPopularTracks(
                sourceId: String, artistId: ArtistId, source: String, candidates: List<ArtistPopularTrackCandidate>,
                matchedTracksBySourceTrackId: Map<String, Track>, fetchedAtEpochMillis: Long,
            ) = assertEquals(if (fromServer.isEmpty()) 0 else 1, saved.size, "The hearts are there before the tracks are read again")
        }
        val client = object : ArtistPopularTracksClient {
            override val source = "test"
            override suspend fun popularTracks(artist: Artist, limit: Int): ArtistPopularTracksResult {
                now = 2_000L
                return ArtistPopularTracksResult(source, candidates, fromServer)
            }
        }
        val service = ArtistPopularTracksService(repository, { _, _ -> listOf(song) }, client, { now },
            saveServerHearts = { sourceId, tracks, requestedAt -> saved += Triple(sourceId, tracks, requestedAt) })

        service.popularTracks("source", artist)
        assertEquals(listOf(Triple("source", listOf(song), 1_000L)), saved)

        // These come from the saved library, so their hearts are no news.
        saved.clear()
        fromServer = emptyMap()
        service.popularTracks("source", artist)
        assertEquals(emptyList(), saved)
    }

    /** Saving tracks of the library, and showing their hearts, comes after the hearts of earlier versions are moved. */
    @Test fun tracksFoundInTheLibraryWaitForItsHearts() = runTest {
        val hearts = kotlinx.coroutines.CompletableDeferred<Unit>()
        var reads = 0
        val client = object : ArtistPopularTracksClient {
            override val source = "test"
            override suspend fun popularTracks(artist: Artist, limit: Int) =
                ArtistPopularTracksResult(source, listOf(ArtistPopularTrackCandidate("test", "1", 1, "Song")))
        }
        val service = ArtistPopularTracksService(SessionArtistPopularTracksRepository(),
            { _, _ -> reads++; listOf(track("song", "Song", "Album", 180)) }, client, { 1L }, awaitSavedHearts = { hearts.await() })
        val lookup = launch { service.popularTracks("source", Artist(ArtistId("artist"), "Artist")) }
        testScheduler.runCurrent()
        assertEquals(0, reads)
        hearts.complete(Unit)
        lookup.join()
        assertEquals(1, reads)
    }

    @Test
    fun lookupDistinguishesNoServerTracksFromTracksMissingFromTheLibrary() = runTest {
        val artist = Artist(ArtistId("artist"), "Artist")
        var candidates = emptyList<ArtistPopularTrackCandidate>()
        val client = object : ArtistPopularTracksClient {
            override val source = "test"
            override suspend fun popularTracks(artist: Artist, limit: Int) =
                ArtistPopularTracksResult(source, candidates)
        }
        val library = listOf(track("owned", "Owned Song", "Album", 200))
        val service = ArtistPopularTracksService(SessionArtistPopularTracksRepository(), { _, _ -> library }, client)

        assertEquals(ArtistPopularTracksLookup(), service.lookupPopularTracks("source", artist))

        candidates = listOf(ArtistPopularTrackCandidate("test", "remote", 1, "Not In Library"))
        assertEquals(
            ArtistPopularTracksLookup(emptyList(), sourceReturnedTracks = true),
            service.lookupPopularTracks("source", artist),
        )

        candidates = listOf(ArtistPopularTrackCandidate("test", "remote", 1, "Owned Song"))
        val found = service.lookupPopularTracks("source", artist)
        assertEquals(listOf("owned"), found.matches.map { it.matchedTrack.id.value })
        assertEquals(true, found.sourceReturnedTracks)
    }

    @Test
    fun lookupReportsAnUnavailableSourceApartFromAnEmptyResponse() = runTest {
        val artist = Artist(ArtistId("artist"), "Artist")
        var lookedUp = false
        val client = object : ArtistPopularTracksClient {
            override val source = "test"
            override suspend fun popularTracks(artist: Artist, limit: Int) =
                ArtistPopularTracksResult(source, lookedUp = lookedUp)
        }
        val service = ArtistPopularTracksService(SessionArtistPopularTracksRepository(), { _, _ -> emptyList() }, client)

        assertEquals(
            ArtistPopularTracksLookup(sourceReturnedTracks = false, sourceAvailable = false),
            service.lookupPopularTracks("source", artist),
        )
        lookedUp = true
        assertEquals(ArtistPopularTracksLookup(), service.lookupPopularTracks("source", artist))
    }

    @Test
    fun providerClientKeepsTheProvidersCacheKeyAndReportsAMissingCapability() = runTest {
        val jellyfin = object : ArtistPopularTracksClient {
            override val source = "jellyfin"
            override suspend fun popularTracks(artist: Artist, limit: Int) = ArtistPopularTracksResult(source)
        }
        var current: ArtistPopularTracksClient? = jellyfin
        val client = ProviderArtistPopularTracksClient({ current })
        assertEquals("jellyfin", client.source)
        current = null
        assertEquals(NavidromeAgentMetadataSource, client.source)
        assertEquals(false, client.popularTracks(Artist(ArtistId("artist"), "Artist"), 10).lookedUp)
    }

    @Test
    fun similarArtistFallsBackToProviderSearchWhenLocalIndexHasNoExactMatch() = runTest {
        val gorgonCity = Artist(ArtistId("gorgon-city"), "Gorgon City")
        var fallbackQueries = 0
        val service = SimilarArtistsService(
            libraryArtistsSearch = { _, _ -> listOf(Artist(ArtistId("gorgon-heights"), "Gorgon Heights")) },
            client = object : SimilarArtistsClient {
                override suspend fun similarArtists(artist: Artist, limit: Int) = listOf(
                    SimilarArtistCandidate("lastfm", "gorgon-city", "Gorgon City"),
                )
            },
            fallbackArtistsSearch = { query, _ ->
                fallbackQueries += 1
                listOf(gorgonCity).filter { it.name.equals(query, ignoreCase = true) }
            },
        )

        val match = service.similarArtists(Artist(ArtistId("camelphat"), "CamelPhat")).single()

        assertEquals(gorgonCity, match.matchedArtist)
        assertEquals(1, fallbackQueries)
    }

    @Test
    fun similarArtistUsesExactLocalMatchWithoutProviderFallback() = runTest {
        val gorgonCity = Artist(ArtistId("gorgon-city"), "Gorgon City")
        var fallbackQueries = 0
        val service = SimilarArtistsService(
            libraryArtistsSearch = { _, _ -> listOf(gorgonCity) },
            client = object : SimilarArtistsClient {
                override suspend fun similarArtists(artist: Artist, limit: Int) = listOf(
                    SimilarArtistCandidate("lastfm", "gorgon-city", "GORGON CITY"),
                )
            },
            fallbackArtistsSearch = { _, _ ->
                fallbackQueries += 1
                emptyList()
            },
        )

        val match = service.similarArtists(Artist(ArtistId("camelphat"), "CamelPhat")).single()

        assertEquals(gorgonCity, match.matchedArtist)
        assertEquals(0, fallbackQueries)
    }

    @Test
    fun matchesRemasteredPopularTrackToLibraryTitle() {
        val matches = matchPopularTracks(
            candidates = listOf(
                ArtistPopularTrackCandidate(
                    source = NavidromeAgentMetadataSource,
                    sourceTrackId = "source-1",
                    rank = 1,
                    title = "Symphony Of Destruction",
                    albumTitle = "Countdown To Extinction (Deluxe Edition)",
                    durationSeconds = 243,
                ),
            ),
            libraryTracks = listOf(
                track(
                    id = "local-1",
                    title = "Symphony Of Destruction (Remastered 2012)",
                    albumTitle = "Countdown To Extinction",
                    durationSeconds = 246,
                ),
            ),
        )

        assertEquals("local-1", matches["source-1"]?.id?.value)
    }

    @Test
    fun matchesPopularTrackWithSubtitleToPlainLibraryTitle() {
        val matches = matchPopularTracks(
            candidates = listOf(
                ArtistPopularTrackCandidate(
                    source = NavidromeAgentMetadataSource,
                    sourceTrackId = "source-2",
                    rank = 2,
                    title = "Holy Wars...The Punishment Due",
                    albumTitle = "Rust In Peace (2004 Remix / Expanded Edition)",
                    durationSeconds = 390,
                ),
            ),
            libraryTracks = listOf(
                track(
                    id = "local-2",
                    title = "Holy Wars... The Punishment Due",
                    albumTitle = "Rust in Peace",
                    durationSeconds = 393,
                ),
            ),
        )

        assertEquals("local-2", matches["source-2"]?.id?.value)
    }

    private fun track(
        id: String,
        title: String,
        albumTitle: String,
        durationSeconds: Int,
    ): Track =
        Track(
            id = TrackId(id),
            title = title,
            artistName = "Megadeth",
            albumTitle = albumTitle,
            durationSeconds = durationSeconds,
            coverArtId = null,
            audioInfo = null,
            replayGain = null,
        )
}
