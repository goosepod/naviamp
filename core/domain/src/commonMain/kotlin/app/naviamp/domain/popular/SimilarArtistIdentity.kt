package app.naviamp.domain.popular

/**
 * A name's comparison form: letter case and punctuation are ignored, letters of every script are
 * kept. A name made only of punctuation compares as written, so it never equals another one.
 */
fun artistNameKey(name: String): String {
    val key = buildString {
        name.lowercase().replace("&", " and ").forEach { append(if (it.belongsToAName()) it else ' ') }
    }.split(' ').filter(String::isNotEmpty).joinToString(" ")
    return key.ifEmpty { name.trim().lowercase() }
}

private fun Char.belongsToAName(): Boolean = isLetterOrDigit() || isSurrogate() || category in CombiningMarks

/** Vowel signs in scripts such as Devanagari are marks, not letters, and still tell names apart. */
private val CombiningMarks = setOf(
    CharCategory.NON_SPACING_MARK,
    CharCategory.COMBINING_SPACING_MARK,
    CharCategory.ENCLOSING_MARK,
)

/** Stable ID for a similar artist the provider returned without a usable ID of its own. */
fun similarArtistFallbackId(source: String, name: String): String = "$source:name:${artistNameKey(name)}"

/** Selection resolves rows by ID, so no two candidates in one list may share one. */
internal fun List<SimilarArtistCandidate>.withDistinctIds(): List<SimilarArtistCandidate> {
    val used = mutableSetOf<String>()
    return map { candidate ->
        val id = candidate.sourceArtistId.takeIf { it.isNotBlank() && used.add(it) } ?: run {
            val base = similarArtistFallbackId(candidate.source, candidate.name)
            generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base#$it" }.first(used::add)
        }
        if (id == candidate.sourceArtistId) candidate else candidate.copy(sourceArtistId = id)
    }
}

/** The match behind a selected row. The library ID only identifies a row that has one. */
fun List<SimilarArtistMatch>.selectedMatch(sourceArtistId: String, localArtistId: String?): SimilarArtistMatch? =
    firstOrNull { it.candidate.sourceArtistId == sourceArtistId }
        ?: localArtistId?.let { local -> firstOrNull { it.matchedArtist?.id?.value == local } }
