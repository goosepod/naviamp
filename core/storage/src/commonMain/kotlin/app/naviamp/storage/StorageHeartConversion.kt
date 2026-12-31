package app.naviamp.storage

import app.naviamp.domain.library.FavoriteKind
import kotlin.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The dates of a server's favorites, as the copies say that earlier versions kept with albums, artists and tracks. */
internal class CopiedHearts(val datesById: Map<FavoriteKind, Map<String, String>>)

/**
 * Reads the copies. The one written last decides, also when it says "not a favorite". But a download, and tracks played,
 * queued or kept offline, can only add a heart; the latter only for a track that neither the library nor a download has.
 *
 * It opens no transaction, because on Android every transaction takes the write lock and this takes long. So whatever
 * deletes a copy calls [convertHearts] first, and then [saveCopiedHearts] ignores what was read here.
 */
internal fun NaviampStorageQueries.readCopiedHearts(sourceId: String) = CopiedHearts(
    mapOf(
        FavoriteKind.Album to hearts(copiedAlbumHearts(sourceId)),
        FavoriteKind.Artist to hearts(copiedArtistHearts(sourceId)),
        FavoriteKind.Track to trackHearts(sourceId),
    ),
)

/**
 * Fills `favorite_item` with a server's [copies], once. What the app has changed since the upgrade counts more than they
 * do, and a change that was not sent yet decides last. Does nothing when the server is converted already or deleted.
 *
 * Call it in a transaction that has the write lock, so that no half of the hearts is ever saved.
 */
internal fun NaviampStorageQueries.saveCopiedHearts(sourceId: String, copies: CopiedHearts, nowEpochMillis: Long) {
    val conversion = heartConversion(sourceId) ?: return
    val removed = conversion.removedHearts()
    copies.datesById.forEach { (kind, datesById) ->
        // A row that is there already is newer: an earlier try failed, and the app went on without the copies.
        val stored = selectAllFavoriteItems(sourceId, kind.stored).executeAsList().mapTo(mutableSetOf()) { it.remote_id }
        val added = datesById.filterKeys { it !in stored && RemovedHeart(kind, it) !in removed }.toMutableMap()
        selectPendingFavorites(sourceId, kind.pendingAction).executeAsList().associateBy { it.entity_id }.forEach { (id, change) ->
            when {
                change.bool_value == 0L -> {
                    added -= id
                    if (id in stored) deleteFavoriteItem(sourceId, kind.stored, id)
                }
                id !in stored && id !in added -> added[id] = change.created_at_epoch_millis.toIsoTime()
            }
        }
        added.forEach { (id, date) -> insertFavoriteItem(Favorite_item(sourceId, kind.stored, id, date, NeverChecked, null)) }
    }
    updateStorageConversion(DoneState, null, nowEpochMillis, HeartConversionName, sourceId)
}

/**
 * Converts a server's hearts now, if that is still to be done. Everything that deletes what can hold the only copy of
 * one calls this first. It may be called in a transaction that has the write lock.
 */
internal fun NaviampStorageQueries.convertHearts(sourceId: String, nowEpochMillis: Long) {
    if (heartsAreConverted(sourceId)) return
    transaction {
        takeWriteLock()
        saveCopiedHearts(sourceId, readCopiedHearts(sourceId), nowEpochMillis)
    }
}

internal fun NaviampStorageQueries.heartsAreConverted(sourceId: String): Boolean = heartConversion(sourceId) == null

/**
 * Keeps the last word of a change that was sent, and whose row goes, while the server's hearts are not converted.
 * Call it in a transaction that has the write lock.
 */
internal fun NaviampStorageQueries.keepSentHeart(kind: FavoriteKind, sent: Pending_provider_action, nowEpochMillis: Long) {
    if (heartsAreConverted(sent.source_id)) return
    when (sent.bool_value) {
        null -> return
        0L -> {
            deleteFavoriteItem(sent.source_id, kind.stored, sent.entity_id)
            keepHeartRemoved(sent.source_id, kind, sent.entity_id, nowEpochMillis)
        }
        else -> if (selectFavoriteItems(sent.source_id, kind.stored, listOf(sent.entity_id)).executeAsOneOrNull() == null) {
            insertFavoriteItem(
                Favorite_item(sent.source_id, kind.stored, sent.entity_id, sent.created_at_epoch_millis.toIsoTime(), NeverChecked, null),
            )
        }
    }
}

/** Remembers a removal while the server's hearts are not converted, which happens only after a failure. */
internal fun NaviampStorageQueries.keepHeartRemoved(sourceId: String, kind: FavoriteKind, id: String, nowEpochMillis: Long) {
    val conversion = heartConversion(sourceId) ?: return
    val removed = conversion.removedHearts() + RemovedHeart(kind, id)
    updateStorageConversion(
        conversion.state, ConversionJson.encodeToString(removed.map { it.text }), nowEpochMillis, HeartConversionName, sourceId,
    )
}

/** Null when nothing is left to convert. */
private fun NaviampStorageQueries.heartConversion(sourceId: String): SelectStorageConversion? =
    selectStorageConversion(HeartConversionName, sourceId).executeAsOneOrNull()?.takeIf { it.state != DoneState }

