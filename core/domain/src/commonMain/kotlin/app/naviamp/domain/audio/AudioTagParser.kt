package app.naviamp.domain.audio

import app.naviamp.domain.ReplayGain
import app.naviamp.domain.lyrics.lyricsFromTaggedText

data class AudioTag(
    val key: String,
    val value: String,
)

/** Fill missing provider fields without substituting file properties for stream properties. */
fun app.naviamp.domain.AudioInfo?.withMissingFileProperties(file: app.naviamp.domain.AudioInfo?): app.naviamp.domain.AudioInfo? =
    if (file == null) this else app.naviamp.domain.AudioInfo(
        codec = this?.codec ?: file.codec,
        bitrateKbps = this?.bitrateKbps ?: file.bitrateKbps,
        contentType = this?.contentType ?: file.contentType,
        bitDepth = this?.bitDepth ?: file.bitDepth,
        samplingRateHz = this?.samplingRateHz ?: file.samplingRateHz,
    )

fun lyricsFromAudioTags(tags: List<AudioTag>) =
    tags.firstNotNullOfOrNull { tag -> lyricsFromTaggedText(tag.key, tag.value) }

fun replayGainFromAudioTags(tags: List<AudioTag>): ReplayGain? {
    fun value(vararg keys: String): Double? {
        val wanted = keys.map { it.normalizedReplayGainKey() }.toSet()
        return tags.firstNotNullOfOrNull { tag ->
            tag.value.replayGainNumber()
                ?.takeIf { tag.key.normalizedReplayGainKey() in wanted }
        }
    }

    val replayGain = ReplayGain(
        trackGainDb = value("REPLAYGAIN_TRACK_GAIN", "Replaygain Track Gain", "Track Gain"),
        albumGainDb = value("REPLAYGAIN_ALBUM_GAIN", "Replaygain Album Gain", "Album Gain"),
        trackPeak = value("REPLAYGAIN_TRACK_PEAK", "Replaygain Track Peak", "Track Peak"),
        albumPeak = value("REPLAYGAIN_ALBUM_PEAK", "Replaygain Album Peak", "Album Peak"),
    )
    return replayGain.takeIf {
        it.trackGainDb != null || it.albumGainDb != null || it.trackPeak != null || it.albumPeak != null
    }
}

internal fun List<AudioTag>.groupedForDisplay(): List<AudioTag> =
    asSequence()
        .mapNotNull { tag ->
            val key = tag.key.toDisplayTagName()
            val value = tag.value.trim()
            if (key.isBlank() || value.isBlank()) null else AudioTag(key, value)
        }
        .groupBy { it.key }
        .map { (key, tags) ->
            AudioTag(
                key = key,
                value = tags.map { it.value }.distinct().joinToString("; "),
            )
        }
        .sortedWith(
            compareBy<AudioTag> { CommonTagOrder[it.key.normalizedTagKey()] ?: Int.MAX_VALUE }
                .thenBy { it.key.lowercase() },
        )

internal fun String.toDisplayTagName(): String {
    val normalized = normalizedTagKey()
    return CommonTagNames[normalized] ?: trim()
        .lowercase()
        .split('_', '-')
        .filter { it.isNotBlank() }
        .joinToString(" ") { word -> word.replaceFirstChar { it.titlecase() } }
}

internal fun String.normalizedTagKey(): String =
    trim()
        .lowercase()
        .replace(" ", "")
        .replace("_", "")
        .replace("-", "")

private fun String.normalizedReplayGainKey(): String =
    lowercase().filter { it.isLetterOrDigit() }

private fun String.replayGainNumber(): Double? =
    ReplayGainNumberRegex.find(this)?.value?.toDoubleOrNull()

private val CommonTagNames = mapOf(
    "title" to "Title",
    "artist" to "Artist",
    "albumartist" to "Album Artist",
    "albumartists" to "Album Artists",
    "album" to "Album",
    "tracknumber" to "Track Number",
    "track" to "Track Number",
    "discnumber" to "Disc Number",
    "disc" to "Disc Number",
    "date" to "Date",
    "year" to "Year",
    "originaldate" to "Original Date",
    "originalyear" to "Original Year",
    "tracktotal" to "Track Total",
    "totaltracks" to "Track Total",
    "disctotal" to "Disc Total",
    "totaldiscs" to "Disc Total",
    "lyrics" to "Lyrics",
    "genre" to "Genre",
    "composer" to "Composer",
    "lyricist" to "Lyricist",
    "comment" to "Comment",
    "syncedlyrics" to "Synced Lyrics",
    "bpm" to "BPM",
    "isrc" to "ISRC",
    "label" to "Label",
    "publisher" to "Publisher",
    "copyright" to "Copyright",
    "catalognumber" to "Catalog Number",
    "acoustidid" to "AcoustID ID",
    "musicbrainzalbumartistid" to "MusicBrainz Album Artist ID",
    "musicbrainzalbumid" to "MusicBrainz Album ID",
    "musicbrainzreleasegroupid" to "MusicBrainz Release Group ID",
    "musicbrainzartistid" to "MusicBrainz Artist ID",
    "musicbrainzreleasetrackid" to "MusicBrainz Release Track ID",
    "musicbrainztrackid" to "MusicBrainz Track ID",
    "r128albumgain" to "R128 Album Gain",
    "r128trackgain" to "R128 Track Gain",
    "albumsort" to "Album Sort",
    "albumartistsort" to "Album Artist Sort",
    "artistsort" to "Artist Sort",
    "titlesort" to "Title Sort",
)

private val CommonTagOrder = listOf(
    "title",
    "artist",
    "albumartist",
    "albumartists",
    "album",
    "tracknumber",
    "discnumber",
    "date",
    "year",
    "originaldate",
    "genre",
    "composer",
    "lyricist",
    "bpm",
    "isrc",
    "label",
    "publisher",
    "copyright",
    "catalognumber",
    "comment",
).withIndex().associate { (index, key) -> key to index }

private val ReplayGainNumberRegex = Regex("""[-+]?\d+(?:\.\d+)?""")
