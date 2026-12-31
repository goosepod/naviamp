package app.naviamp.domain.home

import app.naviamp.domain.Album
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import app.naviamp.domain.Genre
import app.naviamp.domain.InternetRadioStation
import app.naviamp.domain.Playlist
import app.naviamp.domain.Track
import app.naviamp.domain.cache.ProviderResponseService
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.FavoriteRepository
import app.naviamp.domain.library.ServerHeart
import app.naviamp.domain.library.saveServerHearts
import app.naviamp.domain.library.savingHearts
import app.naviamp.domain.library.serverHeart
import app.naviamp.domain.navibeat.NavibeatMix
import app.naviamp.domain.navibeat.partitionNavibeatMixes
import app.naviamp.domain.navibeat.prioritizedForHour
import app.naviamp.domain.provider.AlbumListType
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.settings.RecentRadioStream
import kotlinx.coroutines.CancellationException

data class HomeContent(
    val date: HomeDate = HomeDate(year = 1970, dayOfYear = 1),
    val recentlyAddedAlbums: List<Album> = emptyList(),
    val mixAlbums: List<Album> = emptyList(),
    val recentAlbums: List<Album> = emptyList(),
    val frequentAlbums: List<Album> = emptyList(),
    val randomAlbums: List<Album> = emptyList(),
    val artists: List<Artist> = emptyList(),
    val favoriteArtists: List<Artist> = emptyList(),
    val favoriteArtistsStatus: FavoriteArtistsStatus = FavoriteArtistsStatus.Unsupported,
    /** Those whose saved heart the server's answer changed; what shows them must read them again. */
    val changedFavoriteArtists: Set<ArtistId> = emptySet(),
    val favoriteArtistLastPlayed: Map<ArtistId, String> = emptyMap(),
    val playlists: List<Playlist> = emptyList(),
    val navibeatMixes: List<NavibeatMix> = emptyList(),
    val recentRadioStreams: List<RecentRadioStream> = emptyList(),
    val recentlyPlayedTracks: List<Track> = emptyList(),
    val radioStations: List<InternetRadioStation> = emptyList(),
    val recentInternetRadioStations: List<InternetRadioStation> = emptyList(),
    val genres: List<Genre> = emptyList(),
    val genreSpotlight: Genre? = null,
    val genreSpotlightAlbums: List<Album> = emptyList(),
    val decadeLabel: String = "Decade",
    val decadeFromYear: Int = 0,
    val decadeToYear: Int = 0,
    val decadeAlbums: List<Album> = emptyList(),
) {
    val isEmpty: Boolean
        get() = recentlyAddedAlbums.isEmpty() &&
            mixAlbums.isEmpty() &&
            recentAlbums.isEmpty() &&
            frequentAlbums.isEmpty() &&
            randomAlbums.isEmpty() &&
            artists.isEmpty() &&
            favoriteArtists.isEmpty() &&
            playlists.isEmpty() &&
            navibeatMixes.isEmpty() &&
            recentRadioStreams.isEmpty() &&
            recentlyPlayedTracks.isEmpty() &&
            radioStations.isEmpty() &&
            recentInternetRadioStations.isEmpty() &&
            genres.isEmpty() &&
            genreSpotlightAlbums.isEmpty() &&
            decadeAlbums.isEmpty()
}

fun HomeContent.mixBuilderAlbumCandidates(): List<Album> =
    (recentlyPlayedTracks.mapNotNull(Track::toMixBuilderAlbum) +
        randomAlbums + mixAlbums + recentAlbums + frequentAlbums).distinctBy { it.id }

fun HomeContent.mixBuilderArtistCandidates(): List<Artist> =
    (recentlyPlayedTracks.mapNotNull(Track::toMixBuilderArtist) + artists).distinctBy { it.id }

private fun Track.toMixBuilderArtist(): Artist? {
    val resolvedId = artistId ?: artistCredits.firstNotNullOfOrNull { credit -> credit.id } ?: return null
    val resolvedName = artistCredits.firstOrNull { credit -> credit.id == resolvedId }?.name ?: artistName
    return Artist(resolvedId, resolvedName)
}

private fun Track.toMixBuilderAlbum(): Album? {
    val resolvedId = albumId ?: return null
    val resolvedTitle = albumTitle ?: return null
    return Album(
        id = resolvedId,
        title = resolvedTitle,
        artistName = artistName,
        coverArtId = coverArtId,
        recentlyAddedAtIso8601 = null,
        releaseYear = albumReleaseYear,
        originalReleaseYear = originalReleaseYear,
        artistCredits = artistCredits,
    )
}

