package app.naviamp.storage

import app.naviamp.domain.Album
import app.naviamp.domain.AlbumExplicitStatus
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.LibraryListKind
import app.naviamp.domain.library.LibraryListPage
import app.naviamp.domain.library.LibraryListRepository
import app.naviamp.domain.library.LibraryListScope
import app.naviamp.domain.library.LibraryListState
import app.naviamp.domain.library.addedSort
import app.naviamp.domain.library.albumSortKey
import app.naviamp.domain.library.artistSortKey
import app.naviamp.domain.library.libraryCatalogKey
import app.naviamp.domain.settings.LibraryAlbumSortOrder
import kotlinx.serialization.json.Json

/**
 * The album and artist lists, kept in the same rows that album pages and library syncs save; `in_catalog` is [InList] for
 * those that belong to the list, and [Arriving] for those that a refresh of a whole list has brought and that do not show
 * before it has finished. Hearts are read from `favorite_item` and not saved here.
 *
 * What leaves a list is deleted, because search, detail pages and mixes read every saved row. For the same reason
 * [clearListsOfOtherFolders] empties both lists when the server's folders change.
 */
class StorageLibraryListStore(
    private val queries: NaviampStorageQueries,
    private val executor: NaviampStorageExecutor,
    private val nowEpochMillis: () -> Long,
    /** Returns when the lists saved by earlier versions are rows, or could not be converted. */
    private val awaitConversion: suspend () -> Unit,
) : LibraryListRepository {
    override suspend fun selectedScope(sourceId: String, kind: LibraryListKind): LibraryListScope? =
        executor.read { savedScope(sourceId, kind) }

    /** Null when the server is not saved. */
    internal fun savedScope(sourceId: String, kind: LibraryListKind): LibraryListScope? =
        queries.savedCatalogKey(sourceId)?.let { LibraryListScope(sourceId, kind, it) }

    override suspend fun state(scope: LibraryListScope): LibraryListState? = withLists { read { savedState(scope) } }

    override suspend fun albums(
        scope: LibraryListScope,
        order: LibraryAlbumSortOrder,
        offset: Int,
        limit: Int,
    ): LibraryListPage<Album> = page(scope, LibraryListKind.Albums, offset, limit) { from, count ->
        when (order) {
            LibraryAlbumSortOrder.Title ->
                queries.selectAlbumPageByTitle(scope.sourceId, count, from, scope.catalogKey, ::albumOnPage)
            LibraryAlbumSortOrder.RecentlyAdded ->
                queries.selectAlbumPageByDateAdded(scope.sourceId, count, from, scope.catalogKey, ::albumOnPage)
        }.executeAsList()
    }

    override suspend fun artists(scope: LibraryListScope, offset: Int, limit: Int): LibraryListPage<Artist> =
        page(scope, LibraryListKind.Artists, offset, limit) { from, count ->
            queries.selectArtistPage(scope.sourceId, count, from, scope.catalogKey) { total, id, name, favoritedAt ->
                RowOnPage(total, id?.let { Artist(ArtistId(it), name.orEmpty(), favoritedAt) })
            }.executeAsList()
        }

    override suspend fun albumsWithText(
        scope: LibraryListScope,
        order: LibraryAlbumSortOrder,
        text: String,
        limit: Int,
    ): List<Album> = withText(scope, LibraryListKind.Albums, text, limit) { wanted, count ->
        val ids = when (order) {
            LibraryAlbumSortOrder.Title -> queries.selectAlbumIdsWithTextByTitle(scope.sourceId, wanted, count)
            LibraryAlbumSortOrder.RecentlyAdded -> queries.selectAlbumIdsWithTextByDateAdded(scope.sourceId, wanted, count)
        }.executeAsList()
        ids.chunked(RowsPerQuery).flatMap { chunk ->
            val hearts = hearts(scope.sourceId, FavoriteKind.Album, chunk)
            val rows = queries.selectLibraryAlbumsById(scope.sourceId, chunk).executeAsList().associateBy { it.remote_album_id }
            chunk.map { rows.getValue(it).toAlbum(hearts[it]) }
        }
    }

    override suspend fun artistsWithText(scope: LibraryListScope, text: String, limit: Int): List<Artist> =
        withText(scope, LibraryListKind.Artists, text, limit) { wanted, count ->
            val ids = queries.selectArtistIdsWithText(scope.sourceId, wanted, count).executeAsList()
            ids.chunked(RowsPerQuery).flatMap { chunk ->
                val hearts = hearts(scope.sourceId, FavoriteKind.Artist, chunk)
                val names = queries.selectLibraryArtistsById(scope.sourceId, chunk).executeAsList().associate { it.remote_artist_id to it.name }
                chunk.map { Artist(ArtistId(it), names[it].orEmpty(), hearts[it]) }
            }
        }

    override suspend fun positionOfLetter(scope: LibraryListScope, letter: Char): Int = withLists {
        read {
            val wanted = letter.uppercaseChar().toString()
            val found = when (scope.kind) {
                LibraryListKind.Albums ->
                    queries.selectAlbumLetterPosition(wanted, scope.sourceId, scope.catalogKey, ::Pair)
                LibraryListKind.Artists ->
                    queries.selectArtistLetterPosition(wanted, scope.sourceId, scope.catalogKey, ::Pair)
            }.executeAsOneOrNull()
            found?.let { (total, position) -> position.toInt().takeIf { it < total } } ?: -1
        }
    }

    override suspend fun positionOf(scope: LibraryListScope, order: LibraryAlbumSortOrder, id: String): Int? = withLists {
        read {
            when {
                scope.kind == LibraryListKind.Artists -> queries.selectArtistPosition(id, scope.sourceId, scope.catalogKey)
                order == LibraryAlbumSortOrder.Title -> queries.selectAlbumPositionByTitle(id, scope.sourceId, scope.catalogKey)
                else -> queries.selectAlbumPositionByDateAdded(id, scope.sourceId, scope.catalogKey)
            }.executeAsOneOrNull()?.toInt()
        }
    }

    override suspend fun inListOrder(scope: LibraryListScope, order: LibraryAlbumSortOrder, ids: Set<String>): List<String> =
        withLists {
            read {
                // One transaction, so a refresh of other folders cannot change the list between the statements. On
                // Android it waits for a running write, as every transaction does there.
                queries.transactionWithResult {
                    if (savedState(scope) == null) return@transactionWithResult emptyList()
                    // Sorted here, because more IDs than one statement holds come in several answers.
                    ids.chunked(RowsPerQuery).flatMap { chunk ->
                        when (scope.kind) {
                            LibraryListKind.Albums -> queries.selectLibraryAlbumsById(scope.sourceId, chunk).executeAsList()
                                .filter { it.in_catalog == InList }.map { it.placeInList(order) }
                            LibraryListKind.Artists -> queries.selectLibraryArtistsById(scope.sourceId, chunk).executeAsList()
                                .filter { it.in_catalog == InList }.map { it.placeInList() }
                        }
                    }.sorted().map { it.id }
                }
            }
        }

    override suspend fun beginRefresh(scope: LibraryListScope): LibraryListState? = withLists {
        write {
            retryingInterrupted {
                queries.transactionWithResult {
                    queries.takeWriteLock()
                    // The server was deleted, or its folders changed, since this refresh asked for its first page.
                    if (savedScope(scope.sourceId, scope.kind) != scope) return@transactionWithResult null
                    if (savedState(scope) == null) saveEmptyState(scope)
                    savedState(scope)
                }
            }
        }
    }

    /**
     * Empties the list to fill it with what earlier versions saved. The rows stay: their artists are saved nowhere else.
     * Call in a transaction that has the write lock.
     */
    internal fun beginConversion(scope: LibraryListScope) {
        when (scope.kind) {
            LibraryListKind.Albums -> queries.takeAllAlbumsOutOfList(scope.sourceId)
            LibraryListKind.Artists -> queries.takeAllArtistsOutOfList(scope.sourceId)
        }
        saveEmptyState(scope)
    }

    private fun saveEmptyState(scope: LibraryListScope) {
        queries.replaceLibraryCatalogState(
            Library_catalog_state(scope.sourceId, scope.kind.stored, scope.catalogKey, null, null, 0),
        )
    }

    override suspend fun saveAlbums(scope: LibraryListScope, albums: List<Album>): Set<String> =
        save(scope, LibraryListKind.Albums, albums, { it.id.value }) { chunk, placeOfNew ->
            val storedById = queries.selectLibraryAlbumsById(scope.sourceId, chunk.keys).executeAsList().associateBy { it.remote_album_id }
            chunk.mapNotNull { (id, album) ->
                val stored = storedById[id]
                val isNew = stored?.in_catalog != InList
                val row = album.toLibraryRow(scope.sourceId, if (isNew) placeOfNew else InList, nowEpochMillis())
                if (stored == null) {
                    queries.insertLibraryAlbum(row)
                } else if (stored != row.copy(
                        remote_artist_id = stored.remote_artist_id,
                        updated_at_epoch_millis = stored.updated_at_epoch_millis,
                    )
                ) {
                    queries.updateInList(row)
                }
                id.takeIf { isNew }
            }
        }

    override suspend fun saveArtists(scope: LibraryListScope, artists: List<Artist>): Set<String> =
        save(scope, LibraryListKind.Artists, artists, { it.id.value }) { chunk, placeOfNew ->
            val storedById = queries.selectLibraryArtistsById(scope.sourceId, chunk.keys).executeAsList().associateBy { it.remote_artist_id }
            chunk.mapNotNull { (id, artist) ->
                val stored = storedById[id]
                val isNew = stored?.in_catalog != InList
                val row = artist.toLibraryRow(scope.sourceId, if (isNew) placeOfNew else InList, nowEpochMillis())
                if (stored == null) {
                    queries.insertLibraryArtist(row)
                } else if (stored != row.copy(updated_at_epoch_millis = stored.updated_at_epoch_millis)) {
                    queries.updateInList(row)
                }
                id.takeIf { isNew }
            }
        }

    /** Puts artists that are saved already into the list, as they are. */
    internal suspend fun takeSavedArtistsIntoList(scope: LibraryListScope, ids: List<String>) {
        change(scope, otherwise = Unit) {
            queries.selectLibraryArtistsById(scope.sourceId, ids).executeAsList().filter { it.in_catalog != InList }.forEach { stored ->
                val row = Artist(ArtistId(stored.remote_artist_id), stored.name)
                    .toLibraryRow(scope.sourceId, InList, stored.updated_at_epoch_millis)
                queries.updateInList(row)
            }
        }
    }

    override suspend fun finishRefresh(scope: LibraryListScope, seen: Set<String>, state: LibraryListState): Boolean =
        change(scope, otherwise = false) {
            val saved = when (scope.kind) {
                LibraryListKind.Albums -> queries.selectAlbumsInListOrArriving(scope.sourceId, ::Pair)
                LibraryListKind.Artists -> queries.selectArtistsInListOrArriving(scope.sourceId, ::Pair)
            }.executeAsList()
            // Each ID is there once, so fewer means that the list was emptied after this refresh had filled it.
            if (saved.count { (id) -> id in seen } < seen.size) return@change false
            // The server has no others, so also those go that only a library sync or a detail page saved.
            when (scope.kind) {
                LibraryListKind.Albums -> queries.selectLibraryAlbumIds(scope.sourceId)
                LibraryListKind.Artists -> queries.selectLibraryArtistIds(scope.sourceId)
            }.executeAsList().filterNot { it in seen }.chunked(RowsPerQuery).forEach { gone ->
                when (scope.kind) {
                    LibraryListKind.Albums -> queries.deleteLibraryAlbums(scope.sourceId, gone)
                    LibraryListKind.Artists -> queries.deleteLibraryArtists(scope.sourceId, gone)
                }
            }
            if (saved.any { (_, place) -> place == Arriving }) {
                when (scope.kind) {
                    LibraryListKind.Albums -> queries.takeArrivingAlbumsIntoList(scope.sourceId)
                    LibraryListKind.Artists -> queries.takeArrivingArtistsIntoList(scope.sourceId)
                }
            }
            finish(scope, state.refreshedAtEpochMillis, state.scanSignature)
            true
        }

    /** Records that the list is whole, if [scope] is the saved one. Call in a transaction that has the write lock. */
    internal fun finish(scope: LibraryListScope, refreshedAtEpochMillis: Long?, scanSignature: String?) {
        if (savedState(scope) == null) return
        // The total that pages show must be that of the rows, whatever the caller counted.
        queries.countLibraryCatalogAgain(scope.sourceId, scope.kind.stored)
        queries.finishLibraryCatalogRefresh(refreshedAtEpochMillis, scanSignature, scope.sourceId, scope.kind.stored)
    }

    /**
     * Every read and the start of every refresh go through here and wait for the conversion of older lists. Saving and
     * finishing do not, because the conversion uses them; they do nothing unless the refresh of their scope has begun.
     */
    private suspend fun <T> withLists(work: suspend NaviampStorageExecutor.() -> T): T {
        awaitConversion()
        return executor.work()
    }

    /** [select] gets the text as rows store it. One transaction, so that its statements see the same list. */
    private suspend fun <T> withText(
        scope: LibraryListScope,
        kind: LibraryListKind,
        text: String,
        limit: Int,
        select: (text: String, limit: Long) -> List<T>,
    ): List<T> {
        require(scope.kind == kind)
        return withLists {
            read {
                queries.transactionWithResult {
                    if (savedState(scope) == null) emptyList() else select(text.searchText(), limit.coerceAtLeast(0).toLong())
                }
            }
        }
    }

    private fun hearts(sourceId: String, kind: FavoriteKind, ids: List<String>): Map<String, String> =
        queries.selectFavoriteItems(sourceId, kind.stored, ids).executeAsList().associate { it.remote_id to it.favorited_at_iso8601 }

    private suspend fun <T : Any> page(
        scope: LibraryListScope,
        kind: LibraryListKind,
        offset: Int,
        limit: Int,
        select: (offset: Long, limit: Long) -> List<RowOnPage<T>>,
    ): LibraryListPage<T> {
        require(scope.kind == kind)
        // SQLite takes a negative limit for no limit.
        val from = offset.coerceAtLeast(0)
        val rows = withLists { read { select(from.toLong(), limit.coerceAtLeast(0).toLong()) } }
        return LibraryListPage(rows.firstOrNull()?.total?.toInt() ?: 0, from, rows.mapNotNull { it.item })
    }

    /**
     * [saveChunk] writes what differs and returns the IDs that are not in the list yet. It gets the `in_catalog` for
     * those: a list that was never whole fills visibly, any other gets them all at once from [finishRefresh].
     */
    private suspend fun <T> save(
        scope: LibraryListScope,
        kind: LibraryListKind,
        items: List<T>,
        id: (T) -> String,
        saveChunk: (Map<String, T>, placeOfNew: Long) -> List<String>,
    ): Set<String> {
        require(scope.kind == kind)
        return change(scope, otherwise = emptySet()) { state ->
            val placeOfNew = if (state.refreshedAtEpochMillis == null) InList else Arriving
            val added = items.associateBy(id).entries.chunked(RowsPerQuery)
                .flatMapTo(mutableSetOf()) { chunk -> saveChunk(chunk.associate { it.toPair() }, placeOfNew) }
            if (added.isNotEmpty() && placeOfNew == InList) queries.addToLibraryCatalogCount(added.size.toLong(), scope.sourceId, scope.kind.stored)
            added
        }
    }

    /** Runs [work] in one transaction, or returns [otherwise] when the list of another scope is saved by now, or none. */
    private suspend fun <T : Any> change(scope: LibraryListScope, otherwise: T, work: (LibraryListState) -> T): T = executor.write {
        retryingInterrupted {
            queries.transactionWithResult {
                queries.takeWriteLock()
                savedState(scope)?.let(work) ?: otherwise
            }
        }
    }

    private fun savedState(scope: LibraryListScope): LibraryListState? =
        queries.selectLibraryCatalogState(scope.sourceId, scope.kind.stored).executeAsOneOrNull()
            ?.takeIf { it.catalog_key == scope.catalogKey }
            ?.let { LibraryListState(it.item_count.toInt(), it.refreshed_at_epoch_millis, it.scan_signature) }
}

