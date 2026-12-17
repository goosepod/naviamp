package app.naviamp.domain.playback

/** What a listener can name. [Any] is an unqualified "play X" that Core resolves across every kind. */
enum class NamedMediaKind { Any, Track, Artist, ArtistRadio, Album, Playlist, Station, Genre }

data class NamedMediaRequest(
    val kind: NamedMediaKind,
    val name: String,
    val spokenQuery: String = name,
    /** Narrows a track or album to one artist, as in "X by Y". */
    val artist: String? = null,
    /** Accepts only a whole-name match; used for interpretations that are guesses. */
    val exactOnly: Boolean = false,
)

/** Search hints a native assistant may attach to the spoken text, already translated by the host. */
data class NamedMediaHints(
    val focus: NamedMediaKind? = null,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val playlist: String? = null,
    val genre: String? = null,
)

/**
 * One hands-free request as a host received it. [structuredKind] is set only when the native entry
 * point itself fixes the media kind; [query] then holds the name alone.
 */
data class VoicePlayRequest(
    val query: String,
    val hints: NamedMediaHints = NamedMediaHints(),
    val structuredKind: NamedMediaKind? = null,
    /**
     * The host's assistant named a kind Naviamp does not play, such as a podcast or audiobook. Such
     * a request is unsupported rather than guessed, so a podcast named "Home" never plays the album.
     */
    val unsupportedKind: Boolean = false,
)

sealed interface VoicePlayIntent {
    /** Nothing was named: continue what was playing. */
    data object Resume : VoicePlayIntent

    /** A structured request arrived without the name it requires. */
    data object Unrecognized : VoicePlayIntent

    /** The assistant asked for a kind of media Naviamp does not play. */
    data object Unsupported : VoicePlayIntent

    /** Interpretations in the order Core tries them; the first that finds something is played. */
    data class Named(val attempts: List<NamedMediaRequest>) : VoicePlayIntent {
        init { require(attempts.isNotEmpty()) }
        val primary: NamedMediaRequest get() = attempts.first()
    }
}

/**
 * Interprets a voice request. Spoken media-type words take precedence over the assistant's hint,
 * and the hint over an unqualified search.
 *
 * - "X radio" is generated artist radio for X, then genre radio for X, then a saved station named
 *   "X radio" or "X", and finally anything named "X radio".
 * - "station X", "X station" and "X radio station" are saved internet-radio stations.
 * - "artist X", "album X", "playlist X", "song X", "track X" and "genre X" fix the kind; "X album"
 *   and "X playlist" do too. Because such a word can belong to a name ("The Album Leaf"), the order
 *   is: the typed name exactly, the whole phrase as an exact unqualified name, then the typed name
 *   partially.
 * - "play", "play music" and an empty query resume; a structured request without a name is
 *   unrecognized; a song or album with only an artist plays that artist; a kind Naviamp does not
 *   play is unsupported.
 * - A track, album or unqualified name containing " by " is tried whole first, then as
 *   title and artist.
 */
