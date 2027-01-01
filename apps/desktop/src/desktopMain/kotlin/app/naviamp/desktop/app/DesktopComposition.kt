package app.naviamp.desktop

import app.naviamp.app.BouncyCastleNaviampConnectPakeFactory
import app.naviamp.app.JvmAudioFileByteSources
import app.naviamp.app.JvmNaviampCastCryptoEffect
import app.naviamp.app.NaviampCastSecureTokenSource
import app.naviamp.desktop.cast.DesktopNaviampCastDiscoveryEffect
import app.naviamp.desktop.cast.DesktopNaviampCastHttpServerEffect
import app.naviamp.desktop.cast.DesktopNaviampCastTransportFactory
import app.naviamp.presentation.NaviampCoreCastServices
import app.naviamp.presentation.NaviampCoreCastChannelServices
import app.naviamp.app.JvmNaviampConnectAuthenticatedCipherFactory
import app.naviamp.app.JvmNaviampConnectIdentityVerifier
import app.naviamp.app.JvmNaviampConnectTcpTransportFactory
import app.naviamp.app.NaviampConnectEndpointOverrideTransportFactory
import app.naviamp.app.NaviampConnectSessionCredentialRepository
import app.naviamp.app.NaviampConnectTrustRepository
import app.naviamp.desktop.connect.DesktopNaviampConnectAdvertisingEffect
import app.naviamp.desktop.connect.DesktopNaviampConnectDiscoveryEffect
import app.naviamp.desktop.connect.DesktopNaviampConnectNetwork
import app.naviamp.desktop.connect.DesktopNaviampConnectStorageEffects
import app.naviamp.desktop.platform.desktopCoreDiagnosticsPort
import app.naviamp.desktop.playback.bass.DesktopBassPlaybackEngineRuntime
import app.naviamp.desktop.playback.bass.loadDesktopBassAudioBackend
import app.naviamp.desktop.settings.DesktopCoreSettingsSyncPort
import app.naviamp.desktop.settings.DesktopCoreSettingsValueStore
import app.naviamp.desktop.settings.defaultDesktopDataDirectory
import app.naviamp.desktop.settings.defaultDesktopDeviceIdentityPath
import app.naviamp.domain.cache.CachedLyricsSidecarRepository
import app.naviamp.domain.cache.LyricsSidecarCacheService
import app.naviamp.domain.cache.SidecarStatusService
import app.naviamp.domain.home.HomeDate
import app.naviamp.domain.lyrics.naviampOnlineLyricsProviders
import app.naviamp.domain.network.KtorSharedHttpClient
import app.naviamp.domain.playback.AudioOutputDevicePlaybackEngine
import app.naviamp.domain.playback.CoreBassPlaybackEngine
import app.naviamp.domain.playback.ReleasablePlaybackEngine
import app.naviamp.presentation.NaviampCoreDownloadStorageSnapshot
import app.naviamp.presentation.NaviampCoreDownloadedTrack
import app.naviamp.presentation.NaviampCoreHomeDateSource
import app.naviamp.presentation.NaviampCoreBidirectionalConnectCapabilities
import app.naviamp.presentation.NaviampCoreConnectServices
import app.naviamp.presentation.NaviampCoreStoredRepositories
import app.naviamp.presentation.migrateLegacyNaviampPlaybackSession
import app.naviamp.presentation.naviampCorePlaybackServiceCatalog
import app.naviamp.presentation.naviampCoreSettingsValueCatalog
import app.naviamp.presentation.naviampCoreProviderIdentitySettingsMigrationRepository
import app.naviamp.presentation.naviampProviderDeviceId
import app.naviamp.presentation.naviampCoreStoredServiceCatalog
import app.naviamp.presentation.repositoryNaviampCoreDownloadServices
import app.naviamp.presentation.toShellCapabilitiesUi
import app.naviamp.presentation.withStorageBackedSettings
import app.naviamp.storage.StorageDatabaseLocation
import app.naviamp.ui.NaviampStorageLocationKind
import app.naviamp.ui.NaviampStorageLocationUi
import app.naviamp.ui.jvmGeneratedCoverArtBytes
import app.naviamp.ui.resetJvmPlatformCoverArtByteLoader
import app.naviamp.ui.setJvmPlatformCoverArtByteLoader
import app.naviamp.storage.StorageImageCacheRepository
import java.nio.file.Files
import app.naviamp.storage.StorageStoredPathPlaybackAudioAssets
import app.naviamp.storage.toPlaybackLocalAudio
import java.nio.file.Path
import java.security.SecureRandom
import java.time.Instant
import java.time.LocalDateTime
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

