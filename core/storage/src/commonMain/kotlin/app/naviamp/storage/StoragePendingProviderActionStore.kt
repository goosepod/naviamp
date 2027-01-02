package app.naviamp.storage

import app.naviamp.domain.library.FavoriteChanges
import app.naviamp.domain.library.ServerHeart
import app.naviamp.domain.provider.PendingProviderAction
import app.naviamp.domain.provider.PendingProviderActionRepository
import app.naviamp.domain.provider.favoriteKindOfAction
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

class StoragePendingProviderActionStore(
    private val queries: NaviampStorageQueries,
    private val executor: NaviampStorageExecutor,
    private val favorites: StorageFavoriteStore,
    private val changeTimes: StorageFavoriteChangeTimes,
    private val nowEpochMillis: () -> Long,
) : PendingProviderActionRepository {
    override suspend fun enqueuePendingProviderAction(
        sourceId: String,
        actionType: String,
        entityId: String,
        boolValue: Boolean?,
        longValue: Long?,
        replaceMatchingEntityAction: Boolean,
    ) {
        // In one transaction, so that a server answer never finds a favorite without its unsent change.
        keeping {
            if (!queries.isServerSaved(sourceId)) return@keeping
            if (replaceMatchingEntityAction) queries.deletePendingProviderActionsForEntity(sourceId, actionType, entityId)
            queries.insertPendingProviderAction(
                sourceId, actionType, entityId, boolValue?.let { if (it) 1L else 0L }, longValue, nowEpochMillis(),
            )
        }
    }

    override suspend fun pendingProviderActions(sourceId: String): List<PendingProviderAction> =
        executor.read { queries.selectPendingProviderActions(sourceId).executeAsList().map { it.toPendingProviderAction() } }

    override suspend fun pendingProviderAction(id: Long): PendingProviderAction? =
        executor.read { queries.selectPendingProviderAction(id).executeAsOneOrNull()?.toPendingProviderAction() }

    override suspend fun deletePendingProviderAction(id: Long) {
        keeping {
            val sent = queries.selectPendingProviderAction(id).executeAsOneOrNull() ?: return@keeping
            favoriteKindOfAction(sent.action_type)?.let { kind ->
                changeTimes.note(sent.source_id, kind, sent.entity_id)
                queries.keepSentHeart(kind, sent, nowEpochMillis())
            }
            queries.deletePendingProviderAction(id)
        }
    }

    override suspend fun deletePendingProviderActions(sourceId: String, actionType: String, entityId: String) {
        keeping {
            favoriteKindOfAction(actionType)?.let { kind -> changeTimes.note(sourceId, kind, entityId) }
            queries.deletePendingProviderActionsForEntity(sourceId, actionType, entityId)
        }
    }

    override suspend fun settlePendingProviderAction(id: Long, heart: ServerHeart?, requestedAtEpochMillis: Long): FavoriteChanges =
        favorites.settleUnsentChange(id, heart, requestedAtEpochMillis)

    override suspend fun postponePendingProviderAction(id: Long) {
        executor.write { queries.postponePendingProviderAction(nowEpochMillis(), id) }
    }

    override suspend fun refusePendingProviderAction(id: Long, nextTryAtEpochMillis: Long) {
        executor.write { queries.refusePendingProviderAction(nowEpochMillis(), nextTryAtEpochMillis, id) }
    }

    /**
     * Runs [change] in one transaction, also for a caller that is cancelled while it waits for its turn: a change the user
     * made must not be lost, and one the server has must not be sent again, because a listen would count twice.
     */
    private suspend fun keeping(change: () -> Unit) = withContext(NonCancellable) {
        executor.write {
            retryingInterrupted {
                queries.transaction {
                    queries.takeWriteLock()
                    change()
                }
            }
        }
    }
}

private fun Pending_provider_action.toPendingProviderAction() = PendingProviderAction(
    id = id,
    sourceId = source_id,
    actionType = action_type,
    entityId = entity_id,
    boolValue = bool_value?.let { it != 0L },
    longValue = long_value,
    createdAtEpochMillis = created_at_epoch_millis,
    lastAttemptAtEpochMillis = last_attempt_at_epoch_millis,
    refusalCount = refusal_count.toInt(),
    firstRefusedAtEpochMillis = first_refused_at_epoch_millis,
    nextTryAtEpochMillis = next_try_at_epoch_millis,
)
