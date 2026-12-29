package app.naviamp.provider.navidrome

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.writeFully
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

/** Audio may take longer to arrive than an ordinary request is allowed to take (#913). */
class NavidromeSlowStreamTest {
    @Test
    fun audioThatOutlastsTheRequestLimitIsReceivedInFull() = runTest {
        withContext(Dispatchers.Default) {
            withSlowServer { http ->
                var streamed = 0
                assertTrue(http.stream("https://music.test/rest/stream.view", emptyMap(), false, {}) { _, count -> streamed += count })
                assertEquals(SlowBodyBytes, streamed)
                var downloaded = 0
                assertTrue(http.download("https://music.test/rest/download.view", emptyMap()) { _, count -> downloaded += count })
                assertEquals(SlowBodyBytes, downloaded)
            }
        }
    }

    @Test
    fun ordinaryRequestsKeepTheirLimit() = runTest {
        withContext(Dispatchers.Default) { withSlowServer { http -> assertFails { http.get("https://music.test/rest/ping.view", emptyMap()) } } }
    }

    private suspend fun withSlowServer(block: suspend (KtorNavidromeHttpClient) -> Unit) {
        val client = HttpClient(MockEngine { request ->
            if (request.url.encodedPath.endsWith("ping.view")) delay(2_000)
            val body = ByteChannel(autoFlush = true)
            CoroutineScope(Dispatchers.Default).launch {
                runCatching { repeat(8) { body.writeFully(ByteArray(SlowBodyBytes / 8)); delay(100) } }
                body.flushAndClose()
            }
            respond(body)
        }) { install(HttpTimeout) { requestTimeoutMillis = 300 } }
        try { block(KtorNavidromeHttpClient(client)) } finally { client.close() }
    }
}

private const val SlowBodyBytes = 40_000
