package app.naviamp.domain.playback

import app.naviamp.domain.StreamQuality
import app.naviamp.domain.StreamRequest
import app.naviamp.domain.Track

data class PlaybackTargetPlan(
    val engineStartPositionSeconds: Double?,
    val providerStreamRequest: StreamRequest,
)

data class PlaylistTrackStartWork<SessionId>(
    val sessionId: SessionId,
    val track: Track,
    val playbackSource: PlaybackSource,
    val coverArtUrl: String?,
    val request: PlaybackRequest,
    val startAudioPrefetch: Boolean,
    val startSidecarPrep: Boolean,
)

fun <SessionId> planPlaylistTrackStartWork(
    sessionId: SessionId,
    track: Track,
    playbackSource: PlaybackSource,
    streamUrl: String,
    fallbackStreamUrl: String? = null,
    replayGainMode: ReplayGainMode,
    replayGainPreampDb: Float = 0f,
    replayGain: PlaybackReplayGain?,
    supportsReplayGain: Boolean,
    engineStartPositionSeconds: Double?,
    coverArtUrl: String?,
    startAudioPrefetch: Boolean = true,
    startSidecarPrep: Boolean = true,
): PlaylistTrackStartWork<SessionId> =
    PlaylistTrackStartWork(
        sessionId = sessionId,
        track = track,
        playbackSource = playbackSource,
        coverArtUrl = coverArtUrl,
        request = PlaybackRequest(
            url = streamUrl,
            fallbackUrl = fallbackStreamUrl,
            mediaId = track.id.value,
            samplingRateHz = track.audioInfo?.samplingRateHz,
            replayGainMode = if (supportsReplayGain) replayGainMode else ReplayGainMode.Off,
            replayGainPreampDb = if (supportsReplayGain) replayGainPreampDb else 0f,
            replayGain = replayGain,
            startPositionSeconds = engineStartPositionSeconds?.takeIf { it > 0.0 },
        ),
        startAudioPrefetch = startAudioPrefetch,
        startSidecarPrep = startSidecarPrep,
    )

fun playbackTargetPlan(
    track: Track,
    quality: StreamQuality,
    startPositionSeconds: Double?,
    hasLocalAudio: Boolean,
): PlaybackTargetPlan {
    val engineStartPositionSeconds = startPositionSeconds
        ?.takeIf { hasLocalAudio || quality !is StreamQuality.Transcoded }
    val providerStartPositionSeconds = startPositionSeconds
        ?.takeIf { !hasLocalAudio && quality is StreamQuality.Transcoded }
    return PlaybackTargetPlan(
        engineStartPositionSeconds = engineStartPositionSeconds,
        providerStreamRequest = StreamRequest(
            trackId = track.id,
            quality = quality,
            startPositionSeconds = providerStartPositionSeconds,
        ),
    )
}

/**
 * A provider-side transcoded seek starts a replacement stream at the requested timestamp. Audio
 * engines report that replacement stream's position from zero, so translate it back to the
 * track's timeline before publishing progress to the rest of the app.
 */
fun PlaybackProgress.withProviderStartOffset(
    providerStartPositionSeconds: Double?,
    trackDurationSeconds: Int?,
): PlaybackProgress {
    val offset = providerStartPositionSeconds?.takeIf { it > 0.0 } ?: return this
    val knownDuration = trackDurationSeconds?.toDouble()
        ?: durationSeconds?.plus(offset)
    return PlaybackProgress(
        positionSeconds = positionSeconds
            ?.plus(offset)
            ?.let { position -> knownDuration?.let(position::coerceAtMost) ?: position },
        durationSeconds = knownDuration,
    )
}
