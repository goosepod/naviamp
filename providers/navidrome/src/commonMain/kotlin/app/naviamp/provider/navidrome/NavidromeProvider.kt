package app.naviamp.provider.navidrome

import app.naviamp.domain.provider.isDiscoveryPreview
import app.naviamp.domain.provider.DiscoveryPreviewTrackPrefix

import app.naviamp.domain.Album
import app.naviamp.domain.AlbumDetails
import app.naviamp.domain.AlbumExplicitStatus
import app.naviamp.domain.AlbumId
import app.naviamp.domain.AlbumInfo
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistCredit
import app.naviamp.domain.ArtistDetails
import app.naviamp.domain.ArtistId
import app.naviamp.domain.ArtistInfo
import app.naviamp.domain.AudioInfo
import app.naviamp.domain.AudioCodec
import app.naviamp.domain.Genre
import app.naviamp.domain.InternetRadioStation
import app.naviamp.domain.LyricAgent
import app.naviamp.domain.LyricCue
import app.naviamp.domain.LyricCueLine
import app.naviamp.domain.LyricLine
import app.naviamp.domain.Lyrics
import app.naviamp.domain.LyricsSource
import app.naviamp.domain.Playlist
import app.naviamp.domain.ProviderId
import app.naviamp.domain.ReplayGain
import app.naviamp.domain.StreamRequest
import app.naviamp.domain.StreamQuality
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.library.FavoriteKey
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.FavoritesAnswer
import app.naviamp.domain.library.ServerHeart
import app.naviamp.domain.provider.AlbumListType
import app.naviamp.domain.provider.AlphabeticalLibraryKind
import app.naviamp.domain.provider.ConnectionValidation
import app.naviamp.domain.provider.OfflineSaveEndpoint
import app.naviamp.domain.provider.offlineSaveEndpoint
import app.naviamp.domain.provider.withAccountMediaRoles
import app.naviamp.domain.provider.CoverArtSize
import app.naviamp.domain.provider.LibraryScanStatus
import app.naviamp.domain.provider.MediaPage
import app.naviamp.domain.provider.MediaPageRequest
import app.naviamp.domain.provider.toMediaPage
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.ProviderMediaByteResponse
import app.naviamp.domain.provider.MediaSearchResults
import app.naviamp.domain.provider.PlaybackReportState
import app.naviamp.domain.provider.ProviderCapabilities
import app.naviamp.domain.provider.ProviderFailure
import app.naviamp.domain.provider.ProviderFailureKind
import app.naviamp.domain.provider.ProviderIdNavidrome
import app.naviamp.domain.provider.effectiveStreamingQuality
import app.naviamp.domain.provider.providerFailureKind
import app.naviamp.domain.provider.ProviderApiCallDiagnostic
import app.naviamp.domain.provider.SonicSimilarTrack
import app.naviamp.domain.provider.SonicPathMatch
import app.naviamp.domain.media.ArtistDiscography
import app.naviamp.domain.network.NaviampClientName
import app.naviamp.domain.network.SharedHttpClient
import app.naviamp.domain.popular.ArtistPopularTrackCandidate
import app.naviamp.domain.popular.ArtistPopularTracksClient
import app.naviamp.domain.popular.ArtistPopularTracksResult
import app.naviamp.domain.popular.NavidromeAgentMetadataSource
import app.naviamp.domain.popular.SimilarArtistCandidate
import app.naviamp.domain.popular.SimilarArtistsClient
import app.naviamp.domain.popular.similarArtistFallbackId
import app.naviamp.domain.smartplaylist.SmartPlaylistCondition
import app.naviamp.domain.smartplaylist.SmartPlaylistDefinition
import app.naviamp.domain.smartplaylist.SmartPlaylistFields
import app.naviamp.domain.smartplaylist.SmartPlaylistGroup
import app.naviamp.domain.smartplaylist.SmartPlaylistMatch
import app.naviamp.domain.smartplaylist.SmartPlaylistOperator
import app.naviamp.domain.smartplaylist.SmartPlaylistRule
import app.naviamp.domain.smartplaylist.SmartPlaylistValue
import app.naviamp.domain.source.normalizedMusicFolderIds
import app.naviamp.domain.source.ConnectionPasswordRequiredStatus
import app.naviamp.domain.source.SubsonicAuthApiKey
import app.naviamp.domain.radio.SimilarityAdminDiagnostics
import app.naviamp.domain.radio.SimilarityAdminStatus
import app.naviamp.domain.radio.SimilarityPluginInfo
import app.naviamp.domain.radio.isSimilarityTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

data class NavidromeMusicFolder(
    val id: String,
    val name: String,
)

private data class NavidromeArtistCatalog(
    val primary: ArtistDetails,
    val appearanceAlbums: List<Album>,
)

