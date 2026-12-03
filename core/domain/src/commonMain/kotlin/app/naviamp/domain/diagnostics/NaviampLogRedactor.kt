package app.naviamp.domain.diagnostics

import kotlin.concurrent.Volatile

/**
 * Removes account, network and device identity from text before it is stored. This is defense in
 * depth: only music metadata reaches it, because no other free text is ever logged.
 */
class NaviampLogRedactor {
    @Volatile
    private var knownValues: List<Regex> = emptyList()

    fun registerKnownValues(values: Collection<String>) {
        val combined = (knownValues.map { it.pattern } + values
            .map(String::trim)
            .filter { it.length >= MinimumKnownValueLength }
            .map(Regex::escape))
            .distinct()
        knownValues = combined
            .sortedByDescending(String::length)
            .map { Regex(it, RegexOption.IGNORE_CASE) }
    }

    /** Replaces the known values with exactly [values] (for example the current saved connections). */
    fun replaceKnownValues(values: Collection<String>) {
        knownValues = values
            .map(String::trim)
            .filter { it.length >= MinimumKnownValueLength }
            .distinct()
            .sortedByDescending(String::length)
            .map { Regex(Regex.escape(it), RegexOption.IGNORE_CASE) }
    }

    fun clearKnownValues() {
        knownValues = emptyList()
    }

    fun filter(text: String): String {
        var result = text
        for ((pattern, replacement) in Patterns) result = pattern.replace(result, replacement)
        for (known in knownValues) result = known.replace(result, "<known>")
        return result
    }

    private companion object {
        const val MinimumKnownValueLength = 3

        private const val Hex = "[0-9A-Fa-f]"
        private const val Ipv4 = "\\b(?:(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)\\b"

        // IPv6 needs at least two colon groups with a hex letter or '::', so clock times like 2:30 stay.
        private const val Ipv6 = "(?<![0-9A-Za-z:])(?:" +
            "(?:$Hex{1,4}:){7}$Hex{1,4}" +
            "|(?:$Hex{1,4}:){1,7}:" +
            "|(?:$Hex{1,4}:){1,6}:$Hex{1,4}" +
            "|(?:$Hex{1,4}:){1,5}(?::$Hex{1,4}){1,2}" +
            "|(?:$Hex{1,4}:){1,4}(?::$Hex{1,4}){1,3}" +
            "|(?:$Hex{1,4}:){1,3}(?::$Hex{1,4}){1,4}" +
            "|(?:$Hex{1,4}:){1,2}(?::$Hex{1,4}){1,5}" +
            "|$Hex{1,4}:(?::$Hex{1,4}){1,6}" +
            "|::(?:$Hex{1,4}:){0,6}$Hex{1,4}" +
            ")(?![0-9A-Za-z:])"

        val Patterns: List<Pair<Regex, String>> = listOf(
            Regex("[A-Za-z][A-Za-z0-9+.-]*://\\S+") to "<url>",
            Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}") to "<email>",
            Regex("(?<![0-9A-Fa-f])(?:$Hex{2}[:-]){5}$Hex{2}(?![0-9A-Fa-f])") to "<mac>",
            Regex(Ipv6) to "<ip>",
            Regex(Ipv4) to "<ip>",
            // Authorization values: the scheme and its credential go together (Basic/Bearer/Digest/...).
            Regex("(?i)\\bAuthorization\\s*[=:]\\s*\"?(?:[A-Za-z][A-Za-z0-9-]*\\s+)?[^\",\\s]+\"?") to "<token>",
            // A bare Basic credential: base64-shaped (has a digit, + / or =) so titles like "Basic Instinct" stay.
            Regex("(?i)\\bBasic\\s+(?=[A-Za-z0-9+/=]*[0-9+/=])[A-Za-z0-9+/]{12,}={0,2}") to "<token>",
            Regex("(?i)\\bBearer\\s+\\S+") to "<token>",
            Regex("(?i)\\b(?:Token|ApiKey|api_key|X-Emby-Token|X-Plex-Token)\\s*[=:]\\s*\"?[^\",\\s]+\"?") to
                "<token>",
            Regex("[A-Za-z]:\\\\Users\\\\[^\\\\\\s]+") to "<home>",
            Regex("/(?:home|Users)/[^/\\s]+") to "<home>",
        )
    }
}
