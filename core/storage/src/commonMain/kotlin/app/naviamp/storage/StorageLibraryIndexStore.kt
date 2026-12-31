package app.naviamp.storage

import app.naviamp.domain.library.AlbumCatalogSnapshot
import app.naviamp.domain.library.AlbumCatalogScope
import app.naviamp.domain.library.AlbumCatalogRepository
import app.naviamp.domain.Album
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import app.naviamp.domain.AudioInfo
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.resolvedArtistCredits
import app.naviamp.domain.cache.LibraryAlbumYear
import app.naviamp.domain.cache.LibraryIndexStats
import app.naviamp.domain.cache.LibrarySnapshot
import app.naviamp.domain.cache.LocalLibraryIndexRepository
import app.naviamp.domain.media.ArtistDiscographyAppearances
import app.naviamp.domain.library.GenreOntologyGenre
import app.naviamp.domain.library.GenreOntologyParentRelation
import app.naviamp.domain.library.LibraryGenreInventoryItem
import app.naviamp.domain.library.LibraryGenreMatchKind
import app.naviamp.domain.library.LibraryGenreOntologyProjection
import app.naviamp.domain.library.LibraryListKind
import app.naviamp.domain.library.matchLibraryGenres
import app.naviamp.domain.library.projectLibraryGenreOntology
import app.naviamp.domain.library.smartPlaylistGenreCatalog
import app.naviamp.domain.popular.ArtistPopularTrackCandidate
import app.naviamp.domain.popular.ArtistPopularTrackMatch
import kotlinx.serialization.json.Json

