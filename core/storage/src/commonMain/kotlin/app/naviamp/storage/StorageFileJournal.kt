package app.naviamp.storage

import app.naviamp.domain.cache.isNaviampOwnedAudioFileName
import app.naviamp.domain.cache.isSavedAudioUsable
import app.naviamp.domain.diagnostics.NaviampLog

/**
 * Remembers audio and certificate files that may be on disk without a row that uses them, so that none is forgotten
 * when the app stops between a file step and its database step. A path is recorded before the file is created, or in the
 * transaction that deletes or replaces its row. One instance per database; call its functions that do not suspend
 * only from [NaviampStorageExecutor.write]. Both [record] and [settle] also work inside the caller's open transaction.
 */
class StorageFileJournal(
    private val queries: NaviampStorageQueries,
    private val cachedAudioFileExists: (String) -> Boolean,
    private val downloadedAudioFileExists: (String) -> Boolean,
    private val deleteKnownAudioCacheFile: (String) -> Boolean,
    private val deleteKnownDownloadFile: (String) -> Boolean,
    /** Whether the folder a file belongs in can be looked into, so that a file missing there is really gone. */
    internal val folderAvailable: (filePath: String) -> Boolean,
    private val nowEpochMillis: () -> Long,
    /**
     * Deletes one regular file, never through a link, in whichever folder it is, and returns whether it did. Hosts
     * whose audio folders cannot be changed leave it out.
     */
    private val deleteAudioFileInAnyFolder: (filePath: String) -> Boolean = { false },
    /** Left out by hosts that import no certificates. */
    private val certificates: StorageCertificateFiles? = null,
) {
    /** What earlier starts recorded and this one has not settled. Taken before this start's first entry, never again. */
    private var fromEarlierStarts: MutableSet<String>? = null

    /** Whether the file of a saved row can be used. */
    internal fun fileExists(path: String, storeKind: String): Boolean =
        isSavedAudioUsable { hostFileExists(path, storeKind) }

    /** For a row whose file does not exist: whether it is gone, not only out of reach. No file can come back at a path the host cannot read. */
    internal fun fileOfRowIsGone(path: String): Boolean = try {
        folderAvailable(path)
    } catch (failure: Exception) {
        NaviampLog.warn("storage.audio_file.path_unreadable", throwable = failure)
        true
    }

    private fun hostFileExists(path: String, storeKind: String): Boolean =
        if (storeKind == DownloadStoreKind) downloadedAudioFileExists(path) else cachedAudioFileExists(path)

    /** Returns whether the file is gone. The host deletes only Naviamp's own files in the store's current folder. */
    internal fun deleteFile(path: String, storeKind: String): Boolean =
        if (storeKind == DownloadStoreKind) deleteKnownDownloadFile(path) else deleteKnownAudioCacheFile(path)

    fun record(path: String, storeKind: String) {
        fromEarlierStarts().remove(path)
        queries.insertPendingFile(path, storeKind, nowEpochMillis())
    }

    /** Does what [record] does for every file of a source, before its deletion, and returns their paths. */
    internal fun recordFilesOfSource(sourceId: String, certificatePaths: List<String>): List<String> {
        val paths = queries.selectAudioFilePathsOfSource(sourceId).executeAsList() + certificatePaths
        val earlier = fromEarlierStarts()
        paths.forEach(earlier::remove)
        queries.recordFilesOfSource(sourceId, certificatePaths, nowEpochMillis())
        return paths
    }

    /**
     * Deletes the file unless a row uses it, then ends its entry. The entry stays, for a later start, while the file
     * cannot be deleted or its folder is out of reach. Does nothing for a path that is not recorded.
     */
    fun settle(path: String) {
        queries.selectPendingFile(path).executeAsOneOrNull()?.let(::settle)
    }

    /** Ends the entry of a file that was never created. */
    fun forget(path: String) = queries.deletePendingFile(path)

    /** Settles [paths] in short writes, so that deleting many files does not keep playback waiting for the writer. */
    suspend fun settle(paths: List<String>, executor: NaviampStorageExecutor) =
        paths.chunked(FilesPerWrite).forEach { batch -> executor.write { settleTogether(batch) } }

    /**
     * When a write fails, its entries stay although files are deleted; settling them again then finds the files gone.
     * Each certificate has its own write, because it keeps other connections waiting while every source is read.
     */
    private fun settleTogether(paths: List<String>) {
        val (certificatePaths, audioPaths) = paths.partition { certificates?.isImported(it) == true }
        (listOf(audioPaths) + certificatePaths.chunked(1)).filter { it.isNotEmpty() }.forEach { together ->
            retryingInterrupted {
                queries.transaction {
                    queries.takeWriteLock()
                    together.forEach(::settle)
                }
            }
        }
    }

    /**
     * Finishes, in short writes, what earlier starts left between their file and database steps. It never touches
     * what this start recorded, which playback may still read. A pass that stops early is finished by the next call;
     * after that, further calls do nothing.
     */
    suspend fun settleAll(executor: NaviampStorageExecutor) {
        do {
            val settled = executor.write {
                val batch = fromEarlierStarts().take(FilesPerWrite).ifEmpty { return@write false }
                settleTogether(batch)
                fromEarlierStarts().removeAll(batch.toSet())
            }
        } while (settled)
    }

    private fun fromEarlierStarts(): MutableSet<String> = fromEarlierStarts
        ?: queries.selectPendingFiles().executeAsList().mapTo(mutableSetOf()) { it.file_path }.also { fromEarlierStarts = it }

    private fun settle(pending: Pending_file) {
        val path = pending.file_path
        if (pending.store_kind == CertificateStoreKind) {
            if (certificates?.settle(path) == true) queries.deletePendingFile(path)
            return
        }
        if (queries.audioFileReferenceCount(path).executeAsOne() > 0L) {
            queries.deletePendingFile(path)
            return
        }
        if (isGone(path, pending.store_kind)) queries.deletePendingFile(path)
    }

    /** The user may have changed the folder since the file was recorded; only a name Naviamp generated is deleted there. */
    private fun deleteFromEarlierFolder(path: String): Boolean =
        isNaviampOwnedAudioFileName(path.substringAfterLast('/').substringAfterLast('\\')) && deleteAudioFileInAnyFolder(path)

    /** A file the host fails to handle is not known to be gone, and must not keep the others from being settled. */
    private fun isGone(path: String, storeKind: String): Boolean = try {
        // The folder is asked last: a drive removed at any point before makes its files look gone.
        (!hostFileExists(path, storeKind) || deleteFile(path, storeKind) || deleteFromEarlierFolder(path)) && folderAvailable(path)
    } catch (failure: Exception) {
        NaviampLog.warn("storage.audio_file.settle_failed", throwable = failure)
        false
    }
}

/** Each write is a commit that waits for the disk, which costs more than deleting a file. */
internal const val FilesPerWrite = 20

internal const val CacheStoreKind = "cache"
internal const val DownloadStoreKind = "download"
internal const val CertificateStoreKind = "certificate"
