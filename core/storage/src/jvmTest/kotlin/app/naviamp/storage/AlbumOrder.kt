package app.naviamp.storage

import app.naviamp.domain.Album
import app.naviamp.domain.library.libraryTitleLetter
import app.naviamp.domain.settings.LibraryAlbumSortOrder
import kotlin.time.Instant

/** The order that whole lists were sorted in before their rows had sort columns. */
internal fun inOrder(albums: List<Album>, order: LibraryAlbumSortOrder = LibraryAlbumSortOrder.Title): List<Album> {
    val byTitle = compareBy<Album>({ it.title.trimStart().lowercase() }, { it.artistName.lowercase() }, { it.id.value })
    return albums.sortedWith(
        when (order) {
            LibraryAlbumSortOrder.Title -> compareBy<Album> { libraryTitleLetter(it.title) }.then(byTitle)
            LibraryAlbumSortOrder.RecentlyAdded -> compareByDescending<Album> { album ->
                album.recentlyAddedAtIso8601?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: Instant.DISTANT_PAST
            }.then(byTitle)
        },
    )
}
