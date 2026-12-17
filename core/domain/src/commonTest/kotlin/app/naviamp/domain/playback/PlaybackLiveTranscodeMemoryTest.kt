package app.naviamp.domain.playback

import app.naviamp.domain.AudioCodec
import app.naviamp.domain.StreamQuality
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaybackLiveTranscodeMemoryTest {
    private val mp3At320 = StreamQuality.Transcoded(AudioCodec.Mp3, 320)

    @Test
    fun aTranscodedSourceMarksEverySourceAtOrAboveItsRate() {
        val memory = PlaybackLiveTranscodeMemory()
        assertFalse(memory.isKnownTranscode("server", mp3At320, 192))
        memory.recordTranscode("server", mp3At320, 192)
        assertTrue(memory.isKnownTranscode("server", mp3At320, 192))
        assertTrue(memory.isKnownTranscode("server", mp3At320, 256))
        // A lower source may still fit under the cap, so it is probed.
        assertFalse(memory.isKnownTranscode("server", mp3At320, 160))
        memory.recordTranscode("server", mp3At320, 160)
        assertTrue(memory.isKnownTranscode("server", mp3At320, 160))
        memory.recordTranscode("server", mp3At320, 256)
        assertTrue(memory.isKnownTranscode("server", mp3At320, 160))
    }

    @Test
    fun unknownRatesOtherServersAndOtherQualitiesAreStillProbed() {
        val memory = PlaybackLiveTranscodeMemory()
        memory.recordTranscode("server", mp3At320, null)
        assertFalse(memory.isKnownTranscode("server", mp3At320, 320))
        memory.recordTranscode("server", mp3At320, 128)
        assertFalse(memory.isKnownTranscode("server", mp3At320, null))
        assertFalse(memory.isKnownTranscode("other", mp3At320, 320))
        assertFalse(memory.isKnownTranscode("server", StreamQuality.Transcoded(AudioCodec.Mp3, 256), 320))
        memory.clear()
        assertFalse(memory.isKnownTranscode("server", mp3At320, 320))
    }
}