@OptIn(ExperimentalAtomicApi::class)
class NavidromeProvider(
    private val connection: NavidromeConnection,
    httpClient: NavidromeHttpClient = createDefaultNavidromeHttpClient(connection.tlsSettings),
    private val nativeAlbumPageSize: Int = 500,
) : MediaProvider,
    ArtistPopularTracksClient,
    SimilarArtistsClient {
    private val httpClient: NavidromeHttpClient = (httpClient as? KtorNavidromeHttpClient)
        ?.withConnectionHeaderNames(connection.customHeaders.mapNotNull { header ->
            header.normalized()?.takeIf { !it.value.isNullOrBlank() }?.name
        }.toSet()) ?: httpClient
    private val profile = subsonicProviderProfile(connection.providerId)
    private val aurralDiscovery =
        if (profile.providerId == app.naviamp.domain.provider.ProviderIdAurral) {
            app.naviamp.provider.aurral.AurralDiscoveryClient(connection, this.httpClient,
                resolveLibraryArtist = { identityKey, mbid ->
                    val candidateId = "artist:${identityKey.urlEncode().replace("%3A", ":", ignoreCase = true)}"
                    val raw = get("getArtist.view", mapOf("id" to candidateId)).subsonicResponse()["artist"] as? JsonObject
                    raw?.takeIf { it.stringValue("musicBrainzId").equals(mbid, ignoreCase = true) }?.toArtist()
                }, resolveLibraryAlbum = { identityKey, mbid ->
                    val candidateId = "album:${identityKey.urlEncode().replace("%3A", ":", ignoreCase = true)}"
                    val raw = get("getAlbum.view", mapOf("id" to candidateId)).subsonicResponse()["album"] as? JsonObject
                    raw?.takeIf { it.stringValue("id") == candidateId && it.stringValue("musicBrainzId").equals(mbid, ignoreCase = true) &&
                        (it["song"] as? JsonArray)?.isNotEmpty() == true }?.toAlbum()
                })
        } else null
    override val discovery: app.naviamp.domain.provider.ProviderDiscovery? get() = aurralDiscovery
    override val id: ProviderId = ProviderId(profile.providerId)
    override val displayName: String = profile.displayName
    override val supportsPlaybackByteTransport: Boolean = true
    override val requiresAuthenticatedPlaybackTransport: Boolean
        get() = connection.tlsSettings != NavidromeTlsSettings() || customHeaders.isNotEmpty()
    override val source: String = NavidromeAgentMetadataSource
    override val selectedMusicFolderIds: List<String> =
        normalizedMusicFolderIds(connection.selectedMusicFolderIds)
    override val cacheNamespace: String =
        buildString {
            append("${id.value}:${connection.normalizedBaseUrl}:${connection.username}")
            if (selectedMusicFolderIds.isNotEmpty()) {
                append(":folders=")
                append(selectedMusicFolderIds.joinToString(","))
            }
        }
    override val discoveryAccountScope: String = "${id.value}:${connection.normalizedBaseUrl}:${connection.username}"
    private val customHeaders: Map<String, String> =
        connection.customHeaders
            .mapNotNull { header ->
                val normalized = header.normalized() ?: return@mapNotNull null
                val value = normalized.value?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                normalized.name to value
            }
            .toMap()
    private var nativeToken: String? = connection.nativeToken

    fun connectionWithCurrentNativeToken(): NavidromeConnection =
        connection.copy(nativeToken = nativeToken)
    private val baseCapabilities: ProviderCapabilities =
        ProviderCapabilities(
            supportsSimilarityDiagnostics = profile.generatedRadio,
            supportsStreamingTranscode = profile.streamingTranscode,
            supportsDownloadTranscode = profile.downloadTranscode,
            supportsArtistRadio = profile.generatedRadio,
            supportsAlbumRadio = profile.generatedRadio,
            supportsTrackRadio = profile.generatedRadio,
            supportsTrackFavorites = profile.favorites,
            supportsArtistFavorites = profile.favorites,
            supportsAlbumFavorites = profile.favorites,
            supportsTrackRatings = profile.ratings,
            supportsPlayReporting = profile.playReporting,
            supportsListenSubmission = profile.playReporting,
            supportsGenreTrackBrowsing = profile.generatedRadio,
            supportsSmartPlaylists = smartPlaylistsSupported,
        )
    override var capabilities: ProviderCapabilities = baseCapabilities
        private set

    override fun recentApiCalls(limit: Int): List<ProviderApiCallDiagnostic> =
        NavidromeApiCallHistory.recent(limit).map { call ->
            ProviderApiCallDiagnostic(
                source = displayName,
                endpoint = "${call.method} ${call.endpoint}",
                sanitizedUrl = call.sanitizedUrl,
                durationMillis = call.durationMillis,
                success = call.success,
                errorMessage = call.errorMessage,
            )
        }
    private var supportsSongLyrics: Boolean? = null
    private var supportsFormPost: Boolean = false
    /** Navidrome-specific response rules apply to a Navidrome server, whichever profile connected it. */
    private var isNavidromeServer: Boolean = profile.providerId == ProviderIdNavidrome
    private var supportsTopSongsByArtistId: Boolean = false
    private var supportsEnhancedSongLyrics: Boolean = false
    private var supportsPlaybackReport: Boolean = false
    private var canonicalIdMigrationSupport: NavidromeCanonicalIdMigrationSupport =
        NavidromeCanonicalIdMigrationSupport.Inconclusive
    private var libraryArtistsCache: List<Artist>? = null
    /** One request for the favorites at a time. A change of a favorite does not wait for it. */
    private val favoritesMutex = Mutex()
    private val favoriteSnapshot = AtomicReference(FavoriteSnapshot())
    private val knownTracks = AtomicReference<Map<TrackId, Track>>(emptyMap())
    private var authenticatedUsername = connection.username
    // API-key sign-in cannot reach Navidrome's native smart-playlist API or renew it with a password.
    private val smartPlaylistsSupported: Boolean
        get() = profile.nativeSmartPlaylists && connection.authenticationMode != SubsonicAuthApiKey
    // Smart playlists identified this session, kept when a lapsed native session cannot confirm them.
    private var knownSmartPlaylistIds: Set<String> = emptySet()
    // Native-detail answers for owned read-only playlists; Navidrome cannot change a playlist's kind.
    private var nativeSmartProbeResults: Map<String, Boolean> = emptyMap()
    private var bulkMetadataEnumeration = profile.nativeAuthentication

    /** What the server sent last, and when. Each change of a favorite puts a new one without an answer in its place. */
    private class FavoriteSnapshot(val answer: Pair<Long, List<JsonObject>>? = null)

    private suspend fun starredSnapshot(): List<JsonObject> = favoritesMutex.withLock {
        val before = favoriteSnapshot.load()
        before.answer?.takeIf { navidromeCurrentTimeMillis() - it.first < 15_000L }?.let { return@withLock it.second }
        forSelectedMusicFolders { folder -> listOfNotNull(starred(folder)) }.also { rememberFavorites(it, before) }
    }

    /** Unless a favorite was changed since [before], which was read before the request: the answer may not have that change. */
    private fun rememberFavorites(starred: List<JsonObject>, before: FavoriteSnapshot) {
        favoriteSnapshot.compareAndSet(before, FavoriteSnapshot(navidromeCurrentTimeMillis() to starred))
    }

    private suspend fun changeFavorite(idParameter: String, id: String, favorite: Boolean) {
        get(endpoint = if (favorite) "star.view" else "unstar.view", params = mapOf(idParameter to id))
        favoriteSnapshot.store(FavoriteSnapshot())
    }

    /** Null when the answer does not have the favorites, which is not the same as having none. */
    private suspend fun starred(musicFolderId: String?): JsonObject? =
        get("getStarred2.view", musicFolderId?.let { mapOf("musicFolderId" to it) }.orEmpty())
            .subsonicResponse()["starred2"] as? JsonObject

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun validateConnection(): ConnectionValidation {
        val response = get("ping.view")
        val root = response.subsonicResponse()
        root.stringValue("type")?.takeIf(String::isNotBlank)?.let { type ->
            isNavidromeServer = type.equals("navidrome", ignoreCase = true)
        }
        bulkMetadataEnumeration = profile.nativeAuthentication || root.booleanValue("openSubsonic") == true
        val extensions = openSubsonicExtensionVersions()
        val extensionVersions = extensions.versions
        capabilities = baseCapabilities.copy(
            supportsSonicSimilarity = extensionVersions.supportsOpenSubsonicExtension(
                name = "sonicSimilarity",
                minimumVersion = 1,
            ),
        )
        supportsFormPost = extensionVersions.supportsOpenSubsonicExtension("formPost", 1)
        supportsTopSongsByArtistId = extensionVersions.supportsOpenSubsonicExtension("topSongsByArtistId", 1)
        supportsSongLyrics = if (extensions.loaded) extensionVersions.supportsOpenSubsonicExtension("songLyrics", 1) else null
        capabilities = capabilities.copy(
            supportsAudioStreamOffset = extensionVersions.supportsOpenSubsonicExtension("transcodeOffset", 1),
        )
        supportsPlaybackReport = extensionVersions.supportsOpenSubsonicExtension(
            name = "playbackReport",
            minimumVersion = 1,
        )
        supportsEnhancedSongLyrics = extensionVersions.supportsOpenSubsonicExtension(
            name = "songLyrics",
            minimumVersion = 2,
        )
        capabilities = capabilities.copy(supportsPlaybackTimeline = supportsPlaybackReport)
        canonicalIdMigrationSupport = when {
            !profile.canonicalIdMigration -> NavidromeCanonicalIdMigrationSupport.Unsupported
            !extensions.loaded -> NavidromeCanonicalIdMigrationSupport.Inconclusive
            extensionVersions.supportsOpenSubsonicExtension(
                name = "topSongsByArtistId",
                minimumVersion = 1,
            ) -> NavidromeCanonicalIdMigrationSupport.Confirmed
            else -> NavidromeCanonicalIdMigrationSupport.Unsupported
        }

        if (!profile.serialPlaylistTrackMutations) {
            try {
                val user = get("getUser.view", mapOf("username" to connection.username))
                    .subsonicResponse()["user"] as? JsonObject
                capabilities = capabilities.withAccountMediaRoles(
                    downloadRole = user?.booleanValue("downloadRole"),
                    streamRole = user?.booleanValue("streamRole"),
                )
                authenticatedUsername = user?.stringValue("username")?.takeIf { it.isNotBlank() } ?: connection.username
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Optional account metadata must not prevent a connection. */ }
        }
        return ConnectionValidation(
            serverVersion = root.stringValue("serverVersion"),
            apiVersion = root.stringValue("version"),
        )
    }

    suspend fun apiKeyAccountUsername(): String {
        val extensions = openSubsonicExtensionVersions(failOnError = true)
        if (!extensions.versions.supportsOpenSubsonicExtension("apiKeyAuthentication", 1)) {
            throw NavidromeException("connection_api_key_unsupported")
        }
        val tokenInfo = get("tokenInfo.view").subsonicResponse()["tokenInfo"] as? JsonObject
        return tokenInfo?.stringValue("username")?.takeIf(String::isNotBlank)
            ?: throw NavidromeException("connection_api_key_invalid")
    }

    override suspend fun libraryScanStatus(): LibraryScanStatus? {
        val response = runCatching { get("getScanStatus.view") }.getOrNull() ?: return null
        val scanStatus = response.subsonicResponse()["scanStatus"]?.jsonObject ?: return null
        return LibraryScanStatus(
            scanning = scanStatus.booleanValue("scanning"),
            count = scanStatus.intValue("count"),
            lastScan = scanStatus.stringValue("lastScan"),
            folderCount = scanStatus.intValue("folderCount"),
        )
    }

    override suspend fun libraries(): List<app.naviamp.domain.provider.MediaLibrary> =
        musicFolders().map { app.naviamp.domain.provider.MediaLibrary(it.id, it.name) }

    suspend fun musicFolders(): List<NavidromeMusicFolder> {
        val response = get("getMusicFolders.view")
        val folders = response.subsonicResponse()["musicFolders"]?.jsonObject
            ?.arrayValue("musicFolder")
            .orEmpty()
        return folders.mapNotNull { folder ->
            val obj = folder as? JsonObject ?: return@mapNotNull null
            NavidromeMusicFolder(
                id = obj.stringValue("id") ?: return@mapNotNull null,
                name = obj.stringValue("name") ?: "Library",
            )
        }
    }

    override suspend fun recentlyAddedAlbums(limit: Int): List<Album> =
        albumList(AlbumListType.Newest, limit)

    override suspend fun albumList(type: AlbumListType, limit: Int): List<Album> =
        albumList(
            type = type.providerValue,
            limit = limit,
        )

    override suspend fun albumsByGenre(genre: String, limit: Int): List<Album> =
        albumList(
            type = "byGenre",
            limit = limit,
            extraParams = mapOf("genre" to genre),
        )

    override suspend fun albumsByYear(fromYear: Int, toYear: Int, limit: Int): List<Album> =
        albumList(
            type = "byYear",
            limit = limit,
            extraParams = mapOf(
                "fromYear" to fromYear.toString(),
                "toYear" to toYear.toString(),
            ),
        )

    private suspend fun albumList(
        type: String,
        limit: Int,
        extraParams: Map<String, String> = emptyMap(),
    ): List<Album> {
        if (limit <= 0) return emptyList()
        val lists = selectedMusicFolderIds.ifEmpty { listOf(null) }.map { folder ->
            albumListForMusicFolder(type, limit.coerceAtMost(500), extraParams, folder)
        }
        return mergeSubsonicAlbumLists(lists, type, limit,
            descendingYears = (extraParams["fromYear"]?.toIntOrNull() ?: 0) > (extraParams["toYear"]?.toIntOrNull() ?: 0))
    }
    private suspend fun albumListForMusicFolder(
        type: String,
        limit: Int,
        extraParams: Map<String, String> = emptyMap(),
        musicFolderId: String?,
    ): List<Album> {
        val response = get(
            endpoint = "getAlbumList2.view",
            params = buildMap {
                put("type", type)
                put("size", limit.toString())
                musicFolderId?.let { put("musicFolderId", it) }
                putAll(extraParams)
            },
        )
        val albumList = response.subsonicResponse()["albumList2"]?.jsonObject
        val albums = albumList?.get("album") as? JsonArray ?: return emptyList()

        return albums.mapNotNull { album ->
            val obj = album as? JsonObject ?: return@mapNotNull null
            obj.toAlbum()
        }
    }

    override suspend fun album(albumId: AlbumId): AlbumDetails {
        val response = get(
            endpoint = "getAlbum.view",
            params = mapOf("id" to albumId.value),
        )
        val album = response.subsonicResponse()["album"]?.jsonObject
            ?: throw NavidromeException("Album was not found.")
        val songs = album["song"] as? JsonArray ?: JsonArray(emptyList())
        val mappedAlbum = album.toAlbum()
        val discs = (album["discTitles"] as? JsonArray).orEmpty()
            .mapNotNull { value ->
                val disc = value as? JsonObject ?: return@mapNotNull null
                val number = disc.intValue("disc")?.takeIf { it > 0 } ?: return@mapNotNull null
                number to disc
            }.toMap()
        return AlbumDetails(
            album = mappedAlbum,
            tracks = songs.mapNotNull { song ->
                (song as? JsonObject)?.toTrack()?.let { track ->
                    val disc = discs[track.discNumber]
                    val track = track.copy(
                        discTitle = disc?.stringValue("title")?.trim()?.takeIf(String::isNotEmpty) ?: track.discTitle,
                        discCoverArtId = disc?.stringValue("coverArt")?.trim()?.takeIf(String::isNotEmpty),
                    )
                    if (track.originalReleaseYear != null) {
                        track
                    } else {
                        val trackReleaseYear = track.albumReleaseYear
                        val albumReleaseYear = mappedAlbum.releaseYear
                        val inferredOriginalYear = when {
                            trackReleaseYear != null &&
                                albumReleaseYear != null &&
                                trackReleaseYear != albumReleaseYear ->
                                minOf(trackReleaseYear, albumReleaseYear)
                            else -> mappedAlbum.originalReleaseYear
                        }
                        track.copy(originalReleaseYear = inferredOriginalYear)
                    }
                }
            },
        )
    }

    override suspend fun albumTracksPage(albumId: AlbumId, request: MediaPageRequest): MediaPage<Track> =
        request.toMediaPage(album(albumId).tracks.drop(request.offset).take(request.limit))

    override suspend fun artist(artistId: ArtistId): ArtistDetails =
        loadArtistCatalog(artistId).primary

    override suspend fun artistAlbumsPage(artistId: ArtistId, request: MediaPageRequest): MediaPage<Album> =
        request.toMediaPage(artist(artistId).albums.drop(request.offset).take(request.limit))

    override suspend fun artistDiscography(artistId: ArtistId): ArtistDiscography {
        val catalog = loadArtistCatalog(artistId)
        if (catalog.appearanceAlbums.isEmpty()) return ArtistDiscography(primary = catalog.primary)
        capabilities = capabilities.copy(supportsArtistDiscography = true)

        val appearanceTracks = mutableListOf<Track>()
        var loadFailed = false
        catalog.appearanceAlbums.forEach { appearanceAlbum ->
            val details = try {
                album(appearanceAlbum.id)
            } catch (cause: CancellationException) {
                throw cause
            } catch (_: Exception) {
                loadFailed = true
                null
            }
            details?.tracks
                ?.filter { track -> track.canBelongToArtistParticipation(artistId) }
                ?.let(appearanceTracks::addAll)
        }
        return ArtistDiscography(
            primary = catalog.primary,
            appearanceAlbums = catalog.appearanceAlbums,
            appearanceTracks = appearanceTracks.distinctBy(Track::id),
            appearanceLoadFailed = loadFailed,
        )
    }

    private suspend fun loadArtistCatalog(artistId: ArtistId): NavidromeArtistCatalog {
        val response = get(
            endpoint = "getArtist.view",
            params = mapOf("id" to artistId.value),
        )
        val artist = response.subsonicResponse()["artist"]?.jsonObject
            ?: throw NavidromeException("Artist was not found.")
        val albums = artist["album"] as? JsonArray ?: JsonArray(emptyList())
        val info = runCatching { artistInfo(artistId) }.getOrNull()

        val mappedAlbums = libraryScopedArtistAlbums(artistId, albums.mapNotNull { it as? JsonObject })
        val primaryAlbums = mappedAlbums
            .filter { album -> album.canBePrimaryReleaseFor(artistId) }
            .distinctBy(Album::id)
        val primaryAlbumIds = primaryAlbums.mapTo(mutableSetOf(), Album::id)
        val appearanceAlbums = mappedAlbums
            .filterNot { album -> album.canBePrimaryReleaseFor(artistId) }
            .filterNot { album -> album.id in primaryAlbumIds }
            .distinctBy(Album::id)

        return NavidromeArtistCatalog(
            primary = ArtistDetails(
                artist = artist.toArtist(),
                albums = primaryAlbums,
                info = info,
            ),
            appearanceAlbums = appearanceAlbums,
        )
    }

    /**
     * Navidrome's getArtist ignores musicFolderId and returns one album per library holding the
     * same files, with no library field. Keep albums from the selected libraries (using the
     * native API's libraryId when available) and show each copied release once, preferring the
     * copy from the earliest selected library. Distinct releases in one library are never merged.
     */
    private suspend fun libraryScopedArtistAlbums(artistId: ArtistId, albums: List<JsonObject>): List<Album> {
        val entries = albums.map { json -> json to json.toAlbum() }
        val selected = selectedMusicFolderIds
        val copyKeys = entries.mapNotNull { (json, _) -> json.releaseCopyKey() }
        // All libraries hide no album, so they only matter when releases look alike.
        val needsLibraries = if (selected.isEmpty()) copyKeys.size > copyKeys.toSet().size else entries.isNotEmpty()
        val libraries = if (needsLibraries) {
            artistAlbumLibraries(artistId, entries.mapTo(mutableSetOf()) { it.second.id.value })
        } else null
        fun libraryOf(album: Album): String? = libraries?.get(album.id.value)
        fun selectionRank(library: String?): Int =
            library?.let(selected::indexOf)?.takeIf { it >= 0 } ?: Int.MAX_VALUE
        val inScope = entries.filter { (_, album) -> selected.isEmpty() || libraryOf(album)?.let { it in selected } ?: true }
        return inScope
            .withIndex()
            .groupBy { (index, entry) -> entry.first.releaseCopyKey() ?: "unique:$index" }
            .values
            .flatMap { copies ->
                if (copies.size == 1) return@flatMap copies
                // Walk libraries best-ranked first. A library whose pressings are all matched by
                // copies already kept adds nothing. When it has more pressings than that, nothing
                // says which one is the copy, so all are kept rather than hiding an edition by
                // response order. Copies with no known library collapse to at most one.
                var kept = 0
                copies
                    .groupBy { libraryOf(it.value.second) }
                    .entries
                    .sortedBy { (library, _) -> selectionRank(library) }
                    .flatMap { (library, members) ->
                        val surviving = when {
                            library == null -> members.take((1 - kept).coerceAtLeast(0))
                            members.size <= kept -> emptyList()
                            else -> members
                        }
                        kept = maxOf(kept, if (library == null) kept + surviving.size else members.size)
                        surviving
                    }
            }
            .sortedBy { it.index }
            .map { it.value.second }
    }

    /**
     * Identical releases in different libraries share title, artist, year, track count, duration
     * and any release identifier. Albums missing track count or duration are never matched.
     */
    private fun JsonObject.releaseCopyKey(): String? {
        val songCount = intValue("songCount") ?: return null
        val duration = intValue("duration") ?: return null
        val album = toAlbum()
        return listOf(
            album.title.trim().lowercase(),
            album.artistName.trim().lowercase(),
            album.releaseYear?.toString().orEmpty(),
            songCount.toString(),
            duration.toString(),
            stringValue("musicBrainzId")?.trim()?.lowercase().orEmpty(),
        ).joinToString("\u0000")
    }

    /** Reads native album pages until every requested album's library is known or the list ends. */
    private suspend fun artistAlbumLibraries(artistId: ArtistId, albumIds: Set<String>): Map<String, String>? {
        if (!profile.nativeAuthentication || nativeToken.isNullOrBlank()) return null
        val libraries = mutableMapOf<String, String>()
        try {
            var start = 0
            while (!libraries.keys.containsAll(albumIds)) {
                val parameters = listOf(
                    "artist_id" to artistId.value,
                    "_start" to start.toString(),
                    "_end" to (start + nativeAlbumPageSize).toString(),
                )
                val page = json.parseToJsonElement(nativeHttpResponse("album?${parameters.toQueryString()}").body)
                    .nativeDataObjects()
                page.forEach { album ->
                    val id = album.stringValue("id") ?: return@forEach
                    val library = album.stringValue("libraryId") ?: return@forEach
                    libraries[id] = library
                }
                if (page.size < nativeAlbumPageSize) break
                start += nativeAlbumPageSize
            }
        } catch (cause: CancellationException) {
            throw cause
        } catch (_: Exception) {
            // Keep what earlier pages resolved; albums left unresolved are treated as unknown.
        }
        return libraries.takeIf { it.isNotEmpty() }
    }

    private fun Album.canBePrimaryReleaseFor(artistId: ArtistId): Boolean =
        // ArtistParticipations can add track-only credits to getArtist. Only a complete set of
        // different album-artist IDs disproves primary membership; display names are not IDs.
        artistCredits.isEmpty() || artistCredits.any { credit -> credit.id == null || credit.id == artistId }

    private fun Track.canBelongToArtistParticipation(artistId: ArtistId): Boolean {
        if (this.artistId == artistId || artistCredits.any { credit -> credit.id == artistId }) return true
        if (artistCredits.any { credit -> credit.id == null }) return true
        return artistCredits.isEmpty() && this.artistId == null
    }

    override suspend fun artists(limit: Int): List<Artist> =
        loadLibraryArtists().take(limit)

    override suspend fun artistsPage(request: MediaPageRequest): MediaPage<Artist> {
        // OpenSubsonic search3 with a blank query is not an alphabetical library endpoint and may
        // return an arbitrary-looking slice. getArtists is the authoritative indexed catalog;
        // page its stable result locally so the shared A-Z library remains truthful.
        val artists = loadLibraryArtists(forceRefresh = request.offset == 0)
        val items = artists.drop(request.offset).take(request.limit)
        return MediaPage(
            items = items,
            offset = request.offset,
            limit = request.limit,
            hasMore = request.offset + items.size < artists.size,
        )
    }

    private suspend fun loadLibraryArtists(forceRefresh: Boolean = false): List<Artist> {
        if (!forceRefresh) libraryArtistsCache?.let { return it }
        return forSelectedMusicFolders { musicFolderId ->
            artistsForMusicFolder(musicFolderId)
        }.distinctBy { it.id }
            .sortedBy { it.name.lowercase() }
            .also { libraryArtistsCache = it }
    }

    /**
     * Navidrome answers "not found" (70) with this exact message instead of an empty index when a
     * library has no album artists yet, for example on a new server or during the first scan. A
     * missing or inaccessible library uses a different message and must still fail.
     */
    private fun NavidromeException.isNavidromeEmptyArtistIndex(): Boolean =
        isNavidromeServer && subsonicErrorCode == 70 &&
            message?.trim()?.equals(NavidromeEmptyArtistIndexMessage, ignoreCase = true) == true

    private suspend fun artistsForMusicFolder(musicFolderId: String?): List<Artist> {
        val response = try {
            get(
                endpoint = "getArtists.view",
                params = musicFolderId?.let { mapOf("musicFolderId" to it) }.orEmpty(),
            )
        } catch (error: NavidromeException) {
            if (error.isNavidromeEmptyArtistIndex()) return emptyList()
            throw error
        }
        val artistsRoot = response.subsonicResponse()["artists"]?.jsonObject
            ?: return emptyList()
        val indexes = artistsRoot.arrayValue("index")
        return indexes
            .flatMap { index ->
                (index as? JsonObject)?.arrayValue("artist").orEmpty()
            }
            .mapNotNull { artist ->
                (artist as? JsonObject)?.toArtist()
            }
    }

    override suspend fun albums(limit: Int, offset: Int): List<Album> {
        require(offset >= 0 && limit >= 0)
        if (limit == 0) return emptyList()
        val result = mutableListOf<Album>()
        var remainingSkip = offset
        for (folder in selectedMusicFolderIds.ifEmpty { listOf(null) }) {
            var folderOffset = 0
            while (result.size < limit) {
                val size = (remainingSkip.toLong() + limit - result.size).coerceIn(1, 500).toInt()
                val page = albumsForMusicFolder(size, folderOffset, folder)
                val skip = minOf(remainingSkip, page.size)
                remainingSkip -= skip
                result += page.drop(skip).take(limit - result.size)
                if (page.size < size) break
                folderOffset += page.size
            }
            if (result.size == limit) break
        }
        return result
    }
    override suspend fun albumsPage(request: MediaPageRequest): MediaPage<Album> =
        nativeCompleteListingPage(
            kind = AlphabeticalLibraryKind.Albums,
            request = request,
            mapper = { it.toNativeAlbum() },
        ) ?: pageAcrossSelectedMusicFolders(
            request = request,
            itemKey = { album -> album.id.value },
        ) { musicFolderId, limit, offset ->
            albumsForMusicFolder(limit = limit, offset = offset, musicFolderId = musicFolderId)
        }

    private suspend fun albumsForMusicFolder(limit: Int, offset: Int, musicFolderId: String?): List<Album> {
        val response = get(
            endpoint = "getAlbumList2.view",
            params = buildMap {
                put("type", "alphabeticalByName")
                put("size", limit.toString())
                put("offset", offset.toString())
                musicFolderId?.let { put("musicFolderId", it) }
            },
        )
        val albumList = response.subsonicResponse()["albumList2"]?.jsonObject
        val albums = albumList?.get("album") as? JsonArray ?: return emptyList()
        return albums.mapNotNull { album ->
            (album as? JsonObject)?.toAlbum()
        }
    }

    override suspend fun tracks(limit: Int): List<Track> =
        tracksPage(MediaPageRequest(limit = limit.coerceAtMost(app.naviamp.domain.provider.MaximumMediaPageSize))).items

    override suspend fun track(trackId: TrackId): Track? = song(trackId)

    override suspend fun libraryTracksPage(request: MediaPageRequest): MediaPage<Track>? =
        if (!bulkMetadataEnumeration) null else nativeCompleteListingPage(
            kind = AlphabeticalLibraryKind.Tracks,
            request = request,
            mapper = { it.toNativeTrack() },
        ) ?: pageAcrossSelectedMusicFolders(request, { it: Track -> it.id.value }) { folder, limit, offset ->
            searchForMusicFolder(query = "", songCount = limit, songOffset = offset, musicFolderId = folder).tracks
                .map { track ->
                    if (track.musicFolderId == null && folder != null) track.copy(musicFolderId = folder)
                    else track
                }
        }

    /**
     * For scrolling, not for a complete listing: when the native API fails on a later page, that page comes from the
     * fallback, but only without chosen folders. With them the listing has to begin again.
     */
    override suspend fun tracksPage(request: MediaPageRequest): MediaPage<Track> =
        nativeAlphabeticalPage(
            kind = AlphabeticalLibraryKind.Tracks,
            request = request,
            mapper = { it.toNativeTrack() },
        ) ?: pageAcrossSelectedMusicFolders(
            request = request,
            itemKey = { track -> track.id.value },
        ) { musicFolderId, limit, offset ->
            searchForMusicFolder(
                query = "",
                songCount = limit,
                songOffset = offset,
                musicFolderId = musicFolderId,
            ).tracks
        }

    override suspend fun alphabeticalLibraryOffset(kind: AlphabeticalLibraryKind, letter: Char): Int? {
        if (nativeToken.isNullOrBlank()) return null
        val boundary = letter.lowercaseChar().toString()
        val first = nativeAlphabeticalPage(kind, MediaPageRequest(limit = 1)) { objectValue ->
            objectValue.nativeLibraryTitle(kind)
        } ?: return null
        val total = first.totalItemCount ?: return null
        if (total == 0) return null
        if (first.items.singleOrNull().orEmpty().lowercase() >= boundary) return 0

        var low = 1
        var high = total
        while (low < high) {
            val middle = low + (high - low) / 2
            val page = nativeAlphabeticalPage(kind, MediaPageRequest(offset = middle, limit = 1)) { objectValue ->
                objectValue.nativeLibraryTitle(kind)
            } ?: return null
            val title = page.items.singleOrNull() ?: return null
            if (title.lowercase() < boundary) low = middle + 1 else high = middle
        }
        return low.takeIf { it < total }
    }

    /**
     * A listing that began here goes on here or fails. Unlike the fallback, the native lists hold items without files,
     * so the same offset is another item there, and callers remove what a complete listing did not bring.
     */
    private suspend fun <T> nativeCompleteListingPage(
        kind: AlphabeticalLibraryKind,
        request: MediaPageRequest,
        mapper: (JsonObject) -> T,
    ): MediaPage<T>? {
        val beganHere = request.continuationToken == NativeListingToken
        val page = nativeAlphabeticalPage(kind, if (beganHere) request.copy(continuationToken = null) else request, mapper)
        if (page == null && beganHere) throw NavidromeException("Navidrome did not send the rest of the library.")
        return page?.copy(nextContinuationToken = NativeListingToken.takeIf { page.hasMore })
    }

    /** Null when the native API cannot answer, or when the listing began with the fallback, whose tokens these are. */
    private suspend fun <T> nativeAlphabeticalPage(
        kind: AlphabeticalLibraryKind,
        request: MediaPageRequest,
        mapper: (JsonObject) -> T,
    ): MediaPage<T>? {
        if (nativeToken.isNullOrBlank() || request.continuationToken != null) return null
        return try {
            val endpoint = when (kind) {
                AlphabeticalLibraryKind.Albums -> "album"
                AlphabeticalLibraryKind.Tracks -> "song"
            }
            val sortField = when (kind) {
                AlphabeticalLibraryKind.Albums -> "name"
                AlphabeticalLibraryKind.Tracks -> "title"
            }
            val parameters = buildList {
                add("_start" to request.offset.toString())
                add("_end" to (request.offset + request.limit).toString())
                add("_order" to "ASC")
                add("_sort" to sortField)
                selectedMusicFolderIds.forEach { add("library_id" to it) }
            }
            val response = nativeHttpResponse("$endpoint?${parameters.toQueryString()}")
            val root = json.parseToJsonElement(response.body)
            val objects = root.nativeDataObjects()
            val items = objects.map(mapper)
            val total = when (root) {
                is JsonObject -> root.intValue("total") ?: root.intValue("totalCount")
                else -> null
            } ?: response.nativeTotalCount()
            MediaPage(
                items = items,
                offset = request.offset,
                limit = request.limit,
                hasMore = total?.let { request.offset + items.size < it } ?: (items.size == request.limit),
                totalItemCount = total,
                alphabeticallySortedByTitle = true,
            )
        } catch (cause: CancellationException) {
            throw cause
        } catch (_: Throwable) {
            null
        }
    }

    // Native catalog responses use model fields, not the Subsonic wire schema. Keep
    // these conversions at the provider boundary so every host receives complete media.
    private fun JsonObject.toNativeAlbum(): Album = toAlbum().let { album ->
        album.copy(
            coverArtId = stringValue("coverArt") ?: "al-${album.id.value}",
            favoritedAtIso8601 = nativeFavoriteTimestamp(),
            recentlyAddedAtIso8601 = stringValue("createdAt"),
        )
    }

    private fun JsonObject.toNativeTrack(): Track = toTrack().let { track ->
        track.copy(
            coverArtId = stringValue("coverArt") ?: "mf-${track.id.value}",
            durationSeconds = doubleValue("duration")
                ?.takeIf { it.isFinite() && it >= 0 && it <= Int.MAX_VALUE }
                ?.toInt(),
            favoritedAtIso8601 = nativeFavoriteTimestamp(),
            userRating = intValue("rating")?.takeIf { it in 1..5 },
            lastPlayedAtIso8601 = stringValue("playDate"),
            musicFolderId = stringValue("libraryId"),
            audioInfo = track.audioInfo?.copy(samplingRateHz = intValue("sampleRate")),
        )
    }

    private fun JsonObject.nativeFavoriteTimestamp(): String? =
        if (booleanValue("starred") == true) stringValue("starredAt") else null

    private fun JsonObject.nativeLibraryTitle(kind: AlphabeticalLibraryKind): String =
        when (kind) {
            AlphabeticalLibraryKind.Albums ->
                stringValue("orderAlbumName") ?: stringValue("name") ?: stringValue("title")
            AlphabeticalLibraryKind.Tracks -> stringValue("orderTitle") ?: stringValue("title")
        }.orEmpty()

    private fun JsonElement.nativeDataObjects(): List<JsonObject> = when (this) {
        is JsonArray -> mapNotNull { it as? JsonObject }
        is JsonObject -> when (val data = this["data"]) {
            is JsonArray -> data.mapNotNull { it as? JsonObject }
            is JsonObject -> listOf(data)
            else -> listOf(this).takeIf { stringValue("id") != null }.orEmpty()
        }
        else -> emptyList()
    }

    private fun NavidromeHttpResponse.nativeTotalCount(): Int? =
        header("X-Total-Count")?.trim()?.toIntOrNull()
            ?: header("Content-Range")?.substringAfterLast('/')?.trim()?.toIntOrNull()

    override suspend fun search(query: String, limit: Int): MediaSearchResults {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty()) return MediaSearchResults()

        if (selectedMusicFolderIds.isNotEmpty()) {
            val results = selectedMusicFolderIds.map { musicFolderId ->
                searchForMusicFolder(
                    query = trimmedQuery,
                    artistCount = limit,
                    albumCount = limit,
                    songCount = limit,
                    musicFolderId = musicFolderId,
                )
            }
            return MediaSearchResults(
                artists = results.flatMap { it.artists }.distinctBy { it.id }.take(limit),
                albums = results.flatMap { it.albums }.distinctBy { it.id }.take(limit),
                tracks = results.flatMap { it.tracks }.distinctBy { it.id }.take(limit),
            )
        }

        return searchForMusicFolder(
            query = trimmedQuery,
            artistCount = limit,
            albumCount = limit,
            songCount = limit,
            musicFolderId = null,
        )
    }

    override suspend fun searchArtistsPage(query: String, request: MediaPageRequest): MediaPage<Artist> =
        pageAcrossSelectedMusicFolders(
            request = request,
            itemKey = { artist -> artist.id.value },
        ) { musicFolderId, limit, offset ->
            searchForMusicFolder(
                query = query.trim(),
                artistCount = limit,
                artistOffset = offset,
                musicFolderId = musicFolderId,
            ).artists
        }

    override suspend fun searchAlbumsPage(query: String, request: MediaPageRequest): MediaPage<Album> =
        pageAcrossSelectedMusicFolders(
            request = request,
            itemKey = { album -> album.id.value },
        ) { musicFolderId, limit, offset ->
            searchForMusicFolder(
                query = query.trim(),
                albumCount = limit,
                albumOffset = offset,
                musicFolderId = musicFolderId,
            ).albums
        }

    override suspend fun searchTracksPage(query: String, request: MediaPageRequest): MediaPage<Track> =
        pageAcrossSelectedMusicFolders(
            request = request,
            itemKey = { track -> track.id.value },
        ) { musicFolderId, limit, offset ->
            searchForMusicFolder(
                query = query.trim(),
                songCount = limit,
                songOffset = offset,
                musicFolderId = musicFolderId,
            ).tracks
        }

    private suspend fun searchForMusicFolder(
        query: String,
        artistCount: Int = 0,
        artistOffset: Int = 0,
        albumCount: Int = 0,
        albumOffset: Int = 0,
        songCount: Int = 0,
        songOffset: Int = 0,
        musicFolderId: String?,
    ): MediaSearchResults {
        val response = get(
            endpoint = "search3.view",
            params = buildMap {
                put("query", query)
                put("artistCount", artistCount.toString())
                put("artistOffset", artistOffset.toString())
                put("albumCount", albumCount.toString())
                put("albumOffset", albumOffset.toString())
                put("songCount", songCount.toString())
                put("songOffset", songOffset.toString())
                musicFolderId?.let { put("musicFolderId", it) }
            },
        )
        val searchResult = response.subsonicResponse()["searchResult3"]?.jsonObject
            ?: return MediaSearchResults()

        return MediaSearchResults(
            artists = searchResult.arrayValue("artist").mapNotNull { artist ->
                (artist as? JsonObject)?.toArtist()
            },
            albums = searchResult.arrayValue("album").mapNotNull { album ->
                (album as? JsonObject)?.toAlbum()
            },
            tracks = searchResult.arrayValue("song").mapNotNull { song ->
                (song as? JsonObject)?.toTrack()
            },
        )
    }

    private suspend fun <T> pageAcrossSelectedMusicFolders(
        request: MediaPageRequest,
        itemKey: (T) -> String,
        load: suspend (musicFolderId: String?, limit: Int, offset: Int) -> List<T>,
    ): MediaPage<T> {
        val folders = selectedMusicFolderIds.ifEmpty { listOf(null) }
        val start = request.continuationToken?.toFolderPagePosition()
            ?: FolderPagePosition(folderIndex = 0, folderOffset = request.offset).also {
                require(request.offset == 0 || selectedMusicFolderIds.isEmpty()) {
                    "Paged multi-library requests after the first page must use the provider continuation token."
                }
            }
        var folderIndex = start.folderIndex
        var folderOffset = start.folderOffset
        var remaining = request.limit
        val items = mutableListOf<T>()
        val seenKeys = mutableSetOf<String>()

        while (remaining > 0 && folderIndex < folders.size) {
            val page = load(folders[folderIndex], remaining, folderOffset)
            page.forEach { item -> if (seenKeys.add(itemKey(item))) items += item }
            // Fewer than asked, or more from a server that ignores the size: that was all of the folder.
            if (page.size != remaining) {
                remaining -= page.size
                folderIndex += 1
                folderOffset = 0
            } else {
                folderOffset += page.size
                remaining = 0
            }
        }

        val hasMore = folderIndex < folders.size
        return MediaPage(
            items = items,
            offset = request.offset,
            limit = request.limit,
            hasMore = hasMore,
            nextContinuationToken = if (hasMore) "$folderIndex:$folderOffset" else null,
        )
    }

    private data class FolderPagePosition(
        val folderIndex: Int,
        val folderOffset: Int,
    )

    private fun String.toFolderPagePosition(): FolderPagePosition {
        val parts = split(':', limit = 2)
        val folderIndex = parts.getOrNull(0)?.toIntOrNull()
        val folderOffset = parts.getOrNull(1)?.toIntOrNull()
        require(folderIndex != null && folderIndex >= 0 && folderOffset != null && folderOffset >= 0) {
            "Invalid provider continuation token."
        }
        return FolderPagePosition(folderIndex, folderOffset)
    }

    override suspend fun popularTracks(artist: Artist, limit: Int): ArtistPopularTracksResult {
        val response = get(
            endpoint = "getTopSongs.view",
            params = buildMap {
                put("artist", artist.name)
                if (supportsTopSongsByArtistId) {
                    put("id", artist.id.value)
                }
                put("count", limit.coerceIn(1, 50).toString())
            },
        )
        val tracks = response.subsonicResponse()["topSongs"]
            ?.jsonObject
            ?.arrayValue("song")
            ?.mapNotNull { song -> (song as? JsonObject)?.toTrack() }
            .orEmpty()
        val candidates = tracks.mapIndexed { index, track ->
            ArtistPopularTrackCandidate(
                source = source,
                sourceTrackId = track.id.value,
                rank = index + 1,
                title = track.title,
                albumTitle = track.albumTitle,
                durationSeconds = track.durationSeconds,
            )
        }
        return ArtistPopularTracksResult(
            source = source,
            candidates = candidates,
            matchedTracksBySourceTrackId = tracks.associateBy { it.id.value },
        )
    }

    override suspend fun similarArtists(artist: Artist, limit: Int): List<SimilarArtistCandidate> {
        val info = artistInfoObject(
            artistId = artist.id,
            count = limit.coerceIn(1, 50),
            includeNotPresent = true,
        ) ?: return emptyList()
        return info.arrayValue("similarArtist")
            .mapNotNull { item ->
                val similarArtist = item as? JsonObject ?: return@mapNotNull null
                val name = similarArtist.stringValue("name")?.takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                SimilarArtistCandidate(
                    source = source,
                    // Navidrome answers "-1" for every similar artist outside the library.
                    sourceArtistId = similarArtist.stringValue("id")?.takeUnless { it.isBlank() || it == "-1" }
                        ?: similarArtistFallbackId(source, name),
                    name = name,
                    imageUrl = similarArtist.stringValue("artistImageUrl")
                        ?: similarArtist.stringValue("largeImageUrl")
                        ?: similarArtist.stringValue("mediumImageUrl")
                        ?: similarArtist.stringValue("smallImageUrl")
                        ?: similarArtist.stringValue("coverArt")?.let(::coverArtUrl),
                    externalUrl = similarArtist.similarArtistExternalUrl(name),
                    musicBrainzId = similarArtist.stringValue("musicBrainzId")?.takeIf { it.isNotBlank() },
                )
            }
    }

    private fun JsonObject.similarArtistExternalUrl(name: String): String =
        stringValue("lastFmUrl")
            ?: stringValue("url")
            ?: stringValue("artistUrl")
            ?: stringValue("musicBrainzId")?.takeIf { it.isNotBlank() }?.let { musicBrainzId ->
                "https://musicbrainz.org/artist/${musicBrainzId.urlEncode()}"
            }
            ?: "https://www.last.fm/music/${name.urlEncode()}"

    override suspend fun playlists(limit: Int): List<Playlist> {
        return playlistsForMusicFolder(limit, musicFolderId = null)
    }

    override suspend fun playlistOwnedByCurrentUser(playlist: Playlist): Boolean? =
        playlist.owner?.takeIf { it.isNotBlank() }?.let { it == authenticatedUsername }

    private suspend fun playlistsForMusicFolder(limit: Int, musicFolderId: String?): List<Playlist> {
        val response = get(
            endpoint = "getPlaylists.view",
            params = musicFolderId?.let { mapOf("musicFolderId" to it) }.orEmpty(),
        )
        val playlists = response.subsonicResponse()["playlists"]
            ?.jsonObject
            ?.arrayValue("playlist")
            .orEmpty()
        val nativeSmartIds = if (canQueryNativeSmartPlaylists()) smartPlaylistIds() else null

        return playlists
            .take(limit)
            .mapNotNull { element ->
                val playlist = element as? JsonObject ?: return@mapNotNull null
                val id = playlist.stringValue("id") ?: return@mapNotNull null
                val kind = when {
                    id in nativeSmartIds.orEmpty() || playlist.isSmartPlaylistObject() -> {
                        knownSmartPlaylistIds = knownSmartPlaylistIds + id
                        PlaylistKind.Smart
                    }
                    playlist.isOwnedReadonly() -> ownedReadonlyPlaylistKind(id)
                    // A shared smart playlist confirmed earlier keeps its kind while the native
                    // list cannot answer; manage permission still follows ownership.
                    nativeSmartIds == null && id in knownSmartPlaylistIds -> PlaylistKind.Smart
                    else -> {
                        if (nativeSmartIds != null) knownSmartPlaylistIds = knownSmartPlaylistIds - id
                        PlaylistKind.Regular
                    }
                }
                when (kind) {
                    PlaylistKind.Smart -> playlist.toPlaylist(forceSmart = true)
                    PlaylistKind.Regular -> playlist.toPlaylist(forceSmart = false)
                    // Smart or file-synced is unknown: grant neither smart status nor management.
                    PlaylistKind.Unresolved -> playlist.toPlaylist(forceSmart = false)
                        .copy(canEdit = false, canManage = false, kindUnresolved = true)
                }
            }
    }

    private fun canQueryNativeSmartPlaylists(): Boolean =
        smartPlaylistsSupported && !nativeToken.isNullOrBlank()

    // Navidrome omits validUntil until a smart playlist is evaluated, and marks a file-synced
    // playlist read-only for its owner too, so an owned read-only playlist is ambiguous.
    private fun JsonObject.isOwnedReadonly(): Boolean =
        booleanValue("readonly") == true &&
            stringValue("owner")?.let { it == authenticatedUsername } != false

    private enum class PlaylistKind { Smart, Regular, Unresolved }

    /**
     * Resolves an owned read-only playlist through its native detail, once per session.
     *
     * Without native access the kind is unresolved unless this session already confirmed it. An
     * unresolved playlist is neither smart nor manageable until a reconnect confirms its kind.
     */
    private suspend fun ownedReadonlyPlaylistKind(id: String): PlaylistKind {
        nativeSmartProbeResults[id]?.let { return if (it) PlaylistKind.Smart else PlaylistKind.Regular }
        val probed = if (canQueryNativeSmartPlaylists()) nativePlaylistIsSmart(id) else null
        if (probed == null) {
            return when {
                id in knownSmartPlaylistIds -> PlaylistKind.Smart
                // Only a connection that can renew smart-playlist access may offer the reconnect.
                smartPlaylistsSupported -> PlaylistKind.Unresolved
                else -> PlaylistKind.Regular
            }
        }
        nativeSmartProbeResults = nativeSmartProbeResults + (id to probed)
        knownSmartPlaylistIds = if (probed) knownSmartPlaylistIds + id else knownSmartPlaylistIds - id
        return if (probed) PlaylistKind.Smart else PlaylistKind.Regular
    }

    private suspend fun nativePlaylistIsSmart(id: String): Boolean? =
        try {
            getNativeJson("playlist/${id.urlEncode()}").toNativeDataObject().isSmartPlaylistObject()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }

    override suspend fun playlistTracks(playlistId: String): List<Track> {
        // Catalog folder selection must never change playlist occurrence positions.
        return playlistTracksForMusicFolder(playlistId, musicFolderId = null)
    }

    override suspend fun favorites(): FavoritesAnswer? {
        if (!profile.favorites) return null
        return favoritesMutex.withLock {
            val before = favoriteSnapshot.load()
            val folders: List<String?> = selectedMusicFolderIds.ifEmpty { listOf(null) }
            val starred = mutableListOf<JsonObject>()
            var failure: Exception? = null
            folders.forEachIndexed { index, folder ->
                try {
                    val answer = starred(folder)
                    answer?.let(starred::add)
                    if (failure == null && answer?.hasReadableFavorites() != true) {
                        failure = NavidromeException("$displayName did not send all favorites.")
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (index == 0 && !providerFailureKind(error).isAnswer) throw error
                    if (failure == null) failure = error
                }
            }
            if (failure == null) rememberFavorites(starred, before)
            fun hearts(kind: String) = starred.flatMap { it.arrayValue(kind) }
                .mapNotNull { item ->
                    (item as? JsonObject)?.stringValue("id")?.let { ServerHeart(it, item.stringValue("starred")) }
                }.distinctBy { it.id }
            FavoritesAnswer(
                artists = starred.flatMap { it.arrayValue("artist") }
                    .mapNotNull { item -> (item as? JsonObject)?.takeIf { it.stringValue("id") != null }?.toArtist() }
                    .distinctBy { it.id },
                albums = hearts("album"),
                tracks = hearts("song"),
                failure = failure,
            )
        }
    }

    /** Whether each list is a list, or left out because it is empty, and each item can be told apart. */
    private fun JsonObject.hasReadableFavorites(): Boolean = listOf("artist", "album", "song").all { kind ->
        when (val items = this[kind]) {
            null, JsonNull -> true
            is JsonArray -> items.all { (it as? JsonObject)?.stringValue("id") != null }
            else -> false
        }
    }

    override suspend fun lookUpFavorite(key: FavoriteKey): ServerHeart? {
        val (endpoint, field) = when (key.kind) {
            FavoriteKind.Artist -> "getArtist.view" to "artist"
            FavoriteKind.Album -> "getAlbum.view" to "album"
            FavoriteKind.Track -> "getSong.view" to "song"
        }
        val response = try {
            get(endpoint, mapOf("id" to key.id))
        } catch (error: NavidromeException) {
            if (error.failureKind == ProviderFailureKind.Gone) return null
            throw error
        }
        val item = (response.subsonicResponse()[field] as? JsonObject)?.takeIf { it.stringValue("id") == key.id }
            ?: throw NavidromeException("$displayName did not send the requested item.")
        return ServerHeart(key.id, item.stringValue("starred"))
    }

    override suspend fun favoriteTracks(limit: Int): List<Track> =
        starredSnapshot().flatMap { it.arrayValue("song") }
            .mapNotNull { (it as? JsonObject)?.toTrack() }.distinctBy { it.id }.take(limit)

    override suspend fun favoriteTracksPage(request: MediaPageRequest): MediaPage<Track> =
        request.toMediaPage(
            starredSnapshot().flatMap { it.arrayValue("song") }
                .mapNotNull { (it as? JsonObject)?.toTrack() }.distinctBy { it.id }
                .drop(request.offset).take(request.limit),
        )

    override suspend fun favoriteArtistsPage(request: MediaPageRequest): MediaPage<Artist> =
        request.toMediaPage(
            starredSnapshot().flatMap { it.arrayValue("artist") }
                .mapNotNull { (it as? JsonObject)?.toArtist() }.distinctBy { it.id }
                .drop(request.offset).take(request.limit),
        )

    override suspend fun favoriteAlbumsPage(request: MediaPageRequest): MediaPage<Album> =
        request.toMediaPage(
            starredSnapshot().flatMap { it.arrayValue("album") }
                .mapNotNull { (it as? JsonObject)?.toAlbum() }.distinctBy { it.id }
                .drop(request.offset).take(request.limit),
        )
    private suspend fun playlistTracksForMusicFolder(playlistId: String, musicFolderId: String?): List<Track> {
        val body = getBody(
            endpoint = "getPlaylist.view",
            params = buildList {
                add("id" to playlistId)
                musicFolderId?.let { add("musicFolderId" to it) }
            },
        )
        // A playlist can hold thousands of tracks. Decode them one at a time so the JSON tree of
        // the whole response never has to fit in memory next to the tracks built from it.
        val slice = navidromeJsonArraySlice(body, "subsonic-response", "playlist", "entry")
        if (slice == null) {
            val playlist = checkedSubsonicRoot(body).subsonicResponse()["playlist"]?.jsonObject
                ?: return emptyList()
            return playlist.arrayValue("entry").mapNotNull { entry ->
                (entry as? JsonObject)?.toTrack()
            }
        }
        checkedSubsonicRoot(slice.envelope)
        return slice.elements.mapNotNull { entry ->
            (json.parseToJsonElement(entry) as? JsonObject)?.toTrack()
        }.toList()
    }

    override suspend fun createPlaylist(name: String, trackIds: List<TrackId>): Playlist {
        val trimmedName = name.trim()
        if (trimmedName.isBlank()) throw NavidromeException("Playlist name is required.")
        val createTrackIds = if (profile.serialPlaylistTrackMutations) emptyList() else trackIds
        val response = get(
            endpoint = "createPlaylist.view",
            params = listOf("name" to trimmedName) + createTrackIds.map { "songId" to it.value },
        )
        val playlist = response.subsonicResponse()["playlist"]?.jsonObject
        if (playlist != null) {
            val created = playlist.toPlaylist()
            if (profile.serialPlaylistTrackMutations && trackIds.isNotEmpty()) {
                addTracksToPlaylist(created.id, trackIds)
                return created.copy(trackCount = trackIds.size)
            }
            return created
        }

        if (profile.serialPlaylistTrackMutations && trackIds.isNotEmpty()) {
            throw NavidromeException("${profile.displayName} did not return the created playlist ID.")
        }

        return Playlist(
            id = trimmedName,
            name = trimmedName,
            trackCount = trackIds.size,
        )
    }

    override suspend fun createSmartPlaylist(definition: SmartPlaylistDefinition): Playlist {
        requireNativeSmartPlaylists()
        val body = definition.withSelectedMusicFolderScope().toNativePlaylistBody()
        val response = postNativeJson(
            endpoint = "playlist",
            body = json.encodeToString(JsonObject.serializer(), body),
        )
        val created = response.toNativeDataObject()
        return created.toPlaylist(forceSmart = true).copy(
            name = created.stringValue("name")?.takeIf(String::isNotBlank) ?: definition.name,
        ).also { playlist -> knownSmartPlaylistIds = knownSmartPlaylistIds + playlist.id }
    }

    override suspend fun updateSmartPlaylist(playlistId: String, definition: SmartPlaylistDefinition) {
        requireNativeSmartPlaylists()
        val body = definition.withSelectedMusicFolderScope().toNativePlaylistBody()
        putNativeJson(
            endpoint = "playlist/${playlistId.urlEncode()}",
            body = json.encodeToString(JsonObject.serializer(), body),
        )
    }

    override suspend fun inspectSmartPlaylist(playlistId: String): app.naviamp.domain.smartplaylist.SmartPlaylistEditingResult {
        requireNativeSmartPlaylists()
        val original = try {
            getNativeJson("playlist/${playlistId.urlEncode()}").toNativeDataObject()
        } catch (error: NavidromeHttpException) {
            return when (error.statusCode) {
                403 -> app.naviamp.domain.smartplaylist.SmartPlaylistEditingResult.Unavailable(
                    app.naviamp.domain.smartplaylist.SmartPlaylistDefinitionUnavailable.PermissionDenied)
                404 -> app.naviamp.domain.smartplaylist.SmartPlaylistEditingResult.Unavailable(
                    app.naviamp.domain.smartplaylist.SmartPlaylistDefinitionUnavailable.NotFound)
                else -> throw error
            }
        }
        return app.naviamp.domain.smartplaylist.inspectSmartPlaylistObject(original,
            mapDefinition = { it.withoutLibraryScopeForEditing() })
    }

    override suspend fun smartPlaylistDefinition(playlistId: String): SmartPlaylistDefinition {
        requireNativeSmartPlaylists()
        val response = getNativeJson("playlist/${playlistId.urlEncode()}")
        return SmartPlaylistDefinition.fromJsonObject(response.toNativeDataObject())
            .withoutLibraryScopeForEditing()
    }

    /**
     * Renews Navidrome's sliding native-API session without loading playlist contents.
     * The native API has no dedicated no-op endpoint, so request only the first playlist row.
     */
    suspend fun refreshNativeSession(): Boolean {
        if (!profile.nativeAuthentication) return false
        if (nativeToken.isNullOrBlank()) return false
        getNativeJson("playlist?range=%5B0%2C0%5D")
        return true
    }

    override suspend fun addTracksToPlaylist(playlistId: String, trackIds: List<TrackId>) {
        if (trackIds.isEmpty()) return
        if (profile.serialPlaylistTrackMutations) {
            trackIds.forEach { trackId ->
                get(
                    endpoint = "updatePlaylist.view",
                    params = listOf(
                        "playlistId" to playlistId,
                        "songIdToAdd" to trackId.value,
                    ),
                )
            }
            return
        }
        get(
            endpoint = "updatePlaylist.view",
            params = listOf("playlistId" to playlistId) + trackIds.map { "songIdToAdd" to it.value },
        )
    }

    override suspend fun replacePlaylistTracks(
        playlistId: String,
        currentTrackIds: List<TrackId>,
        trackIds: List<TrackId>,
    ) {
        if (profile.serialPlaylistTrackMutations) {
            val removalIndices = currentTrackIds.indicesToRemoveForSubsequence(trackIds)
            if (removalIndices != null) {
                removalIndices.asReversed().forEach { index ->
                    get(
                        endpoint = "updatePlaylist.view",
                        params = listOf(
                            "playlistId" to playlistId,
                            "songIndexToRemove" to index.toString(),
                        ),
                    )
                }
                return
            }
            if (trackIds.take(currentTrackIds.size) == currentTrackIds) {
                addTracksToPlaylist(playlistId, trackIds.drop(currentTrackIds.size))
                return
            }
            throw UnsupportedOperationException(
                "Bandcamp's current Subsonic beta does not reliably support rearranging playlist tracks. " +
                    "No playlist changes were sent.",
            )
        }
        if (trackIds.isEmpty()) {
            // Omitting songId on createPlaylist preserves contents on Navidrome. Clear the
            // authoritative occurrences explicitly; there is no dedicated clear endpoint.
            if (currentTrackIds.isNotEmpty()) get("updatePlaylist.view",
                listOf("playlistId" to playlistId) + currentTrackIds.indices.map { "songIndexToRemove" to it.toString() })
        } else {
            get(
                endpoint = "createPlaylist.view",
                params = listOf("playlistId" to playlistId) + trackIds.map { "songId" to it.value },
            )
        }
    }

    override suspend fun removeTrackFromPlaylist(playlistId: String, trackId: TrackId) {
        val indices = playlistTracksForMusicFolder(playlistId, musicFolderId = null).mapIndexedNotNull { index, track ->
            index.takeIf { track.id == trackId }
        }
        if (indices.isEmpty()) return
        if (profile.serialPlaylistTrackMutations) {
            indices.asReversed().forEach { index ->
                get("updatePlaylist.view", listOf("playlistId" to playlistId, "songIndexToRemove" to index.toString()))
            }
        } else {
            get("updatePlaylist.view", listOf("playlistId" to playlistId) +
                indices.map { "songIndexToRemove" to it.toString() })
        }
    }

    private fun List<TrackId>.indicesToRemoveForSubsequence(requested: List<TrackId>): List<Int>? {
        var requestedIndex = 0
        val removals = mutableListOf<Int>()
        forEachIndexed { index, current ->
            if (requestedIndex < requested.size && current == requested[requestedIndex]) {
                requestedIndex += 1
            } else {
                removals += index
            }
        }
        return removals.takeIf { requestedIndex == requested.size }
    }

    override suspend fun renamePlaylist(playlistId: String, name: String) {
        val trimmedName = name.trim()
        if (trimmedName.isBlank()) throw NavidromeException("Playlist name is required.")
        get(
            endpoint = "updatePlaylist.view",
            params = listOf(
                "playlistId" to playlistId,
                "name" to trimmedName,
            ),
        )
    }

    override suspend fun deletePlaylist(playlistId: String) {
        get(
            endpoint = "deletePlaylist.view",
            params = listOf("id" to playlistId),
        )
    }

    override suspend fun genres(limit: Int): List<Genre> {
        val response = get("getGenres.view")
        val genres = response.subsonicResponse()["genres"]
            ?.jsonObject
            ?.arrayValue("genre")
            .orEmpty()

        return genres
            .mapNotNull { genre ->
                val primitiveName = runCatching { genre.jsonPrimitive.content }.getOrNull()
                val obj = genre as? JsonObject
                if (obj == null) {
                    primitiveName?.let { Genre(name = it) } ?: return@mapNotNull null
                } else {
                    Genre(
                        name = obj.stringValue("value")
                            ?: obj.stringValue("name")
                            ?: primitiveName
                            ?: return@mapNotNull null,
                        albumCount = obj.intValue("albumCount"),
                        trackCount = obj.intValue("songCount"),
                    )
                }
            }
            .sortedWith(compareByDescending<Genre> { it.albumCount ?: 0 }.thenBy { it.name.lowercase() })
            .take(limit)
    }

    override suspend fun genreTracksPage(genre: String, request: MediaPageRequest): MediaPage<Track>? =
        if (!profile.generatedRadio) null else pageAcrossSelectedMusicFolders(request, { it: Track -> it.id.value }) { folder, limit, offset ->
            get("getSongsByGenre.view", buildMap {
                put("genre", genre)
                put("count", limit.toString())
                put("offset", offset.toString())
                folder?.let { put("musicFolderId", it) }
            }).subsonicResponse()["songsByGenre"]?.jsonObject?.arrayValue("song").orEmpty()
                .mapNotNull { (it as? JsonObject)?.toTrack() }
        }

    override suspend fun randomSongs(
        limit: Int,
        genre: String?,
        fromYear: Int?,
        toYear: Int?,
    ): List<Track> {
        val params = buildMap {
            put("size", limit.coerceAtLeast(1).toString())
            genre?.takeIf { it.isNotBlank() }?.let { put("genre", it) }
            fromYear?.let { put("fromYear", it.toString()) }
            toYear?.let { put("toYear", it.toString()) }
        }
        if (selectedMusicFolderIds.isNotEmpty()) {
            return forSelectedMusicFolders { musicFolderId ->
                randomSongsForMusicFolder(params, musicFolderId)
            }.distinctBy { it.id }
                .shuffled()
                .take(limit.coerceAtLeast(1))
        }
        return randomSongsForMusicFolder(params, musicFolderId = null)
    }

    private suspend fun randomSongsForMusicFolder(
        params: Map<String, String>,
        musicFolderId: String?,
    ): List<Track> {
        val response = get(
            endpoint = "getRandomSongs.view",
            params = if (musicFolderId == null) params else params + ("musicFolderId" to musicFolderId),
        )
        val songs = response.subsonicResponse()["randomSongs"]
            ?.jsonObject
            ?.arrayValue("song")
            .orEmpty()
        return songs.mapNotNull { song ->
            (song as? JsonObject)?.toTrack()
        }
    }

    override suspend fun internetRadioStations(): List<InternetRadioStation> {
        val response = get("getInternetRadioStations.view")
        val stations = response.subsonicResponse()["internetRadioStations"]
            ?.jsonObject
            ?.arrayValue("internetRadioStation")
            .orEmpty()
        return stations.mapNotNull { station ->
            (station as? JsonObject)?.toInternetRadioStation()
        }
    }

    override suspend fun createInternetRadioStation(
        name: String,
        streamUrl: String,
        homePageUrl: String?,
    ): InternetRadioStation {
        val trimmedName = name.trim()
        val trimmedStreamUrl = streamUrl.trim()
        if (trimmedName.isBlank()) throw NavidromeException("Station name is required.")
        if (trimmedStreamUrl.isBlank()) throw NavidromeException("Stream URL is required.")
        get(
            endpoint = "createInternetRadioStation.view",
            params = internetRadioParams(
                name = trimmedName,
                streamUrl = trimmedStreamUrl,
                homePageUrl = homePageUrl,
            ),
        )
        return internetRadioStations().firstOrNull {
            it.name == trimmedName && it.streamUrl == trimmedStreamUrl
        } ?: InternetRadioStation(
            id = trimmedStreamUrl,
            name = trimmedName,
            streamUrl = trimmedStreamUrl,
            homePageUrl = homePageUrl?.trim()?.takeIf { it.isNotBlank() },
        )
    }

    override suspend fun updateInternetRadioStation(station: InternetRadioStation) {
        val trimmedName = station.name.trim()
        val trimmedStreamUrl = station.streamUrl.trim()
        if (trimmedName.isBlank()) throw NavidromeException("Station name is required.")
        if (trimmedStreamUrl.isBlank()) throw NavidromeException("Stream URL is required.")
        get(
            endpoint = "updateInternetRadioStation.view",
            params = listOf("id" to station.id) + internetRadioParams(
                name = trimmedName,
                streamUrl = trimmedStreamUrl,
                homePageUrl = station.homePageUrl.orEmpty(),
            ),
        )
    }

    override suspend fun deleteInternetRadioStation(stationId: String) {
        get(
            endpoint = "deleteInternetRadioStation.view",
            params = listOf("id" to stationId),
        )
    }

    override suspend fun artistRadio(artistId: ArtistId, count: Int): List<Track> {
        val similar = similarSongs("getSimilarSongs2.view", "similarSongs2", artistId.value, count)
        if (profile.providerId != app.naviamp.domain.provider.ProviderIdAurral)
            return similar.ifEmpty { artistRadioFallback(artistId, count) }
        val seed = knownTracks.load().values.firstOrNull { it.artistId == artistId }
            ?: artistRadioFallback(artistId, 1).firstOrNull()
        return seed?.let { aurralLibraryRadioFallback(it.id, count, similar) }.orEmpty()
    }

    override suspend fun albumRadio(albumId: AlbumId, count: Int): List<Track> {
        val similar = similarSongs("getSimilarSongs.view", "similarSongs", albumId.value, count)
        if (profile.providerId != app.naviamp.domain.provider.ProviderIdAurral)
            return similar.ifEmpty { albumRadioFallback(albumId, count) }
        val seed = knownTracks.load().values.firstOrNull { it.albumId == albumId }
            ?: albumRadioFallback(albumId, 1).firstOrNull()
        return seed?.let { aurralLibraryRadioFallback(it.id, count, similar) }.orEmpty()
    }

    override suspend fun instantMixTracks(trackId: TrackId, count: Int): List<Track> =
        if (profile.providerId == app.naviamp.domain.provider.ProviderIdAurral) trackRadio(trackId, count)
        else similarSongs("getSimilarSongs.view", "similarSongs", trackId.value, count)
            .filterNot { it.id == trackId }

    override suspend fun trackRadio(trackId: TrackId, count: Int): List<Track> {
        val similar = similarSongs("getSimilarSongs.view", "similarSongs", trackId.value, count)
            .filterNot { it.id == trackId }
        return if (profile.providerId == app.naviamp.domain.provider.ProviderIdAurral)
            aurralLibraryRadioFallback(trackId, count, similar)
        else similar.ifEmpty { trackRadioFallback(trackId, count) }
    }

    override suspend fun similarityAdminDiagnostics(): SimilarityAdminDiagnostics {
        if (!profile.nativeAuthentication) return SimilarityAdminDiagnostics(SimilarityAdminStatus.Unavailable)
        if (nativeToken.isNullOrBlank()) return SimilarityAdminDiagnostics(SimilarityAdminStatus.NativeLoginRequired)
        var details = SimilarityAdminDiagnostics(SimilarityAdminStatus.Available)
        try {
            val config = try {
                json.parseToJsonElement(nativeHttpResponse("config/").body).jsonObject["config"] as? JsonObject
                    ?: throw NavidromeException("Invalid admin configuration response")
            } catch (failure: NavidromeHttpException) {
                if (failure.statusCode != 404) throw failure
                null // Older servers may expose plugin inventory without configuration inspection.
            }
            details = details.copy(
                pluginsEnabled = (config?.get("Plugins") as? JsonObject)?.get("Enabled")?.jsonPrimitive?.booleanOrNull,
                externalServicesEnabled = config?.get("EnableExternalServices")?.jsonPrimitive?.booleanOrNull,
                agents = config?.get("Agents")?.let { value ->
                    when (value) {
                        is JsonArray -> value.mapNotNull { it.jsonPrimitive.contentOrNull }
                        else -> value.jsonPrimitive.contentOrNull?.split(',')
                    }?.map { it.trim() }?.filter { it.isNotEmpty() }
                },
            )
            if (details.pluginsEnabled == false) return details
            val inventory = json.parseToJsonElement(nativeHttpResponse("plugin/").body)
            val rows = (inventory as? JsonArray) ?: (inventory as? JsonObject)?.get("data") as? JsonArray
                ?: throw NavidromeException("Invalid plugin inventory response")
            val plugins = rows.map { value ->
                val plugin = value as? JsonObject ?: throw NavidromeException("Invalid plugin row")
                val id = plugin.stringValue("id")?.takeIf { it.isNotBlank() }
                    ?: throw NavidromeException("Missing plugin ID")
                val manifest = (plugin["manifest"] as? JsonObject) ?: plugin.stringValue("manifest")?.let {
                    runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull()
                }
                SimilarityPluginInfo(
                    id = id, name = manifest?.stringValue("name") ?: id,
                    version = manifest?.stringValue("version"),
                    enabled = plugin["enabled"]?.jsonPrimitive?.booleanOrNull,
                    hasError = !plugin.stringValue("lastError").isNullOrBlank(),
                )
            }
            return details.copy(plugins = plugins)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: NavidromeHttpException) {
            return details.copy(status = when (failure.statusCode) {
                401 -> SimilarityAdminStatus.NativeLoginRequired
                403 -> SimilarityAdminStatus.NotAdmin
                404 -> SimilarityAdminStatus.Unavailable
                else -> SimilarityAdminStatus.Failed
            }, httpStatus = failure.statusCode)
        } catch (failure: Exception) {
            return details.copy(status = if (failure.isSimilarityTimeout()) SimilarityAdminStatus.TimedOut else SimilarityAdminStatus.Failed)
        }
    }

    override suspend fun similaritySupport(): app.naviamp.domain.radio.SimilaritySupport = diagnosticRequest {
        val versions = openSubsonicExtensionVersions(failOnError = true).versions
        if (versions.supportsOpenSubsonicExtension("sonicSimilarity", 1)) {
            app.naviamp.domain.radio.SimilaritySupport.Advertised
        } else app.naviamp.domain.radio.SimilaritySupport.Missing
    }

    override suspend fun similarityEndpointTracks(
        trackId: TrackId,
        endpoint: app.naviamp.domain.radio.SimilarityEndpoint,
        count: Int,
    ): List<Track> = diagnosticRequest {
        val response = when (endpoint) {
            app.naviamp.domain.radio.SimilarityEndpoint.Regular -> get(
                "getSimilarSongs.view", mapOf("id" to trackId.value, "count" to count.toString()),
            ).subsonicResponse()["similarSongs"]?.jsonObject?.arrayValue("song").orEmpty()
                .mapNotNull { (it as? JsonObject)?.toTrack() }
            app.naviamp.domain.radio.SimilarityEndpoint.Sonic -> get(
                "getSonicSimilarTracks.view", mapOf("id" to trackId.value, "count" to count.toString()),
            ).subsonicResponse().arrayValue("sonicMatch")
                .mapNotNull { (it as? JsonObject)?.get("entry")?.jsonObject?.toTrack() }
        }
        response
    }

    private suspend fun <T> diagnosticRequest(request: suspend () -> T): T = try {
        request()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: NavidromeException) {
        throw app.naviamp.domain.radio.SimilarityRequestException(
            httpStatus = (failure as? NavidromeHttpException)?.statusCode,
            serverCode = failure.subsonicErrorCode,
        )
    }

    override suspend fun sonicSimilarTracks(trackId: TrackId, count: Int): List<Track> =
        sonicSimilarTrackMatches(trackId, count).map { match -> match.track }

    override suspend fun sonicSimilarTrackMatches(trackId: TrackId, count: Int): List<SonicSimilarTrack> =
        runCatching {
            val response = get(
                endpoint = "getSonicSimilarTracks.view",
                params = mapOf(
                    "id" to trackId.value,
                    "count" to count.coerceAtLeast(1).toString(),
                ),
            )
            response.subsonicResponse()
                .arrayValue("sonicMatch")
                .mapNotNull { match ->
                    val obj = match as? JsonObject ?: return@mapNotNull null
                    obj.get("entry")
                        ?.jsonObject
                        ?.toTrack()
                        ?.let { track ->
                            SonicSimilarTrack(
                                track = track,
                                similarity = obj.doubleValue("similarity"),
                            )
                        }
                }
                .filterNot { it.track.id == trackId }
        }.getOrElse { cause ->
            if (cause is NavidromeException && (cause.subsonicErrorCode == 70 ||
                    cause is NavidromeHttpException && cause.statusCode in listOf(404, 501))) throw UnsupportedOperationException()
            else throw cause
        }

    override suspend fun findSonicPath(
        startTrackId: TrackId,
        endTrackId: TrackId,
        count: Int,
    ): List<SonicPathMatch> =
        runCatching {
            val response = get(
                endpoint = "findSonicPath.view",
                params = mapOf(
                    "startSongId" to startTrackId.value,
                    "endSongId" to endTrackId.value,
                    "count" to count.coerceAtLeast(1).toString(),
                ),
            )
            response.subsonicResponse()
                .arrayValue("sonicMatch")
                .mapNotNull { match ->
                    val obj = match as? JsonObject ?: return@mapNotNull null
                    obj.get("entry")
                        ?.jsonObject
                        ?.toTrack()
                        ?.let { track ->
                            SonicPathMatch(
                                track = track,
                                similarity = obj.doubleValue("similarity"),
                            )
                        }
                }
        }.getOrElse { cause ->
            if (cause is NavidromeException && (cause.subsonicErrorCode == 70 ||
                    cause is NavidromeHttpException && cause.statusCode in listOf(404, 501))) emptyList()
            else throw cause
        }

    override suspend fun lyrics(trackId: TrackId): Lyrics? {
        if (trackId.isDiscoveryPreview()) return null
        val structured = if (supportsSongLyrics != false) {
            try {
                get("getLyricsBySongId.view", buildMap {
                    put("id", trackId.value)
                    if (supportsEnhancedSongLyrics) put("enhanced", "true")
                }).subsonicResponse()["lyricsList"]?.jsonObject?.arrayValue("structuredLyrics").orEmpty()
            } catch (cause: CancellationException) { throw cause }
            catch (cause: NavidromeException) {
                if (cause.subsonicErrorCode != 70 && (cause !is NavidromeHttpException || cause.statusCode !in listOf(404, 501))) throw cause
                supportsSongLyrics = false
                emptyList()
            }
        } else emptyList()
        structured.mapNotNull { (it as? JsonObject)?.toLyrics() }
            .filter { it.kind == null || it.kind == "main" }
            .sortedWith(compareByDescending<Lyrics> { it.hasKaraokeCues }
                .thenByDescending { it.hasTimedLines }.thenByDescending { it.lines.size })
            .firstOrNull()?.let { return it }
        val track = knownTracks.load()[trackId] ?: song(trackId) ?: return null
        val legacy = get("getLyrics.view", mapOf("artist" to track.artistName, "title" to track.title))
            .subsonicResponse()["lyrics"] as? JsonObject ?: return null
        val value = legacy.stringValue("value")?.takeIf { it.isNotBlank() } ?: return null
        return Lyrics(source = LyricsSource.Provider, synced = false,
            lines = value.lines().map { LyricLine(startMillis = null, text = it) },
            displayArtist = legacy.stringValue("artist"), displayTitle = legacy.stringValue("title"))
    }
    override suspend fun reportNowPlaying(trackId: TrackId) {
        if (trackId.isDiscoveryPreview()) return
        if (!supportsPlaybackReport) {
            if (capabilities.supportsPlayReporting) get("scrobble.view", mapOf("id" to trackId.value, "submission" to "false"))
            return
        }
        reportPlayback(
            trackId = trackId,
            state = PlaybackReportState.Starting,
            positionMs = 0,
            ignoreScrobble = true,
        )
    }

    override suspend fun reportLegacyNowPlaying(trackId: TrackId) {
        if (trackId.isDiscoveryPreview()) return
        if (capabilities.supportsPlayReporting) {
            get("scrobble.view", mapOf("id" to trackId.value, "submission" to "false"))
        }
    }

    override suspend fun submitListen(trackId: TrackId, startedAtEpochMillis: Long) {
        if (trackId.isDiscoveryPreview()) return
        if (capabilities.supportsPlayReporting) get("scrobble.view", mapOf(
            "id" to trackId.value, "submission" to "true", "time" to startedAtEpochMillis.toString(),
        ))
    }

    override suspend fun reportPlaybackState(
        trackId: TrackId,
        state: PlaybackReportState,
        positionSeconds: Double?,
        stream: StreamRequest?,
    ) {
        if (trackId.isDiscoveryPreview() || !supportsPlaybackReport) return
        reportPlayback(
            trackId = trackId,
            state = state,
            positionMs = positionSeconds?.takeIf { it >= 0.0 }?.let { (it * 1000).toLong() } ?: 0L,
            ignoreScrobble = true,
        )
    }

    override suspend fun streamUrl(request: StreamRequest): String {
        if (request.trackId.isDiscoveryPreview()) {
            require(aurralDiscovery != null)
            val id = request.trackId.value.removePrefix(DiscoveryPreviewTrackPrefix)
            require(id.toLongOrNull()?.let { it > 0 } == true)
            return "${connection.normalizedBaseUrl}/api/deezer/preview/$id.mp3"
        }
        val params = when (val quality = capabilities.effectiveStreamingQuality(request.quality)) {
            StreamQuality.Original -> mapOf("id" to request.trackId.value, "format" to "raw")
            is StreamQuality.Transcoded -> {
                val format = quality.codec.toNavidromeFormat()
                mapOf(
                    "id" to request.trackId.value,
                    "format" to format,
                    "maxBitRate" to quality.bitrateKbps.toString(),
                )
            }
        } + request.startPositionSeconds
            ?.takeIf { it.isFinite() && it > 0.0 && capabilities.supportsAudioStreamOffset }
            // The server ignores timeOffset for an original file; playback seeks it locally.
            ?.takeIf { request.quality is StreamQuality.Transcoded }
            ?.let { mapOf("timeOffset" to it.toInt().toString()) }
            .orEmpty()

        return url("stream.view", params)
    }

    /**
     * Navidrome sends the original file, and ignores timeOffset, when the requested format is the
     * source's file type and the source bit rate is within maxBitRate. Other servers may transcode
     * such a request, so the rule applies only to a Navidrome server.
     */
    override fun sendsOriginalFile(track: Track, quality: StreamQuality): Boolean {
        val transcoded = capabilities.effectiveStreamingQuality(quality) as? StreamQuality.Transcoded
            ?: return true
        if (!isNavidromeServer) return false
        val audio = track.audioInfo ?: return false
        val sourceSuffix = audio.codec ?: return false
        return sourceSuffix.equals(transcoded.codec.toNavidromeFormat(), ignoreCase = true) &&
            (audio.bitrateKbps ?: 0) <= transcoded.bitrateKbps
    }

    override suspend fun downloadUrl(request: StreamRequest): String {
        require(!request.trackId.isDiscoveryPreview()) { "Samples cannot be downloaded as Library tracks" }
        return when (capabilities.offlineSaveEndpoint(request.quality, profile.originalDownloadsUseStream)) {
            OfflineSaveEndpoint.Download -> url("download.view", mapOf("id" to request.trackId.value))
            OfflineSaveEndpoint.Stream -> streamUrl(request.copy(startPositionSeconds = null))
            null -> throw NavidromeException("Navidrome request failed.", 50)
        }
    }

    override suspend fun setTrackFavorite(trackId: TrackId, favorite: Boolean) = changeFavorite("id", trackId.value, favorite)

    override suspend fun setArtistFavorite(artistId: ArtistId, favorite: Boolean) = changeFavorite("artistId", artistId.value, favorite)

    override suspend fun setAlbumFavorite(albumId: AlbumId, favorite: Boolean) = changeFavorite("albumId", albumId.value, favorite)

    override suspend fun setTrackRating(trackId: TrackId, rating: Int?) {
        val normalizedRating = rating?.coerceIn(1, 5) ?: 0
        get(
            endpoint = "setRating.view",
            params = mapOf(
                "id" to trackId.value,
                "rating" to normalizedRating.toString(),
            ),
        )
    }

    override fun coverArtUrl(coverArtId: String): String =
        coverArtUrl(coverArtId, CoverArtSize.Thumbnail)

    override fun coverArtUrl(coverArtId: String, size: CoverArtSize): String =
        if (aurralDiscovery != null && (coverArtId.startsWith("https://") || coverArtId.startsWith("http://"))) coverArtId else url(
            "getCoverArt.view",
            mapOf(
                "id" to coverArtId,
                "size" to size.pixels.toString(),
            ),
        )

    override fun artworkCacheKey(url: String): String {
        if (!ownsUrl(url)) return url
        val queryStart = url.indexOf('?')
        if (queryStart < 0) return url
        val stableQuery = url.substring(queryStart + 1)
            .split('&')
            .filterNot { parameter ->
                when (parameter.substringBefore('=').lowercase()) {
                    "t", "s", "p", "apikey" -> true
                    else -> false
                }
            }
            .joinToString("&")
        return "${url.substring(0, queryStart)}?$stableQuery"
    }

    /** The same cover at every `size`; only this server's artwork URLs are reduced. */
    override fun artworkIdentityKey(url: String): String {
        val key = artworkCacheKey(url)
        if (!ownsUrl(key)) return key
        val queryStart = key.indexOf('?')
        if (queryStart < 0) return key
        val query = key.substring(queryStart + 1).split('&')
            .filterNot { parameter -> parameter.substringBefore('=').equals("size", ignoreCase = true) }
            .joinToString("&")
        return "${key.substring(0, queryStart)}?$query"
    }

    fun ownsUrl(url: String): Boolean =
        url.startsWith("${connection.normalizedBaseUrl}/", ignoreCase = true)

    suspend fun bytes(url: String): ByteArray? =
        httpClient.getBytes(url, headers = customHeaders)

    override suspend fun bytesForOwnedUrl(url: String): ByteArray? =
        if (!ownsUrl(url)) null
        else if (aurralDiscovery?.ownsDiscoveryCoverUrl(url) == true) aurralDiscovery.discoveryCoverBytes(url)
        else bytes(url)

    suspend fun download(url: String, writeChunk: suspend (bytes: ByteArray, count: Int) -> Unit): Boolean =
        httpClient.download(url, headers = customHeaders, writeChunk = writeChunk)

    override suspend fun downloadStream(
        url: String,
        httpClient: SharedHttpClient,
        writeChunk: suspend (bytes: ByteArray, count: Int) -> Unit,
    ): Boolean =
        if (ownsUrl(url)) {
            download(url, writeChunk)
        } else {
            httpClient.download(url, writeChunk = writeChunk)
        }

    override suspend fun streamTrackBytes(
        request: StreamRequest,
        rangeHeader: String?,
        headOnly: Boolean,
        onResponse: suspend (ProviderMediaByteResponse) -> Unit,
        writeChunk: suspend (bytes: ByteArray, count: Int) -> Unit,
    ): Boolean = httpClient.stream(
        url = streamUrl(request),
        headers = customHeaders + listOfNotNull(rangeHeader?.let { "Range" to it }).toMap(),
        headOnly = headOnly,
        onResponse = onResponse,
        writeChunk = writeChunk,
    )

    private suspend fun similarSongs(endpoint: String, responseKey: String, id: String, count: Int): List<Track> =
        try {
            get(endpoint, mapOf("id" to id, "count" to count.coerceAtLeast(1).toString()))
                .subsonicResponse()[responseKey]?.jsonObject?.arrayValue("song").orEmpty()
                .mapNotNull { (it as? JsonObject)?.toTrack() }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: NavidromeException) {
            if (error.subsonicErrorCode == 70 || (error is NavidromeHttpException && error.statusCode in listOf(404, 501))) emptyList()
            else throw error
        }

    private suspend fun artistRadioFallback(artistId: ArtistId, count: Int, excludedAlbumId: AlbumId? = null): List<Track> {
        val albums = get("getArtist.view", mapOf("id" to artistId.value))
            .subsonicResponse()["artist"]?.jsonObject?.arrayValue("album").orEmpty()
            .mapNotNull { (it as? JsonObject)?.toAlbum() }
            .filterNot { it.id == excludedAlbumId }.shuffled().take(8)
        val tracks = mutableListOf<Track>()
        for (candidate in albums) {
            tracks += album(candidate.id).tracks
            if (tracks.size >= count) break
        }
        return tracks.distinctBy { it.id }.shuffled().take(count.coerceAtLeast(1))
    }

    private suspend fun albumRadioFallback(albumId: AlbumId, count: Int): List<Track> =
        album(albumId).tracks.shuffled().take(count.coerceAtLeast(1))

    private suspend fun aurralLibraryRadioFallback(trackId: TrackId, count: Int, similar: List<Track> = emptyList()): List<Track> {
        val known = knownTracks.load()[trackId]
        val seed = if (known == null || known.genres.isEmpty()) {
            try { song(trackId) ?: known } catch (failure: NavidromeException) {
                if (!failure.isUnsupportedRadioCatalog()) throw failure
                known
            }
        } else known
        seed ?: return emptyList()
        val target = count.coerceIn(1, 300)
        val fetchCount = (target * 6).coerceIn(80, 300)
        val genreMatches = similar.toMutableList()
        val recommended = app.naviamp.domain.radio.libraryRadioMixTracks(seed, genreMatches, count = target)
        if (!app.naviamp.domain.radio.libraryRadioMixNeedsMoreCandidates(seed, recommended, target)) return recommended
        for (genre in seed.genres.map(String::trim).filter(String::isNotEmpty).distinctBy(String::lowercase).take(3)) {
            genreMatches += optionalRadioCatalog { randomSongs(fetchCount, genre = genre) }
                // Guard servers ignoring the filter when returned tags explicitly disagree.
                .filter { it.genres.isEmpty() || it.genres.any { tag -> tag.equals(genre, ignoreCase = true) } }
                .shuffled()
        }
        val matched = app.naviamp.domain.radio.libraryRadioMixTracks(seed, genreMatches, count = target)
        if (!app.naviamp.domain.radio.libraryRadioMixNeedsMoreCandidates(seed, matched, target)) return matched
        // Missing/sparse tags must not trap Radio on the seed artist. Fill from the same selected
        // Library scope, still applying the shared artist cap and retaining genre priority.
        val library = optionalRadioCatalog { randomSongs(fetchCount) }.shuffled()
        val mixed = app.naviamp.domain.radio.libraryRadioMixTracks(seed, genreMatches, library, count = target)
        if (mixed.size >= target) return mixed
        return app.naviamp.domain.radio.libraryRadioMixTracks(seed, genreMatches, library,
            fallbackTracks = trackRadioFallback(trackId, target), count = target)
    }

    private suspend fun optionalRadioCatalog(load: suspend () -> List<Track>): List<Track> =
        try { load() } catch (failure: NavidromeException) {
            if (failure.isUnsupportedRadioCatalog()) emptyList() else throw failure
        }

    private fun NavidromeException.isUnsupportedRadioCatalog(): Boolean =
        subsonicErrorCode == 70 || this is NavidromeHttpException && statusCode in listOf(404, 501)

    private suspend fun trackRadioFallback(trackId: TrackId, count: Int): List<Track> {
        val seed = knownTracks.load()[trackId] ?: song(trackId) ?: return emptyList()
        val albumTracks = seed.albumId?.let { album(it).tracks }.orEmpty().filterNot { it.id == trackId }
        val remaining = (count - albumTracks.size).coerceAtLeast(0)
        val artistTracks = if (remaining > 0) seed.artistId?.let {
            artistRadioFallback(it, remaining, excludedAlbumId = seed.albumId)
        }.orEmpty() else emptyList()
        return (albumTracks + artistTracks).distinctBy { it.id }.filterNot { it.id == trackId }.shuffled().take(count.coerceAtLeast(1))
    }
    private suspend fun song(trackId: TrackId): Track? {
        val response = get(
            endpoint = "getSong.view",
            params = mapOf("id" to trackId.value),
        )
        return response.subsonicResponse()["song"]?.jsonObject?.toTrack()
    }

    internal fun canonicalIdMigrationSupport(): NavidromeCanonicalIdMigrationSupport =
        canonicalIdMigrationSupport

    private suspend fun openSubsonicExtensionVersions(failOnError: Boolean = false): OpenSubsonicExtensions =
        try {
            val response = get("getOpenSubsonicExtensions.view")
            OpenSubsonicExtensions(
                versions = response.subsonicResponse()
                    .arrayValue("openSubsonicExtensions")
                    .mapNotNull { extension ->
                        val item = extension as? JsonObject ?: return@mapNotNull null
                        val name = item.stringValue("name") ?: return@mapNotNull null
                        name to item.extensionVersions()
                    }
                    .toMap(),
                loaded = true,
            )
        } catch (cancelled: CancellationException) { throw cancelled } catch (failure: Exception) {
            if (failOnError) throw failure
            OpenSubsonicExtensions(emptyMap(), loaded = false)
        }

    private data class OpenSubsonicExtensions(
        val versions: Map<String, List<Int>>,
        val loaded: Boolean,
    )

    private fun Map<String, List<Int>>.supportsOpenSubsonicExtension(name: String, minimumVersion: Int): Boolean =
        this[name].orEmpty().any { version -> version >= minimumVersion }

    private fun JsonObject.extensionVersions(): List<Int> =
        arrayValue("versions").mapNotNull { version ->
            version.jsonPrimitive.intOrNull ?: version.jsonPrimitive.contentOrNull?.toIntOrNull()
        }.ifEmpty {
            listOfNotNull(intValue("version"))
        }

    private suspend fun reportPlayback(
        trackId: TrackId,
        state: PlaybackReportState,
        positionMs: Long,
        ignoreScrobble: Boolean,
    ) {
        get(
            endpoint = "reportPlayback.view",
            params = buildMap {
                put("mediaId", trackId.value)
                put("mediaType", "song")
                put("positionMs", positionMs.coerceAtLeast(0L).toString())
                put("state", state.providerValue)
                put("ignoreScrobble", ignoreScrobble.toString())
            },
        )
    }

    private suspend fun artistInfo(artistId: ArtistId): ArtistInfo? {
        val info = artistInfoObject(artistId, count = 0, includeNotPresent = false)
            ?: return null

        return ArtistInfo(
            biography = info.stringValue("biography"),
            smallImageUrl = info.stringValue("smallImageUrl"),
            mediumImageUrl = info.stringValue("mediumImageUrl"),
            largeImageUrl = info.stringValue("largeImageUrl"),
            musicBrainzId = info.metadataStringValue("musicBrainzId"),
        )
    }

    override suspend fun albumInfo(albumId: AlbumId): AlbumInfo? {
        val info = get("getAlbumInfo2.view", mapOf("id" to albumId.value))
            .subsonicResponse()["albumInfo"] as? JsonObject ?: return null
        return AlbumInfo(
            notes = info.metadataStringValue("notes"),
            musicBrainzId = info.metadataStringValue("musicBrainzId"),
            smallImageUrl = info.metadataStringValue("smallImageUrl"),
            mediumImageUrl = info.metadataStringValue("mediumImageUrl"),
            largeImageUrl = info.metadataStringValue("largeImageUrl"),
        ).takeIf { albumInfo ->
            albumInfo.notes != null ||
                albumInfo.musicBrainzId != null ||
                albumInfo.smallImageUrl != null ||
                albumInfo.mediumImageUrl != null ||
                albumInfo.largeImageUrl != null
        }
    }

    private suspend fun artistInfoObject(
        artistId: ArtistId,
        count: Int,
        includeNotPresent: Boolean,
    ): JsonObject? {
        val response = get(
            endpoint = "getArtistInfo2.view",
            params = mapOf(
                "id" to artistId.value,
                "count" to count.coerceIn(0, 50).toString(),
                "includeNotPresent" to includeNotPresent.toString(),
            ),
        )
        return response.subsonicResponse()["artistInfo2"]?.jsonObject
    }

    private suspend fun get(
        endpoint: String,
        params: Map<String, String> = emptyMap(),
    ): JsonObject =
        get(endpoint, params.entries.map { it.key to it.value })

    private suspend fun get(
        endpoint: String,
        params: List<Pair<String, String>>,
    ): JsonObject = checkedSubsonicRoot(getBody(endpoint, params))

    private suspend fun getBody(
        endpoint: String,
        params: List<Pair<String, String>>,
    ): String =
        if (supportsFormPost) {
            httpClient.postForm(
                "${connection.normalizedBaseUrl}/rest/$endpoint",
                (authParams.toList() + params).toQueryString(),
                customHeaders,
            )
        } else httpClient.get(url(endpoint, params), headers = customHeaders)

    private fun checkedSubsonicRoot(body: String): JsonObject {
        val root = json.parseToJsonElement(body).jsonObject
        val response = root["subsonic-response"]?.jsonObject
            ?: throw NavidromeException("Response was not a Subsonic response.")
        val status = response.stringValue("status")

        if (status == "failed") {
            val error = response["error"]?.jsonObject
            val message = error?.stringValue("message") ?: "Navidrome request failed."
            val code = error?.intValue("code")
            throw NavidromeException(
                when (code) {
                    43, 44 -> if (connection.authenticationMode == SubsonicAuthApiKey) "connection_api_key_invalid" else message
                    else -> if (connection.authenticationMode == SubsonicAuthApiKey && connection.token.isNotBlank()) {
                        message.replace(connection.token, "<redacted>")
                            .replace(connection.token.urlEncode(), "<redacted>")
                    } else message
                },
                code,
            )
        }

        return root
    }

    private suspend fun postNativeJson(endpoint: String, body: String): JsonObject =
        nativeJsonRequest {
            httpClient.postJsonResponse(
                url = nativeApiUrl(endpoint),
                body = body,
                headers = customHeaders + nativeAuthHeaders(),
            )
        }

    private suspend fun getNativeJson(endpoint: String): JsonObject =
        nativeJsonRequest {
            nativeHttpResponse(endpoint)
        }

    private suspend fun nativeHttpResponse(endpoint: String): NavidromeHttpResponse =
        try {
            httpClient.getResponse(
                url = nativeApiUrl(endpoint),
                headers = customHeaders + nativeAuthHeaders(),
            ).also(::retainNativeToken)
        } catch (error: NavidromeHttpException) {
            if (error.statusCode == 401) nativeToken = null
            throw error
        }

    private suspend fun putNativeJson(endpoint: String, body: String): JsonObject =
        nativeJsonRequest {
            httpClient.putJsonResponse(
                url = nativeApiUrl(endpoint),
                body = body,
                headers = customHeaders + nativeAuthHeaders(),
            )
        }

    private suspend fun nativeJsonRequest(request: suspend () -> NavidromeHttpResponse): JsonObject =
        try {
            nativeJsonResponse(request())
        } catch (error: NavidromeHttpException) {
            if (error.statusCode == 401) {
                nativeToken = null
                throw NavidromeException(
                    "Your Navidrome smart playlist session expired. Enter your password to reconnect smart playlists.",
                )
            }
            throw error
        }

    private fun nativeJsonResponse(response: NavidromeHttpResponse): JsonObject {
        retainNativeToken(response)
        // Native collection endpoints such as GET /api/playlist return a bare JSON array.
        return when (val body = json.parseToJsonElement(response.body)) {
            is JsonArray -> JsonObject(mapOf("data" to body))
            else -> body.jsonObject
        }
    }

    private fun retainNativeToken(response: NavidromeHttpResponse) {
        response.header(NavidromeNativeAuthorizationHeader)
            ?.removePrefix("Bearer ")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.let { refreshedToken -> nativeToken = refreshedToken }
    }

    private fun JsonObject.toNativeDataObject(): JsonObject =
        this["data"]?.jsonObject ?: this

    private fun nativeAuthHeaders(): Map<String, String> {
        requireNativeSmartPlaylists()
        val token = nativeToken?.takeIf { it.isNotBlank() }
            ?: throw NavidromeException("Reconnect to Navidrome with your password before saving smart playlists.")
        return mapOf(NavidromeNativeAuthorizationHeader to "Bearer $token")
    }

    private fun requireNativeSmartPlaylists() {
        if (!profile.nativeSmartPlaylists) {
            throw UnsupportedOperationException("Smart playlists are not supported by $displayName.")
        }
    }

    private fun JsonObject.subsonicResponse(): JsonObject =
        this["subsonic-response"]?.jsonObject
            ?: throw NavidromeException("Response was not a Subsonic response.")

    private fun url(
        endpoint: String,
        params: Map<String, String> = emptyMap(),
    ): String =
        url(endpoint, params.entries.map { it.key to it.value })

    private fun url(
        endpoint: String,
        params: List<Pair<String, String>>,
    ): String {
        val allParams = authParams.toList() + params
        return "${connection.normalizedBaseUrl}/rest/$endpoint?${allParams.toQueryString()}"
    }

    private fun nativeApiUrl(endpoint: String): String =
        "${connection.normalizedBaseUrl}/api/${endpoint.trimStart('/')}"

    private fun SmartPlaylistDefinition.withSelectedMusicFolderScope(): SmartPlaylistDefinition {
        val targetLibraryIds = normalizedMusicFolderIds(libraryIds ?: selectedMusicFolderIds)
        if (targetLibraryIds.isEmpty()) return copy(libraryIds = null)
        if (rules.any { it.isLibraryScopeRule() }) return copy(libraryIds = null)
        val scopedRules = when (match) {
            SmartPlaylistMatch.All -> rules
            SmartPlaylistMatch.Any -> listOf(SmartPlaylistGroup(SmartPlaylistMatch.Any, rules))
        }
        return copy(
            match = SmartPlaylistMatch.All,
            rules = listOf(selectedMusicFolderRule(targetLibraryIds)) + scopedRules,
            libraryIds = null,
        )
    }

    private fun SmartPlaylistDefinition.withoutLibraryScopeForEditing(): SmartPlaylistDefinition {
        if (match != SmartPlaylistMatch.All || rules.isEmpty()) return this
        val firstRule = rules.first()
        val scopedLibraryIds = firstRule.libraryScopeIds()?.toList() ?: return this
        val userRules = rules.drop(1)
        if (userRules.isEmpty()) return this
        val wrappedAny = userRules.singleOrNull() as? SmartPlaylistGroup
        return if (wrappedAny?.match == SmartPlaylistMatch.Any) {
            copy(match = SmartPlaylistMatch.Any, rules = wrappedAny.rules, libraryIds = scopedLibraryIds)
        } else {
            copy(match = SmartPlaylistMatch.All, rules = userRules, libraryIds = scopedLibraryIds)
        }
    }

    private fun selectedMusicFolderRule(libraryIds: List<String>): SmartPlaylistRule =
        if (libraryIds.size == 1) {
            SmartPlaylistCondition(
                operator = SmartPlaylistOperator.Is,
                field = SmartPlaylistFields.LibraryId,
                value = SmartPlaylistValue.Number(libraryIds.single().toLongOrNull() ?: 0L),
            )
        } else {
            SmartPlaylistGroup(
                match = SmartPlaylistMatch.Any,
                rules = libraryIds.map { musicFolderId ->
                    SmartPlaylistCondition(
                        operator = SmartPlaylistOperator.Is,
                        field = SmartPlaylistFields.LibraryId,
                        value = SmartPlaylistValue.Number(musicFolderId.toLongOrNull() ?: 0L),
                    )
                },
            )
        }

    private fun SmartPlaylistRule.isLibraryScopeRule(): Boolean =
        when (this) {
            is SmartPlaylistCondition -> field == SmartPlaylistFields.LibraryId
            is SmartPlaylistGroup -> rules.any { it.isLibraryScopeRule() }
        }

    private fun SmartPlaylistRule.libraryScopeIds(): Set<String>? =
        when (this) {
            is SmartPlaylistCondition -> {
                if (operator == SmartPlaylistOperator.Is && field == SmartPlaylistFields.LibraryId) {
                    value.musicFolderIdValue()?.let { setOf(it) }
                } else {
                    null
                }
            }
            is SmartPlaylistGroup -> {
                val ids = rules.map { it.libraryScopeIds() }
                if (ids.any { it == null }) null else ids.filterNotNull().flatten().toSet()
            }
        }

    private fun SmartPlaylistValue.musicFolderIdValue(): String? =
        when (this) {
            is SmartPlaylistValue.Number -> value.toString()
            is SmartPlaylistValue.Text -> value.trim().takeIf { it.isNotEmpty() }
            else -> null
        }

    private fun SmartPlaylistDefinition.toNativePlaylistBody(): JsonObject =
        buildJsonObject {
            put("name", name.trim())
            comment?.trim()?.takeIf { it.isNotBlank() }?.let { put("comment", it) }
            isPublic?.let { put("public", it) }
            put("rules", toRulesJsonElement())
        }

    private val authParams: Map<String, String>
        get() = buildMap {
            if (connection.authenticationMode == SubsonicAuthApiKey) {
                if (connection.token.isBlank()) throw NavidromeException("connection_api_key_required")
                put("apiKey", connection.token)
            } else if (connection.token.isNotBlank()) {
                put("u", connection.username)
                put("t", connection.token)
                put("s", connection.salt)
            } else {
                put("u", connection.username)
                val password = connection.password?.takeIf(String::isNotBlank)
                    ?: throw NavidromePasswordRequiredException()
                put("p", "enc:" + password.encodeToByteArray().joinToString("") {
                    it.toUByte().toString(16).padStart(2, '0')
                })
            }
            put("v", profile.apiVersion)
            put("c", NaviampClientName)
            put("f", "json")
        }

    private fun internetRadioParams(
        name: String,
        streamUrl: String,
        homePageUrl: String?,
    ): List<Pair<String, String>> =
        buildList {
            add("name" to name)
            add("streamUrl" to streamUrl)
            // Subsonic requests use homepageUrl; responses use homePageUrl.
            // An explicit empty value clears the homepage when editing a station.
            homePageUrl?.trim()?.let {
                add("homepageUrl" to it)
            }
        }

    private fun AudioCodec.toNavidromeFormat(): String =
        when (this) {
            AudioCodec.Opus -> "opus"
            AudioCodec.Mp3 -> "mp3"
            AudioCodec.Aac -> "aac"
        }

    private fun JsonObject.toAlbum(): Album {
        val editionYear = releaseYearValue() ?: intValue("maxYear") ?: intValue("minYear")
        val explicitOriginalYear = originalReleaseYearValue()
            ?: intValue("maxOriginalYear")
            ?: intValue("minOriginalYear")
        val legacyYearCandidate = intValue("year")
            ?.takeIf { it > 0 && this["releaseDate"] is JsonObject }
        val albumArtistName = stringValue("artist") ?: stringValue("albumArtist") ?: "Unknown Artist"
        return Album(
            id = AlbumId(stringValue("id") ?: throw NavidromeException("Album is missing an id.")),
            title = stringValue("name") ?: stringValue("title") ?: "Unknown Album",
            artistName = albumArtistName,
            coverArtId = stringValue("coverArt"),
            recentlyAddedAtIso8601 = stringValue("created"),
            playCount = intValue("playCount"),
            lastPlayedAtIso8601 = stringValue("played"),
            releaseYear = editionYear,
            originalReleaseYear = explicitOriginalYear ?: legacyYearCandidate,
            favoritedAtIso8601 = stringValue("starred"),
            releaseTypes = arrayValue("releaseTypes").mapNotNull { value ->
                runCatching { value.jsonPrimitive.contentOrNull }.getOrNull()
            }.filter { it.isNotBlank() }.distinct(),
            explicitStatus = when (stringValue("explicitStatus")?.lowercase()) {
                "explicit" -> AlbumExplicitStatus.Explicit
                "clean" -> AlbumExplicitStatus.Clean
                else -> AlbumExplicitStatus.Unknown
            },
            artistCredits = structuredArtistCredits().ifEmpty {
                listOfNotNull(
                    albumArtistName.trim().takeIf { it.isNotEmpty() && it != "Unknown Artist" }?.let { artistName ->
                        ArtistCredit(
                            id = (stringValue("artistId") ?: stringValue("albumArtistId"))
                                ?.trim()
                                ?.takeIf { it.isNotEmpty() }
                                ?.let(::ArtistId),
                            name = artistName,
                        )
                    },
                )
            },
        )
    }

    private fun JsonObject.toArtist(): Artist =
        Artist(
            id = app.naviamp.domain.ArtistId(
                stringValue("id") ?: throw NavidromeException("Artist is missing an id."),
            ),
            name = stringValue("name") ?: "Unknown Artist",
            favoritedAtIso8601 = stringValue("starred"),
        )

    /** The native list's smart playlist ids, or null when the native API could not answer. */
    private suspend fun smartPlaylistIds(): Set<String>? =
        try {
            nativePlaylistObjects(getNativeJson("playlist"))
                .filter { it.isSmartPlaylistObject() }
                .mapNotNull { it.stringValue("id") }
                .toSet()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }

    private fun nativePlaylistObjects(response: JsonObject): List<JsonObject> {
        fun JsonObject.playlistArray(key: String): List<JsonObject>? =
            (this[key] as? JsonArray)?.mapNotNull { it as? JsonObject }

        val data = response["data"]
        return when (data) {
            is JsonArray -> data.mapNotNull { it as? JsonObject }
            is JsonObject -> data.playlistArray("playlists")
                ?: data.playlistArray("items")
                ?: data.playlistArray("rows")
                ?: listOf(data)
            else -> response.playlistArray("playlists")
                ?: response.playlistArray("items")
                ?: response.playlistArray("rows")
                ?: emptyList()
        }
    }

    private fun JsonObject.isSmartPlaylistObject(): Boolean =
        this["rules"]?.let { it != kotlinx.serialization.json.JsonNull } == true ||
            this["validUntil"]?.let { it != kotlinx.serialization.json.JsonNull } == true ||
            booleanValue("smart") == true ||
            booleanValue("smartPlaylist") == true ||
            stringValue("type")?.equals("smart", ignoreCase = true) == true

    private fun JsonObject.toPlaylist(forceSmart: Boolean = false): Playlist =
        Playlist(
            id = stringValue("id") ?: throw NavidromeException("Playlist is missing an id."),
            name = stringValue("name") ?: "Playlist",
            trackCount = intValue("songCount") ?: 0,
            durationSeconds = intValue("duration"),
            coverArtId = stringValue("coverArt"),
            isSmart = forceSmart || isSmartPlaylistObject(),
            comment = stringValue("comment"),
            owner = stringValue("owner"),
            public = booleanValue("public"),
            // OpenSubsonic supplies per-playlist edit permission. The legacy user
            // playlistRole describes creation, not editing existing playlists.
            canEdit = if (forceSmart || isSmartPlaylistObject()) false else {
                booleanValue("readonly")?.not()
                    ?: (stringValue("owner")?.let { it == authenticatedUsername } ?: true)
            },
            // Generated smart-playlist tracks are read-only through OpenSubsonic,
            // while their owner can still manage rules and delete the playlist.
            canManage = if (forceSmart || isSmartPlaylistObject()) {
                stringValue("owner")?.let { it == authenticatedUsername }
                    ?: (booleanValue("readonly")?.not() ?: true)
            } else {
                booleanValue("readonly")?.not()
                    ?: (stringValue("owner")?.let { it == authenticatedUsername } ?: true)
            },
            changedIso8601 = stringValue("changed"),
        )

    private fun JsonObject.toInternetRadioStation(): InternetRadioStation =
        InternetRadioStation(
            id = stringValue("id") ?: throw NavidromeException("Internet radio station is missing an id."),
            name = stringValue("name") ?: "Internet Radio",
            streamUrl = stringValue("streamUrl") ?: throw NavidromeException("Internet radio station is missing a stream URL."),
            homePageUrl = stringValue("homePageUrl")?.trim()?.takeIf { it.isNotBlank() },
            coverArtUrl = stringValue("coverArt")?.takeIf(String::isNotBlank)?.let { coverArtUrl(it) },
        )

    private fun JsonObject.toTrack(): Track =
        Track(
            id = TrackId(stringValue("id") ?: throw NavidromeException("Track is missing an id.")),
            title = stringValue("title") ?: "Unknown Track",
            artistId = stringValue("artistId")?.let { ArtistId(it) },
            artistName = stringValue("artist") ?: "Unknown Artist",
            albumId = stringValue("albumId")?.let { AlbumId(it) },
            albumTitle = stringValue("album"),
            albumReleaseYear = intValue("year"),
            originalReleaseYear = originalReleaseYearValue(),
            durationSeconds = intValue("duration"),
            coverArtId = stringValue("coverArt"),
            audioInfo = AudioInfo(
                codec = stringValue("suffix")?.uppercase(),
                bitrateKbps = intValue("bitRate"),
                contentType = stringValue("contentType"),
                bitDepth = intValue("bitDepth"),
                samplingRateHz = intValue("samplingRate"),
                sizeBytes = longValue("size"),
            ),
            replayGain = replayGainValue(),
            favoritedAtIso8601 = stringValue("starred"),
            userRating = intValue("userRating")?.takeIf { it in 1..5 },
            bpm = intValue("bpm"),
            moods = moodValues(),
            genres = genreValues(),
            playCount = intValue("playCount"),
            lastPlayedAtIso8601 = stringValue("played")
                ?: stringValue("lastPlayed")
                ?: stringValue("lastPlayedAt"),
            musicFolderId = stringValue("musicFolderId"),
            artistCredits = structuredArtistCredits(),
            discNumber = intValue("discNumber")?.takeIf { it > 0 },
            trackNumber = (intValue("track") ?: intValue("trackNumber"))?.takeIf { it > 0 },
            discTitle = stringValue("discSubtitle")?.trim()?.takeIf(String::isNotEmpty),
        ).also { track ->
            while (true) {
                val current = knownTracks.load()
                val updated = (current - track.id + (track.id to track)).entries
                    .toList().takeLast(256).associate { it.key to it.value }
                if (knownTracks.compareAndSet(current, updated)) break
            }
        }

    private fun JsonObject.structuredArtistCredits(): List<ArtistCredit> =
        arrayValue("artists")
            .mapNotNull { value ->
                val artist = value as? JsonObject ?: return@mapNotNull null
                val name = artist.stringValue("name")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: return@mapNotNull null
                ArtistCredit(
                    id = artist.stringValue("id")?.trim()?.takeIf { it.isNotEmpty() }?.let(::ArtistId),
                    name = name,
                )
            }
            .distinctBy { credit -> credit.id?.value ?: credit.name.lowercase() }

    private suspend fun <T> forSelectedMusicFolders(
        block: suspend (musicFolderId: String?) -> List<T>,
    ): List<T> =
        if (selectedMusicFolderIds.isEmpty()) {
            block(null)
        } else {
            selectedMusicFolderIds.flatMap { musicFolderId -> block(musicFolderId) }
        }

    private fun JsonObject.moodValues(): List<String> {
        val arrayValues = arrayValue("mood").mapNotNull { value ->
            runCatching { value.jsonPrimitive.contentOrNull }.getOrNull()
                ?: (value as? JsonObject)?.stringValue("name")
                ?: (value as? JsonObject)?.stringValue("value")
        }
        val scalarValues = stringValue("mood")
            ?.split(",", ";")
            ?.map { it.trim() }
            .orEmpty()
        return (arrayValues + scalarValues)
            .filter { it.isNotBlank() }
            .distinct()
    }

    private fun JsonObject.genreValues(): List<String> =
        buildList {
            stringValue("genre")?.trim()?.takeIf(String::isNotEmpty)?.let(::add)
            arrayValue("genres").forEach { value ->
                val name = (value as? JsonObject)?.stringValue("name")
                    ?: runCatching { value.jsonPrimitive.contentOrNull }.getOrNull()
                name?.trim()?.takeIf(String::isNotEmpty)?.let(::add)
            }
        }.distinctBy(String::lowercase)

    private fun JsonObject.replayGainValue(): ReplayGain? {
        val replayGain = this["replayGain"]?.jsonObject
        fun value(vararg keys: String): Double? =
            keys.firstNotNullOfOrNull { key ->
                replayGain?.doubleValue(key) ?: doubleValue(key)
            }

        val trackGain = value("trackGain", "trackGainDb", "replayGainTrackGain", "replaygainTrackGain")
        val albumGain = value("albumGain", "albumGainDb", "replayGainAlbumGain", "replaygainAlbumGain")
        val trackPeak = value("trackPeak", "replayGainTrackPeak", "replaygainTrackPeak")
        val albumPeak = value("albumPeak", "replayGainAlbumPeak", "replaygainAlbumPeak")
        if (trackGain == null && albumGain == null && trackPeak == null && albumPeak == null) return null
        return ReplayGain(
            trackGainDb = trackGain,
            albumGainDb = albumGain,
            trackPeak = trackPeak,
            albumPeak = albumPeak,
        )
    }

    private fun JsonObject.toLyrics(): Lyrics? {
        val lineArray = this["line"] as? JsonArray ?: return null
        val lines = lineArray
            .mapNotNull { it as? JsonObject }
            .mapNotNull { line ->
                val value = line.stringValue("value")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                LyricLine(
                    startMillis = line.longValue("start"),
                    text = value,
                )
            }
        if (lines.isEmpty()) return null
        return Lyrics(
            source = LyricsSource.Provider,
            synced = booleanValue("synced") ?: lines.any { it.startMillis != null },
            lines = lines,
            displayArtist = stringValue("displayArtist"),
            displayTitle = stringValue("displayTitle"),
            language = stringValue("lang"),
            offsetMillis = normalizedOpenSubsonicLyricsOffsetMillis(),
            kind = stringValue("kind"),
            agents = agents(),
            cueLines = cueLines(),
        )
    }

    private fun JsonObject.normalizedOpenSubsonicLyricsOffsetMillis(): Int =
        // OpenSubsonic offset is positive when lyrics should appear sooner; Naviamp's UI offset
        // is positive when timestamps should be delayed.
        -(intValue("offset") ?: 0)

    private fun JsonObject.agents(): List<LyricAgent> =
        arrayValue("agents")
            .mapNotNull { it as? JsonObject }
            .mapNotNull { agent ->
                LyricAgent(
                    id = agent.stringValue("id") ?: return@mapNotNull null,
                    name = agent.stringValue("name"),
                    role = agent.stringValue("role"),
                )
            }

    private fun JsonObject.cueLines(): List<LyricCueLine> =
        arrayValue("cueLine")
            .mapNotNull { it as? JsonObject }
            .mapNotNull { cueLine ->
                LyricCueLine(
                    lineIndex = cueLine.intValue("index") ?: return@mapNotNull null,
                    startMillis = cueLine.longValue("start"),
                    endMillis = cueLine.longValue("end"),
                    text = cueLine.stringValue("value") ?: return@mapNotNull null,
                    agentId = cueLine.stringValue("agentId"),
                    cues = cueLine.arrayValue("cue")
                        .mapNotNull { it as? JsonObject }
                        .mapNotNull { cue ->
                            LyricCue(
                                startMillis = cue.longValue("start"),
                                endMillis = cue.longValue("end"),
                                text = cue.stringValue("value") ?: return@mapNotNull null,
                                byteStart = cue.intValue("byteStart"),
                                byteEnd = cue.intValue("byteEnd"),
                            )
                        },
                )
            }
}


