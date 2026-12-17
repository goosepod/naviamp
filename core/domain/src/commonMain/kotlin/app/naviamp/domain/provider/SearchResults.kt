package app.naviamp.domain.provider

import app.naviamp.domain.AlbumDetails
import app.naviamp.domain.Track

const val SearchDebounceMillis: Long = 250
const val SearchResultLimit: Int = 20

/** What a search reports beside its results; the UI words it in the selected language. */
sealed interface SearchStatus {
    data object Searching : SearchStatus
    data object Disconnected : SearchStatus
    data object NoMatches : SearchStatus
    data class Matches(val count: Int) : SearchStatus

    /** [providerMessage] is the provider's own explanation, shown as it is when present. */
    data class Failed(val providerMessage: String? = null) : SearchStatus
}

data class SearchResultsUpdate(
    val results: MediaSearchResults,
    val status: SearchStatus?,
)

fun normalizedSearchQuery(query: String): String? =
    query.trim().takeIf { it.isNotEmpty() }

fun MediaSearchResults.totalCount(): Int =
    artists.size + albums.size + tracks.size

suspend fun searchResultsUpdate(
    query: String,
    limit: Int = SearchResultLimit,
    search: suspend (query: String, limit: Int) -> MediaSearchResults,
): SearchResultsUpdate =
    runCatching {
        val results = search(query, limit)
        SearchResultsUpdate(
            results = results,
            status = if (results.isEmpty) SearchStatus.NoMatches else SearchStatus.Matches(results.totalCount()),
        )
    }.getOrElse { error ->
        SearchResultsUpdate(
            results = MediaSearchResults(),
            status = SearchStatus.Failed(error.message),
        )
    }

fun allKnownTracks(
    searchResults: MediaSearchResults,
    albumDetail: AlbumDetails?,
): List<Track> =
    albumDetail?.tracks ?: searchResults.tracks
