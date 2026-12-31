package app.naviamp.domain.library

import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId

/** The saved hearts in memory, with the rules for a server's answer that the tests of the domain need. */
internal class FakeFavorites : FavoriteRepository {
    data class Answer(val kind: FavoriteKind, val catalogKey: String, val ids: List<String>, val requestedAt: Long)

    val answers = mutableListOf<Answer>()
    val hearts = mutableMapOf<Pair<FavoriteKind, String>, String>()
    val names = mutableMapOf<String, String>()

    /** IDs whose last change was not sent yet. */
    var unsent = emptySet<String>()
    var isBroken = false

    fun dates(kind: FavoriteKind): Map<String, String> = hearts.filterKeys { it.first == kind }.mapKeys { it.key.second }

    override suspend fun saveServerHearts(
        sourceId: String, kind: FavoriteKind, catalogKey: String, hearts: List<ServerHeart>, requestedAtEpochMillis: Long,
    ): Set<String> {
        checkWorks()
        answers += Answer(kind, catalogKey, hearts.map { it.id }, requestedAtEpochMillis)
        return hearts.filter { it.id !in unsent }.mapNotNullTo(mutableSetOf()) { heart ->
            val key = kind to heart.id
            val before = this.hearts[key]
            val after = heart.favoritedAtIso8601?.let { it.realFavoriteDate() ?: before ?: FirstSeen }
            if (after == null) this.hearts -= key else this.hearts[key] = after
            heart.id.takeIf { before != after }
        }
    }

    override suspend fun setFavorite(sourceId: String, kind: FavoriteKind, id: String, favoritedAtIso8601: String?) = error("Unused")
    override suspend fun addHearts(sourceId: String, kind: FavoriteKind, hearts: Map<String, String>) = error("Unused")
    override suspend fun favorites(sourceId: String, kind: FavoriteKind, ids: Collection<String>) = allFavorites(sourceId, kind).filterKeys { it in ids }
    override suspend fun unsentChanges(sourceId: String, kind: FavoriteKind, ids: Collection<String>) = ids.toSet().intersect(unsent)

    override suspend fun allFavorites(sourceId: String, kind: FavoriteKind): Map<String, String> {
        checkWorks()
        return dates(kind)
    }

    override suspend fun favoriteArtists(sourceId: String): List<Artist> =
        allFavorites(sourceId, FavoriteKind.Artist).mapNotNull { (id, date) -> names[id]?.let { Artist(ArtistId(id), it, date) } }

    override suspend fun saveArtistNames(sourceId: String, artists: List<Artist>) {
        checkWorks()
        artists.forEach { names[it.id.value] = it.name }
    }

    override suspend fun awaitSavedHearts() = Unit

    private fun checkWorks() = check(!isBroken) { "The storage is unavailable" }

    companion object {
        /** The date of a favorite that came without one. */
        const val FirstSeen = "2026-02-01T00:00:00Z"
    }
}
