package app.naviamp.android

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import app.naviamp.app.JvmAudioFileByteSources
import app.naviamp.app.NaviampClock
import app.naviamp.app.BouncyCastleNaviampConnectPakeFactory
import app.naviamp.app.NaviampConnectEndpointOverrideTransportFactory
import app.naviamp.app.JvmNaviampConnectAuthenticatedCipherFactory
import app.naviamp.app.JvmNaviampConnectIdentityVerifier
import app.naviamp.app.JvmNaviampConnectTcpTransportFactory
import app.naviamp.app.NaviampConnectTrustRepository
import app.naviamp.domain.home.HomeDate
import app.naviamp.domain.playback.PlaybackEngine
import app.naviamp.domain.waveform.AudioWaveformAnalyzer
import app.naviamp.presentation.NaviampCoreEnvironment
import app.naviamp.presentation.NaviampCoreBidirectionalConnectCapabilities
import app.naviamp.presentation.NaviampCoreConnectServices
import app.naviamp.presentation.NaviampCoreCastServices
import app.naviamp.presentation.NaviampCorePlaybackTargetConnectCapabilities
import app.naviamp.presentation.NaviampCoreDownloadedTrack
import app.naviamp.presentation.NaviampCoreDownloadStorageSnapshot
import app.naviamp.presentation.NaviampCoreHomeDateSource
import app.naviamp.domain.network.NetworkMeteringSource
import app.naviamp.presentation.NaviampCoreMobileNetworkPort
import app.naviamp.presentation.NaviampCoreStoredRepositories
import app.naviamp.presentation.naviampCoreSettingsValueCatalog
import app.naviamp.presentation.naviampCoreProviderIdentitySettingsMigrationRepository
import app.naviamp.presentation.naviampProviderDeviceId
import app.naviamp.presentation.naviampCoreStoredServiceCatalog
import app.naviamp.presentation.naviampCorePlaybackServiceCatalog
import app.naviamp.presentation.repositoryNaviampCoreDownloadServices
import app.naviamp.presentation.withStorageBackedSettings
import app.naviamp.ui.NaviampStorageLocationUi
import app.naviamp.ui.resetAndroidPlatformCoverArtByteLoader
import app.naviamp.ui.setAndroidPlatformCoverArtByteLoader
import app.naviamp.storage.StorageStoredPathPlaybackAudioAssets
import app.naviamp.storage.toPlaybackLocalAudio
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.security.SecureRandom
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Android resource owner for the shared Core catalog.
 *
 * This class selects Context, ContentResolver, SharedPreferences, Keystore, Android SQLite, and
 * Android TLS effects. All service-family assembly and product state remain in Core.
 */
