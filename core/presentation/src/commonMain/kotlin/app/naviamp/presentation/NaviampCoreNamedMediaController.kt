package app.naviamp.presentation

import app.naviamp.domain.Album
import app.naviamp.domain.Artist
import app.naviamp.domain.Genre
import app.naviamp.domain.InternetRadioStation
import app.naviamp.domain.Playlist
import app.naviamp.domain.Track
import app.naviamp.domain.playback.NamedMediaKind
import app.naviamp.domain.playback.NamedMediaMatch
import app.naviamp.domain.playback.NamedMediaMatchStatus
import app.naviamp.domain.playback.NamedMediaRequest
import app.naviamp.domain.playback.VoicePlayIntent
import app.naviamp.domain.playback.VoicePlayRequest
import app.naviamp.domain.playback.interpretVoicePlayRequest
import app.naviamp.domain.ArtistCredit
import app.naviamp.domain.playback.namedMediaArtistMatches
import app.naviamp.domain.playback.namedMediaKey
import app.naviamp.domain.playback.namedMediaMatch
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.MediaSearchResults
import app.naviamp.ui.NaviampArtistDetailActionRequest
import app.naviamp.ui.NaviampArtistDetailCommand
import app.naviamp.ui.NaviampArtistMediaCommand
import app.naviamp.ui.NaviampMediaItemActionRequest
import app.naviamp.ui.NaviampMediaItemCommand
import app.naviamp.ui.NaviampPlaylistDetailCommand
import app.naviamp.ui.NaviampPlaylistMediaCommand
import app.naviamp.ui.NaviampVoiceFailure
import app.naviamp.ui.SharedMediaItemUi
import app.naviamp.ui.SharedTrackRowAction
import app.naviamp.ui.SharedTrackRowActionRequest
import app.naviamp.ui.SharedTrackRowUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield

enum class NaviampNamedMediaStatus {
    /** The requested media is playing here, or the selected remote device accepted it. */
    Started,
    /** Nothing was named and the current queue resumed. */
    Resumed,
    NoSource, NoMatch, Ambiguous, Empty, Failed, SourceChanged,
    /** The named kind exists but this source cannot play it, as artist radio on some servers. */
    Unsupported,
    /** The assistant asked for something other than music, such as a podcast or audiobook. */
    NotMusic,
    /** The source is connected but its catalog could not be read, as when offline or signed out. */
    CatalogUnavailable,
    /** Playback is directed at a remote device that is not reachable. */
    RemoteUnavailable,
    /** A newer request or selection replaced this one before it played; nothing is reported. */
    Superseded,
}

data class NaviampNamedMediaResult(
    val status: NaviampNamedMediaStatus,
    val kind: NamedMediaKind,
    val name: String,
)

fun NaviampNamedMediaStatus.voiceFailure(): NaviampVoiceFailure? = when (this) {
    NaviampNamedMediaStatus.Started,
    NaviampNamedMediaStatus.Resumed,
    NaviampNamedMediaStatus.Superseded,
    -> null
    NaviampNamedMediaStatus.NoSource -> NaviampVoiceFailure.NoSource
    NaviampNamedMediaStatus.NoMatch -> NaviampVoiceFailure.NoMatch
    NaviampNamedMediaStatus.Ambiguous -> NaviampVoiceFailure.Ambiguous
    NaviampNamedMediaStatus.Unsupported -> NaviampVoiceFailure.Unsupported
    NaviampNamedMediaStatus.NotMusic -> NaviampVoiceFailure.NotMusic
    NaviampNamedMediaStatus.CatalogUnavailable -> NaviampVoiceFailure.CatalogUnavailable
    NaviampNamedMediaStatus.RemoteUnavailable -> NaviampVoiceFailure.RemoteUnavailable
    NaviampNamedMediaStatus.Empty -> NaviampVoiceFailure.Empty
    NaviampNamedMediaStatus.Failed,
    NaviampNamedMediaStatus.SourceChanged,
    -> NaviampVoiceFailure.PlaybackFailed
}

/**
 * Runs a request from an assistant that waits for an answer, such as Siri, and calls [answer]
 * exactly once: with the request's status, with [NaviampNamedMediaStatus.Failed] when it threw, or
 * with null when it never finished because the app closed or this scope was cancelled. Hosts report
 * null as "open the app". An assistant left without an answer would otherwise wait until it gives up.
 */
