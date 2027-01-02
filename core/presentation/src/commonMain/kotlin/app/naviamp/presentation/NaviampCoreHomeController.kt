package app.naviamp.presentation

import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import app.naviamp.domain.diagnostics.NaviampDiagnosticCode
import app.naviamp.domain.diagnostics.NaviampLog
import app.naviamp.domain.diagnostics.NaviampLogField
import app.naviamp.domain.home.FavoriteArtistsStatus
import app.naviamp.domain.home.sortedFavoriteArtists

import app.naviamp.domain.InternetRadioStation
import app.naviamp.domain.Track
import app.naviamp.domain.cache.ProviderResponseService
import app.naviamp.domain.cache.LocalLibraryIndexRepository
import app.naviamp.domain.home.HomeAlbumYear
import app.naviamp.domain.home.HomeContent
import app.naviamp.domain.home.HomeContentLoadRequest
import app.naviamp.domain.home.HomeDate
import app.naviamp.domain.home.HomeLibraryRepository
import app.naviamp.ui.NaviampStatusMessage
import app.naviamp.domain.home.loadHomeContent
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.FavoriteRepository
import app.naviamp.domain.library.hearts
import app.naviamp.domain.library.heartsOf
import app.naviamp.domain.library.libraryCatalogKey
import app.naviamp.domain.library.withHearts
import app.naviamp.domain.library.withTrackHearts
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.radio.sessionSubtitle
import app.naviamp.ui.sessionSubtitleLabel
import app.naviamp.domain.settings.RecentRadioStream
import app.naviamp.domain.settings.HomeSectionIds
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.homeSectionPresentation
import app.naviamp.domain.settings.effectiveSonicSimilarityEnabled
import app.naviamp.domain.settings.resolvedHomeSectionOrder
import app.naviamp.domain.sonichome.SonicHomeDiscoveryService
import app.naviamp.domain.sonichome.SonicHomeDiscoveryRows
import app.naviamp.ui.SharedRoute
import app.naviamp.ui.SharedMediaItemUi
import app.naviamp.ui.toSharedHomeUi
import app.naviamp.ui.SharedHomeCollectionPageUi
import app.naviamp.ui.withRecentRadioStreams
import app.naviamp.domain.provider.*
import app.naviamp.domain.provider.ProviderDiscoveryFeed
import app.naviamp.domain.provider.ProviderDiscoveryStatus
import app.naviamp.ui.SharedProviderDiscoveryUi
import app.naviamp.ui.SharedProviderDiscoveryArtistUi
import app.naviamp.domain.provider.ProviderDiscoveryArtist
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import app.naviamp.ui.withFavoriteArtists
import app.naviamp.ui.withRecentlyPlayedTracks

fun interface NaviampCoreHomeDateSource {
    fun current(): HomeDate
}

data class NaviampCoreHomeSupplement(
    val sourceId: String? = null,
    val recentRadioStreams: List<RecentRadioStream> = emptyList(),
    val recentInternetRadioStations: List<InternetRadioStation> = emptyList(),
    val playlistTracksById: Map<String, List<Track>> = emptyMap(),
    val keepDownloadedPlaylistIds: Set<String> = emptySet(),
    val sonicDiscoveryRows: SonicHomeDiscoveryRows = SonicHomeDiscoveryRows(),
)

fun interface NaviampCoreHomeSupplementSource {
    fun current(): NaviampCoreHomeSupplement
}

fun interface NaviampCoreSonicHomeDiscoverySource {
    suspend fun load(provider: MediaProvider, sourceId: String): SonicHomeDiscoveryRows
}

/** Builds Sonic Home discovery from portable provider and library-index contracts. */
fun naviampCoreSonicHomeDiscoverySource(
    libraryIndex: LocalLibraryIndexRepository,
): NaviampCoreSonicHomeDiscoverySource = NaviampCoreSonicHomeDiscoverySource { provider, sourceId ->
    runCatching {
        SonicHomeDiscoveryService(provider).loadRows(
            libraryTracks = libraryIndex.libraryTracks(
                sourceId = sourceId,
                limit = SonicHomeDiscoveryLibrarySampleLimit,
            ),
            recentTracks = libraryIndex.recentlyPlayedLibraryTracks(
                sourceId = sourceId,
                limit = SonicHomeDiscoveryRecentTrackLimit,
            ),
            starredTracks = runCatching {
                provider.favoriteTracks(limit = SonicHomeDiscoveryFavoriteTrackLimit)
            }.getOrDefault(emptyList()),
        )
    }.getOrDefault(SonicHomeDiscoveryRows())
}

