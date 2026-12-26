package app.naviamp.presentation

import app.naviamp.domain.Album
import app.naviamp.domain.Artist
import app.naviamp.domain.Genre
import app.naviamp.domain.InternetRadioStation
import app.naviamp.domain.Playlist
import app.naviamp.domain.Track
import app.naviamp.domain.media.reconciledAppearances
import app.naviamp.domain.playback.NamedMediaKind
import app.naviamp.domain.playback.NamedMediaMatch
import app.naviamp.domain.playback.NamedMediaMatchStatus
import app.naviamp.domain.playback.NamedMediaRequest
import app.naviamp.domain.playback.VoicePlayIntent
import app.naviamp.domain.playback.VoicePlayOptions
import app.naviamp.domain.playback.VoiceQueuePlacement
import app.naviamp.domain.playback.options
import app.naviamp.domain.playback.VoicePlayRequest
import app.naviamp.domain.playback.interpretVoicePlayRequest
import app.naviamp.domain.ArtistCredit
import app.naviamp.domain.playback.namedMediaArtistMatches
import app.naviamp.domain.playback.namedMediaKey
import app.naviamp.domain.playback.namedMediaMatch
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.MediaSearchResults
import app.naviamp.ui.NaviampAlbumDetailActionRequest
import app.naviamp.ui.NaviampAlbumDetailCommand
import app.naviamp.ui.NaviampArtistAlbumCommand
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import kotlin.random.Random