/** Owns only Desktop filesystem/native resources required by the shared Core app. */
internal class DesktopComposition private constructor(
    val environment: DesktopNaviampCoreEnvironment,
    private val engine: ReleasablePlaybackEngine,
    private val storage: DesktopStorageRepositories,
    private val castServer: DesktopNaviampCastHttpServerEffect,
) : AutoCloseable {
    override fun close() {
        castServer.close()
        resetJvmPlatformCoverArtByteLoader()
        engine.release()
        storage.close()
    }

    companion object {
        fun create(scope: CoroutineScope): DesktopComposition {
            val nowEpochMillis = System::currentTimeMillis
            val dataDirectory = defaultDesktopDataDirectory()
            Files.createDirectories(dataDirectory)
            val settingsValues = DesktopCoreSettingsValueStore()
            val settingsCatalog = naviampCoreSettingsValueCatalog(settingsValues)
            val connectStorage = DesktopNaviampConnectStorageEffects(settingsValues)
            val connectDebugHost = System.getProperty("naviamp.connect.debugHost")
                ?.takeIf(String::isNotBlank)
                ?: System.getenv("NAVIAMP_CONNECT_DEBUG_HOST")?.takeIf(String::isNotBlank)
            val connectTransport = JvmNaviampConnectTcpTransportFactory().let { transport ->
                connectDebugHost?.let { debugHost ->
                    NaviampConnectEndpointOverrideTransportFactory(
                        delegate = transport,
                        overriddenHosts = setOf(AndroidEmulatorPrivateAddress),
                        overriddenHostPrefixes = setOf(AndroidEmulatorLinkLocalAddressPrefix),
                        replacementHost = debugHost,
                    )
                } ?: transport
            }
            val secureRandom = SecureRandom()
            val castServer = DesktopNaviampCastHttpServerEffect()
            val connectNetwork = DesktopNaviampConnectNetwork()
            val connectServices = NaviampCoreConnectServices(
                deviceCapabilities = NaviampCoreBidirectionalConnectCapabilities,
                displayName = "Naviamp Desktop",
                identity = connectStorage,
                identityVerifier = JvmNaviampConnectIdentityVerifier,
                transport = connectTransport,
                pake = BouncyCastleNaviampConnectPakeFactory,
                cipher = JvmNaviampConnectAuthenticatedCipherFactory,
                trust = NaviampConnectTrustRepository(connectStorage),
                credentials = NaviampConnectSessionCredentialRepository(connectStorage),
                discovery = DesktopNaviampConnectDiscoveryEffect(connectNetwork),
                advertising = DesktopNaviampConnectAdvertisingEffect(connectNetwork),
                newOpaqueId = { UUID.randomUUID().toString() },
                newPairingCode = { secureRandom.nextInt(1_000_000).toString().padStart(6, '0') },
                // The OS CSPRNG is the host boundary; the QR link policy is shared (#715).
                newLinkSecret = { app.naviamp.domain.connect.naviampConnectLinkSecret(ByteArray(16).also(secureRandom::nextBytes)) },
                nowEpochMillis = nowEpochMillis,
            )
            var cacheSettings = settingsCatalog.storedSettings.loadCache()
            val audioCacheDirectory = cacheSettings.customAudioCacheDirectory
                ?.let { path -> runCatching { Path.of(path) }.getOrNull() }
                ?: dataDirectory.resolve("audio-cache")
            val downloadDirectory = cacheSettings.customDownloadDirectory
                ?.let { path -> runCatching { Path.of(path) }.getOrNull() }
                ?: dataDirectory.resolve("downloads")
            val certificateDirectory = dataDirectory.resolve("certificates")
            val storage = DesktopStorageRepositories.open(
                location = StorageDatabaseLocation(dataDirectory.toString()),
                audioCacheDirectory = audioCacheDirectory,
                downloadDirectory = downloadDirectory,
                certificateDirectory = certificateDirectory,
                nowEpochMillis = nowEpochMillis,
                maxAudioBytes = cacheSettings.maxAudioCacheBytes,
                legacyDatabaseFilesOnReset = listOf(
                    dataDirectory.resolve("cache.db"),
                    dataDirectory.resolve("cache.db-wal"),
                    dataDirectory.resolve("cache.db-shm"),
                    dataDirectory.resolve("storage.db"),
                    dataDirectory.resolve("storage.db-wal"),
                    dataDirectory.resolve("storage.db-shm"),
                ),
            )
            val sessions = desktopCoreProviderSessionPort(
                storage = storage.mediaSources,
                serverData = storage.serverData,
                cacheMaintenanceRepository = storage.maintenance,
                identitySettingsMigrations = naviampCoreProviderIdentitySettingsMigrationRepository(settingsValues),
                jellyfinDeviceId = naviampProviderDeviceId(
                    DesktopCoreSettingsValueStore(defaultDesktopDeviceIdentityPath()),
                    "naviamp-desktop",
                ),
                nowEpochMillis = nowEpochMillis,
            )
            val sharedHttpClient = KtorSharedHttpClient()
            val artworkCache = StorageImageCacheRepository(storage.objectBytes) { url ->
                sessions.currentProvider()?.bytesForOwnedUrl(url)
                    ?: sharedHttpClient.getBytes(url)
                    ?: throw IllegalStateException("Could not load artwork.")
            }
            setJvmPlatformCoverArtByteLoader { url ->
                jvmGeneratedCoverArtBytes(url)
                    ?: runCatching {
                        val provider = sessions.currentProvider()
                        if (provider == null) {
                            artworkCache.imageBytes(url)
                        } else {
                            artworkCache.imageBytesForProvider(provider, url) {
                                provider.bytesForOwnedUrl(url)
                                    ?: sharedHttpClient.getBytes(url)
                                    ?: throw IllegalStateException("Could not load artwork.")
                            }
                        }
                    }.getOrNull()
                    ?: ByteArray(0)
            }
            val engine = CoreBassPlaybackEngine(
                backendResult = loadDesktopBassAudioBackend(),
                runtime = DesktopBassPlaybackEngineRuntime(),
            )
            storage.mediaSources.latestMediaSource()?.id?.let { sourceId ->
                migrateLegacyNaviampPlaybackSession(
                    values = settingsValues,
                    sourceId = sourceId,
                    loadCurrent = storage.playbackSessions::loadPlaybackSession,
                    save = storage.playbackSessions::savePlaybackSession,
                )
            }
            val playbackAudioAssets = StorageStoredPathPlaybackAudioAssets(
                downloads = storage.audioStore,
                cache = storage.audioStore,
            ) { Path.of(it).toPlaybackLocalAudio() }
            val waveformAnalyzer = DesktopAudioWaveformAnalyzer()
            val playback = naviampCorePlaybackServiceCatalog(
                scope = scope,
                engine = engine,
                providerSource = sessions.providerSource,
                initialPlaybackSettings = settingsCatalog.storedSettings.loadPlayback(),
                persistPlaybackSettings = settingsCatalog.savePlayback,
                cacheSettings = { cacheSettings },
                activeSourceId = { storage.mediaSources.latestMediaSource()?.id },
                audioAssets = playbackAudioAssets,
                cacheAudio = { sourceId, provider, track, quality ->
                    storage.audioStore.cacheAudioTrack(sourceId, provider, track, quality)
                        .toPlaybackLocalAudio { Path.of(it).toPlaybackLocalAudio() }
                },
                cacheStreamedAudio = { sourceId, track, quality, lengthBytes, feed ->
                    storage.audioStore.saveStreamedAudioTrack(sourceId, track, quality, lengthBytes, feed)
                },
                waveformRepository = storage.audioWaveforms,
                waveformAnalyzer = waveformAnalyzer,
                audioFiles = JvmAudioFileByteSources,
                lyricsRepository = CachedLyricsSidecarRepository(
                    cache = LyricsSidecarCacheService(storage.lyricsSidecars, nowEpochMillis),
                    onlineProviders = naviampOnlineLyricsProviders(sharedHttpClient),
                ),
                lyricsOffsetRepository = storage.lyricsOffsets,
                sidecarStatusRepository = SidecarStatusService(storage.sidecarStatuses, nowEpochMillis),
                playbackSessionRepository = storage.playbackSessions,
                playbackProfileRepository = storage.playbackProfiles,
                saveVisualizerSettings = settingsCatalog.storedSettings.saveVisualizer,
                prepareWaveformAnalysis = waveformAnalyzer::prepare,
                waveformWorkContext = Dispatchers.IO,
            )
            val downloads = repositoryNaviampCoreDownloadServices(
                downloadRepository = storage.audioStore,
                replacementRepository = storage.audioStore,
                keepDownloadedRepository = storage.keepDownloaded,
                artworkCacheRepository = artworkCache,
                toCoreDownload = { stored ->
                    NaviampCoreDownloadedTrack(
                        storageId = stored.filePath,
                        track = stored.track,
                        sizeBytes = stored.sizeBytes,
                        qualityLabel = stored.qualityKey,
                    )
                },
                isStoredDownloadAvailable = { stored -> Files.isRegularFile(Path.of(stored.filePath)) },
                storageStats = {
                    storage.maintenance.stats().let { stats ->
                        NaviampCoreDownloadStorageSnapshot(
                            audioCacheCount = stats.audioCount,
                            audioCacheBytes = stats.audioBytes,
                            pendingProviderActionCount = stats.pendingProviderActionCount,
                        )
                    }
                },
            )
            val shellCapabilities = DesktopCapabilityPresentation.toShellCapabilitiesUi(
                playbackEngine = engine,
                sonicSimilarityAvailable = false,
            ).copy(desktopShortcutPlatform = desktopShortcutPlatform())
            val settingsSyncPort = DesktopCoreSettingsSyncPort(settingsValues)
            val downloadLocation = NaviampStorageLocationUi(
                id = "active-download-directory",
                label = "",
                kind = if (cacheSettings.customDownloadDirectory == null) NaviampStorageLocationKind.AppStorage else NaviampStorageLocationKind.Custom,
                path = downloadDirectory.toAbsolutePath().toString(),
            )
            val audioCacheLocation = NaviampStorageLocationUi(
                id = "active-audio-cache-directory",
                label = "",
                kind = if (cacheSettings.customAudioCacheDirectory == null) NaviampStorageLocationKind.AppStorage else NaviampStorageLocationKind.Custom,
                path = audioCacheDirectory.toAbsolutePath().toString(),
            )
            val catalog = naviampCoreStoredServiceCatalog(
                providerSessions = sessions,
                providerSource = sessions.providerSource,
                playback = playback,
                downloads = downloads,
                playbackEngine = engine,
                settingsSyncPort = settingsSyncPort,
                certificateFiles = app.naviamp.desktop.settings.DesktopCoreCertificateFilePort(certificateDirectory),
                settings = settingsCatalog.storedSettings.withStorageBackedSettings(
                    radioDjPresetRepository = storage.radioDjPresets,
                    onCacheSettingsSaved = { effective -> cacheSettings = effective },
                ),
                repositories = NaviampCoreStoredRepositories(
                    mediaSources = storage.mediaSources,
                    providerMediaSources = storage.mediaSources,
                    libraryIndex = storage.libraryIndex,
                    providerResponses = storage.providerResponses,
                    keepDownloaded = storage.keepDownloaded,
                    radioDjPresets = storage.radioDjPresets,
                    maintenance = storage.maintenance,
                    pendingProviderActions = storage.pendingProviderActions,
                    discoveryAcquisitions = storage.discoveryAcquisitions,
                    updateAudioCacheLimit = storage::updateAudioCacheLimit,
                    keepCertificatesOfOpenForm = storage::keepCertificatesOfOpenForm,
                ),
                externalUri = DesktopExternalUriPort(),
                debugLog = app.naviamp.presentation.NaviampCoreDiagnosticLogServices(
                    share = app.naviamp.desktop.platform.DesktopReportSavePort(),
                    saveInsteadOfShare = true,
                ),
                homeDate = NaviampCoreHomeDateSource {
                    LocalDateTime.now().let { dateTime ->
                        HomeDate(dateTime.year, dateTime.dayOfYear, dateTime.hour)
                    }
                },
                shellCapabilities = shellCapabilities,
                settingsSyncDeviceId = DesktopSettingsSyncDeviceId,
                downloadLocations = listOf(downloadLocation),
                audioCacheLocations = listOf(audioCacheLocation),
                selectedDownloadLocationId = downloadLocation.id,
                selectedAudioCacheLocationId = audioCacheLocation.id,
                sourceId = { storage.mediaSources.latestMediaSource()?.id },
                clockEpochMillis = nowEpochMillis,
                favoritedAtIso8601 = { Instant.now().toString() },
                diagnostics = desktopCoreDiagnosticsPort(storage.maintenance::stats, nowEpochMillis),
            )
            return DesktopComposition(
                environment = desktopNaviampCoreEnvironment(
                    services = catalog.services.copy(connect = connectServices, cast = NaviampCoreCastServices(
                        mediaStore = app.naviamp.app.JvmNaviampCastMediaStore(dataDirectory.resolve("cast")),
                        channel = NaviampCoreCastChannelServices(DesktopNaviampCastTransportFactory(), JvmNaviampCastCryptoEffect()),
                        discovery = DesktopNaviampCastDiscoveryEffect(scope),
                        server = castServer,
                        tokens = NaviampCastSecureTokenSource {
                            java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
                                ByteArray(32).also(secureRandom::nextBytes))
                        },
                    )),
                    providerSessions = sessions,
                    initialState = catalog.initialState,
                    shellCapabilities = shellCapabilities,
                    audioOutputDeviceSelectionAvailable =
                        (engine as? AudioOutputDevicePlaybackEngine)
                            ?.supportsAudioOutputDeviceSelection == true,
                    audioOutputDevices =
                        (engine as? AudioOutputDevicePlaybackEngine)?.outputDevices().orEmpty(),
                    onAsyncFailure = { command, failure ->
                        System.err.println("Naviamp Core command failed: $command: ${failure.message}")
                        failure.printStackTrace()
                    },
                ),
                engine = engine,
                storage = storage,
                castServer = castServer,
            )
        }
    }
}

private const val DesktopSettingsSyncDeviceId = "desktop"
private const val AndroidEmulatorPrivateAddress = "10.0.2.15"
private const val AndroidEmulatorLinkLocalAddressPrefix = "fe80:"
