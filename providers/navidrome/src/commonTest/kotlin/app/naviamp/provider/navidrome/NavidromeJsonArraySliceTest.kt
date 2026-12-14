package app.naviamp.provider.navidrome

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class NavidromeJsonArraySliceTest {
    @Test
    fun elementsAreCutOutOneAtATimeAndTheEnvelopeKeepsEverythingElse() {
        val slice = assertNotNull(
            navidromeJsonArraySlice(
                """{"subsonic-response":{"status":"ok","playlist":{"id":"p","entry":[{"id":"a"}, {"id":"b"} ,{"id":"c"}],"songCount":3}}}""",
                "subsonic-response", "playlist", "entry",
            ),
        )

        assertEquals(listOf("""{"id":"a"}""", """{"id":"b"}""", """{"id":"c"}"""), slice.elements.toList())
        assertEquals(
            """{"subsonic-response":{"status":"ok","playlist":{"id":"p","entry":[],"songCount":3}}}""",
            slice.envelope,
        )
    }

    @Test
    fun bracketsQuotesAndEscapesInsideStringsDoNotEndAnElement() {
        val first = """{"id":"a","title":"Brackets ]}[{ and \"quotes\" and a slash \\","genres":[{"name":"x]"}]}"""
        val second = """{"id":"b","title":"\\\"]"}"""
        val slice = assertNotNull(
            navidromeJsonArraySlice(
                """{"subsonic-response":{"playlist":{"comment":"entry\":[","entry":[$first,$second]}}}""",
                "subsonic-response", "playlist", "entry",
            ),
        )

        assertEquals(listOf(first, second), slice.elements.toList())
    }

    @Test
    fun aKeyWithTheSameNameElsewhereIsNotMistakenForTheArray() {
        val slice = assertNotNull(
            navidromeJsonArraySlice(
                """{"entry":[1],"subsonic-response":{"entry":[2],"other":{"entry":[3]},"playlist":{"owner":{"entry":[4]},"entry":[5,6]}}}""",
                "subsonic-response", "playlist", "entry",
            ),
        )

        assertEquals(listOf("5", "6"), slice.elements.toList())
    }

    @Test
    fun whitespaceAndLineBreaksAreAccepted() {
        val slice = assertNotNull(
            navidromeJsonArraySlice(
                "{\n  \"subsonic-response\" : {\n    \"playlist\" : {\n      \"entry\" : [\n        { \"id\" : \"a\" },\n        { \"id\" : \"b\" }\n      ]\n    }\n  }\n}",
                "subsonic-response", "playlist", "entry",
            ),
        )

        assertEquals(listOf("{ \"id\" : \"a\" }", "{ \"id\" : \"b\" }"), slice.elements.toList())
    }

    @Test
    fun anEmptyArrayHasNoElements() {
        val slice = assertNotNull(
            navidromeJsonArraySlice("""{"subsonic-response":{"playlist":{"entry":[ ]}}}""", "subsonic-response", "playlist", "entry"),
        )

        assertEquals(emptyList(), slice.elements.toList())
    }

    @Test
    fun aBodyWithoutTheArrayIsLeftToTheOrdinaryParser() {
        val path = arrayOf("subsonic-response", "playlist", "entry")

        assertNull(navidromeJsonArraySlice("""{"subsonic-response":{"status":"failed","error":{"code":70}}}""", *path))
        assertNull(navidromeJsonArraySlice("""{"subsonic-response":{"playlist":{"id":"p"}}}""", *path))
        assertNull(navidromeJsonArraySlice("""{"subsonic-response":{"playlist":{"entry":{"id":"a"}}}}""", *path))
        assertNull(navidromeJsonArraySlice("""{"subsonic-response":{"playlist":[]}}""", *path))
        assertNull(navidromeJsonArraySlice("<html>Bad gateway</html>", *path))
        assertNull(navidromeJsonArraySlice("", *path))
    }

    @Test
    fun aRepeatedKeyOnThePathIsLeftToTheOrdinaryParser() {
        val path = arrayOf("subsonic-response", "playlist", "entry")

        // The ordinary parser keeps the last value of a repeated key, so the first must not win.
        assertNull(navidromeJsonArraySlice("""{"subsonic-response":{"playlist":{"entry":[{"id":"a"}],"entry":[]}}}""", *path))
        assertNull(navidromeJsonArraySlice("""{"subsonic-response":{"playlist":{"entry":[{"id":"a"}],"entry":7}}}""", *path))
        assertNull(navidromeJsonArraySlice("""{"subsonic-response":{"playlist":{"entry":7,"entry":[{"id":"a"}]}}}""", *path))
        assertNull(navidromeJsonArraySlice("""{"subsonic-response":{"playlist":{"entry":[{"id":"a"}]},"playlist":{}}}""", *path))
        assertNull(navidromeJsonArraySlice("""{"subsonic-response":{"playlist":{"entry":[{"id":"a"}]}},"subsonic-response":{}}""", *path))
    }

    @Test
    fun aTruncatedBodyIsLeftToTheOrdinaryParser() {
        val path = arrayOf("subsonic-response", "playlist", "entry")

        assertNull(navidromeJsonArraySlice("""{"subsonic-response":{"playlist":{"entry":[{"id":"a"},{"id":"b""", *path))
        assertNull(navidromeJsonArraySlice("""{"subsonic-response":{"playlist":{"entry":[{"id":"a"},{"id":"b"}]}""", *path))
        assertNull(navidromeJsonArraySlice("""{"subsonic-response":{"playlist":{"entry":[{"id":"a"} {"id":"b"}]}}}""", *path))
    }
}
