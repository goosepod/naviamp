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
) {
    companion object {
        /**
         * Hints from an assistant that puts the name it heard in one field whatever was asked for, as
         * Siri does: the name is also filed under the kind it reported ([focus]).
         */
        fun heardAs(focus: NamedMediaKind?, name: String?, artist: String?, album: String?, genre: String?) =
            NamedMediaHints(
                focus = focus,
                title = name,
                artist = artist ?: name.takeIf { focus == NamedMediaKind.Artist || focus == NamedMediaKind.ArtistRadio },
                album = album ?: name.takeIf { focus == NamedMediaKind.Album },
                playlist = name.takeIf { focus == NamedMediaKind.Playlist },
                genre = genre ?: name.takeIf { focus == NamedMediaKind.Genre },
            )
    }
}

/**
 * One hands-free request as a host received it. [structuredKind] is set only when the native entry
 * point itself fixes the media kind; [query] then holds the name alone.
 */
data class VoicePlayRequest(
    val query: String,
    val hints: NamedMediaHints = NamedMediaHints(),
    val structuredKind: NamedMediaKind? = null,
    /**
     * The assistant classified the request as something other than music, such as a podcast,
     * audiobook or video. Hosts report only that fact; Core decides what it means. Such a request is
     * not guessed at, so a podcast named "Home" never plays the album.
     */
    val notMusic: Boolean = false,
    /**
     * [query] is a name the assistant already took out of the sentence, not what the listener said, so
     * a title such as "Shuffle the Deck" is never read as the word "shuffle".
     */
    val nameOnly: Boolean = false,
    /** The assistant asked for the music shuffled, as Siri does for "shuffle X". */
    val shuffle: Boolean = false,
    /** Where the assistant asked the music to go; [VoiceQueuePlacement.Now] replaces the queue. */
    val placement: VoiceQueuePlacement = VoiceQueuePlacement.Now,
)

/** Where requested music goes: replacing the queue, straight after the current song, or at its end. */
enum class VoiceQueuePlacement { Now, Next, Later }

/** How a found item is played. Core applies it; hosts only report what the assistant asked. */
data class VoicePlayOptions(
    val shuffle: Boolean = false,
    val placement: VoiceQueuePlacement = VoiceQueuePlacement.Now,
)

/** The request's options, with a spoken "shuffle X" counted as shuffle on every platform. */
fun VoicePlayRequest.options(): VoicePlayOptions = VoicePlayOptions(
    shuffle = shuffle || (!nameOnly && structuredKind == null && !hints.names(query) &&
        ShuffleVerb.containsMatchIn(query.replace(WakeWords, ""))),
    placement = placement,
)

/**
 * The options for what [matched] found. A spoken "shuffle" that turned out to begin the title found
 * ("Shuffle the Deck") was the name, not a request to shuffle; the assistant's own flag still counts.
 */
fun VoicePlayRequest.options(matched: NamedMediaRequest): VoicePlayOptions = options().let { options ->
    if (!shuffle && options.shuffle && ShuffleVerb.containsMatchIn(matched.name)) options.copy(shuffle = false) else options
}

sealed interface VoicePlayIntent {
    /** Nothing was named: continue what was playing. */
    data object Resume : VoicePlayIntent

    /** A structured request arrived without the name it requires. */
    data object Unrecognized : VoicePlayIntent

    /** The assistant asked for something other than music, which Naviamp does not play. */
    data object NotMusic : VoicePlayIntent

    /**
     * Interpretations in the order Core tries them; the first that finds something is played. With
     * [resumeIfMissing] the words could equally be a title ("Something") or a request for any music,
     * so when no attempt finds anything the current queue resumes instead of reporting no match.
     */
    data class Named(
        val attempts: List<NamedMediaRequest>,
        val resumeIfMissing: Boolean = false,
    ) : VoicePlayIntent {
        init { require(attempts.isNotEmpty()) }
        val primary: NamedMediaRequest get() = attempts.first()
    }
}