interface NavidromeHttpClient {
    suspend fun deleteJson(url: String, headers: Map<String, String> = emptyMap()): String =
        throw UnsupportedOperationException()
    suspend fun postForm(url: String, body: String, headers: Map<String, String> = emptyMap()): String =
        throw UnsupportedOperationException()
    suspend fun get(url: String): String
    suspend fun get(url: String, headers: Map<String, String>): String = get(url)
    suspend fun getResponse(url: String, headers: Map<String, String> = emptyMap()): NavidromeHttpResponse =
        NavidromeHttpResponse(get(url, headers))
    suspend fun postJson(url: String, body: String, headers: Map<String, String> = emptyMap()): String {
        throw UnsupportedOperationException("POST is not supported by this Navidrome HTTP client.")
    }
    suspend fun postJsonResponse(
        url: String,
        body: String,
        headers: Map<String, String> = emptyMap(),
    ): NavidromeHttpResponse = NavidromeHttpResponse(postJson(url, body, headers))
    suspend fun putJson(url: String, body: String, headers: Map<String, String> = emptyMap()): String {
        throw UnsupportedOperationException("PUT is not supported by this Navidrome HTTP client.")
    }
    suspend fun putJsonResponse(
        url: String,
        body: String,
        headers: Map<String, String> = emptyMap(),
    ): NavidromeHttpResponse = NavidromeHttpResponse(putJson(url, body, headers))
    suspend fun getBytes(url: String, headers: Map<String, String> = emptyMap()): ByteArray? {
        throw UnsupportedOperationException("Binary GET is not supported by this Navidrome HTTP client.")
    }
    suspend fun download(
        url: String,
        headers: Map<String, String> = emptyMap(),
        writeChunk: suspend (bytes: ByteArray, count: Int) -> Unit,
    ): Boolean {
        throw UnsupportedOperationException("Streaming download is not supported by this Navidrome HTTP client.")
    }
    suspend fun stream(
        url: String,
        headers: Map<String, String>,
        headOnly: Boolean,
        onResponse: suspend (ProviderMediaByteResponse) -> Unit,
        writeChunk: suspend (bytes: ByteArray, count: Int) -> Unit,
    ): Boolean = throw UnsupportedOperationException("Cast streaming is not supported by this Navidrome HTTP client.")
}

