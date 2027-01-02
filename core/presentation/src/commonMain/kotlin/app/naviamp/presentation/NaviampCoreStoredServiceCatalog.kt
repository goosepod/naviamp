package app.naviamp.presentation

import app.naviamp.app.NaviampSettingsSyncController
import app.naviamp.domain.cache.CacheMaintenanceRepository
import app.naviamp.domain.cache.KeepDownloadedRepository
import app.naviamp.domain.cache.LocalLibraryIndexRepository
import app.naviamp.domain.cache.MediaSourceRepository
import app.naviamp.domain.cache.ProviderMediaSourceRepository
import app.naviamp.domain.cache.ProviderResponseCacheRepository
import app.naviamp.domain.cache.ProviderResponseService
import app.naviamp.domain.cache.StorageCacheStats
import app.naviamp.domain.playback.PlaybackEngine
import app.naviamp.domain.provider.PendingProviderActionRepository
import app.naviamp.domain.library.refreshLibraryGenreInventory
import app.naviamp.domain.radio.RadioDjPresetRepository
import app.naviamp.domain.radio.recentRadioStreamsForSource
import app.naviamp.domain.settings.CacheSettings
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.domain.settings.RecentRadioStream
import app.naviamp.domain.settings.SavedInternetRadioStation
import app.naviamp.domain.settings.SettingsSyncLocalSnapshot
import app.naviamp.domain.settings.SettingsSyncRuntimeState
import app.naviamp.domain.settings.VisualizerSettings
import app.naviamp.domain.settings.applySettingsSyncDocument
import app.naviamp.domain.settings.normalized
import app.naviamp.ui.NaviampShellCapabilitiesUi
import app.naviamp.ui.NaviampStorageLocationUi
import app.naviamp.ui.naviampVisualizerFromName
import app.naviamp.ui.toCacheSettingsUi

/** Portable settings persistence surface consumed by the complete Core catalog. */
data class NaviampCoreStoredSettings(
    val loadInterface: () -> InterfaceSettings,
    val saveInterface: (InterfaceSettings) -> Unit,
    val loadPlayback: () -> PlaybackSettings,
    val loadCache: () -> CacheSettings,
    val saveCache: (CacheSettings) -> Unit,
    val loadVisualizer: () -> VisualizerSettings,
    val saveVisualizer: (VisualizerSettings) -> Unit,
    val loadRecentRadioStreams: () -> List<RecentRadioStream>,
    val saveRecentRadioStreams: (List<RecentRadioStream>) -> Unit,
    val loadRecentInternetRadioStations: () -> List<SavedInternetRadioStation>,
    val saveRecentInternetRadioStations: (List<SavedInternetRadioStation>) -> Unit,
    val loadSyncRuntime: () -> SettingsSyncRuntimeState,
    val saveSyncRuntime: (SettingsSyncRuntimeState) -> Unit,
    val loadRecentPlaylistIds: () -> List<String> = { emptyList() },
    val saveRecentPlaylistIds: (List<String>) -> Unit = {},
    /** Device-local "update available" notice history; not part of settings sync or export. */
    val updateNotices: app.naviamp.ui.NaviampUpdateNoticeHistoryStore =
        app.naviamp.ui.MemoryNaviampUpdateNoticeHistoryStore(),
)

/** Adds shared repository-backed settings without making a host reconstruct product state. */
fun NaviampCoreStoredSettings.withStorageBackedSettings(
    radioDjPresetRepository: RadioDjPresetRepository,
    onCacheSettingsSaved: (CacheSettings) -> Unit = {},
): NaviampCoreStoredSettings {
    val delegate = this
    return copy(
        loadPlayback = {
            delegate.loadPlayback().copy(radioDjs = radioDjPresetRepository.radioDjPresets())
        },
        saveCache = { settings ->
            delegate.saveCache(settings)
            onCacheSettingsSaved(settings)
        },
    )
}

/** Shared repositories needed by storage-backed Core service families. */
data class NaviampCoreStoredRepositories(
    val mediaSources: MediaSourceRepository,
    val providerMediaSources: ProviderMediaSourceRepository,
    val libraryIndex: LocalLibraryIndexRepository,
    val providerResponses: ProviderResponseCacheRepository,
    val keepDownloaded: KeepDownloadedRepository,
    val radioDjPresets: RadioDjPresetRepository,
    val maintenance: CacheMaintenanceRepository<StorageCacheStats>,
    val pendingProviderActions: PendingProviderActionRepository,
    val updateAudioCacheLimit: (Long) -> Unit = {},
    /** Keeps the certificate files the given function names when a server that uses them is deleted. */
    val keepCertificatesOfOpenForm: (paths: () -> Set<String>) -> Unit = {},
    val discoveryAcquisitions: app.naviamp.domain.provider.DiscoveryAcquisitionRepository = app.naviamp.domain.provider.MemoryDiscoveryAcquisitionRepository(),
)

