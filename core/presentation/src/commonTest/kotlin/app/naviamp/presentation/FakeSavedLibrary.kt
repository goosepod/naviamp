package app.naviamp.presentation

import app.naviamp.domain.Album
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import app.naviamp.domain.library.FavoriteChanges
import app.naviamp.domain.library.FavoriteCheckTimes
import app.naviamp.domain.library.FavoriteKey
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.FavoriteRepository
import app.naviamp.domain.library.FavoritesAnswer
import app.naviamp.domain.library.LibraryListKind
import app.naviamp.domain.library.LibraryListPage
import app.naviamp.domain.library.LibraryListRefresher
import app.naviamp.domain.library.LibraryListRepository
import app.naviamp.domain.library.LibraryListScope
import app.naviamp.domain.library.LibraryListState
import app.naviamp.domain.library.LibrarySortKey
import app.naviamp.domain.library.SavedPageHearts
import app.naviamp.domain.library.ServerHeart
import app.naviamp.domain.library.addedSort
import app.naviamp.domain.library.albumSortKey
import app.naviamp.domain.library.artistSortKey
import app.naviamp.domain.library.serverHeart
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.settings.LibraryAlbumSortOrder
import app.naviamp.domain.source.ProviderCredentialFailure

internal fun NaviampCoreStateStore.useSource(id: String?) =
    updateShell { it.copy(connectionSettings = it.connectionSettings.copy(currentSourceId = id)) }

internal fun testAlbum(title: String, addedAt: String? = null) =
    Album(AlbumId(title.lowercase()), title, "Artist", null, addedAt)

internal class TestProviderFailure(message: String) : IllegalStateException(message), ProviderCredentialFailure {
    override val credentialRejected = false
}

/** What a failing storage says; it must not get into the log. */
internal const val StorageProblem = "disk I/O error in /home/someone/naviamp.db"

/** The saved lists and hearts of the storage, in memory. */
internal class FakeSavedLibrary : LibraryListRepository, FavoriteRepository {
    private class Row<T>(val item: T, val key: LibrarySortKey, val added: Long, val year: String)
    private class SavedList(var scope: LibraryListScope, var state: LibraryListState) {
        val rows = mutableMapOf<String, Row<*>>()

        /** New in a list that was whole, until its refresh has finished. */
        val arriving = mutableMapOf<String, Row<*>>()
    }

    private val saved = mutableMapOf<Pair<String, LibraryListKind>, SavedList>()
    private val hearts = mutableMapOf<Triple<String, FavoriteKind, String>, String>()

    var now = 1_000L
    val refresher = LibraryListRefresher(this, this) { now }

    /** Offset and limit of every page that was read. */
    val reads = mutableListOf<Pair<Int, Int>>()

    /** Runs before a page is read, and [afterRead] when it is read but not returned yet. */
    var beforeRead: suspend () -> Unit = {}
    var afterRead: suspend () -> Unit = {}

    /** Every read fails, as with a damaged database. */
    var isBroken = false
    var failedReads = 0

    /** The folder scope in which a check saw a heart; no check saw one that is missing here. */
    val heartScopes = mutableMapOf<Triple<String, FavoriteKind, String>, String>()
    val artistNames = mutableMapOf<String, String>()
    var beforeSetFavorite: suspend () -> Unit = {}
    var beforeFavoriteArtists: suspend () -> Unit = {}
    /** When they are read, but not returned yet. */
    var afterFavorites: suspend (FavoriteKind) -> Unit = {}
    /** Of which kind and when the server was asked for hearts that were saved. */
    val answers = mutableListOf<Pair<FavoriteKind, Long>>()
    /** As with the real storage, a caller that is cancelled here does not stop the write. */
    var beforeSaveCheck: suspend () -> Unit = {}
    val checks = mutableMapOf<Pair<String, String>, FavoriteCheckTimes>()
    var beforeName: suspend () -> Unit = {}
    /** What [savedName] finds. */
    val names = mutableMapOf<FavoriteKey, String>()

    /** Hearts cannot be saved. */
    var refusesHearts = false

    /** IDs of hearts that wait to be sent to the server. */
    var unsentHearts = emptySet<String>()

    /** What the server is saved with when that is not what the provider has; null when it was deleted. */
    var otherSelection: ((LibraryListKind) -> LibraryListScope?)? = null

    /** As Clear library data does, which keeps the servers and the hearts. */
    fun clear() = saved.values.forEach {
        it.rows.clear()
        it.arriving.clear()
        it.state = LibraryListState(0, null, null)
    }

