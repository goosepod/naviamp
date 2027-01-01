package app.naviamp.domain.cache

import app.naviamp.domain.StreamRequest
import app.naviamp.domain.TrackId
import app.naviamp.domain.provider.ProviderMediaByteResponse
import app.naviamp.domain.network.SharedHttpClient
import app.naviamp.domain.provider.MediaProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.random.Random

class AudioByteStoreService(
    private val store: AudioByteStore,
    private val httpClient: SharedHttpClient,
    private val uniqueSuffix: () -> String = ::randomAudioFileSuffix,
) {
    private val inFlightMutex = Mutex()
    private val inFlightWrites = mutableMapOf<String, CompletableDeferred<Result<StoredAudioBytes>>>()

    /**
     * Saves validated provider audio under a new file name, so an existing copy is never overwritten.
     * [recordPendingFile] is called with each path before the filesystem can create it; the caller
     * owns deleting those paths when they do not become referenced.
     *
     * Pass [streamRequest] when the provider predicts the original file for a transcode request:
     * the bytes then come through the provider's byte transport, so the response can confirm it.
     * Only a complete response of exactly [originalSizeBytes] confirms the original file.
     */
    suspend fun writeProviderAudio(
        sourceId: String,
        trackId: TrackId,
        qualityKey: String,
        contentType: String?,
        provider: MediaProvider,
        streamUrl: String,
        errorMessage: String,
        maxBytes: Long = Long.MAX_VALUE,
        sizeLimitErrorMessage: String = errorMessage,
        recordPendingFile: suspend (String) -> Unit = {},
        streamRequest: StreamRequest? = null,
        originalSizeBytes: Long? = null,
    ): StoredAudioBytes {
        val inFlightKey = "$sourceId:${trackId.value}:$qualityKey"
        var ownsWrite = false
        val writeResult = inFlightMutex.withLock {
            inFlightWrites[inFlightKey] ?: CompletableDeferred<Result<StoredAudioBytes>>()
                .also { deferred ->
                    inFlightWrites[inFlightKey] = deferred
                    ownsWrite = true
                }
        }
        if (!ownsWrite) {
            return writeResult.await().getOrThrow()
        }

        val result = runCatching {
            writeProviderAudioUncoordinated(
                sourceId = sourceId,
                trackId = trackId,
                qualityKey = qualityKey,
                contentType = contentType,
                provider = provider,
                streamUrl = streamUrl,
                errorMessage = errorMessage,
                maxBytes = maxBytes,
                sizeLimitErrorMessage = sizeLimitErrorMessage,
                recordPendingFile = recordPendingFile,
                streamRequest = streamRequest,
                originalSizeBytes = originalSizeBytes,
            )
        }
        writeResult.complete(result)
        inFlightMutex.withLock {
            if (inFlightWrites[inFlightKey] === writeResult) {
                inFlightWrites.remove(inFlightKey)
            }
        }
        return result.getOrThrow()
    }

    private suspend fun writeProviderAudioUncoordinated(
        sourceId: String,
        trackId: TrackId,
        qualityKey: String,
        contentType: String?,
        provider: MediaProvider,
        streamUrl: String,
        errorMessage: String,
        maxBytes: Long,
        sizeLimitErrorMessage: String,
        recordPendingFile: suspend (String) -> Unit,
        streamRequest: StreamRequest?,
        originalSizeBytes: Long?,
    ): StoredAudioBytes {
        val confirmable = streamRequest?.takeIf { it.expectsOriginalFile && provider.supportsPlaybackByteTransport }
        var response: ProviderMediaByteResponse? = null
        val destination = store.snapshotForWrite()
        val stem = stableAudioFileName(sourceId, trackId.value, qualityKey) + uniqueSuffix()
        val temporaryFileName = stem + TemporaryAudioExtension
        recordPendingFile(destination.audioFilePath(temporaryFileName))
        var observed: ObservedAudioMedia? = null
        val stored = destination.writeAudioBytes(
            temporaryFileName = temporaryFileName,
            errorMessage = errorMessage,
            writeBytes = { writer ->
                var written = 0L
                val inspector = AudioMediaInspector()
                val writeChunk: suspend (ByteArray, Int) -> Unit = { bytes, count ->
                    if (count.toLong() > maxBytes.coerceAtLeast(0L) - written) {
                        throw IllegalStateException(sizeLimitErrorMessage)
                    }
                    inspector.accept(bytes, count)
                    writer.write(bytes, count)
                    written += count
                }
                val success = if (confirmable != null) {
                    provider.streamTrackBytes(confirmable, rangeHeader = null, headOnly = false,
                        onResponse = { response = it }, writeChunk = writeChunk)
                } else {
                    provider.downloadStream(streamUrl, httpClient, writeChunk)
                }
                // Validate before the store renames the temporary file into place.
                val media = inspector.finish()
                if (!success || !media.isAcceptable) throw IllegalStateException(errorMessage)
                observed = media
                (stem + media.fileExtension).also { fileName -> recordPendingFile(destination.audioFilePath(fileName)) }
            },
        )
        val media = checkNotNull(observed)
        if (stored.sizeBytes != media.receivedBytes) {
            destination.deleteAudioBytes(stored.filePath)
            throw IllegalStateException(errorMessage)
        }
        val served = response
        return stored.copy(
            contentType = media.savedContentType(contentType),
            servedOriginalFile = served != null && served.isCompleteStoredFile &&
                served.contentLength == media.receivedBytes &&
                originalSizeBytes != null && served.contentLength == originalSizeBytes,
        )
    }

    /**
     * Saves audio that another reader is already streaming. [feed] places the bytes and returns
     * the stream's length when all of them are present; the file is then read back in order and
     * validated exactly as a download is, before the store renames it into place. A stored file
     * read by ranges has an [expectedLengthBytes] the result must match.
     */
    suspend fun writeStreamedAudio(
        sourceId: String,
        trackId: TrackId,
        qualityKey: String,
        contentType: String?,
        errorMessage: String,
        expectedLengthBytes: Long?,
        originalSizeBytes: Long?,
        recordPendingFile: suspend (String) -> Unit = {},
        feed: suspend (AudioRangeFile) -> Long,
    ): StoredAudioBytes {
        val destination = store.snapshotForWrite()
        val stem = stableAudioFileName(sourceId, trackId.value, qualityKey) + uniqueSuffix()
        val temporaryFileName = stem + TemporaryAudioExtension
        recordPendingFile(destination.audioFilePath(temporaryFileName))
        var observed: ObservedAudioMedia? = null
        var lengthBytes = 0L
        val stored = destination.writeAudioRanges(temporaryFileName, errorMessage) { file ->
            lengthBytes = feed(file)
            if (lengthBytes <= 0L || (expectedLengthBytes != null && lengthBytes != expectedLengthBytes)) {
                throw IllegalStateException(errorMessage)
            }
            val inspector = AudioMediaInspector()
            var offset = 0L
            while (offset < lengthBytes) {
                val bytes = file.read(offset, minOf(StreamedAudioReadBytes.toLong(), lengthBytes - offset).toInt())
                if (bytes.isEmpty()) throw IllegalStateException(errorMessage)
                inspector.accept(bytes, bytes.size)
                offset += bytes.size
            }
            val media = inspector.finish()
            if (!media.isAcceptable) throw IllegalStateException(errorMessage)
            observed = media
            (stem + media.fileExtension).also { fileName -> recordPendingFile(destination.audioFilePath(fileName)) }
        }
        val media = checkNotNull(observed)
        if (stored.sizeBytes != lengthBytes || media.receivedBytes != lengthBytes) {
            destination.deleteAudioBytes(stored.filePath)
            throw IllegalStateException(errorMessage)
        }
        return stored.copy(
            contentType = media.savedContentType(contentType),
            // Byte ranges of a file exactly as long as the original are the original file.
            servedOriginalFile = expectedLengthBytes != null && lengthBytes == originalSizeBytes,
        )
    }

    suspend fun readAudio(filePath: String, offset: Long, count: Int): ByteArray =
        store.readAudioBytes(filePath, offset, count)

    fun deleteAudio(filePath: String) {
        store.deleteAudioBytes(filePath)
    }
}

