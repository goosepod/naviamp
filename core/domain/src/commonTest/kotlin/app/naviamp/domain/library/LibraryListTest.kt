package app.naviamp.domain.library

import app.naviamp.domain.Album
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import app.naviamp.domain.settings.LibraryAlbumSortOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LibraryListTest {
    @Test
    fun theSortKeysKeepTheOrderThatWholeListsHad() {
        val titles = listOf(
            "!!!", "(What's the Story)", "25", "1989", "  Leading spaces", "\tTab", "Leading spaces", "The Wall", "Wall", "the wall",
            "Élan", "Elan", "Les Années 80", "Ágætis byrjun", "Кино", "кино", "Группа крови", "東京", "아리랑", "🎵 Songs", "", " ", "zebra", "Zebra",
        )
        val artists = listOf("Björk", "bjork", "Кино", "東京事変", "The Who", "", "ABBA")
        val dates = listOf(
            null, "", "not-a-date", "2026-09-15T12:00:00Z", "2026-09-15T12:00:00Z", "2026-09-15T14:00:00+02:00", "2026-09-15T12:00:00.001Z",
            "1969-12-31T23:59:59Z", "1970-01-01T00:00:00Z", "-999999999-01-01T00:00:00Z", "+999999999-01-01T00:00:00Z",
        )
        val albums = titles.flatMapIndexed { row, title ->
            artists.flatMapIndexed { column, artist ->
                listOf("b", "a", "Ä").mapIndexed { copy, suffix ->
                    Album(AlbumId("$column-$suffix"), title, artist, null, dates[(row * 5 + column * 3 + copy) % dates.size])
                }
            }
        }.shuffled(kotlin.random.Random(951))
        val byName = compareBy<Album, String>(AsStored) { albumSortKey(it).title }
            .thenBy(AsStored) { albumSortKey(it).artist }
            .thenBy(AsStored) { it.id.value }

        assertEquals(
            inFormerOrder(albums, LibraryAlbumSortOrder.Title),
            albums.sortedWith(compareBy<Album, String>(AsStored) { albumSortKey(it).letter.toString() }.then(byName)),
        )
        assertEquals(
            inFormerOrder(albums, LibraryAlbumSortOrder.RecentlyAdded),
            albums.sortedWith(compareBy<Album> { addedSort(it.recentlyAddedAtIso8601) }.then(byName)),
        )
    }

    @Test
    fun anUnknownDateComesAfterEveryKnownOne() {
        assertEquals(-1_000L, addedSort("1970-01-01T00:00:01Z"))
        listOf(null, "", "yesterday").forEach { assertEquals(Long.MAX_VALUE, addedSort(it), "$it") }
        assertTrue(addedSort("-999999999-01-01T00:00:00Z") < Long.MAX_VALUE)
    }

    @Test
    fun artistsAreSortedByLetterThenLowerCaseName() {
        assertEquals(LibrarySortKey('T', "the who", ""), artistSortKey(Artist(ArtistId("1"), " The Who")))
        assertEquals(LibrarySortKey('#', "ólafur arnalds", ""), artistSortKey(Artist(ArtistId("2"), "Ólafur Arnalds")))
    }

    @Test
    fun theCatalogKeyCannotConfuseItsPartsOrTheOrderOfTheFolders() {
        assertEquals("9:navidrome4:home1:12:10", libraryCatalogKey("navidrome", "home", listOf("10", "1")))
        assertEquals(libraryCatalogKey("p", "n", listOf("b", "a")), libraryCatalogKey("p", "n", listOf("a", "b")))
        assertTrue(libraryCatalogKey("p", "n", listOf("ab")) != libraryCatalogKey("p", "n", listOf("a", "b")))
    }

    /** The namespace of a provider ends with the folders as they were selected. */
    @Test
    fun theOrderOfTheFoldersInTheNamespaceDoesNotCount() {
        fun key(vararg folders: String) = libraryCatalogKey("p", "p:server:me:folders=" + folders.joinToString(","), folders.toList())

        assertEquals(key("1", "2", "10"), key("10", "2", "1"))
        assertEquals(4, setOf(key(), key("1"), key("2", "1"), key("2", "12")).size)
        // Only the folders at its end are put in order.
        assertTrue(libraryCatalogKey("p", "2,1:folders=2,1", listOf("2", "1")) != libraryCatalogKey("p", "1,2:folders=1,2", listOf("1", "2")))
    }
}

private fun inFormerOrder(albums: List<Album>, order: LibraryAlbumSortOrder): List<Album> {
    val byTitle = compareBy<Album>({ it.title.trimStart().lowercase() }, { it.artistName.lowercase() }, { it.id.value })
    return albums.sortedWith(
        when (order) {
            LibraryAlbumSortOrder.Title -> compareBy<Album> { libraryTitleLetter(it.title) }.then(byTitle)
            LibraryAlbumSortOrder.RecentlyAdded -> compareBy<Album> { it.recentlyAddedAtIso8601.dateAddedTimestamp() == null }
                .thenByDescending { it.recentlyAddedAtIso8601.dateAddedTimestamp() ?: Long.MIN_VALUE }
                .then(byTitle)
        },
    )
}

/** How SQLite compares text: by its UTF-8 bytes. */
private object AsStored : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        val left = a.encodeToByteArray()
        val right = b.encodeToByteArray()
        val different = left.indices.firstOrNull { it >= right.size || left[it] != right[it] } ?: return left.size - right.size
        return if (different >= right.size) 1 else left[different].toUByte().compareTo(right[different].toUByte())
    }
}