    private fun checkReadable() {
        if (!isBroken) return
        failedReads++
        error(StorageProblem)
    }

    /** As after a refresh that finished just now. */
    suspend fun saveAlbums(sourceId: String, provider: MediaProvider, albums: List<Album>) =
        save(refresher.scope(sourceId, LibraryListKind.Albums, provider), albums.map { it.id.value }) { saveAlbums(it, albums) }

    suspend fun saveArtists(sourceId: String, provider: MediaProvider, artists: List<Artist>) =
        save(refresher.scope(sourceId, LibraryListKind.Artists, provider), artists.map { it.id.value }) { saveArtists(it, artists) }

    private suspend fun save(scope: LibraryListScope, ids: List<String>, saveRows: suspend (LibraryListScope) -> Unit) {
        beginRefresh(scope)
        saveRows(scope)
        finishRefresh(scope, ids.toSet(), LibraryListState(ids.size, now, null))
    }

    fun ids(sourceId: String, kind: LibraryListKind): List<String> =
        saved[sourceId to kind]?.let { list -> list.scope.sorted(LibraryAlbumSortOrder.Title).map { it.key } }.orEmpty()

    private fun LibraryListScope.list() = saved[sourceId to kind]?.takeIf { it.scope == this }

    private fun LibraryListScope.sorted(order: LibraryAlbumSortOrder): List<Map.Entry<String, Row<*>>> = list()?.rows?.entries
        ?.sortedWith(compareBy<Map.Entry<String, Row<*>>> { if (order == LibraryAlbumSortOrder.Title) 0L else it.value.added }
            .thenBy { it.value.key.letter }.thenBy { it.value.key.title }.thenBy { it.value.key.artist }.thenBy { it.key })
        .orEmpty()

    private fun LibraryListScope.album(row: Map.Entry<String, Row<*>>) = (row.value.item as Album)
        .copy(favoritedAtIso8601 = hearts[Triple(sourceId, FavoriteKind.Album, row.key)])

    private fun LibraryListScope.artist(row: Map.Entry<String, Row<*>>) = (row.value.item as Artist)
        .copy(favoritedAtIso8601 = hearts[Triple(sourceId, FavoriteKind.Artist, row.key)])

    private suspend fun <T> page(
        scope: LibraryListScope, order: LibraryAlbumSortOrder, offset: Int, limit: Int, item: (Map.Entry<String, Row<*>>) -> T,
    ): LibraryListPage<T> {
        beforeRead()
        checkReadable()
        reads += offset to limit
        val rows = scope.sorted(order)
        val page = LibraryListPage(rows.size, offset, rows.drop(offset).take(limit).map(item))
        afterRead()
        return page
    }

    override suspend fun selectedScope(sourceId: String, kind: LibraryListKind): LibraryListScope? {
        checkReadable()
        otherSelection?.let { return it(kind) }
        return saved[sourceId to kind]?.scope
    }

    override suspend fun state(scope: LibraryListScope): LibraryListState? {
        checkReadable()
        return scope.list()?.state
    }

    override suspend fun albums(scope: LibraryListScope, order: LibraryAlbumSortOrder, offset: Int, limit: Int) =
        page(scope, order, offset, limit) { scope.album(it) }

    override suspend fun artists(scope: LibraryListScope, offset: Int, limit: Int) =
        page(scope, LibraryAlbumSortOrder.Title, offset, limit) { scope.artist(it) }

    override suspend fun albumsWithText(scope: LibraryListScope, order: LibraryAlbumSortOrder, text: String, limit: Int): List<Album> {
        checkReadable()
        return scope.sorted(order).filter { text.lowercase() in it.value.key.title || text.lowercase() in it.value.key.artist || text in it.value.year }
            .take(limit).map { scope.album(it) }
    }

    override suspend fun artistsWithText(scope: LibraryListScope, text: String, limit: Int) =
        scope.sorted(LibraryAlbumSortOrder.Title).filter { text.lowercase() in it.value.key.title }.take(limit).map { scope.artist(it) }

    override suspend fun positionOfLetter(scope: LibraryListScope, letter: Char): Int {
        checkReadable()
        return if (letter == '#') 0 else scope.sorted(LibraryAlbumSortOrder.Title).indexOfFirst { it.value.key.letter >= letter }
    }

