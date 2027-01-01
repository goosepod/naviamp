package app.naviamp.presentation

import app.naviamp.domain.diagnostics.NaviampLog as catalogLog
import app.naviamp.domain.diagnostics.NaviampLogField as Field
import app.naviamp.domain.Album
import app.naviamp.domain.home.withFavoritesFrom
import app.naviamp.domain.library.AlbumLibraryIndex
import app.naviamp.domain.library.orderAlbumCatalog
import app.naviamp.domain.library.syncLibraryIndexAndMarkScanChecked
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.LibraryAlbumSortOrder
import app.naviamp.domain.provider.MediaPageRequest
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.AlphabeticalLibraryKind
import app.naviamp.domain.provider.MediaSearchResults
import app.naviamp.domain.provider.MaximumMediaPageSize
import app.naviamp.domain.provider.SearchStatus
import app.naviamp.ui.NaviampLibraryStatus
import app.naviamp.domain.provider.normalizedSearchQuery
import app.naviamp.domain.provider.searchResultsUpdate
import app.naviamp.domain.cache.LocalLibraryIndexRepository
import app.naviamp.domain.Artist
import app.naviamp.ui.NaviampLibrarySyncStatusUi
import app.naviamp.ui.NaviampLibraryCatalogUi
import app.naviamp.ui.NaviampLibraryView
import app.naviamp.ui.NaviampSearchScreenUi
import app.naviamp.ui.SharedSearchResultsUi
import app.naviamp.ui.toSharedMediaItemUi
import app.naviamp.ui.toSharedSearchResultsUi
import app.naviamp.ui.toSharedTrackRowUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Owns Search and Library state, provider transactions, paging, and stale-result rejection. */
class NaviampCoreCatalogController(
    private val stateStore: NaviampCoreStateStore,
    private val providerSource: NaviampCoreMediaProviderSource,
    private val libraryPageSize: Int = 50,
    private val libraryGenreRefresh: NaviampCoreLibraryGenreRefreshPort = NaviampCoreLibraryGenreRefreshPort { },
    private val libraryIndex: LocalLibraryIndexRepository? = null,
    private val mediaRegistry: NaviampCoreMediaRegistry = NaviampCoreMediaRegistry(),
    private val albumIndex: AlbumLibraryIndex? = null,
    private val onLibraryAlbumSortOrderChanged: (LibraryAlbumSortOrder) -> Unit = {},
) : NaviampCoreCommandController {
    init {
        val order = stateStore.state.value.shell.general.interfaceSettings.libraryAlbumSortOrder
        updateLibraryCatalog(NaviampLibraryView.Albums) { it.copy(albumSortOrder = order) }
    }

    private val fullIndexRefreshMutex = Mutex()
    private val mutableLibrarySyncs = MutableStateFlow(0)
    /** How many refreshes of the saved library are running. One can run inside another. */
    val librarySyncs: StateFlow<Int> = mutableLibrarySyncs.asStateFlow()
    private var searchGeneration = 0L
    private data class LibraryBrowseSnapshot(
        val catalog: NaviampLibraryCatalogUi,
        val nextRequest: MediaPageRequest?,
        val sourceKey: Pair<String, String>?,
        val loadedSource: Pair<String, String>?,
        val media: MediaSearchResults,
    )
    private data class LibraryLoadState(
        var generation: Long = 0L,
        var nextRequest: MediaPageRequest? = null,
        var loadingGeneration: Long? = null,
        var loadedSource: Pair<String, String>? = null,
        var completeAlbumCatalog: Boolean = false,
        var completeArtistCatalog: Boolean = false,
        var browseSnapshot: LibraryBrowseSnapshot? = null,
    )

    private val libraryLoads = NaviampLibraryView.entries.associateWith {
        LibraryLoadState(nextRequest = MediaPageRequest(limit = libraryPageSize))
    }
    private var jumpGeneration = 0L
    private var refreshGeneration = 0L
    private var addedItemsGeneration = 0L
    private val explicitRefreshes = mutableMapOf<NaviampLibraryView, Long>()

    override fun dispatch(command: NaviampCoreCommand): NaviampCoreImmediateCommandResult = when (command) {
        is NaviampCoreCommand.Search.ChangeQuery -> {
            updateSearchQuery(command.query)
            NaviampCoreImmediateCommandResult.Deferred
        }
        NaviampCoreCommand.Search.Clear -> handled(::clearSearch)
        NaviampCoreCommand.Search.Submit -> NaviampCoreImmediateCommandResult.Deferred
        is NaviampCoreCommand.Library.ChangeView -> {
            selectLibraryView(command.view)
            NaviampCoreImmediateCommandResult.Deferred
        }
        is NaviampCoreCommand.Library.ChangeQuery -> {
            updateLibraryQuery(command.query)
            NaviampCoreImmediateCommandResult.Deferred
        }
        is NaviampCoreCommand.Library.JumpToLetter -> NaviampCoreImmediateCommandResult.Deferred
        is NaviampCoreCommand.Library.AcknowledgeAddedItems -> handled {
            acknowledgeAddedItems(command.view, command.generation)
        }
        is NaviampCoreCommand.Library.MarkAddedItemsSeen -> handled {
            markAddedItemsSeen(command.view, command.ids)
        }
        is NaviampCoreCommand.Library.ChangeAlbumSortOrder -> handled {
            changeAlbumSortOrder(command.order)
        }
        NaviampCoreCommand.Library.Refresh,
        NaviampCoreCommand.Library.LoadMore,
        -> NaviampCoreImmediateCommandResult.Deferred
        else -> NaviampCoreImmediateCommandResult.Unhandled
    }

    override suspend fun execute(command: NaviampCoreCommand): NaviampCoreCommandResult? {
        when (command) {
            NaviampCoreCommand.Search.Submit,
            is NaviampCoreCommand.Search.ChangeQuery,
            -> search()
            is NaviampCoreCommand.Library.ChangeView -> {
                val provider = providerSource.current()
                val library = stateStore.state.value.shell.library
                if (library.selectedView == command.view) {
                    val catalog = library.catalog(command.view)
                    val loaded = libraryLoads.getValue(command.view).loadedSource ==
                        provider?.let { it.id.value to it.cacheNamespace }
                    if (catalog.query.isNotBlank()) {
                        if (!loaded) searchLibrary(catalog.query)
                    } else if (!loaded || command.view == NaviampLibraryView.Albums && albumIndex != null) {
                        refreshLibrary(command.view)
                    }
                }
            }
            is NaviampCoreCommand.Library.ChangeQuery -> {
                searchLibrary(command.query)
            }
            NaviampCoreCommand.Library.Refresh -> refreshLibraryExplicitly()
            NaviampCoreCommand.Library.LoadMore -> loadMoreLibrary()
            is NaviampCoreCommand.Library.JumpToLetter -> jumpToLetter(command.letter)
            is NaviampCoreCommand.Library.ChangeAlbumSortOrder -> Unit
            else -> return null
        }
        return NaviampCoreCommandResult.Completed
    }

    private suspend fun search() {
        val generation = ++searchGeneration
        val query = stateStore.state.value.shell.search.query
        val normalized = normalizedSearchQuery(query)
        val provider = providerSource.current()
        if (normalized == null) {
            publishSearch(MediaSearchResults(), status = null, searching = false, provider = provider)
            return
        }
        if (provider == null) {
            publishSearch(MediaSearchResults(), SearchStatus.Disconnected, searching = false, provider = null)
            return
        }
        updateSearchState { it.copy(searching = true, status = SearchStatus.Searching) }
        val update = searchResultsUpdate(normalized) { searchQuery, limit ->
            provider.search(searchQuery, limit)
        }
        if (generation != searchGeneration || !providerSource.isCurrent(provider)) return
        publishSearch(update.results, update.status, searching = false, provider = provider)
    }

    private suspend fun refreshLibraryExplicitly() {
        val view = stateStore.state.value.shell.library.selectedView
        val provider = providerSource.current()
        val sourceId = activeLibrarySourceId()
        val query = stateStore.state.value.shell.library.catalog(view).query
        val expectedLoadGeneration = libraryLoads.getValue(view).generation + 1
        val generation = ++refreshGeneration
        explicitRefreshes[view] = generation
        refreshLibrary(view, forceRefresh = true)
        val refreshed = stateStore.state.value.shell.library.catalog(view)
        if (query.isNotBlank() && refreshed.query == query && !refreshed.searching &&
            stateStore.state.value.shell.library.selectedView == view &&
            libraryLoads.getValue(view).generation == expectedLoadGeneration &&
            !refreshed.syncStatus.isSyncing && refreshed.syncStatus.message == null &&
            !refreshed.syncStatus.albumIndexFailed && activeLibrarySourceId() == sourceId &&
            isSameProvider(provider)) {
            // Explicit refresh replaces the browse snapshot too; clearing must not revive old data.
            libraryLoads.getValue(view).browseSnapshot = captureBrowseSnapshot(view)
            searchLibrary(query)
        }
        // Publish after the replacement data so keyed lists cannot anchor to an old first item.
        if (explicitRefreshes[view] == generation && activeLibrarySourceId() == sourceId &&
            isSameProvider(provider)
        ) {
            updateLibraryCatalog(view) { it.copy(refreshGeneration = generation) }
        }
    }

    /** Ids shown from a complete catalog; a first load or a paged list cannot tell new from unloaded. */
    private fun completeBrowseIds(view: NaviampLibraryView, complete: Boolean): Set<String>? =
        stateStore.state.value.shell.library.catalog(view)
            .takeIf { complete && it.query.isBlank() && it.items.isNotEmpty() }
            ?.items?.mapTo(mutableSetOf()) { it.id }

    /**
     * Automatic syncs report additions too, since they otherwise arrive silently off-screen.
     * Additions not yet acknowledged stay in the report so a later sync cannot hide them.
     */
    private fun publishAddedItems(view: NaviampLibraryView, before: Set<String>?) {
        if (before == null) return
        val catalog = stateStore.state.value.shell.library.catalog(view)
        if (catalog.query.isNotBlank()) return
        val current = catalog.items.map { it.id }
        val added = current.filterNot(before::contains)
        if (added.isEmpty()) return
        val unseen = catalog.addedItemIds.toSet()
        val report = current.filter { it in unseen || it !in before }
        val generation = ++addedItemsGeneration
        updateLibraryCatalog(view) { it.copy(addedItemIds = report, addedItemsGeneration = generation) }
    }

    /** A newer report still holds additions the viewer has not seen, so only its own generation clears. */
    private fun acknowledgeAddedItems(view: NaviampLibraryView, generation: Long) {
        updateLibraryCatalog(view) {
            if (it.addedItemsGeneration == generation) it.copy(addedItemIds = emptyList()) else it
        }
    }

    /** Additions leave the report as they are seen, so the notice counts only what is still unseen. */
    private fun markAddedItemsSeen(view: NaviampLibraryView, ids: Set<String>) {
        updateLibraryCatalog(view) { catalog ->
            val unseen = catalog.addedItemIds.filterNot(ids::contains)
            if (unseen.size == catalog.addedItemIds.size) catalog else catalog.copy(addedItemIds = unseen)
        }
    }

    /** Decorators are recreated per lookup, so compare the server and library identity. */
    private fun isSameProvider(provider: MediaProvider?): Boolean =
        if (provider == null) providerSource.current() == null else providerSource.isCurrent(provider)

    private suspend fun refreshLibrary(
        view: NaviampLibraryView = stateStore.state.value.shell.library.selectedView,
        forceRefresh: Boolean = false,
    ) {
        if (view == NaviampLibraryView.Artists && libraryIndex != null &&
            (forceRefresh || stateStore.state.value.shell.library.artists.query.isBlank()) &&
            activeLibrarySourceId() != null && providerSource.current() != null
        ) {
            librarySync { refreshArtistIndex() }
            return
        }
        if (view == NaviampLibraryView.Albums && albumIndex != null) {
            librarySync { refreshAlbumIndex(forceRefresh) }
            return
        }
        val load = libraryLoads.getValue(view)
        val generation = ++load.generation
        load.loadedSource = null
        load.completeArtistCatalog = false
        updateLibraryCatalog(view) { it.copy(pendingJump = null) }
        val request = MediaPageRequest(limit = libraryPageSize)
        load.nextRequest = request
        loadLibraryPage(view, request, replace = true, generation = generation,
            queryOverride = if (forceRefresh) "" else null)
    }

    private suspend fun refreshAlbumIndex(force: Boolean) {
        if (app.naviamp.domain.diagnostics.NaviampFaultInjection.consume(
                app.naviamp.domain.diagnostics.NaviampFault.AlbumCatalogLoad,
            )
        ) {
            throw IllegalStateException("Injected Albums fault")
        }
        val index = albumIndex ?: return
        val provider = providerSource.current() ?: return
        val view = NaviampLibraryView.Albums
        val load = libraryLoads.getValue(view)
        if (!force && load.loadingGeneration == load.generation) return
        val generation = ++load.generation
        val sourceKey = provider.id.value to provider.cacheNamespace
        val scope = index.scope(provider)
        fun current() = isCurrentLibraryLoad(load, generation, sourceKey)
        fun publish(albums: List<Album>) {
            val ordered = orderAlbumCatalog(albums, currentAlbumSortOrder())
            mediaRegistry.updateLibraryAlbums(ordered, replace = true)
            val items = ordered.map { album -> album.toSharedMediaItemUi(
                coverArtUrl = { id -> id?.let(provider::coverArtUrl) },
                canFavorite = provider.capabilities.supportsAlbumFavorites,
            ) }
            updateLibraryCatalog(view) { it.copy(items = items, resultsQuery = null, searching = false,
                albumSortOrder = currentAlbumSortOrder()) }
        }
        val cached = index.snapshot(scope)
        load.completeAlbumCatalog = cached != null
        if (cached != null) publish(cached.albums)
        load.nextRequest = null
        load.loadedSource = sourceKey
        if (!force && cached != null && index.isFresh(cached)) {
            updateLibraryCatalog(view) { it.copy(syncStatus = NaviampLibrarySyncStatusUi()) }
            return
        }
        load.loadingGeneration = generation
        updateLibraryCatalog(view) { it.copy(syncStatus = NaviampLibrarySyncStatusUi(isSyncing = true, albumIndexCount = 0)) }
        try {
            val refreshed = index.refresh(scope, provider, ::current) { partial ->
                if (cached == null) publish(partial)
                updateLibraryCatalog(view) { it.copy(syncStatus = NaviampLibrarySyncStatusUi(
                    isSyncing = true, albumIndexCount = partial.size,
                )) }
            } ?: return
            if (!current()) return
            val before = completeBrowseIds(view, load.completeAlbumCatalog)
            publish(refreshed.albums)
            catalogLog.info("library.albumIndex.loaded", "count" to Field.Count(refreshed.albums.size.toLong()))
            publishAddedItems(view, before)
            load.completeAlbumCatalog = true
            updateLibraryCatalog(view) { it.copy(syncStatus = NaviampLibrarySyncStatusUi()) }
            stateStore.state.value.shell.library.albums.pendingJump?.let { letter ->
                if (stateStore.state.value.shell.library.selectedView == view) publishLibraryJump(letter)
            }
        } catch (cause: CancellationException) {
            throw cause
        } catch (failure: Exception) {
            catalogLog.warn(
                "library.albumIndex.failed",
                "code" to Field.Code(app.naviamp.domain.diagnostics.NaviampDiagnosticCode.AlbumIndexRefreshFailed),
                throwable = failure,
            )
            if (current()) updateLibraryCatalog(view) { it.copy(
                syncStatus = NaviampLibrarySyncStatusUi(albumIndexFailed = true),
            ) }
        } finally {
            if (current()) {
                load.loadingGeneration = null
                updateLibraryCatalog(view) { it.copy(pendingJump = null, syncStatus = it.syncStatus.copy(isSyncing = false, albumIndexCount = null)) }
            }
        }
    }

    fun resetForSourceChange() {
        explicitRefreshes.clear()
        clearSearch()
        jumpGeneration++
        libraryLoads.values.forEach {
            it.generation++
            it.loadedSource = null
            it.loadingGeneration = null
            it.completeAlbumCatalog = false
            it.completeArtistCatalog = false
            it.browseSnapshot = null
            it.nextRequest = MediaPageRequest(limit = libraryPageSize)
        }
        stateStore.updateShell {
            it.copy(library = app.naviamp.ui.NaviampLibraryScreenUi(
                selectedView = it.library.selectedView,
                albums = NaviampLibraryCatalogUi(albumSortOrder = currentAlbumSortOrder()),
            ))
        }
        mediaRegistry.updateLibraryArtists(emptyList(), true)
        mediaRegistry.updateLibraryAlbums(emptyList(), true)
        mediaRegistry.updateLibraryTracks(emptyList(), true)
    }

    private suspend fun fullIndexRefresh(refresh: suspend () -> Unit) =
        librarySync { fullIndexRefreshMutex.withLock { refresh() } }

    private suspend fun librarySync(sync: suspend () -> Unit) {
        mutableLibrarySyncs.update { it + 1 }
        try {
            sync()
        } finally {
            mutableLibrarySyncs.update { it - 1 }
        }
    }

    /** Keep metadata/database work off the render thread; the editor owns cancellation. */
    suspend fun syncSmartPlaylistPreview(onProgress: suspend (app.naviamp.domain.library.LibrarySyncProgress) -> Unit) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            fullIndexRefresh {
                val provider = providerSource.current() ?: throw IllegalStateException(NoLibraryConnection)
                val sourceId = activeLibrarySourceId() ?: throw IllegalStateException(NoLibraryConnection)
                val repository = checkNotNull(libraryIndex)
                app.naviamp.domain.library.syncSmartPlaylistPreviewTracks(sourceId, provider, repository) { progress ->
                    if (!providerSource.isCurrent(provider) || activeLibrarySourceId() != sourceId) {
                        throw CancellationException("Library source changed during preview sync")
                    }
                    onProgress(progress)
                    if (!providerSource.isCurrent(provider) || activeLibrarySourceId() != sourceId) {
                        throw CancellationException("Library source changed during preview sync")
                    }
                }
            }
        }

    /** Explicit local-data refresh, including the tracks consumed by smart-playlist previews. */
    suspend fun refreshLocalLibraryIndex() = fullIndexRefresh {
        val repository = libraryIndex
        if (repository == null) {
            refreshAfterConnection()
            return@fullIndexRefresh
        }
        val provider = providerSource.current() ?: throw IllegalStateException(NoLibraryConnection)
        val sourceId = activeLibrarySourceId() ?: throw IllegalStateException(NoLibraryConnection)
        fun requireCurrentSource() {
            if (!providerSource.isCurrent(provider) || activeLibrarySourceId() != sourceId) {
                throw CancellationException("Library source changed during index refresh")
            }
        }
        syncLibraryIndexAndMarkScanChecked(
            sourceId = sourceId,
            provider = provider,
            libraryIndexRepository = repository,
            artistLimit = Int.MAX_VALUE,
            albumPageSize = MaximumMediaPageSize,
            includeAlbumTracks = true,
            onProgress = { requireCurrentSource() },
        )
        requireCurrentSource()
        refreshAfterConnection()
    }

    suspend fun refreshAfterConnection() {
        resetForSourceChange()
        val provider = providerSource.current()
        val sourceId = activeLibrarySourceId()
        val repository = libraryIndex
        if (provider == null || sourceId == null || repository == null ||
            stateStore.state.value.shell.library.selectedView != NaviampLibraryView.Artists
        ) {
            refreshLibrary()
            return
        }
        val cached = repository.librarySnapshot(sourceId, limit = Long.MAX_VALUE).artists
        if (cached.isEmpty()) {
            refreshLibrary()
            return
        }
        val load = libraryLoads.getValue(NaviampLibraryView.Artists)
        val generation = load.generation
        val sourceKey = provider.id.value to provider.cacheNamespace
        // The saved artist index has no favorite state; without it a favorite would look like none.
        val favorites = runCatching { repository.locallyKnownFavoriteArtists(sourceId, Long.MAX_VALUE) }
            .getOrDefault(emptyList())
        publishLibraryArtists(cached.withFavoritesFrom(favorites), provider)
        load.nextRequest = null
        load.loadedSource = sourceKey
        val scan = try {
            provider.libraryScanStatus()
        } catch (cause: CancellationException) {
            throw cause
        } catch (failure: Exception) {
            catalogLog.warn(
                "library.scanStatus.failed",
                "code" to Field.Code(app.naviamp.domain.diagnostics.NaviampDiagnosticCode.LibraryScanStatusFailed),
                throwable = failure,
            )
            null
        }
        if (!isCurrentLibraryLoad(load, generation, sourceKey) || sourceId != activeLibrarySourceId()) return
        val scanSignature = scan?.signature
        val previousSignature = repository.mediaSource(sourceId)?.lastLibraryScanSignature
        when {
            scan?.scanning == true -> publishLibraryStatus(
                NaviampLibraryView.Artists,
                NaviampLibraryStatus.Scanning,
                loading = false,
            )
            scanSignature != null && previousSignature == null -> {
                repository.markLibraryScanChecked(sourceId, scanSignature)
                publishLibraryStatus(NaviampLibraryView.Artists, null, loading = false)
            }
            scanSignature == null || scanSignature == previousSignature ->
                publishLibraryStatus(NaviampLibraryView.Artists, null, loading = false)
            else -> refreshLibrary()
        }
    }

    private fun activeLibrarySourceId(): String? =
        stateStore.state.value.shell.connectionSettings.currentSourceId

    private suspend fun refreshArtistIndex() {
        val provider = providerSource.current() ?: return
        val sourceId = activeLibrarySourceId() ?: return
        val repository = libraryIndex ?: return
        val view = NaviampLibraryView.Artists
        val load = libraryLoads.getValue(view)
        val generation = ++load.generation
        val sourceKey = provider.id.value to provider.cacheNamespace
        fun current() = isCurrentLibraryLoad(load, generation, sourceKey) && sourceId == activeLibrarySourceId()
        load.loadingGeneration = generation
        publishLibraryStatus(view, NaviampLibraryStatus.Refreshing, loading = true)
        try {
            val artists = provider.loadCompleteArtistLibrary()
            if (!current()) return
            repository.replaceLibraryArtists(sourceId, artists)
            val before = completeBrowseIds(view, load.completeArtistCatalog)
            publishLibraryArtists(artists, provider)
            publishAddedItems(view, before)
            load.nextRequest = null
            load.loadedSource = sourceKey
            provider.libraryScanStatus()?.signature?.let { signature ->
                if (current()) repository.markLibraryScanChecked(sourceId, signature)
            }
            if (current()) runCatching { libraryGenreRefresh.refresh() }
        } catch (cause: CancellationException) {
            throw cause
        } catch (cause: Exception) {
            catalogLog.warn(
                "library.load.failed",
                "view" to Field.EnumName(view),
                "code" to Field.Code(app.naviamp.domain.diagnostics.NaviampDiagnosticCode.LibraryLoadFailed),
                throwable = cause,
            )
            if (current()) publishLibraryStatus(view, NaviampLibraryStatus.LoadFailed(cause.message), loading = false)
        } finally {
            if (current()) {
                load.loadingGeneration = null
                updateLibraryCatalog(view) { it.copy(syncStatus = it.syncStatus.copy(isSyncing = false)) }
            }
        }
    }

    private fun publishLibraryArtists(artists: List<Artist>, provider: MediaProvider) {
        libraryLoads.getValue(NaviampLibraryView.Artists).completeArtistCatalog = true
        mediaRegistry.updateLibraryArtists(artists, replace = true)
        val mapped = artists.map { artist -> artist.toSharedMediaItemUi(
            coverArtUrl = { id -> id?.let(provider::coverArtUrl) },
            canFavorite = provider.capabilities.supportsArtistFavorites,
        ) }
        updateLibraryCatalog(NaviampLibraryView.Artists) {
            it.copy(items = mapped, resultsQuery = null, syncStatus = NaviampLibrarySyncStatusUi())
        }
    }

    private suspend fun loadMoreLibrary() {
        val view = stateStore.state.value.shell.library.selectedView
        if (view == NaviampLibraryView.Albums && albumIndex != null &&
            stateStore.state.value.shell.library.albums.query.isBlank()) return
        val load = libraryLoads.getValue(view)
        val request = load.nextRequest ?: return
        val generation = load.generation
        if (load.loadingGeneration == generation) return
        loadLibraryPage(view, request, replace = request.offset == 0, generation = generation)
    }

    /** Query lookups never refresh the index, genres or the unfiltered browse catalog. */
    private suspend fun searchLibrary(query: String) {
        val library = stateStore.state.value.shell.library
        val view = library.selectedView
        if (query.isBlank() || library.catalog(view).query != query) return
        val load = libraryLoads.getValue(view)
        if (load.loadingGeneration == load.generation) return
        loadLibraryPage(view, MediaPageRequest(limit = libraryPageSize), replace = true,
            generation = load.generation)
    }

    private suspend fun loadLibraryPage(
        view: NaviampLibraryView,
        request: MediaPageRequest,
        replace: Boolean,
        generation: Long,
        queryOverride: String? = null,
    ): Boolean {
        val provider = providerSource.current()
        if (provider == null) {
            publishLibraryStatus(view, NaviampLibraryStatus.Disconnected, loading = false)
            return false
        }
        val load = libraryLoads.getValue(view)
        val sourceKey = provider.id.value to provider.cacheNamespace
        val query = queryOverride ?: stateStore.state.value.shell.library.catalog(view).query
        load.loadingGeneration = generation
        if (query.isBlank()) {
            publishLibraryStatus(view, NaviampLibraryStatus.Loading, loading = true)
        } else {
            updateLibraryCatalog(view) { it.copy(searching = true, syncStatus = NaviampLibrarySyncStatusUi()) }
        }
        val result = runCatching {
            when (view) {
                NaviampLibraryView.Artists -> {
                    val page = if (query.isBlank()) {
                        provider.artistsPage(request)
                    } else {
                        provider.searchArtistsPage(query.trim(), request)
                    }
                    if (!isCurrentLibraryLoad(load, generation, sourceKey)) return@runCatching false to null
                    mediaRegistry.updateLibraryArtists(page.items, replace)
                    val mapped = page.items.map { artist ->
                        artist.toSharedMediaItemUi(
                            coverArtUrl = { id -> id?.let { provider.coverArtUrl(it) } },
                            canFavorite = provider.capabilities.supportsArtistFavorites,
                        )
                    }
                    updateLibraryCatalog(view) { current ->
                        current.copy(items = mergeItems(current.items, mapped, replace), resultsQuery = query.takeIf { it.isNotBlank() },
                            searching = false, syncStatus = NaviampLibrarySyncStatusUi())
                    }
                    true to page.nextRequest
                }
                NaviampLibraryView.Albums -> {
                    val page = if (query.isBlank()) {
                        provider.albumsPage(request)
                    } else {
                        provider.searchAlbumsPage(query.trim(), request)
                    }
                    if (!isCurrentLibraryLoad(load, generation, sourceKey)) return@runCatching false to null
                    mediaRegistry.updateLibraryAlbums(page.items, replace)
                    val mapped = page.items.map { album ->
                        album.toSharedMediaItemUi(
                            coverArtUrl = { id -> id?.let { provider.coverArtUrl(it) } },
                            canFavorite = provider.capabilities.supportsAlbumFavorites,
                        )
                    }
                    updateLibraryCatalog(view) { current ->
                        current.copy(items = mergeItems(current.items, mapped, replace), resultsQuery = query.takeIf { it.isNotBlank() },
                            searching = false, syncStatus = NaviampLibrarySyncStatusUi())
                    }
                    true to page.nextRequest
                }
                NaviampLibraryView.Songs -> {
                    val page = if (query.isBlank()) {
                        provider.tracksPage(request)
                    } else {
                        provider.searchTracksPage(query.trim(), request)
                    }
                    if (!isCurrentLibraryLoad(load, generation, sourceKey)) return@runCatching false to null
                    val merged = if (replace) {
                        page.items
                    } else {
                        (mediaRegistry.libraryTracks + page.items).distinctBy { it.id }
                    }
                    val ordered = if (page.alphabeticallySortedByTitle) {
                        merged
                    } else {
                        merged.sortedWith(
                            compareBy<app.naviamp.domain.Track>(
                                { it.title.lowercase() },
                                { it.title },
                                { it.id.value },
                            ),
                        )
                    }
                    mediaRegistry.updateLibraryTracks(ordered, replace = true)
                    val mapped = ordered.map { track ->
                        track.toSharedTrackRowUi(coverArtUrl = { id -> id?.let { provider.coverArtUrl(it) } })
                    }
                    updateLibraryCatalog(view) { current ->
                        current.copy(tracks = mapped, resultsQuery = query.takeIf { it.isNotBlank() },
                            searching = false, syncStatus = NaviampLibrarySyncStatusUi())
                    }
                    true to page.nextRequest
                }
            }
        }.onSuccess { (accepted, nextRequest) ->
            if (accepted && view == NaviampLibraryView.Artists && replace && query.isBlank()) {
                // Keep the browsable library available when a provider's optional genre endpoint fails.
                runCatching { libraryGenreRefresh.refresh() }
            }
            if (accepted && isCurrentLibraryLoad(load, generation, sourceKey)) {
                if (replace && query.isBlank()) load.completeArtistCatalog = false
                load.nextRequest = nextRequest
                load.loadedSource = sourceKey
            }
        }.onFailure { cause ->
            if (cause is CancellationException) {
                if (isCurrentLibraryLoad(load, generation, sourceKey)) {
                    load.loadingGeneration = null
                    publishLibraryStatus(view, null, loading = false)
                }
                throw cause
            }
            if (isCurrentLibraryLoad(load, generation, sourceKey)) {
                publishLibraryStatus(view, NaviampLibraryStatus.LoadFailed(cause.message), loading = false)
            }
        }
        if (generation == load.generation) {
            load.loadingGeneration = null
            val currentStatus = stateStore.state.value.shell.library.catalog(view).syncStatus.message
            if (currentStatus == NaviampLibraryStatus.Loading) publishLibraryStatus(view, null, loading = false)
        }
        return result.getOrNull()?.first == true && isCurrentLibraryLoad(load, generation, sourceKey)
    }

    private fun updateSearchQuery(query: String) {
        updateSearchState { it.copy(query = query) }
    }

    private fun clearSearch() {
        searchGeneration += 1
        mediaRegistry.updateSearch(MediaSearchResults())
        updateSearchState { NaviampSearchScreenUi() }
    }

    private fun publishSearch(
        results: MediaSearchResults,
        status: SearchStatus?,
        searching: Boolean,
        provider: MediaProvider?,
    ) {
        mediaRegistry.updateSearch(results)
        val mapped = provider?.let { active ->
            results.toSharedSearchResultsUi(
                coverArtUrl = { id -> id?.let(active::coverArtUrl) },
                canFavoriteArtists = active.capabilities.supportsArtistFavorites,
                canFavoriteAlbums = active.capabilities.supportsAlbumFavorites,
            )
        } ?: SharedSearchResultsUi()
        updateSearchState { current ->
            current.copy(results = mapped, status = status, searching = searching)
        }
    }

    private fun updateSearchState(transform: (NaviampSearchScreenUi) -> NaviampSearchScreenUi) {
        stateStore.updateShell { shell -> shell.copy(search = transform(shell.search)) }
    }

    private fun updateLibraryQuery(query: String) {
        val view = stateStore.state.value.shell.library.selectedView
        val catalog = stateStore.state.value.shell.library.catalog(view)
        if (catalog.query == query) return
        if (catalog.query.isBlank() && query.isBlank()) {
            updateLibraryCatalog(view) { it.copy(query = query) }
            return
        }
        val load = libraryLoads.getValue(view)
        val sourceKey = providerSource.current()?.let { it.id.value to it.cacheNamespace }
        if (catalog.query.isBlank() && query.isNotBlank()) {
            load.browseSnapshot = captureBrowseSnapshot(view)
        }
        load.generation += 1
        load.loadingGeneration = null
        if (query.isBlank()) {
            val snapshot = load.browseSnapshot
            load.browseSnapshot = null
            if (snapshot != null && snapshot.sourceKey == sourceKey) {
                load.nextRequest = snapshot.nextRequest
                load.loadedSource = snapshot.loadedSource
                when (view) {
                    NaviampLibraryView.Artists -> mediaRegistry.updateLibraryArtists(snapshot.media.artists, true)
                    NaviampLibraryView.Albums -> mediaRegistry.updateLibraryAlbums(snapshot.media.albums, true)
                    NaviampLibraryView.Songs -> mediaRegistry.updateLibraryTracks(snapshot.media.tracks, true)
                }
                updateLibraryCatalog(view) { snapshot.catalog.copy(query = query,
                    refreshGeneration = it.refreshGeneration, addedItemIds = it.addedItemIds,
                    addedItemsGeneration = it.addedItemsGeneration) }
                return
            }
        }
        load.nextRequest = MediaPageRequest(limit = libraryPageSize)
        load.loadedSource = null
        updateLibraryCatalog(view) { it.copy(query = query, pendingJump = null, jumpFailed = false,
            searching = query.isNotBlank(), syncStatus = NaviampLibrarySyncStatusUi()) }
    }

    private fun captureBrowseSnapshot(view: NaviampLibraryView): LibraryBrowseSnapshot {
        val load = libraryLoads.getValue(view)
        return LibraryBrowseSnapshot(
            catalog = stateStore.state.value.shell.library.catalog(view).copy(query = "", pendingJump = null,
                resultsQuery = null, searching = false, syncStatus = NaviampLibrarySyncStatusUi()),
            nextRequest = load.nextRequest,
            sourceKey = providerSource.current()?.let { it.id.value to it.cacheNamespace },
            loadedSource = load.loadedSource,
            media = MediaSearchResults(artists = mediaRegistry.libraryArtists,
                albums = mediaRegistry.libraryAlbums, tracks = mediaRegistry.libraryTracks),
        )
    }

    private fun selectLibraryView(view: NaviampLibraryView) {
        val previous = stateStore.state.value.shell.library.selectedView
        if (previous == view) return
        val load = libraryLoads.getValue(previous)
        if (stateStore.state.value.shell.library.catalog(previous).searching) load.loadedSource = null
        load.generation += 1
        updateLibraryCatalog(previous) { it.copy(pendingJump = null, searching = false) }
        stateStore.updateShell { shell -> shell.copy(library = shell.library.copy(selectedView = view)) }
        catalogLog.info("library.view", "view" to Field.EnumName(view))
    }

    private fun currentAlbumSortOrder(): LibraryAlbumSortOrder =
        stateStore.state.value.shell.general.interfaceSettings.libraryAlbumSortOrder

    private fun changeAlbumSortOrder(order: LibraryAlbumSortOrder) {
        if (currentAlbumSortOrder() == order) return
        val current = stateStore.state.value.shell.general.interfaceSettings
        interfaceSettingsChanged(current.copy(libraryAlbumSortOrder = order))
        onLibraryAlbumSortOrderChanged(order)
    }

    fun interfaceSettingsChanged(settings: InterfaceSettings) {
        stateStore.updateShell { shell ->
            shell.copy(
                general = shell.general.copy(interfaceSettings = settings),
                library = shell.library.copy(
                    albums = shell.library.albums.copy(albumSortOrder = settings.libraryAlbumSortOrder),
                ),
            )
        }
        val provider = providerSource.current() ?: return
        val albums = mediaRegistry.libraryAlbums
        if (albums.isEmpty()) return
        val ordered = orderAlbumCatalog(albums, settings.libraryAlbumSortOrder)
        mediaRegistry.updateLibraryAlbums(ordered, replace = true)
        updateLibraryCatalog(NaviampLibraryView.Albums) { catalog ->
            catalog.copy(items = ordered.map { album ->
                album.toSharedMediaItemUi(
                    coverArtUrl = { id -> id?.let(provider::coverArtUrl) },
                    canFavorite = provider.capabilities.supportsAlbumFavorites,
                )
            })
        }
    }

    private fun publishLibraryStatus(view: NaviampLibraryView, message: NaviampLibraryStatus?, loading: Boolean) {
        updateLibraryCatalog(view) { catalog ->
            catalog.copy(searching = false, syncStatus = NaviampLibrarySyncStatusUi(message = message, isSyncing = loading))
        }
    }

    private fun updateLibraryCatalog(
        view: NaviampLibraryView,
        transform: (NaviampLibraryCatalogUi) -> NaviampLibraryCatalogUi,
    ) {
        stateStore.updateShell { shell ->
            val library = shell.library
            shell.copy(
                library = when (view) {
                    NaviampLibraryView.Artists -> library.copy(artists = transform(library.artists))
                    NaviampLibraryView.Albums -> library.copy(albums = transform(library.albums))
                    NaviampLibraryView.Songs -> library.copy(songs = transform(library.songs))
                },
            )
        }
    }

    private fun mergeItems(
        current: List<app.naviamp.ui.SharedMediaItemUi>,
        incoming: List<app.naviamp.ui.SharedMediaItemUi>,
        replace: Boolean,
    ) = if (replace) incoming else (current + incoming).distinctBy { it.id }

    private fun isCurrentLibraryLoad(
        load: LibraryLoadState,
        generation: Long,
        sourceKey: Pair<String, String>,
    ): Boolean {
        val currentProvider = providerSource.current()
        return generation == load.generation &&
            currentProvider?.let { it.id.value to it.cacheNamespace } == sourceKey
    }

    private fun publishLibraryJump(letter: Char) {
        stateStore.update { state ->
            state.copy(
                shell = state.shell.copy(
                    library = state.shell.library.copy(
                        jumpRequest = app.naviamp.ui.NaviampLibraryJumpUi(
                            state.shell.library.selectedView,
                            letter.uppercaseChar(),
                            ++jumpGeneration,
                        ),
                    ),
                ),
            )
        }
    }

    private suspend fun jumpToLetter(letter: Char) {
        val normalized = letter.uppercaseChar()
        val library = stateStore.state.value.shell.library
        val view = library.selectedView
        val query = library.catalog(view).query
        if (view == NaviampLibraryView.Albums && albumIndex != null && query.isBlank()) {
            if (currentAlbumSortOrder() != LibraryAlbumSortOrder.Title) return
            val load = libraryLoads.getValue(view)
            if (load.loadingGeneration == load.generation && !load.completeAlbumCatalog) {
                updateLibraryCatalog(view) { it.copy(pendingJump = normalized) }
            } else {
                publishLibraryJump(normalized)
            }
            return
        }
        val provider = providerSource.current() ?: return
        val sourceKey = provider.id.value to provider.cacheNamespace
        val load = libraryLoads.getValue(view)
        if (library.catalog(view).pendingJump == normalized) return
        val generation = ++load.generation
        updateLibraryCatalog(view) { it.copy(pendingJump = normalized, jumpFailed = false) }
        fun current() = isCurrentLibraryLoad(load, generation, sourceKey) &&
            stateStore.state.value.shell.library.selectedView == view &&
            stateStore.state.value.shell.library.catalog(view).query == query
        try {
            if (query.isBlank()) {
                val kind = when (view) {
                    NaviampLibraryView.Artists -> null
                    NaviampLibraryView.Albums -> AlphabeticalLibraryKind.Albums
                    NaviampLibraryView.Songs -> AlphabeticalLibraryKind.Tracks
                }
                val offset = if (normalized != '#' && kind != null) {
                    provider.alphabeticalLibraryOffset(kind, normalized)
                } else null
                if (!current()) return
                val first = MediaPageRequest(offset = offset ?: 0, limit = libraryPageSize)
                load.nextRequest = first
                if (!loadLibraryPage(view, first, replace = true, generation = generation) || !current()) return
                if (offset == null && normalized != '#') {
                    var remainingPages = 1_000
                    while (current() && remainingPages-- > 0) {
                        val catalog = stateStore.state.value.shell.library.catalog(view)
                        // Providers may ignore articles or use sort tags ("The Aquabats" sorts
                        // under A). A displayed title beyond the requested letter does not prove
                        // that its server-sorted range has been reached.
                        val titles = if (view == NaviampLibraryView.Songs) {
                            catalog.tracks.map { it.title }
                        } else {
                            catalog.items.map { it.title }
                        }
                        if (titles.any { app.naviamp.domain.library.libraryTitleLetter(it) == normalized }) break
                        val next = load.nextRequest ?: break
                        if (!loadLibraryPage(view, next, replace = false, generation = generation)) return
                        if (load.nextRequest == next) return
                    }
                }
            }
            if (current()) publishLibraryJump(normalized)
        } catch (cause: CancellationException) {
            throw cause
        } catch (_: Exception) {
            if (current()) updateLibraryCatalog(view) { it.copy(jumpFailed = true) }
        } finally {
            if (generation == load.generation) updateLibraryCatalog(view) { it.copy(pendingJump = null) }
        }
    }
    private inline fun handled(action: () -> Unit): NaviampCoreImmediateCommandResult {
        action()
        return NaviampCoreImmediateCommandResult.Handled()
    }
}

