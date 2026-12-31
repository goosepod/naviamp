package app.naviamp.domain.home

import app.naviamp.domain.Album
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import app.naviamp.domain.Genre
import app.naviamp.domain.InternetRadioStation
import app.naviamp.domain.Playlist
import app.naviamp.domain.ProviderId
import app.naviamp.domain.StreamRequest
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.library.FakeFavorites
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.libraryCatalogKey
import app.naviamp.domain.provider.AlbumListType
import app.naviamp.domain.provider.ConnectionValidation
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.MediaSearchResults
import app.naviamp.domain.provider.ProviderCapabilities
import app.naviamp.domain.radio.libraryRecentRadioStream
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val Old = "2026-01-01T00:00:00Z"

class HomeServiceTest {
    private val favorites = FakeFavorites()

    private suspend fun FakeHomeProvider.home(artistLimit: Int = 5, now: () -> Long = { 1_000L }, onHeartsChanged: () -> Unit = {}) = HomeService(
        provider = this, sourceId = "source", date = HomeDate(2026, 1), favorites = favorites, nowEpochMillis = now, onArtistHeartsChanged = onHeartsChanged,
    ).load(artistLimit = artistLimit)

    private fun favorite(id: String, date: String? = Old) = Artist(ArtistId(id), "Name of $id", date)

    private fun server(favoriteArtists: List<Artist>, onRequest: () -> Unit = {}) =
        FakeHomeProvider(supportsArtistFavorites = true, favoriteArtists = favoriteArtists, onFavoriteArtists = onRequest)

    private fun HomeContent.favoriteDates() = favoriteArtists.associate { it.id.value to it.favoritedAtIso8601 }

    @Test
    fun favoriteArtistsAreTheSavedOnesAlsoWithoutAnAnswer() = runTest {
        // Jellyfin says that an artist is a favorite, but not since when.
        val provider = server(listOf(favorite("dated"), favorite("undated", "favorite")))
        val home = provider.home()
        assertEquals(mapOf("dated" to Old, "undated" to FakeFavorites.FirstSeen), home.favoriteDates())
        assertEquals(FavoriteArtistsStatus.Ready, home.favoriteArtistsStatus)

        provider.favoriteFailure = true
        val offline = provider.home()
        assertEquals(home.favoriteArtists, offline.favoriteArtists)
        assertEquals(FavoriteArtistsStatus.Cached, offline.favoriteArtistsStatus)

        favorites.hearts.clear()
        assertEquals(FavoriteArtistsStatus.Failed, provider.home().favoriteArtistsStatus)
    }

    @Test
    fun aCompleteAnswerRemovesTheFavoritesItDoesNotHave() = runTest {
        server(listOf(favorite("removed elsewhere"), favorite("not sent yet"))).home()
        favorites.hearts[FavoriteKind.Album to "album"] = Old
        favorites.unsent = setOf("not sent yet")

        var changes = 0
        server(listOf(favorite("kept"))).home { changes++ }

        assertEquals(mapOf("kept" to Old, "not sent yet" to Old), favorites.dates(FavoriteKind.Artist))
        assertEquals(mapOf("album" to Old), favorites.dates(FavoriteKind.Album))
        assertEquals(1, changes)
        server(listOf(favorite("kept"))).home { changes++ }
        assertEquals(1, changes, "Nothing is new")
    }

    @Test
    fun anAnswerSaysNothingAboutTheFavoritesOfOtherFolders() = runTest {
        favorites.hearts[FavoriteKind.Artist to "never checked"] = Old
        favorites.names["never checked"] = "Never checked"
        val a = server(listOf(favorite("of a"))).apply { selectedMusicFolderIds = listOf("a") }
        fun b(vararg ids: String) = server(ids.map { favorite(it) }).apply { selectedMusicFolderIds = listOf("b") }
        a.home()

        assertEquals(setOf("of b", "gone", "never checked"), b("of b", "gone").home().favoriteDates().keys)
        assertEquals(setOf("of b", "never checked"), b("of b").home().favoriteDates().keys)

        // Without a server only what is saved tells, and it has the date.
        a.favoriteFailure = true
        assertEquals(mapOf("of a" to Old, "never checked" to Old), a.home().favoriteDates())
    }

