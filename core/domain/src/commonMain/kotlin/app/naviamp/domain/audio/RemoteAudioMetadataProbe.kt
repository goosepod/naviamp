package app.naviamp.domain.audio

import app.naviamp.domain.StreamQuality
import app.naviamp.domain.StreamRequest
import app.naviamp.domain.Track
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.ProviderMediaByteResponse
import kotlinx.coroutines.CancellationException

/** The most original-file bytes one metadata probe may transfer, across all of its range requests. */
const val AudioMetadataProbeBudgetBytes = 2 * 1024 * 1024

/** The size of one range request; tags rarely need more than one block at the head and one at the tail. */
const val AudioMetadataProbeBlockBytes = 64 * 1024

private const val MaxProbeRequests = 6

/**
 * Reads tags and file properties from the original file by requesting only the ranges the shared
 * reader asks for: a block at the head, then (for tail tags or a trailing MP4 movie box) a block
 * at the needed offset. Each response is parsed while it arrives and closed as soon as the reader
 * has what it needs, so a partial prefix is enough when the tags are at the head of the file.
 */
internal suspend fun probeAudioFileMetadata(provider: MediaProvider, track: Track): AudioFileMetadata? {
    val file = SparseAudioBytes()
    var request: LongRange = 0L until AudioMetadataProbeBlockBytes.toLong()
    var transferred = 0L
    var result: AudioFileTags? = null
    return try {
        for (attempt in 0 until MaxProbeRequests) {
            val fetch = fetchRange(provider, track, file, request, AudioMetadataProbeBudgetBytes - transferred)
                ?: break
            transferred += fetch.receivedBytes
            result = fetch.result
            if (result.complete) break
            request = nextProbeRange(result.missing ?: break, file.lengthBytes, AudioMetadataProbeBudgetBytes - transferred)
                ?: break
        }
        // A response that is not audio is still a finished probe, so it is cached like any other.
        result?.let { AudioFileMetadata(it.tags, it.audioInfo) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null // Missing metadata must not interrupt playback; failures remain retryable.
    }
}

/** The next range to request for [missing], aligned to the file end for tail tags. */
internal fun nextProbeRange(missing: LongRange, length: Long?, budget: Long): LongRange? {
    if (missing.first == Long.MAX_VALUE || budget <= 0) return null
    val wanted = (missing.last - missing.first + 1).coerceAtLeast(1)
    val size = maxOf(AudioMetadataProbeBlockBytes.toLong(), wanted).coerceAtMost(budget)
    val start = if (length != null) minOf(missing.first, (length - size).coerceAtLeast(0)) else missing.first
    val end = if (length != null) minOf(length, start + size) else start + size
    return if (end > start) start until end else null
}

private class ProbeFetch(val receivedBytes: Long, val result: AudioFileTags)

private class ProbeStop : CancellationException("Metadata probe has the bytes it needs")

private suspend fun fetchRange(
    provider: MediaProvider,
    track: Track,
    file: SparseAudioBytes,
    range: LongRange,
    budget: Long,
): ProbeFetch? {
    val size = minOf(range.last - range.first + 1, budget).toInt()
    if (size <= 0) return null
    val buffer = ByteArray(size)
    var received = 0
    var accepted = false
    var checkAt = 0
    try {
        val success = provider.streamTrackBytes(
            StreamRequest(track.id, StreamQuality.Original),
            rangeHeader = "bytes=${range.first}-${range.first + size - 1}",
            headOnly = false,
            onResponse = { response ->
                accepted = response.acceptsRangeFrom(range.first)
                if (!accepted) throw ProbeStop()
                response.totalLength()?.let { file.lengthBytes = it }
            },
            writeChunk = { chunk, count ->
                if (!accepted) throw ProbeStop()
                // A server may ignore Range. Stop consuming at the memory and network budget.
                val copied = minOf(count, size - received)
                chunk.copyInto(buffer, received, 0, copied)
                received += copied
                if (received >= size) throw ProbeStop()
                if (received >= checkAt) {
                    file.put(range.first, buffer.copyOf(received))
                    val partial = readAudioFileTags(file)
                    val missing = partial.missing
                    if (partial.complete || missing == null || missing.first !in range.first until range.first + size) {
                        throw ProbeStop()
                    }
                    checkAt = (missing.last + 1 - range.first).toInt().coerceIn(received + 1, size)
                }
            },
        )
        if (!success && received == 0) return null
    } catch (_: ProbeStop) {
        // The scoped streaming response is closed as this exception unwinds the provider.
    }
    if (!accepted || received == 0) return null
    file.put(range.first, buffer.copyOf(received))
    return ProbeFetch(received.toLong(), readAudioFileTags(file))
}

private fun ProviderMediaByteResponse.acceptsRangeFrom(start: Long): Boolean =
    (statusCode == 206 && contentRange?.startsWith("bytes $start-") == true) || (statusCode == 200 && start == 0L)

private fun ProviderMediaByteResponse.totalLength(): Long? =
    if (statusCode == 206) contentRange?.substringAfterLast('/', "")?.toLongOrNull() else contentLength
