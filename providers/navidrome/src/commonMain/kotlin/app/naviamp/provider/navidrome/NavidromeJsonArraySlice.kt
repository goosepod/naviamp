package app.naviamp.provider.navidrome

/**
 * One array of a JSON response, cut into its elements without building a tree for the whole body.
 *
 * A playlist of several thousand tracks is a few megabytes of text, and its full JSON tree is many
 * times larger than that. Decoding one element at a time keeps only a single track's tree alive.
 */
internal class NavidromeJsonArraySlice(
    private val body: String,
    private val bounds: IntArray,
    private val elementCount: Int,
    private val arrayStart: Int,
    private val arrayEnd: Int,
) {
    /** The text of each element, in order, produced as it is asked for. */
    val elements: Sequence<String>
        get() = sequence {
            for (index in 0 until elementCount) {
                yield(body.substring(bounds[index * 2], bounds[index * 2 + 1]))
            }
        }

    /** The body with the array emptied, for the checks that apply to the response as a whole. */
    val envelope: String
        get() = body.substring(0, arrayStart + 1) + body.substring(arrayEnd)
}

/**
 * Finds the array at [path] (object keys from the root) in [body].
 *
 * Returns null when the body is not shaped that way: the array is absent, something else sits at
 * the path, a key on the path repeats, a key beside the path is written with an escape, or the text is cut
 * short. The caller then parses the body the ordinary way, which
 * reports the problem. Element and envelope contents are not validated here; decoding them does.
 */
internal fun navidromeJsonArraySlice(body: String, vararg path: String): NavidromeJsonArraySlice? {
    if (path.isEmpty()) return null
    val scanner = JsonArrayScanner(body, path)
    return try {
        scanner.skipWhitespace()
        val found = scanner.walkObject(depth = 0)
        scanner.skipWhitespace()
        if (!found || scanner.position != body.length) null else scanner.slice()
    } catch (_: JsonScanFailure) {
        null
    }
}

private class JsonScanFailure : RuntimeException()

private class JsonArrayScanner(private val text: String, private val path: Array<out String>) {
    var position = 0
        private set
    private var bounds = IntArray(64)
    private var elementCount = 0
    private var arrayStart = -1
    private var arrayEnd = -1

    fun slice() = NavidromeJsonArraySlice(text, bounds, elementCount, arrayStart, arrayEnd)

    fun skipWhitespace() {
        while (position < text.length) {
            when (text[position]) {
                ' ', '\n', '\r', '\t' -> position++
                else -> return
            }
        }
    }

    /** Walks the object at [position], descending only along [path]. True once the array is read. */
    fun walkObject(depth: Int): Boolean {
        expect('{')
        skipWhitespace()
        if (current() == '}') {
            position++
            return false
        }
        var found = false
        var pathKeySeen = false
        while (true) {
            skipWhitespace()
            val keyStart = position + 1
            skipString()
            val keyEnd = position - 1
            // An escaped key may decode to a key on the path, which only the ordinary parser can tell.
            for (index in keyStart until keyEnd) if (text[index] == BACKSLASH) throw JsonScanFailure()
            skipWhitespace()
            expect(':')
            skipWhitespace()
            val isPathKey = keyEnd - keyStart == path[depth].length &&
                text.regionMatches(keyStart, path[depth], 0, path[depth].length)
            if (isPathKey) {
                // The ordinary parser keeps the last value of a repeated key. Let it decide.
                if (pathKeySeen) throw JsonScanFailure()
                pathKeySeen = true
            }
            when {
                isPathKey && depth == path.lastIndex && current() == '[' -> {
                    readArray()
                    found = true
                }
                isPathKey && depth < path.lastIndex && current() == '{' -> found = walkObject(depth + 1)
                else -> skipValue()
            }
            skipWhitespace()
            when (current()) {
                ',' -> position++
                '}' -> {
                    position++
                    return found
                }
                else -> throw JsonScanFailure()
            }
        }
    }

    private fun readArray() {
        arrayStart = position
        position++
        skipWhitespace()
        if (current() == ']') {
            arrayEnd = position
            position++
            return
        }
        while (true) {
            skipWhitespace()
            val start = position
            skipValue()
            if (elementCount * 2 == bounds.size) bounds = bounds.copyOf(bounds.size * 2)
            bounds[elementCount * 2] = start
            bounds[elementCount * 2 + 1] = position
            elementCount++
            skipWhitespace()
            when (current()) {
                ',' -> position++
                ']' -> {
                    arrayEnd = position
                    position++
                    return
                }
                else -> throw JsonScanFailure()
            }
        }
    }

    private fun skipValue() {
        when (current()) {
            '"' -> skipString()
            '{', '[' -> skipContainer()
            else -> {
                val start = position
                while (position < text.length) {
                    when (text[position]) {
                        ',', ']', '}', ' ', '\n', '\r', '\t' -> break
                        else -> position++
                    }
                }
                if (position == start) throw JsonScanFailure()
            }
        }
    }

    /** Skips a nested object or array by counting brackets outside strings, without recursion. */
    private fun skipContainer() {
        var depth = 0
        while (true) {
            when (current()) {
                '"' -> {
                    skipString()
                    continue
                }
                '{', '[' -> depth++
                '}', ']' -> depth--
            }
            position++
            if (depth == 0) return
        }
    }

    private fun skipString() {
        expect('"')
        while (true) {
            when (current()) {
                '\\' -> position += 2
                '"' -> {
                    position++
                    return
                }
                else -> position++
            }
        }
    }

    private fun expect(char: Char) {
        if (current() != char) throw JsonScanFailure()
        position++
    }

    private fun current(): Char =
        if (position < text.length) text[position] else throw JsonScanFailure()
}

private const val BACKSLASH = '\\'