fun interpretVoicePlayRequest(request: VoicePlayRequest): VoicePlayIntent {
    if (request.unsupportedKind) return VoicePlayIntent.Unsupported
    val spoken = request.query.trim()
    val hints = request.hints
    request.structuredKind?.let { kind ->
        val name = spoken.ifBlank { hints.nameFor(kind).orEmpty() }
        if (name.isBlank()) return VoicePlayIntent.Unrecognized
        return VoicePlayIntent.Named(withArtistSplit(NamedMediaRequest(kind, name, spoken, hints.artistFor(kind))))
    }
    // An assistant that sent only structured fields, with no kind and no spoken text, still named something.
    val hintedKind = hints.focus?.takeUnless { it == NamedMediaKind.Any } ?: hints.impliedKind().takeIf { spoken.isBlank() }
    val hintedName = hintedKind?.let(hints::nameFor)?.trim()?.takeIf(String::isNotEmpty)
    // The assistant already separated the name: trust it over type words inside the name itself.
    if (hintedKind != null && hintedName != null && spoken.equals(hintedName, ignoreCase = true)) {
        val hinted = NamedMediaRequest(hintedKind, hintedName, spoken, hints.artistFor(hintedKind))
        return VoicePlayIntent.Named(withArtistSplit(hinted))
    }
    val words = spoken.spokenMediaWords()
    // "Play songs by Justice": a song or album kind with no title but an artist names that artist,
    // and must never fall through to resuming unrelated music.
    val artistOnly = hints.artist?.trim()?.takeIf(String::isNotEmpty)
    if (words.isBlank() && hintedName == null && artistOnly != null &&
        (hintedKind == NamedMediaKind.Track || hintedKind == NamedMediaKind.Album)) {
        return VoicePlayIntent.Named(listOf(NamedMediaRequest(NamedMediaKind.Artist, artistOnly, spoken, exactOnly = true)))
    }
    // "Play", "play music" and an empty search all ask for music without naming any.
    if (hintedName == null && (words.isBlank() || words.lowercase() in UnnamedMusic)) return VoicePlayIntent.Resume
    fun anyOf(name: String, exactOnly: Boolean, artist: String? = null) =
        NamedMediaRequest(NamedMediaKind.Any, name, spoken, artist, exactOnly = exactOnly)

    val station = StationPrefix.matchEntire(words)?.groupValues?.get(2)
        ?: StationSuffix.matchEntire(words)?.groupValues?.get(1)
    if (station != null) {
        return VoicePlayIntent.Named(listOf(NamedMediaRequest(NamedMediaKind.Station, station.trim(), spoken)))
    }
    RadioSuffix.matchEntire(words)?.let { match ->
        val seed = match.groupValues[1].replace(ArtistPrefix, "").trim()
        if (seed.isNotEmpty()) {
            return VoicePlayIntent.Named(
                listOf(
                    NamedMediaRequest(NamedMediaKind.ArtistRadio, seed, spoken, exactOnly = true),
                    NamedMediaRequest(NamedMediaKind.Genre, seed, spoken, exactOnly = true),
                    NamedMediaRequest(NamedMediaKind.Station, words, spoken),
                    NamedMediaRequest(NamedMediaKind.Station, seed, spoken, exactOnly = true),
                    NamedMediaRequest(NamedMediaKind.ArtistRadio, seed, spoken),
                    anyOf(words, exactOnly = true),
                ),
            )
        }
    }
    val typed = TypedPrefix.matchEntire(words)?.let { it.groupValues[1] to it.groupValues[2] }
        ?: TypedSuffix.matchEntire(words)?.let { it.groupValues[2] to it.groupValues[1] }
    if (typed != null) {
        val kind = when (typed.first.lowercase()) {
            "artist" -> NamedMediaKind.Artist
            "album" -> NamedMediaKind.Album
            "playlist" -> NamedMediaKind.Playlist
            "genre" -> NamedMediaKind.Genre
            else -> NamedMediaKind.Track
        }
        val name = typed.second.trim()
        if (name.isNotEmpty()) {
            // An artist the assistant heard ("song Home" by Justice) limits every attempt that can match a song.
            val artist = hints.artistFor(kind)
            val typedRequest = NamedMediaRequest(kind, name, spoken, artist)
            // An exact typed name, then the whole phrase as a name, and only then a partial typed name,
            // so "play The Album Leaf" finds the artist before any album that merely contains "Leaf".
            return VoicePlayIntent.Named(
                withArtistSplit(typedRequest.copy(exactOnly = true)) +
                    anyOf(words, exactOnly = true, artist = artist) +
                    withArtistSplit(typedRequest),
            )
        }
    }
    if (hintedKind != null) {
        val name = hintedName ?: words
        val hinted = NamedMediaRequest(hintedKind, name, spoken, hints.artistFor(hintedKind))
        // Assistants mislabel requests often enough that the spoken words stay available.
        val fallback = words.takeIf(String::isNotBlank)?.let { withArtistSplit(anyOf(it, exactOnly = false)) }.orEmpty()
        return VoicePlayIntent.Named(withArtistSplit(hinted) + fallback)
    }
    // An artist the assistant supplied beside an unqualified name is a qualifier, as in "X by Y".
    val artist = hints.artist?.trim()?.takeIf { it.isNotEmpty() && !it.equals(words, ignoreCase = true) }
    if (artist != null) return VoicePlayIntent.Named(listOf(anyOf(words, exactOnly = false).copy(artist = artist)))
    return VoicePlayIntent.Named(withArtistSplit(anyOf(words, exactOnly = false)))
}

/** The first interpretation of [query], or null when nothing was named. */
fun namedMediaRequest(query: String, hintedKind: NamedMediaKind? = null, hintedName: String? = null): NamedMediaRequest? {
    val hints = when (hintedKind) {
        null -> NamedMediaHints()
        NamedMediaKind.Track -> NamedMediaHints(hintedKind, title = hintedName)
        NamedMediaKind.Album -> NamedMediaHints(hintedKind, album = hintedName)
        NamedMediaKind.Playlist -> NamedMediaHints(hintedKind, playlist = hintedName)
        NamedMediaKind.Genre -> NamedMediaHints(hintedKind, genre = hintedName)
        else -> NamedMediaHints(hintedKind, artist = hintedName)
    }
    return (interpretVoicePlayRequest(VoicePlayRequest(query, hints)) as? VoicePlayIntent.Named)?.attempts?.firstOrNull()
}

private fun NamedMediaHints.nameFor(kind: NamedMediaKind): String? = when (kind) {
    NamedMediaKind.Track -> title
    NamedMediaKind.Artist, NamedMediaKind.ArtistRadio -> artist
    NamedMediaKind.Album -> album
    NamedMediaKind.Playlist -> playlist
    NamedMediaKind.Genre -> genre
    NamedMediaKind.Station, NamedMediaKind.Any -> title
}

private fun NamedMediaHints.impliedKind(): NamedMediaKind? = when {
    !album.isNullOrBlank() -> NamedMediaKind.Album
    !playlist.isNullOrBlank() -> NamedMediaKind.Playlist
    !artist.isNullOrBlank() -> NamedMediaKind.Artist
    !genre.isNullOrBlank() -> NamedMediaKind.Genre
    else -> null
}

