package app.naviamp.domain.provider

import app.naviamp.domain.library.FavoriteChanges
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.ServerHeart

const val PendingActionSubmitListen = "submit_listen"
const val PendingActionTrackFavorite = "track_favorite"
const val PendingActionArtistFavorite = "artist_favorite"
const val PendingActionAlbumFavorite = "album_favorite"

/** The type of the unsent change of such a heart. */
val FavoriteKind.pendingAction: String
    get() = when (this) {
        FavoriteKind.Artist -> PendingActionArtistFavorite
        FavoriteKind.Album -> PendingActionAlbumFavorite
        FavoriteKind.Track -> PendingActionTrackFavorite
    }

/** The kind of the heart that an unsent change of this type is about; null when it is about none, such as a listen. */
fun favoriteKindOfAction(actionType: String): FavoriteKind? = FavoriteKind.entries.firstOrNull { it.pendingAction == actionType }

/** A change that waits to be sent to the server. */
data class PendingProviderAction(
    val id: Long,
    val sourceId: String,
    val actionType: String,
    val entityId: String,
    val boolValue: Boolean? = null,
    val longValue: Long? = null,
    val createdAtEpochMillis: Long,
    val lastAttemptAtEpochMillis: Long? = null,
    /** How often the server itself refused it. A lost connection or an expired sign-in is no refusal. */
    val refusalCount: Int = 0,
    val firstRefusedAtEpochMillis: Long? = null,
    /** After a refusal: not to be tried again before this. */
    val nextTryAtEpochMillis: Long? = null,
)

interface PendingProviderActionRepository {
    /** Nothing when the server is not saved any more. */
    suspend fun enqueuePendingProviderAction(
        sourceId: String,
        actionType: String,
        entityId: String,
        boolValue: Boolean? = null,
        longValue: Long? = null,
        replaceMatchingEntityAction: Boolean = false,
    )

    /** All of a server's: not tried for longest first, then hearts before listens, then oldest. */
    suspend fun pendingProviderActions(sourceId: String): List<PendingProviderAction>

    /** Null when it is not stored any more, for example because the user has changed the item again. */
    suspend fun pendingProviderAction(id: Long): PendingProviderAction?

    /** It was sent. */
    suspend fun deletePendingProviderAction(id: Long)

    /** The user's newest change of this item reached the server directly. */
    suspend fun deletePendingProviderActions(sourceId: String, actionType: String, entityId: String)

    /**
     * It was not sent: the server agreed already, a newer one of the same item counts, or it was given up. [heart] is what
     * the server has, if known, when it was asked at [requestedAtEpochMillis]; it is saved with the rules of every other
     * answer. Does nothing when the change is not stored any more, for example because the user has changed the item again.
     */
    suspend fun settlePendingProviderAction(id: Long, heart: ServerHeart?, requestedAtEpochMillis: Long): FavoriteChanges

    /** The server could not be asked. This is no refusal. */
    suspend fun postponePendingProviderAction(id: Long)

    suspend fun refusePendingProviderAction(id: Long, nextTryAtEpochMillis: Long)
}