    @Test
    fun anAnswerCutAtTheLimitRemovesNoFavorite() = runTest {
        favorites.hearts[FavoriteKind.Artist to "artist-5"] = Old
        favorites.names["artist-5"] = "Artist 5"

        val home = server(List(500) { favorite("favorite-$it") }).home(artistLimit = 5)

        assertEquals(501, home.favoriteArtists.size)
        // The list of artists is saved without an expiry and says nothing about this one.
        assertEquals(Old, home.artists.single().favoritedAtIso8601)
    }

    @Test
    fun theAnswerIsAsOldAsItsRequest() = runTest {
        var now = 1_000L
        server(listOf(favorite("one"))) { now = 2_000L }.home(now = { now })
        assertEquals(listOf(1_000L), favorites.answers.map { it.requestedAt })
        assertEquals(libraryCatalogKey("fake-home", "fake-home", emptyList()), favorites.answers.single().catalogKey)
    }

    @Test
    fun withoutStorageHomeShowsTheAnswerOfTheServer() = runTest {
        favorites.isBroken = true
        val home = server(listOf(favorite("native"))).home()
        assertEquals(listOf(favorite("native")), home.favoriteArtists)
        assertEquals(listOf(album("newest")), home.recentlyAddedAlbums)
        assertEquals(listOf(Playlist("playlist", "Playlist", trackCount = 2)), home.playlists)
    }

    @Test
    fun loadUsesSharedArtistLimitAndAggregatesProviderSections() = runTest {
        val provider = FakeHomeProvider()

        val home = HomeService(
            provider = provider,
            date = HomeDate(year = 2026, dayOfYear = 1),
        ).load(
            recentRadioStreams = emptyList(),
            recentInternetRadioStations = listOf(radioStation("recent")),
            artistLimit = 123,
        )

        assertEquals(123, provider.artistLimit)
        assertEquals(listOf(album("newest")), home.recentlyAddedAlbums)
        assertEquals(listOf(album("random-14")), home.mixAlbums)
        assertEquals(listOf(album("recent")), home.recentAlbums)
        assertEquals(listOf(album("frequent")), home.frequentAlbums)
        assertEquals(listOf(album("random-14")), home.randomAlbums)
        assertEquals(listOf(Artist(ArtistId("artist-123"), "Artist 123")), home.artists)
        assertEquals(listOf(Playlist("playlist", "Playlist", trackCount = 2)), home.playlists)
        assertEquals(listOf(radioStation("station")), home.radioStations)
        assertEquals(listOf(radioStation("recent")), home.recentInternetRadioStations)
    }

    @Test
    fun mixesForYouAreNotOfferedWhenTheProviderCannotBuildSimilarSongRadio() = runTest {
        val home = HomeService(
            provider = FakeHomeProvider(supportsTrackRadio = false),
            date = HomeDate(year = 2026, dayOfYear = 1),
        ).load()

        assertEquals(emptyList(), home.mixAlbums)
        assertEquals(listOf(album("random-14")), home.randomAlbums)
    }

    @Test
    fun loadUsesDefaultArtistLimit() = runTest {
        val provider = FakeHomeProvider()

        HomeService(
            provider = provider,
            date = HomeDate(year = 2026, dayOfYear = 1),
        ).load()

        assertEquals(HomeDefaultArtistLimit, provider.artistLimit)
    }

    @Test
    fun loadSeparatesNavibeatMixesAndPrioritizesTheCurrentTimeOfDay() = runTest {
        val provider = FakeHomeProvider(
            playlists = listOf(
                Playlist("ordinary", "Ordinary", 2),
                navibeatPlaylist("morning"),
                navibeatPlaylist("evening"),
            ),
        )

        val home = HomeService(
            provider = provider,
            date = HomeDate(year = 2026, dayOfYear = 220, hourOfDay = 20),
        ).load()

        assertEquals(listOf("ordinary"), home.playlists.map(Playlist::id))
        assertEquals(listOf("evening", "morning"), home.navibeatMixes.map { it.metadata.slot })
    }