class AndroidNaviampCoreCatalog private constructor(
    val environment: NaviampCoreEnvironment,
    private val storage: AndroidStorageDependencies,
) : AutoCloseable {
    override fun close() {
        resetAndroidPlatformCoverArtByteLoader()
        storage.close()
    }

    companion object {
        fun create(
            context: Context,
            scope: CoroutineScope,
            playbackEngine: PlaybackEngine,
            waveformAnalyzer: AudioWaveformAnalyzer,
            directoryPicker: AndroidCoreUriPicker,
            documentPicker: AndroidCoreUriPicker,
            isMobileData: () -> Boolean = { false },
            networkMetering: NetworkMeteringSource? = null,
            prepareWaveformAnalysis: suspend () -> Unit = {},
            waveformWorkContext: CoroutineContext = EmptyCoroutineContext,
        ): AndroidNaviampCoreCatalog {
            val appContext = context.applicationContext
            val clock = NaviampClock(System::currentTimeMillis)
            val platformSettings = AndroidSettingsStore(appContext)
            val settingsValues = AndroidCoreSettingsValueStore(appContext)
            val settingsCatalog = naviampCoreSettingsValueCatalog(settingsValues)
            var cacheSettings = settingsCatalog.storedSettings.loadCache()
            val storage = AndroidStorageDependencies(appContext)
            cacheSettings.customDownloadDirectory?.let(::File)?.let(storage::updateDownloadDirectory)
            cacheSettings.customAudioCacheDirectory?.let(::File)?.let(storage::updateAudioCacheDirectory)
            storage.updateAudioCacheLimit(cacheSettings.maxAudioCacheBytes)
            val sessions = androidCoreProviderSessionPort(
                storage = storage,
                clock = clock,
                identitySettingsMigrations = naviampCoreProviderIdentitySettingsMigrationRepository(settingsValues),
                jellyfinDeviceId = naviampProviderDeviceId(AndroidDeviceIdentityValueStore(appContext), "naviamp-android"),
            )
            setAndroidPlatformCoverArtByteLoader { url ->
                runCatching {
                    val provider = sessions.currentProvider()
                        ?: throw IllegalStateException("Could not load provider artwork.")
                    storage.imageBytesForProvider(provider, url) {
                        provider.bytesForOwnedUrl(url)
                            ?: throw IllegalStateException("Could not load provider artwork.")
                    }
                }.getOrNull()
            }
            val playback = naviampCorePlaybackServiceCatalog(
                scope = scope,
                engine = playbackEngine,
                providerSource = sessions.providerSource,
                initialPlaybackSettings = settingsCatalog.storedSettings.loadPlayback(),
                persistPlaybackSettings = settingsCatalog.savePlayback,
                cacheSettings = { cacheSettings },
                isMobileData = isMobileData,
                networkMetering = networkMetering,
                activeSourceId = sessions::currentSourceId,
                audioAssets = StorageStoredPathPlaybackAudioAssets(storage, storage) { File(it).toPlaybackLocalAudio() },
                cacheAudio = { sourceId, provider, track, quality ->
                    storage.cacheAudioTrack(sourceId, provider, track, quality)
                        .toPlaybackLocalAudio { File(it).toPlaybackLocalAudio() }
                },
                cacheStreamedAudio = { sourceId, track, quality, lengthBytes, feed ->
                    storage.saveStreamedAudioTrack(sourceId, track, quality, lengthBytes, feed)
                },
                waveformRepository = storage,
                waveformAnalyzer = waveformAnalyzer,
                audioFiles = JvmAudioFileByteSources,
                lyricsRepository = storage,
                lyricsOffsetRepository = storage,
                sidecarStatusRepository = storage,
                playbackSessionRepository = storage,
                playbackProfileRepository = storage,
                saveVisualizerSettings = settingsCatalog.storedSettings.saveVisualizer,
                prepareWaveformAnalysis = prepareWaveformAnalysis,
                waveformWorkContext = waveformWorkContext,
            )
            val syncPort = AndroidCoreSettingsSyncPort(
                context = appContext,
                settingsStore = platformSettings,
                directoryPicker = directoryPicker,
                documentPicker = documentPicker,
            )
            val downloadLocations = androidDownloadStorageLocations(appContext)
            val audioCacheLocations = androidAudioCacheStorageLocations(appContext)
            val downloads = repositoryNaviampCoreDownloadServices(
                downloadRepository = storage,
                replacementRepository = storage,
                keepDownloadedRepository = storage,
                artworkCacheRepository = storage,
                toCoreDownload = { stored ->
                    NaviampCoreDownloadedTrack(
                        storageId = stored.filePath,
                        track = stored.track,
                        sizeBytes = stored.sizeBytes,
                        qualityLabel = stored.qualityKey,
                    )
                },
                isStoredDownloadAvailable = { stored -> File(stored.filePath).isFile },
                storageStats = {
                    storage.stats().let { stats ->
                        NaviampCoreDownloadStorageSnapshot(
                            audioCacheCount = stats.audioCount,
                            audioCacheBytes = stats.audioBytes,
                            pendingProviderActionCount = stats.pendingProviderActionCount,
                        )
                    }
                },
                network = NaviampCoreMobileNetworkPort(isMobileData),
            )
            val storedCatalog = naviampCoreStoredServiceCatalog(
                providerSessions = sessions,
                providerSource = sessions.providerSource,
                playback = playback,
                downloads = downloads,
                playbackEngine = playbackEngine,
                settingsSyncPort = syncPort,
                certificateFiles = AndroidCoreCertificateFilePort(appContext, documentPicker),
                settings = settingsCatalog.storedSettings.withStorageBackedSettings(
                    radioDjPresetRepository = storage,
                    onCacheSettingsSaved = { effective ->
                        cacheSettings = effective
                        storage.updateDownloadDirectory(
                            effective.customDownloadDirectory?.let(::File)
                                ?: downloadLocations.first().directory,
                        )
                        storage.updateAudioCacheDirectory(
                            effective.customAudioCacheDirectory?.let(::File)
                                ?: audioCacheLocations.first().directory,
                        )
                    },
                ),
                repositories = NaviampCoreStoredRepositories(
                    mediaSources = storage,
                    providerMediaSources = storage,
                    libraryIndex = storage,
                    providerResponses = storage,
                    keepDownloaded = storage,
                    radioDjPresets = storage,
                    maintenance = storage,
                    pendingProviderActions = storage,
                    discoveryAcquisitions = storage,
                    updateAudioCacheLimit = storage::updateAudioCacheLimit,
                    keepCertificatesOfOpenForm = storage::keepCertificatesOfOpenForm,
                ),
                externalUri = AndroidCoreExternalUriPort(appContext),
                debugLog = app.naviamp.presentation.NaviampCoreDiagnosticLogServices(
                    share = AndroidReportSharePort(appContext),
                    exitRecords = { readAndroidExitRecords(appContext) },
                ),
                homeDate = NaviampCoreHomeDateSource {
                    LocalDateTime.now().let { dateTime ->
                        HomeDate(dateTime.year, dateTime.dayOfYear, dateTime.hour)
                    }
                },
                shellCapabilities = AndroidCapabilityPresentation.toShellCapabilitiesUi(playbackEngine),
                settingsSyncDeviceId = AndroidSettingsSyncDeviceId,
                downloadLocations = downloadLocations.map(AndroidStorageLocation::toCoreUi),
                audioCacheLocations = audioCacheLocations.map(AndroidStorageLocation::toCoreUi),
                selectedDownloadLocationId = downloadLocations.idFor(storage.downloadDirectory),
                selectedAudioCacheLocationId = audioCacheLocations.idFor(storage.audioCacheDirectory),
                sourceId = sessions::currentSourceId,
                clockEpochMillis = clock::nowEpochMillis,
                favoritedAtIso8601 = { Instant.now().toString() },
                diagnostics = AndroidCoreDiagnosticsPort(storage::stats),
            )
            val isTelevision = appContext.resources.configuration.uiMode and
                Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION
            val connectDeviceCapabilities = if (isTelevision) {
                NaviampCorePlaybackTargetConnectCapabilities
            } else {
                NaviampCoreBidirectionalConnectCapabilities
            }
            val secureRandom = SecureRandom()
            val connectDebugHost = BuildConfig.NAVIAMP_CONNECT_DEBUG_HOST.takeIf(String::isNotBlank)
            val connectTransport = JvmNaviampConnectTcpTransportFactory().let { transport ->
                connectDebugHost?.let { debugHost ->
                    NaviampConnectEndpointOverrideTransportFactory(
                        delegate = transport,
                        overriddenHosts = setOf(AndroidEmulatorPrivateAddress),
                        overriddenHostPrefixes = setOf(AndroidEmulatorLinkLocalAddressPrefix),
                        replacementHost = debugHost,
                        replacementPort = AndroidEmulatorControllerBridgePort,
                    )
                } ?: transport
            }
            val connectServices = NaviampCoreConnectServices(
                deviceCapabilities = connectDeviceCapabilities,
                displayName = Build.MODEL?.takeIf(String::isNotBlank) ?: "Android Naviamp",
                identity = AndroidNaviampConnectDeviceIdentityEffect(),
                identityVerifier = JvmNaviampConnectIdentityVerifier,
                transport = connectTransport,
                pake = BouncyCastleNaviampConnectPakeFactory,
                cipher = JvmNaviampConnectAuthenticatedCipherFactory,
                trust = NaviampConnectTrustRepository(AndroidNaviampConnectTrustStorageEffect(appContext)),
                credentials = app.naviamp.app.NaviampConnectSessionCredentialRepository(
                    AndroidNaviampConnectSessionCredentialStorageEffect(appContext),
                ),
                discovery = AndroidNaviampConnectDiscoveryEffect(appContext).takeUnless { isTelevision },
                advertising = AndroidNaviampConnectAdvertisingEffect(appContext),
                permissionSettings = AndroidNaviampConnectPermissionSettingsEffect(appContext),
                newOpaqueId = { UUID.randomUUID().toString() },
                newPairingCode = { secureRandom.nextInt(1_000_000).toString().padStart(6, '0') },
                // The OS CSPRNG is the host boundary; the QR link policy is shared (#715).
                newLinkSecret = { app.naviamp.domain.connect.naviampConnectLinkSecret(ByteArray(16).also(secureRandom::nextBytes)) },
                nowEpochMillis = clock::nowEpochMillis,
                pairingListenPort = if (connectDebugHost == null) app.naviamp.domain.connect.NaviampConnectDefaultListenPort else AndroidEmulatorPairingPort,
                // Android lifecycle: the playback service can create Core before any Activity
                // starts; MainActivity.onStart reports the foreground.
                initiallyForeground = false,
            )
            return AndroidNaviampCoreCatalog(
                environment = NaviampCoreEnvironment(
                    services = storedCatalog.services.copy(
                        connect = connectServices,
                        cast = NaviampCoreCastServices(
                            mediaStore = app.naviamp.app.JvmNaviampCastMediaStore(appContext.cacheDir.toPath().resolve("cast")),
                            session = AndroidNaviampCastSessionEffect(appContext),
                            server = AndroidNaviampCastHttpServerEffect(appContext),
                            tokens = AndroidNaviampCastSecureTokenSource(),
                            showRoutePicker = AndroidNaviampCastRoutePickerEffect::show,
                        ).takeUnless { isTelevision },
                    ),
                    initialState = storedCatalog.initialState,
                    actionAvailability = AndroidCapabilityPresentation.toCoreActionAvailability(),
                    onAsyncFailure = { command, failure ->
                        throw IllegalStateException("Android Core command failed: $command", failure)
                    },
                ),
                storage = storage,
            )
        }
    }
}

private fun AndroidStorageLocation.toCoreUi() = NaviampStorageLocationUi(
    id = id,
    label = label,
    path = directory.absolutePath,
)

private fun List<AndroidStorageLocation>.idFor(directory: File): String? {
    val target = directory.canonicalFile
    return firstOrNull { location -> location.directory.canonicalFile == target }?.id
}

private const val AndroidSettingsSyncDeviceId = "android"
private const val AndroidEmulatorPrivateAddress = "10.0.2.15"
private const val AndroidEmulatorLinkLocalAddressPrefix = "fe80:"
private const val AndroidEmulatorControllerBridgePort = 42_424
private const val AndroidEmulatorPairingPort = 42_425
