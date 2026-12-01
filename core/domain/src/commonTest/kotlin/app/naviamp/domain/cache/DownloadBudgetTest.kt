package app.naviamp.domain.cache

import app.naviamp.domain.AudioCodec
import app.naviamp.domain.AudioInfo
import app.naviamp.domain.StreamQuality
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DownloadBudgetTest {
    private val mp3At128 = StreamQuality.Transcoded(AudioCodec.Mp3, 128)

    @Test
    fun knownSizesThatFitNeedNoAssumptions() {
        val estimate = estimateDownloadBudget(
            tracks = listOf(track("a", seconds = 100), track("b", seconds = 200)),
            quality = mp3At128,
            downloadedTrackIds = emptySet(),
            currentDownloadBytes = 1_000_000,
            maxDownloadBytes = 10_000_000,
        )

        assertEquals(2, estimate.newTrackCount)
        assertEquals(300L * 128 * 125, estimate.knownBytes)
        assertEquals(estimate.knownBytes, estimate.estimatedBytes)
        assertEquals(0, estimate.assumedTrackCount)
        assertEquals(9_000_000L, estimate.remainingBudgetBytes)
        assertEquals(2, estimate.fittingTrackCount)
        assertTrue(estimate.fits)
    }

    @Test
    fun fittingTracksAreCountedInRequestOrderUntilTheBudgetRunsOut() {
        // Each track is 1,600,000 bytes at 128 kbps.
        val tracks = (1..5).map { track("t$it", seconds = 100) }
        val estimate = estimateDownloadBudget(tracks, mp3At128, emptySet(), 0, 5_000_000)

        assertFalse(estimate.fits)
        assertEquals(8_000_000L, estimate.estimatedBytes)
        assertEquals(3, estimate.fittingTrackCount)
    }

    @Test
    fun aLargeEarlyTrackStopsTheFittingCountEvenIfLaterTracksAreSmall() {
        val tracks = listOf(track("small", seconds = 10), track("huge", seconds = 1_000), track("tiny", seconds = 1))
        val estimate = estimateDownloadBudget(tracks, mp3At128, emptySet(), 0, 1_000_000)

        assertEquals(1, estimate.fittingTrackCount)
    }

    @Test
    fun savedAndRepeatedTracksCostNothing() {
        val estimate = estimateDownloadBudget(
            tracks = listOf(track("saved", seconds = 100), track("new", seconds = 100), track("new", seconds = 100)),
            quality = mp3At128,
            downloadedTrackIds = setOf(TrackId("saved")),
            currentDownloadBytes = 0,
            maxDownloadBytes = 2_000_000,
        )

        assertEquals(1, estimate.newTrackCount)
        assertEquals(1_600_000L, estimate.estimatedBytes)
        assertEquals(1, estimate.fittingTrackCount)
        assertTrue(estimate.fits)
    }

    @Test
    fun unknownOriginalBitrateBorrowsTheRequestAverage() {
        val tracks = listOf(
            track("flac", seconds = 100, bitrate = 1_000),
            track("hires", seconds = 100, bitrate = 3_000),
            track("unknown", seconds = 100, bitrate = null),
        )
        val estimate = estimateDownloadBudget(tracks, StreamQuality.Original, emptySet(), 0, Long.MAX_VALUE)

        assertEquals(1, estimate.assumedTrackCount)
        assertEquals(100L * 4_000 * 125, estimate.knownBytes)
        assertEquals(100L * 6_000 * 125, estimate.estimatedBytes)
    }

    @Test
    fun unknownDurationBorrowsTheRequestAverage() {
        val tracks = listOf(track("a", seconds = 100), track("b", seconds = 300), track("c", seconds = null))
        val estimate = estimateDownloadBudget(tracks, mp3At128, emptySet(), 0, Long.MAX_VALUE)

        assertEquals(1, estimate.assumedTrackCount)
        assertEquals(600L * 128 * 125, estimate.estimatedBytes)
    }

    @Test
    fun aRequestWithNoKnownSizesUsesConservativeDefaults() {
        val estimate = estimateDownloadBudget(
            listOf(track("a", seconds = null, bitrate = null)), StreamQuality.Original, emptySet(), 0, Long.MAX_VALUE,
        )

        assertEquals(1, estimate.assumedTrackCount)
        assertEquals(0L, estimate.knownBytes)
        assertEquals(UnknownTrackDurationSeconds.toLong() * UnknownOriginalBitrateKbps * 125, estimate.estimatedBytes)
    }

    @Test
    fun aBudgetAlreadyOverItsLimitHasNoSpaceLeft() {
        val estimate = estimateDownloadBudget(listOf(track("a", seconds = 1)), mp3At128, emptySet(), 600, 500)

        assertEquals(0L, estimate.remainingBudgetBytes)
        assertEquals(0, estimate.fittingTrackCount)
        assertFalse(estimate.fits)
    }

    @Test
    fun anEmptyRequestFits() {
        val estimate = estimateDownloadBudget(emptyList(), mp3At128, emptySet(), 500, 500)

        assertEquals(0, estimate.newTrackCount)
        assertTrue(estimate.fits)
    }

    @Test
    fun anAssumedFirstTrackIsWorthTryingWhileSpaceRemains() {
        val unknown = estimateDownloadBudget(listOf(track("a", seconds = null)), StreamQuality.Original, emptySet(), 0, 1_000)

        assertTrue(unknown.firstNewTrackSizeAssumed)
        assertEquals(0, unknown.fittingTrackCount)
        assertTrue(unknown.worthSavingWhatFits)
        val full = estimateDownloadBudget(listOf(track("a", seconds = null)), StreamQuality.Original, emptySet(), 1_000, 1_000)
        assertFalse(full.worthSavingWhatFits)
    }

    @Test
    fun aKnownFirstTrackThatDoesNotFitIsNotWorthTrying() {
        val estimate = estimateDownloadBudget(listOf(track("a", seconds = 600, bitrate = 1_000)), StreamQuality.Original,
            emptySet(), 0, 1_000)

        assertFalse(estimate.firstNewTrackSizeAssumed)
        assertFalse(estimate.worthSavingWhatFits)
    }

    private fun track(id: String, seconds: Int?, bitrate: Int? = null) = Track(
        id = TrackId(id), title = id, artistName = "Artist", albumTitle = "Album",
        durationSeconds = seconds, coverArtId = null,
        audioInfo = bitrate?.let { AudioInfo(codec = "flac", bitrateKbps = it, contentType = null) },
        replayGain = null,
    )
}