data class NavidromeHttpResponse(
    val body: String,
    val headers: Map<String, String> = emptyMap(),
    val statusCode: Int = 200,
) {
    fun header(name: String): String? =
        headers.entries.firstOrNull { (key, _) -> key.equals(name, ignoreCase = true) }?.value
}

internal const val NavidromeNativeAuthorizationHeader = "x-nd-authorization"

data class NavidromeApiCall(
    val method: String,
    val endpoint: String,
    val sanitizedUrl: String,
    val startedAtEpochMillis: Long,
    val durationMillis: Long,
    val success: Boolean,
    val errorMessage: String?,
)

@OptIn(ExperimentalAtomicApi::class)
object NavidromeApiCallHistory {
    private const val MaxCalls = 150
    private val calls = AtomicReference<List<NavidromeApiCall>>(emptyList())

    fun record(call: NavidromeApiCall) {
        while (true) {
            val current = calls.load()
            val updated = (current + call).takeLast(MaxCalls)
            if (calls.compareAndSet(current, updated)) return
        }
    }

    fun recent(limit: Int = 50): List<NavidromeApiCall> =
        calls.load().takeLast(limit.coerceAtLeast(0)).asReversed()
}

fun recordNavidromeApiCall(
    url: String,
    method: String = "GET",
    startedAt: Long,
    durationMillis: Long,
    success: Boolean,
    errorMessage: String?,
) {
    app.naviamp.domain.diagnostics.NaviampLog.log(navidromeCallEvent(url, method, success, durationMillis))
    NavidromeApiCallHistory.record(
        NavidromeApiCall(
            method = method,
            endpoint = url.substringBefore("?").trimEnd('/').substringAfterLast('/').ifBlank { "unknown" },
            sanitizedUrl = url.sanitizedNavidromeUrl(),
            startedAtEpochMillis = startedAt,
            durationMillis = durationMillis.coerceAtLeast(0),
            success = success,
            errorMessage = errorMessage.sanitizedNavidromeErrorMessage(),
        ),
    )
}

