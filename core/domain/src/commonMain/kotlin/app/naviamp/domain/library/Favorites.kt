package app.naviamp.domain.library

import app.naviamp.domain.Album
import app.naviamp.domain.Artist
import app.naviamp.domain.Track
import app.naviamp.domain.diagnostics.NaviampDiagnosticCode
import app.naviamp.domain.diagnostics.NaviampLog
import app.naviamp.domain.diagnostics.NaviampLogField
import app.naviamp.domain.provider.MediaProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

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

/**
 * All favorites of a server in the selected folders, as far as they came. An item without a heart is listed all the same:
 * its saved heart stays as it is, but no new one is added for it.
 */
class FavoritesAnswer(
    /** With names, because Home shows artists that no saved list may have. */
    val artists: List<Artist>,
    val albums: List<ServerHeart>,
    val tracks: List<ServerHeart>,
    /** Why it is not whole; null when it has every favorite. */
    val failure: Exception?,
) {
    val isWhole: Boolean get() = failure == null
}

/** Hearts that changed, by ID, each with its new date; null is not a favorite any more. */
class FavoriteChanges(val byKind: Map<FavoriteKind, Map<String, String?>>) {
    val isEmpty: Boolean get() = byKind.values.all { it.isEmpty() }

    fun of(kind: FavoriteKind): Map<String, String?> = byKind[kind].orEmpty()

    /** Of an item in both, [other] has the later change. */
    operator fun plus(other: FavoriteChanges) =
        FavoriteChanges((byKind.keys + other.byKind.keys).associateWith { of(it) + other.of(it) })

    companion object {
        val None = FavoriteChanges(emptyMap())
    }
}

/** When the favorites of a folder scope were last asked for, and when last with a whole answer. */
data class FavoriteCheckTimes(val lastCheckAtEpochMillis: Long, val lastWholeAtEpochMillis: Long?) {
    /** The last answer was not whole, so favorites can be missing. */
    val isPartial: Boolean get() = lastWholeAtEpochMillis == null || lastWholeAtEpochMillis < lastCheckAtEpochMillis
}

/** What the answer for a page changed in storage, and the hearts that the page is to show after that. */
class SavedPageHearts(val changes: FavoriteChanges, val shown: FavoriteChanges)