class StorageLibraryIndexStore(
    private val queries: NaviampStorageQueries,
    private val mediaSources: StorageMediaSourceStore,
    private val nowMillis: () -> Long,
) : LocalLibraryIndexRepository {
    private val recentPlayback = StoragePlaybackHistoryStore(queries)
    override val albumCatalog = object : AlbumCatalogRepository {
        override fun readAlbumCatalog(scope: AlbumCatalogScope): AlbumCatalogSnapshot? =
            queries.readAlbumCatalog(scope.sourceId, scope.catalogKey)

        override fun replaceAlbumCatalog(scope: AlbumCatalogScope, snapshot: AlbumCatalogSnapshot) {
            val payload = AlbumCatalogJson.encodeToString(kotlinx.serialization.builtins.ListSerializer(Album.serializer()), snapshot.albums)
            queries.replaceAlbumCatalogSnapshot(scope.sourceId, scope.catalogKey, payload, snapshot.refreshedAtEpochMillis)
        }
    }

    override fun mediaSource(sourceId: String) =
        mediaSources.mediaSource(sourceId)

    override fun markLibraryScanChecked(sourceId: String, signature: String) {
        mediaSources.markLibraryScanChecked(sourceId, signature)
    }

    override fun markLibrarySyncStarted(sourceId: String) {
        mediaSources.markLibrarySyncStarted(sourceId)
    }

    override fun markLibrarySyncCompleted(sourceId: String) {
        mediaSources.markLibrarySyncCompleted(sourceId)
    }

    override fun upsertLibraryArtists(sourceId: String, artists: List<Artist>) {
        val now = nowMillis()
        queries.transaction {
            artists.forEach { artist ->
                val row = artist.toLibraryRow(sourceId, inList = false, now)
                val updated = queries.updateLibraryArtist(
                    row.name, row.search_name, row.updated_at_epoch_millis, row.source_id, row.remote_artist_id,
                ).value
                if (updated == 0L) queries.insertLibraryArtist(row)
            }
        }
    }

    override fun replaceLibraryArtists(sourceId: String, artists: List<Artist>) {
        val retained = artists.mapTo(hashSetOf()) { it.id.value }
        queries.transaction {
            queries.takeWriteLock()
            queries.selectLibraryArtistIds(sourceId).executeAsList()
                .filterNot { it in retained }.forEach { queries.deleteLibraryArtist(sourceId, it) }
            upsertLibraryArtists(sourceId, artists)
            // Those that are gone may have been in the saved list.
            queries.countLibraryCatalogAgain(sourceId, LibraryListKind.Artists.stored)
        }
    }

    override fun upsertLibraryAlbums(sourceId: String, albums: List<Album>) {
        val now = nowMillis()
        queries.transaction {
            albums.forEach { album ->
                val row = album.toLibraryRow(sourceId, inList = false, now)
                val updated = queries.updateLibraryAlbum(
                    title = row.title,
                    artistName = row.artist_name,
                    searchTitle = row.search_title,
                    searchArtistName = row.search_artist_name,
                    coverArtId = row.cover_art_id,
                    releaseYear = row.release_year,
                    originalReleaseYear = row.original_release_year,
                    updatedAtEpochMillis = row.updated_at_epoch_millis,
                    sourceId = row.source_id,
                    id = row.remote_album_id,
                ).value
                if (updated == 0L) queries.insertLibraryAlbum(row)
            }
        }
    }

    override fun pruneLibraryTracks(sourceId: String, retainedIds: Set<TrackId>) {
        val retained = retainedIds.mapTo(hashSetOf()) { it.value }
        queries.transaction {
            queries.takeWriteLock()
            queries.convertHearts(sourceId, nowMillis())
            queries.selectLibraryTrackIdsForSync(sourceId).executeAsList()
                .filterNot { it in retained }.forEach { queries.deleteLibraryTrackForSync(sourceId, it) }
        }
    }

    override fun upsertLibraryTracks(sourceId: String, tracks: List<Track>) {
        val now = nowMillis()
        queries.transaction {
            tracks.forEach { track ->
                queries.clearLibraryTrackArtistCredits(sourceId, track.id.value)
                val row = Library_track(
                    source_id = sourceId,
                    remote_track_id = track.id.value,
                    remote_album_id = track.albumId?.value,
                    remote_artist_id = track.artistId?.value,
                    title = track.title,
                    artist_name = track.artistName,
                    album_title = track.albumTitle,
                    genre_names = track.genres.joinToString(GenreNameSeparator),
                    music_folder_id = track.musicFolderId,
                    album_release_year = track.albumReleaseYear?.toLong(),
                    original_release_year = track.originalReleaseYear?.toLong(),
                    disc_number = track.discNumber?.toLong(),
                    track_number = track.trackNumber?.toLong(),
                    disc_title = track.discTitle,
                    disc_cover_art_id = track.discCoverArtId,
                    search_title = track.title.searchText(),
                    search_artist_name = track.artistName.searchText(),
                    search_album_title = track.albumTitle?.searchText(),
                    duration_seconds = track.durationSeconds?.toLong(),
                    cover_art_id = track.coverArtId,
                    audio_codec = track.audioInfo?.codec,
                    audio_bitrate_kbps = track.audioInfo?.bitrateKbps?.toLong(),
                    audio_content_type = track.audioInfo?.contentType,
                    audio_bit_depth = track.audioInfo?.bitDepth?.toLong(),
                    audio_sampling_rate_hz = track.audioInfo?.samplingRateHz?.toLong(),
                    favorited_at_iso8601 = track.favoritedAtIso8601,
                    user_rating = track.userRating?.toLong(),
                    play_count = track.playCount?.toLong(),
                    last_played_at_iso8601 = track.lastPlayedAtIso8601,
                    updated_at_epoch_millis = now,
                    audio_size_bytes = track.audioInfo?.sizeBytes,
                )
                val updated = queries.updateLibraryTrack(
                    remote_album_id = row.remote_album_id,
                    remote_artist_id = row.remote_artist_id,
                    title = row.title,
                    artist_name = row.artist_name,
                    album_title = row.album_title,
                    genre_names = row.genre_names,
                    music_folder_id = row.music_folder_id,
                    album_release_year = row.album_release_year,
                    original_release_year = row.original_release_year,
                    disc_number = row.disc_number,
                    track_number = row.track_number,
                    disc_title = row.disc_title,
                    disc_cover_art_id = row.disc_cover_art_id,
                    search_title = row.search_title,
                    search_artist_name = row.search_artist_name,
                    search_album_title = row.search_album_title,
                    duration_seconds = row.duration_seconds,
                    cover_art_id = row.cover_art_id,
                    audio_codec = row.audio_codec,
                    audio_bitrate_kbps = row.audio_bitrate_kbps,
                    audio_content_type = row.audio_content_type,
                    audio_bit_depth = row.audio_bit_depth,
                    audio_sampling_rate_hz = row.audio_sampling_rate_hz,
                    favorited_at_iso8601 = row.favorited_at_iso8601,
                    user_rating = row.user_rating,
                    play_count = row.play_count,
                    last_played_at_iso8601 = row.last_played_at_iso8601,
                    updated_at_epoch_millis = row.updated_at_epoch_millis,
                    audio_size_bytes = row.audio_size_bytes,
                    source_id = row.source_id,
                    remote_track_id = row.remote_track_id,
                ).value
                if (updated == 0L) queries.insertLibraryTrack(row)
                track.resolvedArtistCredits()
                    .mapNotNull { credit -> credit.id?.let { id -> id to credit.name } }
                    .distinctBy { (id, _) -> id }
                    .forEach { (artistId, artistName) ->
                        queries.upsertLibraryTrackArtistCredit(
                            source_id = sourceId,
                            remote_track_id = track.id.value,
                            remote_artist_id = artistId.value,
                            artist_name = artistName,
                        )
                    }
            }
        }
    }

    override fun artistDiscographyAppearances(
        sourceId: String,
        artistId: ArtistId,
        primaryAlbumIds: Set<AlbumId>,
        limit: Long,
    ): ArtistDiscographyAppearances {
        val tracks = queries.selectLibraryTracksCreditedToArtist(sourceId, artistId.value, primaryAlbumIds.map { it.value }, limit + 1)
            .executeAsList()
            .map { it.toTrack() }
            .filter { track -> track.albumId == null || track.albumId !in primaryAlbumIds }
            .distinctBy(Track::id)
        val albums = tracks.mapNotNull(Track::albumId)
            .filterNot(primaryAlbumIds::contains)
            .distinct()
            .mapNotNull { albumId ->
                queries.selectLibraryAlbumById(sourceId, albumId.value).executeAsOneOrNull()?.let { row ->
                    Album(
                        id = AlbumId(row.remote_album_id),
                        title = row.title,
                        artistName = row.artist_name,
                        coverArtId = row.cover_art_id,
                        recentlyAddedAtIso8601 = null,
                        releaseYear = row.release_year?.toInt(),
                        originalReleaseYear = row.original_release_year?.toInt(),
                    )
                }
            }
        return ArtistDiscographyAppearances(albums = albums, tracks = tracks.take(limit.toInt()), truncated = tracks.size > limit)
    }

    override fun replaceLibraryGenreInventory(sourceId: String, genres: List<app.naviamp.domain.Genre>) {
        val ontologyGenres = ontologyGenres()
        val sourceGenresByNormalizedName = genres.associateBy { app.naviamp.domain.library.normalizeGenreName(it.name) }
        val inventory = matchLibraryGenres(genres.map { it.name }, ontologyGenres).map { item ->
            val genre = sourceGenresByNormalizedName[item.normalizedName]
            item.copy(albumCount = genre?.albumCount, trackCount = genre?.trackCount)
        }
        val ontologySha = queries.selectGenreOntologyMetadata().executeAsOneOrNull()?.payload_sha256.orEmpty()
        queries.transaction {
            queries.clearLibraryGenreInventoryForSource(sourceId)
            inventory.forEach { item ->
                queries.insertLibraryGenreInventoryItem(
                    source_id = sourceId,
                    source_name = item.sourceName,
                    normalized_name = item.normalizedName,
                    matched_genre_id = item.matchedGenreId,
                    match_kind = item.matchKind.name,
                )
                queries.upsertLibraryGenreInventoryCount(
                    source_id = sourceId,
                    normalized_name = item.normalizedName,
                    album_count = item.albumCount?.toLong(),
                    track_count = item.trackCount?.toLong(),
                )
            }
            queries.upsertLibraryGenreInventoryMetadata(
                source_id = sourceId,
                ontology_payload_sha256 = ontologySha,
                updated_at_epoch_millis = nowMillis(),
            )
        }
    }

    override fun libraryGenreInventory(sourceId: String): List<LibraryGenreInventoryItem> {
        rematchLibraryGenresWhenOntologyChanged(sourceId)
        return storedLibraryGenreInventory(sourceId)
    }

    override fun libraryGenreOntologyProjection(sourceId: String): LibraryGenreOntologyProjection =
        projectLibraryGenreOntology(
            inventory = libraryGenreInventory(sourceId),
            ontologyGenres = ontologyGenres(),
            parentRelations = queries.selectGenreOntologyRelations().executeAsList()
                .filter { it.relation_type == "subgenre" }
                .map { GenreOntologyParentRelation(it.source_genre_id, it.target_genre_id) },
        )

    override fun genreOntologyNames(): List<String> =
        queries.selectGenreOntologyGenres().executeAsList().map { it.canonical_name }

    override fun smartPlaylistGenreCatalog(sourceId: String) =
        smartPlaylistGenreCatalog(
            ontologyGenres = ontologyGenres(),
            inventory = libraryGenreInventory(sourceId),
        )

    override fun libraryTracksForSmartPlaylistPreview(sourceId: String): List<Track> =
        queries.selectLibraryTracks(sourceId, Long.MAX_VALUE, 0).executeAsList().map { it.toTrack() }

    override fun librarySnapshot(sourceId: String, limit: Long, offset: Long): LibrarySnapshot =
        LibrarySnapshot(
            artists = queries.selectLibraryArtists(sourceId, limit, offset).executeAsList().map {
                Artist(
                    id = ArtistId(it.remote_artist_id),
                    name = it.name,
                )
            },
            albums = queries.selectLibraryAlbums(sourceId, limit, offset).executeAsList().map {
                Album(
                    id = AlbumId(it.remote_album_id),
                    title = it.title,
                    artistName = it.artist_name,
                    coverArtId = it.cover_art_id,
                    recentlyAddedAtIso8601 = null,
                    releaseYear = it.release_year?.toInt(),
                    originalReleaseYear = it.original_release_year?.toInt(),
                )
            },
            tracks = queries.selectLibraryTracks(sourceId, limit, offset).executeAsList().map {
                it.toTrack()
            },
        )

    override fun searchLibrary(sourceId: String, query: String, limit: Long, offset: Long): LibrarySnapshot {
        val pattern = "%${query.searchText()}%"
        return LibrarySnapshot(
            artists = queries.searchLibraryArtists(sourceId, pattern, limit, offset).executeAsList().map {
                Artist(
                    id = ArtistId(it.remote_artist_id),
                    name = it.name,
                )
            },
            albums = queries.searchLibraryAlbums(sourceId, pattern, pattern, limit, offset).executeAsList().map {
                Album(
                    id = AlbumId(it.remote_album_id),
                    title = it.title,
                    artistName = it.artist_name,
                    coverArtId = it.cover_art_id,
                    recentlyAddedAtIso8601 = null,
                    releaseYear = it.release_year?.toInt(),
                    originalReleaseYear = it.original_release_year?.toInt(),
                )
            },
            tracks = queries.searchLibraryTracks(sourceId, pattern, pattern, pattern, limit, offset).executeAsList().map {
                it.toTrack()
            },
        )
    }

    override fun recentlyPlayedLibraryTracks(sourceId: String, limit: Long): List<Track> =
        recentPlayback.recentlyPlayedTracks(sourceId, limit)

    override fun recordLibraryTrackPlayed(sourceId: String, track: Track, playedAtEpochMillis: Long) =
        recentPlayback.recordPlaybackHistory(sourceId, track, playedAtEpochMillis)

    override fun reconcileFavoriteArtists(
        sourceId: String,
        artists: List<Artist>,
        observedAtIso8601: String,
        complete: Boolean,
    ): List<Artist> {
        val existing = queries.selectFavoriteArtistActivities(sourceId).executeAsList()
            .associateBy { it.remote_artist_id }
        val now = nowMillis()
        queries.transaction {
            if (complete) queries.deactivateFavoriteArtistActivities(now, sourceId)
            artists.forEach { artist ->
                val previous = existing[artist.id.value]
                val favoritedAt = artist.favoritedAtIso8601
                    ?.takeUnless { it == "favorite" }
                    ?: previous?.favorited_at_iso8601
                    ?: observedAtIso8601
                queries.upsertFavoriteArtistActivity(
                    source_id = sourceId,
                    remote_artist_id = artist.id.value,
                    artist_name = artist.name,
                    favorited_at_iso8601 = favoritedAt,
                    favorite_active = 1,
                    last_radio_played_at_iso8601 = previous?.last_radio_played_at_iso8601,
                    updated_at_epoch_millis = now,
                )
            }
        }
        return artists.map { artist ->
            val stored = existing[artist.id.value]
            artist.copy(
                favoritedAtIso8601 = artist.favoritedAtIso8601
                    ?.takeUnless { it == "favorite" }
                    ?: stored?.favorited_at_iso8601
                    ?: observedAtIso8601,
            )
        }
    }

    override fun locallyKnownFavoriteArtists(sourceId: String, limit: Long): List<Artist> =
        queries.selectActiveFavoriteArtistActivities(sourceId, limit)
            .executeAsList()
            .map { row ->
                Artist(
                    id = ArtistId(row.remote_artist_id),
                    name = row.artist_name,
                    favoritedAtIso8601 = row.favorited_at_iso8601,
                )
            }

    override fun favoriteArtistRadioLastPlayed(sourceId: String): Map<ArtistId, String> =
        queries.selectFavoriteArtistActivities(sourceId)
            .executeAsList()
            .mapNotNull { row ->
                row.last_radio_played_at_iso8601?.let { ArtistId(row.remote_artist_id) to it }
            }
            .toMap()

    override fun setArtistFavoriteActivity(
        sourceId: String,
        artist: Artist,
        favorite: Boolean,
        changedAtIso8601: String,
    ) {
        val previous = queries.selectFavoriteArtistActivity(sourceId, artist.id.value).executeAsOneOrNull()
        queries.upsertFavoriteArtistActivity(
            source_id = sourceId,
            remote_artist_id = artist.id.value,
            artist_name = artist.name,
            favorited_at_iso8601 = if (favorite) {
                artist.favoritedAtIso8601?.takeUnless { it == "favorite" }
                    ?: previous?.favorited_at_iso8601
                    ?: changedAtIso8601
            } else {
                null
            },
            favorite_active = if (favorite) 1 else 0,
            last_radio_played_at_iso8601 = previous?.last_radio_played_at_iso8601,
            updated_at_epoch_millis = nowMillis(),
        )
    }

    override fun recordArtistRadioPlayed(
        sourceId: String,
        artist: Artist,
        playedAtIso8601: String,
    ) {
        val previous = queries.selectFavoriteArtistActivity(sourceId, artist.id.value).executeAsOneOrNull()
        queries.upsertFavoriteArtistActivity(
            source_id = sourceId,
            remote_artist_id = artist.id.value,
            artist_name = artist.name,
            favorited_at_iso8601 = previous?.favorited_at_iso8601,
            favorite_active = previous?.favorite_active ?: 0,
            last_radio_played_at_iso8601 = playedAtIso8601,
            updated_at_epoch_millis = nowMillis(),
        )
    }

    override fun recordTrackArtistRadioPlayedIfFavorite(
        sourceId: String,
        artistId: ArtistId,
        artistName: String,
        playedAtIso8601: String,
    ): Boolean {
        val activity = queries.selectFavoriteArtistActivity(sourceId, artistId.value).executeAsOneOrNull()
            ?.takeIf { it.favorite_active == 1L }
            ?: return false
        queries.setFavoriteArtistRadioPlayed(
            artist_name = artistName.ifBlank { activity.artist_name },
            last_radio_played_at_iso8601 = playedAtIso8601,
            updated_at_epoch_millis = nowMillis(),
            source_id = sourceId,
            remote_artist_id = artistId.value,
        )
        return true
    }

    override fun randomLibraryTrackForAlbum(sourceId: String, albumId: AlbumId): Track? =
        queries.selectRandomLibraryTrackForAlbum(sourceId, albumId.value).executeAsOneOrNull()?.toTrack()

    override fun libraryTracksForAlbum(sourceId: String, albumId: AlbumId, limit: Long): List<Track> =
        queries.selectLibraryTracksForAlbum(sourceId, albumId.value, limit).executeAsList().map { it.toTrack() }

    override fun randomLibraryTrackForArtist(sourceId: String, artistId: ArtistId): Track? =
        queries.selectRandomLibraryTrackForArtist(sourceId, artistId.value).executeAsOneOrNull()?.toTrack()

    override fun libraryTracksForArtist(sourceId: String, artistId: ArtistId, limit: Long): List<Track> =
        queries.selectLibraryTracksForArtist(sourceId, artistId.value, limit).executeAsList().map { it.toTrack() }

    override fun libraryTracksForArtistName(sourceId: String, artistName: String, limit: Long): List<Track> =
        queries.selectLibraryTracksForArtistName(sourceId, artistName.searchText(), limit).executeAsList().map { it.toTrack() }

    override fun libraryTracksForAlbumTitle(
        sourceId: String,
        albumTitle: String,
        artistName: String?,
        limit: Long,
    ): List<Track> {
        val searchArtistName = artistName?.searchText()
        val searchAlbumTitle = albumTitle.searchText()
        return if (searchArtistName.isNullOrBlank()) {
            queries.selectLibraryTracksForAlbumTitle(sourceId, searchAlbumTitle, limit)
        } else {
            queries.selectLibraryTracksForAlbumTitleAndArtist(sourceId, searchAlbumTitle, searchArtistName, limit)
        }.executeAsList().map { it.toTrack() }
    }

    override fun artistPopularTracks(sourceId: String, artistId: ArtistId, source: String): List<ArtistPopularTrackMatch> =
        queries.selectArtistPopularTracks(sourceId, artistId.value, source).executeAsList().map { it.toPopularTrackMatch() }

    override fun replaceArtistPopularTracks(
        sourceId: String,
        artistId: ArtistId,
        source: String,
        candidates: List<ArtistPopularTrackCandidate>,
        matchedTracksBySourceTrackId: Map<String, Track>,
        fetchedAtEpochMillis: Long,
    ) {
        queries.transaction {
            upsertLibraryTracks(sourceId, matchedTracksBySourceTrackId.values.toList())
            queries.deleteArtistPopularTracks(sourceId, artistId.value, source)
            candidates.forEach { candidate ->
                queries.upsertArtistPopularTrack(
                    source_id = sourceId,
                    remote_artist_id = artistId.value,
                    popular_source = source,
                    source_track_id = candidate.sourceTrackId,
                    rank = candidate.rank.toLong(),
                    title = candidate.title,
                    album_title = candidate.albumTitle,
                    duration_seconds = candidate.durationSeconds?.toLong(),
                    matched_remote_track_id = matchedTracksBySourceTrackId[candidate.sourceTrackId]?.id?.value,
                    fetched_at_epoch_millis = fetchedAtEpochMillis,
                )
            }
        }
    }

    override fun relatedLibraryTracks(sourceId: String, track: Track, limit: Long): List<Track> {
        val albumTracks = track.albumId?.let { libraryTracksForAlbum(sourceId, it, limit) }.orEmpty()
        val artistLimit = (limit - albumTracks.size).coerceAtLeast(12)
        val artistTracks = track.artistId?.let { libraryTracksForArtist(sourceId, it, artistLimit) }.orEmpty()
        return (albumTracks + artistTracks)
            .asSequence()
            .filterNot { it.id == track.id }
            .distinctBy { it.id }
            .take(limit.toInt())
            .toList()
    }

    override fun libraryIndexStats(sourceId: String): LibraryIndexStats =
        LibraryIndexStats(
            artistCount = queries.libraryArtistCountForSource(sourceId).executeAsOne(),
            albumCount = queries.libraryAlbumCountForSource(sourceId).executeAsOne(),
            trackCount = queries.libraryTrackCountForSource(sourceId).executeAsOne(),
        )

    override fun libraryAlbumYears(sourceId: String): List<LibraryAlbumYear> =
        queries.selectLibraryAlbumYears(sourceId)
            .executeAsList()
            .mapNotNull { row ->
                LibraryAlbumYear(
                    year = row.era_release_year?.toInt() ?: return@mapNotNull null,
                    albumCount = row.album_count,
                )
            }

    override fun clearLibraryData(sourceId: String?) {
        queries.transaction {
            queries.takeWriteLock()
            val sourceIds = sourceId?.let(::listOf) ?: queries.selectServersToConvert(HeartConversionName).executeAsList()
            sourceIds.forEach { queries.convertHearts(it, nowMillis()) }
            if (sourceId == null) {
                queries.clearLibraryGenreInventory()
                queries.clearLibraryGenreInventoryMetadata()
                queries.clearArtistPopularTracks()
                queries.clearLibraryTracks()
                queries.clearAlbumCatalogSnapshots()
                queries.clearLibraryAlbums()
                queries.clearLibraryArtists()
                queries.clearLibraryCatalogStates()
            } else {
                queries.clearLibraryGenreInventoryForSource(sourceId)
                queries.clearLibraryGenreInventoryMetadataForSource(sourceId)
                queries.clearArtistPopularTracksForSource(sourceId)
                queries.clearLibraryForSource(sourceId)
                queries.clearAlbumCatalogSnapshotsForSource(sourceId)
                queries.clearLibraryAlbumsForSource(sourceId)
                queries.clearLibraryArtistsForSource(sourceId)
                queries.clearLibraryCatalogStatesForSource(sourceId)
            }
        }
    }

    private fun ontologyGenres(): List<GenreOntologyGenre> {
        val aliasesByGenreId = queries.selectGenreOntologyAliases().executeAsList()
            .groupBy({ it.genre_id }, { it.alias_name })
        return queries.selectGenreOntologyGenres().executeAsList().map {
            GenreOntologyGenre(
                id = it.genre_id,
                canonicalName = it.canonical_name,
                aliases = aliasesByGenreId[it.genre_id].orEmpty(),
            )
        }
    }

    private fun storedLibraryGenreInventory(sourceId: String): List<LibraryGenreInventoryItem> =
        queries.selectLibraryGenreInventory(sourceId).executeAsList().map {
            LibraryGenreInventoryItem(
                sourceName = it.source_name,
                normalizedName = it.normalized_name,
                matchedGenreId = it.matched_genre_id,
                matchKind = runCatching { LibraryGenreMatchKind.valueOf(it.match_kind) }
                    .getOrDefault(LibraryGenreMatchKind.Unmatched),
                albumCount = it.album_count?.toInt(),
                trackCount = it.track_count?.toInt(),
            )
        }

    private fun rematchLibraryGenresWhenOntologyChanged(sourceId: String) {
        val ontologySha = queries.selectGenreOntologyMetadata().executeAsOneOrNull()?.payload_sha256.orEmpty()
        val inventorySha = queries.selectLibraryGenreInventoryMetadata(sourceId)
            .executeAsOneOrNull()
            ?.ontology_payload_sha256
        if (inventorySha != null && inventorySha != ontologySha) {
            replaceLibraryGenreInventory(
                sourceId = sourceId,
                genres = storedLibraryGenreInventory(sourceId).map {
                    app.naviamp.domain.Genre(it.sourceName, it.albumCount, it.trackCount)
                },
            )
        }
    }

    fun libraryArtistOffsetForLetter(sourceId: String, letter: Char): Long {
        val boundary = letter.librarySearchBoundary()
        return queries.libraryArtistOffsetForLetter(sourceId, boundary).executeAsOne()
    }

    fun libraryAlbumOffsetForLetter(sourceId: String, letter: Char): Long {
        val boundary = letter.librarySearchBoundary()
        return queries.libraryAlbumOffsetForLetter(sourceId, boundary).executeAsOne()
    }
}