internal fun String?.sanitizedNavidromeErrorMessage(): String? {
    val message = this?.trim().orEmpty()
    if (message.isEmpty()) return null
    val normalized = message.lowercase()
    if (
        "tls" in normalized ||
        "ssl" in normalized ||
        "certificate" in normalized ||
        "nsurlerrordomain code=-1200" in normalized
    ) {
        return "TLS request failed."
    }
    val containsSensitiveStructure = listOf(
        "://",
        "userinfo=",
        "nsunderlyingerror",
        "nsurlerror",
        "peertrust",
        "<sectrustref",
        "\n",
        "\r",
    ).any { marker -> message.contains(marker, ignoreCase = true) }
    return if (message.length <= 240 && !containsSensitiveStructure) message else "Request failed."
}

open class NavidromeException(
    message: String,
    val subsonicErrorCode: Int? = null,
) : RuntimeException(message), app.naviamp.domain.source.ProviderCredentialFailure, ProviderFailure {
    /** Subsonic code 40 is "wrong username or password"; every other code leaves the password in doubt. */
    override val credentialRejected: Boolean get() = subsonicErrorCode == 40

    /** Without a code the answer was not understood, so it may not be the server's. */
    override val failureKind: ProviderFailureKind get() = when (subsonicErrorCode) {
        null -> ProviderFailureKind.Connection
        in 40..44 -> ProviderFailureKind.SignIn
        70 -> ProviderFailureKind.Gone
        else -> ProviderFailureKind.Refused
    }
}