    override suspend fun positionOf(scope: LibraryListScope, order: LibraryAlbumSortOrder, id: String): Int? {
        checkReadable()
        return scope.sorted(order).indexOfFirst { it.key == id }.takeIf { it >= 0 }
    }

    override suspend fun inListOrder(scope: LibraryListScope, order: LibraryAlbumSortOrder, ids: Set<String>): List<String> {
        checkReadable()
        return scope.sorted(order).map { it.key }.filter { it in ids }
    }

    override suspend fun beginRefresh(scope: LibraryListScope): LibraryListState? {
        if (otherSelection != null) return null
        val list = scope.list() ?: SavedList(scope, LibraryListState(0, null, null)).also { saved[scope.sourceId to scope.kind] = it }
        return list.state
    }

    override suspend fun saveAlbums(scope: LibraryListScope, albums: List<Album>) = saveRows(scope, FavoriteKind.Album, albums.associate {
        it.id.value to (Row(it, albumSortKey(it), addedSort(it.recentlyAddedAtIso8601), "${it.releaseYear}") to it.favoritedAtIso8601)
    })

    override suspend fun saveArtists(scope: LibraryListScope, artists: List<Artist>) = saveRows(scope, FavoriteKind.Artist, artists.associate {
        it.id.value to (Row(it, artistSortKey(it), 0, "") to it.favoritedAtIso8601)
    })

    /** Hearts of new items only; [saveServerHearts] has the rules for the others in the real storage. */
    private fun saveRows(scope: LibraryListScope, kind: FavoriteKind, rows: Map<String, Pair<Row<*>, String?>>): Set<String> {
        val list = scope.list() ?: return emptySet()
        val added = rows.keys - list.rows.keys
        added.forEach { id -> rows.getValue(id).second?.let { hearts[Triple(scope.sourceId, kind, id)] = it } }
        val placeOfNew = if (list.state.refreshedAtEpochMillis == null) list.rows else list.arriving
        rows.forEach { (id, row) -> (if (id in added) placeOfNew else list.rows)[id] = row.first }
        return added
    }

    override suspend fun finishRefresh(scope: LibraryListScope, seen: Set<String>, state: LibraryListState): Boolean {
        val list = scope.list()?.takeIf { (it.rows.keys + it.arriving.keys).containsAll(seen) } ?: return false
        list.rows += list.arriving
        list.arriving.clear()
        list.rows.keys.retainAll(seen)
        list.state = state
        return true
    }

    override suspend fun setFavorite(sourceId: String, kind: FavoriteKind, id: String, favoritedAtIso8601: String?) {
        beforeSetFavorite()
        if (refusesHearts) error(StorageProblem)
        if (favoritedAtIso8601 == null) hearts -= Triple(sourceId, kind, id)
        else hearts[Triple(sourceId, kind, id)] = favoritedAtIso8601
    }

    override suspend fun saveServerHearts(
        sourceId: String, kind: FavoriteKind, catalogKey: String, hearts: List<ServerHeart>, requestedAtEpochMillis: Long,
    ): FavoriteChanges {
        if (refusesHearts) error(StorageProblem)
        answers += kind to requestedAtEpochMillis
        return FavoriteChanges(mapOf(kind to saveHearts(sourceId, kind, hearts)))
    }

    override suspend fun savePageHearts(
        sourceId: String, catalogKey: String, received: Map<FavoriteKind, List<ServerHeart>>, requestedAtEpochMillis: Long,
    ): SavedPageHearts {
        val changes = received.map { (kind, hearts) -> saveServerHearts(sourceId, kind, catalogKey, hearts, requestedAtEpochMillis) }
        val shown = received.mapValues { (kind, hearts) -> allFavorites(sourceId, kind).let { saved -> hearts.associate { it.id to saved[it.id] } } }
        received.keys.forEach { afterFavorites(it) }
        return SavedPageHearts(changes.fold(FavoriteChanges.None, FavoriteChanges::plus), FavoriteChanges(shown))
    }

    private fun saveHearts(sourceId: String, kind: FavoriteKind, hearts: List<ServerHeart>): Map<String, String?> {
        val changed = mutableMapOf<String, String?>()
        hearts.filter { it.id !in unsentHearts }.forEach { (id, date) ->
            val key = Triple(sourceId, kind, id)
            val before = this.hearts[key]
            if (date == null) this.hearts -= key else this.hearts[key] = date
            if (before != date) changed[id] = date
        }
        return changed
    }

