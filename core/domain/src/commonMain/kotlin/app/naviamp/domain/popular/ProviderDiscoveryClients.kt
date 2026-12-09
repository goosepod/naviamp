package app.naviamp.domain.popular

import app.naviamp.domain.Artist

/** The current provider's popular tracks, cached under that provider's own [source] key. */
class ProviderArtistPopularTracksClient(
    private val clientProvider: () -> ArtistPopularTracksClient?,
    private val fallbackSource: String = NavidromeAgentMetadataSource,
) : ArtistPopularTracksClient {
    override val source: String get() = clientProvider()?.source ?: fallbackSource

    override suspend fun popularTracks(artist: Artist, limit: Int): ArtistPopularTracksResult =
        clientProvider()?.popularTracks(artist, limit)
            ?: ArtistPopularTracksResult(source = source, lookedUp = false)
}

/**
 * [client] while [offline] is false. Offline it keeps the client's cache key but asks nothing, so
 * saved popular tracks still load and the lookup reports that the source was unavailable.
 */
class OfflineAwareArtistPopularTracksClient(
    private val client: ArtistPopularTracksClient,
    private val offline: () -> Boolean,
) : ArtistPopularTracksClient {
    override val source: String get() = client.source

    override suspend fun popularTracks(artist: Artist, limit: Int): ArtistPopularTracksResult =
        if (offline()) ArtistPopularTracksResult(source = source, lookedUp = false)
        else client.popularTracks(artist, limit)
}

class ProviderSimilarArtistsClient(
    private val clientProvider: () -> SimilarArtistsClient?,
) : SimilarArtistsClient {
    override suspend fun similarArtists(artist: Artist, limit: Int): List<SimilarArtistCandidate> =
        clientProvider()?.similarArtists(artist, limit).orEmpty()
}
