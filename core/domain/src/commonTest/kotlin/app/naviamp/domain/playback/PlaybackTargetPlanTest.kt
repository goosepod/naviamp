package app.naviamp.domain.playback

import app.naviamp.domain.AudioCodec
import app.naviamp.domain.AudioInfo
import app.naviamp.domain.StreamQuality
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlaybackTargetPlanTest {
    @Test
    fun localAudioUsesEngineStartPosition() {
        val plan = playbackTargetPlan(
            track = track("one"),
            quality = StreamQuality.Transcoded(AudioCodec.Opus, 128),
            startPositionSeconds = 42.0,
            hasLocalAudio = true,
        )

        assertEquals(42.0, plan.engineStartPositionSeconds)
        assertNull(plan.providerStreamRequest.startPositionSeconds)
    }

    @Test
    fun remoteTranscodedAudioUsesProviderStartPosition() {
        val plan = playbackTargetPlan(
            track = track("one"),
            quality = StreamQuality.Transcoded(AudioCodec.Opus, 128),
            startPositionSeconds = 42.0,
            hasLocalAudio = false,
        )

        assertNull(plan.engineStartPositionSeconds)
        assertEquals(42.0, plan.providerStreamRequest.startPositionSeconds)
    }

    @Test
    fun originalRemoteAudioUsesEngineSeekPosition() {
        val plan = playbackTargetPlan(
            track = track("one"),
            quality = StreamQuality.Original,
            startPositionSeconds = 42.0,
            hasLocalAudio = false,
        )

        assertEquals(42.0, plan.engineStartPositionSeconds)
        assertNull(plan.providerStreamRequest.startPositionSeconds)
    }

    @Test
    fun providerStartedStreamProgressUsesTheFullTrackTimeline() {
        assertEquals(
            PlaybackProgress(positionSeconds = 43.5, durationSeconds = 180.0),
            PlaybackProgress(positionSeconds = 1.5, durationSeconds = 138.0)
                .withProviderStartOffset(
                    providerStartPositionSeconds = 42.0,
                    trackDurationSeconds = 180,
                ),
        )
    }

    @Test
    fun ordinaryStreamProgressIsNotAdjusted() {
        val progress = PlaybackProgress(positionSeconds = 12.0, durationSeconds = 180.0)

        assertEquals(progress, progress.withProviderStartOffset(null, 180))
    }

    @Test
    fun playlistTrackStartWorkBuildsSharedPlaybackRequest() {
        val target = track("one").copy(
            audioInfo = AudioInfo(codec = "FLAC", bitrateKbps = 900, contentType = "audio/flac", samplingRateHz = 96_000),
        )
        val replayGain = PlaybackReplayGain(
            app.naviamp.domain.ReplayGain(
                trackGainDb = -4.0,
                albumGainDb = null,
                trackPeak = null,
                albumPeak = null,
            ),
            ReplayGainSource.Provider,
        )
        val work = planPlaylistTrackStartWork(
            sessionId = 7,
            track = target,
            playbackSource = PlaybackSource.ProviderStream,
            streamUrl = "https://server/stream",
            replayGainMode = ReplayGainMode.Track,
            replayGainPreampDb = 1.5f,
            replayGain = replayGain,
            supportsReplayGain = true,
            engineStartPositionSeconds = 12.0,
            coverArtUrl = "cover",
            startAudioPrefetch = false,
            startSidecarPrep = true,
        )

        assertEquals(7, work.sessionId)
        assertEquals(target, work.track)
        assertEquals(PlaybackSource.ProviderStream, work.playbackSource)
        assertEquals("cover", work.coverArtUrl)
        assertEquals("https://server/stream", work.request.url)
        assertEquals("one", work.request.mediaId)
        assertEquals(96_000, work.request.samplingRateHz)
        assertEquals(ReplayGainMode.Track, work.request.replayGainMode)
        assertEquals(1.5f, work.request.replayGainPreampDb)
        assertEquals(replayGain, work.request.replayGain)
        assertEquals(12.0, work.request.startPositionSeconds)
        assertEquals(false, work.startAudioPrefetch)
        assertEquals(true, work.startSidecarPrep)
    }

    @Test
    fun playlistTrackStartWorkDisablesReplayGainWhenEngineDoesNotSupportIt() {
        val work = planPlaylistTrackStartWork(
            sessionId = "session",
            track = track("one"),
            playbackSource = PlaybackSource.CachedFile,
            streamUrl = "file:///song.mp3",
            replayGainMode = ReplayGainMode.Album,
            replayGain = null,
            supportsReplayGain = false,
            engineStartPositionSeconds = 0.0,
            coverArtUrl = null,
        )

        assertEquals(ReplayGainMode.Off, work.request.replayGainMode)
        assertEquals(null, work.request.startPositionSeconds)
    }

    private fun track(id: String): Track =
        Track(
            id = TrackId(id),
            title = "Track $id",
            artistName = "Artist",
            albumTitle = "Album",
            durationSeconds = 180,
            coverArtId = null,
            audioInfo = null,
            replayGain = null,
            favoritedAtIso8601 = null,
        )

    private fun track(id: String, favorited: Boolean): Track =
        Track(
            id = TrackId(id),
            title = "Track $id",
            artistName = "Artist",
            albumTitle = "Album",
            durationSeconds = 180,
            coverArtId = null,
            audioInfo = null,
            replayGain = null,
            favoritedAtIso8601 = if (favorited) "2026-05-30T00:00:00Z" else null,
        )
}