data class HomeDate(
    val year: Int,
    val dayOfYear: Int,
    val hourOfDay: Int = 12,
)

/** When an artist's radio was last played, for the order of the favorite artists. */
interface FavoriteArtistActivityRepository {
    fun favoriteArtistRadioLastPlayed(sourceId: String): Map<ArtistId, String> = emptyMap()

    fun recordArtistRadioPlayed(sourceId: String, artist: Artist, playedAtIso8601: String) = Unit

    suspend fun recordTrackArtistRadioPlayedIfFavorite(
        sourceId: String,
        artistId: ArtistId,
        artistName: String,
        playedAtIso8601: String,
    ): Boolean = false
}

interface HomeLibraryRepository : FavoriteArtistActivityRepository {
    fun albumYears(sourceId: String): List<HomeAlbumYear>

    fun recentlyPlayedTracks(sourceId: String, limit: Long = 12): List<Track> = emptyList()

    fun recordPlayedTrack(sourceId: String, track: Track, playedAtEpochMillis: Long) = Unit
}

data class HomeAlbumYear(
    val year: Int,
    val albumCount: Long,
)

class HomeService(
    private val provider: MediaProvider,
    private val providerResponseService: ProviderResponseService? = null,
    private val libraryRepository: HomeLibraryRepository? = null,
    private val sourceId: String? = null,
    private val date: HomeDate,
    private val favorites: FavoriteRepository? = null,
    private val nowEpochMillis: () -> Long = { 0L },
) {
    suspend fun load(
        recentRadioStreams: List<RecentRadioStream> = emptyList(),
        recentInternetRadioStations: List<InternetRadioStation> = emptyList(),
        artistLimit: Int = HomeDefaultArtistLimit,
        forceRefreshRecentlyAdded: Boolean = false,
    ): HomeContent {
        val genres = runCatching { provider.genres(limit = 12) }
            .getOrDefault(emptyList())
            .rotatedBy(date.dayOfYear)
        val genreSpotlight = genres.firstOrNull()
        val decadePick = pickHomeDecade()
        val playlistPartition = runCatching { playlists(limit = 50) }
            .getOrDefault(emptyList())
            .partitionNavibeatMixes()

        val favoriteArtists = loadFavoriteArtists()
        val randomPool = runCatching { albumList(AlbumListType.Random, limit = 14) }.getOrDefault(emptyList())
        return HomeContent(
            date = date,
            recentlyAddedAlbums = runCatching {
                albumList(
                    AlbumListType.Newest,
                    limit = 8,
                    maxAgeMillis = if (forceRefreshRecentlyAdded) 0L else HomeRecentlyAddedMaximumAgeMillis,
                )
            }.getOrDefault(emptyList()),
            // Mix tiles start similar-song radio; without track radio they would only replay albums.
            mixAlbums = if (provider.capabilities.supportsTrackRadio) randomPool.take(8) else emptyList(),
            recentAlbums = runCatching { albumList(AlbumListType.Recent, limit = 6) }.getOrDefault(emptyList()),
            frequentAlbums = runCatching { albumList(AlbumListType.Frequent, limit = 6) }.getOrDefault(emptyList()),
            randomAlbums = randomPool.drop(8).ifEmpty { randomPool }.take(6),
            artists = withSavedFavorites(runCatching { artists(limit = artistLimit) }.getOrDefault(emptyList())),
            favoriteArtists = favoriteArtists,
            changedFavoriteArtists = changedFavoriteArtists,
            favoriteArtistsStatus = favoriteStatus,
            favoriteArtistLastPlayed = sourceId?.let { id ->
                runCatching { libraryRepository?.favoriteArtistRadioLastPlayed(id) }.getOrNull()
            }.orEmpty(),
            playlists = playlistPartition.ordinary,
            navibeatMixes = playlistPartition.mixes.prioritizedForHour(date.hourOfDay),
            recentRadioStreams = recentRadioStreams,
            recentlyPlayedTracks = sourceId
                ?.let { id -> runCatching { libraryRepository?.recentlyPlayedTracks(id, 12) }.getOrNull() }
                .orEmpty(),
            radioStations = runCatching { internetRadioStations() }.getOrDefault(emptyList()),
            recentInternetRadioStations = recentInternetRadioStations,
            genres = genres,
            genreSpotlight = genreSpotlight,
            genreSpotlightAlbums = genreSpotlight?.let { genre ->
                runCatching { albumsByGenre(genre.name, limit = 6) }.getOrDefault(emptyList())
            }.orEmpty(),
            decadeLabel = decadePick?.label ?: "Decade",
            decadeFromYear = decadePick?.fromYear ?: 0,
            decadeToYear = decadePick?.toYear ?: 0,
            decadeAlbums = decadePick?.albums.orEmpty(),
        )
    }

    private var favoriteStatus = FavoriteArtistsStatus.Unsupported
    private var changedFavoriteArtists = emptySet<ArtistId>()

    /** The saved favorites, brought up to date with the server's, or only the server's when none can be saved. */
    private suspend fun loadFavoriteArtists(): List<Artist> {
        if (!provider.capabilities.supportsArtistFavorites) return emptyList()
        val requestedAt = nowEpochMillis()
        val answer = try { provider.favoriteArtists(limit = FavoriteArtistRequestLimit) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { null }
        favoriteStatus = if (answer != null) FavoriteArtistsStatus.Ready else FavoriteArtistsStatus.Failed
        val saved = favorites ?: return answer.orEmpty()
        val id = sourceId ?: return answer.orEmpty()
        var artists = answer.orEmpty()
        savingHearts(FavoriteKind.Artist) {
            if (answer != null) save(answer, id, saved, requestedAt)
            artists = saved.favoriteArtists(id)
        }
        if (answer == null && artists.isNotEmpty()) favoriteStatus = FavoriteArtistsStatus.Cached
        return artists
    }

    private suspend fun save(answer: List<Artist>, sourceId: String, favorites: FavoriteRepository, requestedAt: Long) {
        val hearts = answer.map { it.serverHeart() }
        // A full answer may leave favorites out. A shorter one has all there are, so the others are none any more.
        val removed = if (answer.size >= FavoriteArtistRequestLimit) emptyList() else {
            (favorites.allFavorites(sourceId, FavoriteKind.Artist).keys - hearts.map { it.id }.toSet()).map { ServerHeart(it, null) }
        }
        changedFavoriteArtists = favorites.saveServerHearts(sourceId, provider, FavoriteKind.Artist, hearts + removed, requestedAt)
            .mapTo(mutableSetOf(), ::ArtistId)
        favorites.saveArtistNames(sourceId, answer)
    }

    /** The list of artists is saved without an expiry, so its hearts can be old. */
    private suspend fun withSavedFavorites(artists: List<Artist>): List<Artist> {
        if (favoriteStatus != FavoriteArtistsStatus.Ready && favoriteStatus != FavoriteArtistsStatus.Cached) return artists
        val saved = favorites ?: return artists
        val id = sourceId ?: return artists
        return runCatching { saved.favorites(id, FavoriteKind.Artist, artists.map { it.id.value }) }
            .onFailure { if (it is CancellationException) throw it }
            .map { dates -> artists.withArtistFavorites(artists.associate { it.id to dates[it.id.value] }) }
            .getOrDefault(artists)
    }

    private suspend fun pickHomeDecade(): HomeDecadePick? {
        val candidates = sourceId
            ?.let { libraryRepository?.albumYears(it) }
            .orEmpty()
            .toHomeDecadeCandidates(date)
            .ifEmpty { fallbackHomeDecadeCandidates(date) }

        return candidates.firstNotNullOfOrNull { candidate ->
            val albums = runCatching {
                albumsByYear(candidate.fromYear, candidate.toYear, limit = 6)
            }.getOrDefault(emptyList())
            albums.takeIf { it.isNotEmpty() }?.let {
                HomeDecadePick(
                    label = homeDecadeLabel(candidate.fromYear),
                    fromYear = candidate.fromYear,
                    toYear = candidate.toYear,
                    albums = it,
                )
            }
        }
    }

    private suspend fun albumList(
        type: AlbumListType,
        limit: Int,
        maxAgeMillis: Long? = null,
    ): List<Album> =
        providerResponseService?.albumList(provider, type, limit, maxAgeMillis)
            ?: provider.albumList(type, limit)

    private suspend fun albumsByGenre(genre: String, limit: Int): List<Album> =
        providerResponseService?.albumsByGenre(provider, genre, limit)
            ?: provider.albumsByGenre(genre, limit)

    private suspend fun albumsByYear(fromYear: Int, toYear: Int, limit: Int): List<Album> =
        providerResponseService?.albumsByYear(provider, fromYear, toYear, limit)
            ?: provider.albumsByYear(fromYear, toYear, limit)

    private suspend fun artists(limit: Int): List<Artist> =
        providerResponseService?.artists(provider, limit)
            ?: provider.artists(limit)

    private suspend fun playlists(limit: Int): List<Playlist> =
        providerResponseService?.playlists(provider, limit, maxAgeMillis = 0L)
            ?: provider.playlists(limit)

    private suspend fun internetRadioStations(): List<InternetRadioStation> =
        providerResponseService?.internetRadioStations(provider)
            ?: provider.internetRadioStations()
}

private const val FavoriteArtistRequestLimit = 500
private const val HomeRecentlyAddedMaximumAgeMillis = 5 * 60 * 1000L

/** What a Home station plays; the shared UI words its title and subtitle in the selected language. */
sealed interface HomeStationKind {
    data object SomethingNew : HomeStationKind
    data object Library : HomeStationKind
    data object RandomAlbum : HomeStationKind
    data class Genre(val name: String) : HomeStationKind
    data class Decade(val label: String) : HomeStationKind
}

data class HomeStation(
    val id: String,
    val kind: HomeStationKind,
)

fun homeStations(homeContent: HomeContent): List<HomeStation> =
    buildList {
        add(HomeStation(HomeStationSomethingNew, HomeStationKind.SomethingNew))
        add(HomeStation(HomeStationLibrary, HomeStationKind.Library))
        add(HomeStation(HomeStationRandomAlbum, HomeStationKind.RandomAlbum))
        homeContent.genres.take(3).forEach { genre ->
            add(HomeStation(homeGenreStationId(genre.name), HomeStationKind.Genre(genre.name)))
        }
        if (homeContent.decadeAlbums.isNotEmpty()) {
            add(
                HomeStation(
                    homeDecadeStationId(homeContent.decadeFromYear, homeContent.decadeToYear),
                    HomeStationKind.Decade(homeContent.decadeLabel),
                ),
            )
        }
    }

fun homeGenreStationId(genre: String): String =
    "$HomeStationGenrePrefix$genre"

fun homeDecadeStationId(fromYear: Int, toYear: Int): String =
    "$HomeStationDecadePrefix$fromYear:$toYear"

fun parseHomeGenreStationId(id: String): String? =
    id.takeIf { it.startsWith(HomeStationGenrePrefix) }?.removePrefix(HomeStationGenrePrefix)

fun parseHomeDecadeStationId(id: String): HomeDecadeRange? {
    val value = id.takeIf { it.startsWith(HomeStationDecadePrefix) }
        ?.removePrefix(HomeStationDecadePrefix)
        ?: return null
    val years = value.split(":")
    val fromYear = years.getOrNull(0)?.toIntOrNull() ?: return null
    val toYear = years.getOrNull(1)?.toIntOrNull() ?: return null
    return HomeDecadeRange(fromYear, toYear)
}

data class HomeDecadeRange(
    val fromYear: Int,
    val toYear: Int,
)

private data class HomeDecadePick(
    val label: String,
    val fromYear: Int,
    val toYear: Int,
    val albums: List<Album>,
)

private data class HomeDecadeCandidate(
    val fromYear: Int,
    val toYear: Int,
)

private fun List<HomeAlbumYear>.toHomeDecadeCandidates(date: HomeDate): List<HomeDecadeCandidate> =
    groupBy { it.year.floorToDecade() }
        .map { (decade, years) ->
            decade to years.sumOf { it.albumCount }
        }
        .sortedWith(compareByDescending<Pair<Int, Long>> { it.second }.thenByDescending { it.first })
        .take(HomeDecadeCandidateLimit)
        .rotatedBy(date.dayOfYear)
        .map { (decade, _) -> HomeDecadeCandidate(decade, decade + 9) }

private fun fallbackHomeDecadeCandidates(date: HomeDate): List<HomeDecadeCandidate> {
    val currentDecade = date.year.floorToDecade()
    return generateSequence(currentDecade) { previous ->
        (previous - 10).takeIf { it >= HomeEarliestFallbackDecade }
    }
        .take(HomeDecadeCandidateLimit)
        .toList()
        .rotatedBy(date.dayOfYear)
        .map { decade -> HomeDecadeCandidate(decade, minOf(decade + 9, date.year)) }
}

private fun homeDecadeLabel(fromYear: Int): String =
    "The ${fromYear}s"

fun Int.floorToDecade(): Int =
    (this / 10) * 10

fun <T> List<T>.rotatedBy(offset: Int): List<T> {
    if (isEmpty()) return this
    val normalizedOffset = offset.floorMod(size)
    return drop(normalizedOffset) + take(normalizedOffset)
}

private fun Int.floorMod(divisor: Int): Int =
    ((this % divisor) + divisor) % divisor

const val HomeStationLibrary = "library"
const val HomeStationRandomAlbum = "random-album"
const val HomeStationSomethingNew = "something-new"
const val HomeDefaultArtistLimit = 50

private const val HomeStationGenrePrefix = "genre:"
private const val HomeStationDecadePrefix = "decade:"
private const val HomeDecadeCandidateLimit = 8
private const val HomeEarliestFallbackDecade = 1950
