package app.naviamp.presentation

import app.naviamp.domain.diagnostics.NaviampLog as catalogLog
import app.naviamp.domain.diagnostics.NaviampLogField as Field
import app.naviamp.domain.Album
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.LibraryListRefresher
import app.naviamp.domain.library.hearts
import app.naviamp.domain.library.heartsOf
import app.naviamp.domain.library.libraryLetterJumpIndex
import app.naviamp.domain.library.syncLibraryIndex
import app.naviamp.domain.library.withAlbumHearts
import app.naviamp.domain.library.withArtistHearts
import app.naviamp.domain.library.withHearts
import app.naviamp.domain.library.withTrackHearts
import app.naviamp.domain.source.providerFailureMessage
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
    /** Null in tests that page Albums and Artists from the server. */
    libraryLists: LibraryListRefresher? = null,
    private val onLibraryAlbumSortOrderChanged: (LibraryAlbumSortOrder) -> Unit = {},
    private val nowEpochMillis: () -> Long = { 0L },
    private val pageHearts: NaviampCorePageHearts = NaviampCorePageHearts(mediaRegistry),
    private val showSavedHearts: NaviampCoreShowSavedHearts = { _, _ -> },
    /** The user asked for news from the server. */
    private val onRefreshRequested: () -> Unit = {},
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
        /** [NaviampCoreMediaRegistry.favoriteRevision] of it. */
        val favoriteRevision: Long,
    )
    private data class LibraryLoadState(
        var generation: Long = 0L,
        var nextRequest: MediaPageRequest? = null,
        var loadingGeneration: Long? = null,
        var loadedSource: Pair<String, String>? = null,
        var browseSnapshot: LibraryBrowseSnapshot? = null,
    )

    private val libraryLoads = NaviampLibraryView.entries.associateWith {
        LibraryLoadState(nextRequest = MediaPageRequest(limit = libraryPageSize))
    }
    private var jumpGeneration = 0L
    private var refreshGeneration = 0L
    private var addedItemsGeneration = 0L
    private val explicitRefreshes = mutableMapOf<NaviampLibraryView, Long>()
    private val savedAlbums = libraryLists?.let {
        savedList(NaviampLibraryView.Albums, it, savedAlbumRows(it, mediaRegistry))
    }
    private val savedArtists = libraryLists?.let {
        savedList(NaviampLibraryView.Artists, it, savedArtistRows(it, mediaRegistry)) { runCatching { libraryGenreRefresh.refresh() } }
    }
    private val savedLists = listOfNotNull(savedAlbums, savedArtists)

    private fun <T> savedList(
        view: NaviampLibraryView,
        refresher: LibraryListRefresher,
        rows: NaviampCoreSavedLibraryRows<T>,
        afterRefresh: suspend () -> Unit = {},
    ) = NaviampCoreSavedLibraryList(
        view, stateStore, providerSource, refresher, rows,
        nextJump = { letter, index -> app.naviamp.ui.NaviampLibraryJumpUi(view, letter, ++jumpGeneration, index) },
        nextAddedItemsGeneration = { ++addedItemsGeneration },
        countingSync = ::librarySync,
        showSavedHearts = showSavedHearts,
        afterRefresh = afterRefresh,
    )

    /** Albums and Artists are saved for every server that is; Songs are paged. */
    private fun savedList(view: NaviampLibraryView): NaviampCoreSavedLibraryList<*>? = when (view) {
        NaviampLibraryView.Artists -> savedArtists
        NaviampLibraryView.Albums -> savedAlbums
        NaviampLibraryView.Songs -> null
    }?.takeIf { activeLibrarySourceId() != null }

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
        is NaviampCoreCommand.Library.AcknowledgeAddedItems -> handled {
            savedList(command.view)?.acknowledgeAddedItems(command.generation)
        }
        is NaviampCoreCommand.Library.ChangeAlbumSortOrder -> {
            changeAlbumSortOrder(command.order)
            NaviampCoreImmediateCommandResult.Deferred
        }
        is NaviampCoreCommand.Library.JumpToLetter,
        is NaviampCoreCommand.Library.ShowRange,
        is NaviampCoreCommand.Library.MarkAddedItemsSeen,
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
                val library = stateStore.state.value.shell.library
                if (library.selectedView == command.view) {
                    val query = library.catalog(command.view).query
                    val loaded = libraryLoads.getValue(command.view).loadedSource ==
                        providerSource.current()?.let { it.id.value to it.cacheNamespace }
                    when {
                        query.isNotBlank() -> if (!loaded) searchLibrary(query)
                        savedList(command.view) != null || !loaded -> openLibrary(command.view)
                    }
                }
            }
            is NaviampCoreCommand.Library.ChangeQuery ->
                if (command.query.isNotBlank()) searchLibrary(command.query)
                else savedList(stateStore.state.value.shell.library.selectedView)?.takeUnless { it.hasRows }?.open()
            is NaviampCoreCommand.Library.ShowRange ->
                savedList(command.view)
                    ?.takeIf { stateStore.state.value.shell.library.catalog(command.view).query.isBlank() }
                    ?.showRange(command.first, command.last)
            is NaviampCoreCommand.Library.MarkAddedItemsSeen -> savedList(command.view)?.markAddedItemsSeen(command.ids)
            NaviampCoreCommand.Library.Refresh -> {
                onRefreshRequested()
                refreshLibraryExplicitly()
            }
            NaviampCoreCommand.Library.LoadMore -> loadMoreLibrary()
            is NaviampCoreCommand.Library.JumpToLetter -> jumpToLetter(command.letter)
            is NaviampCoreCommand.Library.ChangeAlbumSortOrder -> showAlbumSortOrder()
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
        val hearts = pageHearts.begin()
        val update = searchResultsUpdate(normalized) { searchQuery, limit ->
            provider.search(searchQuery, limit)
        }
        hearts.answer(provider, update.results.hearts())
        if (generation != searchGeneration || !providerSource.isCurrent(provider)) return
        publishSearch(update.results.withHearts(hearts.hearts()), update.status, searching = false, provider = provider)
    }

    private suspend fun refreshLibraryExplicitly() {
        val view = stateStore.state.value.shell.library.selectedView
        val provider = providerSource.current()
        val sourceId = activeLibrarySourceId()
        val query = stateStore.state.value.shell.library.catalog(view).query
        val expectedLoadGeneration = libraryLoads.getValue(view).generation + 1
        val generation = ++refreshGeneration
        explicitRefreshes[view] = generation
        savedList(view)?.let { list ->
            throwArmedFault(view)
            // While a query is shown, its new answer goes first.
            val isUpToDate = list.refresh(topGeneration = generation.takeIf { query.isBlank() })
            if (query.isBlank()) return
            val library = stateStore.state.value.shell.library
            if (isUpToDate && library.selectedView == view && library.catalog(view).query == query) searchLibrary(query)
            if (explicitRefreshes[view] == generation && activeLibrarySourceId() == sourceId) {
                updateLibraryCatalog(view) { it.copy(refreshGeneration = generation) }
            }
            return
        }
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

    /** Decorators are recreated per lookup, so compare the server and library identity. */
    private fun isSameProvider(provider: MediaProvider?): Boolean =
        if (provider == null) providerSource.current() == null else providerSource.isCurrent(provider)

    private suspend fun openLibrary(view: NaviampLibraryView) {
        val list = savedList(view) ?: return refreshLibrary(view)
        throwArmedFault(view)
        list.open()
    }

    private fun throwArmedFault(view: NaviampLibraryView) {
        if (view == NaviampLibraryView.Albums && app.naviamp.domain.diagnostics.NaviampFaultInjection.consume(
                app.naviamp.domain.diagnostics.NaviampFault.AlbumCatalogLoad,
            )
        ) {
            throw IllegalStateException("Injected Albums fault")
        }
    }

    private suspend fun refreshLibrary(view: NaviampLibraryView, forceRefresh: Boolean = false) {
        val load = libraryLoads.getValue(view)
        val generation = ++load.generation
        load.loadedSource = null
        updateLibraryCatalog(view) { it.copy(pendingJump = null) }
        val request = MediaPageRequest(limit = libraryPageSize)
        load.nextRequest = request
        loadLibraryPage(view, request, replace = true, generation = generation,
            queryOverride = if (forceRefresh) "" else null)
    }

    fun resetForSourceChange() {
        reset { false }
        clearSearch()
    }

    private fun reset(keepsRows: (NaviampCoreSavedLibraryList<*>) -> Boolean) {
        savedLists.forEach { it.reset(keepsRows(it)) }
        explicitRefreshes.clear()
        jumpGeneration++
        libraryLoads.values.forEach {
            it.generation++
            it.loadedSource = null
            it.loadingGeneration = null
            it.browseSnapshot = null
            it.nextRequest = MediaPageRequest(limit = libraryPageSize)
        }
        stateStore.updateShell {
            it.copy(library = app.naviamp.ui.NaviampLibraryScreenUi(
                selectedView = it.library.selectedView,
                artists = savedArtists?.catalog(it.library.artists) ?: NaviampLibraryCatalogUi(),
                albums = savedAlbums?.catalog(it.library.albums) ?: NaviampLibraryCatalogUi(albumSortOrder = currentAlbumSortOrder()),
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
                app.naviamp.domain.library.syncSmartPlaylistPreviewTracks(
                    sourceId, provider, repository, nowEpochMillis(), onHeartsSaved = { showSavedHearts(sourceId, it) },
                ) { progress ->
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
        syncLibraryIndex(
            sourceId = sourceId,
            provider = provider,
            libraryIndexRepository = repository,
            artistLimit = Int.MAX_VALUE,
            albumPageSize = MaximumMediaPageSize,
            startedAtEpochMillis = nowEpochMillis(),
            onHeartsSaved = { showSavedHearts(sourceId, it) },
            includeAlbumTracks = true,
            onProgress = { requireCurrentSource() },
        )
        requireCurrentSource()
        // It saved names, but not which artists and albums the server still has.
        openAgain(wantsRefresh = true)
    }

    /** Call when the saved library was cleared: nothing of it may stay on the page, and the open view loads as at the start. */
    suspend fun openAfterClear() {
        reset { false }
        openLibrary(stateStore.state.value.shell.library.selectedView)
    }

    /** Lists of the same server and folders stay as they are; those of others go at once. */
    suspend fun refreshAfterConnection() = openAgain(wantsRefresh = false)

    private suspend fun openAgain(wantsRefresh: Boolean) {
        reset { it.isCurrent() }
        clearSearch()
        if (wantsRefresh) savedLists.forEach { it.isRefreshWanted = true }
        openLibrary(stateStore.state.value.shell.library.selectedView)
    }

    private fun activeLibrarySourceId(): String? =
        stateStore.state.value.shell.connectionSettings.currentSourceId

    private suspend fun loadMoreLibrary() {
        val view = stateStore.state.value.shell.library.selectedView
        if (savedList(view) != null && stateStore.state.value.shell.library.catalog(view).query.isBlank()) return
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
        val generation = load.generation
        if (load.loadingGeneration == generation) return
        savedList(view)?.showMatches(query)
        if (load.generation != generation || load.loadingGeneration == generation) return
        loadLibraryPage(view, MediaPageRequest(limit = libraryPageSize), replace = true, generation = generation)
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
        val hearts = pageHearts.begin()
        val result = runCatching {
            when (view) {
                NaviampLibraryView.Artists -> {
                    val page = if (query.isBlank()) {
                        provider.artistsPage(request)
                    } else {
                        provider.searchArtistsPage(query.trim(), request)
                    }
                    val received = heartsOf(artists = page.items)
                    // Navidrome keeps the whole list in memory from the first page on, so the later ones can be old.
                    if (query.isBlank() && request.offset > 0) hearts.copies(provider, received) else hearts.answer(provider, received)
                    if (!isCurrentLibraryLoad(load, generation, sourceKey)) return@runCatching false to null
                    val artists = page.items.withArtistHearts(hearts.hearts().of(FavoriteKind.Artist))
                    mediaRegistry.updateLibraryArtists(artists, replace)
                    val mapped = artists.map { artist ->
                        artist.toSharedMediaItemUi(
                            coverArtUrl = { id -> id?.let { provider.coverArtUrl(it) } },
                            canFavorite = provider.capabilities.supportsArtistFavorites,
                        )
                    }
                    updateLibraryCatalog(view) { current ->
                        current.withItems(mergeItems(current.items, mapped, replace)).copy(resultsQuery = query.takeIf { it.isNotBlank() },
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
                    hearts.answer(provider, heartsOf(albums = page.items))
                    if (!isCurrentLibraryLoad(load, generation, sourceKey)) return@runCatching false to null
                    val albums = page.items.withAlbumHearts(hearts.hearts().of(FavoriteKind.Album))
                    mediaRegistry.updateLibraryAlbums(albums, replace)
                    val mapped = albums.map { album ->
                        album.toSharedMediaItemUi(
                            coverArtUrl = { id -> id?.let { provider.coverArtUrl(it) } },
                            canFavorite = provider.capabilities.supportsAlbumFavorites,
                        )
                    }
                    updateLibraryCatalog(view) { current ->
                        current.withItems(mergeItems(current.items, mapped, replace)).copy(resultsQuery = query.takeIf { it.isNotBlank() },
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
                    hearts.answer(provider, heartsOf(tracks = page.items))
                    if (!isCurrentLibraryLoad(load, generation, sourceKey)) return@runCatching false to null
                    val tracks = page.items.withTrackHearts(hearts.hearts().of(FavoriteKind.Track))
                    val merged = if (replace) {
                        tracks
                    } else {
                        (mediaRegistry.libraryTracks + tracks).distinctBy { it.id }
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
                publishLibraryStatus(view, NaviampLibraryStatus.LoadFailed(providerFailureMessage(cause)), loading = false)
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
        savedList(view)?.let { list ->
            load.generation += 1
            load.loadingGeneration = null
            load.loadedSource = null
            load.nextRequest = MediaPageRequest(limit = libraryPageSize)
            if (query.isBlank()) {
                updateLibraryCatalog(view) { it.copy(query = query) }
                list.leaveQuery()
            } else updateLibraryCatalog(view) {
                it.withItems(it.items).copy(query = query, pendingJump = null, jumpFailed = false, searching = true,
                    syncStatus = NaviampLibrarySyncStatusUi())
            }
            return
        }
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
                val newerHearts = mediaRegistry.heartsSince(snapshot.favoriteRevision)
                val media = snapshot.media.withHearts(newerHearts)
                when (view) {
                    NaviampLibraryView.Artists -> mediaRegistry.updateLibraryArtists(media.artists, true)
                    NaviampLibraryView.Albums -> mediaRegistry.updateLibraryAlbums(media.albums, true)
                    NaviampLibraryView.Songs -> mediaRegistry.updateLibraryTracks(media.tracks, true)
                }
                updateLibraryCatalog(view) { snapshot.catalog.withHearts(view, newerHearts).copy(query = query,
                    refreshGeneration = it.refreshGeneration) }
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
            favoriteRevision = mediaRegistry.favoriteRevision,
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

    /** Shows the albums in the order of the settings, from the first one. */
    suspend fun showAlbumSortOrder() {
        val list = savedAlbums
        if (list != null) list.showOrder(topGeneration = ++refreshGeneration)
        else updateLibraryCatalog(NaviampLibraryView.Albums) { it.copy(albumSortOrder = currentAlbumSortOrder()) }
    }

    /** One item of a saved list, also when the page does not have its row any more. */
    suspend fun savedAlbum(id: String): Album? = savedAlbums?.find(id)

    suspend fun savedArtist(id: String): Artist? = savedArtists?.find(id)

    /** Call [showAlbumSortOrder] afterwards. */
    fun interfaceSettingsChanged(settings: InterfaceSettings) {
        stateStore.updateShell { shell ->
            shell.copy(general = shell.general.copy(interfaceSettings = settings))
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
            shell.copy(library = shell.library.with(view, transform(shell.library.catalog(view))))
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
        val catalog = stateStore.state.value.shell.library.selectedCatalog
        val isSongs = stateStore.state.value.shell.library.selectedView == NaviampLibraryView.Songs
        val index = libraryLetterJumpIndex(if (isSongs) catalog.tracks.map { it.title } else catalog.items.map { it.title }, letter)
        if (index < 0) return
        stateStore.update { state ->
            state.copy(
                shell = state.shell.copy(
                    library = state.shell.library.copy(
                        jumpRequest = app.naviamp.ui.NaviampLibraryJumpUi(
                            state.shell.library.selectedView,
                            letter.uppercaseChar(),
                            ++jumpGeneration,
                            index,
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
        savedList(view)?.takeIf { query.isBlank() }?.let { return it.jump(normalized) }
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

/** Internal reason a library refresh cannot run; it is never shown to the user. */
private const val NoLibraryConnection = "No active library connection."
