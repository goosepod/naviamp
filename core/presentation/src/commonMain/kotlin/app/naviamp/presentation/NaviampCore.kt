package app.naviamp.presentation
import app.naviamp.ui.toSharedRoute
import app.naviamp.domain.isInternetRadioTrack

import app.naviamp.app.NaviampConnectionController
import app.naviamp.app.NaviampConnectionRuntimeState
import app.naviamp.app.NaviampLivePlaybackController
import app.naviamp.app.NaviampLivePlaybackState
import app.naviamp.app.NaviampNavigationController
import app.naviamp.app.NaviampPlaybackQueueCoordinator
import app.naviamp.app.NaviampPlaybackOutputSelectionController
import app.naviamp.app.NaviampCastMediaEndpointController
import app.naviamp.app.NaviampCastMediaLeaseController
import app.naviamp.app.NaviampCastSessionController
import app.naviamp.app.NaviampRecentRadioStreamController
import app.naviamp.domain.Artist
import app.naviamp.domain.Track
import app.naviamp.domain.app.NaviampNavigationState
import app.naviamp.domain.connect.NaviampConnectDeviceCapability
import app.naviamp.domain.library.FavoriteChecker
import app.naviamp.domain.playback.AudioOutputDevice
import app.naviamp.domain.playback.PlaybackProfileTarget
import app.naviamp.domain.playback.PlaybackProfileTargetType
import app.naviamp.domain.playback.PlaybackProgress
import app.naviamp.domain.playback.VoicePlayRequest
import app.naviamp.domain.playback.VoiceQueuePlacement
import app.naviamp.domain.playback.options
import app.naviamp.domain.settings.hasStoredCredentials
import app.naviamp.domain.settings.toConnectionFormState
import app.naviamp.domain.settings.toSettingsSyncServerProfile
import app.naviamp.domain.settings.GlobalShortcutAction
import app.naviamp.domain.settings.GlobalShortcutVolumeStepPercent
import app.naviamp.ui.GlobalShortcutRegistrationUi
import app.naviamp.ui.NowPlayingPlaybackAction
import app.naviamp.ui.NowPlayingPlaybackActionRequest
import app.naviamp.ui.NaviampShellCapabilitiesUi
import app.naviamp.ui.SharedRoute
import app.naviamp.ui.toSharedMediaItemUi
import app.naviamp.ui.toCacheSettingsUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class NaviampCoreInitialState(
    val product: NaviampCoreState = NaviampCoreState(),
    val navigation: NaviampNavigationState = NaviampNavigationState(),
    val playback: NaviampLivePlaybackState = NaviampLivePlaybackState(),
    val connection: NaviampConnectionRuntimeState = NaviampConnectionRuntimeState(),
    val connectionInventory: NaviampCoreConnectionInventory = NaviampCoreConnectionInventory(),
)

/**
 * Applies host capability facts to every derived shared UI slice in one Core-owned operation.
 * Hosts must never set individual feature rows or menus themselves.
 */
fun NaviampCoreInitialState.withShellCapabilities(
    capabilities: NaviampShellCapabilitiesUi,
    audioOutputDeviceSelectionAvailable: Boolean = false,
    audioOutputDevices: List<AudioOutputDevice> = emptyList(),
): NaviampCoreInitialState = copy(
    product = product.copy(
        shell = product.shell.copy(
            capabilities = capabilities,
            connectionSettings = product.shell.connectionSettings.copy(
                capabilities = capabilities.connection,
            ),
            playback = product.shell.playback.copy(
                replayGainAvailable = capabilities.replayGain,
                gaplessAvailable = capabilities.gapless,
                crossfadeAvailable = capabilities.crossfade,
                stereoDownmixAvailable = capabilities.stereoDownmix,
                resumeOnOutputReconnectAvailable = capabilities.resumeOnOutputReconnect,
                equalizerAvailable = capabilities.equalizer,
                audioOutputDeviceSelectionAvailable = audioOutputDeviceSelectionAvailable,
                audioOutputDevices = audioOutputDevices,
                sonicSimilarityAvailable = capabilities.sonicSimilarity,
                softwareVolumeControlAvailable = capabilities.softwareVolumeControl,
                hoverTooltipsAvailable = capabilities.hoverTooltips,
                showMobileNetworkQuality = capabilities.showMobileNetworkQuality,
            ),
            cache = product.shell.cache.copy(fileSelectionAvailable = capabilities.fileSelection),
            shellChrome = product.shell.shellChrome.copy(
                supportsDownloads = capabilities.downloads,
                supportsApplicationUpdates = capabilities.applicationUpdates,
            ),
        ),
        settingsSync = product.settingsSync.copy(
            available = capabilities.settingsImportExport && capabilities.fileSelection,
        ),
    ),
)

/**
 * One host-neutral Naviamp product composition.
 *
 * Hosts construct [NaviampCoreServices], mount the shared application, and forward lifecycle or
 * native playback observations through this facade. They never assemble product controllers.
 */
