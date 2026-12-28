package app.naviamp.ui

import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import app.naviamp.domain.popular.SimilarArtistCandidate
import app.naviamp.domain.popular.SimilarArtistMatch
import kotlin.test.Test
import kotlin.test.assertEquals

class SimilarArtistActionSourceTest {
    private fun outside(id: String, name: String) =
        SimilarArtistMatch(SimilarArtistCandidate("test", id, name, externalUrl = "https://example.test/$name"))

    @Test
    fun everyRowOutsideTheLibraryResolvesToItsOwnArtist() {
        val rows = listOf(outside("one", "First"), outside("two", "Second"), outside("three", "Third"))
        val sources = SharedDetailActionSources(artistSimilarArtists = rows)

        rows.forEach { row ->
            assertEquals(null to row.candidate.externalUrl, sources.similarArtist(row.toSharedSimilarArtistUi()))
        }
    }

    @Test
    fun aRowMatchedToTheLibraryIsNotConfusedWithOneOutsideIt() {
        val local = Artist(ArtistId("local"), "Second")
        val rows = listOf(outside("one", "First"), outside("two", "Second").copy(matchedArtist = local))
        val sources = SharedDetailActionSources(artistSimilarArtists = rows)

        assertEquals(local to "https://example.test/Second", sources.similarArtist(rows[1].toSharedSimilarArtistUi()))
        assertEquals(null to "https://example.test/First", sources.similarArtist(rows[0].toSharedSimilarArtistUi()))
    }

    @Test
    fun aRowNoLongerInTheListKeepsItsOwnAddress() {
        val sources = SharedDetailActionSources(artistSimilarArtists = listOf(outside("one", "First")))

        assertEquals(
            null to "https://example.test/gone",
            sources.similarArtist(SharedSimilarArtistUi("gone", "Gone", externalUrl = "https://example.test/gone")),
        )
    }
}
