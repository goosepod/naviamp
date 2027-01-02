package app.naviamp.presentation

import app.naviamp.domain.library.FavoriteChanges
import app.naviamp.domain.library.LibraryListRefresher
import app.naviamp.app.NaviampPlaybackSessionController
import app.naviamp.app.NaviampProviderActionController
import app.naviamp.app.NaviampCastHttpServerEffect
import app.naviamp.app.NaviampCastSecureTokenSource
import app.naviamp.app.NaviampCastSessionEffect
import app.naviamp.app.NaviampCastDiscoveryEffect
import app.naviamp.domain.albummix.AlbumMixBuilderService
import app.naviamp.domain.artistmix.ArtistMixBuilderService
import app.naviamp.domain.cache.ProviderResponseService
import app.naviamp.domain.cache.LocalLibraryIndexRepository
import app.naviamp.domain.genremix.GenreMixBuilderService
import app.naviamp.domain.home.HomeLibraryRepository
import app.naviamp.domain.playback.EmptyPlaybackProfileRepository
import app.naviamp.domain.playback.PlaybackProfileRepository
import app.naviamp.domain.settings.RecentRadioStream
import app.naviamp.ui.offlinePlaylistActionUnavailableMessage
import app.naviamp.ui.offlinePlaylistNothingPlayableMessage
import app.naviamp.ui.offlinePlaylistTrackNotDownloadedMessage
import app.naviamp.ui.playlistAlreadyDownloadedMessage
import app.naviamp.ui.playlistDownloadFailedMessage
import app.naviamp.ui.playlistDownloadMobileDataMessage
import app.naviamp.ui.playlistDownloadStorageLimitMessage
import app.naviamp.ui.downloadStorageLimitReachedMessage
import kotlinx.coroutines.CoroutineScope

/** Provider-backed product inputs that do not depend on an operating-system API. */
data class NaviampCoreContentServices(
    val providerSource: NaviampCoreMediaProviderSource,
    val homeDate: NaviampCoreHomeDateSource,
    val homeSupplement: NaviampCoreHomeSupplementSource,
    val playlistSupplement: NaviampCorePlaylistBrowseSupplementSource,
    val artistDiscovery: NaviampCoreArtistDiscoveryFactory,
    val providerResponses: ProviderResponseService? = null,
    val homeLibrary: HomeLibraryRepository? = null,
    val sonicHomeDiscovery: NaviampCoreSonicHomeDiscoverySource? = null,
    val externalUri: NaviampCoreExternalUriPort,
    val libraryGenreRefresh: NaviampCoreLibraryGenreRefreshPort = NaviampCoreLibraryGenreRefreshPort { },
    val libraryIndex: LocalLibraryIndexRepository? = null,
    val libraryLists: LibraryListRefresher? = null,
    val artwork: NaviampCoreArtworkServices? = null,
    val discoveryAcquisitions: app.naviamp.domain.provider.DiscoveryAcquisitionRepository = app.naviamp.domain.provider.MemoryDiscoveryAcquisitionRepository(),
)

fun interface NaviampCoreLibraryGenreRefreshPort {
    suspend fun refresh()
}

/**
 * The provider source every runtime feature uses: the session's provider behind the offline guard,
 * which queues actions and keeps discovery off the network while the shell is offline.
 */
fun naviampCoreRuntimeProviderSource(
    services: NaviampCoreServices,
    sourceId: () -> String?,
    scope: CoroutineScope,
    offline: () -> Boolean,
): NaviampCoreMediaProviderSource = NaviampCoreMediaProviderSource {
    services.content.providerSource.current()?.let { provider ->
        services.providerActions.offlineCapable(provider, sourceId(), scope, offline)
    }
}

/** Shows hearts that were just saved on every loaded page. It returns at once, and can be called on any thread. */
typealias NaviampCoreShowSavedHearts = (sourceId: String, changes: FavoriteChanges) -> Unit

/**
 * Builds artist discovery from the provider source Core gives it: the runtime's offline-aware
 * source, so discovery never reaches the server while the shell is offline. It hands on the hearts of tracks it saves.
 */
fun interface NaviampCoreArtistDiscoveryFactory {
    fun create(providerSource: NaviampCoreMediaProviderSource, showSavedHearts: NaviampCoreShowSavedHearts): NaviampCoreArtistDiscoveryServices
}

