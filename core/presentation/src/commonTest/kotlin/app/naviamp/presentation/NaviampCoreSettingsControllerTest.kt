package app.naviamp.presentation

import app.naviamp.domain.settings.CacheSettings
import app.naviamp.domain.settings.DefaultAudioPrefetchDepth
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.AlbumArtworkPreference
import app.naviamp.domain.settings.albumArtworkPreference
import app.naviamp.domain.settings.HomeSectionPageLayout
import app.naviamp.domain.settings.homeSectionPresentation
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.domain.settings.effectiveSonicSimilarityEnabled
import app.naviamp.domain.settings.normalized
import app.naviamp.domain.cache.StorageCacheStats
import app.naviamp.ui.NaviampDownloadedTrackUi
import app.naviamp.ui.NaviampSettingId
import app.naviamp.ui.NaviampSettingIds
import app.naviamp.ui.SharedTrackRowUi
import app.naviamp.ui.NaviampStorageLocationUi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class NaviampCoreSettingsControllerTest {
    @Test
    fun savesAlbumArtworkChoiceForTheCurrentSourceAndCanClearIt() {
        val fixture = fixture()
        fixture.store.updateShell { shell ->
            shell.copy(connectionSettings = shell.connectionSettings.copy(currentSourceId = "source-a"))
        }

        fixture.controller.saveAlbumArtworkPreference("edition-1", AlbumArtworkPreference.Track)
        assertEquals(AlbumArtworkPreference.Track,
            fixture.savedInterface.last().albumArtworkPreference("source-a", "edition-1"))
        fixture.controller.saveAlbumArtworkPreference("edition-1", AlbumArtworkPreference.Inherit)
        assertEquals(AlbumArtworkPreference.Inherit,
            fixture.savedInterface.last().albumArtworkPreference("source-a", "edition-1"))
        assertTrue(fixture.savedInterface.last().albumArtworkOverrides.isEmpty())
    }

    @Test
    fun onlyPortablePrefetchDepthChangesMarkCacheSettingsForSync() {
        val fixture = fixture()

        fixture.controller.dispatch(NaviampCoreCommand.Settings.ChangeCache(CacheSettings(maxAudioCacheBytes = 1L shl 31)))
        assertEquals(0, fixture.localChanges.size, "Storage budgets are device-local")
        fixture.controller.dispatch(NaviampCoreCommand.Settings.ChangeCache(
            fixture.store.state.value.shell.cache.settings.copy(meteredAudioPrefetchDepth = 0),
        ))

        assertEquals(1, fixture.localChanges.size)
        assertEquals(0, fixture.store.state.value.shell.cache.settings.meteredAudioPrefetchDepth)
        assertEquals(DefaultAudioPrefetchDepth, fixture.savedCache.last().unmeteredAudioPrefetchDepth)
    }

    @Test
    fun dedicatedHomeSectionPageLayoutIsPersistedInInterfaceSettings() {
        val fixture = fixture()

        fixture.controller.dispatch(
            NaviampCoreCommand.Settings.ChangeHomeSectionPageLayout(
                sectionId = "navibeat-mixes",
                layout = HomeSectionPageLayout.List,
            ),
        )

        val saved = fixture.savedInterface.single()
        assertEquals(HomeSectionPageLayout.List, saved.homeSectionPresentation("navibeat-mixes").pageLayout)
        assertEquals(saved, fixture.store.state.value.shell.general.interfaceSettings)
    }

    @Test
    fun appliesAndPublishesSettingsThroughCommonPolicyControllers() {
        val fixture = fixture()
        val interfaceSettings = InterfaceSettings()
        val playbackSettings = PlaybackSettings(volumePercent = 47)
        val cacheSettings = CacheSettings(
            customDownloadDirectory = "  /downloads  ",
            maxDownloadBytes = 12_000,
            maxAudioCacheBytes = 8_000,
        )

        fixture.controller.dispatch(NaviampCoreCommand.Settings.ChangeInterface(interfaceSettings))
        fixture.controller.dispatch(NaviampCoreCommand.Settings.ChangePlayback(playbackSettings, redownload = false))
        fixture.controller.dispatch(NaviampCoreCommand.Settings.ChangeCache(cacheSettings))

        assertEquals(interfaceSettings.normalized(), fixture.savedInterface.single())
        assertEquals(47, fixture.store.state.value.shell.playback.settings.volumePercent)
        assertEquals("/downloads", fixture.store.state.value.shell.cache.settings.customDownloadDirectory)
        assertEquals(cacheSettings.normalized().maxDownloadBytes, fixture.store.state.value.shell.downloads.maxDownloadBytes)
        assertEquals(
            cacheSettings.normalized().maxAudioCacheBytes,
            fixture.store.state.value.shell.downloads.offlineDashboard.maxAudioCacheBytes,
        )
        assertEquals(fixture.store.state.value.shell.playback.settings, fixture.savedPlayback.single())
        assertEquals(fixture.store.state.value.shell.cache.settings, fixture.savedCache.single())
    }

    @Test
    fun changingPlaybackSettingsPublishesThePreviousAndSavedSettingsForImmediateSideEffects() {
        val fixture = fixture()
        fixture.store.updateShell { it.copy(playback = it.playback.copy(settings =
            it.playback.settings.copy(sonicSimilarityEnabled = true))) }
        val requested = PlaybackSettings(
            sonicSimilarityEnabled = false,
            sonicSimilarityPreferenceConfigured = true,
        )

        fixture.controller.dispatch(
            NaviampCoreCommand.Settings.ChangePlayback(requested, redownload = false),
        )

        val (previous, current) = fixture.playbackChanges.single()
        assertTrue(previous.effectiveSonicSimilarityEnabled())
        assertFalse(current.effectiveSonicSimilarityEnabled())
        assertEquals(fixture.savedPlayback.single(), current)
    }

    @Test
    fun storageLocationsUpdateTheSameCoreCacheSettingsTransaction() {
        val fixture = fixture()

        fixture.controller.dispatch(
            NaviampCoreCommand.Settings.ChangeDownloadLocation(
                NaviampStorageLocationUi("downloads", "Downloads", "/media/downloads"),
            ),
        )
        fixture.controller.dispatch(
            NaviampCoreCommand.Settings.ChangeAudioCacheLocation(
                NaviampStorageLocationUi("cache", "Cache", "/media/cache"),
            ),
        )

        val settings = fixture.store.state.value.shell.cache.settings
        assertEquals("/media/downloads", settings.customDownloadDirectory)
        assertEquals("/media/cache", settings.customAudioCacheDirectory)
        assertEquals("downloads", fixture.store.state.value.shell.cache.selectedDownloadLocationId)
        assertEquals("cache", fixture.store.state.value.shell.cache.selectedAudioCacheLocationId)
    }

    @Test
    fun statsOverlayIsCoreProductState() {
        val fixture = fixture()

        fixture.controller.dispatch(NaviampCoreCommand.Settings.OpenStats)
        assertTrue(fixture.store.state.value.overlays.statsForNerdsVisible)

        fixture.controller.dispatch(NaviampCoreCommand.Settings.CloseStats)
        assertFalse(fixture.store.state.value.overlays.statsForNerdsVisible)
    }

    @Test
    fun maintenanceRunsAsADeferredCoreTransactionAndPublishesItsResult() = runTest {
        val fixture = fixture(
            maintenance = { operation -> NaviampCoreMaintenanceResult("Completed $operation") },
        )
        val router = NaviampCoreCommandRouter(this, listOf(fixture.controller))

        router.dispatch(NaviampCoreCommand.Settings.ClearLibrary)
        advanceUntilIdle()

        assertEquals(app.naviamp.ui.NaviampStatusMessage.LibraryIndexCleared, fixture.store.state.value.overlays.status?.message)
    }

    @Test
    fun onlyAClearedLibraryIsReportedAndOnlyOnceItIsCleared() = runTest {
        val events = mutableListOf<String>()
        val fixture = fixture(
            maintenance = { events += "$it"; NaviampCoreMaintenanceResult("Completed") },
            onLibraryCleared = { events += "reported" },
        )

        fixture.controller.execute(NaviampCoreCommand.Settings.ClearCache)
        fixture.controller.execute(NaviampCoreCommand.Settings.ClearLibrary)

        assertEquals(listOf("ClearCache", "ClearLibrary", "reported"), events)
    }

    @Test
    fun maintenanceShowsWhileItRunsAndStartsOnlyOnce() = runTest(timeout = 20.seconds) {
        val gate = CompletableDeferred<Unit>()
        val started = mutableListOf<NaviampCoreMaintenanceOperation>()
        val fixture = fixture(maintenance = {
            started += it
            gate.await()
            NaviampCoreMaintenanceResult("Completed")
        })
        fun running() = fixture.store.state.value.shell.general.runningMaintenance
        val router = NaviampCoreCommandRouter(this, listOf(fixture.controller))

        router.dispatch(NaviampCoreCommand.Settings.ClearLibrary)
        runCurrent()
        assertEquals(NaviampSettingIds.DiagnosticsClearLibrary, running())
        router.dispatch(NaviampCoreCommand.Settings.ClearLibrary)
        router.dispatch(NaviampCoreCommand.Settings.ResetDatabase)
        runCurrent()
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf(NaviampCoreMaintenanceOperation.ClearLibrary), started)
        assertEquals(null, running())
        router.dispatch(NaviampCoreCommand.Settings.ClearCache)
        advanceUntilIdle()
        assertEquals(NaviampCoreMaintenanceOperation.ClearCache, started.last())
    }

    @Test
    fun maintenanceThatFailsCanBeStartedAgain() = runTest(timeout = 20.seconds) {
        var attempts = 0
        val seen = mutableListOf<NaviampSettingId?>()
        lateinit var fixture: SettingsFixture
        fixture = fixture(maintenance = {
            seen += fixture.store.state.value.shell.general.runningMaintenance
            check(attempts++ > 0) { "The disk is full" }
            NaviampCoreMaintenanceResult("Completed")
        })

        assertFailsWith<IllegalStateException> { fixture.controller.execute(NaviampCoreCommand.Settings.ClearCache) }
        assertEquals(null, fixture.store.state.value.shell.general.runningMaintenance)
        fixture.controller.execute(NaviampCoreCommand.Settings.ClearCache)

        assertEquals(2, attempts)
        assertEquals(List(2) { NaviampSettingIds.DiagnosticsClearCache }, seen.toList<NaviampSettingId?>())
    }

    @Test
    fun maintenanceRepublishesStorageDiagnosticsAndClearsResetDownloads() = runTest {
        var resetCompleted = false
        val fixture = fixture(
            maintenance = {
                NaviampCoreMaintenanceResult(
                    status = "Database reset.",
                    storageStats = StorageCacheStats(),
                )
            },
            onDatabaseReset = { resetCompleted = true },
        )
        fixture.store.updateShell { shell ->
            shell.copy(
                downloads = shell.downloads.copy(
                    downloads = listOf(
                        NaviampDownloadedTrackUi(
                            id = "download",
                            track = SharedTrackRowUi("track", "Track", "Artist"),
                            sizeBytes = 42,
                        ),
                    ),
                    downloadBytes = 42,
                    offlineDashboard = shell.downloads.offlineDashboard.copy(
                        audioCacheCount = 2,
                        audioCacheBytes = 84,
                    ),
                ),
            )
        }

        fixture.controller.execute(NaviampCoreCommand.Settings.ResetDatabase)

        val shell = fixture.store.state.value.shell
        assertTrue(resetCompleted)
        assertTrue(shell.downloads.downloads.isEmpty())
        assertEquals(0L, shell.downloads.downloadBytes)
        assertEquals(0L, shell.downloads.offlineDashboard.audioCacheBytes)
        assertEquals("0 B", shell.cache.downloadsDiagnostics.sections.single().rows[1].second)
    }

    @Test
    fun refreshLibraryUsesTheCoreCatalogTransactionInsteadOfTheNativeMaintenancePort() = runTest {
        var refreshed = false
        var maintenanceCalled = false
        val fixture = fixture(
            maintenance = {
                maintenanceCalled = true
                NaviampCoreMaintenanceResult("Unexpected")
            },
            refreshLibrary = { refreshed = true },
        )

        fixture.controller.execute(NaviampCoreCommand.Settings.RefreshLibrary)

        assertTrue(refreshed)
        assertFalse(maintenanceCalled)
        assertEquals(app.naviamp.ui.NaviampStatusMessage.LibraryRefreshed, fixture.store.state.value.overlays.status?.message)
    }

    private fun fixture(
        maintenance: suspend (NaviampCoreMaintenanceOperation) -> NaviampCoreMaintenanceResult = {
            NaviampCoreMaintenanceResult("Completed")
        },
        refreshLibrary: suspend () -> Unit = {},
        onDatabaseReset: suspend () -> Unit = {},
        onLibraryCleared: () -> Unit = {},
    ): SettingsFixture {
        val store = NaviampCoreStateStore()
        val savedInterface = mutableListOf<InterfaceSettings>()
        val savedPlayback = mutableListOf<PlaybackSettings>()
        val savedCache = mutableListOf<CacheSettings>()
        val playbackChanges = mutableListOf<Pair<PlaybackSettings, PlaybackSettings>>()
        val localChanges = mutableListOf<Unit>()
        return SettingsFixture(
            localChanges = localChanges,
            store = store,
            savedInterface = savedInterface,
            savedPlayback = savedPlayback,
            savedCache = savedCache,
            playbackChanges = playbackChanges,
            controller = NaviampCoreSettingsController(
                stateStore = store,
                interfaceStore = NaviampCoreInterfaceSettingsStore(savedInterface::add),
                playbackSettings = NaviampCorePlaybackSettingsPort { settings, _ ->
                    settings.normalized().also(savedPlayback::add)
                },
                cacheSettings = NaviampCoreCacheSettingsPort { settings ->
                    settings.normalized().also(savedCache::add)
                },
                maintenancePort = NaviampCoreMaintenancePort(maintenance),
                refreshLibrary = refreshLibrary,
                onDatabaseReset = onDatabaseReset,
                onLibraryCleared = onLibraryCleared,
                onLocalSettingsChanged = { localChanges += Unit },
                onPlaybackSettingsChanged = { previous, current ->
                    playbackChanges += previous to current
                },
            ),
        )
    }
}

private data class SettingsFixture(
    val store: NaviampCoreStateStore,
    val savedInterface: List<InterfaceSettings>,
    val savedPlayback: List<PlaybackSettings>,
    val savedCache: List<CacheSettings>,
    val playbackChanges: List<Pair<PlaybackSettings, PlaybackSettings>>,
    val controller: NaviampCoreSettingsController,
    val localChanges: List<Unit>,
)
