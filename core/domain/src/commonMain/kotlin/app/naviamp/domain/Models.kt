package app.naviamp.domain

import kotlinx.serialization.Serializable
import kotlin.jvm.JvmInline

@JvmInline
value class ProviderId(val value: String)

@Serializable
@JvmInline
value class ArtistId(val value: String)

@Serializable
@JvmInline
value class AlbumId(val value: String)

@Serializable
@JvmInline
value class TrackId(val value: String)

data class Artist(
    val id: ArtistId,
    val name: String,
    val favoritedAtIso8601: String? = null,
)

@Serializable
data class ArtistCredit(
    val id: ArtistId?,
    val name: String,
)

data class ArtistDetails(
    val artist: Artist,
    val albums: List<Album>,
    val info: ArtistInfo? = null,
)

data class ArtistInfo(
    val biography: String?,
    val smallImageUrl: String?,
    val mediumImageUrl: String?,
    val largeImageUrl: String?,
    val musicBrainzId: String? = null,
    /** A transparent wordmark served by the provider, drawn exactly as served. */
    val logoUrl: String? = null,
    /** Wide artist images (usually 16:9), best first. */
    val backdropUrls: List<String> = emptyList(),
)

@Serializable
data class Album(
    val id: AlbumId,
    val title: String,
    val artistName: String,
    val coverArtId: String?,
    val recentlyAddedAtIso8601: String?,
    val releaseYear: Int? = null,
    val originalReleaseYear: Int? = null,
    val favoritedAtIso8601: String? = null,
    val releaseTypes: List<String> = emptyList(),
    val explicitStatus: AlbumExplicitStatus = AlbumExplicitStatus.Unknown,
    val artistCredits: List<ArtistCredit> = emptyList(),
    val playCount: Int? = null,
    val lastPlayedAtIso8601: String? = null,
)

@Serializable
enum class AlbumExplicitStatus {
    Unknown,
    Clean,
    Explicit,
}

data class AlbumDetails(
    val album: Album,
    val tracks: List<Track>,
    val info: AlbumInfo? = null,
)

data class AlbumInfo(
    val notes: String? = null,
    val musicBrainzId: String? = null,
    val smallImageUrl: String? = null,
    val mediumImageUrl: String? = null,
    val largeImageUrl: String? = null,
)

@Serializable
data class Track(
    val id: TrackId,
    val title: String,
    val artistId: ArtistId? = null,
    val artistName: String,
    val albumId: AlbumId? = null,
    val albumTitle: String?,
    val albumReleaseYear: Int? = null,
    val originalReleaseYear: Int? = null,
    val durationSeconds: Int?,
    val coverArtId: String?,
    val audioInfo: AudioInfo?,
    val replayGain: ReplayGain?,
    val favoritedAtIso8601: String? = null,
    val userRating: Int? = null,
    val bpm: Int? = null,
    val moods: List<String> = emptyList(),
    val genres: List<String> = emptyList(),
    val playCount: Int? = null,
    val lastPlayedAtIso8601: String? = null,
    val musicFolderId: String? = null,
    val artistCredits: List<ArtistCredit> = emptyList(),
    val discNumber: Int? = null,
    val trackNumber: Int? = null,
    val discTitle: String? = null,
    val discCoverArtId: String? = null,
)

/** The earliest available year, used to place a recording in its original musical era. */
val Track.eraReleaseYear: Int?
    get() = earliestPositiveYear(originalReleaseYear, albumReleaseYear)

/** The earliest available year, used to place an album in its original musical era. */
val Album.eraReleaseYear: Int?
    get() = earliestPositiveYear(originalReleaseYear, releaseYear)

private fun earliestPositiveYear(first: Int?, second: Int?): Int? =
    listOfNotNull(first, second).filter { it > 0 }.minOrNull()

fun Track.resolvedArtistCredits(): List<ArtistCredit> {
    val distinctStructuredCredits = artistCredits
        .filter { it.name.isNotBlank() }
        .distinctBy { credit -> credit.id?.value ?: credit.name.lowercase() }
    val structuredCredits = distinctStructuredCredits.filterNot { candidate ->
        val componentCredits = distinctStructuredCredits.filterNot { it === candidate }
        candidate.name.equals(artistName.trim(), ignoreCase = true) &&
            componentCredits.size >= 2 &&
            componentCredits.all { component ->
                candidate.name.contains(component.name.trim(), ignoreCase = true)
            }
    }
    val legacyNames = artistName
        .split(',', ';')
        .map(String::trim)
        .filter(String::isNotBlank)
        .distinctBy(String::lowercase)

    if (legacyNames.size > structuredCredits.size && legacyNames.size > 1) {
        return legacyNames.map { name ->
            structuredCredits.firstOrNull { credit -> credit.name.equals(name, ignoreCase = true) }
                ?: ArtistCredit(id = null, name = name)
        }
    }

    return structuredCredits.ifEmpty {
        listOfNotNull(
            artistName.takeIf { it.isNotBlank() }?.let { ArtistCredit(artistId, it) },
        )
    }
}