    override suspend fun checkTimes(sourceId: String, catalogKey: String): FavoriteCheckTimes? {
        checkReadable()
        return checks[sourceId to catalogKey]
    }

    override suspend fun saveCheck(
        sourceId: String, catalogKey: String, answer: FavoritesAnswer, requestedAtEpochMillis: Long,
    ): FavoriteChanges {
        beforeSaveCheck()
        if (refusesHearts) error(StorageProblem)
        val wholeAt = if (answer.isWhole) requestedAtEpochMillis else checks[sourceId to catalogKey]?.lastWholeAtEpochMillis
        // Simpler than in the storage: also when no favorite has got this scope.
        checks.keys.removeAll { it.first == sourceId }
        checks[sourceId to catalogKey] = FavoriteCheckTimes(requestedAtEpochMillis, wholeAt)
        answer.artists.forEach { artistNames[it.id.value] = it.name }
        val received = mapOf(
            FavoriteKind.Artist to answer.artists.map { it.serverHeart() }, FavoriteKind.Album to answer.albums, FavoriteKind.Track to answer.tracks,
        )
        return FavoriteChanges(received.mapValues { (kind, listed) ->
            val missing = allFavorites(sourceId, kind).keys.filter { answer.isWhole && heartScopes[Triple(sourceId, kind, it)] == catalogKey } -
                listed.map { it.id }.toSet()
            listed.forEach { heartScopes[Triple(sourceId, kind, it.id)] = catalogKey }
            saveHearts(sourceId, kind, listed + missing.map { ServerHeart(it, null) })
        }.filterValues { it.isNotEmpty() })
    }

    override suspend fun favoritesToLookUp(sourceId: String, catalogKey: String, limit: Int): List<FavoriteKey> =
        hearts.keys.filter { it.first == sourceId && heartScopes[it] != catalogKey && it.third !in unsentHearts }
            .map { (_, kind, id) -> FavoriteKey(kind, id) }.take(limit)

    override suspend fun saveLookUp(sourceId: String, key: FavoriteKey, heart: ServerHeart?, requestedAtEpochMillis: Long): FavoriteChanges {
        if (refusesHearts) error(StorageProblem)
        return FavoriteChanges(mapOf(key.kind to saveHearts(sourceId, key.kind, listOfNotNull(heart))))
    }

    override suspend fun savedName(sourceId: String, key: FavoriteKey): String? {
        beforeName()
        checkReadable()
        return names[key]
    }

    override suspend fun addHearts(sourceId: String, kind: FavoriteKind, hearts: Map<String, String>) {
        if (refusesHearts) error(StorageProblem)
        hearts.forEach { (id, date) -> this.hearts.getOrPut(Triple(sourceId, kind, id)) { date } }
    }

    override suspend fun favoriteArtists(sourceId: String, catalogKey: String): List<Artist> {
        beforeFavoriteArtists()
        checkReadable()
        return allFavorites(sourceId, FavoriteKind.Artist)
            .filterKeys { (heartScopes[Triple(sourceId, FavoriteKind.Artist, it)] ?: catalogKey) == catalogKey }
            .mapNotNull { (id, date) -> artistNames[id]?.let { Artist(ArtistId(id), it, date) } }
    }

    override suspend fun saveArtistNames(sourceId: String, artists: List<Artist>) {
        artists.forEach { artistNames[it.id.value] = it.name }
    }

    override suspend fun awaitSavedHearts() = Unit

    override suspend fun heartsToShow(sourceId: String, kind: FavoriteKind, received: List<ServerHeart>): Map<String, String?> {
        checkReadable()
        val saved = allFavorites(sourceId, kind)
        val isEachSaved = checks.any { it.key.first == sourceId && it.value.lastWholeAtEpochMillis != null }
        val shown = received.associate { (id, date) -> id to (saved[id] ?: date.takeUnless { isEachSaved || id in unsentHearts }) }
        afterFavorites(kind)
        return shown
    }

    override suspend fun favorites(sourceId: String, kind: FavoriteKind, ids: Collection<String>): Map<String, String> {
        val found = allFavorites(sourceId, kind).filterKeys { it in ids }
        afterFavorites(kind)
        return found
    }

    override suspend fun unsentChanges(sourceId: String, kind: FavoriteKind, ids: Collection<String>) = ids.filterTo(mutableSetOf()) { it in unsentHearts }

    fun allFavorites(sourceId: String, kind: FavoriteKind) =
        hearts.filterKeys { it.first == sourceId && it.second == kind }.mapKeys { it.key.third }
}
