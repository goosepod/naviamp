package app.naviamp.domain.library

import app.naviamp.domain.Album
import app.naviamp.domain.Artist
import app.naviamp.domain.Track
import app.naviamp.domain.diagnostics.NaviampDiagnosticCode
import app.naviamp.domain.diagnostics.NaviampLog
import app.naviamp.domain.diagnostics.NaviampLogField
import app.naviamp.domain.provider.MediaProvider
import kotlinx.coroutines.CancellationException

/** What can be a favorite. [stored] is its name in the database. */
enum class FavoriteKind(val stored: String) { Artist("artist"), Album("album"), Track("track") }

/** A server's answer for one item. */
data class ServerHeart(
    val id: String,
    /** Null: not a favorite. Any other value is a favorite, also one that is no date, as Jellyfin sends. */
    val favoritedAtIso8601: String?,
)

fun Artist.serverHeart() = ServerHeart(id.value, favoritedAtIso8601)
fun Album.serverHeart() = ServerHeart(id.value, favoritedAtIso8601)
fun Track.serverHeart() = ServerHeart(id.value, favoritedAtIso8601)

/** Null when this only says "favorite", without a date. */
fun String.realFavoriteDate(): String? = takeUnless { it.isBlank() || it in PlaceholderDates }

/** Sent for "favorite, date unknown": by Jellyfin, and when playback is handed over with Connect. */
private val PlaceholderDates = setOf("favorite", "1970-01-01T00:00:00Z")

/** The favorites of every saved server, each with the date it became one. Everything that shows a heart reads it here. */
interface FavoriteRepository {
    /** The user changed one heart; null removes it. */
    suspend fun setFavorite(sourceId: String, kind: FavoriteKind, id: String, favoritedAtIso8601: String?)

    /**
     * The server's answer for exactly [hearts]. [catalogKey] is the folder scope that was asked, and
     * [requestedAtEpochMillis] is a time before the request. An item with an unsent change, or that the user changed
     * since then, stays as it is; so does one that the answer to a later request has told about already, even if that
     * changed nothing. When the server is not saved any more, nothing changes.
     *
     * The answer says nothing about other items, unless it [hasAllFavorites] of the scope. Then a favorite that was last
     * seen in the same scope and is missing is none any more. One of another scope, or that no answer has confirmed yet,
     * stays, because nothing shows that it would have been in the answer.
     *
     * Favorites without a date that are new in one answer all get the same one, the time of now.
     *
     * Returns the IDs whose heart appeared, disappeared or got another date.
     */
    suspend fun saveServerHearts(
        sourceId: String,
        kind: FavoriteKind,
        catalogKey: String,
        hearts: List<ServerHeart>,
        requestedAtEpochMillis: Long,
        hasAllFavorites: Boolean = false,
    ): Set<String>

    /**
     * Hearts by ID that came with something else, such as a track to download, so nobody knows how old they are. One is
     * only added, never removed or dated anew, and not when the user has changed it since the start of the app or the
     * server has answered for it in the last hour.
     */
    suspend fun addHearts(sourceId: String, kind: FavoriteKind, hearts: Map<String, String>)

    /** Those of [ids] that are favorites, with their dates. */
    suspend fun favorites(sourceId: String, kind: FavoriteKind, ids: Collection<String>): Map<String, String>

    /** Those of [ids] whose last change waits to be sent to the server. */
    suspend fun unsentChanges(sourceId: String, kind: FavoriteKind, ids: Collection<String>): Set<String>

    /**
     * The favorite artists with their dates, in no order: those last seen in the folder scope [catalogKey], and those that
     * no answer has confirmed yet. Those whose name was never saved are left out.
     */
    suspend fun favoriteArtists(sourceId: String, catalogKey: String): List<Artist>

    /** Saves the names for [favoriteArtists], because the saved list of artists can miss a favorite. */
    suspend fun saveArtistNames(sourceId: String, artists: List<Artist>)

    /** Returns when the hearts that earlier versions saved elsewhere are here, or could not be moved. */
    suspend fun awaitSavedHearts()
}

/** [FavoriteRepository.saveServerHearts] for an answer of [provider]. */
suspend fun FavoriteRepository.saveServerHearts(
    sourceId: String,
    provider: MediaProvider,
    kind: FavoriteKind,
    hearts: List<ServerHeart>,
    requestedAtEpochMillis: Long,
    hasAllFavorites: Boolean = false,
): Set<String> = saveServerHearts(sourceId, kind, provider.libraryCatalogKey, hearts, requestedAtEpochMillis, hasAllFavorites)

/** Saves hearts for something that goes on without them. A failure is logged and returned; null when they are saved. */
suspend fun savingHearts(kind: FavoriteKind, save: suspend () -> Unit): Exception? = try {
    save()
    null
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    NaviampLog.warn(
        "favorite.save.failed", "kind" to NaviampLogField.EnumName(kind),
        "code" to NaviampLogField.Code(NaviampDiagnosticCode.FavoriteSaveFailed), throwable = failure,
    )
    failure
}
