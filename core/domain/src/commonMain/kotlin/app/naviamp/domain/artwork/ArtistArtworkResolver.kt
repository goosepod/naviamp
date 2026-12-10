package app.naviamp.domain.artwork

import app.naviamp.domain.ArtistInfo

/** Where a resolved artist logo or backdrop came from, for diagnostics and source credits. */
enum class ArtistArtworkSource { Provider, FanartTv, ArtistInformation, ServerCover }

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
 * The single source order for artist logos and backdrops: provider images, then fanart.tv by
 * MusicBrainz ID, then the artist-information image and the server cover. Logos only ever come from
 * provider images or MusicBrainz-ID lookups, never from a name search.
 *
 * [artistInformationImageUrl] must already honor the "Show artist information" setting.
 */
fun resolveArtistArtwork(
    info: ArtistInfo?,
    artistInformationImageUrl: String?,
    serverCoverUrl: String?,
    showLogos: Boolean,
    fanartTv: ExternalArtistArtwork? = null,
): ResolvedArtistArtwork {
    val logo = listOfNotNull(
        info?.logoUrl?.let { it to ArtistArtworkSource.Provider },
        fanartTv?.logoUrl?.let { it to ArtistArtworkSource.FanartTv },
    ).firstOrNull { showLogos && it.first.isNotBlank() }
    val backdrops = buildList {
        info?.backdropUrls.orEmpty().forEach { add(it to ArtistArtworkSource.Provider) }
        fanartTv?.backdropUrls.orEmpty().forEach { add(it to ArtistArtworkSource.FanartTv) }
        artistInformationImageUrl?.let { add(it to ArtistArtworkSource.ArtistInformation) }
        serverCoverUrl?.let { add(it to ArtistArtworkSource.ServerCover) }
    }.filter { it.first.isNotBlank() }.distinctBy { it.first }
    return ResolvedArtistArtwork(
        logoUrl = logo?.first,
        backdropUrl = backdrops.getOrNull(0)?.first,
        backdropFallbackUrl = backdrops.getOrNull(1)?.first,
        logoSource = logo?.second,
        backdropSource = backdrops.getOrNull(0)?.second,
    )
}

/**
 * Whether the immersive page still lacks something fanart.tv could supply. Lookups need a
 * MusicBrainz ID and never fall back to the artist name.
 */
fun ArtistInfo?.needsExternalArtistArtwork(showLogos: Boolean): Boolean {
    if (normalizedMusicBrainzId(this?.musicBrainzId) == null) return false
    val missingLogo = showLogos && this?.logoUrl.isNullOrBlank()
    val missingBackdrop = this?.backdropUrls.orEmpty().none { it.isNotBlank() }
    return missingLogo || missingBackdrop
}
