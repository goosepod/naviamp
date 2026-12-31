package app.naviamp.domain.popular

import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import app.naviamp.domain.Track

data class ArtistPopularTrackCandidate(
    val source: String,
    val sourceTrackId: String,
    val rank: Int,
    val title: String,
    val albumTitle: String? = null,
    val durationSeconds: Int? = null,
)

data class ArtistPopularTrackMatch(
    val candidate: ArtistPopularTrackCandidate,
    val matchedTrack: Track,
    val fetchedAtEpochMillis: Long,
)

/**
 * A popular-track lookup: the [matches] in the library, whether the source returned any popular
 * tracks at all, and whether the source could be asked. "None in your library", "the server has
 * none" and "the server could not be asked" stay distinct.
 */
data class ArtistPopularTracksLookup(
    val matches: List<ArtistPopularTrackMatch> = emptyList(),
    val sourceReturnedTracks: Boolean = matches.isNotEmpty(),
    val sourceAvailable: Boolean = true,
)

data class ArtistPopularTracksResult(
    val source: String,
    val candidates: List<ArtistPopularTrackCandidate> = emptyList(),
    val matchedTracksBySourceTrackId: Map<String, Track> = emptyMap(),
    /** False when no request ran (offline, or no popular-track capability), unlike an empty response. */
    val lookedUp: Boolean = true,
)

data class SimilarArtistCandidate(
    val source: String,
    val sourceArtistId: String,
    val name: String,
    val imageUrl: String? = null,
    val externalUrl: String? = null,
    val musicBrainzId: String? = null,
)

data class SimilarArtistMatch(
    val candidate: SimilarArtistCandidate,
    val matchedArtist: Artist? = null,
)

interface ArtistPopularTracksClient {
    val source: String
    suspend fun popularTracks(artist: Artist, limit: Int = 10): ArtistPopularTracksResult
}

interface SimilarArtistsClient {
    suspend fun similarArtists(artist: Artist, limit: Int = 10): List<SimilarArtistCandidate>
}

interface ArtistPopularTracksRepository {
    fun artistPopularTracks(
        sourceId: String,
        artistId: ArtistId,
        source: String = NavidromeAgentMetadataSource,
    ): List<ArtistPopularTrackMatch>

    fun replaceArtistPopularTracks(
        sourceId: String,
        artistId: ArtistId,
        source: String,
        candidates: List<ArtistPopularTrackCandidate>,
        matchedTracksBySourceTrackId: Map<String, Track>,
        fetchedAtEpochMillis: Long,
    )
}

class SessionArtistPopularTracksRepository : ArtistPopularTracksRepository {
    private val matchesByKey = mutableMapOf<SessionPopularTracksKey, List<ArtistPopularTrackMatch>>()

    override fun artistPopularTracks(
        sourceId: String,
        artistId: ArtistId,
        source: String,
    ): List<ArtistPopularTrackMatch> =
        matchesByKey[SessionPopularTracksKey(sourceId, artistId, source)].orEmpty()

    override fun replaceArtistPopularTracks(
        sourceId: String,
        artistId: ArtistId,
        source: String,
        candidates: List<ArtistPopularTrackCandidate>,
        matchedTracksBySourceTrackId: Map<String, Track>,
        fetchedAtEpochMillis: Long,
    ) {
        matchesByKey[SessionPopularTracksKey(sourceId, artistId, source)] = candidates.mapNotNull { candidate ->
            matchedTracksBySourceTrackId[candidate.sourceTrackId]?.let { track ->
                ArtistPopularTrackMatch(candidate, track, fetchedAtEpochMillis)
            }
        }
    }
}

private data class SessionPopularTracksKey(
    val sourceId: String,
    val artistId: ArtistId,
    val source: String,
)

