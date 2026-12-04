package app.naviamp.domain.audio

import app.naviamp.audiotags.readAudioFileTags
import app.naviamp.audiotags.SparseAudioBytes
import app.naviamp.audiotags.AudioFileTags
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

/** A probe's metadata, and whether it is final enough to reuse instead of probing again. */
internal class RemoteProbeResult(val metadata: AudioFileMetadata, val cacheable: Boolean)

/**
 * Reads tags and file properties from the original file by requesting only the ranges the shared
 * reader asks for: a block at the head, then (for tail tags or a trailing MP4 movie box) a block
 * at the needed offset. A structure that continues past the previous range (a long Ogg comment
 * packet or ID3 frame) gets doubling consecutive ranges, so it can use the whole budget. Each
 * response is parsed while it arrives and closed as soon as the reader has what it needs, so a
 * partial prefix is enough when the tags are at the head of the file. A server that ignores Range
 * is read from the start until the tags arrive or the budget is spent.
 *
 * Returns null when nothing could be read. A partial result after a failed follow-up request is
 * returned but not cacheable, so the probe is retried once the server recovers.
 */
internal suspend fun probeAudioFileMetadata(provider: MediaProvider, track: Track): RemoteProbeResult? {
    val file = SparseAudioBytes()
    var request: LongRange = 0L until AudioMetadataProbeBlockBytes.toLong()
    var blockBytes = AudioMetadataProbeBlockBytes.toLong()
    var transferred = 0L
    var result: AudioFileTags? = null
    for (attempt in 0 until MaxProbeRequests) {
        when (val fetch = fetchRange(provider, track, file, request, AudioMetadataProbeBudgetBytes - transferred)) {
            ProbeFetch.Failed -> return result?.let { RemoteProbeResult(it.toMetadata(), cacheable = false) }
            // The server cannot serve this range; what was read is all this server will give.
            ProbeFetch.RangeUnsupported -> break
            is ProbeFetch.Fetched -> {
                transferred += fetch.receivedBytes
                val read = fetch.result
                result = read
                if (read.complete) break
                val missing = read.missing ?: break
                val continues = missing.first == request.first + fetch.receivedBytes
                blockBytes = if (continues) blockBytes * 2 else AudioMetadataProbeBlockBytes.toLong()
                request = nextProbeRange(
                    missing,
                    file.lengthBytes,
                    AudioMetadataProbeBudgetBytes - transferred,
                    blockBytes,
                    alignToEnd = !continues,
                ) ?: break
            }
        }
    }
    // A response that is not audio is still a finished probe, so it is cached like any other.
    return result?.let { RemoteProbeResult(it.toMetadata(), cacheable = true) }
}

private fun AudioFileTags.toMetadata() = AudioFileMetadata(tags, audioInfo)

/**
 * The next range of at least [blockBytes] to request for [missing]. With [alignToEnd], a range near
 * the end of the file starts early enough to fill a whole block, for tags read back from a tail
 * footer; a forward continuation starts exactly at [missing] so no byte is fetched twice.
 */
internal fun nextProbeRange(
    missing: LongRange,
    length: Long?,
    budget: Long,
    blockBytes: Long = AudioMetadataProbeBlockBytes.toLong(),
    alignToEnd: Boolean = true,
): LongRange? {
    if (missing.first == Long.MAX_VALUE || budget <= 0) return null
    val wanted = (missing.last - missing.first + 1).coerceAtLeast(1)
    val size = maxOf(blockBytes, wanted).coerceAtMost(budget)
    val start = if (length != null && alignToEnd) minOf(missing.first, (length - size).coerceAtLeast(0)) else missing.first
    val end = if (length != null) minOf(length, start + size) else start + size
    return if (end > start) start until end else null
}

private sealed interface ProbeFetch {
    class Fetched(val receivedBytes: Long, val result: AudioFileTags) : ProbeFetch

    /** The server answered a nonzero range with the whole file (HTTP 200), or the budget is spent. */
    data object RangeUnsupported : ProbeFetch

    /** An error status, an empty response or a transport failure; worth retrying later. */
    data object Failed : ProbeFetch
}

private class ProbeStop : CancellationException("Metadata probe has the bytes it needs")

private suspend fun fetchRange(
    provider: MediaProvider,
    track: Track,
    file: SparseAudioBytes,
    range: LongRange,
    budget: Long,
): ProbeFetch {
    val requested = minOf(range.last - range.first + 1, budget).toInt()
    if (requested <= 0) return ProbeFetch.RangeUnsupported
    // A full-body response may be consumed up to the whole budget while the reader still needs bytes.
    var limit = requested
    var buffer = ByteArray(0)
    var received = 0
    var status: ProbeFetch? = null
    var checkAt = 0
    try {
        provider.streamTrackBytes(
            StreamRequest(track.id, StreamQuality.Original),
            rangeHeader = "bytes=${range.first}-${range.first + requested - 1}",
            headOnly = false,
            onResponse = { response ->
                when {
                    response.statusCode == 206 && response.contentRange?.startsWith("bytes ${range.first}-") == true -> Unit
                    response.statusCode == 200 && range.first == 0L -> limit = budget.toInt()
                    response.statusCode == 200 -> status = ProbeFetch.RangeUnsupported
                    else -> status = ProbeFetch.Failed
                }
                if (status != null) throw ProbeStop()
                response.totalLength()?.let { file.lengthBytes = it }
            },
            writeChunk = { chunk, count ->
                if (status != null) throw ProbeStop()
                val copied = minOf(count, limit - received)
                if (received + copied > buffer.size) {
                    buffer = buffer.copyOf(minOf(limit, maxOf(received + copied, buffer.size * 2, 16 * 1024)))
                }
                chunk.copyInto(buffer, received, 0, copied)
                received += copied
                if (received >= limit) throw ProbeStop()
                if (received >= checkAt) {
                    file.put(range.first, buffer.copyOf(received))
                    val partial = readAudioFileTags(file)
                    val missing = partial.missing
                    if (partial.complete || missing == null || missing.first !in range.first until range.first + limit) {
                        throw ProbeStop()
                    }
                    checkAt = (missing.last + 1 - range.first).coerceAtMost(limit.toLong()).toInt()
                        .coerceAtLeast(received + 1)
                }
            },
        )
    } catch (_: ProbeStop) {
        // The scoped streaming response is closed as this exception unwinds the provider.
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        return ProbeFetch.Failed
    }
    status?.let { return it }
    if (received == 0) return ProbeFetch.Failed
    file.put(range.first, buffer.copyOf(received))
    return ProbeFetch.Fetched(received.toLong(), readAudioFileTags(file))
}

private fun ProviderMediaByteResponse.totalLength(): Long? =
    if (statusCode == 206) contentRange?.substringAfterLast('/', "")?.toLongOrNull() else contentLength
