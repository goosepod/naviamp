package app.naviamp.provider.navidrome

import app.naviamp.domain.diagnostics.NaviampDiagnosticCode
import app.naviamp.domain.diagnostics.NaviampDiagnosticEvent
import app.naviamp.domain.diagnostics.NaviampLogField
import app.naviamp.domain.diagnostics.NaviampLogLevel

private val SubsonicEndpoints = setOf(
    "ping", "getMusicFolders", "getOpenSubsonicExtensions", "getScanStatus", "getGenres",
    "getArtists", "getArtist", "getArtistInfo2", "getAlbum", "getAlbumInfo2", "getAlbumList2", "getSong",
    "getSongsByGenre", "getRandomSongs", "getSimilarSongs", "getSimilarSongs2", "getSonicSimilarTracks",
    "getTopSongs", "getStarred2", "getLyrics", "getLyricsBySongId", "getCoverArt", "search3", "scrobble",
    "setRating", "star", "unstar", "stream", "download", "getPlaylists", "getPlaylist", "createPlaylist",
    "updatePlaylist", "deletePlaylist", "getInternetRadioStations", "createInternetRadioStation",
    "updateInternetRadioStation", "deleteInternetRadioStation",
)

private val MusicIdParameters = setOf("id", "albumId", "artistId", "songId", "playlistId")
private val SafeId = Regex("[A-Za-z0-9_-]{1,64}")
private val NativeSegment = Regex("[A-Za-z]{1,32}")

/**
 * A structured record of one Navidrome call: allow-listed endpoint name, explicitly marked music IDs,
 * duration and outcome. The URL, host, query string and headers are never part of the event.
 */
fun navidromeCallEvent(url: String, method: String, success: Boolean, durationMs: Long): NaviampDiagnosticEvent {
    val path = url.substringBefore('?').substringBefore('#').trimEnd('/')
    val endpoint = when {
        path.contains("/rest/") -> path.substringAfterLast("/rest/").substringBefore('/').removeSuffix(".view")
            .takeIf { it in SubsonicEndpoints } ?: "other"
        path.contains("/api/") -> path.substringAfter("/api/").substringBefore('/')
            .takeIf { NativeSegment.matches(it) }?.let { "native:$it" } ?: "other"
        else -> "other"
    }
    val ids = url.substringAfter('?', "").substringBefore('#').split('&')
        .mapNotNull { pair -> pair.split('=', limit = 2).takeIf { it.size == 2 } }
        .filter { (key, value) -> key in MusicIdParameters && SafeId.matches(value) }
        .map { (_, value) -> "id" to NaviampLogField.MusicId(value) }
    val fields = buildList<Pair<String, NaviampLogField>> {
        add("provider" to NaviampLogField.TypeName("Navidrome"))
        add("method" to NaviampLogField.TypeName(method.uppercase().takeIf { it.all(Char::isLetter) } ?: "OTHER"))
        add("endpoint" to NaviampLogField.TypeName(endpoint))
        addAll(ids)
        add("ms" to NaviampLogField.DurationMs(durationMs.coerceAtLeast(0)))
        add("ok" to NaviampLogField.Outcome(success))
        if (!success) add("code" to NaviampLogField.Code(NaviampDiagnosticCode.ProviderCallFailed))
    }
    return NaviampDiagnosticEvent("provider.call", if (success) NaviampLogLevel.Debug else NaviampLogLevel.Warn, fields)
}
