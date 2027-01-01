package app.naviamp.storage

import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.provider.PendingActionAlbumFavorite
import app.naviamp.domain.provider.PendingActionArtistFavorite
import app.naviamp.domain.provider.PendingActionTrackFavorite
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * When each heart was last changed or sent here since the app started. A server answer that was asked for earlier may
 * not know that change. One per database, shared by the stores and safe on any thread.
 */
class StorageFavoriteChangeTimes(private val nowEpochMillis: () -> Long) {
    private val times = MutableStateFlow(emptyMap<Item, Long>())

    internal fun note(sourceId: String, kind: FavoriteKind, id: String) {
        val now = nowEpochMillis()
        times.update { it + (Item(sourceId, kind, id) to now) }
    }

    /** A change in the same millisecond counts as later. */
    internal fun isChangedSince(sourceId: String, kind: FavoriteKind, id: String, epochMillis: Long): Boolean =
        times.value[Item(sourceId, kind, id)].let { it != null && it >= epochMillis }

    private data class Item(val sourceId: String, val kind: FavoriteKind, val id: String)
}

/** The type of the unsent change of such a heart. */
internal val FavoriteKind.pendingAction: String
    get() = when (this) {
        FavoriteKind.Artist -> PendingActionArtistFavorite
        FavoriteKind.Album -> PendingActionAlbumFavorite
        FavoriteKind.Track -> PendingActionTrackFavorite
    }