/** The folders that are saved for the server, as [LibraryListScope.catalogKey] names them. Null when it is not saved. */
internal fun NaviampStorageQueries.savedCatalogKey(sourceId: String): String? =
    selectLibraryScopeOfSource(sourceId).executeAsOneOrNull()?.let {
        libraryCatalogKey(it.provider_id, it.cache_namespace, savedMusicFolderIds(it.selected_music_folder_ids_json, Json))
    }

/**
 * Everything that saves a server's folders calls this afterwards, in the same transaction, with the [savedCatalogKey] from
 * before. When they changed, both lists are emptied, whichever page is open. A refresh of the old folders that is still
 * running writes nothing more, because its scope is not the saved one.
 */
internal fun NaviampStorageQueries.clearListsOfOtherFolders(sourceId: String, before: String?, nowEpochMillis: Long) {
    if (before == null || before == savedCatalogKey(sourceId)) return
    // The rows can hold hearts that are saved nowhere else.
    convertHearts(sourceId, nowEpochMillis)
    clearLibraryAlbumsForSource(sourceId)
    clearLibraryArtistsForSource(sourceId)
    clearLibraryCatalogStatesForSource(sourceId)
}

/** Values of `in_catalog`. An album page or a library sync alone saves rows that are [NotInList]. */
internal const val NotInList = 0L
internal const val InList = 1L
internal const val Arriving = 2L

