package app.naviamp.presentation

import app.naviamp.domain.Album
import app.naviamp.domain.Artist
import app.naviamp.domain.diagnostics.NaviampDiagnosticCode
import app.naviamp.domain.diagnostics.NaviampLog
import app.naviamp.domain.home.withFavorites
import app.naviamp.domain.library.LibraryListKind
import app.naviamp.domain.library.LibraryListPage
import app.naviamp.domain.library.LibraryListPager
import app.naviamp.domain.library.LibraryListRefresher
import app.naviamp.domain.library.LibraryListScope
import app.naviamp.domain.library.LibraryListSlice
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.settings.LibraryAlbumSortOrder
import app.naviamp.ui.NaviampLibraryAddedItems
import app.naviamp.ui.NaviampLibraryCatalogUi
import app.naviamp.ui.NaviampLibraryJumpUi
import app.naviamp.ui.NaviampLibraryScreenUi
import app.naviamp.ui.NaviampLibraryStatus
import app.naviamp.ui.NaviampLibrarySyncStatusUi
import app.naviamp.ui.NaviampLibraryView
import app.naviamp.ui.SharedMediaItemUi
import app.naviamp.ui.toSharedMediaItemUi
import kotlinx.coroutines.CancellationException
import app.naviamp.domain.diagnostics.NaviampLogField as Field

/**
 * Shows one saved list, Albums or Artists, and refreshes it. Only the rows around the visible ones are loaded.
 *
 * Every function runs on the thread of the commands. What a load or a refresh brings counts only while its [Shown] or
 * [Refresh] is still the current one; both are replaced when the server, its folders or the order change.
 */