fun Album.resolvedArtistCredits(): List<ArtistCredit> =
    artistCredits
        .filter { it.name.isNotBlank() }
        .distinctBy { credit -> credit.id?.value ?: credit.name.lowercase() }
        .ifEmpty {
            listOfNotNull(
                artistName.takeIf { it.isNotBlank() }?.let { ArtistCredit(id = null, name = it) },
            )
        }

@Serializable
data class AudioInfo(
    val codec: String?,
    val bitrateKbps: Int?,
    val contentType: String?,
    val bitDepth: Int? = null,
    val samplingRateHz: Int? = null,
    /** Size of the original file on the server, when the provider reports it. */
    val sizeBytes: Long? = null,
)

/**
 * Whether a served file of [lengthBytes] is this track's original file. A server can also serve a
 * stored transcode with byte ranges, so only a length equal to the original size confirms it.
 */
fun Track.isOriginalFileLength(lengthBytes: Long?): Boolean {
    val original = audioInfo?.sizeBytes?.takeIf { it > 0L } ?: return false
    return lengthBytes == original
}

@Serializable
data class ReplayGain(
    val trackGainDb: Double?,
    val albumGainDb: Double?,
    val trackPeak: Double?,
    val albumPeak: Double?,
)

data class Lyrics(
    val source: LyricsSource,
    val synced: Boolean,
    val lines: List<LyricLine>,
    val displayArtist: String? = null,
    val displayTitle: String? = null,
    val language: String? = null,
    val offsetMillis: Int = 0,
    val kind: String? = null,
    val agents: List<LyricAgent> = emptyList(),
    val cueLines: List<LyricCueLine> = emptyList(),
) {
    val hasTimedLines: Boolean
        get() = lines.any { it.startMillis != null }

    val hasKaraokeCues: Boolean
        get() = cueLines.any { it.cues.isNotEmpty() }
}

data class LyricLine(
    val startMillis: Long?,
    val text: String,
)

data class LyricAgent(
    val id: String,
    val name: String? = null,
    val role: String? = null,
)

data class LyricCueLine(
    val lineIndex: Int,
    val startMillis: Long?,
    val endMillis: Long?,
    val text: String,
    val agentId: String? = null,
    val cues: List<LyricCue> = emptyList(),
)

data class LyricCue(
    val startMillis: Long?,
    val endMillis: Long?,
    val text: String,
    val byteStart: Int?,
    val byteEnd: Int?,
)

enum class LyricsSource {
    Provider,
    Embedded,
    Lrclib,
    Lrcmux,
}

data class Playlist(
    val id: String,
    val name: String,
    val trackCount: Int,
    val durationSeconds: Int? = null,
    val coverArtId: String? = null,
    val isSmart: Boolean = false,
    val comment: String? = null,
    val owner: String? = null,
    val public: Boolean? = null,
    val canEdit: Boolean = true,
    val canManage: Boolean = canEdit,
    /**
     * The provider could not confirm whether this is a smart playlist, for example while its native
     * session has lapsed. It grants neither smart status nor management until a reconnect confirms it.
     */
    val kindUnresolved: Boolean = false,
    /** When the server last changed this playlist, if it says; a different value means its songs may differ. */
    val changedIso8601: String? = null,
)

data class Genre(
    val name: String,
    val albumCount: Int? = null,
    val trackCount: Int? = null,
)

data class InternetRadioStation(
    val id: String,
    val name: String,
    val streamUrl: String,
    val homePageUrl: String? = null,
    /** Server artwork URL. Not persisted: it may carry provider credentials. */
    val coverArtUrl: String? = null,
)

data class StreamRequest(
    val trackId: TrackId,
    val quality: StreamQuality,
    val startPositionSeconds: Double? = null,
    /**
     * The provider predicts that the server answers this [quality] with the original file. The
     * request keeps its format and bit rate, so server-side player limits still apply, but playback
     * may try random access and local seeking.
     */
    val expectsOriginalFile: Boolean = false,
    /**
     * Identifies the one playback this stream is for, so playback reports can name the stream they
     * describe. Requests for other purposes, such as prefetch, downloads and analysis, have none.
     */
    val playbackId: String? = null,
) {
    /** Whether the response should be the original file, which supports byte-range random access. */
    val requestsOriginalFile: Boolean get() = quality == StreamQuality.Original || expectsOriginalFile
}

sealed interface StreamQuality {
    data object Original : StreamQuality

    data class Transcoded(
        val codec: AudioCodec,
        val bitrateKbps: Int,
    ) : StreamQuality
}

enum class AudioCodec {
    Opus,
    Mp3,
    Aac,
}
