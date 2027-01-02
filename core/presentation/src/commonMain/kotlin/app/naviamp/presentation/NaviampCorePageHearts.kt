package app.naviamp.presentation

import app.naviamp.domain.Track
import app.naviamp.domain.library.FavoriteChanges
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.FavoriteRepository
import app.naviamp.domain.library.PageHearts
import app.naviamp.domain.library.ServerHeart
import app.naviamp.domain.library.heartsOf
import app.naviamp.domain.library.withTrackHearts
import app.naviamp.domain.provider.MediaProvider

/** Gives every page its hearts before it is shown, so that none appears with an old one first. */
class NaviampCorePageHearts(
    private val registry: NaviampCoreMediaRegistry,
    /** Null without saved favorites; then pages only get what changes while they load. */
    favorites: FavoriteRepository? = null,
    private val providerSource: NaviampCoreMediaProviderSource = NaviampCoreMediaProviderSource { null },
    private val sourceId: () -> String? = { null },
    private val nowEpochMillis: () -> Long = { 0L },
    showSavedHearts: NaviampCoreShowSavedHearts = { _, _ -> },
) {
    private val storage = PageHearts(favorites, showSavedHearts)

    /** Call it before the request of a page, or before its saved copy is read. Every load needs a new one. */
    fun begin() = Load()

    inner class Load internal constructor() {
        private val loadedSourceId = sourceId()
        private val requestedAtEpochMillis = nowEpochMillis()
        private val revision = registry.favoriteRevision
        /** When storage was read. Until then a change can be in it. */
        private var readRevision: Long? = null
        private var saved = FavoriteChanges.None
        /** What the server sent and storage did not take. It is newer than everything from before the request. */
        private val unsavedAnswers = mutableSetOf<Pair<FavoriteKind, String>>()

        /** [received] came from [provider] just now. */
        suspend fun answer(provider: MediaProvider, received: Map<FavoriteKind, List<ServerHeart>>) {
            // Another server's hearts must not be saved for this one.
            if (!providerSource.isCurrent(provider)) return
            read { storage.ofAnswer(it, provider, received, requestedAtEpochMillis) }
            received.forEach { (kind, hearts) ->
                val ids = hearts.mapTo(mutableSetOf()) { it.id }
                if (kind !in saved.byKind) ids.mapTo(unsavedAnswers) { kind to it }
                else loadedSourceId?.let { registry.dropUnsavedFavorites(it, kind, ids, revision) }
            }
        }

        /** [received] is of unknown age. [provider] is null without a connection. */
        suspend fun copies(provider: MediaProvider?, received: Map<FavoriteKind, List<ServerHeart>>) =
            read { storage.ofCopies(it, provider, received) }

        private suspend fun read(hearts: suspend (sourceId: String) -> FavoriteChanges) {
            val source = loadedSourceId?.takeIf { it == sourceId() } ?: return
            if (readRevision == null) readRevision = registry.favoriteRevision
            saved += hearts(source)
        }

        /** The hearts to show by now. Show them without a pause after this, or a change could come between. */
        fun hearts(): FavoriteChanges {
            val accepted = FavoriteChanges(loadedSourceId?.takeIf { it == sourceId() }?.let { source ->
                FavoriteKind.entries.associateWith { kind -> registry.unsavedFavorites(source, kind).filterKeys { kind to it !in unsavedAnswers } }
            }.orEmpty())
            val sinceRead = readRevision?.let(registry::heartsSince) ?: FavoriteChanges.None
            return registry.heartsSince(revision) + saved + accepted + sinceRead
        }
    }

    /** The tracks of a playlist, as the server has them now and with the hearts to show. */
    suspend fun playlistTracks(provider: MediaProvider, playlistId: String): List<Track> {
        val load = begin()
        val tracks = provider.playlistTracks(playlistId)
        load.answer(provider, heartsOf(tracks = tracks))
        return tracks.withTrackHearts(load.hearts().of(FavoriteKind.Track))
    }

    /**
     * Those of the loaded items that show another heart than they should, because they came before storage knew better. Of
     * what storage does not know, two pages can have received different hearts; each keeps its own.
     */
    suspend fun ofLoadedItems(): FavoriteChanges {
        val load = begin()
        load.copies(providerSource.current(), registry.loadedHearts().mapValues { (_, loaded) -> loaded.map { ServerHeart(it.id, NotSaved) } })
        val hearts = load.hearts()
        return FavoriteChanges(registry.loadedHearts().mapValues { (kind, loaded) ->
            val shown = hearts.of(kind).filterValues { it != NotSaved }
            loaded.filter { it.id in shown && shown[it.id] != it.favoritedAtIso8601 }.associate { it.id to shown[it.id] }
        })
    }
}

/** Comes back as the date of what storage knows nothing of. */
private const val NotSaved = "not saved"
