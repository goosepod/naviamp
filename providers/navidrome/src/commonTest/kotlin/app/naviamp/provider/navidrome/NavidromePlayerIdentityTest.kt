package app.naviamp.provider.navidrome

import app.naviamp.domain.network.NaviampPlayerUserAgent
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class NavidromePlayerIdentityTest {
    @Test fun apiAndStreamRequestsSendTheStablePlayerUserAgent() = runTest {
        val agents = mutableListOf<String?>()
        val client = HttpClient(MockEngine { request ->
            agents += request.headers[HttpHeaders.UserAgent]
            if (request.url.encodedPath.endsWith("stream.view")) {
                respond(byteArrayOf(1, 2, 3), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "audio/mpeg"))
            } else {
                respond("""{"subsonic-response":{"status":"ok"}}""", HttpStatusCode.OK)
            }
        })
        try {
            val http = KtorNavidromeHttpClient(client)
            http.get("https://music.test/rest/ping.view")
            http.stream("https://music.test/rest/stream.view", emptyMap(), false, {}, { _, _ -> })
            assertEquals(listOf<String?>(NaviampPlayerUserAgent, NaviampPlayerUserAgent), agents)
        } finally { client.close() }
    }
}
