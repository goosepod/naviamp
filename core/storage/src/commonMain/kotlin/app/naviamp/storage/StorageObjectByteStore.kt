package app.naviamp.storage

import app.naviamp.domain.cache.ObjectByteStore
import app.naviamp.domain.cache.ImageCacheRepository
import app.naviamp.domain.cache.ObjectByteStoreService
import app.naviamp.domain.cache.StoredObjectBytes
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Set [readsWholeImages] only where the database driver has no row size limit. It avoids loading a
 * large image again for every part, but Android's driver cannot read such a row.
 */
class StorageObjectByteStore(
    private val queries: NaviampStorageQueries,
    private val nowMillis: () -> Long,
    private val maxImageCacheBytes: Long,
    private val executor: NaviampStorageExecutor,
    readsWholeImages: Boolean = false,
) : ObjectByteStore {
    private val imagePartLength = if (readsWholeImages) Int.MAX_VALUE.toLong() else StoredPartLength

    override suspend fun objectBytes(key: String): ByteArray? =
        finishing {
            executor.read {
                queries.readStoredParts(ByteArray::size, imagePartLength) { start, length ->
                    queries.selectImagePart(start, length, key).executeAsOneOrNull()
                }?.let { parts -> parts.singleOrNull() ?: parts.join() }
            }?.also { executor.write { queries.touchImage(nowMillis(), key) } }
        }

    override suspend fun objectKeys(): List<String> =
        finishing {
            executor.read { queries.selectImageKeys().executeAsList() }
        }

    override suspend fun writeObjectBytes(key: String, bytes: ByteArray): StoredObjectBytes =
        finishing {
            executor.write {
                val now = nowMillis()
                queries.upsertImage(
                    url = key,
                    bytes = bytes,
                    size_bytes = bytes.size.toLong(),
                    created_at_epoch_millis = now,
                    last_accessed_epoch_millis = now,
                )
                trim()
            }
            StoredObjectBytes(key = key, sizeBytes = bytes.size.toLong())
        }

    /** Completes [work] even when the caller has been cancelled, and only then passes the cancellation on. */
    private suspend fun <T> finishing(work: suspend () -> T): T =
        withContext(NonCancellable) { work() }.also { currentCoroutineContext().ensureActive() }

    private fun trim() {
        var cacheSize = queries.imageCacheSize().executeAsOne()
        while (cacheSize > maxImageCacheBytes) {
            val oldest = queries.oldestImages(100).executeAsList()
            if (oldest.isEmpty()) return
            oldest.forEach { image ->
                if (cacheSize <= maxImageCacheBytes) return
                queries.deleteImage(image.url)
                cacheSize -= image.size_bytes
            }
        }
    }
}

/** Shared persistent artwork repository; hosts only supply the network byte effect. */
class StorageImageCacheRepository(
    store: ObjectByteStore,
    private val fetch: suspend (String) -> ByteArray,
) : ImageCacheRepository {
    private val service = ObjectByteStoreService(store)

    override suspend fun cachedImageBytes(url: String): ByteArray? = service.cachedBytes(url)

    override suspend fun imageBytes(url: String): ByteArray = service.bytes(url) { fetch(url) }

    override suspend fun imageBytes(url: String, fetch: suspend () -> ByteArray): ByteArray =
        service.bytes(url, fetch)

    override suspend fun imageBytesForProvider(
        provider: app.naviamp.domain.provider.MediaProvider,
        url: String,
        fetch: suspend () -> ByteArray,
    ): ByteArray = service.bytesForProvider(provider, url, fetch)
}

private fun List<ByteArray>.join(): ByteArray {
    val joined = ByteArray(sumOf { it.size })
    fold(0) { offset, part ->
        part.copyInto(joined, offset)
        offset + part.size
    }
    return joined
}