class ArtistPopularTracksService(
    private val repository: ArtistPopularTracksRepository,
    private val libraryTracksForArtist: suspend (Artist, Long) -> List<Track>,
    private val client: ArtistPopularTracksClient,
    private val nowMillis: () -> Long = { currentTimeMillis() },
    /** Gets the tracks that the server sent, and a time before they were asked for. */
    private val saveServerHearts: suspend (sourceId: String, List<Track>, requestedAtEpochMillis: Long) -> Unit = { _, _, _ -> },
    /** Returns when the saved library has its hearts, or could not get them. */
    private val awaitSavedHearts: suspend () -> Unit = {},
) {
    private val requestedLimits = mutableMapOf<SessionPopularTracksKey, Int>()

    suspend fun popularTracks(
        sourceId: String,
        artist: Artist,
        limit: Int = 10,
        forceRefresh: Boolean = false,
        ensureRequestedLimit: Boolean = false,
    ): List<ArtistPopularTrackMatch> =
        lookupPopularTracks(sourceId, artist, limit, forceRefresh, ensureRequestedLimit).matches

    suspend fun lookupPopularTracks(
        sourceId: String,
        artist: Artist,
        limit: Int = 10,
        forceRefresh: Boolean = false,
        ensureRequestedLimit: Boolean = false,
    ): ArtistPopularTracksLookup {
        val source = client.source
        val cached = repository.artistPopularTracks(sourceId, artist.id, source)
        val key = SessionPopularTracksKey(sourceId, artist.id, source)
        if (!forceRefresh && cached.isNotEmpty() && (!ensureRequestedLimit ||
                cached.size >= limit || (requestedLimits[key] ?: 0) >= limit)) {
            return ArtistPopularTracksLookup(cached.take(limit))
        }

        val requestedAt = nowMillis()
        val result = client.popularTracks(artist, limit)
        if (!result.lookedUp) {
            // Keep the requested limit unrecorded, so the next lookup with a source asks it again.
            return ArtistPopularTracksLookup(cached.take(limit), sourceAvailable = cached.isNotEmpty())
        }
        val candidates = result.candidates
        if (candidates.isEmpty()) {
            requestedLimits[key] = limit
            return ArtistPopularTracksLookup(cached.take(limit))
        }

        val serverTracks = result.matchedTracksBySourceTrackId.values.distinctBy { it.id }
        awaitSavedHearts()
        if (serverTracks.isNotEmpty()) saveServerHearts(sourceId, serverTracks, requestedAt)
        val matchedTracks = result.matchedTracksBySourceTrackId.ifEmpty {
            val libraryTracks = libraryTracksForArtist(artist, 5_000)
            matchPopularTracks(candidates, libraryTracks)
        }
        repository.replaceArtistPopularTracks(
            sourceId = sourceId,
            artistId = artist.id,
            source = result.source,
            candidates = candidates,
            matchedTracksBySourceTrackId = matchedTracks,
            fetchedAtEpochMillis = nowMillis(),
        )
        requestedLimits[key] = limit
        return ArtistPopularTracksLookup(
            matches = repository.artistPopularTracks(sourceId, artist.id, result.source).take(limit),
            sourceReturnedTracks = true,
        )
    }
}

class SimilarArtistsService(
    private val libraryArtistsSearch: suspend (String, Long) -> List<Artist>,
    private val client: SimilarArtistsClient,
    private val fallbackArtistsSearch: suspend (String, Long) -> List<Artist> = { _, _ -> emptyList() },
) {
    suspend fun similarArtists(
        artist: Artist,
        limit: Int = 10,
    ): List<SimilarArtistMatch> {
        val candidates = client.similarArtists(artist, limit).withDistinctIds()
        if (candidates.isEmpty()) return emptyList()

        return candidates.map { candidate ->
            val searchName = artistNameKey(candidate.name)
            val matchedArtist = libraryArtistsSearch(candidate.name, SimilarArtistMatchSearchLimit)
                .firstOrNull { artistNameKey(it.name) == searchName }
                ?: fallbackArtistsSearch(candidate.name, SimilarArtistMatchSearchLimit)
                    .firstOrNull { artistNameKey(it.name) == searchName }
            SimilarArtistMatch(
                candidate = candidate,
                matchedArtist = matchedArtist,
            )
        }
    }

    suspend fun similarArtists(
        artistName: String,
        limit: Int = 10,
    ): List<SimilarArtistMatch> {
        val resolvedArtist = libraryArtistsSearch(artistName, 1)
            .firstOrNull { it.name.equals(artistName, ignoreCase = true) }
            ?: return emptyList()
        return similarArtists(resolvedArtist, limit)
    }
}