    @Test
    fun loadHomeContentUsesRequestInputs() = runTest {
        val provider = FakeHomeProvider()

        val recentRadioStream = libraryRecentRadioStream()
        val home = loadHomeContent(
            HomeContentLoadRequest(
                provider = provider,
                date = HomeDate(year = 2026, dayOfYear = 1),
                recentRadioStreams = listOf(recentRadioStream),
                recentInternetRadioStations = listOf(radioStation("recent")),
                artistLimit = 321,
            ),
        )

        assertEquals(321, provider.artistLimit)
        assertEquals(listOf(recentRadioStream), home.recentRadioStreams)
        assertEquals(listOf(radioStation("recent")), home.recentInternetRadioStations)
    }

    @Test
    fun homeContentCoordinatorPublishesLoadingSuccessAndClearStatus() = runTest {
        val statuses = mutableListOf<String?>()
        var content = HomeContent()
        val coordinator = HomeContentCoordinator(
            setHomeContent = { content = it },
            setHomeStatus = { statuses += it },
        )

        coordinator.load(
            HomeContentLoadRequest(
                provider = FakeHomeProvider(),
                date = HomeDate(year = 2026, dayOfYear = 1),
            ),
        )

        assertEquals(listOf<String?>(HomeLoadingStatus, null), statuses)
        assertEquals(listOf(album("newest")), content.recentlyAddedAlbums)
    }

    @Test
    fun homeContentCoordinatorPublishesFailureStatusAndLeavesContentUnchanged() = runTest {
        val statuses = mutableListOf<String?>()
        var content = HomeContent(recentlyAddedAlbums = listOf(album("existing")))
        val coordinator = HomeContentCoordinator(
            setHomeContent = { content = it },
            setHomeStatus = { statuses += it },
        )

        coordinator.load(
            request = HomeContentLoadRequest(
                provider = FakeHomeProvider(),
                date = HomeDate(year = 2026, dayOfYear = 1),
            ),
            loadContent = { error("home failed") },
        )

        assertEquals(listOf<String?>(HomeLoadingStatus, "home failed"), statuses)
        assertEquals(listOf(album("existing")), content.recentlyAddedAlbums)
    }

    @Test
    fun homeLoadFailureStatusUsesFallbackWhenMessageIsMissing() {
        assertEquals(HomeLoadFailureFallbackStatus, homeLoadFailureStatus(Throwable()))
        assertNull(Throwable().message)
    }

    @Test
    fun mixBuilderAlbumCandidatesUseHomeMixSourcesWithStableDeduping() {
        val shared = album("shared")
        val home = HomeContent(
            recentlyPlayedTracks = listOf(recentTrack("played", "recent-album", "recent-artist")),
            randomAlbums = listOf(album("random"), shared),
            mixAlbums = listOf(shared, album("mix")),
            recentAlbums = listOf(album("recent")),
            frequentAlbums = listOf(album("frequent"), album("random")),
            recentlyAddedAlbums = listOf(album("newest")),
            genreSpotlightAlbums = listOf(album("genre")),
            decadeAlbums = listOf(album("decade")),
        )

        assertEquals(
            listOf("recent-album", "random", "shared", "mix", "recent", "frequent"),
            home.mixBuilderAlbumCandidates().map { it.id.value },
        )
    }

    @Test
    fun mixBuilderArtistCandidatesUseHomeArtistsWithStableDeduping() {
        val home = HomeContent(
            recentlyPlayedTracks = listOf(recentTrack("played", "recent-album", "recent-artist")),
            artists = listOf(
                Artist(ArtistId("artist-1"), "New Order"),
                Artist(ArtistId("artist-1"), "New Order duplicate"),
                Artist(ArtistId("artist-2"), "Slowdive"),
            ),
        )

        assertEquals(
            listOf("recent-artist", "artist-1", "artist-2"),
            home.mixBuilderArtistCandidates().map { it.id.value },
        )
    }