private fun Library_track.toTrack(): Track =
    Track(
        id = TrackId(remote_track_id),
        title = title,
        artistId = remote_artist_id?.let { ArtistId(it) },
        artistName = artist_name,
        albumId = remote_album_id?.let { AlbumId(it) },
        albumTitle = album_title,
        albumReleaseYear = album_release_year?.toInt(),
        originalReleaseYear = original_release_year?.toInt(),
        discNumber = disc_number?.toInt(),
        trackNumber = track_number?.toInt(),
        discTitle = disc_title,
        discCoverArtId = disc_cover_art_id,
        durationSeconds = duration_seconds?.toInt(),
        coverArtId = cover_art_id,
        audioInfo = AudioInfo(
            codec = audio_codec,
            bitrateKbps = audio_bitrate_kbps?.toInt(),
            contentType = audio_content_type,
            bitDepth = audio_bit_depth?.toInt(),
            samplingRateHz = audio_sampling_rate_hz?.toInt(),
            sizeBytes = audio_size_bytes,
        ).takeIf {
            it.codec != null ||
                it.bitrateKbps != null ||
                it.contentType != null ||
                it.bitDepth != null ||
                it.samplingRateHz != null
        },
        replayGain = null,
        genres = genre_names.toGenreNames(),
        favoritedAtIso8601 = favorited_at_iso8601,
        userRating = user_rating?.toInt(),
        playCount = play_count?.toInt(),
        lastPlayedAtIso8601 = last_played_at_iso8601,
        musicFolderId = music_folder_id,
    )