private const val SimilarArtistMatchSearchLimit = 8L

fun matchPopularTracks(
    candidates: List<ArtistPopularTrackCandidate>,
    libraryTracks: List<Track>,
): Map<String, Track> {
    val tracksByTitle = libraryTracks.flatMap { track ->
        track.title.popularTrackSearchKeys().map { key -> key to track }
    }.groupBy(
        keySelector = { it.first },
        valueTransform = { it.second },
    )

    return candidates.mapNotNull { candidate ->
        val candidateKeys = candidate.title.popularTrackSearchKeys()
        val matches = candidateKeys
            .flatMap { key -> tracksByTitle[key].orEmpty() }
            .distinctBy { it.id }
            .ifEmpty {
                libraryTracks
                    .filter { track -> candidateKeys.any { key -> track.title.popularTrackSearchKeys().any { it.fuzzyTitleMatches(key) } } }
                    .distinctBy { it.id }
            }
        val match = matches.bestMatchFor(candidate) ?: return@mapNotNull null
        candidate.sourceTrackId to match
    }.toMap()
}

private fun List<Track>.bestMatchFor(candidate: ArtistPopularTrackCandidate): Track? {
    if (isEmpty()) return null
    val candidateAlbum = candidate.albumTitle?.popularTrackSearchText()
    return minByOrNull { track ->
        var score = 0
        val trackAlbum = track.albumTitle?.popularTrackSearchText()
        if (candidateAlbum != null && trackAlbum != null && candidateAlbum != trackAlbum) score += 2
        val candidateDuration = candidate.durationSeconds
        val trackDuration = track.durationSeconds
        if (candidateDuration != null && trackDuration != null) {
            score += kotlin.math.abs(candidateDuration - trackDuration).coerceAtMost(60)
        }
        score
    }
}

private fun String.popularTrackSearchText(): String =
    lowercase()
        .replace(Regex("&"), " and ")
        .replace(Regex("\\([^)]*\\)|\\[[^]]*]"), " ")
        .replace(Regex("\\b(feat|featuring|ft)\\.?\\b.*$"), " ")
        .replace(Regex("\\s+[-–—]\\s+.*\\b(remaster|remastered|remix|edit|version|mono|stereo|live|explicit|clean|deluxe|bonus)\\b.*$"), " ")
        .replace(Regex("\\b(\\d{4}\\s*)?(remaster(ed)?|radio edit|single version|album version|mono|stereo|explicit|clean)\\b"), " ")
        .replace(Regex("[^a-z0-9]+"), " ")
        .trim()

private fun String.popularTrackSearchKeys(): Set<String> {
    val primary = popularTrackSearchText()
    if (primary.isBlank()) return emptySet()
    val withoutTrailingVersion = primary
        .replace(Regex("\\b(remaster(ed)?|remix|edit|version|mono|stereo|live|explicit|clean|deluxe|bonus)\\b.*$"), " ")
        .replace(Regex("[^a-z0-9]+"), " ")
        .trim()
    return setOf(primary, withoutTrailingVersion)
        .filter { it.length >= 2 }
        .toSet()
}

private fun String.fuzzyTitleMatches(other: String): Boolean {
    if (this == other) return true
    if (length < 4 || other.length < 4) return false
    return startsWith(other) || other.startsWith(this)
}

const val NavidromeAgentMetadataSource = "navidrome"

@OptIn(kotlin.time.ExperimentalTime::class)
internal fun currentTimeMillis(): Long =
    kotlin.time.Clock.System.now().toEpochMilliseconds()
