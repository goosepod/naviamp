package app.naviamp.domain.audio

import app.naviamp.domain.LyricsSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Files written by real encoders and muxers; regenerate with tools/audio-tag-fixtures. */
class AudioFileTagFixturesTest {
    private fun read(bytes: ByteArray) = readAudioFileTags(bytes.asAudioByteSource())

    private fun AudioFileTags.assertCommonTags(title: String = "Fixture Title Café") {
        assertTrue(complete, "missing $missing")
        assertEquals(title, this.title)
        assertEquals(listOf("Fixture Artist"), artists)
        assertEquals("Fixture Album", album)
        assertEquals("Fixture Album Artist", albumArtist)
        assertEquals(3, trackNumber)
        assertEquals(12, trackTotal)
        assertEquals(1, discNumber)
        assertEquals(2, discTotal)
        assertEquals(2024, year)
    }

    private fun AudioFileTags.assertLyricsAndReplayGain() {
        val lyrics = assertNotNull(lyrics, "lyrics in $tags")
        assertEquals(LyricsSource.Embedded, lyrics.source)
        assertEquals(listOf("First fixture line", "Second fixture line"), lyrics.lines.map { it.text })
        assertEquals(listOf(500L, 1250L), lyrics.lines.map { it.startMillis })
        val gain = assertNotNull(replayGain, "ReplayGain in $tags")
        assertEquals(-6.5, gain.trackGainDb)
        assertEquals(0.912345, gain.trackPeak)
        assertEquals(-7.25, gain.albumGainDb)
        assertEquals(0.987654, gain.albumPeak)
    }

    @Test
    fun id3v24WithUsltLyricsAndArtwork() {
        val tags = read(AudioTagFixtures.mp3Id3v24)
        assertEquals(AudioContainer.Mp3, tags.container)
        tags.assertCommonTags()
        tags.assertLyricsAndReplayGain()
        assertEquals(listOf("Fixture Genre"), tags.genres)
        assertEquals(44100, tags.audioInfo?.samplingRateHz)
        assertNull(tags.audioInfo?.bitDepth, "lossy files have no bit depth")
        assertEquals("image/png", tags.artwork?.mimeType)
        assertPng(AudioTagFixtures.mp3Id3v24, assertNotNull(tags.artwork))
    }

    @Test
    fun id3v23WithFfmpegLyricsAndId3v1() {
        val tags = read(AudioTagFixtures.mp3Id3v23)
        tags.assertCommonTags()
        tags.assertLyricsAndReplayGain()
        assertEquals(1, tags.channels)
    }

    @Test
    fun id3v22WithUnsynchronizationAndNumericGenre() {
        val tags = read(AudioTagFixtures.mp3Id3v22)
        tags.assertCommonTags()
        tags.assertLyricsAndReplayGain()
        assertEquals(listOf("Rock"), tags.genres)
        assertEquals(AudioContainer.Mp3, tags.container)
        assertTrue((tags.durationMillis ?: 0) in 50L..300L, "duration ${tags.durationMillis}")
    }

    @Test
    fun id3v1Only() {
        val tags = read(AudioTagFixtures.mp3Id3v1)
        assertEquals(AudioContainer.Mp3, tags.container)
        assertEquals("Fixture Title", tags.title)
        assertEquals(listOf("Fixture Artist"), tags.artists)
        assertEquals("Fixture Album", tags.album)
        assertEquals(3, tags.trackNumber)
        assertEquals(2024, tags.year)
        assertEquals(listOf("Rock"), tags.genres)
    }

    @Test
    fun flacWithPictureBlock() {
        val tags = read(AudioTagFixtures.flac)
        assertEquals(AudioContainer.Flac, tags.container)
        tags.assertCommonTags()
        tags.assertLyricsAndReplayGain()
        assertEquals(44100, tags.audioInfo?.samplingRateHz)
        assertEquals(16, tags.audioInfo?.bitDepth)
        assertEquals("FLAC", tags.audioInfo?.codec)
        assertEquals(100L, tags.durationMillis)
        assertPng(AudioTagFixtures.flac, assertNotNull(tags.artwork))
    }

    @Test
    fun oggVorbis() {
        val tags = read(AudioTagFixtures.oggVorbis)
        assertEquals(AudioContainer.OggVorbis, tags.container)
        tags.assertCommonTags()
        tags.assertLyricsAndReplayGain()
        assertEquals(44100, tags.audioInfo?.samplingRateHz)
        assertNull(tags.audioInfo?.bitDepth)
        assertTrue((tags.durationMillis ?: 0) in 90L..110L, "duration ${tags.durationMillis}")
    }

