package app.naviamp.domain.playback

import app.naviamp.domain.AudioCodec
import app.naviamp.domain.StreamQuality
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlaybackBitrateMeterTest {
    private fun sample(bytes: Long, seconds: Double) = PlaybackStreamByteSample(bytes, seconds)

    @Test
    fun measuresTheDeliveredRateFromDifferencesOverAWindow() {
        val meter = PlaybackBitrateMeter(windowSeconds = 8.0)
        // Tag bytes before the audio and a non-zero starting position cancel out.
        assertNull(meter.accept(sample(10_000, 3.0)))
        assertNull(meter.accept(sample(10_000 + 16_000L * 4, 7.0)))
        assertEquals(128, meter.accept(sample(10_000 + 16_000L * 8, 11.0)))
        // Within the next window the last measurement holds, then a variable bit rate updates it.
        assertEquals(128, meter.accept(sample(10_000 + 16_000L * 12, 15.0)))
        assertEquals(160, meter.accept(sample(10_000 + 16_000L * 8 + 20_000L * 8, 19.0)))
    }

    @Test
    fun aSeekStartsANewWindowInsteadOfMeasuringTheJump() {
        val meter = PlaybackBitrateMeter(windowSeconds = 8.0)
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
}
