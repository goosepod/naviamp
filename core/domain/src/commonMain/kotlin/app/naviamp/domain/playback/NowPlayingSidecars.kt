package app.naviamp.domain.playback

import app.naviamp.domain.StreamQuality
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.cache.SidecarStatusRepository
import app.naviamp.domain.isInternetRadioTrack
import app.naviamp.domain.queue.PlaybackQueue

const val SidecarTypeWaveform = "waveform"
const val SidecarTypeLyrics = "lyrics"

fun lyricsUnavailableStatus(error: Throwable): String =
    error.message ?: "Lyrics unavailable"

fun waveformUnavailableStatus(error: Throwable): String =
    error.message ?: "Waveform unavailable"

fun SidecarStatusRepository.recordSidecarSuccess(
    sourceId: String,
    trackId: TrackId,
    quality: StreamQuality,
    sidecarType: String,
) {
    recordSidecarStatus(
        sourceId = sourceId,
        trackId = trackId,
        quality = quality,
        sidecarType = sidecarType,
        success = true,
    )
}

fun SidecarStatusRepository.recordSidecarFailure(
    sourceId: String,
    trackId: TrackId,
    quality: StreamQuality,
    sidecarType: String,
    errorMessage: String,
) {
    recordSidecarStatus(
        sourceId = sourceId,
        trackId = trackId,
        quality = quality,
        sidecarType = sidecarType,
        success = false,
        errorMessage = errorMessage,
    )
}

fun waveformStatus(
    cachedWaveformAvailable: Boolean,
    generatedWaveformAvailable: Boolean,
    audioAvailable: Boolean,
    audioCachingEnabled: Boolean,
): String =
    when {
        cachedWaveformAvailable -> "Cached"
        generatedWaveformAvailable -> "Generated"
        !audioAvailable && !audioCachingEnabled -> "Cache disabled"
        !audioAvailable -> "Preparing"
        else -> "Unavailable"
    }

fun audioPrefetchTracks(
    queue: PlaybackQueue,
    depth: Int,
    includeCurrentTrack: Boolean,
): List<Track> {
    val startIndex = if (includeCurrentTrack) {
        queue.currentIndex.coerceAtLeast(0)
    } else {
        (queue.currentIndex + 1).coerceAtLeast(0)
    }
    return queue.tracks
        .drop(startIndex)
        .take(depth.coerceAtLeast(0))
        .filterNot { it.isInternetRadioTrack() }
}
