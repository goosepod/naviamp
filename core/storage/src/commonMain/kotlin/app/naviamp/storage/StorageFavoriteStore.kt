package app.naviamp.storage

import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import app.naviamp.domain.library.FavoriteChanges
import app.naviamp.domain.library.FavoriteCheckTimes
import app.naviamp.domain.library.FavoriteKey
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.FavoriteRepository
import app.naviamp.domain.library.FavoritesAnswer
import app.naviamp.domain.library.SavedPageHearts
import app.naviamp.domain.library.ServerHeart
import app.naviamp.domain.library.realFavoriteDate
import app.naviamp.domain.library.serverHeart
import app.naviamp.domain.provider.favoriteKindOfAction
import app.naviamp.domain.provider.pendingAction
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
    ): FavoriteChanges =
        if (hearts.isEmpty()) FavoriteChanges.None
        else saveAnswer(sourceId, catalogKey, requestedAtEpochMillis) { FavoriteChanges(mapOf(kind to save(kind, hearts))) } ?: FavoriteChanges.None

    override suspend fun savePageHearts(
        sourceId: String,
        catalogKey: String,
        received: Map<FavoriteKind, List<ServerHeart>>,
        requestedAtEpochMillis: Long,
    ): SavedPageHearts = saveAnswer(sourceId, catalogKey, requestedAtEpochMillis) {
        SavedPageHearts(
            changes = FavoriteChanges(received.mapValues { (kind, hearts) -> save(kind, hearts) }.filterValues { it.isNotEmpty() }),
            shown = FavoriteChanges(received.mapValues { (kind, hearts) ->
                val saved = savedHearts(sourceId, kind, hearts.map { it.id })
                hearts.associate { it.id to saved[it.id] }
            }),
        )
    } ?: SavedPageHearts(FavoriteChanges.None, FavoriteChanges.None)

    override suspend fun addHearts(sourceId: String, kind: FavoriteKind, hearts: Map<String, String>) {
        if (hearts.isEmpty()) return
        saveAnswer(sourceId, NeverChecked, requestedAtEpochMillis = null) {
            if (queries.hasWholeFavoriteCheck(sourceId).executeAsOne()) return@saveAnswer
            val stored = hearts.keys.chunked(IdsPerQuery)
                .flatMapTo(mutableSetOf()) { ids -> queries.selectFavoriteItems(sourceId, kind.stored, ids).executeAsList().map { it.remote_id } }
            save(kind, hearts.filterKeys { it !in stored }.map { (id, date) -> ServerHeart(id, date) })
        }
    }

    override suspend fun checkTimes(sourceId: String, catalogKey: String): FavoriteCheckTimes? = withHearts {
        read { queries.selectFavoriteSyncState(sourceId, catalogKey, ::FavoriteCheckTimes).executeAsOneOrNull() }
    }

    override suspend fun saveCheck(
        sourceId: String,
        catalogKey: String,
        answer: FavoritesAnswer,
        requestedAtEpochMillis: Long,
    ): FavoriteChanges = saveAnswer(sourceId, catalogKey, requestedAtEpochMillis, answer) {
        val heartsByKind = mapOf(
            FavoriteKind.Artist to answer.artists.map { it.serverHeart() }, FavoriteKind.Album to answer.albums, FavoriteKind.Track to answer.tracks,
        )
        val changes = heartsByKind.mapValues { (kind, received) ->
            val stored = queries.selectAllFavoriteItems(sourceId, kind.stored).executeAsList()
            val storedIds = stored.mapTo(hashSetOf()) { it.remote_id }
            val (dated, undated) = received.partition { it.favoritedAtIso8601 != null }
            // Listed, so still a favorite, of unknown date. First, because of an item listed twice the last one counts.
            val kept = undated.filter { it.id in storedIds }.map { it.copy(favoritedAtIso8601 = "") }
            save(kind, kept + dated + if (isWhole) missingFavorites(stored, catalogKey, received) else emptyList())
        }
        queries.saveArtistNames(sourceId, answer.artists, now)
        if (!isOfFormerFolders) {
            if ((isWhole || hasMovedFavorites) && timesOfOtherFolders.isNotEmpty()) removeTimesOfOtherFolders()
            saveCheckTimes(sourceId, catalogKey, requestedAtEpochMillis, isWhole, now)
        }
        FavoriteChanges(changes.filterValues { it.isNotEmpty() })
    } ?: FavoriteChanges.None

    override suspend fun favoritesToLookUp(sourceId: String, catalogKey: String, limit: Int): List<FavoriteKey> = withHearts {
        read {
            queries.selectFavoritesToLookUp(
                sourceId, catalogKey, FavoriteKind.Artist.pendingAction, FavoriteKind.Album.pendingAction, FavoriteKind.Track.pendingAction,
                nowEpochMillis(), limit.toLong(),
            ) { kind, id -> FavoriteKey(FavoriteKind.entries.first { it.stored == kind }, id) }.executeAsList()
        }
    }

    override suspend fun saveLookUp(
        sourceId: String,
        key: FavoriteKey,
        heart: ServerHeart?,
        requestedAtEpochMillis: Long,
    ): FavoriteChanges = saveAnswer(sourceId, NeverChecked, requestedAtEpochMillis) {
        saveLookUp(key, heart, requestedAtEpochMillis)
    } ?: FavoriteChanges.None

    /** Deletes a change that was not sent and saves [heart] in its place, both or neither. Null for [heart]: nobody knows it. */
    internal suspend fun settleUnsentChange(id: Long, heart: ServerHeart?, requestedAtEpochMillis: Long): FavoriteChanges {
        // Only to know the server, which stays the same. The change itself can go or be renamed until the transaction.
        val sourceId = withHearts { read { queries.selectPendingProviderAction(id).executeAsOneOrNull()?.source_id } }
            ?: return FavoriteChanges.None
        return saveAnswer(sourceId, NeverChecked, requestedAtEpochMillis) {
            val settled = queries.selectPendingProviderAction(id).executeAsOneOrNull() ?: return@saveAnswer FavoriteChanges.None
            // Before the heart, which would otherwise lose to it. It is not noted in changeTimes, because nothing was sent.
            queries.deletePendingProviderAction(id)
            val kind = favoriteKindOfAction(settled.action_type)
            if (kind == null || heart == null) return@saveAnswer FavoriteChanges.None
            // Until the older hearts are converted, only the change said that theirs is out of date.
            if (heart.favoritedAtIso8601 == null) queries.keepHeartRemoved(sourceId, kind, settled.entity_id, now)
            saveLookUp(FavoriteKey(kind, settled.entity_id), heart, requestedAtEpochMillis)
        } ?: FavoriteChanges.None
    }

    override suspend fun heartsToShow(
        sourceId: String,
        kind: FavoriteKind,
        received: List<ServerHeart>,
    ): Map<String, String?> {
        if (received.isEmpty()) return emptyMap()
        return withHearts {
            read {
                // Hearts first: whoever saves one from now on also hands it out. In a transaction this would wait for writes on Android.
                val saved = savedHearts(sourceId, kind, received.map { it.id })
                val isEachSaved = queries.hasWholeFavoriteCheck(sourceId).executeAsOne()
                val unsent = if (isEachSaved) emptySet() else queries.selectEntitiesOfPendingAction(sourceId, kind.pendingAction).executeAsList().toSet()
                received.associate { (id, date) ->
                    val isNone = isEachSaved || id in unsent || changeTimes.isChanged(sourceId, kind, id)
                    id to (saved[id] ?: date.takeUnless { isNone })
                }
            }
        }
    }

    override suspend fun favorites(sourceId: String, kind: FavoriteKind, ids: Collection<String>): Map<String, String> =
        withHearts { read { savedHearts(sourceId, kind, ids) } }

    /** Call it inside the executor. */
    private fun savedHearts(sourceId: String, kind: FavoriteKind, ids: Collection<String>): Map<String, String> =
        ids.distinct().chunked(IdsPerQuery)
            .flatMap { queries.selectFavoriteItems(sourceId, kind.stored, it).executeAsList() }
            .associate { it.remote_id to it.favorited_at_iso8601 }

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
            queries.selectFavoriteArtists(
                catalogKey = catalogKey, sourceId = sourceId, neverChecked = NeverChecked,
            ).executeAsList().mapNotNull { row ->
                val wasLeftOut = row.catalog_key == NeverChecked && row.last_verified_at_epoch_millis != null &&
                    row.scope_checked_at_epoch_millis?.let { wasFavoriteAt(it, row.favorited_at_iso8601) } == true
                row.name?.takeUnless { wasLeftOut }?.let { Artist(ArtistId(row.remote_id), it, row.favorited_at_iso8601) }
            }
        }
    }

    override suspend fun saveArtistNames(sourceId: String, artists: List<Artist>) = withHearts {
        write {
            retryingInterrupted {
                queries.transaction {
                    queries.takeWriteLock()
                    if (queries.isServerSaved(sourceId)) queries.saveArtistNames(sourceId, artists, nowEpochMillis())
                }
            }
        }
    }

    override suspend fun savedName(sourceId: String, key: FavoriteKey): String? = withHearts {
        read {
            when (key.kind) {
                FavoriteKind.Artist -> queries.selectLibraryArtistsById(sourceId, listOf(key.id)).executeAsOneOrNull()?.name
                    ?: queries.selectFavoriteArtistNames(sourceId).executeAsList().firstOrNull { it.remote_artist_id == key.id }?.artist_name
                FavoriteKind.Album -> queries.selectLibraryAlbumById(sourceId, key.id).executeAsOneOrNull()?.title
                FavoriteKind.Track -> queries.selectLibraryTrackById(sourceId, key.id).executeAsOneOrNull()?.title
            }?.takeIf { it.isNotBlank() }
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

    /**
     * Runs [work] in one transaction and returns its result, or null when the server is not saved any more. With a null
     * [requestedAtEpochMillis] nobody knows how old the hearts are: they count as older than every answer, and not as one.
     */
    private suspend fun <T : Any> saveAnswer(
        sourceId: String,
        catalogKey: String,
        requestedAtEpochMillis: Long?,
        check: FavoritesAnswer? = null,
        work: Answer.() -> T,
    ): T? = withHearts {
        write {
            val (answer, result) = retryingInterrupted {
                queries.transactionWithResult<Pair<Answer, T>?> {
                    queries.takeWriteLock()
                    if (!queries.isServerSaved(sourceId)) return@transactionWithResult null
                    val now = nowEpochMillis()
                    answerTimes.forgetOld(now)
                    val answer = Answer(sourceId, catalogKey, requestedAtEpochMillis, check, now)
                    answer to answer.work()
                }
            } ?: return@write null
            // Only now, because a transaction that failed has saved nothing.
            if (requestedAtEpochMillis != null) {
                answer.savedIds.forEach { (kind, ids) ->
                    answerTimes.note(sourceId, kind, requestedAtEpochMillis, ids, catalogKey.takeIf { check?.isWhole == true })
                }
            }
            result
        }
    }

    /** One answer while it is saved. Use it inside the transaction that took the write lock. */
    private inner class Answer(
        private val sourceId: String,
        private val catalogKey: String,
        private val requestedAtEpochMillis: Long?,
        private val check: FavoritesAnswer?,
        val now: Long,
    ) {
        val timesOfOtherFolders by lazy { queries.selectFavoriteSyncStatesOfOtherFolders(sourceId, catalogKey).executeAsList() }

        /** Whether a check of other folders was asked for later. A time in the future is from a wrong clock. */
        val isOfFormerFolders by lazy {
            timesOfOtherFolders.any { it.last_check_at_epoch_millis in (requestedAtEpochMillis ?: 0) + 1..now }
        }

        /** Whether its items get the folder scope: a check shows that they are in it, unless other folders are the current ones. */
        private val givesScope get() = check != null && !isOfFormerFolders

        /** Whether it has every favorite of the folder scope, and that is the current one. */
        val isWhole get() = check?.isWhole == true && givesScope

        /** Whether a favorite has got the folder scope that did not have it. */
        var hasMovedFavorites = false
            private set

        /** The items for which this was the newest answer. */
        val savedIds = mutableMapOf<FavoriteKind, MutableSet<String>>()

        /** Saves what differs, and returns the hearts that changed with their new dates. */
        fun save(kind: FavoriteKind, hearts: List<ServerHeart>): Map<String, String?> {
            val saved = savedIds.getOrPut(kind) { mutableSetOf() }
            val changed = mutableMapOf<String, String?>()
            hearts.associateBy { it.id }.values.chunked(IdsPerQuery).forEach { chunk ->
                val newest = withoutThoseKnownBetter(kind, chunk)
                newest.mapTo(saved) { it.id }
                saveDifferences(kind, newest, changed)
                if (givesScope) saveScope(kind, chunk - newest.toSet())
            }
            return changed
        }

        /** Their favorites can have got this scope, so the other ones need a new check. */
        fun removeTimesOfOtherFolders() {
            queries.deleteFavoriteSyncStatesOfOtherFolders(sourceId, catalogKey)
            // That the server had a whole check must stay known, and a check that is not whole does not say it itself.
            val lastWholeAt = timesOfOtherFolders.mapNotNull { it.last_complete_at_epoch_millis }.maxOrNull()
            if (!isWhole && lastWholeAt != null) queries.insertFavoriteSyncState(Favorite_sync_state(sourceId, NeverChecked, 0, lastWholeAt))
        }

        /** Saves what the server said about one item, and the time in any case, or it would be looked up again before the others. */
        fun saveLookUp(key: FavoriteKey, heart: ServerHeart?, requestedAtEpochMillis: Long): FavoriteChanges {
            val changed = heart?.let { save(key.kind, listOf(ServerHeart(key.id, it.favoritedAtIso8601))) }.orEmpty()
            queries.markFavoriteItemVerified(requestedAtEpochMillis, sourceId, key.kind.stored, key.id)
            return if (changed.isEmpty()) FavoriteChanges.None else FavoriteChanges(mapOf(key.kind to changed))
        }

        /** These [hearts] are known better, but that they are listed still shows in which folders the items are. */
        private fun saveScope(kind: FavoriteKind, hearts: List<ServerHeart>) {
            val listedIds = hearts.filter { it.favoritedAtIso8601 != null }.map { it.id }
            queries.selectFavoriteItems(sourceId, kind.stored, listedIds).executeAsList().filter { it.catalog_key != catalogKey }.forEach {
                hasMovedFavorites = true
                queries.updateFavoriteItem(
                    it.favorited_at_iso8601, catalogKey, it.last_verified_at_epoch_millis, sourceId, kind.stored, it.remote_id,
                )
            }
        }

        /** Leaves out what has an unsent change, was changed here since the request, or was answered to a newer one. */
        private fun withoutThoseKnownBetter(kind: FavoriteKind, hearts: List<ServerHeart>): List<ServerHeart> {
            val requestedAt = requestedAtEpochMillis ?: 0
            val unsent = queries.selectEntitiesWithPendingAction(sourceId, kind.pendingAction, hearts.map { it.id }).executeAsList().toSet()
            return hearts.filter {
                it.id !in unsent && !isChangedSinceRequest(kind, it.id) &&
                    !answerTimes.isAnsweredSince(sourceId, kind, catalogKey, it, requestedAt)
            }
        }

        private fun isChangedSinceRequest(kind: FavoriteKind, id: String): Boolean =
            if (requestedAtEpochMillis == null) changeTimes.isChanged(sourceId, kind, id)
            else changeTimes.isChangedSince(sourceId, kind, id, requestedAtEpochMillis)

        private fun saveDifferences(kind: FavoriteKind, hearts: List<ServerHeart>, changed: MutableMap<String, String?>) {
            val storedById = queries.selectFavoriteItems(sourceId, kind.stored, hearts.map { it.id }).executeAsList().associateBy { it.remote_id }
            hearts.forEach { (id, favoritedAt) ->
                val stored = storedById[id]
                if (favoritedAt == null) {
                    if (stored == null) return@forEach
                    removeHeart(sourceId, kind, id)
                    changed[id] = null
                    return@forEach
                }
                val date = favoriteDate(favoritedAt, stored, now)
                val scope = if (givesScope) catalogKey else stored?.catalog_key ?: NeverChecked
                if (givesScope && scope != stored?.catalog_key) hasMovedFavorites = true
                if (stored == null) {
                    queries.insertFavoriteItem(Favorite_item(sourceId, kind.stored, id, date, scope, requestedAtEpochMillis))
                } else if (date != stored.favorited_at_iso8601 || scope != stored.catalog_key || stored.last_verified_at_epoch_millis == null) {
                    // The time alone is no reason to write, or every refresh would rewrite every heart.
                    queries.updateFavoriteItem(date, scope, requestedAtEpochMillis, sourceId, kind.stored, id)
                }
                if (date != stored?.favorited_at_iso8601) changed[id] = date
            }
        }
    }

    /** Those of [stored] last seen in the scope that are not [listed], as not being favorites any more. */
    private fun missingFavorites(stored: List<Favorite_item>, catalogKey: String, listed: List<ServerHeart>): List<ServerHeart> {
        val listedIds = listed.mapTo(hashSetOf()) { it.id }
        return stored.filter { it.catalog_key == catalogKey && it.remote_id !in listedIds }.map { ServerHeart(it.remote_id, null) }
    }

    private fun saveCheckTimes(sourceId: String, catalogKey: String, checkedAtEpochMillis: Long, isWhole: Boolean, nowEpochMillis: Long) {
        val saved = queries.selectFavoriteSyncState(sourceId, catalogKey).executeAsOneOrNull()
        // An older check can be saved last. A saved time in the future is from a wrong clock, and is replaced.
        fun newest(savedAt: Long?) = savedAt?.takeIf { it in checkedAtEpochMillis..nowEpochMillis } ?: checkedAtEpochMillis
        val checkedAt = newest(saved?.last_check_at_epoch_millis)
        val wholeAt = saved?.last_complete_at_epoch_millis.let { if (isWhole) newest(it) else it }
        if (saved == null) queries.insertFavoriteSyncState(Favorite_sync_state(sourceId, catalogKey, checkedAt, wholeAt))
        else queries.updateFavoriteSyncState(checkedAt, wholeAt, sourceId, catalogKey)
    }

    /** A date that cannot be read is taken for an old one. */
    private fun wasFavoriteAt(epochMillis: Long, favoritedAtIso8601: String): Boolean =
        (Instant.parseOrNull(favoritedAtIso8601)?.toEpochMilliseconds() ?: 0) <= epochMillis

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

/** Saves the names that differ. Call it in a transaction that has the write lock. */
private fun NaviampStorageQueries.saveArtistNames(sourceId: String, artists: List<Artist>, nowEpochMillis: Long) {
    val stored = selectFavoriteArtistNames(sourceId).executeAsList().associate { it.remote_artist_id to it.artist_name }
    artists.filter { it.name.isNotBlank() && it.name != stored[it.id.value] }.forEach {
        saveArtistActivity(sourceId, it, lastRadioPlayedAtIso8601 = null, nowEpochMillis)
    }
}

/** Ask this under the write lock before writing what a request brought: the server may have been deleted meanwhile. */
internal fun NaviampStorageQueries.isServerSaved(sourceId: String): Boolean =
    selectMediaSourceById(sourceId).executeAsOneOrNull() != null

/** The folder scope of a heart that no check listed, so nothing shows in which folders it is. */
internal const val NeverChecked = ""

/** Below the 999 parameters that SQLite allows in one statement. */
private const val IdsPerQuery = 900