enum class NaviampNamedMediaStatus {
    /** The requested media is playing here, or the selected remote device accepted it. */
    Started,
    /** Nothing was named and the current queue resumed. */
    Resumed,
    /** The requested media was added to the queue, after the current song or at the end. */
    Queued,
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
    NaviampNamedMediaStatus.Queued,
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
enum class NaviampNamedMediaStart { Started, Queued, Failed, RemoteUnavailable, Superseded }

fun interface NaviampNamedMediaPlayback {
    /**
     * Starts [selection] as [options] say. Core has already decided which options apply: a radio or
     * station always starts now, and music is only queued when there is a queue to add it to. A start
     * that suspends before changing the queue, such as radio looking up its seed, checks
     * [stillWanted] first: false means a newer request or a source change took over.
     */
    suspend fun play(
        selection: NaviampNamedMediaSelection,
        options: VoicePlayOptions,
        stillWanted: () -> Boolean,
    ): NaviampNamedMediaStart
}

/**
 * An item an assistant confirmed and sends back: the [id] Core gave it and the [title] it was shown
 * under, when the assistant kept one.
 */
data class NaviampVoiceItemReference(val id: String, val title: String? = null)

/** Something a voice request found, as an assistant can show it before anything plays. */
data class NaviampVoiceItem(
    /** Names the item to [NaviampCoreNamedMediaController.playResolved] for a short while. */
    val id: String,
    val kind: NamedMediaKind,
    val title: String,
    val artist: String? = null,
)

/** What a request names, found without playing it, for an assistant's confirm-and-choose step. */
sealed interface NaviampVoiceResolution {
    /** Nothing was named ("play"): the request resumes what was playing. */
    data object Unnamed : NaviampVoiceResolution
    data class Found(val item: NaviampVoiceItem) : NaviampVoiceResolution
    /** Several equally good matches: the assistant asks which one. */
    data class Choices(val items: List<NaviampVoiceItem>) : NaviampVoiceResolution
    data class Failed(val status: NaviampNamedMediaStatus) : NaviampVoiceResolution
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
    /** Resumes or starts the current queue, shuffled when asked; false when there is nothing to continue. */
    private val resume: (shuffle: Boolean) -> Boolean = { false },
    /** Shows a failure in the shared UI; hosts additionally report it through their native channel. */
    private val publishFailure: (NaviampVoiceFailure) -> Unit = {},
    /**
     * Changes whenever any playback selection starts. A selection made by hand while a voice request
     * was still searching overtakes that request, so it must not replace what the listener chose.
     */
    private val selectionGeneration: () -> Long = { 0L },
    /** Whether a queue is loaded that "play next" and "add to the queue" can extend. */
    private val hasQueue: () -> Boolean = { false },
) {
    constructor(
        currentProvider: () -> MediaProvider?,
        isCurrent: (MediaProvider) -> Boolean,
        playback: NaviampNamedMediaPlayback,
    ) : this(awaitProvider = { currentProvider() }, isCurrent = isCurrent, playback = playback)

    private var latestRequest = 0L
    private var nextItemId = 0L
    // Assistants keep confirmed items and can replay them after a relaunch, when the count restarts:
    // a per-launch prefix keeps a new item from answering to an old one's id.
    private val itemIdLaunch = Random.nextLong().toULong().toString(36)
    /** What recent resolve steps found, so an assistant's play step does not search again. */
    private val resolvedItems = LinkedHashMap<String, Pair<MediaProvider, Pick>>()

    suspend fun play(request: VoicePlayRequest): NaviampNamedMediaResult {
        val options = request.options()
        return when (val intent = interpretVoicePlayRequest(request)) {
            VoicePlayIntent.Resume -> {
                val serial = ++latestRequest
                // A launch request must continue the restored session, not the empty one before it.
                awaitProvider()
                if (serial != latestRequest) NaviampNamedMediaResult(NaviampNamedMediaStatus.Superseded, NamedMediaKind.Any, "")
                else resumed(serial, options.shuffle)
            }
            VoicePlayIntent.Unrecognized -> {
                latestRequest++
                reported(NaviampNamedMediaResult(NaviampNamedMediaStatus.NoMatch, request.structuredKind ?: NamedMediaKind.Any, ""))
            }
            VoicePlayIntent.NotMusic -> {
                latestRequest++
                reported(NaviampNamedMediaResult(NaviampNamedMediaStatus.NotMusic, NamedMediaKind.Any, request.query.trim()))
            }
            is VoicePlayIntent.Named -> play(intent.attempts, intent.resumeIfMissing, options) { request.options(it) }
        }
    }

    suspend fun play(request: NamedMediaRequest): NaviampNamedMediaResult = play(listOf(request))

    /**
     * Finds what [request] names without playing it, for an assistant that confirms or offers a
     * choice first. A failure is shown in the app as [play] shows it, since the assistant will not
     * ask Naviamp to play a request it has already refused.
     */
    suspend fun resolve(request: VoicePlayRequest, confirmed: NaviampVoiceItemReference? = null): NaviampVoiceResolution {
        // The listener already chose one of the items offered, or the assistant replays one it kept.
        confirmed?.let(::remembered)?.let { (id, pick) -> return NaviampVoiceResolution.Found(pick.voiceItem(id)) }
        fun failed(status: NaviampNamedMediaStatus): NaviampVoiceResolution {
            status.voiceFailure()?.let(publishFailure)
            return NaviampVoiceResolution.Failed(status)
        }
        val intent = interpretVoicePlayRequest(request)
        val attempts = when (intent) {
            VoicePlayIntent.Resume -> return NaviampVoiceResolution.Unnamed
            VoicePlayIntent.Unrecognized -> return failed(NaviampNamedMediaStatus.NoMatch)
            VoicePlayIntent.NotMusic -> return failed(NaviampNamedMediaStatus.NotMusic)
            is VoicePlayIntent.Named -> intent.attempts
        }
        val provider = awaitProvider() ?: return failed(NaviampNamedMediaStatus.NoSource)
        val found = try {
            find(Catalog(provider), attempts)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return failed(NaviampNamedMediaStatus.CatalogUnavailable)
        }
        val resolution = found?.second ?: return if (intent.resumeIfMissing) NaviampVoiceResolution.Unnamed
        else failed(NaviampNamedMediaStatus.NoMatch)
        resolution.pick?.let { return NaviampVoiceResolution.Found(remember(provider, it)) }
        if (resolution.choices.isNotEmpty()) {
            return NaviampVoiceResolution.Choices(resolution.choices.take(ChoiceLimit).map { remember(provider, it) })
        }
        return failed(resolution.status)
    }

    /**
     * Plays what an assistant confirmed earlier with [resolve]. An unknown, expired or renamed
     * [confirmed] item, or one found in a source since replaced, plays [request] as said, so the
     * listener is never left with nothing.
     */
    suspend fun play(request: VoicePlayRequest, confirmed: NaviampVoiceItemReference?): NaviampNamedMediaResult =
        confirmed?.let { playResolved(it, request) } ?: play(request)

    /**
     * Plays an item a recent [resolve] returned for [request], with the options [request] gives for
     * that item, as when [play] finds it. Null when the item is not remembered under that title.
     */
    suspend fun playResolved(item: NaviampVoiceItemReference, request: VoicePlayRequest): NaviampNamedMediaResult? {
        val pick = remembered(item)?.second ?: return null
        return playResolved(item, request.options(NamedMediaRequest(pick.kind, pick.title)))
    }

    /**
     * Plays an item a recent [resolve] returned, as [options] say. Null when [item] is not one this
     * controller still remembers under that title, or was found in a source that is no longer the
     * current one; the caller then plays the request itself.
     */
    suspend fun playResolved(item: NaviampVoiceItemReference, options: VoicePlayOptions = VoicePlayOptions()): NaviampNamedMediaResult? {
        val (provider, pick) = remembered(item)?.let { (id, _) -> resolvedItems.getValue(id) } ?: return null
        val serial = ++latestRequest
        fun result(status: NaviampNamedMediaStatus) = NaviampNamedMediaResult(status, pick.kind, pick.title)
        awaitProvider() ?: return reported(result(NaviampNamedMediaStatus.NoSource), serial)
        // Found in a source since replaced: the request is searched again in the new one.
        if (!isCurrent(provider)) return null
        return start(serial, provider, selectionGeneration(), Catalog(provider), pick, options, ::result)
    }

    private fun remember(provider: MediaProvider, pick: Pick): NaviampVoiceItem {
        val id = "$ResolvedItemPrefix$itemIdLaunch-${++nextItemId}"
        resolvedItems[id] = provider to pick
        while (resolvedItems.size > ResolvedItemLimit) resolvedItems.remove(resolvedItems.keys.first())
        return pick.voiceItem(id)
    }

    /** A remembered item, only while it still carries the title it was offered under. */
    private fun remembered(item: NaviampVoiceItemReference): Pair<String, Pick>? {
        val pick = resolvedItems[item.id]?.second ?: return null
        if (item.title != null && !item.title.equals(pick.title, ignoreCase = true)) return null
        return item.id to pick
    }

    private fun Pick.voiceItem(id: String) = NaviampVoiceItem(id, kind, title, artistName)

    private fun resumed(serial: Long, shuffle: Boolean = false): NaviampNamedMediaResult {
        val status = if (resume(shuffle)) NaviampNamedMediaStatus.Resumed else NaviampNamedMediaStatus.NoMatch
        return reported(NaviampNamedMediaResult(status, NamedMediaKind.Any, ""), serial)
    }

    /** The first attempt that names something: a match, a choice, or a reason it cannot play. */
    private suspend fun find(catalog: Catalog, attempts: List<NamedMediaRequest>): Pair<NamedMediaRequest, Resolution>? {
        for (attempt in attempts) {
            val resolution = resolve(catalog, attempt)
            if (resolution.status != NaviampNamedMediaStatus.NoMatch) return attempt to resolution
        }
        return null
    }

    private suspend fun play(
        attempts: List<NamedMediaRequest>,
        resumeIfMissing: Boolean = false,
        options: VoicePlayOptions = VoicePlayOptions(),
        optionsFor: (NamedMediaRequest) -> VoicePlayOptions = { options },
    ): NaviampNamedMediaResult {
        val serial = ++latestRequest
        val primary = attempts.first()
        fun result(status: NaviampNamedMediaStatus, request: NamedMediaRequest = primary) =
            NaviampNamedMediaResult(status, request.kind, request.name)
        val provider = awaitProvider() ?: return reported(result(NaviampNamedMediaStatus.NoSource), serial)
        // Read after the wait: the restored session is a selection too, and it is not the listener's.
        val generation = selectionGeneration()
        val catalog = Catalog(provider)
        val found = try {
            find(catalog, attempts)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return reported(result(NaviampNamedMediaStatus.CatalogUnavailable), serial)
        }
        val (request, resolution) = found ?: return when {
            serial != latestRequest -> result(NaviampNamedMediaStatus.Superseded)
            resumeIfMissing -> resumed(serial, options.shuffle)
            else -> reported(result(NaviampNamedMediaStatus.NoMatch), serial)
        }
        val pick = resolution.pick ?: return reported(result(resolution.status, request), serial)
        return start(serial, provider, generation, catalog, pick, optionsFor(request)) { result(it, request) }
    }

    /** Loads what [pick] plays and starts it, unless a newer request or selection took over meanwhile. */
    private suspend fun start(
        serial: Long,
        provider: MediaProvider,
        generation: Long,
        catalog: Catalog,
        pick: Pick,
        options: VoicePlayOptions,
        result: (NaviampNamedMediaStatus) -> NaviampNamedMediaResult,
    ): NaviampNamedMediaResult {
        fun stillWanted() = serial == latestRequest && isCurrent(provider) && selectionGeneration() == generation
        val selection = try {
            catalog.selection(pick)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return reported(result(NaviampNamedMediaStatus.CatalogUnavailable), serial)
        }
        // A request that lost its place while the catalog answered must not replace the queue, nor
        // what the listener picked by hand in the meantime.
        if (serial != latestRequest || selectionGeneration() != generation) {
            return result(NaviampNamedMediaStatus.Superseded)
        }
        if (!isCurrent(provider)) return reported(result(NaviampNamedMediaStatus.SourceChanged), serial)
        if (selection.tracks()?.isEmpty() == true) return reported(result(NaviampNamedMediaStatus.Empty), serial)
        val start = try {
            // Transactions consult this after slow lookups and before starting their own selection.
            playback.play(selection, options.applicableTo(selection), ::stillWanted)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            NaviampNamedMediaStart.Failed
        }
        return reported(
            result(
                when (start) {
                    NaviampNamedMediaStart.Started -> NaviampNamedMediaStatus.Started
                    NaviampNamedMediaStart.Queued -> NaviampNamedMediaStatus.Queued
                    NaviampNamedMediaStart.Failed -> NaviampNamedMediaStatus.Failed
                    NaviampNamedMediaStart.RemoteUnavailable -> NaviampNamedMediaStatus.RemoteUnavailable
                    NaviampNamedMediaStart.Superseded -> NaviampNamedMediaStatus.Superseded
                },
            ),
            serial,
        )
    }

    /**
     * The options that make sense for [selection]. Radio and stations are endless streams that
     * cannot wait in a queue, so they start now; with nothing loaded, "next" simply plays now. Only
     * a list of songs can be shuffled.
     */
    private fun VoicePlayOptions.applicableTo(selection: NaviampNamedMediaSelection): VoicePlayOptions {
        val songs = selection.tracks() != null || selection is NaviampNamedMediaSelection.SingleTrack
        return VoicePlayOptions(
            shuffle = shuffle && selection.tracks() != null,
            placement = if (songs && hasQueue()) placement else VoiceQueuePlacement.Now,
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
            NamedMediaKind.ArtistRadio ->
                catalog.artist(request).select(allowed = provider.capabilities.supportsArtistRadio, pick = { Pick.ArtistRadio(it) })
            NamedMediaKind.Artist -> catalog.artist(request).select(pick = { Pick.ArtistCatalog(it) })
            NamedMediaKind.Album -> catalog.album(request).select(pick = { Pick.AlbumCatalog(it) })
            NamedMediaKind.Track -> catalog.track(request).select(pick = { Pick.SingleTrack(it) })
            NamedMediaKind.Playlist -> catalog.playlist(request, lenient = false).select(pick = { Pick.PlaylistCatalog(it) })
            NamedMediaKind.Station -> catalog.station(request, lenient = false).select(pick = { Pick.Station(it) })
            NamedMediaKind.Genre -> catalog.genre(request, lenient = false).select(pick = { Pick.GenreRadio(it) })
            NamedMediaKind.Any -> resolveUnqualified(catalog, request)
        }
    }

    private suspend fun resolveUnqualified(catalog: Catalog, request: NamedMediaRequest): Resolution {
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
        return match.select { Pick.of(kind, it) }
    }

    private class Resolution(
        val status: NaviampNamedMediaStatus,
        val pick: Pick? = null,
        /** The equally good matches of an ambiguous request. */
        val choices: List<Pick> = emptyList(),
    ) {
        constructor(pick: Pick) : this(NaviampNamedMediaStatus.Started, pick)
    }

    /** [allowed] false: the item exists but this source cannot play it in the way asked. */
    private inline fun <T> NamedMediaMatch<out T>.select(allowed: Boolean = true, pick: (T) -> Pick): Resolution = when (status) {
        NamedMediaMatchStatus.Missing -> Resolution(NaviampNamedMediaStatus.NoMatch)
        NamedMediaMatchStatus.Ambiguous ->
            Resolution(NaviampNamedMediaStatus.Ambiguous, choices = if (allowed) candidates.map(pick) else emptyList())
        NamedMediaMatchStatus.Matched -> item?.let { found ->
            if (allowed) Resolution(pick(found)) else Resolution(NaviampNamedMediaStatus.Unsupported)
        } ?: Resolution(NaviampNamedMediaStatus.NoMatch)
    }

    /** What a request found, before the songs it plays are loaded. */
    private sealed class Pick(val kind: NamedMediaKind, val title: String, val artistName: String? = null) {
        class ArtistRadio(val value: Artist) : Pick(NamedMediaKind.ArtistRadio, value.name)
        class ArtistCatalog(val value: Artist) : Pick(NamedMediaKind.Artist, value.name)
        class AlbumCatalog(val value: Album) : Pick(NamedMediaKind.Album, value.title, value.artistName)
        class SingleTrack(val value: Track) : Pick(NamedMediaKind.Track, value.title, value.artistName)
        class PlaylistCatalog(val value: Playlist) : Pick(NamedMediaKind.Playlist, value.name)
        class Station(val value: InternetRadioStation) : Pick(NamedMediaKind.Station, value.name)
        class GenreRadio(val value: Genre) : Pick(NamedMediaKind.Genre, value.name)

        companion object {
            fun of(kind: NamedMediaKind, item: Any?): Pick = when (kind) {
                NamedMediaKind.Artist -> ArtistCatalog(item as Artist)
                NamedMediaKind.Album -> AlbumCatalog(item as Album)
                NamedMediaKind.Track -> SingleTrack(item as Track)
                NamedMediaKind.Playlist -> PlaylistCatalog(item as Playlist)
                NamedMediaKind.Station -> Station(item as InternetRadioStation)
                else -> GenreRadio(item as Genre)
            }
        }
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

        /** What [pick] plays, with the songs of a collection loaded. */
        suspend fun selection(pick: Pick): NaviampNamedMediaSelection = when (pick) {
            is Pick.ArtistRadio -> NaviampNamedMediaSelection.ArtistRadio(pick.value)
            is Pick.ArtistCatalog -> artistCatalog(pick.value)
            is Pick.AlbumCatalog -> NaviampNamedMediaSelection.AlbumCatalog(pick.value, provider.album(pick.value.id).tracks)
            is Pick.SingleTrack -> NaviampNamedMediaSelection.SingleTrack(pick.value)
            is Pick.PlaylistCatalog ->
                NaviampNamedMediaSelection.PlaylistCatalog(pick.value, provider.playlistTracks(pick.value.id))
            is Pick.Station -> NaviampNamedMediaSelection.Station(pick.value)
            is Pick.GenreRadio -> NaviampNamedMediaSelection.GenreRadio(pick.value)
        }

        /**
         * The artist's normal Play: every album in the provider's order. An artist credited only on
         * other releases, such as a compilation, has no album of their own and plays the songs they
         * appear on instead, as their page lists them.
         */
        suspend fun artistCatalog(artist: Artist): NaviampNamedMediaSelection.ArtistCatalog {
            val primary = provider.artist(artist.id).albums.flatMap { provider.album(it.id).tracks }
            val tracks = primary.ifEmpty {
                provider.artistDiscography(artist.id).reconciledAppearances().appearanceTracks
            }
            return NaviampNamedMediaSelection.ArtistCatalog(artist, tracks)
        }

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
        /** At most this many matches are offered when a request is ambiguous. */
        private const val ChoiceLimit = 6
        /** Resolved items stay playable for the last few resolve steps only. */
        private const val ResolvedItemLimit = 32
        private const val ResolvedItemPrefix = "naviamp-voice:"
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
 * The in-app playback command that names the same media as [this] selection, played as [options]
 * say. It exists to route a voice request to the selected remote playback destination exactly as a
 * tap would; a remote target resolves the media from its type and provider ID. Genre radio has no
 * remote form and, like its in-app action, is always built on this device. A remote device offers
 * "play next" only for a single song, so a whole collection asked for next joins the end of its queue,
 * in its own order: a remote queue add takes no shuffle.
 */
internal fun NaviampNamedMediaSelection.destinationCommand(
    options: VoicePlayOptions = VoicePlayOptions(),
): NaviampCoreCommand? {
    val queued = options.placement != VoiceQueuePlacement.Now
    return when (this) {
        is NaviampNamedMediaSelection.ArtistRadio -> NaviampCoreCommand.Media.ItemAction(
            NaviampMediaItemActionRequest(
                SharedMediaItemUi(artist.id.value, artist.name, ""),
                NaviampMediaItemCommand.Artist(NaviampArtistMediaCommand.StartRadio),
            ),
        )
        is NaviampNamedMediaSelection.ArtistCatalog -> NaviampCoreCommand.Detail.Artist(
            NaviampArtistDetailActionRequest(
                SharedMediaItemUi(artist.id.value, artist.name, ""),
                if (queued) NaviampArtistDetailCommand.AddToQueue
                else NaviampArtistDetailCommand.PlayCatalog(albums = emptyList(), shuffle = options.shuffle),
            ),
        )
        is NaviampNamedMediaSelection.AlbumCatalog -> when {
            queued -> NaviampCoreCommand.Media.ItemAction(
                NaviampMediaItemActionRequest(
                    SharedMediaItemUi(album.id.value, album.title, album.artistName),
                    NaviampMediaItemCommand.Album(NaviampArtistAlbumCommand.AddToQueue),
                ),
            )
            options.shuffle -> NaviampCoreCommand.Detail.Album(
                NaviampAlbumDetailActionRequest(
                    SharedMediaItemUi(album.id.value, album.title, album.artistName),
                    NaviampAlbumDetailCommand.Play(shuffle = true),
                ),
            )
            else -> NaviampCoreCommand.Media.ItemAction(
                NaviampMediaItemActionRequest(
                    SharedMediaItemUi(album.id.value, album.title, album.artistName),
                    NaviampMediaItemCommand.PlayAlbum,
                ),
            )
        }
        is NaviampNamedMediaSelection.PlaylistCatalog -> NaviampCoreCommand.Media.ItemAction(
            NaviampMediaItemActionRequest(
                SharedMediaItemUi(playlist.id, playlist.name, ""),
                NaviampMediaItemCommand.Playlist(
                    NaviampPlaylistMediaCommand.Detail(
                        if (queued) NaviampPlaylistDetailCommand.AddToQueue
                        else NaviampPlaylistDetailCommand.Play(shuffle = options.shuffle),
                    ),
                ),
            ),
        )
        is NaviampNamedMediaSelection.SingleTrack -> NaviampCoreCommand.Media.TrackAction(
            SharedTrackRowActionRequest(
                SharedTrackRowUi(track.id.value, track.title, track.artistName),
                when (options.placement) {
                    VoiceQueuePlacement.Now -> SharedTrackRowAction.Select
                    VoiceQueuePlacement.Next -> SharedTrackRowAction.PlayNextTrack
                    VoiceQueuePlacement.Later -> SharedTrackRowAction.AddToQueue
                },
            ),
        )
        is NaviampNamedMediaSelection.Station -> NaviampCoreCommand.Home.SelectInternetRadio(
            SharedMediaItemUi(station.id, station.name, ""),
        )
        is NaviampNamedMediaSelection.GenreRadio -> null
    }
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
 * Turns shuffle on for music a resume asked for, once it can be shuffled. A recent item started from
 * an empty player may load after the call that started it returns, and shuffle set before then would
 * be lost; music that does not load within [NamedMediaStartTimeoutMillis] is left as it is.
 */
internal fun CoroutineScope.shuffleOnceLoaded(changes: Flow<*>, canShuffle: () -> Boolean, shuffleOn: () -> Unit) {
    if (canShuffle()) {
        shuffleOn()
        return
    }
    launch {
        withTimeoutOrNull(NamedMediaStartTimeoutMillis) { changes.first { canShuffle() } } ?: return@launch
        shuffleOn()
    }
}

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
