package app.naviamp.domain.popular

import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class SimilarArtistIdentityTest {
    private fun candidate(id: String, name: String) = SimilarArtistCandidate("test", id, name)

    private fun service(candidates: List<SimilarArtistCandidate>, library: List<Artist> = emptyList()) = SimilarArtistsService(
        libraryArtistsSearch = { _, _ -> library },
        client = object : SimilarArtistsClient {
            override suspend fun similarArtists(artist: Artist, limit: Int) = candidates
        },
    )

    @Test
    fun anyProvidersRepeatedOrBlankIdsBecomeUniqueAndUsableIdsStay() = runTest {
        val candidates = listOf(
            candidate("real", "First"), candidate("-1", "Second"), candidate("-1", "Third"),
            candidate("", "Fourth"), candidate("", "Fourth"), candidate("real", "First"),
        )

        val ids = service(candidates).similarArtists(Artist(ArtistId("seed"), "Seed")).map { it.candidate.sourceArtistId }

        assertEquals(ids.size, ids.distinct().size, ids.toString())
        assertEquals("real", ids[0])
        assertEquals(
            ids,
            service(candidates).similarArtists(Artist(ArtistId("seed"), "Seed")).map { it.candidate.sourceArtistId },
        )
    }

    @Test
    fun namesInOtherScriptsAreNotConfusedInTheLibrary() = runTest {
        val matches = service(
            candidates = listOf(candidate("one", "椎名林檎"), candidate("two", "宇多田ヒカル")),
            library = listOf(Artist(ArtistId("hikaru"), "宇多田ヒカル")),
        ).similarArtists(Artist(ArtistId("seed"), "Seed"))

        assertNull(matches[0].matchedArtist)
        assertEquals("hikaru", matches[1].matchedArtist?.id?.value)
    }

    @Test
    fun namesCompareWithoutCaseOrPunctuation() {
        assertEquals(artistNameKey("Simon & Garfunkel"), artistNameKey("simon and garfunkel"))
        assertEquals(artistNameKey("AC/DC"), artistNameKey("ac dc"))
        assertNotEquals(artistNameKey("!!!"), artistNameKey("???"))
        assertNotEquals(artistNameKey("कि"), artistNameKey("का"))
    }

    @Test
    fun aRowIsFoundByItsOwnIdBeforeItsLibraryArtist() {
        val local = Artist(ArtistId("local"), "Artist")
        val outside = SimilarArtistMatch(candidate("outside", "Outside"))
        val first = SimilarArtistMatch(candidate("first", "Artist"), local)
        val second = SimilarArtistMatch(candidate("second", "Artist!"), local)
        val matches = listOf(outside, first, second)

        assertEquals(second, matches.selectedMatch("second", "local"))
        assertEquals(first, matches.selectedMatch("replaced", "local"))
        assertEquals(outside, matches.selectedMatch("outside", null))
        assertNull(matches.selectedMatch("replaced", null))
    }
}