class NaviampCore private constructor(
    val stateStore: NaviampCoreStateStore,
    val playbackProgress: StateFlow<PlaybackProgress>,
    val actions: NaviampCoreActions,
    val commands: NaviampCoreCommandHandler,
    private val closeCommands: () -> Unit,
    private val playbackController: NaviampCorePlaybackController,
    private val nowPlayingController: NaviampCoreNowPlayingMediaController,
    private val nowPlayingPresenter: NaviampCoreNowPlayingPresenter,
    private val providerSessionLifecycle: NaviampCoreProviderSessionLifecycle,
    private val connectionAttemptLog: NaviampConnectionAttemptLog,
    /** Starts offline reconnection and storage upkeep once; runtime-owned like provider-session renewal. */
    private val startBackgroundWork: (CoroutineScope) -> Unit = {},
    private val runtimeScope: CoroutineScope,
    private val homeController: NaviampCoreHomeController,
    private val favoriteSync: NaviampCoreFavoriteSyncController,
    private val providerSource: NaviampCoreMediaProviderSource,
    private val namedMedia: NaviampCoreNamedMediaController,
    private val sidecars: NaviampCoreNowPlayingSidecarPort,
    private val samplePlayback: NaviampCoreSamplePlaybackController,
    private val diagnostics: NaviampCoreDiagnosticsPort,
    private val connectController: NaviampCoreConnectController?,
    private val castController: NaviampCoreCastController?,
    private val castPicker: NaviampCoreCastPickerController?,
    private val showCastRoutePicker: (() -> Unit)?,
    internal val playbackOutputs: NaviampPlaybackOutputSelectionController,
    internal val vehicleArtwork: NaviampVehicleArtworkSource?,
    internal val vehicleCollections: NaviampVehicleCollectionAccess,
    internal val vehicleLibrary: (app.naviamp.ui.NaviampVehicleLibraryLabels) -> NaviampVehicleLibraryAccess,
    internal val vehicleDownloads: (app.naviamp.ui.NaviampVehicleLibraryLabels, app.naviamp.ui.NaviampVehicleDownloadsLabels) -> NaviampVehicleDownloadsAccess,
    /** Decides when the shared shell may announce an available update on this device. */
    val updateNotices: app.naviamp.ui.NaviampUpdateNoticeScheduler,
) {
    val state: StateFlow<NaviampCoreState> = stateStore.state

    /**
     * The progress timeline every host's shared Now Playing UI presents: local engine progress, or
     * the attached Connect target's reported position extrapolated while it plays.
     * [playbackProgress] remains the local engine's progress.
     */
    val presentedPlaybackProgress: StateFlow<PlaybackProgress> = naviampPresentedPlaybackProgress(
        scope = runtimeScope,
        local = playbackProgress,
        remote = state.map { it.shell.connect.remoteNowPlaying }.remoteProgressReports(),
    )

    fun dispatch(command: NaviampCoreCommand) = commands.dispatch(command)

    fun handleGlobalShortcut(action: GlobalShortcutAction): NaviampCoreHostShortcutEffect? {
        if (action == GlobalShortcutAction.BringToFront) return NaviampCoreHostShortcutEffect.BringToFront
        val request = when (action) {
            GlobalShortcutAction.PlayPause -> NowPlayingPlaybackActionRequest(NowPlayingPlaybackAction.TogglePlayPause)
            GlobalShortcutAction.NextTrack -> NowPlayingPlaybackActionRequest(NowPlayingPlaybackAction.Next)
            GlobalShortcutAction.Previous -> NowPlayingPlaybackActionRequest(NowPlayingPlaybackAction.Previous)
            GlobalShortcutAction.VolumeUp,
            GlobalShortcutAction.VolumeDown,
            -> {
                val current = state.value.shell.playback.settings.volumePercent
                val delta = if (action == GlobalShortcutAction.VolumeUp) {
                    GlobalShortcutVolumeStepPercent
                } else {
                    -GlobalShortcutVolumeStepPercent
                }
                NowPlayingPlaybackActionRequest(
                    NowPlayingPlaybackAction.ChangeVolume,
                    volumePercent = (current + delta).coerceIn(0, 100),
                )
            }
            GlobalShortcutAction.BringToFront -> error("Handled above")
        }
        dispatch(NaviampCoreCommand.NowPlaying.Playback(request))
        return null
    }

    fun updateGlobalShortcutStatuses(statuses: Map<GlobalShortcutAction, GlobalShortcutRegistrationUi>) {
        stateStore.updateShell { shell ->
            shell.copy(general = shell.general.copy(globalShortcutStatuses = statuses))
        }
    }

    suspend fun execute(command: NaviampCoreCommand): NaviampCoreCommandResult =
        commands.execute(command)

    /**
     * Plays what a listener asked for by voice. Every host's assistant, media-session search and
     * structured action enters here; the result is ready to report without further interpretation.
     */
    suspend fun playVoiceRequest(request: VoicePlayRequest): NaviampNamedMediaResult = namedMedia.play(request)

    /** Plays what an assistant confirmed earlier with [resolveVoiceRequest], or [request] as said. */
    suspend fun playVoiceRequest(request: VoicePlayRequest, confirmed: NaviampVoiceItemReference?): NaviampNamedMediaResult =
        namedMedia.play(request, confirmed)

    /**
     * Finds what a voice request names without playing it, for an assistant's confirm-and-choose step.
     * An item the assistant already holds ([confirmed]) is accepted when Core still knows it.
     */
    suspend fun resolveVoiceRequest(request: VoicePlayRequest, confirmed: NaviampVoiceItemReference? = null): NaviampVoiceResolution =
        namedMedia.resolve(request, confirmed)

    /**
     * Starts a voice request on the runtime scope, for hosts whose entry point (an Activity intent)
     * may be destroyed before playback starts. A failure is shown through the shared status notice.
     */
    fun startVoiceRequest(request: VoicePlayRequest) {
        runtimeScope.launch { namedMedia.play(request) }
    }

    fun updateLivePlayback(transform: (NaviampLivePlaybackState) -> NaviampLivePlaybackState) {
        playbackController.updateLiveState(transform)
    }

    suspend fun onTrackChanged(track: Track?) {
        nowPlayingController.onTrackChanged(track)
    }

    fun publishNowPlaying() {
        nowPlayingPresenter.publish(playbackController.currentDisplay())
    }

    fun playbackDiagnostics(): List<Pair<String, String>> = playbackController.diagnostics()

    fun statsForNerdsDiagnostics() = naviampCoreDiagnostics(
        shell = state.value.shell,
        provider = providerSource.current(),
        sidecars = sidecars.snapshot(),
        playbackEngineRows = playbackDiagnostics(),
        playbackProfile = playbackController.playbackProfileDiagnostics(),
        external = diagnostics.snapshot(),
        connectionAttemptRows = connectionAttemptLog.diagnosticRows(),
    )

    /** Uses the same storage facts as Stats for Nerds, only while Settings is mounted. */
    internal suspend fun maintainSettingsStorage() {
        while (currentCoroutineContext().isActive) {
            val stats = runCatching { diagnostics.snapshot().storage }.getOrNull()
            if (stats != null) {
                stateStore.updateShell { shell ->
                    val refreshed = shell.cache.settings.toCacheSettingsUi(stats, shell.capabilities)
                    shell.copy(
                        cache = shell.cache.copy(
                            audioCacheDiagnostics = refreshed.audioCacheDiagnostics,
                            downloadsDiagnostics = refreshed.downloadsDiagnostics,
                        ),
                        playback = shell.playback.copy(downloadBytes = stats.downloadBytes),
                    )
                }
            }
            delay(2_000L)
        }
    }

    fun tickSleepTimer(nowEpochMillis: Long) {
        playbackController.tickSleepTimer(nowEpochMillis)
    }

    fun expireSleepTimer() {
        playbackController.expireSleepTimer()
    }

    private var closed = false

    suspend fun shutdown() {
        if (closed) return
        castPicker?.close()
        try {
            try { castController?.shutdown() } finally { playbackController.saveSessionBeforeClosing() }
        } finally { close() }
    }

    fun close() {
        if (closed) return
        closed = true
        app.naviamp.domain.network.OfflineSessionGate.offline = false
        closeCommands()
        try {
            providerSessionLifecycle.close()
            samplePlayback.close()
            castPicker?.close()
            castController?.close()
            connectController?.close()
        } finally { runtimeScope.cancel() }
    }

    val castAvailable: Boolean get() = showCastRoutePicker != null || castPicker != null
    val castPickerState: StateFlow<app.naviamp.ui.NaviampCastPickerUi>? get() = castPicker?.state

    /** The shared "Play on" picker: This device, trusted Connect devices and Cast. */
    internal val outputPicker = NaviampCorePlaybackOutputPicker(
        scope = runtimeScope,
        coreState = stateStore.state,
        connect = connectController,
        castPicker = castPicker,
        showCastRoutePicker = showCastRoutePicker,
        outputs = playbackOutputs,
        selectCastTarget = { id, onAccepted -> selectCastTarget(id, onAccepted) },
        selectLocalCast = { selectLocalPlayback() },
    )
    val outputPickerState: StateFlow<app.naviamp.ui.NaviampPlaybackOutputPickerUi> get() = outputPicker.state

    /**
     * The Now Playing cast button: opens the shared picker when there are Connect devices or in-app
     * Cast discovery; otherwise the system Cast chooser, as before.
     */
    fun showCastPicker() { if (!closed) outputPicker.open() }
    fun dismissCastPicker() { outputPicker.dismiss() }
    fun retryCastDiscovery() { castPicker?.retry() }
    fun selectCastTarget(id: String, onAccepted: () -> Unit = {}) {
        if (closed) return
        stateStore.update { it.copy(playbackIntentGeneration = it.playbackIntentGeneration + 1L) }
        castPicker?.select(id, onAccepted)
    }

    fun selectLocalPlayback() {
        if (closed) return
        stateStore.update { it.copy(playbackIntentGeneration = it.playbackIntentGeneration + 1L) }
        if (castPicker != null) castPicker.selectLocal() else castController?.selectLocal()
    }

    /**
     * A `naviamp://connect` link the OS delivered, for example from the system camera (#715). The
     * shared Connect controller validates it and connects exactly as an in-app scan does.
     */
    fun openConnectLink(link: String) {
        if (closed) return
        connectController?.openConnectLink(link, fromOutsideApp = true)
    }

    /**
     * The host's app is (or is no longer) in front of the user. Connect advertises this device on the
     * network only while it is in use; hosts without a background state never call this.
     */
    fun onAppForegroundChanged(foreground: Boolean) {
        if (closed) return
        connectController?.onAppForegroundChanged(foreground)
    }

    /** Starts runtime-owned work once, including when an external surface launches without phone UI. */
    fun startRuntimeServices() {
        if (closed) return
        providerSessionLifecycle.start(runtimeScope)
        startBackgroundWork(runtimeScope)
    }

    /** A mounted surface may await renewal without owning or cancelling the runtime's job. */
    suspend fun maintainProviderSession() {
        if (closed) return
        startBackgroundWork(runtimeScope)
        providerSessionLifecycle.start(runtimeScope).join()
    }
    suspend fun maintainDiscoveryAcquisitions() = homeController.maintainDiscoveryAcquisitions()

    /** See [NaviampCoreFavoriteSyncController.keepInSync]. */
    internal suspend fun keepFavoritesInSync() = favoriteSync.keepInSync()

    companion object {
        fun create(
            scope: CoroutineScope,
            services: NaviampCoreServices,
            initialState: NaviampCoreInitialState = NaviampCoreInitialState(),
            actionAvailability: NaviampCoreActionAvailability = NaviampCoreActionAvailability(),
            onAsyncFailure: (NaviampCoreCommand, Throwable) -> Unit = { command, cause ->
                throw IllegalStateException("Core command failed: $command", cause)
            },
        ): NaviampCore {
            val runtimeScope = CoroutineScope(scope.coroutineContext + kotlinx.coroutines.SupervisorJob(scope.coroutineContext[kotlinx.coroutines.Job]))
            return try { createRuntime(runtimeScope, services, initialState, actionAvailability, onAsyncFailure) }
            catch (failure: Throwable) { runtimeScope.cancel(); throw failure }
        }

        private fun createRuntime(
            scope: CoroutineScope,
            services: NaviampCoreServices,
            initialState: NaviampCoreInitialState,
            actionAvailability: NaviampCoreActionAvailability,
            onAsyncFailure: (NaviampCoreCommand, Throwable) -> Unit,
        ): NaviampCore {
            val stateStore = NaviampCoreStateStore(initialState.product)
            // Native media services may publish text before, or without, any application composition.
            app.naviamp.ui.NaviampResourceLanguage.follow(
                scope,
                stateStore.state.map { it.shell.general.interfaceSettings.language }.distinctUntilChanged(),
            )
            val playbackProfiles = NaviampCorePlaybackProfileController(
                stateStore = stateStore,
                repository = services.playback.profiles,
            )
            val busyIndicator = NaviampCoreBusyIndicator(stateStore)
            val providerSource = naviampCoreRuntimeProviderSource(
                services = services,
                sourceId = { stateStore.state.value.shell.connectionSettings.currentSourceId },
                scope = scope,
                offline = { stateStore.state.value.shell.connectionSettings.connection.offline },
            )
            val navigationState = NaviampNavigationController(initialState.navigation)
            val livePlayback = NaviampLivePlaybackController(initialState.playback)
            val queue = NaviampPlaybackQueueCoordinator(livePlayback)
            val playbackOutputs = NaviampPlaybackOutputSelectionController()
            val routedPlaybackEffects = NaviampCoreOutputPlaybackEffects(services.playback.effects, playbackOutputs,
                services.playback.outputFade, shownQueue = { livePlayback.state.value.queue })
            var pauseMainForSample: () -> Unit = routedPlaybackEffects::pause
            val samplePlayback = NaviampCoreSamplePlaybackController(scope, services.playback.samples,
                providerSource, {
                    stateStore.state.value.shell.connect.remoteNowPlaying?.let {
                        if (it.isPlaying) app.naviamp.domain.playback.PlaybackState.Playing else app.naviamp.domain.playback.PlaybackState.Paused
                    } ?: livePlayback.state.value.playbackState
                }, { pauseMainForSample() }, publish = { sample ->
                    stateStore.updateShell { shell -> shell.copy(home = shell.home.copy(samplePlayback = sample)) }
                }, prepareMain = routedPlaybackEffects::prepareForPreview)
            routedPlaybackEffects.beforeStart = samplePlayback::stop
            val selectionStarted = {
                stateStore.update { it.copy(playbackSelectionGeneration = it.playbackSelectionGeneration + 1L) }
            }
            routedPlaybackEffects.onSelectionStarted = selectionStarted
            val savedFavorites = services.content.libraryIndex?.favorites
            // The pages that show hearts, and the sync, are created after the controllers that save some.
            var showHearts: NaviampCoreShowSavedHearts = { _, _ -> }
            val showSavedHearts: NaviampCoreShowSavedHearts = { sourceId, changes -> showHearts(sourceId, changes) }
            var syncFavoritesNow: () -> Unit = {}
            val deferredArtistNavigator = DeferredArtistNavigator()
            val mediaRegistry = NaviampCoreMediaRegistry()
            val pageHearts = NaviampCorePageHearts(mediaRegistry, savedFavorites, providerSource,
                { stateStore.state.value.shell.connectionSettings.currentSourceId }, services.clockEpochMillis, showSavedHearts)
            // The connection editor belongs to the route it was opened on; it is created below.
            var routeSelected: (app.naviamp.ui.SharedRoute) -> Unit = {}
            val navigation = NaviampCoreNavigationController(
                navigationState,
                stateStore,
                deferredArtistNavigator,
                onLeaveDiscovery = samplePlayback::stop,
                onRouteSelected = { route -> routeSelected(route.toSharedRoute()) },
                persistNowPlayingOpen = { open ->
                    val source = stateStore.state.value.shell.connectionSettings
                    if (!source.deletingCurrentSource) {
                        services.playback.sessions.updateNowPlayingOpen(open, source.currentSourceId)
                    }
                },
            )
            val mediaDetails = NaviampCoreMediaDetailController(
                stateStore,
                providerSource,
                navigation,
                scope,
                // Discovery is built from the offline-aware source, never the raw session provider.
                services.content.artistDiscovery.create(providerSource, showSavedHearts),
                mediaRegistry,
                playbackProfiles,
                pageHearts,
            )
            deferredArtistNavigator.target = mediaDetails

            var persistLibraryAlbumSortOrder: (app.naviamp.domain.settings.LibraryAlbumSortOrder) -> Unit = {}
            val catalog = NaviampCoreCatalogController(
                stateStore,
                providerSource,
                libraryGenreRefresh = services.content.libraryGenreRefresh,
                libraryIndex = services.content.libraryIndex,
                libraryLists = services.content.libraryLists,
                mediaRegistry = mediaRegistry,
                pageHearts = pageHearts,
                onLibraryAlbumSortOrderChanged = { persistLibraryAlbumSortOrder(it) },
                nowEpochMillis = services.clockEpochMillis,
                showSavedHearts = showSavedHearts,
                onRefreshRequested = { syncFavoritesNow() },
            )
            var notifyLocalSettingsChanged: () -> Unit = services.settings.sync.controller::markLocalChanged
            var completeDatabaseReset: suspend () -> Unit = {}
            var notifyPlaybackSettingsChanged: (app.naviamp.domain.settings.PlaybackSettings, app.naviamp.domain.settings.PlaybackSettings) -> Unit = { _, _ -> }
            val home = NaviampCoreHomeController(
                stateStore,
                providerSource,
                navigation,
                services.content.homeDate,
                services.content.homeSupplement,
                services.content.providerResponses,
                services.content.homeLibrary,
                services.content.sonicHomeDiscovery,
                mediaRegistry = mediaRegistry,
                favorites = savedFavorites,
                pageHearts = pageHearts,
                onRefreshRequested = { syncFavoritesNow() },
                externalUri = services.content.externalUri,
                openLibraryArtist = { mediaDetails.selectArtist(it.toSharedMediaItemUi()) },
                openLibraryAlbum = { album -> mediaDetails.selectAlbum(album.toSharedMediaItemUi(coverArtUrl = { id ->
                    id?.let { providerSource.current()?.coverArtUrl(it) }
                })) },
                playDiscoverySample = { samplePlayback.toggle(it) },
                stopDiscoverySample = samplePlayback::stop,
                acquisitionRepository = services.content.discoveryAcquisitions,
                nowMillis = services.clockEpochMillis,
            )
            val similarity = NaviampCoreSimilarityController(stateStore, providerSource) { provider ->
                livePlayback.state.value.currentTrack?.takeUnless { it.isInternetRadioTrack() }
                    ?: mediaRegistry.tracks().firstOrNull { !it.isInternetRadioTrack() }
                    ?: provider.tracks(limit = 1).firstOrNull { !it.isInternetRadioTrack() }
            }
            val settings = NaviampCoreSettingsController(
                stateStore,
                services.settings.interfaceSettings,
                services.playback.settings,
                services.settings.cacheSettings,
                services.settings.maintenance,
                refreshLibrary = {
                    syncFavoritesNow()
                    catalog.refreshLocalLibraryIndex()
                },
                testSimilarity = similarity::test,
                onDatabaseReset = { completeDatabaseReset() },
                onLibraryCleared = { scope.launch { catalog.openAfterClear() } },
                onLocalSettingsChanged = { notifyLocalSettingsChanged() },
                onInterfaceSettingsChanged = { interfaceSettings ->
                    catalog.interfaceSettingsChanged(interfaceSettings)
                    scope.launch { catalog.showAlbumSortOrder() }
                    mediaDetails.interfaceSettingsChanged(interfaceSettings)
                    home.interfaceSettingsChanged(interfaceSettings)
                },
                onPlaybackSettingsChanged = { previous, current ->
                    notifyPlaybackSettingsChanged(previous, current)
                },
            )
            persistLibraryAlbumSortOrder = { order ->
                settings.dispatch(
                    NaviampCoreCommand.Settings.ChangeInterface(
                        stateStore.state.value.shell.general.interfaceSettings.copy(libraryAlbumSortOrder = order),
                    ),
                )
            }
            // One saved copy, shared so changes made on playlist pages reach Add to playlists.
            val playlistMemberships = services.content.providerResponses?.playlistMembershipIndex()
                ?: app.naviamp.domain.cache.PlaylistMembershipIndex()
            val playlistBrowse = NaviampCorePlaylistBrowseController(
                stateStore,
                providerSource,
                navigation,
                services.content.playlistSupplement,
                mediaRegistry = mediaRegistry,
                pageHearts = pageHearts,
                playbackProfiles = playbackProfiles,
                savedPlaylists = services.content.providerResponses?.savedPlaylistList()
                    ?: app.naviamp.domain.cache.SavedPlaylistList(),
                savedMemberships = playlistMemberships,
                offlinePlaylists = NaviampCoreOfflinePlaylistSource(services.downloads.offlinePlaylists) { sourceId ->
                    services.downloads.storage.availableDownloads(sourceId)
                        ?.filter { it.sizeBytes > 0L }?.mapTo(mutableSetOf()) { it.track.id.value }
                },
            )
            val radio = NaviampCoreInternetRadioController(
                stateStore,
                providerSource,
                services.radio.playback,
                services.radio.recents,
                onPlaybackStarted = { station ->
                    selectionStarted()
                    samplePlayback.stop()
                    val track = app.naviamp.domain.radio.internetRadioTrack(station)
                    queue.startQueue(listOf(track), 0)
                    livePlayback.updateCurrentTrack(track)
                    livePlayback.updateCurrentStation(station)
                    navigation.openNowPlaying()
                },
                onRecentsChanged = { notifyLocalSettingsChanged() },
            )
            val visualizerSettings = object : NaviampCoreVisualizerSettingsPort {
                override fun save(visualizer: app.naviamp.ui.NaviampVisualizer) {
                    services.playback.visualizerSettings.save(visualizer)
                    notifyLocalSettingsChanged()
                }
            }
            val nowPlayingPresenter = NaviampCoreNowPlayingPresenter(
                stateStore,
                providerSource,
                livePlayback,
                queue,
                routedPlaybackEffects,
                services.playback.sidecars,
                services.downloads.network,
                radio::stations,
            )
            val queueUndo = NaviampCoreQueueUndoController(
                scope = scope,
                stateStore = stateStore,
                playback = livePlayback,
                queue = queue,
                effects = routedPlaybackEffects,
                playbackOutput = { playbackOutputs.state.value },
                publishNowPlaying = nowPlayingPresenter::publish,
            )
            val queuePlayback = NaviampCoreQueuePlaybackController(
                playback = livePlayback,
                queue = queue,
                effects = routedPlaybackEffects,
                publishNowPlaying = nowPlayingPresenter::publish,
                openNowPlaying = navigation::openNowPlaying,
                activeSourceId = { stateStore.state.value.shell.connectionSettings.currentSourceId },
                profiles = services.playback.profiles,
                undo = queueUndo,
            )
            val downloads = NaviampCoreDownloadsController(
                scope,
                stateStore,
                providerSource,
                services.downloads.storage,
                services.downloads.transfer,
                services.downloads.keepDownloaded,
                NaviampCoreDownloadedPlaybackPort { tracks, index -> queuePlayback.play(tracks, index) },
                services.downloads.network,
                services.downloads.offlinePlaylists,
                awaitSavedHearts = { savedFavorites?.awaitSavedHearts() },
                onPlaylistContentsChanged = playlistBrowse::forgetContents,
            )
            val storageReclaimer = NaviampCoreStorageReclaimer(
                livePlayback.state, downloads.downloading, catalog.librarySyncs, stateStore.state,
                services.settings.convertSavedLibrary, services.settings.removeStorageLeftovers, services.settings.reclaimStorageSpace)
            val publishPlaylistQueueUpdate: () -> Unit = nowPlayingPresenter::publish
            val playlistTransactions = NaviampCorePlaylistTransactionController(
                stateStore,
                providerSource,
                playlistBrowse,
                playback = NaviampCorePlaylistPlaybackPort { playlist, tracks, shuffle ->
                    queuePlayback.play(
                        tracks = tracks,
                        shuffle = shuffle,
                        groupTarget = PlaybackProfileTarget(
                            PlaybackProfileTargetType.Playlist,
                            playlist.id,
                        ),
                        groupLabel = playlist.name,
                    )
                },
                queue = NaviampCorePlaylistQueuePort { playlist, tracks ->
                    val update = queuePlayback.addToQueue(
                        tracks = tracks,
                        groupTarget = PlaybackProfileTarget(
                            PlaybackProfileTargetType.Playlist,
                            playlist.id,
                        ),
                        groupLabel = playlist.name,
                    )
                    if (update.tracksChanged) {
                        routedPlaybackEffects.applyQueue(update.queue, clearPreparedNext = true)
                        publishPlaylistQueueUpdate()
                    }
                },
                NaviampCorePlaylistDownloadPort(downloads::downloadPlaylist),
                services.playlists.history,
                services.connection,
                services.playlists.preview,
                navigation::openNowPlaying,
                downloads::playlistTracksChanged,
                playbackProfiles,
                syncLibrary = catalog::syncSmartPlaylistPreview,
                messages = services.playlists.messages,
            )
            val playback = NaviampCorePlaybackController(
                scope,
                stateStore,
                providerSource,
                livePlayback,
                queue,
                routedPlaybackEffects,
                services.playback.settings,
                services.playback.sidecars,
                services.playback.sessions,
                nowPlayingPresenter,
                services.clockEpochMillis,
                onTrackPlayed = { sourceId, track, playedAt ->
                    scope.launch { home.recordPlayedTrack(sourceId, track, playedAt) }
                },
                queueUndo = queueUndo,
            )
            notifyPlaybackSettingsChanged = playback::playbackSettingsChanged
            val generatedRadioRecents = NaviampRecentRadioStreamController(
                load = services.radio.generatedRecents.load,
                save = services.radio.generatedRecents.save,
                onChanged = { notifyLocalSettingsChanged() },
                currentSourceId = { stateStore.state.value.shell.connectionSettings.currentSourceId },
                nowEpochMillis = services.clockEpochMillis,
            )
            val mediaTransactions = NaviampCoreMediaTransactions(
                scope,
                stateStore,
                busyIndicator,
                providerSource,
                mediaRegistry,
                livePlayback,
                queue,
                routedPlaybackEffects,
                queuePlayback,
                downloads,
                mediaDetails,
                generatedRadioRecents,
                services.content.externalUri,
                services.favoritedAtIso8601,
                { nowPlayingPresenter.publish(playback.currentDisplay()) },
                navigation::openNowPlaying,
                favoriteArtistActivity = services.content.homeLibrary,
                onFavoriteArtistsChanged = { scope.launch { home.refreshFavoriteArtists() } },
                savedFavorites = savedFavorites,
                pageHearts = pageHearts,
                queueUndo = queueUndo,
                onPlaylistContentsChanged = playlistBrowse::forgetContents,
                onAlbumDownloadFinished = { album, outcome ->
                    scope.launch {
                        val result = services.playlists.messages.downloadResult(album.title, outcome)
                        mediaDetails.showAlbumDownloadResult(album.id.value, result?.let(app.naviamp.ui.NaviampLabel::Resolved))
                    }
                },
            )
            showHearts = mediaTransactions::showSavedHearts
            val favoriteSync = NaviampCoreFavoriteSyncController(
                stateStore,
                services.content.providerSource,
                services.providerActions,
                checker = savedFavorites?.let { FavoriteChecker(it, services.clockEpochMillis) },
                savedName = { sourceId, key -> savedFavorites?.savedName(sourceId, key) },
                onHeartsChanged = showSavedHearts,
                onChecked = { sourceId, wasAnswered ->
                    // Also of a check that was stopped or failed: it can have been saved before that.
                    mediaTransactions.showSavedHeartsOfLoadedItems(sourceId)
                    scope.launch { home.favoritesChecked(sourceId, wasAnswered) }
                },
            )
            syncFavoritesNow = favoriteSync::syncNow
            val playlistMembership = NaviampCorePlaylistMembershipCoordinator(
                providerSource = providerSource,
                currentEditor = { stateStore.state.value.shell.playlistMembership },
                publish = { editor -> stateStore.updateShell { it.copy(playlistMembership = editor) } },
                onPlaylistChanged = downloads::playlistTracksChanged,
                onContentsReconciled = playlistBrowse::reconcileContents,
                onPlaylistCreated = playlistBrowse::publishCreated,
                offline = stateStore::connectionOffline,
                savedMemberships = playlistMemberships,
                readContents = pageHearts::playlistTracks,
            )
            val nowPlaying = NaviampCoreNowPlayingMediaController(
                stateStore,
                providerSource,
                livePlayback,
                queue,
                routedPlaybackEffects,
                nowPlayingPresenter,
                playback,
                services.playback.settings,
                visualizerSettings,
                services.playback.sidecars,
                downloads,
                mediaDetails,
                navigation,
                radio,
                mediaTransactions,
                mediaTransactions,
                onPlaylistContentsReconciled = playlistBrowse::reconcileContents,
                onPlaylistCreated = playlistBrowse::publishCreated,
                membershipCoordinator = playlistMembership,
                queueUndo = queueUndo,
                onPlaylistContentsChanged = playlistBrowse::forgetContents,
            )
            val connectCatalog = NaviampCoreConnectCatalogController(
                providerSource = providerSource,
                media = mediaTransactions,
                radio = radio,
                registry = mediaRegistry,
            )
            val recentRadio = NaviampCoreRecentRadioController(
                recents = generatedRadioRecents,
                media = mediaTransactions,
            )
            val mixServices = services.mixes.create(providerSource, showSavedHearts)
            val standardMixes = NaviampCoreStandardMixController(
                stateStore,
                providerSource,
                mixServices.artist,
                mixServices.album,
                mixServices.genre,
                playback = object : NaviampCoreStandardMixPlaybackPort {
                    override suspend fun playArtistMix(artists: List<app.naviamp.domain.Artist>, seedTracks: List<app.naviamp.domain.Track>) {
                        mediaTransactions.startArtistMix(artists, seedTracks)
                    }

                    override suspend fun playAlbumMix(albums: List<app.naviamp.domain.Album>, seedTracks: List<app.naviamp.domain.Track>) {
                        mediaTransactions.startAlbumMix(albums, seedTracks)
                    }

                    override suspend fun playGenreMix(genres: List<app.naviamp.domain.Genre>) {
                        mediaTransactions.startGenreMix(genres)
                    }

                    override suspend fun playGenreSongs(tracks: List<app.naviamp.domain.Track>, startIndex: Int) {
                        mediaTransactions.play(tracks, startIndex)
                    }
                },
            )
            val sonicBuilders = NaviampCoreSonicBuilderController(
                stateStore,
                providerSource,
                playlistBrowse,
                playback = NaviampCoreSonicPlaybackPort { tracks, _ -> mediaTransactions.play(tracks) },
                queue = NaviampCoreSonicQueuePort { tracks, _ -> mediaTransactions.addToQueue(tracks) },
            )
            playback.attachNativePlayback()
            val trackActions = NaviampCoreTrackActionController(mediaRegistry, mediaTransactions,
                isUnavailableOfflinePlaylistTrack = playlistBrowse::isUnavailableOffline,
                notDownloadedMessage = services.playlists.messages.trackNotDownloaded,
                publishPlaylistNotice = playlistBrowse::publishDetailNotice,
                openPlaylistMembership = playlistMembership::open)
            // Resolved mix commands re-enter the Connect-aware handler created below.
            var resolvedCommandHandler: NaviampCoreCommandHandler? = null
            val collectionActions = NaviampCoreCollectionActionController(
                providerSource,
                mediaRegistry,
                mediaTransactions,
                mediaDetails,
                playbackProfiles,
                settings,
                issueResolvedCommand = { command -> checkNotNull(resolvedCommandHandler).execute(command) },
                openSimilarInAurral = home::openSimilarInAurral,
                savedAlbum = catalog::savedAlbum,
                savedArtist = catalog::savedArtist,
            )
            val somethingNew = NaviampCoreSomethingNewController(
                stateStore = stateStore,
                providerSource = providerSource,
                downloadedTracks = { sourceId ->
                    services.downloads.storage.availableDownloads(sourceId).orEmpty()
                        .filter { it.sizeBytes > 0 }.map { it.track }
                },
                pendingListens = services.providerActions::pendingListenTrackIds,
                currentTrack = { livePlayback.state.value.currentTrack ?: livePlayback.state.value.queue.current },
                radio = mediaTransactions,
                playTrack = { track -> mediaTransactions.play(listOf(track)) },
                issueResolvedCommand = { command -> checkNotNull(resolvedCommandHandler).execute(command) },
            )
            val noticeLifetimes = NaviampCoreNoticeLifetimeController(scope, stateStore).also { it.start() }
            val providerSessionLifecycle = NaviampCoreProviderSessionLifecycle(
                sessionPort = services.connection,
                paused = { stateStore.state.value.shell.connectionSettings.connection.offline },
            )
            // Offline, artwork and now-playing details come from the cache only instead of asking the server.
            app.naviamp.domain.network.OfflineSessionGate.offline = stateStore.state.value.isOffline()
            scope.launch {
                stateStore.state.map { it.isOffline() }.distinctUntilChanged().collect {
                    app.naviamp.domain.network.OfflineSessionGate.offline = it
                    // Home says when its favorite artists may be out of date.
                    scope.launch { home.refreshFavoriteArtists() }
                }
            }
            var connectionRestore: kotlinx.coroutines.Job? = null
            // Undispatched, so that it notes at once what plays now: anything started from here on overtakes the restore.
            val restoreSession: (String, Boolean) -> Unit = { sourceId, restorePhoneUi ->
                connectionRestore?.cancel()
                connectionRestore = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    val wasNowPlayingOpen = playback.restoreSession(sourceId, allowAutoPlay = restorePhoneUi)
                    if (wasNowPlayingOpen && restorePhoneUi) navigation.restoreNowPlayingOpen()
                }
            }
            val restoreLocalSession: (String, Boolean) -> Unit = { sourceId, reconcileDownloads ->
                restoreSession(sourceId, true)
                scope.launch { downloads.refresh(reconcile = reconcileDownloads) }
            }
            val refreshConnectedSource: (String, Boolean, Boolean) -> Unit = { sourceId, restorePlayback, restorePhoneUi ->
                    scope.launch { providerSessionLifecycle.refreshNow() }
                    scope.launch { favoriteSync.sendOnly(sourceId) }
                    services.content.providerSource.current()?.capabilities?.let { providerCapabilities ->
                        stateStore.updateShell { shell ->
                            val capabilities = shell.capabilities.copy(
                                sonicSimilarity = providerCapabilities.supportsSonicSimilarity,
                            )
                            shell.copy(
                                capabilities = capabilities,
                                playback = shell.playback.copy(
                                    sonicSimilarityAvailable = capabilities.sonicSimilarity,
                                    similarityDiagnosticsAvailable = providerCapabilities.supportsSimilarityDiagnostics,
                                ),
                            )
                        }
                    }
                    if (restorePlayback && restorePhoneUi) restoreLocalSession(sourceId, true)
                    else {
                        if (restorePlayback) restoreSession(sourceId, false)
                        else {
                            connectionRestore?.cancel()
                            connectionRestore = null
                        }
                        scope.launch { downloads.refresh(reconcile = true) }
                    }
                    scope.launch {
                        home.refreshAfterConnection()
                        home.restoreRecentRadioStreams(generatedRadioRecents.current())
                    }
                    scope.launch { catalog.refreshAfterConnection() }
                    scope.launch { playlistBrowse.refreshAfterConnection() }
                    scope.launch { radio.refreshAfterConnection() }
                }
            val resetForSourceChange: (String?, String?) -> Unit = { previousSourceId, newSourceId ->
                connectionRestore?.cancel()
                connectionRestore = null
                stateStore.update { it.copy(sourceGeneration = it.sourceGeneration + 1L) }
                similarity.resetForSourceChange()
                stateStore.updateShell { shell -> shell.copy(playback = shell.playback.copy(
                    similarityTest = app.naviamp.ui.NaviampSimilarityTestUi(), radioDiagnostics = null,
                    similarityDiagnosticsAvailable = false,
                )) }
                stateStore.update { it.copy(overlays = it.overlays.copy(radioNotice = null, somethingNewNotice = null)) }
                playback.resetForSourceChange(previousSourceId, newSourceId)
                playlistMembership.reset()
                downloads.resetForSourceChange()
                radio.resetForSourceChange()
                home.resetForSourceChange()
                catalog.resetForSourceChange()
                playlistBrowse.resetForSourceChange()
                mediaDetails.resetForSourceChange()
                standardMixes.resetForSourceChange()
                sonicBuilders.resetForSourceChange()
            }
            // Created below, when this device supports Connect.
            var connectController: NaviampCoreConnectController? = null
            val connection = NaviampCoreConnectionController(
                NaviampConnectionController(initialState.connection),
                stateStore,
                services.connection,
                initialState.connectionInventory,
                certificateFiles = services.certificateFiles,
                onSourceChanging = resetForSourceChange,
                stopServerPlayback = { sourceIds ->
                    val settings = stateStore.state.value.shell.connectionSettings
                    settings.connection.savedConnections.filter { it.id in sourceIds }
                        .forEach { connectController?.stopRemotePlaybackFrom(it) }
                    if (settings.currentSourceId in sourceIds) {
                        // A session still being restored could start playing again.
                        connectionRestore?.cancel()
                        connectionRestore = null
                        samplePlayback.stop()
                        playback.stopForServerDeletion()
                    }
                },
                stopServerDownloads = downloads::stopForServerDeletion,
                onServerDeletionFinished = { sourceIds, deleted ->
                    downloads.serverDeletionFinished(sourceIds, deleted)
                    val shownSourceId = stateStore.state.value.shell.connectionSettings.currentSourceId
                    if (deleted && shownSourceId in sourceIds) resetForSourceChange(shownSourceId, null)
                },
                onCompanionChanged = { sourceId ->
                    notifyLocalSettingsChanged()
                    if (sourceId == services.connection.currentSourceId()) {
                        samplePlayback.stop()
                        nowPlayingPresenter.publish()
                        stateStore.updateShell { shell -> shell.copy(artistDetail = shell.artistDetail.copy(
                            detail = shell.artistDetail.detail?.copy(aurralSourceId = sourceId.takeIf {
                                services.connection.currentProvider()?.discovery != null
                            }))) }
                        scope.launch { home.refreshAfterCompanionChange() }
                    }
                },
                onConnected = { sourceId -> refreshConnectedSource(sourceId, true, true) },
                onSavedSourceSelected = { sourceId, changed -> refreshConnectedSource(sourceId, changed, false) },
                onUserConnected = {
                    navigation.dispatch(NaviampCoreCommand.Navigation.SelectRoute(app.naviamp.ui.SharedRoute.Home))
                },
                onOfflineRestored = { sourceId ->
                    restoreLocalSession(sourceId, false)
                    scope.launch { catalog.refreshAfterConnection() }
                    scope.launch { playlistBrowse.refreshAfterConnection() }
                },
                networkMetering = services.playback.networkMetering,
                offlineModeEnabled = { stateStore.state.value.shell.cache.settings.offlineModeEnabled },
                turnOffOfflineMode = {
                    settings.dispatch(NaviampCoreCommand.Settings.ChangeCache(
                        stateStore.state.value.shell.cache.settings.copy(offlineModeEnabled = false)))
                },
                // Refresh what offline hid (library, playlists, Home, Keep downloaded) and keep playing.
                onReconnected = { sourceId -> refreshConnectedSource(sourceId, false, false) },
                onOfflineModeEntered = {
                    scope.launch { downloads.refresh(reconcile = false) }
                    scope.launch { home.refreshAfterConnection() }
                    scope.launch { catalog.refreshAfterConnection() }
                    scope.launch { playlistBrowse.refreshAfterConnection() }
                    scope.launch { radio.refreshAfterConnection() }
                },
            )
            if (initialState.connectionInventory.currentSourceId != null) {
                scope.launch { providerSessionLifecycle.refreshNow() }
            }
            routeSelected = connection::routeSelected
            routedPlaybackEffects.startsRefused = connection::deletingCurrentServer
            services.keepCertificatesOfOpenForm(connection::certificatesInOpenForm)
            completeDatabaseReset = {
                playback.resetAfterDatabaseClear()
                connection.resetAfterDatabaseClear()
                navigation.resetAfterDatabaseClear()
            }
            val settingsSync = NaviampCoreSettingsSyncController(
                stateStore = stateStore,
                services = services.settings.sync,
                onDocumentApplied = { snapshot, imported ->
                    connection.replaceSavedConnections(
                        snapshot.serverProfiles.map { source ->
                            NaviampCoreSavedConnectionRecord(
                                id = source.id,
                                providerId = source.providerId,
                                displayName = source.displayName,
                                serverUrl = source.baseUrl,
                                username = source.username,
                                selectedMusicFolderIds = source.selectedMusicFolderIds,
                            )
                        },
                    )
                    imported?.let { source ->
                        // A matched connection that already holds credentials reconnects as is;
                        // only a missing or rejected credential opens its password form.
                        val reconnected = source.hasStoredCredentials() &&
                            connection.reconnectImportedConnection(source.id)
                        if (!reconnected) {
                            connection.editImportedConnection(
                                id = source.id,
                                form = source.toSettingsSyncServerProfile().toConnectionFormState(),
                            )
                            navigation.dispatch(NaviampCoreCommand.Navigation.SelectRoute(SharedRoute.Settings))
                        }
                    }
                    mediaDetails.interfaceSettingsChanged(snapshot.interfaceSettings)
                    home.refreshAfterConnection()
                },
            )
            notifyLocalSettingsChanged = {
                scope.launch { settingsSync.localSettingsChanged() }
            }
            val diagnosticLog = NaviampCoreDiagnosticLog(
                scope = scope,
                stateStore = stateStore,
                services = services.settings.diagnostics,
                providerInfo = {
                    services.content.providerSource.current()?.let { it.displayName to it.cacheNamespace }
                },
            )
            val router = NaviampCoreCommandRouter(
                scope = scope,
                controllers = listOf(
                    diagnosticLog,
                    navigation,
                    connection,
                    settings,
                    settingsSync,
                    catalog,
                    home,
                    mediaDetails,
                    playlistBrowse,
                    playlistTransactions,
                    radio,
                    recentRadio,
                    standardMixes,
                    sonicBuilders,
                    downloads,
                    playback,
                    nowPlaying,
                    queueUndo,
                    trackActions,
                    collectionActions,
                    somethingNew,
                    noticeLifetimes,
                ),
                onAsyncFailure = onAsyncFailure,
            )
            diagnosticLog.start()
            val connect = services.connect?.let { connectServices ->
                val supportsRemotePlayback = NaviampConnectDeviceCapability.PlaybackTarget in
                    connectServices.deviceCapabilities
                NaviampCoreConnectController(
                    scope = scope,
                    stateStore = stateStore,
                    services = connectServices,
                    targetPlayback = playback.takeIf { supportsRemotePlayback },
                    targetNowPlaying = nowPlaying.takeIf { supportsRemotePlayback },
                    targetCatalog = connectCatalog.takeIf { supportsRemotePlayback },
                    localPlayback = playback,
                    sourceIdentity = {
                        naviampCoreConnectSourceIdentity(stateStore, providerSource)
                    },
                    providerSessions = services.connection,
                    localConnection = connection,
                    targetConnection = connection.takeIf { supportsRemotePlayback },
                    targetSettings = settings.takeIf { supportsRemotePlayback },
                    revealTargetNowPlaying = navigation::openNowPlaying,
                    playbackOutputs = playbackOutputs,
                    trackSelectionContext = mediaRegistry::connectTrackSelectionContext,
                savedPlaybackProfile = playbackProfiles::profile,
                    localSettingsSnapshot = { runCatching { services.settings.sync.controller.localSnapshot() }.getOrNull() },
                    applyTransferredPreferences = settingsSync::applyTransferredPreferences,
                )
            }
            connectController = connect
            val castEffect = services.cast?.let { castServices ->
                castServices.session ?: checkNotNull(castServices.channel).let { native ->
                    app.naviamp.app.NaviampCastChannelSessionEffect(scope, native.transport,
                        app.naviamp.app.NaviampCastDeviceAuthentication(native.crypto, services.clockEpochMillis),
                        services.clockEpochMillis)
                }
            }
            val castSessions = castEffect?.let {
                NaviampCastSessionController(it, playbackOutputs).takeIf { sessions -> sessions.start() }
            }
            val availableCast = services.cast?.takeIf { castSessions != null }
            val castPicker = availableCast?.discovery?.let { effect ->
                NaviampCoreCastPickerController(scope,
                    app.naviamp.app.NaviampCastDiscoveryController(effect, services.clockEpochMillis),
                    checkNotNull(castSessions), playbackOutputs)
            }
            val cast = availableCast?.let { castServices ->
                NaviampCoreCastController(
                    scope = scope,
                    sessions = checkNotNull(castSessions),
                    outputs = playbackOutputs,
                    endpoint = NaviampCastMediaEndpointController(
                        server = castServices.server,
                        leases = NaviampCastMediaLeaseController(
                            tokens = castServices.tokens,
                            nowEpochMillis = services.clockEpochMillis,
                        ),
                        source = NaviampCoreCastMediaByteSource(providerSource, castServices.mediaStore),
                        localAddress = { castEffect.localAddress },
                    ),
                    providers = providerSource,
                    playback = livePlayback,
                    queue = queue,
                    local = services.playback.effects,
                    publishNowPlaying = { nowPlayingPresenter.publish(playback.currentDisplay()) },
                ).also { controller ->
                    routedPlaybackEffects.cast = controller
                    controller.start()
                }
            }
            val commandHandler = NaviampCoreConnectCommandHandler(router, connect, samplePlayback::stop,
                onPlaybackIntent = { stateStore.update { it.copy(playbackIntentGeneration = it.playbackIntentGeneration + 1L) } },
                closeDelegate = router::close)
            resolvedCommandHandler = commandHandler
            val externalBridge = NaviampCoreExternalPlaybackBridge(stateStore.state, commandHandler::dispatch, livePlayback.progress)
            val namedMedia = NaviampCoreNamedMediaController(
                awaitProvider = {
                    awaitNamedMediaSource(stateStore.state, providerSource::current, pendingSessionRestore = { connectionRestore })
                },
                isCurrent = providerSource::isCurrent,
                playback = NaviampNamedMediaPlayback { selection, options, stillWanted ->
                    val queued = options.placement != VoiceQueuePlacement.Now
                    val remoteCommand = selection.destinationCommand(options)
                    val route = if (remoteCommand == null) NaviampCoreConnectMediaStartRoute.Local
                    else connect?.mediaStartRoute() ?: NaviampCoreConnectMediaStartRoute.Local
                    when (route) {
                        // The target resolves and reports its own playback; its acceptance is the result.
                        NaviampCoreConnectMediaStartRoute.Remote -> {
                            commandHandler.execute(checkNotNull(remoteCommand))
                            if (queued) NaviampNamedMediaStart.Queued else NaviampNamedMediaStart.Started
                        }
                        NaviampCoreConnectMediaStartRoute.RemoteUnavailable -> {
                            // Publishes the shared "device unavailable" notice, as a tap would.
                            commandHandler.dispatch(checkNotNull(remoteCommand))
                            NaviampNamedMediaStart.RemoteUnavailable
                        }
                        // Core queues only songs; radio and stations always arrive with placement Now.
                        NaviampCoreConnectMediaStartRoute.Local -> if (queued) {
                            val next = options.placement == VoiceQueuePlacement.Next
                            fun songs(tracks: List<app.naviamp.domain.Track>) = if (options.shuffle) tracks.shuffled() else tracks
                            val added = when (selection) {
                                is NaviampNamedMediaSelection.ArtistCatalog ->
                                    mediaTransactions.enqueue(songs(selection.tracks), next)
                                is NaviampNamedMediaSelection.SingleTrack ->
                                    mediaTransactions.enqueue(listOf(selection.track), next)
                                is NaviampNamedMediaSelection.AlbumCatalog -> mediaTransactions.enqueue(
                                    songs(selection.tracks), next,
                                    PlaybackProfileTarget(PlaybackProfileTargetType.Album, selection.album.id.value),
                                    selection.album.title,
                                )
                                is NaviampNamedMediaSelection.PlaylistCatalog -> mediaTransactions.enqueue(
                                    songs(selection.tracks), next,
                                    PlaybackProfileTarget(PlaybackProfileTargetType.Playlist, selection.playlist.id),
                                    selection.playlist.name,
                                )
                                is NaviampNamedMediaSelection.ArtistRadio,
                                is NaviampNamedMediaSelection.GenreRadio,
                                is NaviampNamedMediaSelection.Station,
                                -> false
                            }
                            if (added) NaviampNamedMediaStart.Queued else NaviampNamedMediaStart.Failed
                        } else {
                            val before = stateStore.state.value.playbackSelectionGeneration
                            val accepted = when (selection) {
                                is NaviampNamedMediaSelection.ArtistRadio ->
                                    mediaTransactions.startArtistRadio(selection.artist, stillWanted)
                                is NaviampNamedMediaSelection.GenreRadio ->
                                    mediaTransactions.startGenreRadio(selection.genre.name, stillWanted)
                                is NaviampNamedMediaSelection.ArtistCatalog ->
                                    queuePlayback.play(selection.tracks, shuffle = options.shuffle)
                                is NaviampNamedMediaSelection.SingleTrack -> queuePlayback.play(listOf(selection.track))
                                is NaviampNamedMediaSelection.AlbumCatalog -> queuePlayback.play(
                                    tracks = selection.tracks,
                                    shuffle = options.shuffle,
                                    groupTarget = PlaybackProfileTarget(PlaybackProfileTargetType.Album, selection.album.id.value),
                                    groupLabel = selection.album.title,
                                )
                                is NaviampNamedMediaSelection.PlaylistCatalog -> queuePlayback.play(
                                    tracks = selection.tracks,
                                    shuffle = options.shuffle,
                                    groupTarget = PlaybackProfileTarget(PlaybackProfileTargetType.Playlist, selection.playlist.id),
                                    groupLabel = selection.playlist.name,
                                ).also { started -> if (started) playlistTransactions.recordPlayed(selection.playlist.id) }
                                is NaviampNamedMediaSelection.Station -> radio.startStation(selection.station)
                            }
                            when {
                                !accepted && !stillWanted() -> NaviampNamedMediaStart.Superseded
                                !accepted -> NaviampNamedMediaStart.Failed
                                // A live stream reports through its own port, which has already answered.
                                selection is NaviampNamedMediaSelection.Station -> NaviampNamedMediaStart.Started
                                else -> stateStore.state.awaitNamedMediaStart(before)
                            }
                        }
                    }
                },
                resume = { shuffle ->
                    val before = externalBridge.snapshot()
                    val resumed = when {
                        before.state == NaviampExternalPlaybackState.Playing -> true
                        before.current != null && before.canPlayPause -> { externalBridge.play(); true }
                        // Nothing is loaded: start the first recent or saved item, as a bare "play" did before.
                        else -> externalBridge.playSearch("")
                    }
                    // "Shuffle my music" turns shuffle on for what continues, once it has loaded.
                    if (resumed && shuffle) {
                        scope.shuffleOnceLoaded(stateStore.state, { externalBridge.snapshot().canShuffle }) {
                            externalBridge.setShuffleActive(true)
                        }
                    }
                    resumed
                },
                hasQueue = { externalBridge.snapshot().current != null },
                publishFailure = { stateStore.publishStatus(app.naviamp.ui.NaviampStatusMessage.VoiceRequestFailed(it)) },
                selectionGeneration = { stateStore.state.value.playbackSelectionGeneration },
            )
            pauseMainForSample = { commandHandler.dispatch(NaviampCoreCommand.NowPlaying.Playback(
                NowPlayingPlaybackActionRequest(NowPlayingPlaybackAction.Pause))) }
            livePlayback.observe { live -> connect?.onLocalPlaybackChanged(live) }
            nowPlayingPresenter.publish()
            val firstRestore = scope.launch { connection.restoreInitialConnection() }
            return NaviampCore(
                stateStore = stateStore,
                playbackProgress = livePlayback.progress,
                actions = createNaviampCoreActions(commandHandler,
                    actionAvailability.copy(chooseCertificate = services.certificateFiles != null), connect?.actions),
                commands = commandHandler,
                closeCommands = commandHandler::close,
                playbackController = playback,
                nowPlayingController = nowPlaying,
                nowPlayingPresenter = nowPlayingPresenter,
                providerSessionLifecycle = providerSessionLifecycle,
                connectionAttemptLog = connection.attemptLog,
                startBackgroundWork = { runtime ->
                    connection.startRecovery(runtime)
                    storageReclaimer.start(runtime, after = firstRestore)
                },
                runtimeScope = scope,
                homeController = home,
                favoriteSync = favoriteSync,
                providerSource = providerSource,
                namedMedia = namedMedia,
                sidecars = services.playback.sidecars,
                samplePlayback = samplePlayback,
                diagnostics = services.diagnostics,
                connectController = connect,
                castController = cast,
                castPicker = castPicker,
                showCastRoutePicker = availableCast?.showRoutePicker,
                playbackOutputs = playbackOutputs,
                vehicleCollections = NaviampCoreVehicleCollectionAccess(stateStore.state, providerSource, queuePlayback),
                vehicleArtwork = services.content.artwork?.let { NaviampCoreVehicleArtworkSource(stateStore.state, providerSource, it) },
                vehicleLibrary = { labels -> NaviampCoreVehicleLibraryAccess(stateStore.state, providerSource,
                    { track -> queuePlayback.play(listOf(track)) }, labels) },
                vehicleDownloads = { labels, downloadsLabels -> NaviampVehicleDownloadsAccess(stateStore.state,
                    services.downloads.storage, { routedPlaybackEffects.capabilities.supportsDownloadedOnly },
                    { tracks, index, shuffle, reference -> queuePlayback.play(tracks, index, shuffle,
                        groupTarget = if (reference.kind == NaviampVehicleLibraryKind.DownloadedAlbumTracks)
                            app.naviamp.domain.playback.PlaybackProfileTarget(app.naviamp.domain.playback.PlaybackProfileTargetType.Album, reference.id) else null,
                        groupLabel = reference.title, downloadedOnly = true) },
                    labels, downloadsLabels, { routedPlaybackEffects.downloadedOnlyQueue }) },
                updateNotices = app.naviamp.ui.NaviampUpdateNoticeScheduler(services.settings.updateNotices, services.clockEpochMillis),
            )
        }
    }
}

enum class NaviampCoreHostShortcutEffect { BringToFront }

private class DeferredArtistNavigator : NaviampCoreArtistNavigator {
    lateinit var target: NaviampCoreArtistNavigator

    override fun openArtist(artist: Artist) {
        check(::target.isInitialized) { "Naviamp Core artist navigation is not initialized." }
        target.openArtist(artist)
    }
}
