package app.naviamp.ui

import org.jetbrains.compose.resources.StringResource

/** Words [this] with a lookup that takes no arguments, filling them into the sentence afterwards. */
private suspend fun NaviampLabel.word(resolve: suspend (StringResource) -> String): String = when (this) {
    is NaviampLabel.Resource -> {
        val values = arguments.map { if (it is NaviampLabel) it.word(resolve) else it.toString() }
        FormatArgument.replace(resolve(resource)) { match ->
            values.getOrNull(match.groupValues[1].toInt() - 1) ?: match.value
        }
    }
    is NaviampLabel.Resolved -> text
    is NaviampLabel.Status -> label.word(resolve)
    // No option is worded as a count sentence.
    is NaviampLabel.Plural -> ""
}

private val FormatArgument = Regex("""%(\d+)\$[ds]""")

/** One searchable setting in the current language. It carries wording only, never what is stored. */
internal data class NaviampSettingsSearchEntry(
    val id: NaviampSettingId,
    val title: String,
    /** The category, then the section. */
    val path: String,
    val summary: String,
    val aliases: List<String>,
    /** The setting that decides whether this one is shown or usable. */
    val dependsOn: NaviampSettingId?,
    /** The wording of what a choice offers; many settings can share it, so it ranks last. */
    val optionLabels: List<String> = emptyList(),
) {
    // Normalized once, when the index is built, so that typing does not repeat it. Never displayed.
    private val searchTitle = SettingsSearchText(title)
    private val searchAliases = aliases.map { SettingsSearchText(it) }
    private val searchDetails = listOf(SettingsSearchText(path), SettingsSearchText(summary))
    private val searchOptions = optionLabels.map { SettingsSearchText(it) }

    /** How well this entry matches, lower being better, or null when it does not. */
    fun rank(query: SettingsSearchText): Int? {
        // One letter is inside almost every sentence, so it only finds the start of a title or of its words.
        val anywhere = query.isWorthFindingAnywhere
        return when {
            searchTitle.compact == query.compact -> 0
            searchTitle.compact.startsWith(query.compact) -> 1
            searchTitle.hasWordStarting(query) -> 2
            anywhere && query.text in searchTitle.text -> 3
            anywhere && searchAliases.any { it.matches(query) } -> 4
            anywhere && searchDetails.any { it.matches(query) } -> 5
            anywhere && searchOptions.any { it.matches(query) } -> 6
            else -> null
        }
    }
}

/**
 * Every setting available in [context], in catalog order, including those a page hides or disables for now.
 * A private setting is indexed by its title and path alone.
 */
internal suspend fun buildSettingsSearchIndex(
    context: NaviampSettingsContext,
    resolve: suspend (StringResource) -> String,
): List<NaviampSettingsSearchEntry> = NaviampSettingsCatalog.available(context).map { definition ->
    val category = resolve(definition.section.category.title)
    val section = definition.section.title?.let { resolve(it) }
    NaviampSettingsSearchEntry(
        id = definition.id,
        title = resolve(definition.title),
        path = if (section == null) category else "$category › $section",
        summary = definition.summary?.takeUnless { definition.private }?.let { resolve(it) }.orEmpty(),
        aliases = if (definition.private) emptyList() else definition.aliases.map { resolve(it) }.searchable(),
        dependsOn = definition.dependsOn,
        optionLabels = if (definition.private) {
            emptyList()
        } else {
            definition.options(context).map { it.word(resolve) }.searchable()
        },
    )
}

private fun List<String>.searchable(): List<String> = filter { it.isNotBlank() }.distinct()

/** Longer than any title; a longer query is pasted text, not a search. */
private const val MaxSettingsSearchQueryLength = 100

/**
 * The entries matching [query], best first: exact title, title prefix, title word prefix, title contains,
 * alias, path or summary, then the label of an option. Entries that match equally well keep their order in [index].
 */
internal fun searchSettings(
    index: List<NaviampSettingsSearchEntry>,
    query: String,
): List<NaviampSettingsSearchEntry> {
    if (query.length > MaxSettingsSearchQueryLength) return emptyList()
    val wanted = SettingsSearchText(query)
    if (wanted.text.isEmpty()) return emptyList()
    return index.mapNotNull { entry -> entry.rank(wanted)?.let { it to entry } }
        .sortedBy { it.first }
        .map { it.second }
}

