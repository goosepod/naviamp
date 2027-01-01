package app.naviamp.presentation

import app.naviamp.domain.Album
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import app.naviamp.domain.diagnostics.NaviampDiagnosticCode
import app.naviamp.domain.diagnostics.NaviampLog
import app.naviamp.domain.home.withArtistFavorites
import app.naviamp.domain.home.withFavorites
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.FavoriteRepository
import app.naviamp.domain.library.LibraryListKind
import app.naviamp.domain.library.LibraryListPage
import app.naviamp.domain.library.LibraryListPager
import app.naviamp.domain.library.LibraryListRefresher
import app.naviamp.domain.library.LibraryListScope
import app.naviamp.domain.library.LibraryListSlice
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.settings.LibraryAlbumSortOrder
import app.naviamp.domain.source.providerFailureMessage
import app.naviamp.ui.NaviampLibraryAddedItems
import app.naviamp.ui.NaviampLibraryCatalogUi
import app.naviamp.ui.NaviampLibraryJumpUi
import app.naviamp.ui.NaviampLibraryScreenUi
import app.naviamp.ui.NaviampLibraryStatus
import app.naviamp.ui.NaviampLibrarySyncStatusUi
import app.naviamp.ui.NaviampLibraryView
import app.naviamp.ui.SharedMediaItemUi
import app.naviamp.ui.SharedRoute
import app.naviamp.ui.toSharedMediaItemUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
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
        var isRetryWaiting = false

        /** Until it is known whether a refresh follows, an empty list does not say yet that there is nothing. */
        var isOpening = true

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
        try {
            val provider = providerSource.current()
            if (provider == null) {
                if (list.slice?.total == 0) change { it.copy(syncStatus = NaviampLibrarySyncStatusUi(NaviampLibraryStatus.Disconnected)) }
                return
            }
            if (running != null) return
            val isDue = isRefreshWanted || reading { refresher.isDue(list.scope, provider) } == true
            if (isDue && running == null && shown?.scope == list.scope && covers(list.scope)) load(list.scope, provider)
        } finally {
            if (shown === list && list.isOpening) endOpening(list)
        }
    }

    private fun endOpening(list: Shown<T>) {
        list.isOpening = false
        change { it.copy(opening = list.isLoading) }
    }

    /**
     * Refreshes the list, due or not, and returns whether it is up to date now. [topGeneration] tells the page to show
     * the first row, together with the new rows.
     */
    suspend fun refresh(topGeneration: Long?): Boolean {
        val list = showSaved()
        val provider = providerSource.current()
        if (list != null && provider != null && covers(list.scope)) return load(list.scope, provider, topGeneration)
        list?.let(::endOpening)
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
        val position = reading { lists.positionOfLetter(list.scope, letter) } ?: return
        if (position < 0 || shown !== list || jump != newestJump) return
        val slice = readingAt(list, position, topId = null) { list.pager.show(list.first, list.last) ?: list.slice }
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
        endOpening(list)
        val revision = rows.favoriteRevision()
        val saved = reading { rows.find(list.scope, list.order, query.trim(), MaximumMatches) } ?: return
        if (shown !== list || !isWaitingFor(query)) return
        val found = rows.withFavoritesSince(saved, list.scope.sourceId, revision)
        rows.keepFound(found)
        change { it.withItems(found.toUi()).copy(resultsQuery = null) }
    }

    /** Reads the loaded rows again, if there are any. */
    suspend fun reloadRows() {
        if (hasRows) reload()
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
    suspend fun find(id: String): T? = reading {
        val scope = shown?.scope ?: scope() ?: return@reading null
        val position = lists.positionOf(scope, LibraryAlbumSortOrder.Title, id) ?: return@reading null
        rows.load(scope, LibraryAlbumSortOrder.Title, position, 1).items.firstOrNull { rows.id(it) == id }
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
            val scope = reading { scope() }
            if (scope == null || !covers(scope)) return null
            val list = shown?.takeIf { it.scope == scope && it.order == order() } ?: begin(scope)
            if (list.slice != null) return list
            loadVisible(list)
            if (shown !== list) return null
            if (!list.isLoading) {
                val hasFailed = list.slice == null
                if (hasFailed) list.isOpening = false
                change {
                    if (it.query.isNotBlank()) it
                    else it.copy(syncStatus = if (hasFailed) NaviampLibrarySyncStatusUi(NaviampLibraryStatus.LoadFailed()) else status)
                }
            }
            return list
        } finally {
            val list = shown
            if (list == null || !list.isLoading && !list.isOpening) change { it.copy(opening = false) }
        }
    }

    /**
     * Every read of the saved rows goes through here. Null when it failed: the page then keeps what it shows. The visible
     * rows are [tried again][tryingTwice], anything else at the next reason to read it.
     */
    private suspend fun <R : Any> reading(onFailure: () -> Unit = {}, read: suspend () -> R?): R? = try {
        read()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        NaviampLog.warn(
            "library.rows.failed", "view" to Field.EnumName(view),
            "code" to Field.Code(NaviampDiagnosticCode.LibraryRowsReadFailed), throwable = failure,
        )
        onFailure()
        null
    }

    /**
     * Runs [again] some time after [load] has failed, once for all that fail meanwhile, unless the list was left. A list
     * can also load before its page is open.
     */
    private suspend fun tryingTwice(list: Shown<T>, load: suspend () -> Boolean, again: suspend () -> Unit) {
        if (load() || list.isRetryWaiting) return
        val wasOpen = isPageOpen()
        list.isRetryWaiting = true
        try {
            delay(RetryDelayMillis)
        } finally {
            list.isRetryWaiting = false
        }
        if (shown === list && isCurrent() && (!wasOpen || isPageOpen())) again()
    }

    private fun isPageOpen(): Boolean = stateStore.state.value.shell.let {
        it.shellChrome.selectedRoute == SharedRoute.Library && it.library.selectedView == view &&
            it.library.catalog(view).query.isBlank()
    }

    /** Moves the visible range to [position] for [read], and back when that failed, because the page has not moved. */
    private suspend fun <R : Any> readingAt(
        list: Shown<T>, position: Int, topId: String?, onFailure: () -> Unit = {}, read: suspend () -> R?,
    ): R? {
        val first = list.first
        val previousTopId = list.topId
        list.moveTo(position)
        list.topId = topId
        return reading(onFailure, read).also {
            if (it == null && list.first == position && list.topId == topId) {
                list.moveTo(first)
                list.topId = previousTopId
            }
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
        val isOpening = shown?.takeIf { it.scope == scope }?.isOpening ?: true
        lateinit var list: Shown<T>
        list = Shown(scope, order, LibraryListPager(load = { offset, limit ->
            val revision = rows.favoriteRevision()
            rows.load(scope, order, offset, limit).also { list.favoriteRevision = revision }
        }))
        list.isOpening = isOpening
        shown = list
        return list
    }

    private suspend fun loadVisible(list: Shown<T>, change: (NaviampLibraryCatalogUi) -> NaviampLibraryCatalogUi = { it }) =
        tryingTwice(list, load = { loadNewestRange(list, change) }, again = { loadNewestRange(list, change) })

    /**
     * One load at a time; when it ends, only the newest range is still of interest. Returns false when that could not be
     * read.
     */
    private suspend fun loadNewestRange(list: Shown<T>, change: (NaviampLibraryCatalogUi) -> NaviampLibraryCatalogUi): Boolean {
        if (list.isLoading) return true
        list.isLoading = true
        var hasFailed: Boolean
        try {
            do {
                val first = list.first
                val last = list.last
                hasFailed = false
                val slice = reading({ hasFailed = true }) { list.pager.show(first, last) }?.let { following(list, it) }
                if (shown !== list) return true
                if (slice != null) publish(list, slice, change)
            } while (list.first != first || list.last != last)
            return !hasFailed
        } finally {
            list.isLoading = false
        }
    }

    /** When rows above the first visible one came or went since the last slice, loads around its new position. */
    private suspend fun following(list: Shown<T>, slice: LibraryListSlice<T>): LibraryListSlice<T> {
        if (list.topId == null || slice.idAt(list.first) == list.topId) return slice
        val position = newPositionOfTop(list) ?: return slice
        return readingAt(list, position, list.topId) { list.pager.reload(position) } ?: slice
    }

    /** Where the first visible row is now, or null when it has not moved or is gone. */
    private suspend fun newPositionOfTop(list: Shown<T>): Int? {
        val top = list.topId ?: return null
        val first = list.first
        val position = reading { lists.positionOf(list.scope, list.order, top) }
        // Scrolled meanwhile.
        return position.takeIf { it != first && list.first == first && list.topId == top }
    }

    /**
     * Reads the loaded part again after the saved rows changed, and publishes it together with [change]. Returns false
     * when it could not be read.
     */
    private suspend fun reload(
        toTop: Boolean = false, change: (NaviampLibraryCatalogUi) -> NaviampLibraryCatalogUi = { it },
    ): Boolean {
        var hasFailed = false
        val list = shown
        val position = if (toTop) 0 else list?.let { newPositionOfTop(it) }
        val slice = when {
            list == null -> null
            position == null -> reading({ hasFailed = true }) { list.pager.reload() }
            else -> readingAt(list, position, list.topId.takeUnless { toTop }, { hasFailed = true }) { list.pager.reload(position) }
        }
        if (list != null && slice != null && shown === list) publish(list, slice, change) else change(change)
        return !hasFailed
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
        if (list.slice !== slice) rows.keep(rows.withFavoritesSince(slice.items, list.scope.sourceId, list.favoriteRevision))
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
            shown?.isOpening = false
            val showStart = show(rows.statusWhileRefreshing(0))
            change { showStart(it).copy(opening = false) }
            try {
                refresh.isFirst = lists.state(scope)?.refreshedAtEpochMillis == null
                val forgetAnsweredFavorites = reading { rows.answeredFavorites(scope.sourceId) }
                val result = refresher.refresh(scope, provider, ::isCurrent) { seen ->
                    change(show(rows.statusWhileRefreshing(seen)))
                    if (refresh.isFirst) reload()
                }
                if (!isCurrent()) return@countingSync
                if (result != null) {
                    isUpToDate = true
                    forgetAnsweredFavorites?.invoke()
                    unseen = unseen + result.addedIds
                    if (rows.kind == LibraryListKind.Albums) {
                        NaviampLog.info("library.albumIndex.loaded", "count" to Field.Count(result.itemCount.toLong()))
                    }
                }
                val isRefused = result == null && isRefused(scope)
                finish(show(NaviampLibrarySyncStatusUi()), topGeneration, hasAdded = result?.addedIds?.isNotEmpty() == true)
                if (isRefused && isCurrent()) {
                    NaviampLog.warn(
                        "library.refresh.refused", "view" to Field.EnumName(view),
                        "code" to Field.Code(NaviampDiagnosticCode.LibraryRefreshRefused),
                    )
                    if ((shown?.slice?.total ?: 0) == 0) change(show(NaviampLibrarySyncStatusUi(NaviampLibraryStatus.LoadFailed())))
                }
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
                // Also when it was cancelled.
                if (!isUpToDate && wasWanted && shown?.scope == scope) isRefreshWanted = true
            }
            if (isUpToDate && covers(scope)) afterRefresh()
        }
        return isUpToDate
    }

    /**
     * Whether the server is saved with other folders than the provider has, and stays so: a connection that is being made
     * brings a provider for them, which loads the list. A deleted server has no list.
     */
    private suspend fun isRefused(scope: LibraryListScope): Boolean {
        val saved = reading { lists.selectedScope(scope.sourceId, scope.kind) } ?: return false
        val connection = stateStore.state.value.shell.connectionSettings.connection
        return saved != scope && !connection.isConnecting && !connection.offline
    }

    private suspend fun finish(
        showStatus: (NaviampLibraryCatalogUi) -> NaviampLibraryCatalogUi,
        topGeneration: Long?,
        hasAdded: Boolean,
    ) {
        val added = shown?.let { addedItems(it) }
        val addedGeneration = if (hasAdded && added != null) nextAddedItemsGeneration() else null
        val load = suspend {
            reload(toTop = topGeneration != null) {
                showStatus(it).copy(
                    addedItems = added,
                    addedItemsGeneration = addedGeneration ?: it.addedItemsGeneration,
                    refreshGeneration = topGeneration ?: it.refreshGeneration,
                )
            }
        }
        val list = shown
        if (list == null) load() else tryingTwice(list, load, again = { reload() })
    }

    private suspend fun updateAddedItems(list: Shown<T>) {
        val wanted = unseen
        val added = addedItems(list)
        if (shown === list && unseen == wanted) change { it.copy(addedItems = added) }
    }

    private suspend fun addedItems(list: Shown<T>): NaviampLibraryAddedItems? = reading {
        val ids = if (unseen.isEmpty()) emptyList() else lists.inListOrder(list.scope, list.order, unseen)
        val firstIndex = ids.firstOrNull()?.let { lists.positionOf(list.scope, list.order, it) }
        firstIndex?.let { NaviampLibraryAddedItems(ids, it) }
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
        withItems(rows.kept().toUi(), slice.start, slice.total)
            .copy(resultsQuery = null, searching = false, opening = slice.total == 0 && shown?.isOpening == true)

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
    /** With the favorites changed since [favoriteRevision] was that, and those that could not be saved. */
    val withFavoritesSince: (List<T>, sourceId: String, revision: Long) -> List<T>,
    /**
     * Call before a refresh, and the result when it has finished: it forgets those that could not be saved, because the
     * server's answer is newer. One that the server does not know yet, or that changed during the refresh, stays.
     */
    val answeredFavorites: suspend (sourceId: String) -> () -> Unit,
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
    withFavoritesSince = { albums, sourceId, revision ->
        val unsaved = registry.unsavedFavorites(sourceId, FavoriteKind.Album).mapKeys { AlbumId(it.key) }
        albums.withFavorites(unsaved + registry.albumFavoritesSince(revision))
    },
    answeredFavorites = { registry.answeredFavorites(it, FavoriteKind.Album, refresher.favorites) },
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
    withFavoritesSince = { artists, sourceId, revision ->
        val unsaved = registry.unsavedFavorites(sourceId, FavoriteKind.Artist).mapKeys { ArtistId(it.key) }
        val changed = unsaved + registry.artistFavoritesSince(revision)
        artists.withArtistFavorites(changed)
    },
    answeredFavorites = { registry.answeredFavorites(it, FavoriteKind.Artist, refresher.favorites) },
    find = { scope, _, text, limit -> refresher.lists.artistsWithText(scope, text, limit) },
    kept = { registry.savedArtists },
    keep = registry::updateSavedArtists,
    keepFound = { registry.updateLibraryArtists(it, replace = true) },
    toUi = { artist, provider -> artist.toSharedMediaItemUi(
        coverArtUrl = { id -> id?.let { provider?.coverArtUrl(it) } },
        canFavorite = provider?.capabilities?.supportsArtistFavorites == true,
    ) },
    statusWhileRefreshing = { NaviampLibrarySyncStatusUi(NaviampLibraryStatus.Refreshing, isSyncing = true) },
    statusAfterFailure = { NaviampLibrarySyncStatusUi(NaviampLibraryStatus.LoadFailed(providerFailureMessage(it))) },
    logFailedRefresh = {
        NaviampLog.warn(
            "library.load.failed", "view" to Field.EnumName(NaviampLibraryView.Artists),
            "code" to Field.Code(NaviampDiagnosticCode.LibraryLoadFailed), throwable = it,
        )
    },
)

private suspend fun NaviampCoreMediaRegistry.answeredFavorites(
    sourceId: String, kind: FavoriteKind, saved: FavoriteRepository,
): () -> Unit {
    val revision = favoriteRevision
    val unsaved = unsavedFavorites(sourceId, kind).keys.ifEmpty { return {} }
    val sent = unsaved - saved.unsentChanges(sourceId, kind, unsaved)
    return { dropUnsavedFavorites(sourceId, kind, sent, revision) }
}

private const val RetryDelayMillis = 1_000L

/** As many as the page keeps loaded of a list. */
private const val MaximumMatches = 500
