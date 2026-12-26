package app.naviamp.domain.cache

import app.naviamp.domain.provider.MediaProvider
import kotlinx.coroutines.CancellationException

data class CachedProviderResponse(
    val payload: String,
    val createdAtEpochMillis: Long,
)

interface ProviderResponseStore {
    fun cachedResponse(cacheKey: String): CachedProviderResponse?

    fun touchResponse(
        cacheKey: String,
        lastAccessedEpochMillis: Long,
    )

    fun upsertResponse(
        cacheKey: String,
        providerId: String,
        resourceType: String,
        resourceId: String,
        payload: String,
        createdAtEpochMillis: Long,
        lastAccessedEpochMillis: Long,
    )

    fun deleteResponsesByProviderAndType(
        providerId: String,
        resourceType: String,
    )

    fun deleteResponseByProviderTypeAndId(
        providerId: String,
        resourceType: String,
        resourceId: String,
    )

    /** The payloads saved for one resource type, by cache key. */
    fun responsePayloads(providerId: String, resourceType: String): Map<String, String> = emptyMap()

    /** Replaces a saved payload; its age stays, so it still expires when it would have. */
    fun updateResponsePayload(cacheKey: String, payload: String) = Unit
}

class ProviderResponseCacheService(
    private val store: ProviderResponseStore,
    private val nowMillis: () -> Long,
) : ProviderResponseCacheRepository {
    override suspend fun <T> cachedProviderResponse(
        provider: MediaProvider,
        resourceType: String,
        resourceId: String,
        decode: (String) -> T,
        encode: (T) -> String,
        fetch: suspend () -> T,
        cacheable: (T) -> Boolean,
    ): T {
        val key = cacheKey(provider, resourceType, resourceId)
        store.cachedResponse(key)?.let { cached ->
            store.touchResponse(key, nowMillis())
            return decode(cached.payload)
        }

        val value = fetch()
        if (!cacheable(value)) return value
        val now = nowMillis()
        store.upsertResponse(
            cacheKey = key,
            providerId = provider.cacheNamespace,
            resourceType = resourceType,
            resourceId = resourceId,
            payload = encode(value),
            createdAtEpochMillis = now,
            lastAccessedEpochMillis = now,
        )
        return value
    }

    override suspend fun <T> revalidatedProviderResponse(
        provider: MediaProvider,
        resourceType: String,
        resourceId: String,
        maxAgeMillis: Long,
        decode: (String) -> T,
        encode: (T) -> String,
        fetch: suspend () -> T,
        cacheable: (T) -> Boolean,
    ): T {
        require(maxAgeMillis >= 0) { "The provider response maximum age cannot be negative." }
        val key = cacheKey(provider, resourceType, resourceId)
        val cached = store.cachedResponse(key)
        val now = nowMillis()
        if (cached != null && now - cached.createdAtEpochMillis in 0 until maxAgeMillis) {
            store.touchResponse(key, now)
            return decode(cached.payload)
        }
        return try {
            fetch().also { value ->
                // An uncacheable result is returned as is; the last usable entry stays for stale-on-error.
                if (!cacheable(value)) return value
                val refreshedAt = nowMillis()
                store.upsertResponse(
                    cacheKey = key,
                    providerId = provider.cacheNamespace,
                    resourceType = resourceType,
                    resourceId = resourceId,
                    payload = encode(value),
                    createdAtEpochMillis = refreshedAt,
                    lastAccessedEpochMillis = refreshedAt,
                )
            }
        } catch (cause: CancellationException) {
            throw cause
        } catch (cause: Exception) {
            cached?.let {
                store.touchResponse(key, nowMillis())
                return decode(it.payload)
            }
            throw cause
        }
    }

    override fun invalidateProviderResponses(
        provider: MediaProvider,
        resourceType: String,
    ) {
        store.deleteResponsesByProviderAndType(
            providerId = provider.cacheNamespace,
            resourceType = resourceType,
        )
    }

    override fun invalidateProviderResponse(
        provider: MediaProvider,
        resourceType: String,
        resourceId: String,
    ) {
        store.deleteResponseByProviderTypeAndId(
            providerId = provider.cacheNamespace,
            resourceType = resourceType,
            resourceId = resourceId,
        )
    }

    override fun cachedProviderPayload(provider: MediaProvider, resourceType: String, resourceId: String): CachedProviderResponse? {
        val key = cacheKey(provider, resourceType, resourceId)
        return store.cachedResponse(key)?.also { store.touchResponse(key, nowMillis()) }
    }

    override fun storeProviderPayload(provider: MediaProvider, resourceType: String, resourceId: String, payload: String) {
        val now = nowMillis()
        store.upsertResponse(
            cacheKey = cacheKey(provider, resourceType, resourceId),
            providerId = provider.cacheNamespace,
            resourceType = resourceType,
            resourceId = resourceId,
            payload = payload,
            createdAtEpochMillis = now,
            lastAccessedEpochMillis = now,
        )
    }

    override fun updateProviderPayloads(provider: MediaProvider, resourceType: String, update: (String) -> String?) {
        store.responsePayloads(provider.cacheNamespace, resourceType).forEach { (key, payload) ->
            update(payload)?.let { store.updateResponsePayload(key, it) }
        }
    }

    override fun cachedExternalResponse(namespace: String, resourceType: String, resourceId: String): CachedProviderResponse? {
        val key = externalCacheKey(namespace, resourceType, resourceId)
        return store.cachedResponse(key)?.also { store.touchResponse(key, nowMillis()) }
    }

    override fun storeExternalResponse(namespace: String, resourceType: String, resourceId: String, payload: String) {
        val now = nowMillis()
        store.upsertResponse(
            cacheKey = externalCacheKey(namespace, resourceType, resourceId),
            providerId = namespace,
            resourceType = resourceType,
            resourceId = resourceId,
            payload = payload,
            createdAtEpochMillis = now,
            lastAccessedEpochMillis = now,
        )
    }

    private fun externalCacheKey(namespace: String, resourceType: String, resourceId: String): String =
        "external:$namespace:$resourceType:$resourceId"

    private fun cacheKey(provider: MediaProvider, resourceType: String, resourceId: String): String =
        "${provider.cacheNamespace}:$resourceType:$resourceId"
}