/** Adapts the portable library index to Home without host-owned repository mapping. */
fun localLibraryHomeRepository(
    libraryIndex: LocalLibraryIndexRepository,
): HomeLibraryRepository = object : HomeLibraryRepository {
    override fun albumYears(sourceId: String): List<HomeAlbumYear> =
        libraryIndex.libraryAlbumYears(sourceId).map { year ->
            HomeAlbumYear(year = year.year, albumCount = year.albumCount)
        }

    override fun recentlyPlayedTracks(sourceId: String, limit: Long): List<Track> =
        libraryIndex.recentlyPlayedLibraryTracks(sourceId, limit)

    override fun recordPlayedTrack(sourceId: String, track: Track, playedAtEpochMillis: Long) =
        libraryIndex.recordLibraryTrackPlayed(sourceId, track, playedAtEpochMillis)

    override suspend fun favoriteArtistRadioLastPlayed(sourceId: String) =
        libraryIndex.favoriteArtistRadioLastPlayed(sourceId)

    override suspend fun recordArtistRadioPlayed(
        sourceId: String,
        artist: app.naviamp.domain.Artist,
        playedAtIso8601: String,
    ) = libraryIndex.recordArtistRadioPlayed(sourceId, artist, playedAtIso8601)

    override suspend fun recordTrackArtistRadioPlayedIfFavorite(
        sourceId: String,
        artistId: app.naviamp.domain.ArtistId,
        artistName: String,
        playedAtIso8601: String,
    ) = libraryIndex.recordTrackArtistRadioPlayedIfFavorite(sourceId, artistId, artistName, playedAtIso8601)
}

