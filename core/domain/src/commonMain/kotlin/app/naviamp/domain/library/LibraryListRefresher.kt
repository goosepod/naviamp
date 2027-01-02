package app.naviamp.domain.library

import app.naviamp.domain.diagnostics.NaviampDiagnosticCode
import app.naviamp.domain.diagnostics.NaviampLog
import app.naviamp.domain.diagnostics.NaviampLogField
import app.naviamp.domain.provider.LibraryScanStatus
import app.naviamp.domain.provider.MaximumMediaPageSize
import app.naviamp.domain.provider.MediaPage
import app.naviamp.domain.provider.MediaPageRequest
import app.naviamp.domain.provider.MediaProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class LibraryListRefreshResult(
    val itemCount: Int,
    /** Items that are new since the last refresh that finished; empty when this was the first one that finished. */
    val addedIds: Set<String>,
)

/** Decides when a saved album or artist list is refreshed, and brings it up to date page by page. */
class LibraryListRefresher(
    val lists: LibraryListRepository,
    val favorites: FavoriteRepository,
    private val nowEpochMillis: () -> Long,
) {
    fun scope(sourceId: String, kind: LibraryListKind, provider: MediaProvider): LibraryListScope =
        LibraryListScope(sourceId, kind, provider.libraryCatalogKey)

    /** After an hour if the server has scanned its library since, and after a day anyway, for play counts. */
    suspend fun isDue(scope: LibraryListScope, provider: MediaProvider): Boolean {
        val saved = lists.state(scope)
        val refreshedAt = saved?.refreshedAtEpochMillis ?: return true
        val age = nowEpochMillis() - refreshedAt
        // The clock was wrong then or is wrong now.
        if (age < 0) return true
        if (age < ShortestTimeBetweenRefreshes) return false
        if (age >= LongestTimeBetweenRefreshes) return true
        val scan = scanStatus(provider) ?: return false
        return scan.scanning != true && scan.signature != null && scan.signature != saved.scanSignature
    }

    /**
     * Saves the server's pages as they arrive; [onPageSaved] gets the number of items seen so far. What the server does
     * not have any more leaves the list only after the last page, and what is new enters a list that was whole only then,
     * so a refresh that fails or stops removes and adds nothing.
     *
     * [onHeartsSaved] gets the hearts that a page has changed as soon as they are saved, also when the refresh ends right
     * after. It must be short.
     *
     * Null when [isCurrent] turned false, or when the server or the list this refresh was filling is gone. The list
     * then stays due.
     */
    suspend fun refresh(
        scope: LibraryListScope,
        provider: MediaProvider,
        isCurrent: () -> Boolean,
        onHeartsSaved: suspend (FavoriteChanges) -> Unit,
        onPageSaved: suspend (seen: Int) -> Unit,
    ): LibraryListRefreshResult? = when (scope.kind) {
        LibraryListKind.Albums -> refresh(
            scope, provider, isCurrent, onHeartsSaved, onPageSaved, FavoriteKind.Album, provider::albumsPage, lists::saveAlbums,
        ) { it.serverHeart() }
        LibraryListKind.Artists -> refresh(
            scope, provider, isCurrent, onHeartsSaved, onPageSaved, FavoriteKind.Artist, provider::artistsPage, lists::saveArtists,
        ) { it.serverHeart() }
    }

    private suspend fun <T> refresh(
        scope: LibraryListScope,
        provider: MediaProvider,
        isCurrent: () -> Boolean,
        onHeartsSaved: suspend (FavoriteChanges) -> Unit,
        onPageSaved: suspend (seen: Int) -> Unit,
        favoriteKind: FavoriteKind,
        loadPage: suspend (MediaPageRequest) -> MediaPage<T>,
        savePage: suspend (LibraryListScope, List<T>) -> Set<String>,
        heartOf: (T) -> ServerHeart,
    ): LibraryListRefreshResult? {
        suspend fun mayGoOn(): Boolean {
            currentCoroutineContext().ensureActive()
            return isCurrent()
        }
        // Read before the first page, so that a scan during the refresh makes the list due again.
        val scanSignature = scanStatus(provider)?.signature
        // For every page, because a provider may answer later pages from what it read for the first one.
        val requestedAt = nowEpochMillis()
        val seen = mutableSetOf<String>()
        val addedIds = mutableSetOf<String>()
        var before: LibraryListState? = null
        // Not only different items: one that moved to the next page, or that the server lists twice, is in the total too.
        var received = 0
        var reportedTotal = 0
        var request: MediaPageRequest? = MediaPageRequest(limit = MaximumMediaPageSize)
        while (request != null) {
            if (!mayGoOn()) return null
            val page = loadPage(request)
            if (!mayGoOn()) return null
            request = page.nextRequest
            val hearts = page.items.map(heartOf)
            val hasNewItems = seen.addAll(hearts.map { it.id })
            received += page.items.size
            reportedTotal = page.totalItemCount ?: reportedTotal
            // An item added meanwhile can move a known one to the last page. A full page that only repeats others, or an
            // end before the total that the server reported, would make the rest of the list look deleted.
            val isShortLastPage = request == null && page.items.size < MaximumMediaPageSize
            check(hasNewItems || isShortLastPage) { "Library paging did not advance" }
            check(request != null || received >= reportedTotal) { "Library paging ended early" }
            // Only now, so that a server that does not answer leaves no list that has begun.
            if (before == null) before = lists.beginRefresh(scope) ?: return null
            addedIds += savePage(scope, page.items)
            saveAndHandOut(onHeartsSaved) {
                favorites.saveServerHearts(scope.sourceId, favoriteKind, scope.catalogKey, hearts, requestedAt)
            }
            if (!mayGoOn()) return null
            onPageSaved(seen.size)
        }
        if (!mayGoOn()) return null
        val finished = lists.finishRefresh(scope, seen, LibraryListState(seen.size, nowEpochMillis(), scanSignature))
        if (!finished) return null
        val wasWhole = before?.refreshedAtEpochMillis != null
        return LibraryListRefreshResult(seen.size, if (wasWhole) addedIds else emptySet())
    }

    /** Null when the server has none or does not answer. */
    private suspend fun scanStatus(provider: MediaProvider): LibraryScanStatus? = try {
        provider.libraryScanStatus()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        NaviampLog.warn(
            "library.scanStatus.failed", "code" to NaviampLogField.Code(NaviampDiagnosticCode.LibraryScanStatusFailed), throwable = failure,
        )
        null
    }
}

private const val ShortestTimeBetweenRefreshes = 60 * 60 * 1_000L
private const val LongestTimeBetweenRefreshes = 24 * ShortestTimeBetweenRefreshes
