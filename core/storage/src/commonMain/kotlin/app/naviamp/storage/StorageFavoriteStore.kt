package app.naviamp.storage

import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.FavoriteRepository
import app.naviamp.domain.library.ServerHeart
import app.naviamp.domain.library.realFavoriteDate
import kotlin.time.Instant

class StorageFavoriteStore(
    private val queries: NaviampStorageQueries,
    private val executor: NaviampStorageExecutor,
    private val nowEpochMillis: () -> Long,
    private val changeTimes: StorageFavoriteChangeTimes,
    /** Returns when the hearts saved by earlier versions are in `favorite_item`, or could not be converted. */
    private val awaitConversion: suspend () -> Unit,
) : FavoriteRepository {
    /** Used only inside [NaviampStorageExecutor.write]. */
    private val answerTimes = StorageFavoriteAnswerTimes()

    override suspend fun setFavorite(sourceId: String, kind: FavoriteKind, id: String, favoritedAtIso8601: String?) =
        withHearts {
            write {
                retryingInterrupted {
                    queries.transaction {
                        queries.takeWriteLock()
                        if (favoritedAtIso8601 == null) {
                            removeHeart(sourceId, kind, id)
                        } else {
                            val stored = queries.selectFavoriteItems(sourceId, kind.stored, listOf(id)).executeAsOneOrNull()
                            val date = favoriteDate(favoritedAtIso8601, stored, nowEpochMillis())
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
                // After the write: an answer asked for while it waited does not know the change either.
                changeTimes.note(sourceId, kind, id)
            }
        }

    override suspend fun saveServerHearts(
        sourceId: String,
        kind: FavoriteKind,
        catalogKey: String,
        hearts: List<ServerHeart>,
        requestedAtEpochMillis: Long,
        hasAllFavorites: Boolean,
    ): Set<String> = withHearts {
        write {
            if (hearts.isEmpty() && !hasAllFavorites) return@write emptySet()
            val (answered, changed) = retryingInterrupted {
                queries.transactionWithResult<Pair<Set<String>, Set<String>>?> {
                    queries.takeWriteLock()
                    if (!queries.isServerSaved(sourceId)) return@transactionWithResult null
                    val now = nowEpochMillis()
                    answerTimes.forgetOld(now)
                    val missing = if (hasAllFavorites) missingFavorites(sourceId, kind, catalogKey, hearts) else emptyList()
                    val answered = mutableSetOf<String>()
                    val changed = mutableSetOf<String>()
                    (hearts + missing).associateBy { it.id }.values.chunked(IdsPerQuery).forEach { chunk ->
                        val newest = withoutThoseKnownBetter(sourceId, kind, catalogKey, chunk, requestedAtEpochMillis)
                        newest.mapTo(answered) { it.id }
                        changed += saveDifferences(sourceId, kind, catalogKey, newest, requestedAtEpochMillis, now)
                    }
                    answered to changed
                }
            } ?: return@write emptySet()
            // Only now, because a transaction that failed has saved nothing.
            answerTimes.note(sourceId, kind, requestedAtEpochMillis, answered, catalogKey.takeIf { hasAllFavorites })
            changed
        }
    }

    override suspend fun addHearts(sourceId: String, kind: FavoriteKind, hearts: Map<String, String>) = withHearts {
        write {
            if (hearts.isEmpty()) return@write
            retryingInterrupted {
                queries.transaction {
                    queries.takeWriteLock()
                    if (!queries.isServerSaved(sourceId)) return@transaction
                    val now = nowEpochMillis()
                    answerTimes.forgetOld(now)
                    hearts.keys.chunked(IdsPerQuery).forEach { ids ->
                        val stored = queries.selectFavoriteItems(sourceId, kind.stored, ids).executeAsList().mapTo(mutableSetOf()) { it.remote_id }
                        val missing = ids.filterNot { it in stored }.map { ServerHeart(it, hearts.getValue(it)) }
                        // Older than every answer, and not noted as one.
                        val unknown = withoutThoseKnownBetter(sourceId, kind, NeverChecked, missing, requestedAtEpochMillis = 0)
                        saveDifferences(sourceId, kind, NeverChecked, unknown, requestedAtEpochMillis = 0, now)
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

    override suspend fun unsentChanges(sourceId: String, kind: FavoriteKind, ids: Collection<String>): Set<String> =
        withHearts {
            read {
                ids.distinct().chunked(IdsPerQuery).flatMapTo(mutableSetOf()) {
                    queries.selectEntitiesWithPendingAction(sourceId, kind.pendingAction, it).executeAsList()
                }
            }
        }

    override suspend fun favoriteArtists(sourceId: String, catalogKey: String): List<Artist> = withHearts {
        read {
            queries.selectFavoriteArtists(sourceId, listOf(catalogKey, NeverChecked)).executeAsList().mapNotNull { row ->
                row.name?.let { Artist(ArtistId(row.remote_id), it, row.favorited_at_iso8601) }
            }
        }
    }

    override suspend fun saveArtistNames(sourceId: String, artists: List<Artist>) = withHearts {
        write {
            retryingInterrupted {
                queries.transaction {
                    queries.takeWriteLock()
                    if (!queries.isServerSaved(sourceId)) return@transaction
                    val stored = queries.selectFavoriteArtistNames(sourceId).executeAsList().associate { it.remote_artist_id to it.artist_name }
                    artists.filter { it.name.isNotBlank() && it.name != stored[it.id.value] }.forEach {
                        queries.saveArtistActivity(sourceId, it, lastRadioPlayedAtIso8601 = null, nowEpochMillis())
                    }
                }
            }
        }
    }

    override suspend fun awaitSavedHearts() = awaitConversion()

    /** Every other function goes through here, so that a change comes after the conversion of older hearts and wins. */
    private suspend fun <T> withHearts(work: suspend NaviampStorageExecutor.() -> T): T {
        awaitConversion()
        return executor.work()
    }

    /** A removed heart leaves no row. If the conversion failed, it is noted, so that the next try does not bring it back. */
    private fun removeHeart(sourceId: String, kind: FavoriteKind, id: String) {
        queries.deleteFavoriteItem(sourceId, kind.stored, id)
        queries.keepHeartRemoved(sourceId, kind, id, nowEpochMillis())
    }

    /** The favorites last seen in the scope that are not among [hearts], as not being favorites any more. */
    private fun missingFavorites(sourceId: String, kind: FavoriteKind, catalogKey: String, hearts: List<ServerHeart>): List<ServerHeart> {
        val answered = hearts.mapTo(hashSetOf()) { it.id }
        return queries.selectAllFavoriteItems(sourceId, kind.stored).executeAsList()
            .filter { it.catalog_key == catalogKey && it.remote_id !in answered }
            .map { ServerHeart(it.remote_id, null) }
    }

    /** Leaves out what has an unsent change, was changed here since the request, or was answered to a newer one. */
    private fun withoutThoseKnownBetter(
        sourceId: String,
        kind: FavoriteKind,
        catalogKey: String,
        hearts: List<ServerHeart>,
        requestedAtEpochMillis: Long,
    ): List<ServerHeart> {
        val unsent = queries.selectEntitiesWithPendingAction(sourceId, kind.pendingAction, hearts.map { it.id }).executeAsList().toSet()
        // The change times come after the unsent changes: one that is sent meanwhile is noted before its row goes.
        return hearts.filter {
            it.id !in unsent && !changeTimes.isChangedSince(sourceId, kind, it.id, requestedAtEpochMillis) &&
                !answerTimes.isAnsweredSince(sourceId, kind, catalogKey, it, requestedAtEpochMillis)
        }
    }

    /** Returns the IDs whose heart changed. Call inside the transaction that took the write lock. */
    private fun saveDifferences(
        sourceId: String,
        kind: FavoriteKind,
        catalogKey: String,
        hearts: List<ServerHeart>,
        requestedAtEpochMillis: Long,
        nowEpochMillis: Long,
    ): List<String> {
        val storedById = queries.selectFavoriteItems(sourceId, kind.stored, hearts.map { it.id }).executeAsList().associateBy { it.remote_id }
        return hearts.mapNotNull { (id, favoritedAt) ->
            val stored = storedById[id]
            if (favoritedAt == null) {
                if (stored == null) return@mapNotNull null
                removeHeart(sourceId, kind, id)
                return@mapNotNull id
            }
            val date = favoriteDate(favoritedAt, stored, nowEpochMillis)
            if (stored == null) {
                val checkedAt = requestedAtEpochMillis.takeUnless { catalogKey == NeverChecked }
                queries.insertFavoriteItem(Favorite_item(sourceId, kind.stored, id, date, catalogKey, checkedAt))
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
    private fun favoriteDate(received: String, stored: Favorite_item?, nowEpochMillis: Long): String =
        received.realFavoriteDate()
            ?: stored?.favorited_at_iso8601
            ?: Instant.fromEpochMilliseconds(nowEpochMillis).toString()
}

/**
 * Saves the artist's name, and when their radio was played unless that is null. It leaves the row's old heart alone, which
 * may not be converted yet; a new row has none.
 */
internal fun NaviampStorageQueries.saveArtistActivity(
    sourceId: String,
    artist: Artist,
    lastRadioPlayedAtIso8601: String?,
    nowEpochMillis: Long,
) = transaction {
    val updated = updateFavoriteArtistActivity(artist.name, lastRadioPlayedAtIso8601, nowEpochMillis, sourceId, artist.id.value).value
    if (updated == 0L) insertFavoriteArtistActivity(sourceId, artist.id.value, artist.name, lastRadioPlayedAtIso8601, nowEpochMillis)
}

/** Ask this under the write lock before writing what a request brought: the server may have been deleted meanwhile. */
internal fun NaviampStorageQueries.isServerSaved(sourceId: String): Boolean =
    selectMediaSourceById(sourceId).executeAsOneOrNull() != null

/** The folder scope of a heart that no server answer has confirmed. */
internal const val NeverChecked = ""

/** Below the 999 parameters that SQLite allows in one statement. */
private const val IdsPerQuery = 500