class NavidromePasswordRequiredException :
    NavidromeException(ConnectionPasswordRequiredStatus, 41)

/** Marks the next page of a complete listing that began with the native API. */
private const val NativeListingToken = "native"

private const val NavidromeEmptyArtistIndexMessage = "Library not found or empty"

class NavidromeHttpException(
    val statusCode: Int,
    val responseBody: String? = null,
    /** The response asked for HTTP Basic sign-in, which a proxy does and Navidrome does not. */
    val basicSignInRequested: Boolean = false,
) :
    NavidromeException("Navidrome returned HTTP $statusCode.") {
    override val credentialRejected: Boolean get() = statusCode == 401 && !basicSignInRequested

    /** Navidrome reports refusals inside a normal answer, so any other status comes from a proxy or an outage. */
    override val failureKind: ProviderFailureKind get() =
        if (statusCode == 401 || statusCode == 407) ProviderFailureKind.SignIn else ProviderFailureKind.Connection
}

class NavidromeRateLimitException(
    val retryAtEpochMillis: Long,
    message: String,
) : NavidromeException(message)

private fun List<Pair<String, String>>.toQueryString(): String =
    joinToString("&") { (key, value) ->
        "${key.urlEncode()}=${value.urlEncode()}"
    }

private fun String.sanitizedNavidromeUrl(): String =
    runCatching {
        val pathAndQuery = substringAfter("://", this).substringAfter("/", "")
        val path = pathAndQuery.substringBefore("?")
        val query = pathAndQuery.substringAfter("?", missingDelimiterValue = "")
            .split("&")
            .filter { it.isNotBlank() }
            .joinToString("&") { rawParam ->
                val key = rawParam.substringBefore("=")
                if (key in SensitiveNavidromeQueryKeys) {
                    "$key=<redacted>"
                } else {
                    rawParam
                }
            }
        buildString {
            append("/")
            append(path)
            if (query.isNotBlank()) {
                append("?")
                append(query)
            }
        }
    }.getOrDefault("<unparseable url>")