private fun SelectArtistPopularTracks.toPopularTrackMatch(): ArtistPopularTrackMatch =
    ArtistPopularTrackMatch(
        candidate = ArtistPopularTrackCandidate(
            source = popular_source,
            sourceTrackId = source_track_id,
            rank = rank.toInt(),
            title = popular_title,
            albumTitle = popular_album_title,
            durationSeconds = popular_duration_seconds?.toInt(),
        ),
        matchedTrack = Track(
            id = TrackId(remote_track_id),
            title = title,
            artistId = remote_artist_id?.let { ArtistId(it) },
            artistName = artist_name,
            albumId = remote_album_id?.let { AlbumId(it) },
            albumTitle = album_title,
            albumReleaseYear = album_release_year?.toInt(),
            originalReleaseYear = original_release_year?.toInt(),
            discNumber = disc_number?.toInt(),
            trackNumber = track_number?.toInt(),
            discTitle = disc_title,
            discCoverArtId = disc_cover_art_id,
            durationSeconds = duration_seconds?.toInt(),
            coverArtId = cover_art_id,
            audioInfo = AudioInfo(
                codec = audio_codec,
                bitrateKbps = audio_bitrate_kbps?.toInt(),
                contentType = audio_content_type,
                bitDepth = audio_bit_depth?.toInt(),
                samplingRateHz = audio_sampling_rate_hz?.toInt(),
            ).takeIf {
                it.codec != null ||
                    it.bitrateKbps != null ||
                    it.contentType != null ||
                    it.bitDepth != null ||
                    it.samplingRateHz != null
            },
            replayGain = null,
            genres = genre_names.toGenreNames(),
            favoritedAtIso8601 = favorited_at_iso8601,
            userRating = user_rating?.toInt(),
            playCount = play_count?.toInt(),
            lastPlayedAtIso8601 = last_played_at_iso8601,
        ),
        fetchedAtEpochMillis = fetched_at_epoch_millis,
    )

