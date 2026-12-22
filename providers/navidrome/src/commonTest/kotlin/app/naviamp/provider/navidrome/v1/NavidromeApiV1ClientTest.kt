package app.naviamp.provider.navidrome.v1

import app.naviamp.provider.navidrome.NavidromeHttpClient
import app.naviamp.provider.navidrome.NavidromeHttpException
import app.naviamp.provider.navidrome.NavidromeHttpResponse
import app.naviamp.provider.navidrome.NavidromeRateLimitException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class NavidromeApiV1ClientTest {
    private class Fake(
        private val response: String = "{}",
        private val failure: Throwable? = null,
    ) : NavidromeHttpClient {
        var url: String? = null
        var headers: Map<String, String> = emptyMap()
        var body: String? = null
        override suspend fun get(url: String): String = error("Headers required")
        override suspend fun getResponse(url: String, headers: Map<String, String>): NavidromeHttpResponse {
            this.url = url
            this.headers = headers
            failure?.let { throw it }
            return NavidromeHttpResponse(response)
        }
        override suspend fun postJsonResponse(url: String, body: String, headers: Map<String, String>): NavidromeHttpResponse {
            this.url = url
            this.headers = headers
            this.body = body
            failure?.let { throw it }
            return NavidromeHttpResponse(response)
        }
    }

    @Test
    fun serverCallIsUnauthenticatedAndUnderBasePath() = runTest {
        val http = Fake("""{"product":"Navidrome","serverVersion":"1","specVersion":"1","loginMethods":{"password":{}}}""")
        val info = NavidromeApiV1Client("https://host/navidrome", http).server()
        assertEquals("https://host/navidrome/api/v1/server", http.url)
        assertFalse(http.headers.keys.any { it.equals("Authorization", ignoreCase = true) })
        assertTrue(info.supportsPasswordLogin)
    }

    @Test
    fun loginPostsCredentialsRequest() = runTest {
        val http = Fake("""{"secret":"ndg_abc","user":{"id":"u1"}}""")
        val grant = NavidromeApiV1Client("https://host", http)
            .login("alice", "pw", "Naviamp", "9.9.9", "My Laptop")
        assertTrue(http.url!!.endsWith("/api/v1/auth/login"))
        val body = Json.parseToJsonElement(http.body!!).jsonObject
        assertEquals("alice", body["username"]!!.jsonPrimitive.content)
        assertEquals("pw", body["password"]!!.jsonPrimitive.content)
        assertEquals("Naviamp", body["client"]!!.jsonPrimitive.content)
        assertEquals("9.9.9", body["clientVersion"]!!.jsonPrimitive.content)
        assertEquals("My Laptop", body["name"]!!.jsonPrimitive.content)
        assertEquals(JsonArray(listOf(JsonPrimitive("read"))), body["scopes"]!!.jsonArray)
        assertEquals("ndg_abc", grant.secret)
    }

    @Test
    fun logoutPostsEmptyObjectWithBearer() = runTest {
        val http = Fake("""{"ok":true}""")
        NavidromeApiV1Client("https://host", http).logout("ndg_x")
        assertEquals("https://host/api/v1/auth/logout", http.url)
        assertEquals("{}", http.body)
        assertEquals("Bearer ndg_x", http.headers["Authorization"])
    }

    @Test
    fun pagedReadsSendBearerAndQuery() = runTest {
        val http = Fake("""{"items":[{"id":"t1","title":"T"}],"offset":200,"limit":50}""")
        val page = NavidromeApiV1Client("https://host", http)
            .tracks("ndg_x", ApiV1PageRequest(offset = 200, limit = 50, sort = "title", total = false))
        assertEquals("https://host/api/v1/tracks?offset=200&limit=50&sort=title&total=false", http.url)
        assertEquals("Bearer ndg_x", http.headers["Authorization"])
        assertEquals("t1", page.items.single().id)
    }

    @Test
    fun defaultQueryOmitsSortAndTotal() = runTest {
        val http = Fake("""{"items":[]}""")
        NavidromeApiV1Client("https://host", http).genres("s", ApiV1PageRequest())
        assertEquals("https://host/api/v1/genres?offset=0&limit=100", http.url)
    }

    @Test
    fun itemReadsUnwrapItemAndEncodeId() = runTest {
        val http = Fake("""{"item":{"id":"a/b","name":"Rel"}}""")
        val release = NavidromeApiV1Client("https://host", http).release("s", "a/b")
        assertEquals("https://host/api/v1/releases/a%2Fb", http.url)
        assertEquals("Rel", release.name)
    }

    @Test
    fun httpErrorsBecomeApiV1Errors() = runTest {
        val http = Fake(failure = NavidromeHttpException(401, """{"title":"Nope","status":401}"""))
        assertFailsWith<NavidromeApiV1Error.Unauthorized> {
            NavidromeApiV1Client("https://host", http).artists("s", ApiV1PageRequest())
        }
        assertFailsWith<NavidromeApiV1Error.Unauthorized> {
            NavidromeApiV1Client("https://host", http).server()
        }
    }

    @Test
    fun rateLimitAndCancellationPropagate() = runTest {
        val limit = NavidromeRateLimitException(1L, "slow down")
        val thrown = assertFailsWith<NavidromeRateLimitException> {
            NavidromeApiV1Client("https://host", Fake(failure = limit)).track("s", "x")
        }
        assertSame(limit, thrown)
        val cancel = kotlinx.coroutines.CancellationException("c")
        val c = assertFailsWith<kotlinx.coroutines.CancellationException> {
            NavidromeApiV1Client("https://host", Fake(failure = cancel)).capabilities("s")
        }
        assertSame(cancel, c)
    }

    @Test
    fun pageRequestRejectsOutOfRangeLimit() {
        assertFailsWith<IllegalArgumentException> { ApiV1PageRequest(limit = 2001) }
        assertFailsWith<IllegalArgumentException> { ApiV1PageRequest(limit = 0) }
        assertFailsWith<IllegalArgumentException> { ApiV1PageRequest(offset = -1) }
    }

    @Test
    fun malformedLoginResponseDoesNotLeakSecret() = runTest {
        val http = Fake("""{"secret":"ndg_leak","grant":1}""")
        val error = assertFailsWith<NavidromeApiV1Error> {
            NavidromeApiV1Client("https://host", http).login("a", "pw", "Naviamp", "1", "n")
        }
        assertFalse(error.message.orEmpty().contains("ndg_leak"))
        assertFalse(error.toString().contains("ndg_leak"))
        assertEquals(null, error.cause)
    }
}