    private class FakeHomeProvider(
        private val playlists: List<Playlist> = listOf(Playlist("playlist", "Playlist", trackCount = 2)),
        supportsArtistFavorites: Boolean = false,
        supportsTrackRadio: Boolean = true,
        private val favoriteArtists: List<Artist> = emptyList(),
        private val onFavoriteArtists: () -> Unit = {},
    ) : MediaProvider {
        override val id: ProviderId = ProviderId("fake-home")
        override val displayName: String = "Fake Home"
        override val capabilities: ProviderCapabilities = ProviderCapabilities(
            supportsStreamingTranscode = false,
            supportsDownloadTranscode = false,
            supportsArtistRadio = false,
            supportsAlbumRadio = false,
            supportsTrackRadio = supportsTrackRadio,
            supportsArtistFavorites = supportsArtistFavorites,
        )

        var artistLimit: Int? = null
        var favoriteFailure: Boolean = false
        override var selectedMusicFolderIds = emptyList<String>()

        override suspend fun validateConnection(): ConnectionValidation =
            ConnectionValidation(serverVersion = null, apiVersion = null)

        override suspend fun recentlyAddedAlbums(limit: Int): List<Album> =
            listOf(album("recently-added-$limit"))

        override suspend fun albumList(type: AlbumListType, limit: Int): List<Album> =
            when (type) {
                AlbumListType.Newest -> listOf(album("newest"))
                AlbumListType.Recent -> listOf(album("recent"))
                AlbumListType.Frequent -> listOf(album("frequent"))
                AlbumListType.Random -> listOf(album("random-$limit"))
                AlbumListType.Starred -> emptyList()
            }

        override suspend fun artists(limit: Int): List<Artist> {
            artistLimit = limit
            return listOf(Artist(ArtistId("artist-$limit"), "Artist $limit"))
        }

        override suspend fun favoriteArtists(limit: Int): List<Artist> {
            onFavoriteArtists()
            if (favoriteFailure) error("favorite lookup failed")
            return favoriteArtists.take(limit)
        }

        override suspend fun playlists(limit: Int): List<Playlist> =
            playlists

        override suspend fun internetRadioStations(): List<InternetRadioStation> =
            listOf(radioStation("station"))

        override suspend fun genres(limit: Int): List<Genre> =
            emptyList()

        override suspend fun album(albumId: AlbumId) =
            error("unused")

        override suspend fun artist(artistId: ArtistId) =
            error("unused")

        override suspend fun tracks(limit: Int): List<Track> =
            emptyList()

        override suspend fun search(query: String, limit: Int): MediaSearchResults =
            MediaSearchResults()

        override suspend fun streamUrl(request: StreamRequest): String =
            error("unused")

        override fun coverArtUrl(coverArtId: String): String =
            "https://example.test/cover/$coverArtId"
    }
}

private fun navibeatPlaylist(slot: String): Playlist = Playlist(
    id = "mix-$slot",
    name = slot,
    trackCount = 30,
    comment = "Description\nMade by NaviBeat  ·  navibeat.app\nnb1:timeofday:$slot:2026-08-08:fallback:30",
)

private fun album(id: String): Album =
    Album(
        id = AlbumId(id),
        title = "Album $id",
        artistName = "Artist",
        coverArtId = null,
        recentlyAddedAtIso8601 = null,
    )

private fun recentTrack(id: String, albumId: String, artistId: String): Track =
    Track(
        id = TrackId(id),
        title = "Track $id",
        artistId = ArtistId(artistId),
        artistName = "Artist $artistId",
        albumId = AlbumId(albumId),
        albumTitle = "Album $albumId",
        durationSeconds = 180,
        coverArtId = null,
        audioInfo = null,
        replayGain = null,
    )

private fun radioStation(id: String): InternetRadioStation =
    InternetRadioStation(
        id = id,
        name = "Station $id",
        streamUrl = "https://example.test/$id",
    )
