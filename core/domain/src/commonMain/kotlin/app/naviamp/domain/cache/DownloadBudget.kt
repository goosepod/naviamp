package app.naviamp.domain.cache

import app.naviamp.domain.StreamQuality
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId

/** CD-quality PCM, assumed for Original audio when no track in the request reports a bit rate. */
const val UnknownOriginalBitrateKbps = 1_411

/** Assumed length of a track whose duration is unknown when no track in the request reports one. */
const val UnknownTrackDurationSeconds = 240

/**
 * How a requested download compares with the space left in the download budget.
 *
 * Sizes come from bit rate times duration at the requested quality. A track missing either value is
 * [assumedTrackCount]: it borrows the average of the request's known values, or the CD-quality and
 * four-minute defaults when none are known, so a request is never treated as free.
 * [fittingTrackCount] counts new tracks, in request order, whose running estimate stays within
 * [remainingBudgetBytes]. [firstNewTrackSizeAssumed] is true when the first new track's size is a guess.
 */
data class DownloadBudgetEstimate(
    val newTrackCount: Int,
    val knownBytes: Long,
    val assumedTrackCount: Int,
    val estimatedBytes: Long,
    val remainingBudgetBytes: Long,
    val fittingTrackCount: Int,
    val firstNewTrackSizeAssumed: Boolean = false,
) {
    val fits: Boolean get() = estimatedBytes <= remainingBudgetBytes

    /**
     * Whether saving in order is worth trying: some tracks are expected to fit, or space remains and
     * the first track's size is only a guess, so the storage limit can decide with the real file.
     */
    val worthSavingWhatFits: Boolean
        get() = fittingTrackCount > 0 || (remainingBudgetBytes > 0 && firstNewTrackSizeAssumed)
}

/**
 * Estimates the new storage [tracks] need at [quality]. Tracks in [downloadedTrackIds] and repeated
 * tracks cost nothing. [currentDownloadBytes] is what saved downloads already use.
 */
fun estimateDownloadBudget(
    tracks: List<Track>,
    quality: StreamQuality,
    downloadedTrackIds: Set<TrackId>,
    currentDownloadBytes: Long,
    maxDownloadBytes: Long,
): DownloadBudgetEstimate {
    val newTracks = tracks.distinctBy(Track::id).filterNot { it.id in downloadedTrackIds }
    val remaining = (maxDownloadBytes - currentDownloadBytes).coerceAtLeast(0L)
    val knownBitrates = newTracks.mapNotNull { it.requestedBitrateKbps(quality) }
    val knownDurations = newTracks.mapNotNull { it.knownDurationSeconds() }
    val fallbackBitrate = knownBitrates.averageOrNull() ?: UnknownOriginalBitrateKbps.toLong()
    val fallbackSeconds = knownDurations.averageOrNull() ?: UnknownTrackDurationSeconds.toLong()
    var knownBytes = 0L
    var assumed = 0
    var running = 0L
    var fitting = 0
    var stillFitting = true
    newTracks.forEach { track ->
        val bitrate = track.requestedBitrateKbps(quality)?.toLong()
        val seconds = track.knownDurationSeconds()?.toLong()
        val bytes = (seconds ?: fallbackSeconds) * (bitrate ?: fallbackBitrate) * 125L
        if (bitrate != null && seconds != null) knownBytes += bytes else assumed += 1
        running += bytes
        if (stillFitting && running <= remaining) fitting += 1 else stillFitting = false
    }
    return DownloadBudgetEstimate(
        newTrackCount = newTracks.size,
        knownBytes = knownBytes,
        assumedTrackCount = assumed,
        estimatedBytes = running,
        remainingBudgetBytes = remaining,
        fittingTrackCount = fitting,
        firstNewTrackSizeAssumed = newTracks.firstOrNull()?.let { track ->
            track.requestedBitrateKbps(quality) == null || track.knownDurationSeconds() == null
        } ?: false,
    )
}

private fun Track.requestedBitrateKbps(quality: StreamQuality): Int? = when (quality) {
    StreamQuality.Original -> audioInfo?.bitrateKbps
    is StreamQuality.Transcoded -> quality.bitrateKbps
}?.takeIf { it > 0 }

private fun Track.knownDurationSeconds(): Int? = durationSeconds?.takeIf { it > 0 }

private fun List<Int>.averageOrNull(): Long? = if (isEmpty()) null else sumOf(Int::toLong) / size
