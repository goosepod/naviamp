package app.naviamp.provider.jellyfin

import app.naviamp.domain.diagnostics.NaviampDiagnosticCode
import app.naviamp.domain.diagnostics.NaviampDiagnosticEvent
import app.naviamp.domain.diagnostics.NaviampLogField
import app.naviamp.domain.diagnostics.NaviampLogLevel

private val JellyfinEndpoints = listOf(
    "Users", "Items", "Audio", "Artists", "Genres", "MusicGenres", "Playlists", "System", "Sessions",
    "Shows", "Search", "Lyrics", "Library", "UserViews", "UserItems",
)
private val ItemSegments = setOf("Items", "Audio", "Playlists", "Artists")
private val ItemId = Regex("[0-9a-fA-F]{32}|[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

/**
 * A structured record of one Jellyfin call: allow-listed endpoint, item IDs that follow item-type path
 * segments (never user IDs), status, duration and outcome. URL, host, query and headers are never kept.
 */
fun jellyfinCallEvent(
    url: String,
    method: String,
    status: Int?,
    durationMs: Long,
    failure: Throwable?,
    completed: Boolean = true,
): NaviampDiagnosticEvent {
    val segments = url.substringAfter("://", url).substringAfter('/', "")
        .substringBefore('?').substringBefore('#').split('/').filter(String::isNotEmpty)
    val endpoint = segments.firstOrNull { it in JellyfinEndpoints } ?: "other"
    val ids = segments.zipWithNext()
        .filter { (type, id) -> type in ItemSegments && ItemId.matches(id) }
        .map { (_, id) -> "id" to NaviampLogField.MusicId(id) }
    val success = completed && failure == null && (status == null || status in 200..299)
    val fields = buildList<Pair<String, NaviampLogField>> {
        add("provider" to NaviampLogField.TypeName("Jellyfin"))
        add("method" to NaviampLogField.TypeName(method.uppercase().takeIf { it.all(Char::isLetter) } ?: "OTHER"))
        add("endpoint" to NaviampLogField.TypeName(endpoint))
        addAll(ids)
        status?.let { add("status" to NaviampLogField.Status(it)) }
        add("ms" to NaviampLogField.DurationMs(durationMs.coerceAtLeast(0)))
        add("ok" to NaviampLogField.Outcome(success))
        if (!success) add("code" to NaviampLogField.Code(NaviampDiagnosticCode.ProviderCallFailed))
    }
    return NaviampDiagnosticEvent(
        "provider.call",
        if (success) NaviampLogLevel.Debug else NaviampLogLevel.Warn,
        fields,
        throwable = failure,
    )
}