private data class RemovedHeart(val text: String) {
    constructor(kind: FavoriteKind, id: String) : this("${kind.stored}:$id")
}

private fun SelectStorageConversion.removedHearts(): Set<RemovedHeart> =
    cursor?.let { ConversionJson.decodeFromString<List<String>>(it) }.orEmpty().mapTo(mutableSetOf(), ::RemovedHeart)

/** What a copy says of one item: null is "not a favorite", and a blank or placeholder date is one of unknown date. */
private class HeartCopy(val id: String, val favoritedAt: String?, val savedAtEpochMillis: Long)

/** The dates of the items that are favorites by the copy written last. Of two written together, the favorite counts. */
private fun hearts(copies: List<HeartCopy>): Map<String, String> {
    val newest = mutableMapOf<String, HeartCopy>()
    copies.forEach { copy ->
        val other = newest[copy.id]
        if (other == null || copy.savedAtEpochMillis > other.savedAtEpochMillis ||
            copy.savedAtEpochMillis == other.savedAtEpochMillis && other.favoritedAt == null
        ) {
            newest[copy.id] = copy
        }
    }
    return newest.values.mapNotNull { copy ->
        copy.favoritedAt?.let { copy.id to (it.realFavoriteDate() ?: copy.savedAtEpochMillis.toIsoTime()) }
    }.toMap()
}

/** From every folder selection that is still saved, because a heart does not depend on it. */
private fun NaviampStorageQueries.copiedAlbumHearts(sourceId: String): List<HeartCopy> =
    selectAlbumCatalogSnapshots(sourceId).executeAsList().flatMap { saved ->
        decodedOrNull<List<SavedHeart>>(albumCatalogTextInParts(sourceId, saved.catalog_key).orEmpty()).orEmpty()
            .map { HeartCopy(it.id, it.favoritedAtIso8601, saved.refreshed_at_epoch_millis) }
    }

/** An artist who is no favorite any more can still have the date. */
private fun NaviampStorageQueries.copiedArtistHearts(sourceId: String): List<HeartCopy> =
    selectFavoriteArtistActivities(sourceId).executeAsList().map {
        val favoritedAt = if (it.favorite_active == 1L) it.favorited_at_iso8601.orEmpty() else null
        HeartCopy(it.remote_artist_id, favoritedAt, it.updated_at_epoch_millis)
    }

private fun NaviampStorageQueries.trackHearts(sourceId: String): Map<String, String> {
    val elsewhere = hearts(
        selectPlayedTrackHearts(sourceId) { id, favoritedAt, playedAt -> HeartCopy(id, favoritedAt, playedAt) }.executeAsList() +
            selectQueuedTracksToConvert(sourceId).executeAsList().mapNotNull { savedTrackHeart(it.payload, it.updated_at_epoch_millis) } +
            oldPlaybackSessionHearts(sourceId) +
            selectOfflinePlaylistTracksToConvert(sourceId).executeAsList().mapNotNull { savedTrackHeart(it.payload, it.saved_at_epoch_millis) },
    )
    val known = elsewhere.keys.chunked(TrackIdsPerQuery)
        .flatMapTo(mutableSetOf()) { selectLibraryAndDownloadedTrackIds(sourceId, it).executeAsList() }
    return hearts(selectCopiedTrackHearts(sourceId, ::HeartCopy).executeAsList()) + (elsewhere - known)
}

private fun NaviampStorageQueries.oldPlaybackSessionHearts(sourceId: String): List<HeartCopy> {
    val parts = readStoredParts({ it.payload_part.length }, inTransaction = false) { start, length ->
        selectOldPlaybackSessionPart(start, length, sourceId).executeAsOneOrNull()
    } ?: return emptyList()
    val session = decodedOrNull<SavedSession>(parts.joinToString("") { it.payload_part }) ?: return emptyList()
    return session.tracks.mapNotNull { it.heart(parts.first().updated_at_epoch_millis) }
}

private fun savedTrackHeart(payload: String, savedAtEpochMillis: Long): HeartCopy? =
    decodedOrNull<SavedHeart>(payload)?.heart(savedAtEpochMillis)

/** What is read of a saved album or track. The rest does not matter, also when this version could not read it. */
@Serializable
private class SavedHeart(val id: String, val favoritedAtIso8601: String? = null) {
    /** Null when it is not a favorite, which says nothing here. */
    fun heart(savedAtEpochMillis: Long): HeartCopy? = favoritedAtIso8601?.let { HeartCopy(id, it, savedAtEpochMillis) }
}

@Serializable
private class SavedSession(val tracks: List<SavedHeart> = emptyList())

/** Null when the text is damaged. */
private inline fun <reified T> decodedOrNull(text: String): T? = try {
    ConversionJson.decodeFromString<T>(text)
} catch (_: Exception) {
    null
}

private fun Long.toIsoTime(): String = Instant.fromEpochMilliseconds(this).toString()

private val ConversionJson = Json { ignoreUnknownKeys = true }

internal const val HeartConversionName = "favorites"

/** The query names each twice, and SQLite allows 999 parameters. */
private const val TrackIdsPerQuery = 400