/** The album as a row, with everything that is known of it. */
internal fun Album.toLibraryRow(sourceId: String, inCatalog: Long, nowEpochMillis: Long): Library_album {
    val sortKey = albumSortKey(this)
    return Library_album(
        source_id = sourceId,
        remote_album_id = id.value,
        remote_artist_id = null,
        title = title,
        artist_name = artistName,
        search_title = title.searchText(),
        search_artist_name = artistName.searchText(),
        cover_art_id = coverArtId,
        release_year = releaseYear?.toLong(),
        updated_at_epoch_millis = nowEpochMillis,
        original_release_year = originalReleaseYear?.toLong(),
        in_catalog = inCatalog,
        sort_letter = sortKey.letter.toString(),
        sort_title = sortKey.title,
        sort_artist = sortKey.artist,
        added_at_iso8601 = recentlyAddedAtIso8601,
        added_sort = addedSort(recentlyAddedAtIso8601),
        release_types_json = releaseTypes.takeIf { it.isNotEmpty() }?.let { ListJson.encodeToString(it) },
        explicit_status = explicitStatus.takeUnless { it == AlbumExplicitStatus.Unknown }?.name,
        artist_credits_json = artistCredits.takeIf { it.isNotEmpty() }?.let { ListJson.encodeToString(it) },
        play_count = playCount?.toLong(),
        last_played_at_iso8601 = lastPlayedAtIso8601,
    )
}

