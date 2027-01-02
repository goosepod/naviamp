package app.naviamp.app

import app.naviamp.domain.library.FavoriteChanges
import app.naviamp.domain.library.ServerHeart
import app.naviamp.domain.provider.PendingProviderAction
import app.naviamp.domain.provider.PendingProviderActionRepository

internal object EmptyPendingProviderActions : PendingProviderActionRepository {
    override suspend fun enqueuePendingProviderAction(
        sourceId: String,
        actionType: String,
        entityId: String,
        boolValue: Boolean?,
        longValue: Long?,
        replaceMatchingEntityAction: Boolean,
    ) = Unit

    override suspend fun pendingProviderActions(sourceId: String): List<PendingProviderAction> = emptyList()
    override suspend fun pendingProviderAction(id: Long): PendingProviderAction? = null
    override suspend fun deletePendingProviderAction(id: Long) = Unit
    override suspend fun deletePendingProviderActions(sourceId: String, actionType: String, entityId: String) = Unit
    override suspend fun settlePendingProviderAction(id: Long, heart: ServerHeart?, requestedAtEpochMillis: Long) = FavoriteChanges.None
    override suspend fun postponePendingProviderAction(id: Long) = Unit
    override suspend fun refusePendingProviderAction(id: Long, nextTryAtEpochMillis: Long) = Unit
}
