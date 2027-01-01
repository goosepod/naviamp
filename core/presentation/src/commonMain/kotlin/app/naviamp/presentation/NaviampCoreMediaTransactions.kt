package app.naviamp.presentation
import app.naviamp.domain.radio.radioDiagnostics
import app.naviamp.domain.radio.whileOffline
import app.naviamp.domain.radio.radioSimilarityMethod

import app.naviamp.app.NaviampLivePlaybackController
import app.naviamp.app.NaviampPlaybackQueueCoordinator
import app.naviamp.app.NaviampRecentRadioStreamController
import app.naviamp.domain.Album
import app.naviamp.domain.Artist
import app.naviamp.domain.Track
import app.naviamp.domain.cache.ProviderResponseService
import app.naviamp.domain.home.FavoriteArtistActivityRepository
import app.naviamp.domain.library.FavoriteRepository
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.savingHearts
import app.naviamp.domain.playback.EmptyPlaybackProfileRepository
import app.naviamp.domain.playback.PlaybackProfile
import app.naviamp.domain.playback.PlaybackProfileRepository
import app.naviamp.domain.playback.PlaybackProfileTarget
import app.naviamp.domain.playback.PlaybackProfileTargetType
import app.naviamp.domain.playback.PlaybackState
import app.naviamp.domain.queue.PlaybackQueue
import app.naviamp.domain.queue.PlaybackQueueGroup
import app.naviamp.domain.media.favoriteAlbumUpdate
import app.naviamp.domain.media.favoriteArtistUpdate
import app.naviamp.domain.media.favoriteTrackUpdate
import app.naviamp.domain.media.resolveTrackArtistNavigation
import app.naviamp.domain.radio.RadioService
import app.naviamp.domain.radio.SeededRadioBuildResult
import app.naviamp.domain.radio.SeededRadioRequest
import app.naviamp.domain.radio.albumHomeMixSeededRadioRequest
import app.naviamp.domain.radio.albumMixSeededRadioRequest
import app.naviamp.domain.radio.albumSeededRadioRequest
import app.naviamp.domain.radio.artistMixSeededRadioRequest
import app.naviamp.domain.radio.artistSeededRadioRequest
import app.naviamp.domain.radio.decadeRecentRadioStream
import app.naviamp.domain.radio.genreMixRadioRequest
import app.naviamp.domain.radio.genreRecentRadioStream
import app.naviamp.domain.radio.libraryRecentRadioStream
import app.naviamp.domain.radio.popularTracksRadioRequest
import app.naviamp.domain.radio.seededRadioBuildResult
import app.naviamp.domain.radio.trackRadioRequest
import app.naviamp.domain.radio.withRadioCoverArtIds
import app.naviamp.domain.radio.sessionSubtitle
import app.naviamp.ui.sessionSubtitleLabel
import app.naviamp.domain.Genre
import app.naviamp.domain.settings.RecentRadioStream
import app.naviamp.domain.settings.effectiveSonicSimilarityEnabled
import app.naviamp.ui.NaviampHomeScreenUi
import app.naviamp.ui.NaviampPlaylistChoiceUi
import app.naviamp.ui.NaviampQueueUndoKind
import app.naviamp.ui.NaviampStatusMessage
import app.naviamp.ui.SharedHomeCollectionSectionUi
import app.naviamp.ui.SharedMediaItemKind
import app.naviamp.ui.SharedMediaItemUi
import app.naviamp.ui.withRecentRadioStreams
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex

fun interface NaviampCoreExternalUriPort {
    fun open(uri: String)
}

/** One Core-owned transaction for every action that replaces the active track queue. */
class NaviampCoreQueuePlaybackController(
    private val playback: NaviampLivePlaybackController,
    private val queue: NaviampPlaybackQueueCoordinator,
    private val effects: NaviampCorePlaybackEffectPort,
    private val publishNowPlaying: () -> Unit,
    private val openNowPlaying: () -> Unit,
    private val activeSourceId: () -> String? = { null },
    private val profiles: PlaybackProfileRepository = EmptyPlaybackProfileRepository,
    private val undo: NaviampCoreQueueUndoController? = null,
) {
    fun play(
        tracks: List<Track>,
        index: Int = 0,
        shuffle: Boolean = false,
        groupTarget: PlaybackProfileTarget? = null,
        groupLabel: String = "",
        downloadedOnly: Boolean = false,
        /** A profile chosen elsewhere (a Connect controller's) that replaces this device's saved one. */
        groupProfile: PlaybackProfile? = null,
    ): Boolean {
        if (downloadedOnly && !effects.capabilities.supportsDownloadedOnly) return false
        val selected = if (shuffle) tracks.shuffled() else tracks
        if (selected.isEmpty()) return false
        val profile = groupTarget?.let { target ->
            groupProfile?.normalized()
                ?: activeSourceId()?.let { sourceId -> profiles.playbackProfile(sourceId, target) }
        }
        val group = if (groupTarget != null) {
            PlaybackQueueGroup(
                id = "${groupTarget.type}:${groupTarget.id}",
                target = groupTarget,
                label = groupLabel,
                startIndex = 0,
                endIndexExclusive = selected.size,
                profile = profile ?: PlaybackProfile(),
                shuffled = shuffle,
            )
        } else {
            null
        }
        val requestedQueue = PlaybackQueue(
            tracks = selected,
            currentIndex = index.coerceIn(selected.indices),
            groups = listOfNotNull(group),
        )
        val capture = undo?.capture()
        val update = queue.replaceQueue(requestedQueue)
        undo?.record(capture, NaviampQueueUndoKind.ReplacedQueue, update.queue, capture?.state?.queue?.current?.title)
        if (downloadedOnly) {
            playback.updateCurrentTrack(update.queue.current)
            effects.playDownloadedQueueSelection(update.queue, update.queue.currentIndex)
        } else {
            if (update.changed) effects.applyQueue(update.queue, update.clearPreparedNext)
            playback.updateCurrentTrack(update.queue.current)
            effects.playQueueSelection(update.queue, update.queue.currentIndex)
        }
        publishNowPlaying()
        openNowPlaying()
        return true
    }

    fun addToQueue(
        tracks: List<Track>,
        groupTarget: PlaybackProfileTarget,
        groupLabel: String,
        groupProfile: PlaybackProfile? = null,
    ) = queue.appendTracks(
        tracksToAdd = tracks,
        label = "tracks",
        group = savedProfileGroup(groupTarget, groupLabel, groupProfile),
    )

    fun playNext(
        tracks: List<Track>,
        groupTarget: PlaybackProfileTarget,
        groupLabel: String,
        groupProfile: PlaybackProfile? = null,
    ) = queue.playNextTracks(
        tracksToAdd = tracks,
        label = "tracks",
        group = savedProfileGroup(groupTarget, groupLabel, groupProfile),
    )

    private fun savedProfileGroup(
        target: PlaybackProfileTarget,
        label: String,
        override: PlaybackProfile? = null,
    ): PlaybackQueueGroup? {
        val profile = override?.normalized() ?: activeSourceId()?.let { profiles.playbackProfile(it, target) }
        return PlaybackQueueGroup(
            id = "${target.type}:${target.id}",
            target = target,
            label = label,
            startIndex = 0,
            endIndexExclusive = 0,
            profile = profile ?: PlaybackProfile(),
        )
    }
}