fun CoroutineScope.answerVoiceRequest(
    request: suspend () -> NaviampNamedMediaStatus?,
    answer: (NaviampNamedMediaStatus?) -> Unit,
): Job {
    var status: NaviampNamedMediaStatus? = null
    val job = launch {
        status = try {
            request()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            NaviampNamedMediaStatus.Failed
        }
    }
    job.invokeOnCompletion { answer(status) }
    return job
}

sealed interface NaviampNamedMediaSelection {
    data class ArtistRadio(val artist: Artist) : NaviampNamedMediaSelection
    data class ArtistCatalog(val artist: Artist, val tracks: List<Track>) : NaviampNamedMediaSelection
    data class AlbumCatalog(val album: Album, val tracks: List<Track>) : NaviampNamedMediaSelection
    data class PlaylistCatalog(val playlist: Playlist, val tracks: List<Track>) : NaviampNamedMediaSelection
    data class SingleTrack(val track: Track) : NaviampNamedMediaSelection
    data class Station(val station: InternetRadioStation) : NaviampNamedMediaSelection
    data class GenreRadio(val genre: Genre) : NaviampNamedMediaSelection
}

/** How a resolved selection ended, as reported by the shared playback owner. */
enum class NaviampNamedMediaStart { Started, Failed, RemoteUnavailable, Superseded }

fun interface NaviampNamedMediaPlayback {
    /**
     * Starts [selection]. A start that suspends before changing the queue, such as radio looking up
     * its seed, checks [stillWanted] first: false means a newer request or a source change took over.
     */
    suspend fun play(selection: NaviampNamedMediaSelection, stillWanted: () -> Boolean): NaviampNamedMediaStart
}

/**
 * The single owner of hands-free "play X" requests from every host: interpretation, source
 * readiness, catalog matching, the unqualified-request priority, overlapping requests, and the
 * result a host reports. Hosts translate their native request into [VoicePlayRequest] and present
 * the returned status; they make no decision of their own.
 *
 * An unqualified name is matched against every kind. A whole-name match beats a name that merely
 * starts with or contains the request; among equally good matches the order is artist, album,
 * track, playlist, saved station, genre ([UnqualifiedPriority]). Genres and stations are only
 * guessed from a whole-name match.
 */
