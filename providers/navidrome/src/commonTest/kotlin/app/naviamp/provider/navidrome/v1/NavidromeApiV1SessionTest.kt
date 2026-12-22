package app.naviamp.provider.navidrome.v1

import app.naviamp.provider.navidrome.NavidromeHttpClient
import app.naviamp.provider.navidrome.NavidromeHttpException
import app.naviamp.provider.navidrome.NavidromeHttpResponse
import app.naviamp.provider.navidrome.NavidromePasswordRequiredException
import app.naviamp.provider.navidrome.NavidromeRateLimitException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NavidromeApiV1SessionTest {
    private val password = "hunter2-pw"

    private class Fake(
        private val loginResults: MutableList<() -> String> = mutableListOf(),
        private val tracksResults: MutableList<() -> String> = mutableListOf(),
        private val repeatTracks: (() -> String)? = null,
        private val tracksByAuth: ((String?) -> String)? = null,
        private val logoutFailure: Throwable? = null,
        private val tracksGate: CompletableDeferred<Unit>? = null,
    ) : NavidromeHttpClient {
        var logins = 0
        var tracks = 0
        var requests = 0
        val tracksAuth = mutableListOf<String?>()
        val logoutCalls = mutableListOf<Pair<String, String?>>()
        override suspend fun get(url: String): String = error("Headers required")
        override suspend fun getResponse(url: String, headers: Map<String, String>): NavidromeHttpResponse {
            requests++
            tracks++
            tracksAuth += headers["Authorization"]
            yield()
            tracksGate?.await()
            val next = if (tracksResults.isNotEmpty()) tracksResults.removeAt(0)
            else tracksByAuth?.let { f -> { f(headers["Authorization"]) } } ?: repeatTracks ?: error("unscripted")
            return NavidromeHttpResponse(next())
        }
        override suspend fun postJsonResponse(url: String, body: String, headers: Map<String, String>): NavidromeHttpResponse {
            requests++
            if (url.endsWith("/auth/login")) {
                logins++
                yield()
                val next = if (loginResults.isNotEmpty()) loginResults.removeAt(0) else error("unscripted login")
                return NavidromeHttpResponse(next())
            }
            logoutCalls += url to headers["Authorization"]
            logoutFailure?.let { throw it }
            return NavidromeHttpResponse("{}")
        }
    }

    private fun grant(secret: String) = { """{"secret":"$secret","user":{"id":"u1"}}""" }
    private val page = { """{"items":[]}""" }
    private val unauthorized = { throw NavidromeHttpException(401, """{"title":"Nope ndg_leak hunter2-pw","status":401}""") }

    private fun session(
        http: NavidromeHttpClient,
        passwordProvider: suspend () -> String? = { password },
        initialSecret: String? = null,
    ) = NavidromeApiV1Session(
        client = NavidromeApiV1Client("https://host", http),
        username = "alice",
        passwordProvider = passwordProvider,
        clientVersion = "1.0",
        grantName = "Laptop",
        initialSecret = initialSecret,
    )

    private suspend fun NavidromeApiV1Session.fetch() = call { tracks(it, ApiV1PageRequest()) }

    private fun assertClean(error: Throwable) {
        listOf(error.message.orEmpty(), error.toString()).forEach {
            assertFalse(it.contains("ndg_"), "secret leaked")
            assertFalse(it.contains(password), "password leaked")
        }
    }

    @Test
    fun logsInLazilyThenReusesSecret() = runTest {
        val http = Fake(mutableListOf(grant("ndg_1")), mutableListOf(page, page))
        val s = session(http)
        assertNull(s.secret)
        s.fetch()
        s.fetch()
        assertEquals(1, http.logins)
        assertEquals("ndg_1", s.secret)
        assertEquals(listOf<String?>("Bearer ndg_1", "Bearer ndg_1"), http.tracksAuth)
    }

    @Test
    fun initialSecretSkipsLogin() = runTest {
        val http = Fake(tracksResults = mutableListOf(page))
        session(http, initialSecret = "ndg_0").fetch()
        assertEquals(0, http.logins)
    }

    @Test
    fun reloginOnceOnUnauthorized() = runTest {
        val http = Fake(mutableListOf(grant("ndg_1"), grant("ndg_2")), mutableListOf(unauthorized, page))
        val s = session(http)
        s.fetch()
        assertEquals(2, http.logins)
        assertEquals(2, http.tracks)
        assertEquals("ndg_2", s.secret)
    }

    @Test
    fun badPasswordDoesNotLoop() = runTest {
        val http = Fake(mutableListOf(unauthorized))
        val s = session(http)
        val error = assertFailsWith<NavidromePasswordRequiredException> { s.fetch() }
        assertEquals(1, http.logins)
        assertEquals(0, http.tracks)
        assertNull(s.secret)
        assertClean(error)
        assertClean(RuntimeException(s.toString()))
    }

    @Test
    fun persistentUnauthorizedStopsAfterOneRetry() = runTest {
        val http = Fake(mutableListOf(grant("ndg_1"), grant("ndg_2")), repeatTracks = unauthorized)
        val s = session(http)
        val error = assertFailsWith<NavidromePasswordRequiredException> { s.fetch() }
        assertEquals(2, http.tracks)
        assertEquals(2, http.logins)
        assertNull(s.secret)
        assertClean(error)
    }

    @Test
    fun missingPasswordRequiresSignIn() = runTest {
        val http = Fake()
        val error = assertFailsWith<NavidromePasswordRequiredException> { session(http, { null }).fetch() }
        assertEquals(0, http.requests)
        assertClean(error)
    }

    @Test
    fun rateLimitIsNotRetried() = runTest {
        val limit = NavidromeRateLimitException(1L, "slow down")
        val http = Fake(mutableListOf(grant("ndg_1")), mutableListOf({ throw limit }))
        val s = session(http)
        val thrown = assertFailsWith<NavidromeRateLimitException> { s.fetch() }
        assertTrue(thrown === limit)
        assertEquals(1, http.tracks)
        assertEquals(1, http.logins)
        assertClean(thrown)
    }

    @Test
    fun concurrentCallsShareOneLogin() = runTest {
        val http = Fake(mutableListOf(grant("ndg_1")), repeatTracks = page)
        val s = session(http)
        (1..5).map { async { s.fetch() } }.awaitAll()
        assertEquals(1, http.logins)
        assertEquals(5, http.tracks)
    }

    @Test
    fun concurrentUnauthorizedShareOneRelogin() = runTest {
        val http = Fake(
            mutableListOf(grant("ndg_2")),
            tracksByAuth = { auth ->
                if (auth == "Bearer ndg_1") throw NavidromeHttpException(401, null) else """{"items":[]}"""
            },
        )
        val s = session(http, initialSecret = "ndg_1")
        (1..5).map { async { s.fetch() } }.awaitAll()
        assertEquals(1, http.logins)
        assertEquals(10, http.tracks)
        assertEquals(5, http.tracksAuth.count { it == "Bearer ndg_1" })
        assertEquals(5, http.tracksAuth.count { it == "Bearer ndg_2" })
        assertEquals("ndg_2", s.secret)
    }

    @Test
    fun signOutDuringInFlightCallCannotLogInAgain() = runTest {
        val gate = CompletableDeferred<Unit>()
        val http = Fake(
            mutableListOf(grant("ndg_9")),
            tracksByAuth = { throw NavidromeHttpException(401, null) },
            tracksGate = gate,
        )
        val s = session(http, initialSecret = "ndg_1")
        val call = async { runCatching { s.fetch() } }
        runCurrent()
        s.signOut()
        gate.complete(Unit)
        val result = call.await()
        assertTrue(result.exceptionOrNull() is NavidromePasswordRequiredException)
        assertNull(s.secret)
        assertEquals(0, http.logins)
    }

    @Test
    fun signOutLogsOutAndClearsSecret() = runTest {
        val http = Fake()
        val s = session(http, initialSecret = "ndg_0")
        s.signOut()
        assertNull(s.secret)
        assertEquals(listOf<Pair<String, String?>>("https://host/api/v1/auth/logout" to "Bearer ndg_0"), http.logoutCalls)
    }

    @Test
    fun failingLogoutIsSwallowedAndSecretCleared() = runTest {
        val http = Fake(logoutFailure = NavidromeHttpException(500, null))
        val s = session(http, initialSecret = "ndg_0")
        s.signOut()
        assertNull(s.secret)
        assertEquals(1, http.logoutCalls.size)
    }

    @Test
    fun toStringNeverIncludesSecret() {
        val s = session(Fake(), initialSecret = "ndg_visible")
        assertFalse(s.toString().contains("ndg_"))
    }
}