/** Builds the standard mix services from the runtime's offline-aware provider source. They hand on the hearts of tracks they save. */
fun interface NaviampCoreMixServicesFactory {
    fun create(providerSource: NaviampCoreMediaProviderSource, showSavedHearts: NaviampCoreShowSavedHearts): NaviampCoreMixServices
}

/** Common services used to construct the three standard mix feature controllers. */
data class NaviampCoreMixServices(
    val artist: () -> ArtistMixBuilderService,
    val album: () -> AlbumMixBuilderService,
    val genre: () -> GenreMixBuilderService,
)

/** Persistence effects required by playlist product transactions. Queue ownership stays in Core. */
data class NaviampCorePlaylistServices(
    val history: NaviampCorePlaylistHistoryPort,
    val preview: NaviampCoreSmartPlaylistPreviewPort = NaviampCoreSmartPlaylistPreviewPort {
        app.naviamp.domain.smartplaylist.SmartPlaylistPreview(message = app.naviamp.ui.smartPlaylistPreviewUnavailableMessage())
    },
    val messages: NaviampCorePlaylistMessages = NaviampCorePlaylistMessages(),
)

/** Translated playlist notices. Replaceable because resource loading needs a platform runtime in host tests. */
data class NaviampCorePlaylistMessages(
    val offlineActionUnavailable: suspend () -> String = ::offlinePlaylistActionUnavailableMessage,
    val offlineNothingPlayable: suspend () -> String = ::offlinePlaylistNothingPlayableMessage,
    val trackNotDownloaded: suspend () -> String = ::offlinePlaylistTrackNotDownloadedMessage,
    val downloadFailed: suspend (String, NaviampCoreDownloadFailure) -> String = { name, reason ->
        when (reason) {
            NaviampCoreDownloadFailure.StorageLimit -> playlistDownloadStorageLimitMessage(name)
            NaviampCoreDownloadFailure.MobileDataDisabled -> playlistDownloadMobileDataMessage(name)
            NaviampCoreDownloadFailure.Other -> playlistDownloadFailedMessage(name)
        }
    },
    val alreadyDownloaded: suspend (String) -> String = ::playlistAlreadyDownloadedMessage,
    val storageLimitReached: suspend (String, Int, Int) -> String = ::downloadStorageLimitReachedMessage,
)

/**
 * The notice a finished download of [name] leaves on the page it started from, or null when it ended
 * without one. A save the storage limit stopped part way says how many tracks were saved.
 */
suspend fun NaviampCorePlaylistMessages.downloadResult(name: String, outcome: NaviampCoreDownloadOutcome): String? =
    when (outcome) {
        is NaviampCoreDownloadOutcome.Failed ->
            if (outcome.reason == NaviampCoreDownloadFailure.StorageLimit && outcome.savedCount > 0) {
                storageLimitReached(name, outcome.savedCount, outcome.totalCount)
            } else {
                downloadFailed(name, outcome.reason)
            }
        NaviampCoreDownloadOutcome.AlreadyDownloaded -> alreadyDownloaded(name)
        NaviampCoreDownloadOutcome.Completed, NaviampCoreDownloadOutcome.Cancelled -> null
    }

/** Filesystem/network effects required by the Core-owned Downloads feature. */
data class NaviampCoreDownloadServices(
    val storage: NaviampCoreDownloadStoragePort,
    val transfer: NaviampCoreDownloadTransferPort,
    val keepDownloaded: NaviampCoreKeepDownloadedPort,
    val network: NaviampCoreMobileNetworkPort,
    val offlinePlaylists: app.naviamp.domain.cache.OfflinePlaylistRepository =
        app.naviamp.domain.cache.EmptyOfflinePlaylistRepository,
)

/** Native audio and sidecar effects behind the shared playback product. */
data class NaviampCorePlaybackServices(
    val effects: NaviampCorePlaybackEffectPort,
    val settings: NaviampCorePlaybackSettingsPort,
    val sidecars: NaviampCoreNowPlayingSidecarPort,
    val visualizerSettings: NaviampCoreVisualizerSettingsPort,
    val sessions: NaviampPlaybackSessionController,
    val profiles: PlaybackProfileRepository = EmptyPlaybackProfileRepository,
    /**
     * The host's network fact, shared by prefetch and connection recovery; absent when the host
     * cannot observe one (Desktop). Every host already supplies it to the playback catalog.
     */
    val networkMetering: app.naviamp.domain.network.NetworkMeteringSource? = null,
    val samples: NaviampCoreSamplePlaybackPort = UnavailableNaviampSamplePlayback,
    /** The native engine's sleep-timer fade, applied after user volume and ReplayGain. */
    val outputFade: (Float) -> Unit = {},
)