    @Test
    fun oggOpus() {
        val tags = read(AudioTagFixtures.oggOpus)
        assertEquals(AudioContainer.OggOpus, tags.container)
        tags.assertCommonTags()
        tags.assertLyricsAndReplayGain()
        assertEquals("Opus", tags.audioInfo?.codec)
        assertEquals(48000, tags.audioInfo?.samplingRateHz)
        assertTrue((tags.durationMillis ?: 0) in 90L..110L, "duration ${tags.durationMillis}")
    }

    @Test
    fun aacInMp4WithTrailingMovieBoxAndFreeformReplayGain() {
        val tags = read(AudioTagFixtures.m4aAac)
        assertEquals(AudioContainer.Mp4, tags.container)
        tags.assertCommonTags()
        tags.assertLyricsAndReplayGain()
        assertEquals("AAC", tags.audioInfo?.codec)
        assertEquals("audio/mp4", tags.audioInfo?.contentType)
        assertEquals(44100, tags.audioInfo?.samplingRateHz)
        assertNull(tags.audioInfo?.bitDepth)
        assertPng(AudioTagFixtures.m4aAac, assertNotNull(tags.artwork))
    }

    @Test
    fun alacInMp4ReportsCookieBitDepthAndHighSampleRate() {
        val tags = read(AudioTagFixtures.m4aAlac)
        assertEquals(AudioContainer.Mp4, tags.container)
        tags.assertCommonTags()
        tags.assertLyricsAndReplayGain()
        assertEquals("ALAC", tags.audioInfo?.codec)
        assertEquals(24, tags.audioInfo?.bitDepth)
        assertEquals(96000, tags.audioInfo?.samplingRateHz)
        assertEquals(1, tags.channels)
        assertPng(AudioTagFixtures.m4aAlac, assertNotNull(tags.artwork))
    }

    @Test
    fun wavPackWithApeV2Tag() {
        val tags = read(AudioTagFixtures.wavPack)
        assertEquals(AudioContainer.WavPack, tags.container)
        tags.assertCommonTags()
        tags.assertLyricsAndReplayGain()
        assertEquals(48000, tags.audioInfo?.samplingRateHz)
        assertEquals(16, tags.audioInfo?.bitDepth)
        assertEquals(1, tags.channels)
        assertEquals(100L, tags.durationMillis)
    }

    /** Hand-written 3.99 header (no encoder was available) with an APEv2 tag written by mutagen. */
    @Test
    fun monkeysAudioHeaderAndApeV2Tag() {
        val tags = read(AudioTagFixtures.monkeysAudio)
        assertEquals(AudioContainer.MonkeysAudio, tags.container)
        tags.assertCommonTags()
        tags.assertLyricsAndReplayGain()
        assertEquals(44100, tags.audioInfo?.samplingRateHz)
        assertEquals(16, tags.audioInfo?.bitDepth)
        assertEquals(100L, tags.durationMillis)
    }

    @Test
    fun everyFixtureIsDetectedFromItsContent() {
        val expected = mapOf(
            AudioTagFixtures.mp3Id3v24 to AudioContainer.Mp3,
            AudioTagFixtures.mp3Id3v23 to AudioContainer.Mp3,
            AudioTagFixtures.mp3Id3v22 to AudioContainer.Mp3,
            AudioTagFixtures.mp3Id3v1 to AudioContainer.Mp3,
            AudioTagFixtures.flac to AudioContainer.Flac,
            AudioTagFixtures.oggVorbis to AudioContainer.OggVorbis,
            AudioTagFixtures.oggOpus to AudioContainer.OggOpus,
            AudioTagFixtures.m4aAac to AudioContainer.Mp4,
            AudioTagFixtures.m4aAlac to AudioContainer.Mp4,
            AudioTagFixtures.wavPack to AudioContainer.WavPack,
            AudioTagFixtures.monkeysAudio to AudioContainer.MonkeysAudio,
        )
        expected.forEach { (bytes, container) ->
            assertEquals(container, detectAudioContainer(bytes.asAudioByteSource()))
            assertEquals(container, read(bytes).container)
        }
    }

    private fun assertPng(file: ByteArray, artwork: AudioArtworkLocation) {
        assertEquals(AudioArtworkEncoding.Raw, artwork.encoding)
        val start = artwork.offset.toInt()
        assertEquals("\u0089PNG", file.copyOfRange(start, start + 4).latin1(0, 4))
        assertTrue(artwork.length in 50L..200L, "artwork length ${artwork.length}")
    }
}
