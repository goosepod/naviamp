package app.naviamp.domain.playback

import app.naviamp.domain.Lyrics
import app.naviamp.domain.StreamQuality
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.cache.SidecarStatusRepository
import app.naviamp.domain.internetRadioTrackId
import app.naviamp.domain.queue.PlaybackQueue
import kotlin.test.Test
import kotlin.test.assertEquals

class NowPlayingSidecarsTest {
    @Test
    fun waveformStatusReflectsCacheAudioAndGenerationState() {
        assertEquals("Cached", waveformStatus(true, false, true, true))
        assertEquals("Generated", waveformStatus(false, true, true, true))
        assertEquals("Cache disabled", waveformStatus(false, false, false, false))
        assertEquals("Preparing", waveformStatus(false, false, false, true))
        assertEquals("Unavailable", waveformStatus(false, false, true, true))
    }

    @Test
    fun sidecarStatusHelpersRecordSuccessAndFailureRows() {
        val repository = RecordingSidecarStatusRepository()
        val trackId = TrackId("track")

        repository.recordSidecarSuccess(
            sourceId = "source",
            trackId = trackId,
            quality = StreamQuality.Original,
            sidecarType = SidecarTypeWaveform,
        )
        repository.recordSidecarFailure(
            sourceId = "source",
            trackId = trackId,
            quality = StreamQuality.Original,
            sidecarType = SidecarTypeLyrics,
            errorMessage = "Lyrics unavailable",
        )

        assertEquals(
            listOf(
                RecordedSidecarStatus("source", trackId, SidecarTypeWaveform, success = true, errorMessage = null),
                RecordedSidecarStatus("source", trackId, SidecarTypeLyrics, success = false, errorMessage = "Lyrics unavailable"),
            ),
            repository.records,
        )
    }

    @Test
    fun audioPrefetchTracksCanIncludeOrSkipCurrentTrackAndSkipRadioTracks() {
        val one = track("one")
        val radio = track(internetRadioTrackId("station").value)
        val two = track("two")
        val three = track("three")
        val queue = PlaybackQueue(
            tracks = listOf(one, radio, two, three),
            currentIndex = 0,
        )

        assertEquals(
            listOf(one, two),
            audioPrefetchTracks(queue, depth = 3, includeCurrentTrack = true),
        )
        assertEquals(
            listOf(two, three),
            audioPrefetchTracks(queue, depth = 3, includeCurrentTrack = false),
        )
        assertEquals(
            emptyList(),
            audioPrefetchTracks(queue, depth = 0, includeCurrentTrack = true),
        )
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
        )
}

private data class RecordedSidecarStatus(
    val sourceId: String,
    val trackId: TrackId,
    val sidecarType: String,
    val success: Boolean,
    val errorMessage: String?,
)

private class RecordingSidecarStatusRepository : SidecarStatusRepository {
    val records = mutableListOf<RecordedSidecarStatus>()

    override fun recordSidecarStatus(
        sourceId: String,
        trackId: TrackId,
        quality: StreamQuality,
        sidecarType: String,
        success: Boolean,
        errorMessage: String?,
    ) {
        records += RecordedSidecarStatus(sourceId, trackId, sidecarType, success, errorMessage)
    }
}