internal suspend fun MediaProvider.loadCompleteArtistLibrary(
    maximumArtists: Int = MaximumCachedLibraryArtists,
    pageSize: Int = MaximumMediaPageSize,
): List<Artist> {
    require(maximumArtists > 0) { "The maximum artist count must be positive." }
    require(pageSize in 1..MaximumMediaPageSize) { "The artist page size is invalid." }
    val artists = mutableListOf<Artist>()
    val seenRequests = mutableSetOf<MediaPageRequest>()
    var request: MediaPageRequest? = MediaPageRequest(
        limit = minOf(pageSize, maximumArtists),
    )
    while (request != null) {
        check(seenRequests.add(request)) { "Provider artist paging did not advance." }
        val page = artistsPage(request)
        require(page.offset == request.offset && page.limit == request.limit) {
            "Provider artist page metadata must match the requested offset and limit."
        }
        require(page.items.size <= request.limit) {
            "Provider artist page returned more items than requested."
        }
        check(artists.size + page.items.size <= maximumArtists) {
            "The artist library exceeds the supported refresh limit of $maximumArtists."
        }
        artists += page.items
        request = page.nextRequest
        if (request != null) {
            check(page.items.isNotEmpty()) { "Provider artist paging returned an empty continuing page." }
            val remaining = maximumArtists - artists.size
            check(remaining > 0) {
                "The artist library exceeds the supported refresh limit of $maximumArtists."
            }
            request = request.copy(limit = minOf(request.limit, remaining))
        }
    }
    return artists.distinctBy { it.id }
}

private const val MaximumCachedLibraryArtists = 100_000

/** Internal reason a library refresh cannot run; it is never shown to the user. */
private const val NoLibraryConnection = "No active library connection."