/** Settings stores and maintenance mechanisms; Core owns their ordering and presentation. */
data class NaviampCoreSettingsServices(
    val interfaceSettings: NaviampCoreInterfaceSettingsStore,
    val cacheSettings: NaviampCoreCacheSettingsPort,
    val maintenance: NaviampCoreMaintenancePort,
    /** Converts the hearts and lists that earlier versions saved. */
    val convertSavedLibrary: suspend () -> Unit = {},
    /** Removes what servers deleted in earlier versions left in storage. */
    val removeStorageLeftovers: suspend () -> Unit = {},
    /** Returns false when the given check said the app is busy. */
    val reclaimStorageSpace: suspend (isIdle: () -> Boolean) -> Boolean = { true },
    val sync: NaviampCoreSettingsSyncServices,
    val diagnostics: NaviampCoreDiagnosticLogServices = NaviampCoreDiagnosticLogServices(),
    /** Device-local "update available" notice history; never synced or exported. */
    val updateNotices: app.naviamp.ui.NaviampUpdateNoticeHistoryStore =
        app.naviamp.ui.MemoryNaviampUpdateNoticeHistoryStore(),
)

/** Live-radio playback and recent-station persistence effects. */
data class NaviampCoreRadioServices(
    val playback: NaviampCoreInternetRadioPlaybackPort,
    val recents: NaviampCoreInternetRadioRecentsPort,
    val generatedRecents: NaviampCoreGeneratedRadioRecentsPort,
)

/** Native Cast SDK, LAN socket, secure randomness, and route picker effects. */
data class NaviampCoreCastServices(
    val mediaStore: app.naviamp.app.NaviampCastMediaStore,
    val session: NaviampCastSessionEffect? = null,
    val server: NaviampCastHttpServerEffect,
    val tokens: NaviampCastSecureTokenSource,
    val showRoutePicker: (() -> Unit)? = null,
    val discovery: NaviampCastDiscoveryEffect? = null,
    val channel: NaviampCoreCastChannelServices? = null,
) {
    init { require((session == null) != (channel == null)) }
}

/** Native boundaries for the portable Cast channel sender; Core constructs its complete owner. */
data class NaviampCoreCastChannelServices(
    val transport: app.naviamp.app.NaviampCastTransportFactory,
    val crypto: app.naviamp.app.NaviampCastCryptoEffect,
)

/** Portable persistence effects for Core-owned generated-radio recency policy. */
data class NaviampCoreGeneratedRadioRecentsPort(
    val load: () -> List<RecentRadioStream>,
    val save: (List<RecentRadioStream>) -> Unit,
)

/**
 * Complete dependency catalog for [NaviampCore].
 *
 * The groups make native responsibilities explicit and keep the composition root readable. A host
 * supplies implementations; it does not assemble feature controllers or product action handlers.
 */
data class NaviampCoreServices(
    val content: NaviampCoreContentServices,
    val connection: NaviampCoreProviderSessionPort,
    val settings: NaviampCoreSettingsServices,
    val downloads: NaviampCoreDownloadServices,
    val playlists: NaviampCorePlaylistServices,
    val radio: NaviampCoreRadioServices,
    val mixes: NaviampCoreMixServicesFactory,
    val playback: NaviampCorePlaybackServices,
    val providerActions: NaviampProviderActionController,
    val clockEpochMillis: () -> Long,
    val favoritedAtIso8601: () -> String,
    val diagnostics: NaviampCoreDiagnosticsPort = emptyNaviampCoreDiagnosticsPort(),
    val connect: NaviampCoreConnectServices? = null,
    val cast: NaviampCoreCastServices? = null,
    val certificateFiles: NaviampCoreCertificateFilePort? = null,
    /** Keeps the certificate files the given function names when a server that uses them is deleted. */
    val keepCertificatesOfOpenForm: (paths: () -> Set<String>) -> Unit = {},
)

/** Shared authenticated artwork/cache dependencies; native hosts only supply initialized effects. */
data class NaviampCoreArtworkServices(
    val cache: app.naviamp.domain.cache.ImageCacheRepository,
    val http: app.naviamp.domain.network.SharedHttpClient,
)
