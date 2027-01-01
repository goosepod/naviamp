package app.naviamp.storage

import app.naviamp.domain.cache.ServerDataRepository
import app.naviamp.domain.cache.ServerDataSummary
import app.naviamp.domain.diagnostics.NaviampLog
import app.naviamp.domain.source.sourcesOfServer
import kotlinx.coroutines.CancellationException

/**
 * Deletes servers with everything saved for them. The rows go in one transaction, which also records their audio and
 * certificate files in [journal]; the files follow in short writes. Files that cannot be deleted now, or that are left
 * because the app closes, are deleted on a later start.
 */
class StorageServerDataStore(
    private val queries: NaviampStorageQueries,
    private val mediaSources: StorageMediaSourceStore,
    private val executor: NaviampStorageExecutor,
    private val journal: StorageFileJournal,
) : ServerDataRepository {
    override suspend fun serverDataSummary(sourceId: String): ServerDataSummary? = executor.read {
        val sourceIds = serverSourceIds(sourceId).ifEmpty { return@read null }
        queries.selectServerDataSummary(sourceIds, ::ServerDataSummary).executeAsOne()
    }

    override suspend fun deleteServer(sourceId: String): Set<String> = delete { serverSourceIds(sourceId) }.toSet()

    suspend fun deleteAllServers() {
        delete { mediaSources.mediaSources().map { it.id } }
    }

    /** Returns how many sources were removed. */
    suspend fun pruneUnusedSourceScopes(
        activeSourceIds: Set<String>,
        lastConnectedBeforeEpochMillis: Long,
        limit: Long,
    ): Int = delete { mediaSources.unusedSourceScopes(activeSourceIds, lastConnectedBeforeEpochMillis, limit) }.size

    private fun serverSourceIds(sourceId: String): List<String> =
        mediaSources.mediaSources().sourcesOfServer(sourceId).map { it.id }

    private suspend fun delete(select: () -> List<String>): List<String> {
        val deleted = executor.write { retryingInterrupted { mediaSources.deleteSources(journal, select) } }
        try {
            journal.settle(deleted.files, executor)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // The sources are gone, so this is no failure of the deletion. The files stay recorded.
            NaviampLog.warn("storage.server.files_kept", throwable = failure)
        }
        return deleted.sourceIds
    }
}