/**
 * Normalized text, also without its spaces so that "wi fi" finds "Wi-Fi". Ignoring spaces is only allowed
 * from the start of a word, so that a query does not match across the end of one word and into the next.
 */
internal class SettingsSearchText(source: String) {
    val text = normalizeSettingsSearchText(source)
    val compact = text.replace(" ", "")

    /** Two characters, or a single Chinese, Japanese or Korean one, which says as much as a word part. */
    val isWorthFindingAnywhere: Boolean get() = compact.length > 1 || compact.any { it.isChineseJapaneseOrKorean() }

    fun matches(query: SettingsSearchText): Boolean = query.text in text || hasWordStarting(query)

    fun hasWordStarting(query: SettingsSearchText): Boolean {
        var position = 0
        var previous = ' '
        for (character in text) {
            if (character != ' ') {
                // A Latin name also starts a word inside a script that is written without spaces.
                val startsWord = previous == ' ' || (character.isFoldedLatin() && !previous.isFoldedLatin())
                if (startsWord && compact.startsWith(query.compact, position)) return true
                position++
            }
            previous = character
        }
        return false
    }
}

private fun Char.isChineseJapaneseOrKorean(): Boolean =
    this in '\u3040'..'\u30FF' || // Kana
        this in '\u3400'..'\u9FFF' || // Han
        this in '\uAC00'..'\uD7AF' || // Hangul syllables
        this in '\uF900'..'\uFAFF' || // Compatibility ideographs
        this in '\uFF66'..'\uFF9F' // Half-width kana

private fun Char.isFoldedLatin(): Boolean = this in 'a'..'z' || this in '0'..'9'

/**
 * Lowercases, folds Latin diacritics, joins hyphenated words and turns other punctuation and runs of
 * spaces into one space. Letters and marks of other scripts stay as typed.
 */
internal fun normalizeSettingsSearchText(text: String): String {
    val result = StringBuilder(text.length)
    var spacePending = false
    for (character in text.lowercase()) {
        when {
            character in IgnoredSearchCharacters -> Unit
            // A decomposed accent, including the dot left by lowercasing a Turkish capital I.
            character in CombiningAccents && result.lastOrNull()?.isFoldedLatin() == true -> Unit
            character.isSearchable() -> {
                if (spacePending && result.isNotEmpty()) result.append(' ')
                spacePending = false
                val folded = FoldedLatinLetters[character]
                if (folded == null) result.append(character) else result.append(folded)
            }
            else -> spacePending = true
        }
    }
    return result.toString()
}

private fun Char.isSearchable(): Boolean = isLetterOrDigit() || isSurrogate() || category in SearchableMarks

private val SearchableMarks = setOf(
    CharCategory.NON_SPACING_MARK,
    CharCategory.COMBINING_SPACING_MARK,
    CharCategory.ENCLOSING_MARK,
)

/** Hyphens, the soft hyphen and the zero-width joiners. */
private const val IgnoredSearchCharacters = "-\u2010\u2011\u00AD\u200C\u200D"

private val CombiningAccents = '\u0300'..'\u036F'

private val FoldedLatinLetters: Map<Char, String> = listOf(
    "a" to "àáâãäåāăą",
    "ae" to "æ",
    "c" to "çćĉċč",
    "d" to "ďđ",
    "e" to "èéêëēĕėęě",
    "g" to "ĝğġģ",
    "h" to "ĥħ",
    "i" to "ìíîïĩīĭįı",
    "j" to "ĵ",
    "k" to "ķ",
    "l" to "ĺļľŀł",
    "n" to "ñńņň",
    "o" to "òóôõöøōŏő",
    "oe" to "œ",
    "r" to "ŕŗř",
    "s" to "śŝşšș",
    "ss" to "ß",
    "t" to "ţťŧț",
    "u" to "ùúûüũūŭůűų",
    "w" to "ŵ",
    "y" to "ýÿŷ",
    "z" to "źżž",
).flatMap { (plain, accented) -> accented.map { it to plain } }.toMap()