interface NaviampCoreTrackFavoriteTransactions {
    /**
     * Makes [track] a favorite, or no longer one, on its server, in the storage, in the queue and on every page. Returns
     * whether that is done; not when the user switched to another server meanwhile, though the first one has the change.
     */
    suspend fun setTrackFavorite(track: Track, favorite: Boolean, showsFailure: Boolean = true): Boolean
}

interface NaviampCoreTrackRadioTransactions {
    suspend fun startTrackRadio(seed: Track): Boolean
    suspend fun addTrackRadio(seed: Track, playNext: Boolean)
}

/** Shared media transactions used by every route; only final audio/URI effects cross the host boundary. */
class NaviampCoreMediaTransactions(
    /** The app's own: a heart that was asked for is changed and saved also when the caller stops. */
    private val scope: CoroutineScope,
    private val stateStore: NaviampCoreStateStore,
    private val busyIndicator: NaviampCoreBusyIndicator,
    private val providerSource: NaviampCoreMediaProviderSource,
    private val registry: NaviampCoreMediaRegistry,
    private val playback: NaviampLivePlaybackController,
    private val queue: NaviampPlaybackQueueCoordinator,
    private val effects: NaviampCorePlaybackEffectPort,
    private val queuePlayback: NaviampCoreQueuePlaybackController,
    private val downloads: NaviampCoreDownloadsController,
    private val mediaDetails: NaviampCoreMediaDetailController,
    private val recentRadioStreams: NaviampRecentRadioStreamController,
    private val externalUri: NaviampCoreExternalUriPort,
    private val favoritedAtIso8601: () -> String,
    private val publishNowPlaying: () -> Unit,
    private val openNowPlaying: () -> Unit,
    private val selectRadioSeed: (List<Track>) -> Track? = { tracks -> tracks.randomOrNull() },
    private val favoriteArtistActivity: FavoriteArtistActivityRepository? = null,
    /** One came or went, or its radio was played, which their order can depend on. */
    private val onFavoriteArtistsChanged: () -> Unit = {},
    private val savedFavorites: FavoriteRepository? = null,
    private val providerResponses: ProviderResponseService? = null,
    private val queueUndo: NaviampCoreQueueUndoController? = null,
    private val onAlbumDownloadFinished: (Album, NaviampCoreDownloadOutcome) -> Unit = { _, _ -> },
    /** A playlist's songs changed and the result was not read; Add to playlists must read it again. */
    private val onPlaylistContentsChanged: (app.naviamp.domain.provider.MediaProvider, String) -> Unit = { _, _ -> },
) : NaviampCoreTrackRadioTransactions, NaviampCoreTrackFavoriteTransactions {
    private val trackRadioBuild = Mutex()
    fun play(tracks: List<Track>, index: Int = 0, shuffle: Boolean = false) {
        if (!queuePlayback.play(tracks, index, shuffle)) publish(NaviampStatusMessage.NoTracksAvailable)
    }

    suspend fun replayRecentRadio(stream: RecentRadioStream) {
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (!queuePlayback.play(stream.sessionTracks.map { it.toTrack() })) return
        publishRecentRadio(recentRadioStreams.remember(stream))
    }

    fun playAlbum(
        album: Album,
        tracks: List<Track>,
        shuffle: Boolean = false,
        index: Int = 0,
        profile: PlaybackProfile? = null,
    ) {
        if (!queuePlayback.play(
                tracks = tracks,
                index = index,
                shuffle = shuffle,
                groupTarget = PlaybackProfileTarget(PlaybackProfileTargetType.Album, album.id.value),
                groupLabel = album.title,
                groupProfile = profile,
            )
        ) {
            publish(NaviampStatusMessage.NoTracksAvailable)
        }
    }

    /** Plays a playlist as one profile group, like [playAlbum]; the same path serves local and Connect starts. */
    fun playPlaylist(
        playlistId: String,
        playlistName: String,
        tracks: List<Track>,
        shuffle: Boolean = false,
        index: Int = 0,
        profile: PlaybackProfile? = null,
    ) {
        if (!queuePlayback.play(
                tracks = tracks,
                index = index,
                shuffle = shuffle,
                groupTarget = PlaybackProfileTarget(PlaybackProfileTargetType.Playlist, playlistId),
                groupLabel = playlistName,
                groupProfile = profile,
            )
        ) {
            publish(NaviampStatusMessage.NoTracksAvailable)
        }
    }

    /**
     * Adds [tracks] straight after the current song when [next], otherwise at the end of the queue.
     * An album or playlist ([groupTarget]) joins as one group, so its profile applies as it would
     * from its page. True when the queue changed.
     */
    fun enqueue(
        tracks: List<Track>,
        next: Boolean,
        groupTarget: PlaybackProfileTarget? = null,
        groupLabel: String = "",
    ): Boolean {
        val update = when {
            groupTarget == null && next -> queue.playNextTracks(tracks, "tracks")
            groupTarget == null -> queue.appendTracks(tracks, "tracks")
            next -> queuePlayback.playNext(tracks, groupTarget, groupLabel)
            else -> queuePlayback.addToQueue(tracks, groupTarget, groupLabel)
        }
        apply(update)
        return update.tracksChanged
    }

    fun playNext(tracks: List<Track>) = apply(queue.playNextTracks(tracks, "tracks"))
    fun playNextTrack(track: Track) = apply(queue.playNextTrack(track))
    fun addToQueue(tracks: List<Track>) = apply(queue.appendTracks(tracks, "tracks"))

    fun addAlbumToQueue(album: Album, tracks: List<Track>, profile: PlaybackProfile? = null) = apply(
        queuePlayback.addToQueue(
            tracks = tracks,
            groupTarget = PlaybackProfileTarget(PlaybackProfileTargetType.Album, album.id.value),
            groupLabel = album.title,
            groupProfile = profile,
        ),
    )

    /** Plays a whole album next as one album group, so its profile and album defaults apply. */
    fun playAlbumNext(album: Album, tracks: List<Track>, profile: PlaybackProfile? = null) = apply(
        queuePlayback.playNext(
            tracks = tracks,
            groupTarget = PlaybackProfileTarget(PlaybackProfileTargetType.Album, album.id.value),
            groupLabel = album.title,
            groupProfile = profile,
        ),
    )

    fun addPlaylistToQueue(
        playlistId: String,
        playlistName: String,
        tracks: List<Track>,
        profile: PlaybackProfile? = null,
    ) = apply(
        queuePlayback.addToQueue(
            tracks = tracks,
            groupTarget = PlaybackProfileTarget(PlaybackProfileTargetType.Playlist, playlistId),
            groupLabel = playlistName,
            groupProfile = profile,
        ),
    )

    override suspend fun startTrackRadio(seed: Track): Boolean {
        if (stateStore.state.value.shell.connect.remotePlaybackAuthorityActive) return false
        if (!trackRadioBuild.tryLock()) return false
        return try {
            val settings = stateStore.state.value.shell.playback.settings
            startSeededMix(
                trackRadioRequest(seed, settings.effectiveSonicSimilarityEnabled()),
                preserveCurrentSeed = true,
            ) { recordTrackArtistRadioPlayed(seed) }
        } finally {
            trackRadioBuild.unlock()
        }
    }

    override suspend fun addTrackRadio(seed: Track, playNext: Boolean) {
        val provider = radioProviderOrPublish() ?: return
        busyIndicator.during(app.naviamp.ui.NaviampBusyMessage.LoadingTrackRadio.label) {
            runCatching {
                val settings = stateStore.state.value.shell.playback.settings
                RadioService(provider, count = settings.radioMinimumTracks, tuning = settings.radioTuning,
                    onSimilarityResult = { recordRadioDiagnostics(it.radioDiagnostics()) })
                    .trackRadio(seed, settings.effectiveSonicSimilarityEnabled())
            }.onSuccess { if (playNext) playNext(it) else addToQueue(it) }
                .onFailure { publish(NaviampStatusMessage.RadioFailed) }
        }
    }

    suspend fun startAlbumRadio(album: Album, recentStream: RecentRadioStream? = null) {
        val (seed, loadedTracks) = albumRadioSeed(album) ?: return
        val request = albumSeededRadioRequest(album, seed, loadedTracks)
        startSeededMix(if (recentStream == null) request else request.copy(recentRadioStream = recentStream))
    }

    /**
     * Resolves the seed track of a Home "Mixes for you" tile, or publishes why there is none.
     * The seed is resolved before playback is routed so a Connect target receives seed-track radio.
     */
    suspend fun albumMixSeed(album: Album): Track? = albumRadioSeed(album)?.first

    /** Plays a Home "Mixes for you" tile locally as a similar-songs station seeded from [seed]. */
    suspend fun startAlbumMix(album: Album, seed: Track) {
        startSeededMix(
            albumHomeMixSeededRadioRequest(
                album,
                seed,
                stateStore.state.value.shell.playback.settings.effectiveSonicSimilarityEnabled(),
            ),
        )
    }

    private suspend fun albumRadioSeed(album: Album): Pair<Track, List<Track>>? {
        val cachedTracks = registry.albumDetails?.takeIf { it.album.id == album.id }?.tracks.orEmpty()
            .ifEmpty { registry.tracks().filter { it.albumId == album.id } }
        val loadedTracks = if (cachedTracks.isNotEmpty()) {
            cachedTracks
        } else {
            val provider = radioProviderOrPublish() ?: return null
            runCatching { provider.album(album.id).tracks }
                .getOrElse { publish(NaviampStatusMessage.RadioFailed); return null }
        }
        val seed = selectRadioSeed(loadedTracks)
        if (seed == null) publish(NaviampStatusMessage.NoTracksToPlay(album.title))
        return seed?.let { it to loadedTracks }
    }

    /**
     * [stillWanted] is checked after the seed lookup, which can be slow: a request that was
     * overtaken meanwhile leaves the queue alone and returns false.
     */
    suspend fun startArtistRadio(artist: Artist, stillWanted: () -> Boolean = { true }): Boolean {
        val cachedPopularTracks = registry.artistPopularTracks.takeIf {
            registry.artistDetails?.artist?.id == artist.id
        }.orEmpty()
        val popularTracks = if (cachedPopularTracks.isNotEmpty()) {
            cachedPopularTracks
        } else {
            val provider = radioProviderOrPublish() ?: return false
            runCatching {
                val albums = provider.artist(artist.id).albums
                val album = albums.randomOrNull() ?: return@runCatching emptyList()
                provider.album(album.id).tracks
            }.getOrElse {
                if (stillWanted()) publish(NaviampStatusMessage.RadioFailed)
                return false
            }
        }
        if (!stillWanted()) return false
        val seed = selectRadioSeed(popularTracks)
        if (seed == null) {
            publish(NaviampStatusMessage.NoTracksToPlay(artist.name))
            return false
        }
        // The seeded-mix transaction reports whether a queue was actually started.
        return startSeededMix(artistSeededRadioRequest(artist, seed)) { recordArtistRadioPlayed(artist) }
    }

    suspend fun startLibraryRadio() {
        val provider = radioProviderOrPublish() ?: return
        val seed = runCatching { selectRadioSeed(provider.tracks(limit = 50)) }
            .getOrElse { return publish(NaviampStatusMessage.RadioFailed) }
            ?: return publish(NaviampStatusMessage.NoTracksAvailable)
        startSeededMix(
            SeededRadioRequest(
                label = "Library Radio",
                seedTrack = seed,
                recentRadioStream = libraryRecentRadioStream(),
                loadRest = { it.libraryRadio() },
            ),
        )
    }

    /**
     * Returns whether a genre station was started, for callers that report the outcome.
     * [stillWanted] is checked after the seed lookup, as for [startArtistRadio].
     */
    suspend fun startGenreRadio(genre: String, stillWanted: () -> Boolean = { true }): Boolean {
        val provider = radioProviderOrPublish() ?: return false
        val seed = runCatching {
            val album = provider.albumsByGenre(genre, limit = 10).randomOrNull()
                ?: return@runCatching null
            selectRadioSeed(provider.album(album.id).tracks)
        }.getOrElse {
            if (stillWanted()) publish(NaviampStatusMessage.RadioFailed)
            return false
        }
        if (!stillWanted()) return false
        if (seed == null) {
            publish(NaviampStatusMessage.NoTracksAvailable)
            return false
        }
        return startSeededMix(
            SeededRadioRequest(
                label = "$genre radio",
                seedTrack = seed,
                recentRadioStream = genreRecentRadioStream(Genre(genre)),
                loadRest = { it.genreRadio(genre) },
            ),
        )
    }

    suspend fun startDecadeRadio(fromYear: Int, toYear: Int) {
        val provider = radioProviderOrPublish() ?: return
        val label = "$fromYear–$toYear radio"
        val seed = runCatching {
            val album = provider.albumsByYear(fromYear, toYear, limit = 10).randomOrNull()
                ?: return@runCatching null
            selectRadioSeed(provider.album(album.id).tracks)
        }.getOrElse { return publish(NaviampStatusMessage.RadioFailed) }
            ?: return publish(NaviampStatusMessage.NoTracksAvailable)
        startSeededMix(
            SeededRadioRequest(
                label = label,
                seedTrack = seed,
                recentRadioStream = decadeRecentRadioStream(fromYear, toYear),
                loadRest = { it.decadeRadio(fromYear, toYear) },
            ),
        )
    }

    suspend fun startArtistMix(artists: List<Artist>, seedTracks: List<Track>) {
        val seed = seedTracks.firstOrNull() ?: return publish(NaviampStatusMessage.MatchedSeedsRequired)
        startSeededMix(artistMixSeededRadioRequest(artists, seed, seedTracks))
    }

    suspend fun startPopularTracksRadio(tracks: List<Track>) {
        val distinctTracks = tracks.distinctBy(Track::id)
        val selectedSeed = selectRadioSeed(distinctTracks)
        val orderedTracks = selectedSeed?.let { seed -> listOf(seed) + distinctTracks.filterNot { it.id == seed.id } }
            ?: distinctTracks
        val request = popularTracksRadioRequest(orderedTracks)
            ?: return publish(NaviampStatusMessage.NoTracksAvailable)
        startSeededMix(request)
    }

    suspend fun startAlbumMix(albums: List<Album>, seedTracks: List<Track>) {
        val seed = seedTracks.firstOrNull() ?: return publish(NaviampStatusMessage.MatchedSeedsRequired)
        startSeededMix(albumMixSeededRadioRequest(albums, seed, seedTracks))
    }

    suspend fun startGenreMix(genres: List<Genre>) {
        val provider = radioProviderOrPublish() ?: return
        val request = genreMixRadioRequest(genres)
        val seed = runCatching {
            val genre = genres.randomOrNull()?.name ?: return@runCatching null
            val album = provider.albumsByGenre(genre, limit = 10).randomOrNull()
                ?: return@runCatching null
            selectRadioSeed(provider.album(album.id).tracks)
        }.getOrElse { return publish(NaviampStatusMessage.RadioFailed) }
            ?: return publish(NaviampStatusMessage.NoTracksAvailable)
        startSeededMix(
            SeededRadioRequest(
                label = request.label,
                seedTrack = seed,
                recentRadioStream = request.recentRadioStream,
                loadRest = request.loadTracks,
            ),
        )
    }

    suspend fun startRandomAlbumRadio() {
        val provider = radioProviderOrPublish() ?: return
        val albumAndTracks = runCatching {
            val album = provider.albumList(app.naviamp.domain.provider.AlbumListType.Random, 1).firstOrNull()
                ?: return@runCatching null
            album to provider.album(album.id).tracks
        }.getOrElse { return publish(NaviampStatusMessage.RadioFailed) }
            ?: return publish(NaviampStatusMessage.NoTracksAvailable)
        val (album, tracks) = albumAndTracks
        val seed = selectRadioSeed(tracks) ?: return publish(NaviampStatusMessage.NoTracksToPlay(album.title))
        startSeededMix(app.naviamp.domain.radio.randomAlbumSeededRadioRequest(album, seed))
    }

    fun download(label: String, tracks: List<Track>) {
        downloads.requestDownload(label, tracks)
    }

    /** Downloads [album] from its page; how it ends is reported back to that album's page. */
    fun downloadAlbum(album: Album, tracks: List<Track>) {
        mediaDetails.showAlbumDownloadResult(album.id.value, null)
        downloads.requestDownload(album.title, tracks) { outcome -> onAlbumDownloadFinished(album, outcome) }
    }

    suspend fun addToPlaylist(tracks: List<Track>, choice: NaviampPlaylistChoiceUi) {
        val provider = playlistEditProviderOrPublish() ?: return
        runCatching { provider.addTracksToPlaylist(choice.id, tracks.map(Track::id)) }
            .onSuccess {
                onPlaylistContentsChanged(provider, choice.id)
                downloads.playlistTracksChanged(choice.id)
                publish(NaviampStatusMessage.AddedToPlaylist(choice.name))
            }
            .onFailure { publish(NaviampStatusMessage.PlaylistFailed) }
    }

    suspend fun createPlaylist(tracks: List<Track>, requestedName: String) {
        val provider = playlistEditProviderOrPublish() ?: return
        val name = requestedName.trim()
        if (name.isEmpty()) return publish(NaviampStatusMessage.PlaylistNameBlank)
        runCatching { provider.createPlaylist(name, tracks.map(Track::id)) }
            .onSuccess { publish(NaviampStatusMessage.PlaylistCreated(name)) }
            .onFailure { publish(NaviampStatusMessage.PlaylistFailed) }
    }

    suspend fun toggleFavorite(track: Track) {
        setTrackFavorite(track, favorite = track.favoritedAtIso8601 == null)
    }

    override suspend fun setTrackFavorite(track: Track, favorite: Boolean, showsFailure: Boolean): Boolean {
        fun fail(message: NaviampStatusMessage): Boolean {
            if (showsFailure) publish(message)
            return false
        }
        val provider = providerSource.current() ?: return fail(NaviampStatusMessage.ConnectionRequired)
        val sourceId = activeSourceId()
        val session = stateStore.state.value.vehicleSourceKey()
        fun isSameSession() = session == stateStore.state.value.vehicleSourceKey() && providerSource.isCurrent(provider)
        val updated = changeFavorite(sourceId, FavoriteKind.Track, track.id.value, Track::favoritedAtIso8601) {
            favoriteTrackUpdate(provider, track, favoritedAtIso8601(), favorite)
        }.getOrElse { return isSameSession() && fail(NaviampStatusMessage.FavoriteFailed) }
            ?: return isSameSession() && fail(NaviampStatusMessage.FavoritesUnsupported)
        if (sourceId != activeSourceId()) return false
        registry.updateTrack(updated)
        downloads.trackFavoriteChanged(updated)
        updateTrackFavoriteUi(updated.id.value, favorite)
        // The queue may be another one by now, or that of the device this one controls.
        if (!isSameSession()) return false
        val update = queue.updateTrack(updated)
        if (update.changed) effects.applyQueue(update.queue, update.clearPreparedNext)
        if (playback.state.value.currentTrack?.id == updated.id) playback.updateCurrentTrack(updated)
        publishNowPlaying()
        return true
    }

    /** Reverses the state the user saw: a saved copy of the album may hold an older one. */
    suspend fun toggleFavorite(album: Album, shownAsFavorite: Boolean) {
        val provider = providerOrPublish() ?: return
        val sourceId = activeSourceId()
        val updated = changeFavorite(sourceId, FavoriteKind.Album, album.id.value, Album::favoritedAtIso8601) {
            favoriteAlbumUpdate(provider, album, favoritedAtIso8601(), favorite = !shownAsFavorite)?.also {
                // Home rebuilds from these saved lists, which would bring the old heart back.
                runCatching { providerResponses?.updateAlbumFavorite(provider, it) }
            }
        }.getOrElse { return publish(NaviampStatusMessage.FavoriteFailed) } ?: return publish(NaviampStatusMessage.FavoritesUnsupported)
        if (sourceId != activeSourceId()) return
        registry.updateAlbum(updated)
        updateAlbumFavoriteUi(updated.id.value, updated.favoritedAtIso8601 != null)
    }

    /** Reverses the state the user saw: a saved copy of the artist may hold an older one. */
    suspend fun toggleFavorite(artist: Artist, shownAsFavorite: Boolean) {
        val provider = providerOrPublish() ?: return
        val sourceId = activeSourceId()
        val updated = changeFavorite(sourceId, FavoriteKind.Artist, artist.id.value, Artist::favoritedAtIso8601,
            saveMore = { hearts, source -> hearts.saveArtistNames(source, listOf(artist)) },
        ) {
            favoriteArtistUpdate(provider, artist, favoritedAtIso8601(), favorite = !shownAsFavorite)
        }.getOrElse { return publish(NaviampStatusMessage.FavoriteFailed) } ?: return publish(NaviampStatusMessage.FavoritesUnsupported)
        if (sourceId != activeSourceId()) return
        registry.updateArtist(updated)
        updateArtistFavoriteUi(updated.id.value, updated.favoritedAtIso8601 != null)
        onFavoriteArtistsChanged()
    }

    /** The change of a heart that runs last, by its server, kind and ID. */
    private val favoriteChanges = mutableMapOf<Triple<String?, FavoriteKind, String>, Job>()

    /**
     * Has the server [change] the heart of one item, and saves it. The page must not show it before that, or rows that are
     * loaded just then could bring the old heart back. Once asked for, this goes on to its end although the caller stops,
     * and the next change of the same item waits for it, so that server and storage end with the same one.
     *
     * Returns the changed item, null when the server cannot do it, or the failure.
     */
    private suspend fun <T : Any> changeFavorite(
        sourceId: String?, kind: FavoriteKind, id: String, favoritedAt: (T) -> String?,
        saveMore: suspend (FavoriteRepository, sourceId: String) -> Unit = { _, _ -> },
        change: suspend () -> T?,
    ): Result<T?> {
        val key = Triple(sourceId, kind, id)
        val before = favoriteChanges[key]
        val work = scope.async(start = CoroutineStart.LAZY) {
            before?.join()
            val changed = runCatching { change() }
            // A request that the server's connection cancelled has failed; this work itself has not.
            currentCoroutineContext().ensureActive()
            changed.getOrNull()?.let { saveFavorite(sourceId, kind, id, favoritedAt(it), saveMore) }
            if (favoriteChanges[key] === currentCoroutineContext()[Job]) favoriteChanges -= key
            changed
        }
        favoriteChanges[key] = work
        // It starts here, and may be done without a pause.
        return work.await().also { currentCoroutineContext().ensureActive() }
    }

    private suspend fun saveFavorite(
        sourceId: String?, kind: FavoriteKind, id: String, favoritedAtIso8601: String?,
        saveMore: suspend (FavoriteRepository, sourceId: String) -> Unit,
    ) {
        if (sourceId == null || savedFavorites == null) return
        val failure = savingHearts(kind) {
            savedFavorites.setFavorite(sourceId, kind, id, favoritedAtIso8601)
            saveMore(savedFavorites, sourceId)
        }
        if (sourceId != activeSourceId()) return
        // The server has the change, so the lists show it although their saved rows do not.
        if (failure == null) registry.dropUnsavedFavorite(sourceId, kind, id)
        else registry.keepUnsavedFavorite(sourceId, kind, id, favoritedAtIso8601)
    }

    suspend fun openAlbum(track: Track) {
        val id = track.albumId ?: return publish(NaviampStatusMessage.AlbumUnavailable)
        mediaDetails.execute(
            NaviampCoreCommand.Media.ItemAction(
                app.naviamp.ui.NaviampMediaItemActionRequest(
                    SharedMediaItemUi(id.value, track.albumTitle ?: "Album", track.artistName),
                    app.naviamp.ui.NaviampMediaItemCommand.Album(app.naviamp.ui.NaviampArtistAlbumCommand.Select),
                ),
            ),
        )
    }

    suspend fun openArtist(track: Track, artistId: String?, artistName: String?) {
        val artist = resolveTrackArtistNavigation(track, artistId, artistName) { query, limit ->
            providerSource.current()?.search(query, limit)?.artists.orEmpty()
        } ?: return publish(NaviampStatusMessage.ArtistUnavailable)
        mediaDetails.execute(
            NaviampCoreCommand.Media.ItemAction(
                app.naviamp.ui.NaviampMediaItemActionRequest(
                    SharedMediaItemUi(artist.id.value, artist.name, ""),
                    app.naviamp.ui.NaviampMediaItemCommand.Artist(app.naviamp.ui.NaviampArtistMediaCommand.Select),
                ),
            ),
        )
    }

    fun openExternal(uri: String) {
        if (uri.isBlank()) publish(NaviampStatusMessage.ItemUnavailable) else externalUri.open(uri)
    }

    private suspend fun recordArtistRadioPlayed(artist: Artist) {
        val sourceId = activeSourceId() ?: return
        recordFavoriteArtistActivity {
            recordArtistRadioPlayed(
                sourceId = sourceId,
                artist = artist,
                playedAtIso8601 = favoritedAtIso8601(),
            )
        }
    }

    private suspend fun recordTrackArtistRadioPlayed(seed: Track) {
        val sourceId = activeSourceId() ?: return
        val artistId = seed.artistId ?: seed.artistCredits.firstNotNullOfOrNull { it.id } ?: return
        val artistName = seed.artistCredits.firstOrNull { it.id == artistId }?.name ?: seed.artistName
        recordFavoriteArtistActivity {
            recordTrackArtistRadioPlayedIfFavorite(
                sourceId = sourceId,
                artistId = artistId,
                artistName = artistName,
                playedAtIso8601 = favoritedAtIso8601(),
            )
        }
    }

    private suspend fun recordFavoriteArtistActivity(record: suspend FavoriteArtistActivityRepository.() -> Unit) {
        runCatching { favoriteArtistActivity?.record() }.onFailure { if (it is CancellationException) throw it }
        onFavoriteArtistsChanged()
    }

    private fun activeSourceId(): String? =
        stateStore.state.value.shell.connectionSettings.currentSourceId

    private suspend fun startSeededMix(
        request: app.naviamp.domain.radio.SeededRadioRequest,
        preserveCurrentSeed: Boolean = false,
        onStarted: suspend () -> Unit = {},
    ): Boolean {
        val provider = providerOrPublish() ?: return false
        val sourceId = activeSourceId()
        val remoteAuthority = stateStore.state.value.shell.connect.remotePlaybackAuthorityActive
        val currentPlayback = playback.state.value
        val retainCurrent = preserveCurrentSeed &&
            currentPlayback.playbackState in setOf(PlaybackState.Playing, PlaybackState.Paused, PlaybackState.Loading) &&
            currentPlayback.currentTrack?.id == request.seedTrack.id &&
            currentPlayback.queue.current?.id == request.seedTrack.id
        if (connectionOffline() && currentPlayback.currentTrack?.id == request.seedTrack.id) {
            // Offline the mix cannot grow past its seed, so keep the queue that already holds it.
            recordRadioDiagnostics(app.naviamp.domain.radio.RadioBuildDiagnostics(app.naviamp.domain.radio.RadioBuildOutcome.Offline))
            return true
        }
        val priorUndoId = queueUndo?.pendingId()
        if (!retainCurrent) play(listOf(request.seedTrack))
        val seedUndoId = queueUndo?.pendingId()?.takeIf { !retainCurrent && it != priorUndoId }
        if (connectionOffline()) {
            // The seed plays from its download; the rest of the mix needs the server.
            recordRadioDiagnostics(app.naviamp.domain.radio.RadioBuildDiagnostics(app.naviamp.domain.radio.RadioBuildOutcome.Offline))
            return true
        }
        var diagnostics: app.naviamp.domain.radio.RadioBuildDiagnostics? = null
        val radioSettings = stateStore.state.value.shell.playback.settings
        val radioService = RadioService(
            provider, count = radioSettings.radioMinimumTracks,
            tuning = radioSettings.radioTuning,
            similarityMethod = radioSettings.radioSimilarityMethod(),
            onSimilarityResult = { result -> result.radioDiagnostics()?.let { diagnostics = it } },
        )
        fun currentRadioSettings() = stateStore.state.value.shell.connect.remotePlaybackAuthorityActive == remoteAuthority &&
            stateStore.state.value.shell.playback.settings.let {
            it.radioSimilarityMethod() == radioSettings.radioSimilarityMethod() &&
                it.radioMinimumTracks == radioSettings.radioMinimumTracks &&
                it.radioTuning == radioSettings.radioTuning
        }
        stateStore.update { it.copy(overlays = it.overlays.copy(radioNotice = null)) }
        when (val result = seededRadioBuildResult(request, radioService)) {
            is SeededRadioBuildResult.Ready -> {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val stillPlayingSeed = playback.state.value.currentTrack?.id == request.seedTrack.id &&
                    playback.state.value.queue.current?.id == request.seedTrack.id &&
                    (!retainCurrent || playback.state.value.queue === currentPlayback.queue)
                if (!stillPlayingSeed || sourceId != activeSourceId() || !providerSource.isCurrent(provider) || !currentRadioSettings()) return false
                if (result.queue.size <= 1) {
                    recordRadioDiagnostics(diagnostics ?: app.naviamp.domain.radio.RadioBuildDiagnostics(
                        app.naviamp.domain.radio.RadioBuildOutcome.Empty,
                    ))
                    return false
                }
                val upcomingCapture = if (retainCurrent) queueUndo?.capture() else null
                val refill = {
                    queue.replaceGeneratedRadioUpcomingTracks(
                        currentTrack = request.seedTrack,
                        fetchedTracks = result.queue.filterNot { it.id == request.seedTrack.id },
                        requestIsCurrent = true,
                    )
                }
                val update = queueUndo?.continueTransaction(seedUndoId, refill) ?: refill()
                queueUndo?.record(upcomingCapture, NaviampQueueUndoKind.ReplacedUpcoming, update.queue)
                if (update.changed || effects.downloadedOnlyQueue) {
                    effects.applyProviderQueue(update.queue, update.clearPreparedNext)
                    publishNowPlaying()
                }
                rememberRecentRadio(result.recentRadioStream?.copy(
                    generationOptions = app.naviamp.domain.radio.RecentRadioGenerationOptions(
                        minimumTracks = radioSettings.radioMinimumTracks,
                        tuning = radioSettings.radioTuning,
                        sonicSimilarity = radioSettings.radioSimilarityMethod() == app.naviamp.domain.radio.RadioSimilarityMethod.SonicSimilarity,
                    ).normalized(),
                ), result.queue, sourceId)
                onStarted()
                recordRadioDiagnostics(diagnostics?.takeUnless { it.outcome == app.naviamp.domain.radio.RadioBuildOutcome.Empty })
                return true
            }
            is SeededRadioBuildResult.Failed -> {
                if (result.error is CancellationException) throw result.error
                if (sourceId == activeSourceId() && providerSource.isCurrent(provider) && currentRadioSettings() &&
                    playback.state.value.currentTrack?.id == request.seedTrack.id &&
                    (!retainCurrent || playback.state.value.queue === currentPlayback.queue)) {
                    recordRadioDiagnostics(diagnostics ?: app.naviamp.domain.radio.RadioBuildDiagnostics(
                        app.naviamp.domain.radio.RadioBuildOutcome.Failed,
                    ))
                }
            }
        }
        return false
    }

    private fun recordRadioDiagnostics(result: app.naviamp.domain.radio.RadioBuildDiagnostics?) {
        stateStore.update { state ->
            val diagnostics = result?.whileOffline(state.shell.connectionSettings.connection.offline)
            state.copy(
                shell = state.shell.copy(playback = state.shell.playback.copy(radioDiagnostics = diagnostics)),
                overlays = state.overlays.copy(radioNotice = diagnostics),
            )
        }
    }

    private suspend fun rememberRecentRadio(stream: RecentRadioStream?, tracks: List<Track>, sourceId: String?) {
        if (stream == null) return
        val updated = recentRadioStreams.remember(stream.withRadioCoverArtIds(tracks), tracks, sourceId)
        publishRecentRadio(updated)
    }

    private fun publishRecentRadio(updated: List<RecentRadioStream>) {
        val provider = providerSource.current()
        stateStore.updateShell { shell ->
            val recentItems = updated.map { recent ->
                val coverArtUrls = recent.coverArtIds
                    .mapNotNull { id -> provider?.coverArtUrl(id) }
                    .distinct()
                    .take(4)
                SharedMediaItemUi(
                    id = recent.id,
                    title = recent.label,
                    subtitle = recent.sessionSubtitle(),
                    subtitleLabel = recent.sessionSubtitleLabel(),
                    coverArtUrl = coverArtUrls.firstOrNull(),
                    coverArtUrls = coverArtUrls,
                )
            }
            val content = shell.home.content.withRecentRadioStreams(
                streams = recentItems,
                interfaceSettings = shell.general.interfaceSettings,
            )
            val collectionPage = shell.home.collectionPage?.let { page ->
                content.collectionSections
                    .firstOrNull { it.id == page.section.id }
                    ?.let { section -> page.copy(section = section) }
            }
            shell.copy(
                home = shell.home.copy(
                    content = content,
                    collectionPage = collectionPage,
                ),
            )
        }
    }

    private fun apply(update: app.naviamp.domain.playback.PlaybackQueueUpdate) {
        update.outcome?.let { publish(it.statusMessage()) }
        if (update.tracksChanged) {
            effects.applyQueue(update.queue, clearPreparedNext = true)
            publishNowPlaying()
        }
    }

    private fun providerOrPublish() = providerSource.current().also {
        if (it == null) publish(NaviampStatusMessage.ConnectionRequired)
    }

    private fun connectionOffline(): Boolean = stateStore.connectionOffline()

    /** Playlist changes are made on the server: while offline, say so instead of calling it. */
    private fun playlistEditProviderOrPublish(): app.naviamp.domain.provider.MediaProvider? =
        if (connectionOffline()) null.also { publish(NaviampStatusMessage.ConnectionRequired) } else providerOrPublish()

    /** Radio and mixes are built by the server: while offline, say so instead of calling it. */
    private fun radioProviderOrPublish(): app.naviamp.domain.provider.MediaProvider? {
        if (connectionOffline()) {
            recordRadioDiagnostics(app.naviamp.domain.radio.RadioBuildDiagnostics(app.naviamp.domain.radio.RadioBuildOutcome.Offline))
            return null
        }
        return providerOrPublish()
    }

    fun publish(message: NaviampStatusMessage) = stateStore.publishStatus(message)

    private fun updateAlbumFavoriteUi(id: String, active: Boolean) {
        fun List<SharedMediaItemUi>.updated() = map { if (it.id == id) it.copy(favoriteActive = active) else it }
        stateStore.updateShell { shell ->
            val homeScreen = shell.home.withFavorite(id, SharedMediaItemKind.Album, active)
            val home = homeScreen.content
            val artist = shell.artistDetail.detail
            shell.copy(
                library = shell.library.copy(albums = shell.library.albums.copy(items = shell.library.albums.items.updated())),
                home = homeScreen.copy(content = home.copy(
                    recentlyAddedAlbums = home.recentlyAddedAlbums.updated(),
                    mixAlbums = home.mixAlbums.updated(),
                    recentAlbums = home.recentAlbums.updated(),
                    frequentAlbums = home.frequentAlbums.updated(),
                    randomAlbums = home.randomAlbums.updated(),
                    genreSpotlightAlbums = home.genreSpotlightAlbums.updated(),
                    decadeAlbums = home.decadeAlbums.updated(),
                )),
                search = shell.search.copy(results = shell.search.results.copy(albums = shell.search.results.albums.updated())),
                albumDetail = shell.albumDetail.copy(
                    selectedAlbum = shell.albumDetail.selectedAlbum?.let { if (it.id == id) it.copy(favoriteActive = active) else it },
                    detail = shell.albumDetail.detail?.let { detail ->
                        detail.copy(album = if (detail.album.id == id) detail.album.copy(favoriteActive = active) else detail.album)
                    },
                ),
                artistDetail = shell.artistDetail.copy(detail = artist?.copy(
                    albums = artist.albums.updated(),
                    albumSections = artist.albumSections.map { it.copy(albums = it.albums.updated()) },
                    appearanceAlbums = artist.appearanceAlbums.updated(),
                )),
            )
        }
    }

    private fun updateArtistFavoriteUi(id: String, active: Boolean) {
        fun List<SharedMediaItemUi>.updated() = map { if (it.id == id) it.copy(favoriteActive = active) else it }
        stateStore.updateShell { shell -> shell.copy(
            home = shell.home.withFavorite(id, SharedMediaItemKind.Artist, active),
            search = shell.search.copy(results = shell.search.results.copy(artists = shell.search.results.artists.updated())),
            library = shell.library.copy(
                artists = shell.library.artists.copy(items = shell.library.artists.items.updated()),
            ),
            artistDetail = shell.artistDetail.copy(
                selectedArtist = shell.artistDetail.selectedArtist?.let { if (it.id == id) it.copy(favoriteActive = active) else it },
                detail = shell.artistDetail.detail?.let { detail ->
                    detail.copy(artist = if (detail.artist.id == id) detail.artist.copy(favoriteActive = active) else detail.artist)
                },
            ),
        ) }
    }

    private fun updateTrackFavoriteUi(id: String, active: Boolean) {
        fun List<app.naviamp.ui.SharedTrackRowUi>.updated() = map {
            if (it.id == id) it.copy(favoriteActive = active) else it
        }
        stateStore.updateShell { shell -> shell.copy(
            library = shell.library.copy(
                songs = shell.library.songs.copy(tracks = shell.library.songs.tracks.updated()),
            ),
            home = shell.home.copy(content = shell.home.content.copy(
                recentlyPlayedTracks = shell.home.content.recentlyPlayedTracks.updated(),
                sonicDiscoveryRows = shell.home.content.sonicDiscoveryRows.map { it.copy(tracks = it.tracks.updated()) },
            )),
            search = shell.search.copy(results = shell.search.results.copy(tracks = shell.search.results.tracks.updated())),
            albumDetail = shell.albumDetail.copy(detail = shell.albumDetail.detail?.let { it.copy(tracks = it.tracks.updated()) }),
            artistDetail = shell.artistDetail.copy(
                detail = shell.artistDetail.detail?.let {
                    it.copy(
                        popularTracks = it.popularTracks.updated(),
                        appearanceTracks = it.appearanceTracks.updated(),
                    )
                },
            ),
            playlistDetail = shell.playlistDetail.copy(detail = shell.playlistDetail.detail?.let { it.copy(tracks = it.tracks.updated()) }),
        ) }
    }
}

/** Home's collections and the open collection page, so the next tap on a card reverses the new state. */
private fun NaviampHomeScreenUi.withFavorite(id: String, kind: SharedMediaItemKind, active: Boolean) = copy(
    content = content.copy(collectionSections = content.collectionSections.map { it.withFavorite(id, kind, active) }),
    collectionPage = collectionPage?.let { it.copy(section = it.section.withFavorite(id, kind, active)) },
)

private fun SharedHomeCollectionSectionUi.withFavorite(id: String, kind: SharedMediaItemKind, active: Boolean) = copy(
    items = items.map { item ->
        if (item.mediaKind == kind && item.mediaItem.id == id) {
            item.copy(mediaItem = item.mediaItem.copy(favoriteActive = active))
        } else {
            item
        }
    },
)