/** Owns Home loading, stale refresh rejection, mapping, status, and builder navigation. */
class NaviampCoreHomeController(
    private val stateStore: NaviampCoreStateStore,
    private val providerSource: NaviampCoreMediaProviderSource,
    private val navigationController: NaviampCoreNavigationController,
    private val dateSource: NaviampCoreHomeDateSource,
    private val supplementSource: NaviampCoreHomeSupplementSource =
        NaviampCoreHomeSupplementSource { NaviampCoreHomeSupplement() },
    private val providerResponseService: ProviderResponseService? = null,
    private val libraryRepository: HomeLibraryRepository? = null,
    private val sonicDiscoverySource: NaviampCoreSonicHomeDiscoverySource? = null,
    private val artistLimit: Int = 50,
    private val mediaRegistry: NaviampCoreMediaRegistry = NaviampCoreMediaRegistry(),
    private val favorites: FavoriteRepository? = null,
    private val pageHearts: NaviampCorePageHearts = NaviampCorePageHearts(mediaRegistry),
    /** The user asked for news from the server. */
    private val onRefreshRequested: () -> Unit = {},
    private val externalUri: NaviampCoreExternalUriPort = NaviampCoreExternalUriPort {},
    private val playDiscoverySample: suspend (Track) -> Unit = {},
    private val stopDiscoverySample: () -> Unit = {},
    private val openLibraryArtist: suspend (app.naviamp.domain.Artist) -> Unit = {},
    private val openLibraryAlbum: suspend (app.naviamp.domain.Album) -> Unit = {},
    acquisitionRepository: app.naviamp.domain.provider.DiscoveryAcquisitionRepository = app.naviamp.domain.provider.MemoryDiscoveryAcquisitionRepository(),
    private val nowMillis: () -> Long = { 0L },
) : NaviampCoreCommandController {
    private val recentHistoryMutex = Mutex()
    private var recentHistoryRevision = 0L

    /** A real local play refreshes Home and external browsing without a provider/catalog reload. */
    suspend fun recordPlayedTrack(sourceId: String, track: Track, playedAtEpochMillis: Long): Unit = recentHistoryMutex.withLock {
        val repository = libraryRepository ?: return@withLock
        val provider = providerSource.current() ?: return@withLock
        if (stateStore.state.value.shell.connectionSettings.currentSourceId != sourceId) return@withLock
        val hearts = pageHearts.begin()
        val saved = try {
            withContext(Dispatchers.Default) {
                repository.recordPlayedTrack(sourceId, track, playedAtEpochMillis)
                repository.recentlyPlayedTracks(sourceId, 12)
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { return@withLock }
        // A row keeps the heart from when it was played.
        hearts.copies(provider, heartsOf(tracks = saved))
        if (!providerSource.isCurrent(provider) ||
            stateStore.state.value.shell.connectionSettings.currentSourceId != sourceId) return@withLock
        recentHistoryRevision++
        val tracks = saved.withTrackHearts(hearts.hearts().of(FavoriteKind.Track))
        mediaRegistry.updateHome(mediaRegistry.home.copy(recentlyPlayedTracks = tracks), mediaRegistry.sonicRows)
        stateStore.updateShell { shell ->
            val content = shell.home.content.withRecentlyPlayedTracks(tracks,
                coverArtUrl = { id -> id?.let(provider::coverArtUrl) },
                interfaceSettings = shell.general.interfaceSettings)
            val page = shell.home.collectionPage?.let { page ->
                if (page.section.id != app.naviamp.domain.settings.HomeSectionIds.RecentlyPlayed) page else
                    content.collectionSections.firstOrNull { it.id == page.section.id }?.let { page.copy(section = it) }
            }
            shell.copy(home = shell.home.copy(content = content, collectionPage = page))
        }
    }

    private var refreshGeneration = 0L
    private var discoveryFeedGeneration = 0L
    private val discoveryController = NaviampCoreDiscoveryController(
        stateStore, providerSource, { supplementSource.current().sourceId }, externalUri,
        playDiscoverySample, stopDiscoverySample, openLibraryArtist,
        refreshFeed = { provider -> refreshProviderDiscovery(provider, refreshGeneration) },
        showPage = navigationController::openDiscoveryPage,
        restoreRoute = navigationController::returnFromDiscoveryPage,
        openLibraryAlbum = openLibraryAlbum,
        acquisitionRepository = acquisitionRepository,
        nowMillis = nowMillis,
    )

    suspend fun maintainDiscoveryAcquisitions() = discoveryController.maintainAcquisitions()

    internal suspend fun openSimilarInAurral(artist: NaviampSimilarArtistInAurral): Boolean =
        discoveryController.openSimilarArtist(artist)

    override fun dispatch(command: NaviampCoreCommand): NaviampCoreImmediateCommandResult {
        val discoveryResult = discoveryController.dispatch(command)
        if (discoveryResult != NaviampCoreImmediateCommandResult.Unhandled) return discoveryResult
        val home = command as? NaviampCoreCommand.Home
            ?: return NaviampCoreImmediateCommandResult.Unhandled
        return when (home) {
            NaviampCoreCommand.Home.Refresh -> NaviampCoreImmediateCommandResult.Deferred
            is NaviampCoreCommand.Home.SelectMixBuilder -> {
                selectMixBuilder(home.item.id)
                NaviampCoreImmediateCommandResult.Handled()
            }
            is NaviampCoreCommand.Home.OpenCollection -> {
                openCollection(home.sectionId)
                NaviampCoreImmediateCommandResult.Handled()
            }
            NaviampCoreCommand.Home.CloseCollection -> {
                closeCollection()
                NaviampCoreImmediateCommandResult.Handled()
            }
            is NaviampCoreCommand.Home.SelectRecentRadio,
            is NaviampCoreCommand.Home.SelectInternetRadio,
            is NaviampCoreCommand.Home.SelectStation,
            is NaviampCoreCommand.Home.SonicTrackAction,
            is NaviampCoreCommand.Home.RecentTrackAction,
            -> NaviampCoreImmediateCommandResult.Unhandled
            else -> NaviampCoreImmediateCommandResult.Unhandled
        }
    }

    override suspend fun execute(command: NaviampCoreCommand): NaviampCoreCommandResult? {
        discoveryController.execute(command)?.let { return it }
        when (command) {
            NaviampCoreCommand.Home.Refresh -> {
                onRefreshRequested()
                refresh(forceRefreshRecentlyAdded = true)
            }
            else -> return null
        }
        return NaviampCoreCommandResult.Completed
    }

    private suspend fun refresh(forceRefreshRecentlyAdded: Boolean = false) = coroutineScope {
        val generation = ++refreshGeneration
        val historyRevision = recentHistoryRevision
        val hearts = pageHearts.begin()
        val provider = providerSource.current()
        if (provider == null) {
            stateStore.updateShell { it.copy(home = it.home.copy(providerDiscovery = null)) }
            publish(refreshing = false)
            return@coroutineScope
        }
        val supplement = supplementSource.current()
        publish(refreshing = true)
        launch { refreshProviderDiscovery(provider, generation) }
        runCatching {
            val content = loadHomeContent(
                HomeContentLoadRequest(
                    provider = provider,
                    providerResponseService = providerResponseService,
                    libraryRepository = libraryRepository,
                    sourceId = supplement.sourceId,
                    date = dateSource.current(),
                    recentRadioStreams = supplement.recentRadioStreams,
                    recentInternetRadioStations = supplement.recentInternetRadioStations,
                    artistLimit = artistLimit,
                    forceRefreshRecentlyAdded = forceRefreshRecentlyAdded,
                ),
            )
            val sonicEnabled = stateStore.state.value.shell.playback.settings.effectiveSonicSimilarityEnabled() &&
                provider.capabilities.supportsSonicSimilarity
            val sonicRows = if (sonicEnabled && supplement.sourceId != null) {
                sonicDiscoverySource?.load(provider, supplement.sourceId) ?: SonicHomeDiscoveryRows()
            } else {
                SonicHomeDiscoveryRows()
            }
            // Most lists are saved responses, and some never expire.
            hearts.copies(provider, content.hearts())
            hearts.copies(provider, sonicRows.hearts())
            content to sonicRows
        }.onSuccess { (loadedContent, loadedSonicRows) ->
            favoriteArtistsMutex.withLock {
                val favoriteArtists = savedFavoriteArtists(supplement.sourceId, provider)
                if (generation != refreshGeneration || !providerSource.isCurrent(provider)) return@onSuccess
                // A network/sidecar refresh started before a play must not restore older history.
                val shownHearts = hearts.hearts()
                val sonicRows = loadedSonicRows.withHearts(shownHearts)
                val content = (if (recentHistoryRevision == historyRevision) loadedContent else
                    loadedContent.copy(recentlyPlayedTracks = mediaRegistry.home.recentlyPlayedTracks))
                    .withHearts(shownHearts)
                    .withFavoriteArtists(favoriteArtists)
                mediaRegistry.updateHome(content, sonicRows)
                val sonicEnabled = stateStore.state.value.shell.playback.settings.effectiveSonicSimilarityEnabled() &&
                    provider.capabilities.supportsSonicSimilarity
                stateStore.update { state ->
                    val mappedContent = content.toSharedHomeUi(
                        coverArtUrl = { id -> id?.let(provider::coverArtUrl) },
                        playlistTracksById = supplement.playlistTracksById,
                        keepDownloadedPlaylistIds = supplement.keepDownloadedPlaylistIds,
                        sonicDiscoveryRows = sonicRows,
                        canFavoriteAlbums = provider.capabilities.supportsAlbumFavorites,
                        showSonicPathBuilder = sonicEnabled,
                        showSonicMixBuilder = sonicEnabled,
                        interfaceSettings = state.shell.general.interfaceSettings,
                    )
                    val refreshedPage = state.shell.home.collectionPage?.let { currentPage ->
                        mappedContent.collectionSections
                            .firstOrNull { it.id == currentPage.section.id }
                            ?.let { section -> currentPage.copy(section = section) }
                    }
                    state.copy(
                        shell = state.shell.copy(
                            home = state.shell.home.copy(
                                content = mappedContent,
                                refreshing = false,
                                collectionPage = refreshedPage,
                            ),
                        ),
                        overlays = state.overlays.withoutStatus(NaviampStatusMessage.HomeFailed),
                    )
                }
            }
        }.onFailure { cause ->
            if (cause is CancellationException) throw cause
            if (generation == refreshGeneration && providerSource.isCurrent(provider)) {
                publish(refreshing = false, status = NaviampStatusMessage.HomeFailed)
            }
        }
    }

    /** Keeps an older reading of the favorite artists from being shown after a newer one. */
    private val favoriteArtistsMutex = Mutex()

    /** A reading waits for its turn, and will have every change until then. */
    private var isFavoriteArtistsReadingWaiting = false

    /** The last check got no answer, or could not save it. Storage does not know that, as it does for a partial answer. */
    private var wasFavoriteCheckInVain = false

    /** Shows what a check has saved. Null for [wasAnswered] when it was stopped, which says nothing about the server. */
    suspend fun favoritesChecked(sourceId: String, wasAnswered: Boolean?) {
        if (sourceId != stateStore.state.value.shell.connectionSettings.currentSourceId) return
        if (wasAnswered != null) wasFavoriteCheckInVain = !wasAnswered
        refreshFavoriteArtists()
    }

    /**
     * Shows the favorite artists as they are saved, without asking the server. Returns at once if a call before this one
     * still waits to read them. Call it on the thread of the commands.
     */
    suspend fun refreshFavoriteArtists() {
        if (isFavoriteArtistsReadingWaiting) return
        isFavoriteArtistsReadingWaiting = true
        try {
            favoriteArtistsMutex.lock()
        } finally {
            isFavoriteArtistsReadingWaiting = false
        }
        try {
            showSavedFavoriteArtists()
        } finally {
            favoriteArtistsMutex.unlock()
        }
    }

    private suspend fun showSavedFavoriteArtists() {
        // Until Home is loaded, it reads them itself.
        fun isHomeLoaded() = mediaRegistry.home.favoriteArtistsStatus != FavoriteArtistsStatus.Unsupported
        if (!isHomeLoaded()) return
        val provider = providerSource.current() ?: return
        val sourceId = stateStore.state.value.shell.connectionSettings.currentSourceId
        val saved = savedFavoriteArtists(sourceId, provider) ?: return
        if (!providerSource.isCurrent(provider) || stateStore.state.value.shell.connectionSettings.currentSourceId != sourceId) return
        if (!isHomeLoaded()) return
        val content = mediaRegistry.home.withFavoriteArtists(saved)
        mediaRegistry.updateHome(content, mediaRegistry.sonicRows)
        stateStore.updateShell { shell ->
            val updated = shell.home.content.withFavoriteArtists(content,
                coverArtUrl = { id -> id?.let(provider::coverArtUrl) }, interfaceSettings = shell.general.interfaceSettings)
            val page = shell.home.collectionPage?.let { page ->
                if (page.section.id != HomeSectionIds.FavoriteArtists) page else
                    updated.collectionSections.firstOrNull { it.id == page.section.id }?.let { page.copy(section = it) }
            }
            shell.copy(home = shell.home.copy(content = updated, collectionPage = page))
        }
    }

    private class FavoriteArtists(
        val sourceId: String,
        /** Null when they cannot be read. */
        val artists: List<Artist>? = null,
        val lastPlayed: Map<ArtistId, String> = emptyMap(),
        /** Whether the server was ever asked for all of them, so that there are no others. */
        val areAllSaved: Boolean = false,
        /** Whether the last answer was cut short. */
        val isPartial: Boolean = false,
    )

    /** Null when the server has none or nothing is saved. */
    private suspend fun savedFavoriteArtists(sourceId: String?, provider: MediaProvider): FavoriteArtists? {
        if (favorites == null || sourceId == null || !provider.capabilities.supportsArtistFavorites) return null
        return requestOr(onFailure = {
            NaviampLog.warn(
                "favorite.readFailed", "kind" to NaviampLogField.EnumName(FavoriteKind.Artist),
                "code" to NaviampLogField.Code(NaviampDiagnosticCode.FavoriteReadFailed), throwable = it,
            )
            // As it was said before.
            FavoriteArtists(sourceId, isPartial = mediaRegistry.home.favoriteArtistsStatus == FavoriteArtistsStatus.Cached)
        }) {
            val catalogKey = provider.libraryCatalogKey
            val checked = favorites.checkTimes(sourceId, catalogKey)
            FavoriteArtists(
                sourceId,
                favorites.favoriteArtists(sourceId, catalogKey),
                libraryRepository?.favoriteArtistRadioLastPlayed(sourceId).orEmpty(),
                areAllSaved = checked?.lastWholeAtEpochMillis != null,
                isPartial = checked?.isPartial == true,
            )
        }
    }

    /** With [saved], or those shown now if they cannot be read, and the changes that the server has but the storage could not save. */
    private fun HomeContent.withFavoriteArtists(saved: FavoriteArtists?): HomeContent {
        if (saved == null) return this
        val shown = mediaRegistry.home
        val unsaved = mediaRegistry.unsavedFavorites(saved.sourceId, FavoriteKind.Artist)
        val artists = (saved.artists ?: shown.favoriteArtists).filter { it.id.value !in unsaved } +
            unsaved.mapNotNull { (id, date) -> date?.let { mediaRegistry.artist(id)?.copy(favoritedAtIso8601 = it) } }
        val mayBeOld = wasFavoriteCheckInVain || saved.isPartial || stateStore.state.value.isOffline()
        return copy(
            favoriteArtists = artists,
            favoriteArtistLastPlayed = if (saved.artists != null) saved.lastPlayed else shown.favoriteArtistLastPlayed,
            favoriteArtistsStatus = when {
                artists.isEmpty() && (mayBeOld || saved.artists == null) -> FavoriteArtistsStatus.Failed
                mayBeOld -> FavoriteArtistsStatus.Cached
                artists.isEmpty() && !saved.areAllSaved -> FavoriteArtistsStatus.NotChecked
                else -> FavoriteArtistsStatus.Ready
            },
        )
    }

    private suspend fun refreshProviderDiscovery(provider: MediaProvider, generation: Long) {
        if (generation != refreshGeneration || !providerSource.isCurrentDiscovery(provider)) return
        val feedGeneration = ++discoveryFeedGeneration
        val discovery = provider.discovery
        if (discovery == null) {
            stateStore.updateShell { it.copy(home = it.home.copy(providerDiscovery = null)) }
            return
        }
        stateStore.updateShell { shell -> shell.copy(home = shell.home.copy(
            providerDiscovery = shell.home.providerDiscovery?.takeIf { it.providerId == provider.effectiveDiscoveryProviderId.value }?.copy(loading = true)
                ?: SharedProviderDiscoveryUi(provider.effectiveDiscoveryProviderId.value, loading = true, isCompanion = provider.effectiveDiscoveryProviderId != provider.id),
        )) }
        val feed = try {
            discovery.load()
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            ProviderDiscoveryFeed(ProviderDiscoveryStatus.Unavailable)
        }
        if (generation != refreshGeneration || feedGeneration != discoveryFeedGeneration || !providerSource.isCurrentDiscovery(provider)) return
        stateStore.updateShell { shell -> shell.copy(home = shell.home.copy(
            providerDiscovery = (shell.home.providerDiscovery ?: SharedProviderDiscoveryUi(provider.effectiveDiscoveryProviderId.value, isCompanion = provider.effectiveDiscoveryProviderId != provider.id)).copy(feed = feed, loading = false),
        )) }
    }


    suspend fun refreshAfterCompanionChange() {
        discoveryController.resetForSourceChange()
        stateStore.updateShell { it.copy(home = it.home.copy(providerDiscovery = null)) }
        providerSource.current()?.let { refreshProviderDiscovery(it, refreshGeneration) }
    }

    suspend fun refreshAfterConnection() = refresh()

    fun restoreRecentRadioStreams(streams: List<RecentRadioStream>) {
        val provider = providerSource.current()
        stateStore.updateShell { shell ->
            val recentItems = streams.map { recent ->
                val coverArtUrls = recent.coverArtIds
                    .mapNotNull { id -> provider?.coverArtUrl(id) }
                    .distinct()
                    .take(4)
                SharedMediaItemUi(
                    id = recent.id,
                    title = recent.label,
                    subtitle = recent.sessionSubtitle(),
                    subtitleLabel = recent.sessionSubtitleLabel(),
                    coverArtUrl = coverArtUrls.firstOrNull(),
                    coverArtUrls = coverArtUrls,
                )
            }
            shell.copy(
                home = shell.home.copy(
                    content = shell.home.content.withRecentRadioStreams(
                        streams = recentItems,
                        interfaceSettings = shell.general.interfaceSettings,
                    ),
                ),
            )
        }
    }

    internal fun interfaceSettingsChanged(settings: InterfaceSettings) {
        val favoriteOrder = mediaRegistry.home.favoriteArtists
            .sortedFavoriteArtists(settings.favoriteArtistSort, mediaRegistry.home.favoriteArtistLastPlayed)
            .withIndex().associate { it.value.id.value to it.index }
        stateStore.updateShell { shell ->
            val updatedSections = shell.home.content.collectionSections.map { section ->
                val presentation = settings.homeSectionPresentation(section.id)
                section.copy(
                    items = if (section.favoriteArtistSort != null) section.items.sortedBy {
                        favoriteOrder[it.mediaItem.id] ?: Int.MAX_VALUE
                    } else section.items,
                    favoriteArtistSort = section.favoriteArtistSort?.let { settings.favoriteArtistSort },
                    visible = presentation.visible,
                    homeLayout = presentation.homeLayout,
                    homeItemLimit = presentation.homeItemLimit,
                    defaultPageLayout = presentation.pageLayout,
                )
            }
            val orderIndex = settings.resolvedHomeSectionOrder(updatedSections.map { it.id })
                .withIndex()
                .associate { it.value to it.index }
            val sections = updatedSections.sortedBy { orderIndex[it.id] ?: Int.MAX_VALUE }
            val currentPage = shell.home.collectionPage?.let { page ->
                val section = sections.firstOrNull { it.id == page.section.id && it.visible }
                    ?: return@let null
                page.copy(
                    section = section,
                    layout = settings.homeSectionPresentation(section.id).pageLayout,
                )
            }
            shell.copy(
                home = shell.home.copy(
                    content = shell.home.content.copy(
                        collectionSections = sections,
                        homeSectionOrder = settings.resolvedHomeSectionOrder(),
                        aurralHomeVisible = settings.homeSectionPresentation(app.naviamp.domain.settings.HomeSectionIds.Aurral).visible,
                    ),
                    collectionPage = currentPage,
                ),
            )
        }
    }

    fun resetForSourceChange() {
        discoveryController.resetForSourceChange()
        refreshGeneration += 1
        discoveryFeedGeneration++
        wasFavoriteCheckInVain = false
        mediaRegistry.updateHome(
            app.naviamp.domain.home.HomeContent(),
            SonicHomeDiscoveryRows(),
        )
        stateStore.updateShell { shell ->
            shell.copy(
                home = shell.home.copy(
                    content = app.naviamp.ui.SharedHomeUi(),
                    refreshing = false,
                    collectionPage = null,
                    providerDiscovery = null,
                ),
            )
        }
    }

    private fun openCollection(sectionId: String) {
        val section = stateStore.state.value.shell.home.content.collectionSections
            .firstOrNull { it.id == sectionId && it.visible }
        if (section == null) {
            publish(
                refreshing = stateStore.state.value.shell.home.refreshing,
                status = NaviampStatusMessage.HomeSectionUnavailable,
            )
            return
        }
        stateStore.updateShell { shell ->
            shell.copy(home = shell.home.copy(collectionPage = SharedHomeCollectionPageUi(section)))
        }
    }

    private fun closeCollection() {
        stateStore.updateShell { shell ->
            shell.copy(home = shell.home.copy(collectionPage = null))
        }
    }

    private fun selectMixBuilder(id: String) {
        val route = when (id) {
            "artist" -> SharedRoute.ArtistMix
            "album" -> SharedRoute.AlbumMix
            "genre" -> SharedRoute.GenreMix
            "sonic-path" -> SharedRoute.SonicPath
            "sonic-mix" -> SharedRoute.SonicMix
            else -> return
        }
        navigationController.dispatch(NaviampCoreCommand.Navigation.SelectRoute(route))
    }

    private fun publish(refreshing: Boolean, status: NaviampStatusMessage? = null) {
        stateStore.update { state ->
            val updated = state.copy(shell = state.shell.copy(home = state.shell.home.copy(refreshing = refreshing)))
            if (status == null) updated else updated.withStatus(status)
        }
    }
}

private const val SonicHomeDiscoveryLibrarySampleLimit = 5_000L
private const val SonicHomeDiscoveryRecentTrackLimit = 20L
private const val SonicHomeDiscoveryFavoriteTrackLimit = 5_000
