package app.naviamp.storage

import app.cash.sqldelight.db.SqlDriver
import app.naviamp.domain.cache.CacheMaintenanceRepository
import app.naviamp.domain.cache.MaximumPersistentArtworkCacheBytes
import app.naviamp.domain.cache.ProviderResponseCacheService
import app.naviamp.domain.cache.StorageCacheStats
import kotlinx.serialization.json.Json

/**
 * Portable SQLDelight repository graph shared by every thin host.
 *
 * Hosts select and own the driver, its executor, credential protection, native file cleanup, and database-size
 * lookup. Repository assembly and SQL maintenance behavior remain identical on every platform.
 */
class StorageCoreRepositoryCatalog(
    database: NaviampStorageDatabase,
    driver: SqlDriver,
    executor: NaviampStorageExecutor,
    credentialProtector: StorageCredentialProtector,
    nowEpochMillis: () -> Long,
    databaseLabel: String,
    databaseBytes: () -> Long = { 0L },
    cachedAudioFileExists: (String) -> Boolean,
    downloadedAudioFileExists: (String) -> Boolean,
    deleteKnownAudioCacheFile: (String) -> Boolean,
    deleteKnownDownloadFile: (String) -> Boolean,
    audioFolderAvailable: (filePath: String) -> Boolean,
    maxImageBytes: Long = MaximumPersistentArtworkCacheBytes,
    maxAudioBytes: Long = DefaultStorageAudioCacheBytes,
    maxAudioWaveformBytes: Long = DefaultStorageAudioWaveformCacheBytes,
    maxHotImageBytes: Long = DefaultStorageHotImageCacheBytes,
    audioCacheDirectory: () -> String = { "" },
    downloadDirectory: () -> String = { "" },
    hotImageCount: () -> Int = { 0 },
    hotImageBytes: () -> Long = { 0L },
    clearHotImages: () -> Unit = {},
    clearAdditionalData: () -> Unit = {},
    recoveryState: StorageRecoveryState? = null,
    deleteAudioFileInAnyFolder: (filePath: String) -> Boolean = { false },
    /** Left out by hosts that import no certificates. */
    certificateFolder: StorageCertificateFolder? = null,
) {
    private val queries = database.naviampStorageQueries
    private val rows = StorageMaintenanceStore(queries, executor, nowEpochMillis)
    private val certificates = certificateFolder?.let { StorageCertificateFiles(queries, credentialProtector, it, audioFolderAvailable) }
    private var currentMaxAudioBytes = maxAudioBytes.coerceAtLeast(0L)

    /** The one journal of this database, with the host's file functions; its [StorageAudioStore] takes it too. */
    val fileJournal = StorageFileJournal(
        queries = queries,
        cachedAudioFileExists = cachedAudioFileExists,
        downloadedAudioFileExists = downloadedAudioFileExists,
        deleteKnownAudioCacheFile = deleteKnownAudioCacheFile,
        deleteKnownDownloadFile = deleteKnownDownloadFile,
        folderAvailable = audioFolderAvailable,
        nowEpochMillis = nowEpochMillis,
        deleteAudioFileInAnyFolder = deleteAudioFileInAnyFolder,
        certificates = certificates,
    )
    private val leftoverCleanup = StorageLeftoverCleanup(queries, driver, executor, fileJournal, nowEpochMillis)

    fun updateAudioCacheLimit(maxBytes: Long) {
        currentMaxAudioBytes = maxBytes.coerceAtLeast(0L)
    }

    /** Keeps the certificate files in [paths], asked at each deletion, although no saved server uses them any more. */
    fun keepCertificatesOfOpenForm(paths: () -> Set<String>) {
        certificates?.inOpenForm = paths
    }

    /**
     * Protects the current track and bounded upcoming queue from cache eviction on every host. It reads on the thread of the
     * trim that asks: storage work, but still the caller's own thread when the cache limit changes.
     */
    fun protectedCachedAudioTrackIds(): Set<String> {
        val sourceId = mediaSources.latestMediaSource()?.id ?: return emptySet()
        val session = playbackSessions.read(sourceId) ?: return emptySet()
        if (session.currentIndex !in session.tracks.indices) return emptySet()
        return session.tracks
            .drop(session.currentIndex)
            .take(ProtectedAudioCacheQueueWindow)
            .mapTo(mutableSetOf()) { track -> track.id }
    }

    val mediaSources =
        StorageMediaSourceStore(queries, driver, executor, nowEpochMillis, credentialProtector, recovery = recoveryState, certificates = certificates)
    val serverData = StorageServerDataStore(queries, mediaSources, executor, fileJournal)
    private val favoriteChangeTimes = StorageFavoriteChangeTimes(nowEpochMillis)
    val favorites =
        StorageFavoriteStore(queries, executor, nowEpochMillis, favoriteChangeTimes) { libraryConversion.awaitHearts() }
    val libraryLists: StorageLibraryListStore =
        StorageLibraryListStore(queries, executor, nowEpochMillis) { libraryConversion.awaitLists() }
    private val libraryConversion: StorageLibraryConversion =
        StorageLibraryConversion(queries, executor, libraryLists, nowEpochMillis)
    val libraryIndex = StorageLibraryIndexStore(queries, driver, mediaSources, executor, nowEpochMillis, libraryLists, favorites)
    val providerResponseRows = StorageProviderResponseStore(queries)
    val providerResponses = ProviderResponseCacheService(
        providerResponseRows,
        nowEpochMillis,
    )
    val keepDownloaded = StorageKeepDownloadedStore(queries, nowEpochMillis)
    val radioDjPresets = StorageRadioDjPresetStore(queries, nowEpochMillis, recoveryState)
    val playbackSessions = StoragePlaybackSessionStore(queries, executor, nowEpochMillis)
    val playbackProfiles = StoragePlaybackProfileStore(queries, nowEpochMillis, recoveryState)
    val playbackHistory = StoragePlaybackHistoryStore(queries)
    val pendingProviderActions = StoragePendingProviderActionStore(queries, executor, favorites, favoriteChangeTimes, nowEpochMillis)
    val discoveryAcquisitions = StorageDiscoveryAcquisitionStore(queries)
    val audioWaveforms = StorageAudioWaveformStore(
        queries = queries,
        json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
        nowMillis = nowEpochMillis,
        maxAudioWaveformCacheBytes = maxAudioWaveformBytes,
        executor = executor,
    )
    val lyricsOffsets = StorageLyricsOffsetStore(queries, nowEpochMillis, recoveryState)
    val lyricsSidecars = StorageLyricsSidecarStore(queries)
    val sidecarStatuses = StorageSidecarStatusStore(queries)

    val maintenance: CacheMaintenanceRepository<StorageCacheStats> =
        object : CacheMaintenanceRepository<StorageCacheStats> {
            override suspend fun clearProviderData() = rows.clearProviderData()

            override suspend fun clearCacheData() {
                clearHotImages()
                rows.clearCacheData(deleteKnownAudioCacheFile)
            }

            override suspend fun clearDownloadData() = rows.clearDownloadData(deleteKnownDownloadFile)

            override suspend fun clearAll() {
                libraryIndex.clearLibraryData(null)
                executor.write { playbackHistory.clear() }
                // Before the two below, which forget a file whose drive is away; this records it first.
                serverData.deleteAllServers()
                clearCacheData()
                clearDownloadData()
                clearAdditionalData()
            }

            override suspend fun pruneUnusedSourceScopes(
                activeSourceIds: Set<String>,
                lastConnectedBeforeEpochMillis: Long,
                limit: Long,
            ): Int = serverData.pruneUnusedSourceScopes(activeSourceIds, lastConnectedBeforeEpochMillis, limit)

            override suspend fun convertSavedLibrary() = libraryConversion.run()

            override suspend fun removeLeftovers() = leftoverCleanup.run()

            override suspend fun reclaimSpace(isIdle: () -> Boolean): Boolean =
                reclaimStorageSpace(driver, executor, isIdle)

            override fun stats(): StorageCacheStats = rows.stats(
                databaseLabel = databaseLabel,
                databaseBytes = databaseBytes(),
                hotImageCount = hotImageCount(),
                hotImageBytes = hotImageBytes(),
                maxImageBytes = maxImageBytes,
                maxAudioBytes = currentMaxAudioBytes,
                maxAudioWaveformBytes = maxAudioWaveformBytes,
                maxHotImageBytes = maxHotImageBytes,
                audioCacheDirectory = audioCacheDirectory(),
                downloadDirectory = downloadDirectory(),
            )
        }
}

const val DefaultStorageAudioCacheBytes = 2L * 1024L * 1024L * 1024L
const val DefaultStorageAudioWaveformCacheBytes = 32L * 1024L * 1024L
const val DefaultStorageHotImageCacheBytes = 32L * 1024L * 1024L
private const val ProtectedAudioCacheQueueWindow = 11