data class NaviampCoreStoredServiceCatalog(
    val services: NaviampCoreServices,
    val initialState: NaviampCoreInitialState,
)

/**
 * Assembles all provider-, settings-, and storage-backed product services in common code.
 * Hosts supply repositories and native effects; they do not choose feature policy or state wiring.
 */
fun naviampCoreStoredServiceCatalog(
    providerSessions: NaviampCoreProviderSessionPort,
    providerSource: NaviampCoreMediaProviderSource,
    playback: NaviampCorePlaybackServices,
    downloads: NaviampCoreDownloadServices,
    playbackEngine: PlaybackEngine,
    settingsSyncPort: NaviampCoreSettingsSyncPort,
    settings: NaviampCoreStoredSettings,
    repositories: NaviampCoreStoredRepositories,
    externalUri: NaviampCoreExternalUriPort,
    homeDate: NaviampCoreHomeDateSource,
    shellCapabilities: NaviampShellCapabilitiesUi,
    settingsSyncDeviceId: String,
    downloadLocations: List<NaviampStorageLocationUi> = emptyList(),
    audioCacheLocations: List<NaviampStorageLocationUi> = emptyList(),
    selectedDownloadLocationId: String? = null,
    selectedAudioCacheLocationId: String? = null,
    sourceId: () -> String?,
    clockEpochMillis: () -> Long,
    favoritedAtIso8601: () -> String,
    diagnostics: NaviampCoreDiagnosticsPort = emptyNaviampCoreDiagnosticsPort(),
    debugLog: NaviampCoreDiagnosticLogServices = NaviampCoreDiagnosticLogServices(),
    certificateFiles: NaviampCoreCertificateFilePort? = null,
    settingsPersistenceTransaction: (() -> Unit) -> Unit = { it() },
    persistImportedPlayback: ((PlaybackSettings) -> Unit)? = null,
): NaviampCoreStoredServiceCatalog {
    val initialInterfaceSettings = settings.loadInterface()
    val initialPlaybackSettings = settings.loadPlayback()
    val initialCacheSettings = settings.loadCache()
    val internetRadioRecents = naviampCoreInternetRadioRecentsPort(
        load = settings.loadRecentInternetRadioStations,
        persist = settings.saveRecentInternetRadioStations,
        sourceId = sourceId,
    )
    val sync = NaviampCoreSettingsSyncServices(
        controller = NaviampSettingsSyncController(
            deviceId = settingsSyncDeviceId,
            state = settings.loadSyncRuntime,
            saveState = settings.saveSyncRuntime,
            persistenceTransaction = settingsPersistenceTransaction,
            afterDocumentApplied = {
                if (persistImportedPlayback != null) {
                    playback.settings.apply(settings.loadPlayback(), redownload = false)
                }
            },
            nowEpochMillis = clockEpochMillis,
            snapshot = {
                SettingsSyncLocalSnapshot(
                    serverProfiles = repositories.mediaSources.mediaSources(),
                    interfaceSettings = settings.loadInterface(),
                    playback = settings.loadPlayback().copy(
                        radioDjs = repositories.radioDjPresets.radioDjPresets(),
                    ),
                    visualizer = settings.loadVisualizer(),
                    recentRadioStreams = settings.loadRecentRadioStreams(),
                    recentInternetRadioStations = settings.loadRecentInternetRadioStations(),
                    cache = settings.loadCache(),
                )
            },
            applyDocument = { document ->
                val applied = applySettingsSyncDocument(
                    document = document,
                    mediaSourceRepository = repositories.providerMediaSources,
                    radioDjPresetRepository = repositories.radioDjPresets,
                    localPlayback = settings.loadPlayback(),
                    localCache = settings.loadCache(),
                )
                settings.saveInterface(applied.interfaceSettings)
                settings.saveCache(applied.cacheSettings)
                if (persistImportedPlayback == null) playback.settings.apply(applied.playbackSettings, redownload = false)
                else persistImportedPlayback(applied.playbackSettings)
                settings.saveVisualizer(applied.visualizer)
                settings.saveRecentRadioStreams(applied.recentRadioStreams)
                settings.saveRecentInternetRadioStations(applied.recentInternetRadioStations)
            },
        ),
        port = settingsSyncPort,
    )
    val defaults = naviampCoreServiceDefaults(
        providerSource = providerSource,
        connection = providerSessions,
        playback = playback,
        settingsSync = sync,
        externalUri = externalUri,
        homeDate = homeDate,
        sourceId = sourceId,
        libraryIndex = repositories.libraryIndex,
        pendingProviderActions = repositories.pendingProviderActions,
        clockEpochMillis = clockEpochMillis,
        favoritedAtIso8601 = favoritedAtIso8601,
    )
    val services = defaults.copy(
        certificateFiles = certificateFiles,
        keepCertificatesOfOpenForm = repositories.keepCertificatesOfOpenForm,
        content = defaults.content.copy(
            discoveryAcquisitions = repositories.discoveryAcquisitions,
            libraryGenreRefresh = NaviampCoreLibraryGenreRefreshPort {
                val activeSourceId = sourceId() ?: return@NaviampCoreLibraryGenreRefreshPort
                val provider = providerSource.current() ?: return@NaviampCoreLibraryGenreRefreshPort
                refreshLibraryGenreInventory(activeSourceId, provider, repositories.libraryIndex)
            },
            homeSupplement = NaviampCoreHomeSupplementSource {
                val activeSourceId = sourceId()
                NaviampCoreHomeSupplement(
                    sourceId = activeSourceId,
                    recentRadioStreams = recentRadioStreamsForSource(
                        settings.loadRecentRadioStreams(),
                        activeSourceId,
                    ),
                    recentInternetRadioStations = internetRadioRecents.current(),
                )
            },
            artistDiscovery = run {
                // One fanart.tv lookup for the whole app, so every provider source shares its rate limit.
                val fanartTv = app.naviamp.domain.artwork.naviampFanartTvArtistArtwork(
                    cache = repositories.providerResponses,
                    nowMillis = clockEpochMillis,
                )
                NaviampCoreArtistDiscoveryFactory { runtimeProviderSource, showSavedHearts ->
                    providerArtistDiscoveryServices(
                        providerSource = runtimeProviderSource,
                        sourceId = sourceId,
                        libraryIndex = repositories.libraryIndex,
                        nowEpochMillis = clockEpochMillis,
                        showSavedHearts = showSavedHearts,
                        externalArtistArtwork = fanartTv,
                    )
                }
            },
            providerResponses = ProviderResponseService(repositories.providerResponses),
            homeLibrary = localLibraryHomeRepository(repositories.libraryIndex),
            playlistSupplement = naviampCorePlaylistBrowseSupplementSource(
                recentPlaylistIds = settings.loadRecentPlaylistIds,
                sourceId = sourceId,
                keepDownloadedRepository = repositories.keepDownloaded,
                genreCatalog = {
                    sourceId()?.let(repositories.libraryIndex::smartPlaylistGenreCatalog).orEmpty()
                },
            ),
        ),
        settings = defaults.settings.copy(
            interfaceSettings = NaviampCoreInterfaceSettingsStore(settings.saveInterface),
            cacheSettings = NaviampCoreCacheSettingsPort { requested ->
                requested.normalized().also { effective ->
                    settings.saveCache(effective)
                    repositories.updateAudioCacheLimit(effective.maxAudioCacheBytes)
                }
            },
            maintenance = naviampCoreRepositoryMaintenancePort(
                repository = repositories.maintenance,
                libraryIndex = repositories.libraryIndex,
                sourceId = sourceId,
            ),
            convertSavedLibrary = repositories.maintenance::convertSavedLibrary,
            removeStorageLeftovers = repositories.maintenance::removeLeftovers,
            reclaimStorageSpace = repositories.maintenance::reclaimSpace,
            sync = sync,
            diagnostics = debugLog,
            updateNotices = settings.updateNotices,
        ),
        downloads = downloads,
        playlists = defaults.playlists.copy(
            history = naviampCorePlaylistHistoryPort(settings.saveRecentPlaylistIds),
            preview = naviampCoreSmartPlaylistPreviewPort(
                sourceId = sourceId,
                libraryIndex = repositories.libraryIndex,
                nowEpochMillis = clockEpochMillis,
            ),
        ),
        radio = defaults.radio.copy(
            recents = internetRadioRecents,
            generatedRecents = NaviampCoreGeneratedRadioRecentsPort(
                load = settings.loadRecentRadioStreams,
                save = settings.saveRecentRadioStreams,
            ),
        ),
        diagnostics = diagnostics,
    )
    val initialState = NaviampCoreInitialState().withShellCapabilities(shellCapabilities).let { initial ->
        initial.copy(
            product = initial.product.copy(
                shell = initial.product.shell.copy(
                    general = initial.product.shell.general.copy(interfaceSettings = initialInterfaceSettings),
                    playback = initial.product.shell.playback.copy(settings = initialPlaybackSettings),
                    cache = initialCacheSettings.toCacheSettingsUi(
                        stats = repositories.maintenance.stats(),
                        capabilities = shellCapabilities,
                    ).copy(
                        downloadLocations = downloadLocations,
                        audioCacheLocations = audioCacheLocations,
                        selectedDownloadLocationId = selectedDownloadLocationId,
                        selectedAudioCacheLocationId = selectedAudioCacheLocationId,
                    ),
                    shellChrome = initial.product.shell.shellChrome.copy(
                        selectedVisualizer = naviampVisualizerFromName(
                            settings.loadVisualizer().selectedVisualizer,
                        ),
                    ),
                ),
            ),
            connectionInventory = providerSessions.initialInventory(),
        )
    }
    return NaviampCoreStoredServiceCatalog(services, initialState)
}
