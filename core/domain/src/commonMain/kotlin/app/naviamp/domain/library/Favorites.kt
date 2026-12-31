package app.naviamp.domain.library

/** What can be a favorite. [stored] is its name in the database. */
enum class FavoriteKind(val stored: String) { Artist("artist"), Album("album"), Track("track") }

/** A server's answer for one item. */
data class ServerHeart(
    val id: String,
    /** Null: not a favorite. Any other value is a favorite, also one that is no date, as Jellyfin sends. */
    val favoritedAtIso8601: String?,
)

/** The favorites of every saved server, each with the date it became one. */
interface FavoriteRepository {
    /** The user changed one heart; null removes it. */
    suspend fun setFavorite(sourceId: String, kind: FavoriteKind, id: String, favoritedAtIso8601: String?)

    /**
     * The server's answer for exactly [hearts]; it says nothing about other items. [catalogKey] is the folder scope
     * that was asked, and [requestedAtEpochMillis] is a time before the request. An item with an unsent change, or that
     * the user changed since then, stays as it is. When the server is not saved any more, nothing changes.
     *
     * Returns the IDs whose heart appeared, disappeared or got another date.
     */
    suspend fun saveServerHearts(
        sourceId: String,
        kind: FavoriteKind,
        catalogKey: String,
        hearts: List<ServerHeart>,
        requestedAtEpochMillis: Long,
    ): Set<String>

    /** Those of [ids] that are favorites, with their dates. */
    suspend fun favorites(sourceId: String, kind: FavoriteKind, ids: Collection<String>): Map<String, String>

    /** Those of [ids] whose last change waits to be sent to the server. */
    suspend fun unsentChanges(sourceId: String, kind: FavoriteKind, ids: Collection<String>): Set<String>

    /** Every favorite of the server, with its date. */
    suspend fun allFavorites(sourceId: String, kind: FavoriteKind): Map<String, String>
}
