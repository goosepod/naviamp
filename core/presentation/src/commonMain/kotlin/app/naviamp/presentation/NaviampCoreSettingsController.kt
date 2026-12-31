package app.naviamp.presentation

import app.naviamp.domain.app.cacheDataClearedStatus
import app.naviamp.domain.app.databaseResetStatus
import app.naviamp.domain.app.libraryIndexClearedStatus
import app.naviamp.domain.cache.CacheMaintenanceRepository
import app.naviamp.domain.cache.LocalLibraryIndexRepository
import app.naviamp.domain.cache.StorageCacheStats
import app.naviamp.domain.settings.CacheSettings
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.AlbumArtworkPreference
import app.naviamp.domain.settings.withAlbumArtworkPreference
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.domain.settings.homeSectionPresentation
import app.naviamp.domain.settings.withHomeSectionPresentation
import app.naviamp.domain.settings.toSettingsSyncAudioPrefetch
import app.naviamp.ui.toCacheSettingsUi
import app.naviamp.ui.NaviampAlbumDetailScreenUi
import app.naviamp.ui.NaviampArtistDetailScreenUi
import app.naviamp.ui.NaviampDownloadsScreenUi
import app.naviamp.ui.NaviampHomeScreenUi
import app.naviamp.ui.NaviampInternetRadioScreenUi
import app.naviamp.ui.NaviampLibraryScreenUi
import app.naviamp.ui.NaviampPlaylistDetailScreenUi
import app.naviamp.ui.NaviampPlaylistsScreenUi
import app.naviamp.ui.NaviampSearchScreenUi
import app.naviamp.ui.NaviampSettingId
import app.naviamp.ui.NaviampSettingIds
import app.naviamp.ui.SharedAlbumMixBuilderUi
import app.naviamp.ui.SharedArtistMixBuilderUi
import app.naviamp.ui.SharedGenreMixBuilderUi
import app.naviamp.ui.SharedSonicMixBuilderUi
import app.naviamp.ui.SharedSonicPathBuilderUi

fun interface NaviampCoreInterfaceSettingsStore {
    fun save(settings: InterfaceSettings)
}

fun interface NaviampCoreCacheSettingsPort {
    fun apply(settings: CacheSettings): CacheSettings
}

enum class NaviampCoreMaintenanceOperation(internal val setting: NaviampSettingId) {
    ClearCache(NaviampSettingIds.DiagnosticsClearCache),
    ClearLibrary(NaviampSettingIds.DiagnosticsClearLibrary),
    RefreshLibrary(NaviampSettingIds.DiagnosticsRefreshLibrary),
    ResetDatabase(NaviampSettingIds.DiagnosticsResetDatabase),
}

data class NaviampCoreMaintenanceResult(
    val status: String,
    val storageStats: StorageCacheStats? = null,
)

/** Narrow I/O boundary. Core chooses the operation, sequencing, and user-facing result. */
fun interface NaviampCoreMaintenancePort {
    suspend fun run(operation: NaviampCoreMaintenanceOperation): NaviampCoreMaintenanceResult
}

/** Connects portable repositories to Core-owned maintenance sequencing and status policy. */
fun naviampCoreRepositoryMaintenancePort(
    repository: CacheMaintenanceRepository<StorageCacheStats>,
    libraryIndex: LocalLibraryIndexRepository,
    sourceId: () -> String?,
): NaviampCoreMaintenancePort = NaviampCoreMaintenancePort { operation ->
    when (operation) {
        NaviampCoreMaintenanceOperation.ClearCache -> {
            repository.clearCacheData()
            NaviampCoreMaintenanceResult(cacheDataClearedStatus(detailed = true), repository.stats())
        }
        NaviampCoreMaintenanceOperation.ClearLibrary -> {
            libraryIndex.clearLibraryData(sourceId())
            NaviampCoreMaintenanceResult(libraryIndexClearedStatus(detailed = true), repository.stats())
        }
        NaviampCoreMaintenanceOperation.ResetDatabase -> {
            repository.clearAll()
            NaviampCoreMaintenanceResult(databaseResetStatus(savedServersRemoved = true), repository.stats())
        }
        NaviampCoreMaintenanceOperation.RefreshLibrary ->
            error("Library refresh is owned by the Core catalog controller.")
    }
}

