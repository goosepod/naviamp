package app.naviamp.domain.audio

import app.naviamp.audiotags.AudioFileTags
import app.naviamp.audiotags.replayGainFromTags
import app.naviamp.domain.AudioInfo
import app.naviamp.domain.Lyrics
import app.naviamp.domain.ReplayGain
import app.naviamp.domain.lyrics.lyricsFromTaggedText

typealias AudioTag = app.naviamp.audiotags.AudioTag

/** File properties as Naviamp's [AudioInfo]; the bit depth is only reported for lossless codecs. */
val AudioFileTags.audioInfo: AudioInfo?
    get() = properties?.let {
        AudioInfo(
            codec = it.codec,
            bitrateKbps = null,
            contentType = it.contentType,
            bitDepth = it.bitDepth,
            samplingRateHz = it.sampleRateHz,
        )
    }

val AudioFileTags.lyrics: Lyrics? get() = lyricsFromAudioTags(tags)

/** Fill missing provider fields without substituting file properties for stream properties. */
fun AudioInfo?.withMissingFileProperties(file: AudioInfo?): AudioInfo? =
    if (file == null) this else AudioInfo(
        codec = this?.codec ?: file.codec,
        bitrateKbps = this?.bitrateKbps ?: file.bitrateKbps,
        contentType = this?.contentType ?: file.contentType,
        bitDepth = this?.bitDepth ?: file.bitDepth,
        samplingRateHz = this?.samplingRateHz ?: file.samplingRateHz,
    )

fun lyricsFromAudioTags(tags: List<AudioTag>): Lyrics? =
    tags.firstNotNullOfOrNull { tag -> lyricsFromTaggedText(tag.key, tag.value) }

fun replayGainFromAudioTags(tags: List<AudioTag>): ReplayGain? =
    replayGainFromTags(tags)?.let { ReplayGain(it.trackGainDb, it.albumGainDb, it.trackPeak, it.albumPeak) }