/**
 * Interprets a voice request. Spoken media-type words take precedence over the assistant's hint,
 * and the hint over an unqualified search.
 *
 * - "album X", "playlist X", "song X", "track X", "X album" and "X playlist" fix the kind before any
 *   station or radio reading, so "the album Station to Station" and "the song Pirate Radio" are the
 *   album and the song. "artist X" and "genre X" fix the kind too, after the radio forms, so
 *   "artist X radio" stays artist radio. Because such a word can belong to a name ("The Album
 *   Leaf"), the order is: the typed name exactly, the whole phrase as an exact unqualified name,
 *   then the typed name partially.
 * - "X radio" is generated artist radio for X, then genre radio for X, then a saved station named
 *   "X radio" or "X", then anything named exactly "X radio", and only then artist radio for an
 *   artist whose name merely contains X.
 * - "station X", "X station" and "X radio station" are saved internet-radio stations, then anything
 *   named exactly that whole phrase ("Station to Station").
 * - A leading "play", "start", "listen to" or "put on", and then "my", "the" or "some", are request
 *   words, but a title can begin with them ("Start Me Up", "My Way"): an unqualified name is first
 *   tried exactly with them kept. "Play" and "the" are not kept: assistants say "play" for nearly
 *   every request, and a leading "the" is ignored when names are compared.
 * - "play", "play music", "play something" and an empty query resume. "Something" on its own, or a
 *   phrase that ends in such a word ("Listen to the Music"), may be a title: the whole phrase is
 *   searched exactly, and the queue resumes only when nothing has that name. A structured request
 *   without a name is unrecognized.
 * - A song or album request that names only an artist plays that artist; a kind of media Naviamp
 *   does not play is unsupported.
 * - A track, album or unqualified name containing " by " is tried whole first, then as
 *   title and artist.
 */