internal fun Artist.toLibraryRow(sourceId: String, inCatalog: Long, nowEpochMillis: Long): Library_artist {
    val sortKey = artistSortKey(this)
    return Library_artist(
        source_id = sourceId,
        remote_artist_id = id.value,
        name = name,
        search_name = name.searchText(),
        updated_at_epoch_millis = nowEpochMillis,
        in_catalog = inCatalog,
        sort_letter = sortKey.letter.toString(),
        sort_name = sortKey.title,
    )
}

private fun NaviampStorageQueries.updateInList(row: Library_artist) = updateLibraryArtistInList(
    name = row.name,
    search_name = row.search_name,
    updated_at_epoch_millis = row.updated_at_epoch_millis,
    in_catalog = row.in_catalog,
    sort_letter = row.sort_letter,
    sort_name = row.sort_name,
    source_id = row.source_id,
    remote_artist_id = row.remote_artist_id,
)

private fun NaviampStorageQueries.updateInList(row: Library_album) = updateLibraryAlbumInList(
    title = row.title,
    artist_name = row.artist_name,
    search_title = row.search_title,
    search_artist_name = row.search_artist_name,
    cover_art_id = row.cover_art_id,
    release_year = row.release_year,
    updated_at_epoch_millis = row.updated_at_epoch_millis,
    original_release_year = row.original_release_year,
    in_catalog = row.in_catalog,
    sort_letter = row.sort_letter,
    sort_title = row.sort_title,
    sort_artist = row.sort_artist,
    added_at_iso8601 = row.added_at_iso8601,
    added_sort = row.added_sort,
    release_types_json = row.release_types_json,
    explicit_status = row.explicit_status,
    artist_credits_json = row.artist_credits_json,
    play_count = row.play_count,
    last_played_at_iso8601 = row.last_played_at_iso8601,
    source_id = row.source_id,
    remote_album_id = row.remote_album_id,
)

