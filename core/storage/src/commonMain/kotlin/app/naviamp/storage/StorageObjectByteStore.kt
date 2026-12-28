package app.naviamp.storage

import app.naviamp.domain.cache.ObjectByteStore
import app.naviamp.domain.cache.ImageCacheRepository
import app.naviamp.domain.cache.ObjectByteStoreService
import app.naviamp.domain.cache.StoredObjectBytes
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * [imagePartBytes] is the most image bytes to read per row. Set it only where the database driver
 * cannot return a whole image in one row, because SQLite loads the full image again for every part.
 */
class StorageObjectByteStore(
    private val queries: NaviampStorageQueries,
    private val nowMillis: () -> Long,
    private val maxImageCacheBytes: Long,
    private val workContext: CoroutineContext = EmptyCoroutineContext,
    private val imagePartBytes: Int? = null,
) : ObjectByteStore {
    override suspend fun objectBytes(key: String): ByteArray? =
        withContext(workContext + NonCancellable) {
            val now = nowMillis()
            val image = if (imagePartBytes == null) {
                queries.selectImage(key).executeAsOneOrNull()
            } else {
                readImageInParts(key, imagePartBytes)
            }
            image?.also {
                queries.touchImage(now, key)
            }
        }

    private fun readImageInParts(key: String, partBytes: Int): ByteArray? {
        val first = imagePart(key, offset = 0, partBytes) ?: return null
        if (first.part.size.toLong() == first.total_bytes) return first.part
        // One transaction, so that a cover replaced during the read cannot mix two images.
        return queries.transactionWithResult {
            val start = imagePart(key, offset = 0, partBytes) ?: return@transactionWithResult null
            val image = start.part.copyOf(start.total_bytes.toInt())
            var offset = start.part.size
            while (offset < image.size) {
                val part = imagePart(key, offset, partBytes)?.part?.takeIf { it.isNotEmpty() }
                    ?: return@transactionWithResult null
                part.copyInto(image, offset)
                offset += part.size
            }
            image
        }
    }

    /** SQLite counts bytes from 1. SQLDelight types substr parameters as text; the query casts them. */
    private fun imagePart(key: String, offset: Int, partBytes: Int): SelectImagePart? =
        queries.selectImagePart(first = (offset + 1).toString(), count = partBytes.toString(), url = key)
            .executeAsOneOrNull()

    override suspend fun objectKeys(): List<String> =
        withContext(workContext + NonCancellable) {
            queries.selectImageKeys().executeAsList()
        }

    override suspend fun writeObjectBytes(key: String, bytes: ByteArray): StoredObjectBytes =
        withContext(workContext + NonCancellable) {
            val now = nowMillis()
            queries.upsertImage(
                url = key,
                bytes = bytes,
                size_bytes = bytes.size.toLong(),
                created_at_epoch_millis = now,
                last_accessed_epoch_millis = now,
            )
            trim()
            StoredObjectBytes(key = key, sizeBytes = bytes.size.toLong())
        }

    override fun deleteObjectBytes(key: String) {
        queries.deleteImage(key)
    }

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