internal fun String.searchText(): String =
    lowercase().trim()

private fun Char.librarySearchBoundary(): String =
    if (this == '#') "" else lowercaseChar().toString()

private fun String?.toGenreNames(): List<String> =
    this?.split(GenreNameSeparator)?.filter(String::isNotBlank).orEmpty()

private const val GenreNameSeparator = "\u001F"

/** The album list as earlier versions saved it, or null when there is none for [catalogKey] or it is damaged. */
internal fun NaviampStorageQueries.readAlbumCatalog(sourceId: String, catalogKey: String): AlbumCatalogSnapshot? {
    val parts = albumCatalogParts(sourceId, catalogKey, inTransaction = true) ?: return null
    val albums = try {
        AlbumCatalogJson.decodeFromString<List<Album>>(parts.joinToString("") { it.albums_part })
    } catch (_: Exception) {
        return null
    }
    return AlbumCatalogSnapshot(albums, parts.first().refreshed_at_epoch_millis)
}

/** Read without a transaction; see [readStoredParts]. */
internal fun NaviampStorageQueries.albumCatalogTextInParts(sourceId: String, catalogKey: String): String? =
    albumCatalogParts(sourceId, catalogKey, inTransaction = false)?.joinToString("") { it.albums_part }

private fun NaviampStorageQueries.albumCatalogParts(
    sourceId: String,
    catalogKey: String,
    inTransaction: Boolean,
): List<SelectAlbumCatalogSnapshotPart>? =
    readStoredParts({ it.albums_part.length }, inTransaction) { start, length ->
        selectAlbumCatalogSnapshotPart(start, length, sourceId, catalogKey).executeAsOneOrNull()
    }

private val AlbumCatalogJson = Json { ignoreUnknownKeys = true }
