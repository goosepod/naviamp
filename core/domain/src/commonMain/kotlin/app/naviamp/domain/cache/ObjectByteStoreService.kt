package app.naviamp.domain.cache

import app.naviamp.domain.provider.MediaProvider

data class StoredObjectBytes(
    val key: String,
    val sizeBytes: Long,
)

interface ObjectByteStore {
    suspend fun objectBytes(key: String): ByteArray?

    suspend fun objectKeys(): List<String> = emptyList()

    suspend fun writeObjectBytes(
        key: String,
        bytes: ByteArray,
    ): StoredObjectBytes

    fun deleteObjectBytes(key: String)
}

class ObjectByteStoreService(
    private val store: ObjectByteStore,
) {
    suspend fun cachedBytes(key: String): ByteArray? =
        store.objectBytes(key)

    suspend fun bytes(
        key: String,
        fetch: suspend () -> ByteArray,
    ): ByteArray =
        store.objectBytes(key)
            ?: fetch().also { bytes -> store.writeObjectBytes(key, bytes) }

    suspend fun bytes(
        key: String,
        equivalentKey: (String) -> Boolean,
        fetch: suspend () -> ByteArray,
    ): ByteArray = bytes(key, equivalentKey, sameArtwork = { false }, fetch = fetch)

    /**
     * Like [bytes], but when [fetch] fails (for example offline) a stored copy for which [sameArtwork]
     * holds, such as the same cover at another size, is returned instead. That copy is not stored under
     * [key], so the requested size is still fetched once the server can be reached.
     */
    suspend fun bytes(
        key: String,
        equivalentKey: (String) -> Boolean,
        sameArtwork: (String) -> Boolean,
        fetch: suspend () -> ByteArray,
    ): ByteArray = store.objectBytes(key)
        ?: store.objectKeys()
            .firstOrNull { candidate -> candidate != key && equivalentKey(candidate) }
            ?.let { legacyKey -> store.objectBytes(legacyKey) }
            ?.also { bytes -> store.writeObjectBytes(key, bytes) }
        ?: try {
            fetch().also { bytes -> store.writeObjectBytes(key, bytes) }
        } catch (failure: Exception) {
            if (failure is kotlin.coroutines.cancellation.CancellationException) throw failure
            store.objectKeys()
                .filter { candidate -> candidate != key && sameArtwork(candidate) }
                .firstNotNullOfOrNull { candidate -> store.objectBytes(candidate) }
                ?: throw failure
        }

    suspend fun bytesForProvider(
        provider: MediaProvider,
        url: String,
        fetch: suspend () -> ByteArray,
    ): ByteArray {
        val stableKey = provider.artworkCacheKey(url)
        val artwork = provider.artworkIdentityKey(url)
        return bytes(
            key = stableKey,
            equivalentKey = { candidate -> provider.artworkCacheKey(candidate) == stableKey },
            sameArtwork = { candidate -> provider.artworkIdentityKey(candidate) == artwork },
            fetch = fetch,
        )
    }

}
