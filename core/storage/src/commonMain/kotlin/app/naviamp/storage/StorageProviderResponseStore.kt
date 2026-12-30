package app.naviamp.storage

import app.naviamp.domain.cache.ProviderResponseStore
import app.naviamp.domain.cache.CachedProviderResponse

class StorageProviderResponseStore(
    private val queries: NaviampStorageQueries,
) : ProviderResponseStore {
    override fun cachedResponse(cacheKey: String): CachedProviderResponse? =
        queries.readStoredParts({ it.payload_part.length }) { start, length ->
            queries.selectResponsePart(start, length, cacheKey).executeAsOneOrNull()
        }?.let { parts ->
            CachedProviderResponse(
                payload = parts.joinToString("") { it.payload_part },
                createdAtEpochMillis = parts.first().created_at_epoch_millis,
            )
        }

    override fun touchResponse(
        cacheKey: String,
        lastAccessedEpochMillis: Long,
    ) {
        queries.touchResponse(lastAccessedEpochMillis, cacheKey)
    }

    override fun upsertResponse(
        cacheKey: String,
        providerId: String,
        resourceType: String,
        resourceId: String,
        payload: String,
        createdAtEpochMillis: Long,
        lastAccessedEpochMillis: Long,
    ) {
        queries.upsertResponse(
            cache_key = cacheKey,
            provider_id = providerId,
            resource_type = resourceType,
            resource_id = resourceId,
            payload = payload,
            created_at_epoch_millis = createdAtEpochMillis,
            last_accessed_epoch_millis = lastAccessedEpochMillis,
        )
    }

    override fun responsePayloads(providerId: String, resourceType: String): Map<String, String> =
        queries.selectResponseKeysByProviderAndType(provider_id = providerId, resource_type = resourceType)
            .executeAsList()
            .mapNotNull { key -> cachedResponse(key)?.let { key to it.payload } }
            .toMap()

    override fun updateResponsePayload(cacheKey: String, payload: String) {
        queries.updateResponsePayload(payload, cacheKey)
    }

    override fun deleteResponsesByProviderAndType(
        providerId: String,
        resourceType: String,
    ) {
        queries.deleteResponsesByProviderAndType(
            provider_id = providerId,
            resource_type = resourceType,
        )
    }

    override fun deleteResponseByProviderTypeAndId(
        providerId: String,
        resourceType: String,
        resourceId: String,
    ) {
        queries.deleteResponseByProviderTypeAndId(
            provider_id = providerId,
            resource_type = resourceType,
            resource_id = resourceId,
        )
    }
}