internal class NaviampCoreSavedLibraryList<T>(
    private val view: NaviampLibraryView,
    private val stateStore: NaviampCoreStateStore,
    private val providerSource: NaviampCoreMediaProviderSource,
    private val refresher: LibraryListRefresher,
    private val rows: NaviampCoreSavedLibraryRows<T>,
    private val nextJump: (letter: Char, index: Int) -> NaviampLibraryJumpUi,
    private val nextAddedItemsGeneration: () -> Long,
    /** Counts a refresh while it runs. */
    private val countingSync: suspend (suspend () -> Unit) -> Unit,
    private val afterRefresh: suspend () -> Unit = {},
) {
    private class Shown<T>(val scope: LibraryListScope, val order: LibraryAlbumSortOrder, val pager: LibraryListPager<T>) {
        var slice: LibraryListSlice<T>? = null
        var first = 0
        var last = 0

        /** The first visible row, which stays on screen when rows above it come or go. */
        var topId: String? = null
        var isLoading = false

        /** [NaviampCoreSavedLibraryRows.favoriteRevision] before the last load. */
        var favoriteRevision = 0L

        fun moveTo(position: Int) {
            last = position + (last - first)
            first = position
        }
    }

    private class Refresh(val scope: LibraryListScope) {
        /** The list was never whole, so it shows what has arrived. */
        var isFirst = true
    }

    private val lists get() = refresher.lists
    private var shown: Shown<T>? = null
    private var running: Refresh? = null
    private var status = NaviampLibrarySyncStatusUi()
    private var unseen = emptySet<String>()
    private var newestJump = 0

    /** The next opening refreshes the list, although it is not due. */
    var isRefreshWanted = false

    /** Shows the saved rows, then refreshes them if that is due. */
    suspend fun open() {
        val list = showSaved() ?: return
        val provider = providerSource.current()
        if (provider == null) {
            if (list.slice?.total == 0) change { it.copy(syncStatus = NaviampLibrarySyncStatusUi(NaviampLibraryStatus.Disconnected)) }
            return
        }
        if (running != null) return
        val isDue = isRefreshWanted || refresher.isDue(list.scope, provider)
        if (isDue && running == null && shown?.scope == list.scope && covers(list.scope)) load(list.scope, provider)
    }

    /**
     * Refreshes the list, due or not, and returns whether it is up to date now. [topGeneration] tells the page to show
     * the first row, together with the new rows.
     */
    suspend fun refresh(topGeneration: Long?): Boolean {
        val list = showSaved()
        val provider = providerSource.current()
        if (list != null && provider != null && covers(list.scope)) return load(list.scope, provider, topGeneration)
        change {
            it.copy(
                syncStatus = if (provider == null) NaviampLibrarySyncStatusUi(NaviampLibraryStatus.Disconnected) else it.syncStatus,
                refreshGeneration = topGeneration ?: it.refreshGeneration,
            )
        }
        return false
    }

    /** The page shows the rows from [first] to [last]. */
    suspend fun showRange(first: Int, last: Int) {
        val list = shown ?: return
        list.first = first
        list.last = last
        list.topId = list.slice?.idAt(first)
        loadVisible(list)
    }

    /** Shows the list in the order of the settings, from the first row. */
    suspend fun showOrder(topGeneration: Long) {
        val list = shown ?: return change { it.copy(albumSortOrder = order()) }
        if (list.order == order()) return
        val sorted = begin(list.scope)
        loadVisible(sorted) { it.copy(refreshGeneration = topGeneration) }
        updateAddedItems(sorted)
    }

    suspend fun jump(letter: Char) {
        val list = shown?.takeIf { it.order == LibraryAlbumSortOrder.Title } ?: return
        if (running?.isFirst == true) return change { it.copy(pendingJump = letter) }
        val jump = ++newestJump
        val position = lists.positionOfLetter(list.scope, letter)
        if (position < 0 || shown !== list || jump != newestJump) return
        list.moveTo(position)
        list.topId = null
        val slice = list.pager.show(list.first, list.last) ?: list.slice
        if (shown !== list || jump != newestJump || slice == null) return
        val library = stateStore.state.value.shell.library
        if (library.selectedView != view || library.catalog(view).query.isNotBlank()) return
        keep(list, slice)
        stateStore.updateShell { shell ->
            shell.copy(library = shell.library.with(view, shell.library.catalog(view).withRows(slice))
                .copy(jumpRequest = nextJump(letter, position)))
        }
    }

    /** Until the server answers [query], and when it cannot, the page shows the saved items that contain it. */
    suspend fun showMatches(query: String) {
        val list = showSaved() ?: return
        val revision = rows.favoriteRevision()
        val saved = rows.find(list.scope, list.order, query.trim(), MaximumMatches)
        if (shown !== list || !isWaitingFor(query)) return
        val found = rows.withFavoritesSince(saved, revision)
        rows.keepFound(found)
        change { it.withItems(found.toUi()).copy(resultsQuery = null) }
    }

    /** Whether there are rows to show without reading them first. */
    val hasRows: Boolean get() = shown?.slice != null

    /** The rows again, after a query. */
    fun leaveQuery() {
        rows.keepFound(emptyList())
        change { catalog ->
            val cleared = catalog.copy(resultsQuery = null, searching = false, syncStatus = status)
            shown?.slice?.let { cleared.withRows(it) } ?: cleared.withItems(emptyList()).copy(opening = shown != null)
        }
    }

    /** Only the report that the viewer saw; a newer one still holds additions that are unseen. */
    fun acknowledgeAddedItems(generation: Long) {
        if (stateStore.state.value.shell.library.catalog(view).addedItemsGeneration != generation) return
        unseen = emptySet()
        change { it.copy(addedItems = null) }
    }

    /** Additions leave the report as they are seen, so the notice counts only what is still unseen. */
    suspend fun markAddedItemsSeen(ids: Set<String>) {
        val left = unseen - ids
        if (left.size == unseen.size) return
        unseen = left
        shown?.let { updateAddedItems(it) }
    }

    /** One saved item, also when its row is not loaded any more. */
    suspend fun find(id: String): T? {
        val scope = shown?.scope ?: scope() ?: return null
        val position = lists.positionOf(scope, LibraryAlbumSortOrder.Title, id) ?: return null
        return rows.load(scope, LibraryAlbumSortOrder.Title, position, 1).items.firstOrNull { rows.id(it) == id }
    }

    /** Whether the list is still that of the current server and folders. */
    fun isCurrent(): Boolean = shown?.let { covers(it.scope) } == true

    /** Forgets a running refresh, which stays due, and with [keepRows] false the rows too. */
    fun reset(keepRows: Boolean) {
        running = null
        status = NaviampLibrarySyncStatusUi()
        rows.keepFound(emptyList())
        if (keepRows) return
        shown = null
        unseen = emptySet()
        isRefreshWanted = false
        rows.keep(emptyList())
    }

    /** The page as it is without a query. */
    fun catalog(previous: NaviampLibraryCatalogUi): NaviampLibraryCatalogUi {
        val list = shown ?: return NaviampLibraryCatalogUi(albumSortOrder = order())
        val catalog = NaviampLibraryCatalogUi(
            albumSortOrder = list.order,
            refreshGeneration = previous.refreshGeneration,
            addedItems = previous.addedItems,
            addedItemsGeneration = previous.addedItemsGeneration,
        )
        return list.slice?.let { catalog.withRows(it) } ?: catalog.copy(opening = true)
    }

    private fun order(): LibraryAlbumSortOrder =
        if (rows.kind == LibraryListKind.Albums) stateStore.state.value.shell.general.interfaceSettings.libraryAlbumSortOrder
        else LibraryAlbumSortOrder.Title

    private fun sourceId(): String? = stateStore.state.value.shell.connectionSettings.currentSourceId

    /** Without a connection the folders are those saved with the server. */
    private suspend fun scope(): LibraryListScope? {
        val sourceId = sourceId() ?: return null
        val provider = providerSource.current() ?: return lists.selectedScope(sourceId, rows.kind)
        return refresher.scope(sourceId, rows.kind, provider)
    }

    private fun covers(scope: LibraryListScope): Boolean {
        val provider = providerSource.current()
        return sourceId() == scope.sourceId && (provider == null || refresher.scope(scope.sourceId, rows.kind, provider) == scope)
    }

    /** The list of the current server and folders with its first rows, or null when there is none or it changed meanwhile. */
    private suspend fun showSaved(): Shown<T>? {
        if (shown == null) change { it.copy(opening = true) }
        try {
            val scope = scope()
            if (scope == null || !covers(scope)) return null
            val list = shown?.takeIf { it.scope == scope && it.order == order() } ?: begin(scope)
            if (list.slice == null) loadVisible(list)
            return list.takeIf { shown === it }
        } finally {
            if (shown?.isLoading != true) change { it.copy(opening = false) }
        }
    }

    /** Rows of other folders go at once; those in another order stay until the first ones in this order are there. */
    private fun begin(scope: LibraryListScope): Shown<T> {
        val order = order()
        if (shown?.scope != scope) {
            running = null
            status = NaviampLibrarySyncStatusUi()
            unseen = emptySet()
            rows.keep(emptyList())
            change {
                val empty = if (it.query.isBlank()) it.withItems(emptyList()) else it
                empty.copy(opening = true, albumSortOrder = order, addedItems = null, syncStatus = status)
            }
        }
        lateinit var list: Shown<T>
        list = Shown(scope, order, LibraryListPager(load = { offset, limit ->
            val revision = rows.favoriteRevision()
            rows.load(scope, order, offset, limit).also { list.favoriteRevision = revision }
        }))
        shown = list
        return list
    }

    /** One load at a time; when it ends, only the newest range is still of interest. */
    private suspend fun loadVisible(list: Shown<T>, change: (NaviampLibraryCatalogUi) -> NaviampLibraryCatalogUi = { it }) {
        if (list.isLoading) return
        list.isLoading = true
        try {
            do {
                val first = list.first
                val last = list.last
                val slice = list.pager.show(first, last)?.let { following(list, it) }
                if (shown !== list) return
                if (slice != null) publish(list, slice, change)
            } while (list.first != first || list.last != last)
        } finally {
            list.isLoading = false
        }
    }

    /** When rows above the first visible one came or went since the last slice, loads around its new position. */
    private suspend fun following(list: Shown<T>, slice: LibraryListSlice<T>): LibraryListSlice<T> =
        if (list.topId == null || slice.idAt(list.first) == list.topId || !followTop(list)) slice
        else list.pager.reload(list.first)

    /** Returns whether the first visible row has another position now. */
    private suspend fun followTop(list: Shown<T>): Boolean {
        val top = list.topId ?: return false
        val first = list.first
        val position = lists.positionOf(list.scope, list.order, top)
        // Scrolled meanwhile.
        if (position == null || position == first || list.first != first || list.topId != top) return false
        list.moveTo(position)
        return true
    }

    /** Reads the loaded part again after the saved rows changed, and publishes it together with [change]. */
    private suspend fun reload(toTop: Boolean = false, change: (NaviampLibraryCatalogUi) -> NaviampLibraryCatalogUi = { it }) {
        val list = shown ?: return change(change)
        if (toTop) {
            list.moveTo(0)
            list.topId = null
        }
        val hasMoved = toTop || followTop(list)
        val slice = list.pager.reload(list.first.takeIf { hasMoved })
        if (shown === list) publish(list, slice, change) else change(change)
    }

    private fun publish(
        list: Shown<T>,
        slice: LibraryListSlice<T>,
        change: (NaviampLibraryCatalogUi) -> NaviampLibraryCatalogUi = { it },
    ) {
        keep(list, slice)
        change { catalog ->
            change((if (catalog.query.isBlank()) catalog.withRows(slice) else catalog).copy(albumSortOrder = list.order))
        }
    }

    private fun keep(list: Shown<T>, slice: LibraryListSlice<T>) {
        // The registry has newer favorites of a slice that it knows already.
        if (list.slice !== slice) rows.keep(rows.withFavoritesSince(slice.items, list.favoriteRevision))
        list.slice = slice
        list.topId = slice.idAt(list.first)
    }

    private suspend fun load(scope: LibraryListScope, provider: MediaProvider, topGeneration: Long? = null): Boolean {
        val refresh = Refresh(scope)
        running = refresh
        val wasWanted = isRefreshWanted
        isRefreshWanted = false
        fun isCurrent() = running === refresh && providerSource.current() != null && covers(scope)
        fun show(status: NaviampLibrarySyncStatusUi): (NaviampLibraryCatalogUi) -> NaviampLibraryCatalogUi {
            this.status = status
            return { it.copy(syncStatus = status) }
        }
        var isUpToDate = false
        countingSync {
            change(show(rows.statusWhileRefreshing(0)))
            try {
                refresh.isFirst = lists.state(scope)?.refreshedAtEpochMillis == null
                val result = refresher.refresh(scope, provider, ::isCurrent) { seen ->
                    change(show(rows.statusWhileRefreshing(seen)))
                    if (refresh.isFirst) reload()
                }
                if (!isCurrent()) return@countingSync
                if (result != null) {
                    isUpToDate = true
                    unseen = unseen + result.addedIds
                    if (rows.kind == LibraryListKind.Albums) {
                        NaviampLog.info("library.albumIndex.loaded", "count" to Field.Count(result.itemCount.toLong()))
                    }
                }
                finish(show(NaviampLibrarySyncStatusUi()), topGeneration, hasAdded = result?.addedIds?.isNotEmpty() == true)
                refresh.isFirst = false
                stateStore.state.value.shell.library.let { library ->
                    if (library.selectedView == view) library.catalog(view).pendingJump?.let { jump(it) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                rows.logFailedRefresh(failure)
                if (isCurrent()) finish(show(rows.statusAfterFailure(failure)), topGeneration, hasAdded = false)
            } finally {
                if (running === refresh) {
                    running = null
                    change { it.copy(pendingJump = null, syncStatus = it.syncStatus.copy(isSyncing = false, albumIndexCount = null)) }
                }
            }
            if (isUpToDate && covers(scope)) afterRefresh()
            if (!isUpToDate && wasWanted && shown?.scope == scope) isRefreshWanted = true
        }
        return isUpToDate
    }

    private suspend fun finish(
        showStatus: (NaviampLibraryCatalogUi) -> NaviampLibraryCatalogUi,
        topGeneration: Long?,
        hasAdded: Boolean,
    ) {
        val added = shown?.let { addedItems(it) }
        val addedGeneration = if (hasAdded && added != null) nextAddedItemsGeneration() else null
        reload(toTop = topGeneration != null) {
            showStatus(it).copy(
                addedItems = added,
                addedItemsGeneration = addedGeneration ?: it.addedItemsGeneration,
                refreshGeneration = topGeneration ?: it.refreshGeneration,
            )
        }
    }

    private suspend fun updateAddedItems(list: Shown<T>) {
        val wanted = unseen
        val added = addedItems(list)
        if (shown === list && unseen == wanted) change { it.copy(addedItems = added) }
    }

    private suspend fun addedItems(list: Shown<T>): NaviampLibraryAddedItems? {
        if (unseen.isEmpty()) return null
        val ids = lists.inListOrder(list.scope, list.order, unseen)
        val firstIndex = ids.firstOrNull()?.let { lists.positionOf(list.scope, list.order, it) } ?: return null
        return NaviampLibraryAddedItems(ids, firstIndex)
    }

    private fun isWaitingFor(query: String): Boolean =
        stateStore.state.value.shell.library.catalog(view).let { it.query == query && it.resultsQuery != query }

    private fun LibraryListSlice<T>.idAt(position: Int): String? = items.getOrNull(position - start)?.let(rows.id)

    private fun List<T>.toUi(): List<SharedMediaItemUi> {
        val provider = providerSource.current()
        return map { rows.toUi(it, provider) }
    }

    /** The rows as they are now: a favorite may have changed since [slice] was read. */
    private fun NaviampLibraryCatalogUi.withRows(slice: LibraryListSlice<T>): NaviampLibraryCatalogUi =
        withItems(rows.kept().toUi(), slice.start, slice.total).copy(resultsQuery = null, searching = false, opening = false)

    private fun change(transform: (NaviampLibraryCatalogUi) -> NaviampLibraryCatalogUi) = stateStore.updateShell { shell ->
        shell.copy(library = shell.library.with(view, transform(shell.library.catalog(view))))
    }
}

internal fun NaviampLibraryScreenUi.with(view: NaviampLibraryView, catalog: NaviampLibraryCatalogUi): NaviampLibraryScreenUi =
    when (view) {
        NaviampLibraryView.Artists -> copy(artists = catalog)
        NaviampLibraryView.Albums -> copy(albums = catalog)
        NaviampLibraryView.Songs -> copy(songs = catalog)
    }

/** What differs between the Albums and the Artists list. */
internal class NaviampCoreSavedLibraryRows<T>(
    val kind: LibraryListKind,
    val id: (T) -> String,
    val load: suspend (LibraryListScope, LibraryAlbumSortOrder, offset: Int, limit: Int) -> LibraryListPage<T>,
    val favoriteRevision: () -> Long,
    val withFavoritesSince: (List<T>, revision: Long) -> List<T>,
    val find: suspend (LibraryListScope, LibraryAlbumSortOrder, text: String, limit: Int) -> List<T>,
    /** The registry has the loaded rows, and keeps their favorites up to date. */
    val kept: () -> List<T>,
    val keep: (List<T>) -> Unit,
    val keepFound: (List<T>) -> Unit,
    val toUi: (T, MediaProvider?) -> SharedMediaItemUi,
    val statusWhileRefreshing: (seen: Int) -> NaviampLibrarySyncStatusUi,
    val statusAfterFailure: (Exception) -> NaviampLibrarySyncStatusUi,
    val logFailedRefresh: (Exception) -> Unit,
)

internal fun savedAlbumRows(refresher: LibraryListRefresher, registry: NaviampCoreMediaRegistry) = NaviampCoreSavedLibraryRows<Album>(
    kind = LibraryListKind.Albums,
    id = { it.id.value },
    load = refresher.lists::albums,
    favoriteRevision = { registry.favoriteRevision },
    withFavoritesSince = { albums, revision -> albums.withFavorites(registry.albumFavoritesSince(revision)) },
    find = refresher.lists::albumsWithText,
    kept = { registry.savedAlbums },
    keep = registry::updateSavedAlbums,
    keepFound = { registry.updateLibraryAlbums(it, replace = true) },
    toUi = { album, provider -> album.toSharedMediaItemUi(
        coverArtUrl = { id -> id?.let { provider?.coverArtUrl(it) } },
        canFavorite = provider?.capabilities?.supportsAlbumFavorites == true,
    ) },
    statusWhileRefreshing = { seen -> NaviampLibrarySyncStatusUi(isSyncing = true, albumIndexCount = seen) },
    statusAfterFailure = { NaviampLibrarySyncStatusUi(albumIndexFailed = true) },
    logFailedRefresh = {
        NaviampLog.warn(
            "library.albumIndex.failed", "code" to Field.Code(NaviampDiagnosticCode.AlbumIndexRefreshFailed), throwable = it,
        )
    },
)

internal fun savedArtistRows(refresher: LibraryListRefresher, registry: NaviampCoreMediaRegistry) = NaviampCoreSavedLibraryRows<Artist>(
    kind = LibraryListKind.Artists,
    id = { it.id.value },
    load = { scope, _, offset, limit -> refresher.lists.artists(scope, offset, limit) },
    favoriteRevision = { registry.favoriteRevision },
    withFavoritesSince = { artists, revision ->
        val changed = registry.artistFavoritesSince(revision)
        artists.map { if (it.id in changed) it.copy(favoritedAtIso8601 = changed[it.id]) else it }
    },
    find = { scope, _, text, limit -> refresher.lists.artistsWithText(scope, text, limit) },
    kept = { registry.savedArtists },
    keep = registry::updateSavedArtists,
    keepFound = { registry.updateLibraryArtists(it, replace = true) },
    toUi = { artist, provider -> artist.toSharedMediaItemUi(
        coverArtUrl = { id -> id?.let { provider?.coverArtUrl(it) } },
        canFavorite = provider?.capabilities?.supportsArtistFavorites == true,
    ) },
    statusWhileRefreshing = { NaviampLibrarySyncStatusUi(NaviampLibraryStatus.Refreshing, isSyncing = true) },
    statusAfterFailure = { NaviampLibrarySyncStatusUi(NaviampLibraryStatus.LoadFailed(it.message)) },
    logFailedRefresh = {
        NaviampLog.warn(
            "library.load.failed", "view" to Field.EnumName(NaviampLibraryView.Artists),
            "code" to Field.Code(NaviampDiagnosticCode.LibraryLoadFailed), throwable = it,
        )
    },
)

/** As many as the page keeps loaded of a list. */
private const val MaximumMatches = 500