data class FavoriteKey(val kind: FavoriteKind, val id: String)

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
     * The answer says nothing about other items, nor in which folders these are: a playlist can have tracks of others.
     *
     * Favorites without a date that are new in one answer all get the same one, the time of now.
     *
     * Returns the hearts that appeared, disappeared or got another date. Whoever calls this hands them to the pages, which
     * read them nowhere else.
     */
    suspend fun saveServerHearts(
        sourceId: String,
        kind: FavoriteKind,
        catalogKey: String,
        hearts: List<ServerHeart>,
        requestedAtEpochMillis: Long,
    ): FavoriteChanges

    /**
     * The server's answer for a page, with the rules of [saveServerHearts] for each item. All kinds are saved together or
     * not at all, and the hearts to show are read before anything else can change them: of each received item the saved
     * one, which is the received one unless storage knew better. When the server is not saved any more, there are none.
     */
    suspend fun savePageHearts(
        sourceId: String,
        catalogKey: String,
        received: Map<FavoriteKind, List<ServerHeart>>,
        requestedAtEpochMillis: Long,
    ): SavedPageHearts

    /** When the folder scope [catalogKey] was last checked; null when it never was. */
    suspend fun checkTimes(sourceId: String, catalogKey: String): FavoriteCheckTimes?

    /**
     * Saves the differences of all kinds and the time of the check in one transaction, with the rules of
     * [saveServerHearts] for each item, and the names of the artists. [requestedAtEpochMillis] becomes the time of the check,
     * unless a later one is saved.
     *
     * An answer also says in which folder scope its items are, even where a heart itself is known better. After a whole one, a
     * favorite that was last seen in the same scope and is not listed is none any more. One of another scope, or that no
     * answer had yet, stays for [favoritesToLookUp]. An answer that is not whole removes nothing.
     *
     * When favorites get the scope, the times of the server's other scopes are removed: these need a new check. If another
     * scope was asked for later, this answer only adds, and its time is not saved.
     */
    suspend fun saveCheck(sourceId: String, catalogKey: String, answer: FavoritesAnswer, requestedAtEpochMillis: Long): FavoriteChanges

    /**
     * Favorites that the whole answer just saved for [catalogKey] did not have, and that have no unsent change. Never
     * looked up first, then longest ago.
     */
    suspend fun favoritesToLookUp(sourceId: String, catalogKey: String, limit: Int): List<FavoriteKey>

    /**
     * What the server said about one item, with the rules of [saveServerHearts]. Null for [heart]: it did not say,
     * and only the time is saved. The time is saved in any case, so that the other items get their turn; do not call this
     * for an item that is to keep its own.
     */
    suspend fun saveLookUp(sourceId: String, key: FavoriteKey, heart: ServerHeart?, requestedAtEpochMillis: Long): FavoriteChanges

    /**
     * Hearts by ID that came with something else, such as a track to download, so nobody knows how old they are. One is
     * only added, never removed or dated anew, and not when the user has changed it since the start of the app or the
     * server has answered for it in the last hour. After the first whole check of the server nothing is added, because the
     * checks bring every favorite.
     */
    suspend fun addHearts(sourceId: String, kind: FavoriteKind, hearts: Map<String, String>)

    /**
     * The hearts to show for [received], by ID: after the server's first whole check, in any folder scope, the saved ones;
     * before it, what was received, unless a saved heart or a change of the user says otherwise.
     */
    suspend fun heartsToShow(sourceId: String, kind: FavoriteKind, received: List<ServerHeart>): Map<String, String?>

    /** Those of [ids] that are favorites, with their dates. */
    suspend fun favorites(sourceId: String, kind: FavoriteKind, ids: Collection<String>): Map<String, String>

    /** Those of [ids] whose last change waits to be sent to the server. */
    suspend fun unsentChanges(sourceId: String, kind: FavoriteKind, ids: Collection<String>): Set<String>

    /**
     * The favorite artists with their dates, in no order: those last seen in the folder scope [catalogKey], and those that
     * no check has listed yet, as long as they may be in it. One of these is left out when the server has answered for it
     * and it was a favorite before the last whole check of the scope, which would have listed it. Those whose name was never
     * saved are left out too.
     */
    suspend fun favoriteArtists(sourceId: String, catalogKey: String): List<Artist>

    /** Saves the names for [favoriteArtists], because the saved list of artists can miss a favorite. */
    suspend fun saveArtistNames(sourceId: String, artists: List<Artist>)

    /** The name an artist, album or track is saved with; null when it is not saved. */
    suspend fun savedName(sourceId: String, key: FavoriteKey): String?

    /** Returns when the hearts that earlier versions saved elsewhere are here, or could not be moved. */
    suspend fun awaitSavedHearts()
}

/** [FavoriteRepository.saveServerHearts] for an answer of [provider], which hands out what has changed; see [saveAndHandOut]. */
suspend fun FavoriteRepository.saveServerHearts(
    sourceId: String,
    provider: MediaProvider,
    kind: FavoriteKind,
    hearts: List<ServerHeart>,
    requestedAtEpochMillis: Long,
    onSaved: suspend (FavoriteChanges) -> Unit,
) {
    // Saving waits for it, and cannot be cancelled there.
    awaitSavedHearts()
    saveAndHandOut(onSaved) { saveServerHearts(sourceId, kind, provider.libraryCatalogKey, hearts, requestedAtEpochMillis) }
}

/**
 * Runs [save], and [onSaved] with what it changed, if anything. Storage finishes a write that has begun even when its caller
 * is cancelled, but then does not return the changes, and no later answer would find them. So this cannot be cancelled
 * halfway; [onSaved] must be short.
 */
internal suspend fun saveAndHandOut(onSaved: suspend (FavoriteChanges) -> Unit, save: suspend () -> FavoriteChanges) =
    withContext(NonCancellable) {
        val changes = save()
        if (!changes.isEmpty) onSaved(changes)
    }

/**
 * Saves hearts for something that goes on without them. A failure is logged and returned; null when they are saved. [kind]
 * is null for an answer with several.
 */
suspend fun savingHearts(kind: FavoriteKind?, save: suspend () -> Unit): Exception? = try {
    save()
    null
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    NaviampLog.warn(
        "favorite.save.failed", *listOfNotNull(kind?.let { "kind" to NaviampLogField.EnumName(it) }).toTypedArray(),
        "code" to NaviampLogField.Code(NaviampDiagnosticCode.FavoriteSaveFailed), throwable = failure,
    )
    failure
}
