package app.naviamp.domain.library

import app.naviamp.domain.diagnostics.NaviampDiagnosticCode
import app.naviamp.domain.diagnostics.NaviampLog
import app.naviamp.domain.diagnostics.NaviampLogField
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.requestOr

/**
 * The hearts that items of a page are to show, by kind and ID. A kind is missing when the server has no favorites of it, or
 * when storage fails; its items stay as they were received. An answer is saved whole, so then all its kinds are missing.
 */
class PageHearts(
    private val favorites: FavoriteRepository?,
    /** Gets what an answer changed, because other pages can show the same items. It must return at once. */
    private val onHeartsSaved: (sourceId: String, FavoriteChanges) -> Unit,
) {
    /** For items that [provider] sent just now: their hearts are saved first. [requestedAtEpochMillis] is a time before the request. */
    suspend fun ofAnswer(
        sourceId: String, provider: MediaProvider, received: Map<FavoriteKind, List<ServerHeart>>, requestedAtEpochMillis: Long,
    ): FavoriteChanges {
        val hearts = received.thatCanBeShown(provider)
        if (favorites == null || hearts.isEmpty()) return FavoriteChanges.None
        var shown = FavoriteChanges.None
        val failure = savingHearts(hearts.keys.singleOrNull()) {
            // Saving waits for it, and cannot be cancelled there.
            favorites.awaitSavedHearts()
            saveAndHandOut({ onHeartsSaved(sourceId, it) }) {
                favorites.savePageHearts(sourceId, provider.libraryCatalogKey, hearts, requestedAtEpochMillis).also { shown = it.shown }.changes
            }
        }
        return if (failure == null) shown else FavoriteChanges.None
    }

    /** For items from a saved copy, whose hearts are of unknown age. Without a [provider] nobody knows what the server has. */
    suspend fun ofCopies(
        sourceId: String, provider: MediaProvider?, received: Map<FavoriteKind, List<ServerHeart>>,
    ): FavoriteChanges {
        if (favorites == null) return FavoriteChanges.None
        val shown = mutableMapOf<FavoriteKind, Map<String, String?>>()
        received.thatCanBeShown(provider).forEach { (kind, hearts) ->
            toShow(favorites, sourceId, kind, hearts)?.let { shown[kind] = it }
        }
        return FavoriteChanges(shown)
    }

    /** Null when they cannot be read. */
    private suspend fun toShow(storage: FavoriteRepository, sourceId: String, kind: FavoriteKind, hearts: List<ServerHeart>) =
        requestOr(onFailure = {
            NaviampLog.warn(
                "favorite.readFailed", "kind" to NaviampLogField.EnumName(kind),
                "code" to NaviampLogField.Code(NaviampDiagnosticCode.FavoriteReadFailed), throwable = it,
            )
            null
        }) { storage.heartsToShow(sourceId, kind, hearts) }
}

private fun Map<FavoriteKind, List<ServerHeart>>.thatCanBeShown(provider: MediaProvider?) =
    filter { (kind, hearts) -> hearts.isNotEmpty() && provider?.hasFavorites(kind) != false }

private fun MediaProvider.hasFavorites(kind: FavoriteKind): Boolean = when (kind) {
    FavoriteKind.Artist -> capabilities.supportsArtistFavorites
    FavoriteKind.Album -> capabilities.supportsAlbumFavorites
    FavoriteKind.Track -> capabilities.supportsTrackFavorites
}
