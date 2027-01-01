package app.naviamp.desktop

import app.cash.sqldelight.db.SqlDriver
import app.naviamp.domain.cache.AudioByteStoreService
import app.naviamp.domain.cache.CacheMaintenanceRepository
import app.naviamp.domain.cache.MaximumPersistentArtworkCacheBytes
import app.naviamp.domain.cache.StorageCacheStats
import app.naviamp.desktop.settings.desktopCertificatePath
import app.naviamp.domain.network.KtorSharedHttpClient
import app.naviamp.storage.NaviampStorageDatabase
import app.naviamp.storage.NaviampStorageExecutor
import app.naviamp.storage.StorageAudioStore
import app.naviamp.storage.DefaultStorageAudioCacheBytes
import app.naviamp.storage.DefaultStorageAudioWaveformCacheBytes
import app.naviamp.storage.StorageCertificateFolder
import app.naviamp.storage.StorageCoreRepositoryCatalog
import app.naviamp.storage.StorageCredentialProtector
import app.naviamp.storage.StorageDatabaseDriverFactory
import app.naviamp.storage.StorageDatabaseLocation
import app.naviamp.storage.StorageObjectByteStore
import app.naviamp.storage.initializeNaviampStorageDatabase
import app.naviamp.storage.isStorageFolderAvailable
import kotlinx.coroutines.Dispatchers
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/** Desktop driver/path effects mounted on the same portable repository graph as Android and iOS. */
class DesktopStorageRepositories private constructor(
    private val driver: SqlDriver,
    internal val database: NaviampStorageDatabase,
    private val repositories: StorageCoreRepositoryCatalog,
    val objectBytes: StorageObjectByteStore,
    val audioCacheBytes: DesktopMutableAudioByteStore,
    val downloadBytes: DesktopMutableAudioByteStore,
    val audioStore: StorageAudioStore,
) : AutoCloseable {
    val mediaSources get() = repositories.mediaSources
    val serverData get() = repositories.serverData
    val providerResponses get() = repositories.providerResponses
    internal val providerResponseRows get() = repositories.providerResponseRows
    val audioWaveforms get() = repositories.audioWaveforms
    val lyricsSidecars get() = repositories.lyricsSidecars
    val lyricsOffsets get() = repositories.lyricsOffsets
    val sidecarStatuses get() = repositories.sidecarStatuses
    val libraryIndex get() = repositories.libraryIndex
    val keepDownloaded get() = repositories.keepDownloaded
    val pendingProviderActions get() = repositories.pendingProviderActions
    val playbackSessions get() = repositories.playbackSessions
    val playbackProfiles get() = repositories.playbackProfiles
    val playbackHistory get() = repositories.playbackHistory
    val radioDjPresets get() = repositories.radioDjPresets
    val discoveryAcquisitions get() = repositories.discoveryAcquisitions
    val maintenance: CacheMaintenanceRepository<StorageCacheStats> get() = repositories.maintenance

    fun updateAudioCacheLimit(maxBytes: Long) {
        audioStore.updateAudioCacheLimit(maxBytes)
        repositories.updateAudioCacheLimit(maxBytes)
    }

    fun keepCertificatesOfOpenForm(paths: () -> Set<String>) = repositories.keepCertificatesOfOpenForm(paths)

    override fun close() = driver.close()

    companion object {
        fun open(
            location: StorageDatabaseLocation,
            audioCacheDirectory: Path,
            downloadDirectory: Path,
            certificateDirectory: Path,
            nowEpochMillis: () -> Long = DesktopSystemClock::nowEpochMillis,
            credentialProtector: StorageCredentialProtector =
                app.naviamp.desktop.security.DesktopCredentialProtector(),
            driverFactory: StorageDatabaseDriverFactory = DesktopStorageDatabaseDriverFactory,
            maxImageBytes: Long = MaximumPersistentArtworkCacheBytes,
            maxAudioBytes: Long = DefaultStorageAudioCacheBytes,
            maxAudioWaveformBytes: Long = DefaultStorageAudioWaveformCacheBytes,
            legacyDatabaseFilesOnReset: List<Path> = emptyList(),
        ): DesktopStorageRepositories {
            val driver = driverFactory.create(location)
            val executor = NaviampStorageExecutor(Dispatchers.IO)
            return try {
                val database = initializeNaviampStorageDatabase(driver)
                val databasePath = Path.of(location.directoryPath).resolve(location.fileName)
                val audioCacheBytes = DesktopMutableAudioByteStore(audioCacheDirectory)
                val downloadBytes = DesktopMutableAudioByteStore(downloadDirectory)
                val knownFiles = DesktopKnownFileDeleter()
                val deleteCached: (String) -> Boolean = { filePath ->
                    runCatching { knownFiles.deleteOwnedAudioFile(audioCacheDirectory, Path.of(filePath)) }.getOrDefault(false)
                }
                val deleteDownloaded: (String) -> Boolean = { filePath ->
                    runCatching { knownFiles.deleteOwnedAudioFile(downloadDirectory, Path.of(filePath)) }.getOrDefault(false)
                }
                val deleteRegular: (String) -> Boolean = { filePath ->
                    runCatching { knownFiles.deleteRegularFile(Path.of(filePath)) }.getOrDefault(false)
                }
                val repositories = StorageCoreRepositoryCatalog(
                    database = database,
                    driver = driver,
                    executor = executor,
                    credentialProtector = credentialProtector,
                    nowEpochMillis = nowEpochMillis,
                    databaseLabel = databasePath.toAbsolutePath().toString(),
                    databaseBytes = { runCatching { Files.size(databasePath) }.getOrDefault(0L) },
                    cachedAudioFileExists = ::audioFileExists,
                    downloadedAudioFileExists = ::audioFileExists,
                    deleteKnownAudioCacheFile = deleteCached,
                    deleteKnownDownloadFile = deleteDownloaded,
                    deleteAudioFileInAnyFolder = deleteRegular,
                    certificateFolder = StorageCertificateFolder(
                        filePath = { fileName -> desktopCertificatePath(certificateDirectory, fileName).toString() },
                        deleteRegularFile = deleteRegular,
                        hasNoRegularFile = { filePath -> knownFiles.hasNoRegularFile(Path.of(filePath)) },
                    ),
                    audioFolderAvailable = { filePath -> isFolderAvailable(Path.of(filePath), databasePath.parent) },
                    maxImageBytes = maxImageBytes,
                    maxAudioBytes = maxAudioBytes,
                    maxAudioWaveformBytes = maxAudioWaveformBytes,
                    maxHotImageBytes = 0L,
                    audioCacheDirectory = { audioCacheDirectory.toAbsolutePath().toString() },
                    downloadDirectory = { downloadDirectory.toAbsolutePath().toString() },
                    clearAdditionalData = { legacyDatabaseFilesOnReset.forEach(knownFiles::deleteFile) },
                )
                val httpClient = KtorSharedHttpClient()
                DesktopStorageRepositories(
                    driver = driver,
                    database = database,
                    repositories = repositories,
                    objectBytes = StorageObjectByteStore(
                        queries = database.naviampStorageQueries,
                        nowMillis = nowEpochMillis,
                        maxImageCacheBytes = maxImageBytes,
                        executor = executor,
                        // The desktop SQLite driver has no row size limit.
                        readsWholeImages = true,
                    ),
                    audioCacheBytes = audioCacheBytes,
                    downloadBytes = downloadBytes,
                    audioStore = StorageAudioStore(
                        queries = database.naviampStorageQueries,
                        audioCacheByteStoreService = AudioByteStoreService(audioCacheBytes, httpClient),
                        downloadAudioByteStoreService = AudioByteStoreService(downloadBytes, httpClient),
                        nowEpochMillis = nowEpochMillis,
                        executor = executor,
                        journal = repositories.fileJournal,
                        maxAudioCacheBytes = maxAudioBytes,
                        protectedTrackIds = repositories::protectedCachedAudioTrackIds,
                    ),
                )
            } catch (failure: Throwable) {
                driver.close()
                throw failure
            }
        }

        /** Fails for a path this system cannot read, so the shared store decides what that means. */
        private fun audioFileExists(filePath: String): Boolean = Files.isRegularFile(Path.of(filePath))

        /** The file facts for the shared rule. The app keeps its own files beside the database. */
        private fun isFolderAvailable(file: Path, databaseFolder: Path): Boolean = isStorageFolderAvailable(
            foldersUpwards = generateSequence(file.toAbsolutePath().normalize().parent, Path::getParent),
            appStorage = databaseFolder.toAbsolutePath().normalize(),
            isDirectory = { Files.isDirectory(it) },
            isNothing = { Files.notExists(it, LinkOption.NOFOLLOW_LINKS) },
        )
    }
}