/** Owns settings normalization, persistence intent, consequences, overlays, and maintenance state. */
class NaviampCoreSettingsController(
    private val stateStore: NaviampCoreStateStore,
    private val interfaceStore: NaviampCoreInterfaceSettingsStore,
    private val playbackSettings: NaviampCorePlaybackSettingsPort,
    private val cacheSettings: NaviampCoreCacheSettingsPort,
    private val maintenancePort: NaviampCoreMaintenancePort,
    private val refreshLibrary: suspend () -> Unit = {},
    private val onDatabaseReset: suspend () -> Unit = {},
    private val onLibraryCleared: () -> Unit = {},
    private val onLocalSettingsChanged: () -> Unit = {},
    private val onInterfaceSettingsChanged: (InterfaceSettings) -> Unit = {},
    private val onPlaybackSettingsChanged: (previous: PlaybackSettings, current: PlaybackSettings) -> Unit = { _, _ -> },
    private val testSimilarity: suspend () -> Unit = {},
) : NaviampCoreCommandController {
    fun saveAlbumArtworkPreference(albumId: String, preference: AlbumArtworkPreference) {
        val shell = stateStore.state.value.shell
        val sourceId = shell.connectionSettings.currentSourceId ?: return
        changeInterface(
            NaviampCoreCommand.Settings.ChangeInterface(
                shell.general.interfaceSettings.withAlbumArtworkPreference(sourceId, albumId, preference),
            ),
        )
    }

    internal fun applyConnectPortableSettings(settings: app.naviamp.domain.connect.NaviampConnectPortableSettings) {
        val shell = stateStore.state.value.shell
        changeInterface(
            NaviampCoreCommand.Settings.ChangeInterface(
                shell.general.interfaceSettings.withConnectPortableValues(settings.interfaceSettings),
            ),
        )
        changePlayback(
            NaviampCoreCommand.Settings.ChangePlayback(
                shell.playback.settings.withConnectPortableValues(settings.playbackSettings),
                redownload = false,
            ),
        )
    }
    override fun dispatch(command: NaviampCoreCommand): NaviampCoreImmediateCommandResult {
        val settings = command as? NaviampCoreCommand.Settings
            ?: return NaviampCoreImmediateCommandResult.Unhandled
        when (settings) {
            is NaviampCoreCommand.Settings.ChangeInterface -> changeInterface(settings)
            is NaviampCoreCommand.Settings.ChangeFavoriteArtistSort -> changeInterface(
                NaviampCoreCommand.Settings.ChangeInterface(
                    stateStore.state.value.shell.general.interfaceSettings.copy(favoriteArtistSort = settings.sort),
                ),
            )
            is NaviampCoreCommand.Settings.ChangeHomeSectionPageLayout -> {
                val current = stateStore.state.value.shell.general.interfaceSettings
                val presentation = current.homeSectionPresentation(settings.sectionId)
                changeInterface(
                    NaviampCoreCommand.Settings.ChangeInterface(
                        current.withHomeSectionPresentation(
                            settings.sectionId,
                            presentation.copy(pageLayout = settings.layout),
                        ),
                    ),
                )
            }
            is NaviampCoreCommand.Settings.ChangePlayback -> changePlayback(settings)
            is NaviampCoreCommand.Settings.ChangeCache -> changeCache(settings.settings)
            is NaviampCoreCommand.Settings.ChangeDownloadLocation -> {
                val current = stateStore.state.value.shell.cache.settings
                changeCache(
                    requested = current.copy(customDownloadDirectory = settings.location.path),
                    selectedDownloadLocationId = settings.location.id,
                )
            }
            is NaviampCoreCommand.Settings.ChangeAudioCacheLocation -> {
                val current = stateStore.state.value.shell.cache.settings
                changeCache(
                    requested = current.copy(customAudioCacheDirectory = settings.location.path),
                    selectedAudioCacheLocationId = settings.location.id,
                )
            }
            NaviampCoreCommand.Settings.OpenStats -> updateStatsVisibility(true)
            is NaviampCoreCommand.Settings.ShowCategory -> stateStore.updateShell { shell ->
                shell.copy(general = shell.general.copy(categoryRequest = settings.request))
            }
            NaviampCoreCommand.Settings.CategoryShown -> stateStore.updateShell { shell ->
                shell.copy(general = shell.general.copy(categoryRequest = null))
            }
            NaviampCoreCommand.Settings.DismissRadioNotice -> stateStore.update {
                it.copy(overlays = it.overlays.copy(radioNotice = null))
            }
            NaviampCoreCommand.Settings.CloseStats -> updateStatsVisibility(false)
            NaviampCoreCommand.Settings.ClearCache,
            NaviampCoreCommand.Settings.TestSimilarity,
            NaviampCoreCommand.Settings.ClearLibrary,
            NaviampCoreCommand.Settings.RefreshLibrary,
            NaviampCoreCommand.Settings.ResetDatabase,
            -> return NaviampCoreImmediateCommandResult.Deferred
        }
        return NaviampCoreImmediateCommandResult.Handled()
    }

    override suspend fun execute(command: NaviampCoreCommand): NaviampCoreCommandResult? {
        if (command == NaviampCoreCommand.Settings.TestSimilarity) {
            testSimilarity()
            return NaviampCoreCommandResult.Completed
        }
        if (command == NaviampCoreCommand.Settings.RefreshLibrary) {
            refreshLibrary()
            stateStore.update { state ->
                state.withStatus(app.naviamp.ui.NaviampStatusMessage.LibraryRefreshed)
            }
            return NaviampCoreCommandResult.Completed
        }
        val operation = when (command) {
            NaviampCoreCommand.Settings.ClearCache -> NaviampCoreMaintenanceOperation.ClearCache
            NaviampCoreCommand.Settings.ClearLibrary -> NaviampCoreMaintenanceOperation.ClearLibrary
            NaviampCoreCommand.Settings.ResetDatabase -> NaviampCoreMaintenanceOperation.ResetDatabase
            else -> return null
        }
        if (stateStore.state.value.shell.general.runningMaintenance != null) return NaviampCoreCommandResult.Completed
        showRunningMaintenance(operation.setting)
        try {
            runMaintenance(operation)
        } finally {
            showRunningMaintenance(null)
        }
        return NaviampCoreCommandResult.Completed
    }

    private fun showRunningMaintenance(setting: NaviampSettingId?) = stateStore.updateShell { shell ->
        shell.copy(general = shell.general.copy(runningMaintenance = setting))
    }

    private suspend fun runMaintenance(operation: NaviampCoreMaintenanceOperation) {
        if (operation == NaviampCoreMaintenanceOperation.ResetDatabase) onDatabaseReset()
        val result = maintenancePort.run(operation)
        if (operation == NaviampCoreMaintenanceOperation.ClearLibrary) onLibraryCleared()
        stateStore.update { state ->
            val shell = result.storageStats?.let { stats ->
                val previousCache = state.shell.cache
                val refreshedCache = previousCache.settings.toCacheSettingsUi(stats, state.shell.capabilities).copy(
                    diagnostics = previousCache.diagnostics,
                    downloadLocations = previousCache.downloadLocations,
                    audioCacheLocations = previousCache.audioCacheLocations,
                    selectedDownloadLocationId = previousCache.selectedDownloadLocationId,
                    selectedAudioCacheLocationId = previousCache.selectedAudioCacheLocationId,
                )
                state.shell.copy(
                    cache = refreshedCache,
                    playback = state.shell.playback.copy(downloadBytes = stats.downloadBytes),
                    downloads = state.shell.downloads.copy(
                        downloads = if (operation == NaviampCoreMaintenanceOperation.ResetDatabase) {
                            emptyList()
                        } else {
                            state.shell.downloads.downloads
                        },
                        downloadBytes = stats.downloadBytes,
                        offlineDashboard = state.shell.downloads.offlineDashboard.copy(
                            audioCacheCount = stats.audioCount,
                            audioCacheBytes = stats.audioBytes,
                            pendingProviderActionCount = stats.pendingProviderActionCount,
                        ),
                    ),
                )
            } ?: state.shell
            val reconciledShell = if (operation == NaviampCoreMaintenanceOperation.ResetDatabase) {
                shell.copy(
                    search = NaviampSearchScreenUi(),
                    home = NaviampHomeScreenUi(),
                    artistMixBuilder = SharedArtistMixBuilderUi(),
                    albumMixBuilder = SharedAlbumMixBuilderUi(),
                    genreMixBuilder = SharedGenreMixBuilderUi(),
                    sonicPathBuilder = SharedSonicPathBuilderUi(),
                    sonicMixBuilder = SharedSonicMixBuilderUi(),
                    library = NaviampLibraryScreenUi(),
                    downloads = NaviampDownloadsScreenUi(
                        maxDownloadBytes = shell.cache.settings.maxDownloadBytes,
                        offlineDashboard = shell.downloads.offlineDashboard.copy(
                            maxAudioCacheBytes = shell.cache.settings.maxAudioCacheBytes,
                        ),
                    ),
                    playlists = NaviampPlaylistsScreenUi(),
                    playlistChoices = emptyList(),
                    radio = NaviampInternetRadioScreenUi(),
                    albumDetail = NaviampAlbumDetailScreenUi(),
                    artistDetail = NaviampArtistDetailScreenUi(),
                    playlistDetail = NaviampPlaylistDetailScreenUi(),
                    nowPlaying = null,
                )
            } else {
                shell
            }
            state.copy(shell = reconciledShell).withStatus(operation.statusMessage())
        }
    }

    private fun changeInterface(command: NaviampCoreCommand.Settings.ChangeInterface) {
        val settings = command.settings.normalized()
        interfaceStore.save(settings)
        onLocalSettingsChanged()
        stateStore.updateShell { shell ->
            shell.copy(general = shell.general.copy(interfaceSettings = settings))
        }
        onInterfaceSettingsChanged(settings)
    }

    private fun changePlayback(command: NaviampCoreCommand.Settings.ChangePlayback) {
        val previous = stateStore.state.value.shell.playback.settings
        val settings = playbackSettings.apply(command.settings, command.redownload)
        onLocalSettingsChanged()
        stateStore.updateShell { shell ->
            shell.copy(playback = shell.playback.copy(settings = settings))
        }
        onPlaybackSettingsChanged(previous, settings)
    }

    private fun changeCache(
        requested: app.naviamp.domain.settings.CacheSettings,
        selectedDownloadLocationId: String? = null,
        selectedAudioCacheLocationId: String? = null,
    ) {
        val previous = stateStore.state.value.shell.cache.settings
        val settings = cacheSettings.apply(requested)
        stateStore.updateShell { shell ->
            shell.copy(
                cache = shell.cache.copy(
                    settings = settings,
                    selectedDownloadLocationId =
                        selectedDownloadLocationId ?: shell.cache.selectedDownloadLocationId,
                    selectedAudioCacheLocationId =
                        selectedAudioCacheLocationId ?: shell.cache.selectedAudioCacheLocationId,
                ),
                downloads = shell.downloads.copy(
                    maxDownloadBytes = settings.maxDownloadBytes,
                    offlineDashboard = shell.downloads.offlineDashboard.copy(
                        maxAudioCacheBytes = settings.maxAudioCacheBytes,
                    ),
                ),
            )
        }
        if (previous.toSettingsSyncAudioPrefetch() != settings.toSettingsSyncAudioPrefetch()) onLocalSettingsChanged()
    }

    private fun updateStatsVisibility(visible: Boolean) {
        stateStore.update { state ->
            state.copy(overlays = state.overlays.copy(statsForNerdsVisible = visible))
        }
    }
}
