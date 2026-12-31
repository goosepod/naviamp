package app.naviamp.storage

import app.naviamp.domain.cache.ProviderIdentityMigrationResult
import app.naviamp.domain.queue.PlaybackQueueGroup
import app.naviamp.domain.settings.PlaybackSessionSettings
import app.naviamp.domain.settings.SavedInternetRadioStation
import app.naviamp.domain.settings.SavedTrack
import app.naviamp.domain.settings.migratedProviderIdentities
import kotlinx.serialization.json.Json

/** Executes a provider-declared remote-ID format transition as one shared storage transaction. */
internal class StorageProviderIdentityMigrationStore(
    private val queries: NaviampStorageQueries,
    private val json: Json,
    private val nowEpochMillis: () -> Long,
) {
    fun migrate(
        sourceId: String,
        providerId: String,
        targetVersion: Long,
        transform: (String) -> String,
    ): ProviderIdentityMigrationResult {
        val installedVersion = queries.selectProviderIdentityVersion(sourceId).executeAsOneOrNull() ?: return unchanged()
        if (installedVersion >= targetVersion) return unchanged()

        var transformed = 0
        fun migrate(value: String): String = transform(value).also { if (it != value) transformed++ }
        fun migrateNullable(value: String?): String? = value?.let(::migrate)

        queries.transaction {
            queries.takeWriteLock()
            // Before the library goes, which can hold hearts that are saved nowhere else.
            queries.convertHearts(sourceId, nowEpochMillis())
            // The index is reproducible provider data. Rebuilding it avoids stale duplicates and
            // makes no assumptions about future additions to its denormalized rows.
            queries.clearArtistPopularTracksForSource(sourceId)
            queries.clearLibraryForSource(sourceId)
            queries.clearLibraryAlbumsForSource(sourceId)
            queries.clearLibraryArtistsForSource(sourceId)
            queries.clearLibraryCatalogStatesForSource(sourceId)
            queries.resetMediaSourceLibraryScan(sourceId)
            queries.clearAlbumCatalogSnapshotsForSource(sourceId)

            migrateFavoriteItems(sourceId, ::migrate)
            migrateFavoriteArtistActivities(sourceId, ::migrate)
            migratePlaybackProfiles(sourceId, ::migrate)

            val cachedAudioRows = queries.selectCachedAudioTrackIdsForIdentityMigration(sourceId).executeAsList()
            val cachedAudioKeys = cachedAudioRows.map { it.remote_track_id to it.quality_key }.toSet()
            cachedAudioRows.forEach { row ->
                val migratedTrackId = migrate(row.remote_track_id)
                if (migratedTrackId != row.remote_track_id && migratedTrackId to row.quality_key in cachedAudioKeys) {
                    queries.deleteCachedAudio(sourceId, row.remote_track_id, row.quality_key)
                } else {
                    queries.updateCachedAudioTrackId(migratedTrackId, sourceId, row.remote_track_id, row.quality_key)
                }
            }

            val downloadedAudioRows = queries.selectDownloadedAudio(sourceId).executeAsList()
            val downloadedAudioKeys = downloadedAudioRows.map { it.remote_track_id to it.quality_key }.toSet()
            downloadedAudioRows.forEach { row ->
                val migratedTrackId = migrate(row.remote_track_id)
                if (migratedTrackId != row.remote_track_id && migratedTrackId to row.quality_key in downloadedAudioKeys) {
                    // The canonical row is already owned. Retire only the stale database ownership;
                    // physical-file cleanup requires a separately verified native operation.
                    queries.deleteDownloadedAudio(sourceId, row.remote_track_id, row.quality_key)
                } else {
                    queries.updateDownloadedAudioIdentity(
                        remote_track_id = migratedTrackId,
                        artist_id = migrateNullable(row.artist_id),
                        album_id = migrateNullable(row.album_id),
                        cover_art_id = migrateNullable(row.cover_art_id),
                        disc_cover_art_id = migrateNullable(row.disc_cover_art_id),
                        source_id = sourceId,
                        remote_track_id_ = row.remote_track_id,
                        quality_key = row.quality_key,
                    )
                }
            }

            migrateKeepDownloaded(sourceId, ::migrate)
            migrateOfflinePlaylists(sourceId, ::migrate)

            queries.selectManagedKeepDownloadedTrackIdsForIdentityMigration(sourceId).executeAsList().forEach { oldId ->
                queries.updateManagedKeepDownloadedTrackId(migrate(oldId), sourceId, oldId)
            }
            queries.selectWaveformTrackIdsForIdentityMigration(sourceId).executeAsList().forEach { row ->
                queries.updateWaveformTrackId(migrate(row.remote_track_id), sourceId, row.remote_track_id, row.quality_key)
            }
            queries.selectLyricsTrackIdsForIdentityMigration(sourceId).executeAsList().forEach { oldId ->
                queries.updateLyricsTrackId(migrate(oldId), sourceId, oldId)
            }
            queries.selectOnlineLyricsTrackIdsForIdentityMigration(sourceId).executeAsList().forEach { oldId ->
                queries.updateOnlineLyricsTrackId(migrate(oldId), sourceId, oldId)
            }
            queries.selectLyricsOffsetTrackIdsForIdentityMigration(sourceId).executeAsList().forEach { oldId ->
                queries.updateLyricsOffsetTrackId(migrate(oldId), sourceId, oldId)
            }
            queries.selectSidecarStatusTrackIdsForIdentityMigration(sourceId).executeAsList().forEach { row ->
                queries.updateSidecarStatusTrackId(
                    migrate(row.remote_track_id),
                    sourceId,
                    row.remote_track_id,
                    row.quality_key,
                    row.sidecar_type,
                )
            }

            migratePlaybackSession(sourceId, ::migrate)

            queries.selectPlaybackHistoryForIdentityMigration(sourceId).executeAsList().forEach { row ->
                queries.updatePlaybackHistoryIdentity(
                    remote_track_id = migrate(row.remote_track_id),
                    artist_id = migrateNullable(row.artist_id),
                    album_id = migrateNullable(row.album_id),
                    cover_art_id = migrateNullable(row.cover_art_id),
                    disc_cover_art_id = migrateNullable(row.disc_cover_art_id),
                    source_id = sourceId,
                    remote_track_id_ = row.remote_track_id,
                    played_at_epoch_millis = row.played_at_epoch_millis,
                )
            }
            queries.selectPendingProviderActionsForIdentityMigration(sourceId).executeAsList().forEach { row ->
                queries.updatePendingProviderActionEntityId(migrate(row.entity_id), row.id)
            }

            // Response bodies and image URLs can contain IDs in provider-defined structures. They
            // are disposable caches, so invalidation is safer than incomplete JSON rewriting.
            queries.deleteResponsesForProviderIdentityMigration(providerId = providerId, sourceId = sourceId)
            queries.clearImages()
            queries.markProviderIdentityVersion(targetVersion, sourceId)
        }

        return ProviderIdentityMigrationResult(
            migrated = true,
            transformedReferences = transformed,
            libraryIndexInvalidated = true,
            providerResponsesInvalidated = true,
            artworkInvalidated = true,
        )
    }

    private fun migrateKeepDownloaded(sourceId: String, migrate: (String) -> String) {
        data class PolicySnapshot(
            val kind: String,
            val id: String,
            val name: String,
            val removeUnneededFiles: Long,
            val artistAlbumScope: String,
            val updatedAt: Long,
            val trackIds: List<String>,
        )

        val policies = queries.selectKeepDownloadedPolicies(sourceId).executeAsList().map { row ->
            PolicySnapshot(
                kind = row.collection_kind,
                id = row.collection_id,
                name = row.name,
                removeUnneededFiles = row.remove_unneeded_files,
                artistAlbumScope = row.artist_album_scope,
                updatedAt = row.updated_at_epoch_millis,
                trackIds = queries.selectKeepDownloadedTrackIds(sourceId, row.collection_kind, row.collection_id).executeAsList(),
            )
        }
        policies.forEach { row -> queries.deleteKeepDownloadedPolicy(sourceId, row.kind, row.id) }
        policies.forEach { row ->
            val migratedId = migrate(row.id)
            queries.saveKeepDownloadedPolicy(
                Keep_downloaded_collection(
                    source_id = sourceId,
                    collection_kind = row.kind,
                    collection_id = migratedId,
                    name = row.name,
                    remove_unneeded_files = row.removeUnneededFiles,
                    artist_album_scope = row.artistAlbumScope,
                    updated_at_epoch_millis = row.updatedAt,
                ),
            )
            row.trackIds.forEach { trackId ->
                queries.insertKeepDownloadedCollectionTrack(sourceId, row.kind, migratedId, migrate(trackId))
            }
        }
    }

    private fun migrateOfflinePlaylists(sourceId: String, migrate: (String) -> String) {
        val store = StorageKeepDownloadedStore(queries) { 0L }
        val ids = queries.selectOfflinePlaylists(sourceId).executeAsList().map { it.playlist_id }
        val snapshots = ids.mapNotNull { id -> runCatching { store.offlinePlaylist(sourceId, id) }.getOrNull() }
        ids.forEach { store.deleteOfflinePlaylist(sourceId, it) }
        snapshots.forEach { snapshot ->
            store.saveOfflinePlaylist(snapshot.copy(
                playlist = snapshot.playlist.copy(
                    id = migrate(snapshot.playlist.id),
                    coverArtId = snapshot.playlist.coverArtId?.let(migrate),
                ),
                tracks = snapshot.tracks.map { SavedTrack.fromTrack(it).migratedProviderIdentities(migrate).toTrack() },
            ))
        }
    }

    private fun migratePlaybackSession(sourceId: String, migrate: (String) -> String) {
        queries.selectPlaybackSessionQueueForIdentityMigration(sourceId).executeAsList().forEach { row ->
            val track = runCatching { json.decodeFromString<SavedTrack>(row.payload) }.getOrNull() ?: return@forEach
            val migrated = track.migratedProviderIdentities(migrate)
            queries.updatePlaybackSessionQueueIdentity(
                remote_track_id = migrated.id,
                payload = json.encodeToString(migrated),
                source_id = sourceId,
                queue_index = row.queue_index,
            )
        }
        queries.selectPlaybackSessionState(sourceId).executeAsOneOrNull()?.let { state ->
            val groups = state.queue_groups_payload?.let { payload ->
                runCatching { json.decodeFromString<List<PlaybackQueueGroup>>(payload) }.getOrNull()
            }
            val radio = state.internet_radio_payload?.let { payload ->
                runCatching { json.decodeFromString<SavedInternetRadioStation>(payload) }.getOrNull()
            }
            if (groups != null || radio != null) {
                queries.updatePlaybackSessionStateIdentityPayloads(
                    queue_groups_payload = groups?.map { it.migratedProviderIdentities(migrate) }
                        ?.let { json.encodeToString(it) }
                        ?: state.queue_groups_payload,
                    internet_radio_payload = radio?.migratedProviderIdentities(migrate)
                        ?.let { json.encodeToString(it) }
                        ?: state.internet_radio_payload,
                    source_id = sourceId,
                )
            }
        }
        val legacy = queries.selectPlaybackSession(sourceId).executeAsOneOrNull() ?: return
        val session = runCatching { json.decodeFromString<PlaybackSessionSettings>(legacy) }.getOrNull() ?: return
        queries.updateLegacyPlaybackSessionPayload(
            json.encodeToString(session.migratedProviderIdentities(migrate)),
            sourceId,
        )
    }

    private fun migrateFavoriteItems(sourceId: String, migrate: (String) -> String) {
        val hearts = queries.selectFavoriteItemsForIdentityMigration(sourceId).executeAsList()
        queries.deleteFavoriteItemsForIdentityMigration(sourceId)
        // Two old IDs can become the same one; the heart that a server confirmed last is kept.
        hearts.sortedWith(compareBy({ it.last_verified_at_epoch_millis }, { it.favorited_at_iso8601 }))
            .map { it.copy(remote_id = migrate(it.remote_id)) }
            .associateBy { it.kind to it.remote_id }
            .values.forEach(queries::insertFavoriteItem)
    }

    private fun migrateFavoriteArtistActivities(sourceId: String, migrate: (String) -> String) {
        val activities = queries.selectFavoriteArtistActivities(sourceId).executeAsList()
            .sortedBy { it.updated_at_epoch_millis }
        queries.deleteFavoriteArtistActivitiesForIdentityMigration(sourceId)
        activities.forEach { row ->
            queries.upsertFavoriteArtistActivity(
                source_id = sourceId,
                remote_artist_id = migrate(row.remote_artist_id),
                artist_name = row.artist_name,
                favorited_at_iso8601 = row.favorited_at_iso8601,
                favorite_active = row.favorite_active,
                last_radio_played_at_iso8601 = row.last_radio_played_at_iso8601,
                updated_at_epoch_millis = row.updated_at_epoch_millis,
            )
        }
    }

    private fun migratePlaybackProfiles(sourceId: String, migrate: (String) -> String) {
        val profiles = queries.selectPlaybackProfilesForIdentityMigration(sourceId).executeAsList()
            .sortedBy { it.updated_at_epoch_millis }
        queries.deletePlaybackProfilesForIdentityMigration(sourceId)
        profiles.forEach { row ->
            queries.upsertPlaybackProfile(
                source_id = sourceId,
                target_type = row.target_type,
                target_id = migrate(row.target_id),
                transition_mode = row.transition_mode,
                crossfade_duration_seconds = row.crossfade_duration_seconds,
                replay_gain_mode = row.replay_gain_mode,
                updated_at_epoch_millis = row.updated_at_epoch_millis,
            )
        }
    }

    private fun unchanged() = ProviderIdentityMigrationResult(migrated = false)
}