class NaviampCoreNamedMediaController(
    /** The connected source, after waiting for a start-up reconnection where one is under way. */
    private val awaitProvider: suspend () -> MediaProvider?,
    private val isCurrent: (MediaProvider) -> Boolean,
    private val playback: NaviampNamedMediaPlayback,
    /** Resumes or starts the current queue; false when there is nothing to continue. */
    private val resume: () -> Boolean = { false },
    /** Shows a failure in the shared UI; hosts additionally report it through their native channel. */
    private val publishFailure: (NaviampVoiceFailure) -> Unit = {},
    /**
     * Changes whenever any playback selection starts. A selection made by hand while a voice request
     * was still searching overtakes that request, so it must not replace what the listener chose.
     */
    private val selectionGeneration: () -> Long = { 0L },
) {
    constructor(
        currentProvider: () -> MediaProvider?,
        isCurrent: (MediaProvider) -> Boolean,
        playback: NaviampNamedMediaPlayback,
    ) : this(awaitProvider = { currentProvider() }, isCurrent = isCurrent, playback = playback)

    private var latestRequest = 0L

    suspend fun play(request: VoicePlayRequest): NaviampNamedMediaResult =
        when (val intent = interpretVoicePlayRequest(request)) {
            VoicePlayIntent.Resume -> {
                val serial = ++latestRequest
                // A launch request must continue the restored session, not the empty one before it.
                awaitProvider()
                if (serial != latestRequest) NaviampNamedMediaResult(NaviampNamedMediaStatus.Superseded, NamedMediaKind.Any, "")
                else resumed(serial)
            }
            VoicePlayIntent.Unrecognized -> {
                latestRequest++
                reported(NaviampNamedMediaResult(NaviampNamedMediaStatus.NoMatch, request.structuredKind ?: NamedMediaKind.Any, ""))
            }
            VoicePlayIntent.NotMusic -> {
                latestRequest++
                reported(NaviampNamedMediaResult(NaviampNamedMediaStatus.NotMusic, NamedMediaKind.Any, request.query.trim()))
            }
            is VoicePlayIntent.Named -> play(intent.attempts, intent.resumeIfMissing)
        }

    suspend fun play(request: NamedMediaRequest): NaviampNamedMediaResult = play(listOf(request))

    private fun resumed(serial: Long): NaviampNamedMediaResult {
        val status = if (resume()) NaviampNamedMediaStatus.Resumed else NaviampNamedMediaStatus.NoMatch
        return reported(NaviampNamedMediaResult(status, NamedMediaKind.Any, ""), serial)
    }

    private suspend fun play(attempts: List<NamedMediaRequest>, resumeIfMissing: Boolean = false): NaviampNamedMediaResult {
        val serial = ++latestRequest
        val primary = attempts.first()
        fun result(status: NaviampNamedMediaStatus, request: NamedMediaRequest = primary) =
            NaviampNamedMediaResult(status, request.kind, request.name)
        val provider = awaitProvider() ?: return reported(result(NaviampNamedMediaStatus.NoSource), serial)
        // Read after the wait: the restored session is a selection too, and it is not the listener's.
        val generation = selectionGeneration()
        fun stillWanted() = serial == latestRequest && isCurrent(provider) && selectionGeneration() == generation
        val catalog = Catalog(provider)
        var resolved: Pair<NamedMediaRequest, Resolution>? = null
        try {
            for (attempt in attempts) {
                val resolution = resolve(catalog, attempt)
                if (resolution.status == NaviampNamedMediaStatus.NoMatch) continue
                resolved = attempt to resolution
                break
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return reported(result(NaviampNamedMediaStatus.CatalogUnavailable), serial)
        }
        val (request, resolution) = resolved ?: return when {
            serial != latestRequest -> result(NaviampNamedMediaStatus.Superseded)
            resumeIfMissing -> resumed(serial)
            else -> reported(result(NaviampNamedMediaStatus.NoMatch), serial)
        }
        val selection = resolution.selection ?: return reported(result(resolution.status, request), serial)
        // A request that lost its place while the catalog answered must not replace the queue, nor
        // what the listener picked by hand in the meantime.
        if (serial != latestRequest || selectionGeneration() != generation) {
            return result(NaviampNamedMediaStatus.Superseded, request)
        }
        if (!isCurrent(provider)) return reported(result(NaviampNamedMediaStatus.SourceChanged, request), serial)
        if (selection.tracks()?.isEmpty() == true) return reported(result(NaviampNamedMediaStatus.Empty, request), serial)
        val start = try {
            // Transactions consult this after slow lookups and before starting their own selection.
            playback.play(selection, ::stillWanted)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            NaviampNamedMediaStart.Failed
        }
        return reported(
            result(
                when (start) {
                    NaviampNamedMediaStart.Started -> NaviampNamedMediaStatus.Started
                    NaviampNamedMediaStart.Failed -> NaviampNamedMediaStatus.Failed
                    NaviampNamedMediaStart.RemoteUnavailable -> NaviampNamedMediaStatus.RemoteUnavailable
                    NaviampNamedMediaStart.Superseded -> NaviampNamedMediaStatus.Superseded
                },
                request,
            ),
            serial,
        )
    }

    /** Only the newest request speaks: an overtaken one stays silent so its error cannot mislead. */
    private fun reported(result: NaviampNamedMediaResult, serial: Long = latestRequest): NaviampNamedMediaResult {
        if (serial != latestRequest) return result.copy(status = NaviampNamedMediaStatus.Superseded)
        result.status.voiceFailure()?.let(publishFailure)
        return result
    }

    private suspend fun resolve(catalog: Catalog, request: NamedMediaRequest): Resolution {
        val provider = catalog.provider
        return when (request.kind) {
            NamedMediaKind.ArtistRadio -> catalog.artist(request).select { artist ->
                if (!provider.capabilities.supportsArtistRadio) Resolution(NaviampNamedMediaStatus.Unsupported)
                else Resolution(NaviampNamedMediaSelection.ArtistRadio(artist))
            }
            NamedMediaKind.Artist -> catalog.artist(request).select { artist -> Resolution(catalog.artistCatalog(artist)) }
            NamedMediaKind.Album -> catalog.album(request).select { album ->
                Resolution(NaviampNamedMediaSelection.AlbumCatalog(album, provider.album(album.id).tracks))
            }
            NamedMediaKind.Track -> catalog.track(request).select { Resolution(NaviampNamedMediaSelection.SingleTrack(it)) }
            NamedMediaKind.Playlist -> catalog.playlist(request, lenient = false).select { playlist ->
                Resolution(NaviampNamedMediaSelection.PlaylistCatalog(playlist, provider.playlistTracks(playlist.id)))
            }
            NamedMediaKind.Station -> catalog.station(request, lenient = false)
                .select { Resolution(NaviampNamedMediaSelection.Station(it)) }
            NamedMediaKind.Genre -> catalog.genre(request, lenient = false)
                .select { Resolution(NaviampNamedMediaSelection.GenreRadio(it)) }
            NamedMediaKind.Any -> resolveUnqualified(catalog, request)
        }
    }

    private suspend fun resolveUnqualified(catalog: Catalog, request: NamedMediaRequest): Resolution {
        val provider = catalog.provider
        // Genres and stations are short common words; only a whole-name match may claim the request.
        val exact = request.copy(exactOnly = true)
        val matches: Map<NamedMediaKind, NamedMediaMatch<*>> = buildMap {
            put(NamedMediaKind.Album, catalog.album(request))
            put(NamedMediaKind.Track, catalog.track(request))
            // "X by Y" can only name something that has an artist.
            if (request.artist == null) {
                put(NamedMediaKind.Artist, catalog.artist(request))
                put(NamedMediaKind.Playlist, catalog.playlist(request, lenient = true))
                put(NamedMediaKind.Station, catalog.station(exact, lenient = true))
                put(NamedMediaKind.Genre, catalog.genre(exact, lenient = true))
            }
        }
        val candidates = UnqualifiedPriority.mapNotNull { kind -> matches[kind]?.let { kind to it } }
        val best = candidates.mapNotNull { it.second.quality }.minOrNull()
            ?: return Resolution(NaviampNamedMediaStatus.NoMatch)
        val (kind, match) = candidates.first { it.second.quality == best }
        if (match.status == NamedMediaMatchStatus.Ambiguous) return Resolution(NaviampNamedMediaStatus.Ambiguous)
        return when (kind) {
            NamedMediaKind.Artist -> Resolution(catalog.artistCatalog(match.item as Artist))
            NamedMediaKind.Album -> (match.item as Album).let { album ->
                Resolution(NaviampNamedMediaSelection.AlbumCatalog(album, provider.album(album.id).tracks))
            }
            NamedMediaKind.Track -> Resolution(NaviampNamedMediaSelection.SingleTrack(match.item as Track))
            NamedMediaKind.Playlist -> (match.item as Playlist).let { playlist ->
                Resolution(NaviampNamedMediaSelection.PlaylistCatalog(playlist, provider.playlistTracks(playlist.id)))
            }
            NamedMediaKind.Station -> Resolution(NaviampNamedMediaSelection.Station(match.item as InternetRadioStation))
            else -> Resolution(NaviampNamedMediaSelection.GenreRadio(match.item as Genre))
        }
    }

    private class Resolution(val status: NaviampNamedMediaStatus, val selection: NaviampNamedMediaSelection? = null) {
        constructor(selection: NaviampNamedMediaSelection) : this(NaviampNamedMediaStatus.Started, selection)
    }

    private inline fun <T> NamedMediaMatch<T>.select(found: (T) -> Resolution): Resolution = when (status) {
        NamedMediaMatchStatus.Missing -> Resolution(NaviampNamedMediaStatus.NoMatch)
        NamedMediaMatchStatus.Ambiguous -> Resolution(NaviampNamedMediaStatus.Ambiguous)
        NamedMediaMatchStatus.Matched -> item?.let(found) ?: Resolution(NaviampNamedMediaStatus.NoMatch)
    }

    /** One request's view of the provider catalog; each list is fetched at most once per name. */
    private class Catalog(val provider: MediaProvider) {
        private val searches = mutableMapOf<String, MediaSearchResults>()
        private var playlists: List<Playlist>? = null
        private var stations: List<InternetRadioStation>? = null
        private var genres: List<Genre>? = null

        private suspend fun search(name: String) = searches.getOrPut(name) { provider.search(name, SearchLimit) }

        suspend fun artist(request: NamedMediaRequest) =
            namedMediaMatch(request.name, search(request.name).artists, request.exactOnly, name = Artist::name)

        suspend fun album(request: NamedMediaRequest) = namedMediaMatch(
            request.name,
            search(request.name).albums.filter { request.artist == null || namedMediaArtistMatches(request.artist!!, it.artistName, it.artistCredits.map(ArtistCredit::name)) },
            request.exactOnly,
            // Editions of one album share a title and artist: take the provider's first.
            sameItem = { "${it.title.namedMediaKey()}|${it.artistName.namedMediaKey()}" },
            name = Album::title,
        )

        suspend fun track(request: NamedMediaRequest) = namedMediaMatch(
            request.name,
            search(request.name).tracks.filter { request.artist == null || namedMediaArtistMatches(request.artist!!, it.artistName, it.artistCredits.map(ArtistCredit::name)) },
            request.exactOnly,
            // The same song on several releases is one answer, not a question for the driver.
            sameItem = { "${it.title.namedMediaKey()}|${it.artistName.namedMediaKey()}" },
            name = Track::title,
        )

        /** [lenient] is the unqualified search, where one unsupported list must not fail the rest. */
        suspend fun playlist(request: NamedMediaRequest, lenient: Boolean): NamedMediaMatch<Playlist> {
            val all = playlists ?: load(lenient) { provider.playlists(PlaylistLimit) }.also { playlists = it }
            return namedMediaMatch(request.name, all, request.exactOnly, name = Playlist::name)
        }

        suspend fun station(request: NamedMediaRequest, lenient: Boolean): NamedMediaMatch<InternetRadioStation> {
            val all = stations ?: load(lenient) { provider.internetRadioStations() }.also { stations = it }
            return namedMediaMatch(request.name, all, request.exactOnly, name = InternetRadioStation::name)
        }

        suspend fun genre(request: NamedMediaRequest, lenient: Boolean): NamedMediaMatch<Genre> {
            val all = genres ?: load(lenient) { provider.genres(GenreLimit) }.also { genres = it }
            return namedMediaMatch(request.name, all, request.exactOnly, name = Genre::name)
        }

        /** The artist's normal Play: every album in the provider's order. */
        suspend fun artistCatalog(artist: Artist) = NaviampNamedMediaSelection.ArtistCatalog(
            artist,
            provider.artist(artist.id).albums.flatMap { provider.album(it.id).tracks },
        )

        private suspend fun <T> load(lenient: Boolean, fetch: suspend () -> List<T>): List<T> =
            if (!lenient) fetch() else try {
                fetch()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
    }

    companion object {
        /** Tie-break among equally good matches for an unqualified "play X". */
        val UnqualifiedPriority = listOf(
            NamedMediaKind.Artist, NamedMediaKind.Album, NamedMediaKind.Track,
            NamedMediaKind.Playlist, NamedMediaKind.Station, NamedMediaKind.Genre,
        )
        private const val SearchLimit = 50
        private const val PlaylistLimit = 5_000
        private const val GenreLimit = 5_000
    }
}

private fun NaviampNamedMediaSelection.tracks(): List<Track>? = when (this) {
    is NaviampNamedMediaSelection.ArtistCatalog -> tracks
    is NaviampNamedMediaSelection.AlbumCatalog -> tracks
    is NaviampNamedMediaSelection.PlaylistCatalog -> tracks
    is NaviampNamedMediaSelection.SingleTrack,
    is NaviampNamedMediaSelection.ArtistRadio,
    is NaviampNamedMediaSelection.Station,
    is NaviampNamedMediaSelection.GenreRadio,
    -> null
}

/**
 * The in-app playback command that names the same media as [this] selection. It exists to route a
 * voice request to the selected remote playback destination exactly as a tap would; a remote target
 * resolves the media from its type and provider ID. Genre radio has no remote form and, like its
 * in-app action, is always built on this device.
 */
internal fun NaviampNamedMediaSelection.destinationCommand(): NaviampCoreCommand? = when (this) {
    is NaviampNamedMediaSelection.ArtistRadio -> NaviampCoreCommand.Media.ItemAction(
        NaviampMediaItemActionRequest(
            SharedMediaItemUi(artist.id.value, artist.name, ""),
            NaviampMediaItemCommand.Artist(NaviampArtistMediaCommand.StartRadio),
        ),
    )
    is NaviampNamedMediaSelection.ArtistCatalog -> NaviampCoreCommand.Detail.Artist(
        NaviampArtistDetailActionRequest(
            SharedMediaItemUi(artist.id.value, artist.name, ""),
            NaviampArtistDetailCommand.PlayCatalog(albums = emptyList(), shuffle = false),
        ),
    )
    is NaviampNamedMediaSelection.AlbumCatalog -> NaviampCoreCommand.Media.ItemAction(
        NaviampMediaItemActionRequest(
            SharedMediaItemUi(album.id.value, album.title, album.artistName),
            NaviampMediaItemCommand.PlayAlbum,
        ),
    )
    is NaviampNamedMediaSelection.PlaylistCatalog -> NaviampCoreCommand.Media.ItemAction(
        NaviampMediaItemActionRequest(
            SharedMediaItemUi(playlist.id, playlist.name, ""),
            NaviampMediaItemCommand.Playlist(
                NaviampPlaylistMediaCommand.Detail(NaviampPlaylistDetailCommand.Play(shuffle = false)),
            ),
        ),
    )
    is NaviampNamedMediaSelection.SingleTrack -> NaviampCoreCommand.Media.TrackAction(
        SharedTrackRowActionRequest(
            SharedTrackRowUi(track.id.value, track.title, track.artistName),
            SharedTrackRowAction.Select,
        ),
    )
    is NaviampNamedMediaSelection.Station -> NaviampCoreCommand.Home.SelectInternetRadio(
        SharedMediaItemUi(station.id, station.name, ""),
    )
    is NaviampNamedMediaSelection.GenreRadio -> null
}

/**
 * Waits until the selection started after generation [before] is audibly playing. Acceptance by the
 * queue is not success: the stream may still fail to resolve or the engine to start.
 */
internal suspend fun StateFlow<NaviampCoreState>.awaitNamedMediaStart(
    before: Long,
    timeoutMillis: Long = NamedMediaStartTimeoutMillis,
): NaviampNamedMediaStart {
    val expected = value.playbackSelectionGeneration
    // The shared transaction accepted the request without a new engine selection to observe.
    if (expected == before) return NaviampNamedMediaStart.Started
    val settled = withTimeoutOrNull(timeoutMillis) {
        first {
            it.playbackSelectionGeneration != expected ||
                it.failedPlaybackSelectionGeneration == expected ||
                it.readyPlaybackSelectionGeneration == expected
        }
    } ?: return NaviampNamedMediaStart.Failed
    return when {
        settled.playbackSelectionGeneration != expected -> NaviampNamedMediaStart.Superseded
        settled.failedPlaybackSelectionGeneration == expected -> NaviampNamedMediaStart.Failed
        else -> NaviampNamedMediaStart.Started
    }
}

internal const val NamedMediaStartTimeoutMillis = 30_000L

/**
 * The source a voice request should search once start-up has settled. A request can arrive with the
 * process, before the saved source has reconnected. The saved playback session is restored as that
 * connection completes, and a restore that lands after the request would replace what the listener
 * asked for with the previous queue, so the reconnection and [pendingSessionRestore] finish first.
 * Null when no source is selected, or when the saved one does not come back within [timeoutMillis].
 */
internal suspend fun awaitNamedMediaSource(
    state: StateFlow<NaviampCoreState>,
    current: () -> MediaProvider?,
    pendingSessionRestore: () -> Job?,
    timeoutMillis: Long = NamedMediaSourceReadyTimeoutMillis,
): MediaProvider? {
    fun settled(value: NaviampCoreState): Boolean {
        val settings = value.shell.connectionSettings
        val connection = settings.connection
        return if (current() != null) !connection.restoringConnection
        else settings.currentSourceId == null && !connection.isConnecting && !connection.restoringConnection
    }
    withTimeoutOrNull(timeoutMillis) {
        if (!settled(state.value)) {
            state.first(::settled)
            // The connection publishes its settled state just before it starts the session restore,
            // in the same uninterrupted step. A wait resumed inside that step would look for the
            // restore too early: let the step finish first.
            yield()
        }
        pendingSessionRestore()?.join()
    }
    return current()
}

/** How long a request that arrives with the process waits for the saved source to reconnect. */
internal const val NamedMediaSourceReadyTimeoutMillis = 15_000L
