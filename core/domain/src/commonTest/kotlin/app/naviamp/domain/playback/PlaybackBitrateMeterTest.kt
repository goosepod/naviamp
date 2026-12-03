package app.naviamp.domain.playback

import app.naviamp.domain.AudioCodec
import app.naviamp.domain.StreamQuality
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import app.naviamp.domain.AudioInfo
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId

class PlaybackBitrateMeterTest {
    private fun sample(bytes: Long, seconds: Double) = PlaybackStreamByteSample(bytes, seconds)

    @Test
    fun measuresAConstantRateOnceSeveralWindowsAgree() {
        val meter = PlaybackBitrateMeter(windowSeconds = 8.0, steadyWindows = 3)
        // Tag bytes before the audio and a non-zero starting position cancel out.
        assertNull(meter.accept(sample(10_000, 3.0)))
        assertNull(meter.accept(sample(10_000 + 16_000L * 4, 7.0)))
        assertNull(meter.accept(sample(10_000 + 16_000L * 8, 11.0)), "One window is not yet steady")
        assertNull(meter.accept(sample(10_000 + 16_000L * 16, 19.0)))
        assertEquals(128, meter.accept(sample(10_000 + 16_000L * 24, 27.0)))
    }

    @Test
    fun aVariableRateNeverSettlesAndASettledRateIsKept() {
        val meter = PlaybackBitrateMeter(windowSeconds = 8.0, steadyWindows = 3)
        var bytes = 0L
        var seconds = 0.0
        fun window(kbps: Int): Int? {
            bytes += kbps * 1000L
            seconds += 8.0
            return meter.accept(sample(bytes, seconds))
        }
        meter.accept(sample(0, 0.0))
        // Quiet and busy passages of a VBR file: never three agreeing windows.
        for (kbps in listOf(150, 230, 160, 245, 170, 220)) assertNull(window(kbps))
        // A constant rate settles, and a later unsteady window does not replace it.
        window(128); window(128)
        assertEquals(128, window(128))
        assertEquals(128, window(190))
    }

    @Test
    fun aSeekStartsANewWindowInsteadOfMeasuringTheJump() {
        val meter = PlaybackBitrateMeter(windowSeconds = 8.0, steadyWindows = 1)
        meter.accept(sample(100_000, 10.0))
        // Backwards: a new window starts.
        assertNull(meter.accept(sample(500, 0.25)))
        // Far ahead, beyond three windows: also a new window.
        assertNull(meter.accept(sample(5_000_000, 120.0)))
        assertEquals(128, meter.accept(sample(5_000_000 + 16_000L * 8, 128.0)))
    }

    @Test
    fun theBadgeShowsAMeasuredRateOnlyWhenItIsClearlyBelowTheRequest() {
        val mp3At320 = StreamQuality.Transcoded(AudioCodec.Mp3, 320)
        assertEquals(mp3At320, mp3At320.withMeasuredBitrate(null))
        assertEquals(mp3At320, mp3At320.withMeasuredBitrate(311))
        assertEquals(mp3At320, mp3At320.withMeasuredBitrate(334))
        assertEquals(mp3At320.copy(bitrateKbps = 128), mp3At320.withMeasuredBitrate(126))
        assertEquals(mp3At320.copy(bitrateKbps = 256), mp3At320.withMeasuredBitrate(259))
        // Away from a standard rate, for example a variable bit rate, the measured value is shown.
        assertEquals(mp3At320.copy(bitrateKbps = 141), mp3At320.withMeasuredBitrate(141))
    }

    @Test
    fun variableRateCodecsKeepTheRequestedBitRate() {
        // Opus and AAC average below their target on quiet material, so a low measurement is not a cap.
        val opusAt192 = StreamQuality.Transcoded(AudioCodec.Opus, 192)
        val aacAt256 = StreamQuality.Transcoded(AudioCodec.Aac, 256)
        assertEquals(opusAt192, opusAt192.withMeasuredBitrate(160))
        assertEquals(opusAt192, opusAt192.withMeasuredBitrate(128))
        assertEquals(aacAt256, aacAt256.withMeasuredBitrate(190))
    }

    @Test
    fun onlyBytesKnownToBeAServerTranscodeAreMeasured() {
        val mp3At320 = StreamQuality.Transcoded(AudioCodec.Mp3, 320)
        fun source(codec: String?, kbps: Int?) = Track(id = TrackId("t"), title = "T", artistName = "A", albumTitle = "B",
            durationSeconds = 60, coverArtId = null, audioInfo = AudioInfo(codec = codec, bitrateKbps = kbps, contentType = null),
            replayGain = null)
        // A VBR MP3 within the request may arrive as the original: its passages read steady but different.
        assertFalse(source("MP3", 192).measuredBitrateApplies(mp3At320, provenTranscode = false))
        assertFalse(source("MP3", null).measuredBitrateApplies(mp3At320, provenTranscode = false))
        assertFalse(source(null, 900).measuredBitrateApplies(mp3At320, provenTranscode = false))
        assertFalse(source("MP3", 192).copy(audioInfo = null).measuredBitrateApplies(mp3At320, provenTranscode = false))
        // A probe or a length mismatch proved a transcode, or the server cannot send the source as is.
        assertTrue(source("MP3", 192).measuredBitrateApplies(mp3At320, provenTranscode = true))
        assertTrue(source("FLAC", 900).measuredBitrateApplies(mp3At320, provenTranscode = false))
        assertTrue(source("MP3", 320).copy(audioInfo = AudioInfo("MP3", 400, null)).measuredBitrateApplies(mp3At320, false))
        // Opus and AAC transcodes are variable rate whatever the source.
        assertFalse(source("FLAC", 900).measuredBitrateApplies(StreamQuality.Transcoded(AudioCodec.Opus, 192), true))
    }
}
