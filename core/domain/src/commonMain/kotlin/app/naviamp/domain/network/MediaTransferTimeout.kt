package app.naviamp.domain.network

import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder

/**
 * Lets an audio transfer take as long as it needs. A client's request limit covers the whole
 * response body, so it cut off every track that needed longer to arrive (#913). The client's
 * connection limit and its limit on waiting without receiving anything still apply.
 */
fun HttpRequestBuilder.withoutTransferTimeLimit() {
    timeout { requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS }
}