fun interpretVoicePlayRequest(request: VoicePlayRequest): VoicePlayIntent {
    if (request.notMusic) return VoicePlayIntent.NotMusic
    val spoken = request.query.trim()
    val hints = request.hints
    request.structuredKind?.let { kind ->
        val name = spoken.ifBlank { hints.nameFor(kind).orEmpty() }
        if (name.isBlank()) return VoicePlayIntent.Unrecognized
        return VoicePlayIntent.Named(withArtistSplit(NamedMediaRequest(kind, name, spoken, hints.artistFor(kind))))
    }
    // An assistant that sent only structured fields, with no kind and no spoken text, still named something.
    val focus = hints.focus?.takeUnless { it == NamedMediaKind.Any }
    // "Jazz songs" or "songs from Discovery": a kind with no name of its own is named by another field.
    // An artist alone is handled below, as that artist.
    val namedByAnother = hints.impliedKind()?.takeIf {
        focus != null && hints.nameFor(focus).isNullOrBlank() && spoken.isBlank() && it != NamedMediaKind.Artist
    }
    val hintedKind = namedByAnother ?: focus ?: hints.impliedKind().takeIf { spoken.isBlank() }
    val hintedName = hintedKind?.let(hints::nameFor)?.trim()?.takeIf(String::isNotEmpty)
    // The assistant already separated the name: trust it over type words inside the name itself.
    if (hintedKind != null && hintedName != null && spoken.equals(hintedName, ignoreCase = true)) {
        // Radio for X is tried as artist radio, genre radio and a saved station, as when it is spoken.
        if (hintedKind == NamedMediaKind.ArtistRadio) return VoicePlayIntent.Named(radioAttempts(hintedName, spoken))
        val hinted = NamedMediaRequest(hintedKind, hintedName, spoken, hints.artistFor(hintedKind))
        // "Songs" filed as a song may be a title, or a request for any music: only an exact title plays,
        // and otherwise what was playing resumes. With an artist, the usual search by that artist follows.
        if (hints.artistFor(hintedKind) == null && hintedName.lowercase() in GenericMusicWords) {
            return VoicePlayIntent.Named(
                listOf(hinted.copy(exactOnly = true), NamedMediaRequest(NamedMediaKind.Any, hintedName, spoken, exactOnly = true)),
                resumeIfMissing = true,
            )
        }
        // Assistants guess the kind from their own catalog, not this library: the name of any kind follows.
        return VoicePlayIntent.Named(
            withArtistSplit(hinted) + NamedMediaRequest(NamedMediaKind.Any, hintedName, spoken, hints.artistFor(hintedKind)),
        )
    }
    // Request words come off in layers; the layers kept may be part of a title. A name the assistant
    // already took out of the sentence has none: "Shuffle the Deck" from Siri is a title, whole.
    val bare = if (request.nameOnly) spoken else spoken.replace(WakeWords, "").replace(AppSuffix, "").trim()
    val afterVerb = if (request.nameOnly) bare else bare.replace(PlayVerb, "").trim()
    val words = if (request.nameOnly) bare else afterVerb.replace(Determiner, "").trim()
    // "Play songs by Justice": a song or album kind with no title but an artist names that artist,
    // and must never fall through to resuming unrelated music.
    val artistOnly = hints.artist?.trim()?.takeIf(String::isNotEmpty)
    if (words.isBlank() && hintedName == null && artistOnly != null &&
        (hintedKind == NamedMediaKind.Track || hintedKind == NamedMediaKind.Album)) {
        return VoicePlayIntent.Named(listOf(NamedMediaRequest(NamedMediaKind.Artist, artistOnly, spoken, exactOnly = true)))
    }
    fun anyOf(name: String, exactOnly: Boolean, artist: String? = null) =
        NamedMediaRequest(NamedMediaKind.Any, name, spoken, artist, exactOnly = exactOnly)
    if (hintedName == null) {
        // "Play", "play music", "play something" and an empty search ask for music without naming any.
        val spokenVerb = afterVerb.length != bare.length
        val afterVerbKey = afterVerb.lowercase()
        // A name the assistant took out of the sentence, such as Siri's "Music", may be a title: it is
        // searched exactly below before anything resumes.
        val extractedTitle = request.nameOnly && artistOnly == null && words.lowercase() in GenericMusicWords
        if (words.isBlank() || (bare.lowercase() in UnnamedMusic && !extractedTitle) ||
            (spokenVerb && (afterVerbKey in UnnamedMusic || afterVerbKey in UnnamedAfterVerb))
        ) {
            // "Music" by Madonna names the artist, even though the words alone ask for any music. A name
            // the assistant extracted may also be her song "Music", which is tried first.
            artistOnly?.let { artist ->
                val song = NamedMediaRequest(NamedMediaKind.Track, words, spoken, artist, exactOnly = true)
                    .takeIf { request.nameOnly && words.isNotBlank() }
                return VoicePlayIntent.Named(listOfNotNull(song, NamedMediaRequest(NamedMediaKind.Artist, artist, spoken, exactOnly = true)))
            }
            return VoicePlayIntent.Resume
        }
        // "Something" or "Shuffle" alone, or "Listen to the Music", may be a title: only the whole phrase,
        // exactly. "Play Shuffle" looks for "Shuffle": the verb cannot be part of a song named after it.
        if (words.lowercase() in GenericMusicWords) {
            val name = if (words.equals("shuffle", ignoreCase = true)) words else bare
            return VoicePlayIntent.Named(listOf(anyOf(name, exactOnly = true)), resumeIfMissing = true)
        }
    }
    // "Start Me Up" and "My Way" lose their first word with the request words: try them whole first.
    // Assistants say "play" for nearly every request, and a leading "the" is ignored when names are
    // compared, so neither is kept.
    val spokenPlay = PlayVerb.find(bare)?.groupValues?.get(1)?.equals("play", ignoreCase = true) == true
    val keptDeterminer = Determiner.find(afterVerb)?.groupValues?.get(1)?.equals("the", ignoreCase = true) == false
    val literal = listOfNotNull(
        afterVerb.takeIf { keptDeterminer },
        bare.takeIf { afterVerb.length != bare.length && !spokenPlay },
    ).distinctBy(String::lowercase).map { anyOf(it, exactOnly = true) }
    fun named(attempts: List<NamedMediaRequest>) = VoicePlayIntent.Named(literal + attempts)

    fun typed(kindWord: String, typedName: String): VoicePlayIntent? {
        val kind = when (kindWord.lowercase()) {
            "artist" -> NamedMediaKind.Artist
            "album" -> NamedMediaKind.Album
            "playlist" -> NamedMediaKind.Playlist
            "genre" -> NamedMediaKind.Genre
            else -> NamedMediaKind.Track
        }
        val name = typedName.trim()
        if (name.isEmpty()) return null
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
    // Type words ("song", "album", "station", "radio") are request words only in a sentence; in a name
    // the assistant extracted, "Song 2", "The White Album" and "Station to Station" are titles.
    val sentence = words.takeUnless { request.nameOnly }.orEmpty()
    val typedPrefix = TypedPrefix.matchEntire(sentence)?.let { it.groupValues[1] to it.groupValues[2] }
    val typedSuffix = TypedSuffix.matchEntire(sentence)?.let { it.groupValues[2] to it.groupValues[1] }
    // A spoken album, playlist or song word outranks "station" and "radio" inside the name.
    (typedPrefix?.takeIf { it.first.lowercase() !in RadioCapableTypeWords } ?: typedSuffix)
        ?.let { (kindWord, name) -> typed(kindWord, name)?.let { return it } }

    val station = StationPrefix.matchEntire(sentence)?.groupValues?.get(2)
        ?: StationSuffix.matchEntire(sentence)?.groupValues?.get(1)
    if (station != null) {
        // "Station to Station" is an album before it is a station named "to Station".
        return VoicePlayIntent.Named(
            listOf(NamedMediaRequest(NamedMediaKind.Station, station.trim(), spoken), anyOf(words, exactOnly = true)),
        )
    }
    if (RadioSuffix.matches(sentence)) radioAttempts(words, spoken).takeIf { it.isNotEmpty() }?.let { return VoicePlayIntent.Named(it) }
    typedPrefix?.let { (kindWord, name) -> typed(kindWord, name)?.let { return it } }
    if (hintedKind != null) {
        val name = hintedName ?: words
        val hinted = NamedMediaRequest(hintedKind, name, spoken, hints.artistFor(hintedKind))
        // Assistants mislabel requests often enough that the spoken words stay available.
        val fallback = words.takeIf(String::isNotBlank)?.let { withArtistSplit(anyOf(it, exactOnly = false)) }.orEmpty()
        return VoicePlayIntent.Named(withArtistSplit(hinted) + fallback)
    }
    // An artist the assistant supplied beside an unqualified name is a qualifier, as in "X by Y". It
    // may be misheard or credited differently in the library, so the name alone is tried after it.
    val artist = hints.artist?.trim()?.takeIf { it.isNotEmpty() && !it.equals(words, ignoreCase = true) }
    if (artist != null) {
        return named(listOf(anyOf(words, exactOnly = false, artist = artist)) + withArtistSplit(anyOf(words, exactOnly = false)))
    }
    return named(withArtistSplit(anyOf(words, exactOnly = false)))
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

/** The query is exactly a name the assistant extracted, as Google sends "Shuffle the Deck" with the album. */
private fun NamedMediaHints.names(query: String): Boolean = query.trim().let { spoken ->
    listOf(title, artist, album, playlist, genre).any { it?.trim()?.equals(spoken, ignoreCase = true) == true }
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

/**
 * Radio for [phrase] ("X radio", or the X an assistant asked radio for): artist radio for X, genre
 * radio for X, a saved station named the phrase or X, anything named exactly the phrase, and only
 * then artist radio for an artist whose name merely contains X. Empty when X is blank.
 */
private fun radioAttempts(phrase: String, spoken: String): List<NamedMediaRequest> {
    val seed = (RadioSuffix.matchEntire(phrase)?.groupValues?.get(1) ?: phrase).replace(ArtistPrefix, "").trim()
    if (seed.isEmpty()) return emptyList()
    return listOf(
        NamedMediaRequest(NamedMediaKind.ArtistRadio, seed, spoken, exactOnly = true),
        NamedMediaRequest(NamedMediaKind.Genre, seed, spoken, exactOnly = true),
        NamedMediaRequest(NamedMediaKind.Station, phrase, spoken),
        NamedMediaRequest(NamedMediaKind.Station, seed, spoken, exactOnly = true),
        // Something named exactly "Pirate Radio" beats radio for an artist that merely contains "Pirate".
        NamedMediaRequest(NamedMediaKind.Any, phrase, spoken, exactOnly = true),
        NamedMediaRequest(NamedMediaKind.ArtistRadio, seed, spoken),
    ).distinct()
}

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

private val WakeWords = Regex("(?i)^\\s*(hey google|ok google|okay google|hey siri)[, ]*")
private val AppSuffix = Regex("(?i)\\s+(on|in|from|using|with)\\s+naviamp\\s*$")
private val PlayVerb = Regex("(?i)^\\s*(play|start|listen to|put on|shuffle)\\s+")
private val ShuffleVerb = Regex("(?i)^\\s*shuffle\\b")
private val Determiner = Regex("(?i)^\\s*(my|the|some)\\s+")
private val ArtistPrefix = Regex("(?i)^artist\\s+")
private val StationPrefix = Regex("(?i)^(radio station|station)\\s+(.+)$")
private val StationSuffix = Regex("(?i)^(.+?)\\s+(radio station|station)$")
private val RadioSuffix = Regex("(?i)^(.+?)\\s+radio$")
private val TypedPrefix = Regex("(?i)^(artist|album|playlist|song|track|genre)\\s+(.+)$")
private val TypedSuffix = Regex("(?i)^(.+?)\\s+(album|playlist)$")
// Requests for music without a name, as the whole phrase or after a spoken play verb.
private val UnnamedMusic = setOf(
    "play", "music", "songs", "some music", "my music", "some songs", "my songs",
    "play music", "play some music", "play my music", "play songs", "play something", "play anything",
)
// Unnamed only after a spoken verb ("play something"); alone they are titles ("Something").
private val UnnamedAfterVerb = setOf("something", "anything")
// Words that ask for any music but are also titles, so a phrase ending in one is searched only exactly.
private val GenericMusicWords = setOf("play", "shuffle", "music", "songs", "something", "anything")
// "artist X radio" and "genre X radio" ask for radio; the other type words name the item itself.
private val RadioCapableTypeWords = setOf("artist", "genre")
private val BySplit = Regex("(?i)^(.+)\\s+by\\s+(.+)$")

enum class NamedMediaMatchStatus { Matched, Missing, Ambiguous }

data class NamedMediaMatch<T>(
    val status: NamedMediaMatchStatus,
    val item: T? = null,
    /** 0 whole name, 1 name starts with the request, 2 name contains it; null when missing. */
    val quality: Int? = null,
    /** The equally good candidates when ambiguous, one per distinct item, for an assistant to offer. */
    val candidates: List<T> = emptyList(),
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
    else NamedMediaMatch(
        NamedMediaMatchStatus.Ambiguous,
        quality = bestScore,
        candidates = best.distinctBy { sameItem(it) ?: it },
    )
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

/**
 * The form names are compared in. Accents are folded because spoken requests usually arrive without
 * them: "Los del Rio" names "Los del Río".
 */
fun String.namedMediaKey(): String = lowercase()
    .replace("&", "and")
    .replace(Regex("^(the|a|an)\\s+"), "")
    .filter(Char::isLetterOrDigit)
    .foldLatinAccents()

private fun String.foldLatinAccents(): String = buildString(length) {
    for (character in this@foldLatinAccents) append(LatinAccentFolds[character] ?: character)
}

private val LatinAccentFolds: Map<Char, String> = buildMap {
    fun fold(accented: String, plain: String) = accented.forEach { put(it, plain) }
    fold("àáâãäåāăą", "a"); fold("çćĉċč", "c"); fold("ďđð", "d"); fold("èéêëēĕėęě", "e")
    fold("ĝğġģ", "g"); fold("ĥħ", "h"); fold("ìíîïĩīĭįı", "i"); fold("ĵ", "j"); fold("ķ", "k")
    fold("ĺļľŀł", "l"); fold("ñńņňŉ", "n"); fold("òóôõöøōŏő", "o"); fold("ŕŗř", "r")
    fold("śŝşšș", "s"); fold("ţťŧț", "t"); fold("ùúûüũūŭůűų", "u"); fold("ŵ", "w")
    fold("ýÿŷ", "y"); fold("źżž", "z"); fold("ß", "ss"); fold("æ", "ae"); fold("œ", "oe"); fold("þ", "th")
}
