package app.naviamp.domain.library

import app.naviamp.domain.Album
import app.naviamp.domain.Artist
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.settings.LibraryAlbumSortOrder
import kotlin.time.Instant

/** A list that is saved whole and shown in parts. [stored] is its name in the database. */
enum class LibraryListKind(val stored: String) { Artists("artist"), Albums("album") }

/** What a saved list covers: [catalogKey] comes from [libraryCatalogKey]. A server has one scope at a time per list. */
data class LibraryListScope(val sourceId: String, val kind: LibraryListKind, val catalogKey: String)

/**
 * Each part has its length in front, so library IDs cannot collide with separators. The order in which the folders were
 * selected does not count, also not where a provider ends its [cacheNamespace] with them.
 */
fun libraryCatalogKey(providerId: String, cacheNamespace: String, musicFolderIds: List<String>): String {
    val folders = musicFolderIds.sorted()
    val asSelected = musicFolderIds.joinToString(",")
    val namespace = if (cacheNamespace.endsWith(asSelected)) cacheNamespace.removeSuffix(asSelected) + folders.joinToString(",") else cacheNamespace
    return (listOf(providerId, namespace) + folders).joinToString("") { "${it.length}:$it" }
}

val MediaProvider.libraryCatalogKey: String get() = libraryCatalogKey(id.value, cacheNamespace, selectedMusicFolderIds)

data class LibraryListState(
    val itemCount: Int,
    /** Null until a refresh of this scope has finished; the list may still hold what arrived. */
    val refreshedAtEpochMillis: Long?,
    val scanSignature: String?,
)

/** [items] stand at [offset] in a list of [total]. */
data class LibraryListPage<T>(val total: Int, val offset: Int, val items: List<T>)

/** What the title order compares, in this order; the ID comes last. Stored with the item. */
data class LibrarySortKey(val letter: Char, val title: String, val artist: String)

fun albumSortKey(album: Album): LibrarySortKey = librarySortKey(album.title, album.artistName)

/** By letter group, then lower-case name. */
fun artistSortKey(artist: Artist): LibrarySortKey = librarySortKey(artist.name, artist = "")

private fun librarySortKey(title: String, artist: String) =
    LibrarySortKey(libraryTitleLetter(title), title.trimStart().lowercase(), artist.lowercase())

/** Ascending order gives the newest first and unknown dates last: the negated time, or the largest number. */
fun addedSort(recentlyAddedAtIso8601: String?): Long =
    recentlyAddedAtIso8601.dateAddedTimestamp()?.let { -it.coerceAtLeast(1 - Long.MAX_VALUE) } ?: Long.MAX_VALUE

internal fun String?.dateAddedTimestamp(): Long? =
    this?.let { runCatching { Instant.parse(it).toEpochMilliseconds() }.getOrNull() }

/**
 * The saved album and artist lists. Each server has one folder scope per list; for any other scope a read finds
 * nothing and a save changes nothing. Hearts come from [FavoriteRepository]; those of saved items are not kept here.
 */
interface LibraryListRepository {
    /** What a list of the folders covers that are selected for a saved server; null when it is not saved. */
    suspend fun selectedScope(sourceId: String, kind: LibraryListKind): LibraryListScope?

    /** Null when another scope or none is saved. */
    suspend fun state(scope: LibraryListScope): LibraryListState?

    suspend fun albums(scope: LibraryListScope, order: LibraryAlbumSortOrder, offset: Int, limit: Int): LibraryListPage<Album>

    suspend fun artists(scope: LibraryListScope, offset: Int, limit: Int): LibraryListPage<Artist>

    /** The first [limit] albums with [text] in title, artist or release year, in list order: what is known before the server answers. */
    suspend fun albumsWithText(scope: LibraryListScope, order: LibraryAlbumSortOrder, text: String, limit: Int): List<Album>

    /** The first [limit] artists with [text] in their name, in list order. */
    suspend fun artistsWithText(scope: LibraryListScope, text: String, limit: Int): List<Artist>

    /** First position whose letter is [letter] or later; '#' is 0; -1 when none follows. */
    suspend fun positionOfLetter(scope: LibraryListScope, letter: Char): Int

    /** Null when [id] is not in the list. Artists have one order, whatever [order] says. */
    suspend fun positionOf(scope: LibraryListScope, order: LibraryAlbumSortOrder, id: String): Int?

    /** [ids] that are in the list, in list order. */
    suspend fun inListOrder(scope: LibraryListScope, order: LibraryAlbumSortOrder, ids: Set<String>): List<String>

    /**
     * Returns the state that the refresh starts from, or null when the server is not saved any more or has other folders
     * now. Its lists were emptied when they changed.
     */
    suspend fun beginRefresh(scope: LibraryListScope): LibraryListState?

    /**
     * Returns the IDs that are not in the list. They enter it now if it was never whole. Otherwise they wait, unseen by
     * every read here, until [finishRefresh]; after a refresh that failed, the next one gets them returned again. Items
     * that are in the list get the server's newer data at once, also when the refresh fails later.
     */
    suspend fun saveAlbums(scope: LibraryListScope, albums: List<Album>): Set<String>

    suspend fun saveArtists(scope: LibraryListScope, artists: List<Artist>): Set<String>

    /**
     * Everything arrived: takes the items that waited into the list, deletes those that are not in [seen], records the
     * refresh and returns true.
     *
     * Returns false and changes nothing when another scope or none is saved by now, or when an item of [seen] is neither
     * in the list nor waiting. Then the list was emptied and begun again since this refresh saved its first pages, so it
     * is not whole.
     */
    suspend fun finishRefresh(scope: LibraryListScope, seen: Set<String>, state: LibraryListState): Boolean
}
