package app.naviamp.storage

import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.FavoriteRepository
import app.naviamp.domain.library.ServerHeart
import app.naviamp.domain.provider.PendingActionAlbumFavorite
import app.naviamp.domain.provider.PendingActionArtistFavorite
import app.naviamp.domain.provider.PendingActionTrackFavorite
import kotlin.time.Instant

class StorageFavoriteStore(
    private val queries: NaviampStorageQueries,
    private val executor: NaviampStorageExecutor,
    private val nowEpochMillis: () -> Long,
) : FavoriteRepository {
    /** When the user last changed an item since the app started. Only used on the writing thread. */
    private val changedAt = mutableMapOf<Item, Long>()

    override suspend fun setFavorite(sourceId: String, kind: FavoriteKind, id: String, favoritedAtIso8601: String?) =
        withHearts {
            write {
                retryingInterrupted {
                    queries.transaction {
                        queries.takeWriteLock()
                        if (favoritedAtIso8601 == null) {
                            queries.deleteFavoriteItem(sourceId, kind.stored, id)
                        } else {
                            val stored = queries.selectFavoriteItems(sourceId, kind.stored, listOf(id)).executeAsOneOrNull()
                            val date = favoriteDate(favoritedAtIso8601, stored)
                            if (stored == null) {
                                queries.insertFavoriteItem(Favorite_item(sourceId, kind.stored, id, date, NeverChecked, null))
                            } else {
                                queries.updateFavoriteItem(
                                    date, stored.catalog_key, stored.last_verified_at_epoch_millis, sourceId, kind.stored, id,
                                )
                            }
                        }
                    }
                }
                changedAt[Item(sourceId, kind, id)] = nowEpochMillis()
            }
        }

    override suspend fun saveServerHearts(
        sourceId: String,
        kind: FavoriteKind,
        catalogKey: String,
        hearts: List<ServerHeart>,
        requestedAtEpochMillis: Long,
    ): Set<String> = withHearts {
        write {
            val unchangedHere = hearts.associateBy { it.id }.values.filter { heart ->
                changedAt[Item(sourceId, kind, heart.id)].let { it == null || it < requestedAtEpochMillis }
            }
            if (unchangedHere.isEmpty()) return@write emptySet()
            retryingInterrupted {
                queries.transactionWithResult {
                    queries.takeWriteLock()
                    unchangedHere.chunked(IdsPerQuery).flatMapTo(mutableSetOf()) { chunk ->
                        saveDifferences(sourceId, kind, catalogKey, chunk, requestedAtEpochMillis)
                    }
                }
            }
        }
    }

    override suspend fun favorites(sourceId: String, kind: FavoriteKind, ids: Collection<String>): Map<String, String> =
        withHearts {
            read {
                ids.distinct().chunked(IdsPerQuery)
                    .flatMap { queries.selectFavoriteItems(sourceId, kind.stored, it).executeAsList() }
                    .associate { it.remote_id to it.favorited_at_iso8601 }
            }
        }

    override suspend fun allFavorites(sourceId: String, kind: FavoriteKind): Map<String, String> = withHearts {
        read {
            queries.selectAllFavoriteItems(sourceId, kind.stored).executeAsList()
                .associate { it.remote_id to it.favorited_at_iso8601 }
        }
    }

    /** Every function goes through here, so anything that must be done before hearts are used belongs here. */
    private suspend fun <T> withHearts(work: suspend NaviampStorageExecutor.() -> T): T = executor.work()

    /** Returns the IDs whose heart changed. Call inside the transaction that took the write lock. */
    private fun saveDifferences(
        sourceId: String,
        kind: FavoriteKind,
        catalogKey: String,
        hearts: List<ServerHeart>,
        requestedAtEpochMillis: Long,
    ): List<String> {
        val ids = hearts.map { it.id }
        val unsent = queries.selectEntitiesWithPendingAction(sourceId, kind.pendingAction, ids).executeAsList().toSet()
        val storedById = queries.selectFavoriteItems(sourceId, kind.stored, ids).executeAsList().associateBy { it.remote_id }
        return hearts.filter { it.id !in unsent }.mapNotNull { (id, favoritedAt) ->
            val stored = storedById[id]
            if (favoritedAt == null) {
                if (stored == null) return@mapNotNull null
                queries.deleteFavoriteItem(sourceId, kind.stored, id)
                return@mapNotNull id
            }
            val date = favoriteDate(favoritedAt, stored)
            if (stored == null) {
                queries.insertFavoriteItem(Favorite_item(sourceId, kind.stored, id, date, catalogKey, requestedAtEpochMillis))
                return@mapNotNull id
            }
            // The time alone is no reason to write, or every refresh would rewrite every heart.
            val isSame = date == stored.favorited_at_iso8601
            if (!isSame || catalogKey != stored.catalog_key || stored.last_verified_at_epoch_millis == null) {
                queries.updateFavoriteItem(date, catalogKey, requestedAtEpochMillis, sourceId, kind.stored, id)
            }
            id.takeUnless { isSame }
        }
    }

    /** [received], or if that is no date the one stored, or else now, when the favorite is first seen. */
    private fun favoriteDate(received: String, stored: Favorite_item?): String =
        received.takeUnless { it.isBlank() || it in PlaceholderDates }
            ?: stored?.favorited_at_iso8601
            ?: Instant.fromEpochMilliseconds(nowEpochMillis()).toString()

    private data class Item(val sourceId: String, val kind: FavoriteKind, val id: String)
}

private val FavoriteKind.pendingAction: String
    get() = when (this) {
        FavoriteKind.Artist -> PendingActionArtistFavorite
        FavoriteKind.Album -> PendingActionAlbumFavorite
        FavoriteKind.Track -> PendingActionTrackFavorite
    }

/** Sent for "favorite, date unknown": by Jellyfin, and when playback is handed over with Connect. */
private val PlaceholderDates = setOf("favorite", "1970-01-01T00:00:00Z")

/** The folder scope of a heart that no server answer has confirmed. */
private const val NeverChecked = ""

/** Below the 999 parameters that SQLite allows in one statement. */
private const val IdsPerQuery = 500