/** One row of a page query: the total of the list, and an item unless the page is empty. */
private class RowOnPage<T>(val total: Long, val item: T?)

private fun albumOnPage(
    total: Long,
    id: String?,
    title: String?,
    artistName: String?,
    coverArtId: String?,
    addedAt: String?,
    releaseYear: Long?,
    originalReleaseYear: Long?,
    releaseTypes: String?,
    explicitStatus: String?,
    artistCredits: String?,
    playCount: Long?,
    lastPlayedAt: String?,
    favoritedAt: String?,
): RowOnPage<Album> = RowOnPage(
    total,
    id?.let {
        savedAlbum(
            it, title.orEmpty(), artistName.orEmpty(), coverArtId, addedAt, releaseYear, originalReleaseYear, releaseTypes,
            explicitStatus, artistCredits, playCount, lastPlayedAt, favoritedAt,
        )
    },
)

private fun Library_album.toAlbum(favoritedAt: String?): Album = savedAlbum(
    remote_album_id, title, artist_name, cover_art_id, added_at_iso8601, release_year, original_release_year, release_types_json,
    explicit_status, artist_credits_json, play_count, last_played_at_iso8601, favoritedAt,
)

private fun savedAlbum(
    id: String,
    title: String,
    artistName: String,
    coverArtId: String?,
    addedAt: String?,
    releaseYear: Long?,
    originalReleaseYear: Long?,
    releaseTypes: String?,
    explicitStatus: String?,
    artistCredits: String?,
    playCount: Long?,
    lastPlayedAt: String?,
    favoritedAt: String?,
): Album = Album(
    id = AlbumId(id),
    title = title,
    artistName = artistName,
    coverArtId = coverArtId,
    recentlyAddedAtIso8601 = addedAt,
    releaseYear = releaseYear?.toInt(),
    originalReleaseYear = originalReleaseYear?.toInt(),
    favoritedAtIso8601 = favoritedAt,
    releaseTypes = releaseTypes?.let { ListJson.decodeFromString(it) } ?: emptyList(),
    explicitStatus = AlbumExplicitStatus.entries.firstOrNull { it.name == explicitStatus } ?: AlbumExplicitStatus.Unknown,
    artistCredits = artistCredits?.let { ListJson.decodeFromString(it) } ?: emptyList(),
    playCount = playCount?.toInt(),
    lastPlayedAtIso8601 = lastPlayedAt,
)