private val SensitiveNavidromeQueryKeys = setOf("u", "t", "s", "p", "apiKey")

private fun JsonObject.stringValue(key: String): String? =
    runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()

private fun JsonObject.metadataStringValue(key: String): String? =
    runCatching { this[key]?.jsonPrimitive?.takeIf { it.isString }?.contentOrNull }
        .getOrNull()
        ?.takeIf(String::isNotBlank)

private fun JsonObject.intValue(key: String): Int? =
    stringValue(key)?.toIntOrNull()

private fun JsonObject.originalReleaseYearValue(): Int? =
    ((this["originalReleaseDate"] as? JsonObject)?.intValue("year")
        ?: intValue("originalYear")
        ?: stringValue("originalDate")?.take(4)?.toIntOrNull())
        ?.takeIf { it > 0 }

private fun JsonObject.releaseYearValue(): Int? =
    ((this["releaseDate"] as? JsonObject)?.intValue("year") ?: intValue("year"))
        ?.takeIf { it > 0 }

private fun JsonObject.longValue(key: String): Long? =
    this[key]?.jsonPrimitive?.longOrNull ?: stringValue(key)?.toLongOrNull()

private fun JsonObject.doubleValue(key: String): Double? =
    this[key]?.jsonPrimitive?.doubleOrNull ?: stringValue(key)?.toDoubleOrNull()

private fun JsonObject.booleanValue(key: String): Boolean? =
    this[key]?.jsonPrimitive?.booleanOrNull ?: stringValue(key)?.toBooleanStrictOrNull()

private fun JsonObject.arrayValue(key: String): JsonArray =
    this[key] as? JsonArray ?: JsonArray(emptyList())