private fun NamedMediaHints.artistFor(kind: NamedMediaKind): String? =
    artist?.trim()?.takeIf { it.isNotEmpty() && (kind == NamedMediaKind.Track || kind == NamedMediaKind.Album) }

/** "Stand by Me" is a title; "Discovery by Daft Punk" is a title and an artist. Try both, whole first. */
private fun withArtistSplit(request: NamedMediaRequest): List<NamedMediaRequest> {
    val splittable = request.kind == NamedMediaKind.Track || request.kind == NamedMediaKind.Album ||
        request.kind == NamedMediaKind.Any
    val split = if (splittable && request.artist == null) BySplit.matchEntire(request.name) else null
    val title = split?.groupValues?.get(1)?.trim().orEmpty()
    val artist = split?.groupValues?.get(2)?.trim().orEmpty()
    return if (title.isEmpty() || artist.isEmpty()) listOf(request)
    else listOf(request, request.copy(name = title, artist = artist))
}

private fun String.spokenMediaWords(): String = this
    .replace(WakeWords, "")
    .replace(AppSuffix, "")
    .replace(PlayVerb, "")
    .replace(Determiner, "")
    .trim()

private val WakeWords = Regex("(?i)^\\s*(hey google|ok google|okay google|hey siri)[, ]*")
private val AppSuffix = Regex("(?i)\\s+(on|in|from|using|with)\\s+naviamp\\s*$")
private val PlayVerb = Regex("(?i)^\\s*(play|start|listen to|put on)\\s+")
private val Determiner = Regex("(?i)^\\s*(my|the|some)\\s+")
private val ArtistPrefix = Regex("(?i)^artist\\s+")
private val StationPrefix = Regex("(?i)^(radio station|station)\\s+(.+)$")
private val StationSuffix = Regex("(?i)^(.+?)\\s+(radio station|station)$")
private val RadioSuffix = Regex("(?i)^(.+?)\\s+radio$")
private val TypedPrefix = Regex("(?i)^(artist|album|playlist|song|track|genre)\\s+(.+)$")
private val TypedSuffix = Regex("(?i)^(.+?)\\s+(album|playlist)$")
private val UnnamedMusic = setOf("play", "music", "something", "anything", "songs")
private val BySplit = Regex("(?i)^(.+)\\s+by\\s+(.+)$")

enum class NamedMediaMatchStatus { Matched, Missing, Ambiguous }

data class NamedMediaMatch<T>(
    val status: NamedMediaMatchStatus,
    val item: T? = null,
    /** 0 whole name, 1 name starts with the request, 2 name contains it; null when missing. */
    val quality: Int? = null,
)

/**
 * Picks the one candidate named by [query]. A whole-name match beats a prefix, which beats a
 * containing name. Several equally good candidates are ambiguous unless [sameItem] says they are the
 * same thing (an album's editions, or one song on several releases), in which case the provider's
 * first is used.
 */
fun <T> namedMediaMatch(
    query: String,
    candidates: List<T>,
    exactOnly: Boolean = false,
    sameItem: (T) -> String? = { null },
    name: (T) -> String,
): NamedMediaMatch<T> {
    val key = query.namedMediaKey()
    if (key.isBlank()) return NamedMediaMatch(NamedMediaMatchStatus.Missing)
    val scored = candidates.mapNotNull { item ->
        val candidate = name(item).namedMediaKey()
        val score = when {
            candidate == key -> 0
            exactOnly -> null
            candidate.startsWith(key) -> 1
            candidate.contains(key) -> 2
            else -> null
        }
        score?.let { item to it }
    }
    val bestScore = scored.minOfOrNull { it.second } ?: return NamedMediaMatch(NamedMediaMatchStatus.Missing)
    val best = scored.filter { it.second == bestScore }.map { it.first }
    val identities = best.map(sameItem)
    val single = best.size == 1 || (identities.none { it == null } && identities.distinct().size == 1)
    return if (single) NamedMediaMatch(NamedMediaMatchStatus.Matched, best.first(), bestScore)
    else NamedMediaMatch(NamedMediaMatchStatus.Ambiguous, quality = bestScore)
}

/**
 * Whether the requested [artist] is the whole [candidate] credit or one of the artists it names.
 * Names are compared whole, so "Queen" never matches "Queens of the Stone Age". [credits] are the
 * provider's structured credits when it has them; otherwise the display credit is split on the
 * usual joining words.
 */
fun namedMediaArtistMatches(artist: String, candidate: String, credits: List<String> = emptyList()): Boolean {
    val wanted = artist.namedMediaKey()
    if (wanted.isBlank()) return false
    val names = listOf(candidate) + credits + candidate.split(CreditSeparator)
    return names.any { it.namedMediaKey() == wanted }
}

private val CreditSeparator = Regex("(?i)\\s*(?:[,;/&]|\\b(?:feat|ft|featuring|with|and|vs|x)\\b\\.?)\\s*")

fun String.namedMediaKey(): String = lowercase()
    .replace("&", "and")
    .replace(Regex("^(the|a|an)\\s+"), "")
    .filter(Char::isLetterOrDigit)