/** Where an item stands in its list, compared as the list queries sort. */
private class PlaceInList(val number: Long, val texts: List<String>) : Comparable<PlaceInList> {
    val id get() = texts.last()

    override fun compareTo(other: PlaceInList): Int {
        if (number != other.number) return number.compareTo(other.number)
        return texts.indices.firstNotNullOfOrNull { index -> compareAsStored(texts[index], other.texts[index]).takeIf { it != 0 } } ?: 0
    }
}

private fun Library_album.placeInList(order: LibraryAlbumSortOrder) = when (order) {
    LibraryAlbumSortOrder.Title -> PlaceInList(0, listOf(sort_letter, sort_title, sort_artist, remote_album_id))
    LibraryAlbumSortOrder.RecentlyAdded -> PlaceInList(added_sort, listOf(sort_title, sort_artist, remote_album_id))
}

private fun Library_artist.placeInList() = PlaceInList(0, listOf(sort_letter, sort_name, remote_artist_id))

/** SQLite compares UTF-8 bytes. Kotlin's own order differs only for characters it stores as a surrogate pair: they come last. */
private fun compareAsStored(a: String, b: String): Int {
    val index = a.indices.firstOrNull { it >= b.length || a[it] != b[it] } ?: return a.length - b.length
    if (index >= b.length) return 1
    if (a[index].isSurrogate() != b[index].isSurrogate()) return if (a[index].isSurrogate()) 1 else -1
    return a[index].compareTo(b[index])
}

private val ListJson = Json { ignoreUnknownKeys = true }

/** Rows compared or deleted with one statement; SQLite allows 999 parameters. */
internal const val RowsPerQuery = 200