private const val StreamedAudioReadBytes = 262_144

fun stableAudioFileName(sourceId: String, trackId: String, qualityKey: String): String {
    val digest = sha256("$sourceId:$trackId:$qualityKey".encodeToByteArray())
    val hex = "0123456789abcdef"
    return buildString(digest.size * 2) {
        for (byte in digest) {
            val value = byte.toInt() and 0xff
            append(hex[value shr 4])
            append(hex[value and 0x0f])
        }
    }.take(32)
}

/**
 * Whether the file of a saved row can be used. One the host cannot even look up is missing, so that it neither stops
 * the others nor keeps its track from being saved again.
 */
inline fun isSavedAudioUsable(fileExists: () -> Boolean): Boolean = try {
    fileExists()
} catch (_: Exception) {
    false
}

/** Defense-in-depth check used before deleting an audio path recorded in Naviamp storage, including unfinished writes. */
fun isNaviampOwnedAudioFileName(fileName: String): Boolean {
    val extensionIndex = fileName.lastIndexOf('.')
    if (extensionIndex <= 0) return false
    val stem = fileName.substring(0, extensionIndex)
    val extension = fileName.substring(extensionIndex).lowercase()
    return stem.length in setOf(32, 40, 64) &&
        stem.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' } &&
        extension in setOf(".mp3", ".aac", ".flac", ".ogg", ".opus", ".m4a", ".wav", ".audio", TemporaryAudioExtension)
}

private const val TemporaryAudioExtension = ".part"

private fun randomAudioFileSuffix(): String {
    val hex = "0123456789abcdef"
    return buildString(32) { repeat(32) { append(hex[Random.nextInt(16)]) } }
}

fun String?.audioExtension(): String =
    when (this?.lowercase()?.substringBefore(";")?.trim()) {
        "audio/mpeg", "audio/mp3" -> ".mp3"
        "audio/aac", "audio/aacp" -> ".aac"
        "audio/flac", "audio/x-flac" -> ".flac"
        "audio/ogg", "application/ogg" -> ".ogg"
        "audio/opus" -> ".opus"
        "audio/mp4", "audio/m4a", "audio/x-m4a" -> ".m4a"
        "audio/wav", "audio/wave", "audio/x-wav" -> ".wav"
        else -> ".audio"
    }

fun sha256(bytes: ByteArray): ByteArray = NaviampSha256.digest(bytes)
