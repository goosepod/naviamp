package app.naviamp.domain.library

import app.naviamp.domain.Artist

/** The saved hearts in memory, with the rules for a server's answer that the tests of the domain need. */
internal class FakeFavorites : FavoriteRepository {
    data class Answer(val kind: FavoriteKind, val catalogKey: String, val ids: List<String>, val requestedAt: Long)

    val answers = mutableListOf<Answer>()
    val hearts = mutableMapOf<Pair<FavoriteKind, String>, String>()
    /** The folder scope in which a check saw a heart; no check saw one that is missing here. */
    val scopes = mutableMapOf<Pair<FavoriteKind, String>, String>()
    val checks = mutableMapOf<String, FavoriteCheckTimes>()
    /** When the user changed a heart. An older request does not know of it. */
    val changedAt = mutableMapOf<Pair<FavoriteKind, String>, Long>()
    /** When an item was looked up last. */
    val lookedUpAt = mutableMapOf<FavoriteKey, Long>()

    /** IDs whose last change was not sent yet. */
    var unsent = emptySet<String>()
    var isBroken = false
    var isServerSaved = true
    var awaitConversion: suspend () -> Unit = {}
    /** When the hearts of a page are written, but its caller does not know it yet. */
    var onAnswerWritten: suspend () -> Unit = {}
    /** When a check is written, but its caller does not know it yet. */
    var onCheckWritten: suspend () -> Unit = {}

    fun dates(kind: FavoriteKind): Map<String, String> = hearts.filterKeys { it.first == kind }.mapKeys { it.key.second }

    override suspend fun saveServerHearts(
        sourceId: String, kind: FavoriteKind, catalogKey: String, hearts: List<ServerHeart>, requestedAtEpochMillis: Long,
    ): FavoriteChanges {
        checkWorks()
        answers += Answer(kind, catalogKey, hearts.map { it.id }, requestedAtEpochMillis)
        return FavoriteChanges(mapOf(kind to save(kind, hearts, requestedAtEpochMillis)))
    }

    override suspend fun savePageHearts(
        sourceId: String, catalogKey: String, received: Map<FavoriteKind, List<ServerHeart>>, requestedAtEpochMillis: Long,
    ): SavedPageHearts {
        checkWorks()
        val changes = received.mapValues { (kind, hearts) ->
            answers += Answer(kind, catalogKey, hearts.map { it.id }, requestedAtEpochMillis)
            save(kind, hearts, requestedAtEpochMillis)
        }
        val shown = received.mapValues { (kind, hearts) -> hearts.associate { it.id to this.hearts[kind to it.id] } }
        onAnswerWritten()
        return SavedPageHearts(FavoriteChanges(changes), FavoriteChanges(shown))
    }

    /** Returns what changed. */
    private fun save(kind: FavoriteKind, hearts: List<ServerHeart>, requestedAt: Long): Map<String, String?> {
        val changed = mutableMapOf<String, String?>()
        hearts.filter { it.id !in unsent && (changedAt[kind to it.id] ?: -1) < requestedAt }.forEach { heart ->
            val key = kind to heart.id
            val before = this.hearts[key]
            val after = heart.favoritedAtIso8601?.let { it.realFavoriteDate() ?: before ?: FirstSeen }
            if (after == null) this.hearts -= key else this.hearts[key] = after
            if (before != after) changed[heart.id] = after
        }
        return changed
    }

    override suspend fun setFavorite(sourceId: String, kind: FavoriteKind, id: String, favoritedAtIso8601: String?) = error("Unused")
    override suspend fun checkTimes(sourceId: String, catalogKey: String) = checks[catalogKey]

    override suspend fun saveCheck(
        sourceId: String, catalogKey: String, answer: FavoritesAnswer, requestedAtEpochMillis: Long,
    ): FavoriteChanges {
        checkWorks()
        if (!isServerSaved) return FavoriteChanges.None
        val received = mapOf(
            FavoriteKind.Artist to answer.artists.map { it.serverHeart() }, FavoriteKind.Album to answer.albums, FavoriteKind.Track to answer.tracks,
        )
        val changes = received.mapValues { (kind, listed) ->
            val missing = dates(kind).keys.filter { answer.isWhole && scopes[kind to it] == catalogKey } - listed.map { it.id }.toSet()
            save(kind, listed + missing.map { ServerHeart(it, null) }, requestedAtEpochMillis)
                .also { listed.forEach { scopes[kind to it.id] = catalogKey } }
        }
        val wholeAt = if (answer.isWhole) requestedAtEpochMillis else checks[catalogKey]?.lastWholeAtEpochMillis
        // Simpler than in the storage: also when no favorite has got this scope.
        checks.clear()
        checks[catalogKey] = FavoriteCheckTimes(requestedAtEpochMillis, wholeAt)
        onCheckWritten()
        return FavoriteChanges(changes.filterValues { it.isNotEmpty() })
    }

    override suspend fun favoritesToLookUp(sourceId: String, catalogKey: String, limit: Int): List<FavoriteKey> =
        hearts.keys.filter { scopes[it] != catalogKey && it.second !in unsent }.map { (kind, id) -> FavoriteKey(kind, id) }
            .sortedBy { lookedUpAt[it] ?: -1 }.take(limit)

    override suspend fun saveLookUp(
        sourceId: String, key: FavoriteKey, heart: ServerHeart?, requestedAtEpochMillis: Long,
    ): FavoriteChanges {
        checkWorks()
        lookedUpAt[key] = requestedAtEpochMillis
        val changed = save(key.kind, listOfNotNull(heart), requestedAtEpochMillis)
        return if (changed.isEmpty()) FavoriteChanges.None else FavoriteChanges(mapOf(key.kind to changed))
    }
    override suspend fun addHearts(sourceId: String, kind: FavoriteKind, hearts: Map<String, String>) = error("Unused")
    override suspend fun heartsToShow(
        sourceId: String, kind: FavoriteKind, received: List<ServerHeart>,
    ): Map<String, String?> {
        checkWorks()
        val isEachSaved = checks.values.any { it.lastWholeAtEpochMillis != null }
        return received.associate { (id, date) ->
            id to (hearts[kind to id] ?: date.takeUnless { isEachSaved || id in unsent || kind to id in changedAt })
        }
    }
    override suspend fun favorites(sourceId: String, kind: FavoriteKind, ids: Collection<String>): Map<String, String> {
        checkWorks()
        return dates(kind).filterKeys { it in ids }
    }
    override suspend fun unsentChanges(sourceId: String, kind: FavoriteKind, ids: Collection<String>) = ids.toSet().intersect(unsent)

    override suspend fun favoriteArtists(sourceId: String, catalogKey: String) = error("Unused")
    override suspend fun saveArtistNames(sourceId: String, artists: List<Artist>) = error("Unused")
    override suspend fun savedName(sourceId: String, key: FavoriteKey) = error("Unused")
    override suspend fun awaitSavedHearts() = awaitConversion()

    private fun checkWorks() = check(!isBroken) { "The storage is unavailable" }

    companion object {
        /** The date of a favorite that came without one. */
        const val FirstSeen = "2026-02-01T00:00:00Z"
    }
}
