package app.naviamp.domain.artwork

import app.naviamp.domain.ArtistInfo

/** Where a resolved artist logo or backdrop came from, for diagnostics and source credits. */
enum class ArtistArtworkSource { Provider, ArtistInformation, ServerCover }

data class ResolvedArtistArtwork(
    /** Null means the artist name is shown as text. */
    val logoUrl: String?,
    val backdropUrl: String?,
    /** The next distinct candidate, used when [backdropUrl] fails to load. */
    val backdropFallbackUrl: String?,
    val logoSource: ArtistArtworkSource?,
    val backdropSource: ArtistArtworkSource?,
)

/**
 * The single source order for artist logos and backdrops. Logos only ever come from provider
 * images or (later) MusicBrainz-ID lookups, never from a name search. External sources are added
 * here between the provider and the artist-information image.
 *
 * [artistInformationImageUrl] must already honor the "Show artist information" setting.
 */
fun resolveArtistArtwork(
    info: ArtistInfo?,
    artistInformationImageUrl: String?,
    serverCoverUrl: String?,
    showLogos: Boolean,
): ResolvedArtistArtwork {
    val logo = info?.logoUrl?.takeIf { showLogos && it.isNotBlank() }
    val backdrops = buildList {
        info?.backdropUrls.orEmpty().forEach { add(it to ArtistArtworkSource.Provider) }
        artistInformationImageUrl?.let { add(it to ArtistArtworkSource.ArtistInformation) }
        serverCoverUrl?.let { add(it to ArtistArtworkSource.ServerCover) }
    }.filter { it.first.isNotBlank() }.distinctBy { it.first }
    return ResolvedArtistArtwork(
        logoUrl = logo,
        backdropUrl = backdrops.getOrNull(0)?.first,
        backdropFallbackUrl = backdrops.getOrNull(1)?.first,
        logoSource = logo?.let { ArtistArtworkSource.Provider },
        backdropSource = backdrops.getOrNull(0)?.second,
    )
}
