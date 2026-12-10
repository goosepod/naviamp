package app.naviamp.domain.network

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.headers
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable

interface SharedHttpClient {
    suspend fun get(
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): String?

    suspend fun getBytes(
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): ByteArray?

    suspend fun getResponse(
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): SharedHttpResponse?

    /**
     * Like [getResponse], but returns the response whatever its HTTP status, so a caller can tell a
     * definitive answer such as 404 from a temporary failure such as 429 or 503. Null still means no
     * response arrived. Clients that cannot report the status fall back to [getResponse].
     */
    suspend fun getResponseWithAnyStatus(
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): SharedHttpResponse? = getResponse(url, headers)

    suspend fun download(
        url: String,
        headers: Map<String, String> = emptyMap(),
        writeChunk: suspend (bytes: ByteArray, count: Int) -> Unit,
    ): Boolean
}

data class SharedHttpResponse(
    val url: String,
    val finalUrl: String,
    val statusCode: Int,
    val contentType: String?,
    val body: ByteArray,
) {
    fun bodyText(): String = body.decodeToString()
}

data class SharedHttpCall(
    val url: String,
    val startedAtEpochMillis: Long,
    val durationMillis: Long,
    val statusCode: Int?,
    val errorMessage: String?,
) {
    val success: Boolean
        get() = statusCode != null && statusCode in 200..299
}

class KtorSharedHttpClient(
    private val callRecorder: ((SharedHttpCall) -> Unit)? = null,
    private val defaultHeaders: Map<String, String> = DefaultSharedHttpHeaders,
) : SharedHttpClient {
    private val client = HttpClient {
        expectSuccess = false
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            requestTimeoutMillis = 10_000
            socketTimeoutMillis = 10_000
        }
    }

    override suspend fun get(url: String, headers: Map<String, String>): String? =
        getResponse(url, headers)?.bodyText()

    override suspend fun getBytes(url: String, headers: Map<String, String>): ByteArray? =
        getResponse(url, mapOf(HttpHeaders.Accept to "*/*") + headers)?.body

    override suspend fun getResponse(url: String, headers: Map<String, String>): SharedHttpResponse? =
        response(url, headers, acceptAnyStatus = false)

    override suspend fun getResponseWithAnyStatus(url: String, headers: Map<String, String>): SharedHttpResponse? =
        response(url, headers, acceptAnyStatus = true)

    private suspend fun response(url: String, headers: Map<String, String>, acceptAnyStatus: Boolean): SharedHttpResponse? {
        val startedAt = currentTimeMillis()
        return runCatching {
            val response = client.get(url) {
                headers {
                    (defaultHeaders + headers).forEach { (name, value) -> append(name, value) }
                }
            }
            val statusCode = response.status.value
            if (!acceptAnyStatus && !response.status.isSuccess()) {
                callRecorder?.invoke(
                    sharedHttpCall(
                        url = url,
                        startedAt = startedAt,
                        statusCode = statusCode,
                        errorMessage = "HTTP $statusCode.",
                    ),
                )
                return null
            }
            val body = response.body<ByteArray>()
            SharedHttpResponse(
                url = url,
                finalUrl = response.call.request.url.toString(),
                statusCode = statusCode,
                contentType = response.headers[HttpHeaders.ContentType],
                body = body,
            ).also {
                callRecorder?.invoke(
                    sharedHttpCall(
                        url = url,
                        startedAt = startedAt,
                        statusCode = statusCode,
                        errorMessage = if (response.status.isSuccess()) null else "HTTP $statusCode.",
                    ),
                )
            }
        }.getOrElse { error ->
            callRecorder?.invoke(
                sharedHttpCall(
                    url = url,
                    startedAt = startedAt,
                    statusCode = null,
                    errorMessage = error.message ?: error::class.simpleName,
                ),
            )
            throw error
        }
    }

    override suspend fun download(
        url: String,
        headers: Map<String, String>,
        writeChunk: suspend (bytes: ByteArray, count: Int) -> Unit,
    ): Boolean {
        val startedAt = currentTimeMillis()
        return runCatching {
            // The scoped request API exposes the live response channel. A regular get/request call
            // may save the complete body before returning, which exhausts memory for large audio.
            client.prepareGet(url) {
                headers {
                    (defaultHeaders + mapOf(HttpHeaders.Accept to "*/*") + headers).forEach { (name, value) ->
                        append(name, value)
                    }
                }
            }.execute { response ->
                val statusCode = response.status.value
                if (!response.status.isSuccess()) {
                    callRecorder?.invoke(
                        sharedHttpCall(
                            url = url,
                            startedAt = startedAt,
                            statusCode = statusCode,
                            errorMessage = "HTTP $statusCode.",
                        ),
                    )
                    return@execute false
                }

                val channel = response.bodyAsChannel()
                val buffer = ByteArray(64 * 1024)
                var receivedBytes = 0L
                while (!channel.isClosedForRead) {
                    val read = channel.readAvailable(buffer, 0, buffer.size)
                    if (read == -1) break
                    if (read > 0) {
                        writeChunk(buffer, read)
                        receivedBytes += read
                    }
                }
                channel.closedCause?.let { throw it }
                val complete = isHttpDownloadComplete(response.headers[HttpHeaders.ContentLength],
                    response.headers[HttpHeaders.ContentEncoding], receivedBytes)
                callRecorder?.invoke(
                    sharedHttpCall(url, startedAt, statusCode, if (complete) null else "HTTP $statusCode.")
                )
                complete
            }
        }.getOrElse { error ->
            callRecorder?.invoke(
                sharedHttpCall(
                    url = url,
                    startedAt = startedAt,
                    statusCode = null,
                    errorMessage = error.message ?: error::class.simpleName,
                ),
            )
            throw error
        }
    }

    private fun sharedHttpCall(
        url: String,
        startedAt: Long,
        statusCode: Int?,
        errorMessage: String?,
    ): SharedHttpCall =
        SharedHttpCall(
            url = url,
            startedAtEpochMillis = startedAt,
            durationMillis = (currentTimeMillis() - startedAt).coerceAtLeast(0),
            statusCode = statusCode,
            errorMessage = errorMessage,
        )
}

fun String.urlEncodedParameter(): String {
    val hex = "0123456789ABCDEF"
    return buildString {
        for (byte in encodeToByteArray()) {
            val value = byte.toInt() and 0xff
            when {
                value.isFormUrlSafe() -> append(value.toChar())
                value == ' '.code -> append('+')
                else -> {
                    append('%')
                    append(hex[value shr 4])
                    append(hex[value and 0x0f])
                }
            }
        }
    }
}

private fun Int.isFormUrlSafe(): Boolean =
    this in 'A'.code..'Z'.code ||
        this in 'a'.code..'z'.code ||
        this in '0'.code..'9'.code ||
        this == '-'.code ||
        this == '_'.code ||
        this == '.'.code ||
        this == '*'.code

@OptIn(kotlin.time.ExperimentalTime::class)
internal fun currentTimeMillis(): Long =
    kotlin.time.Clock.System.now().toEpochMilliseconds()

private val DefaultSharedHttpHeaders = mapOf(
    HttpHeaders.Accept to "application/json",
    HttpHeaders.UserAgent to NaviampUserAgent,
)

/** Content-Length describes encoded bytes, so decoded compressed bodies cannot be compared here. */
fun isHttpDownloadComplete(contentLength: String?, contentEncoding: String?, receivedBytes: Long): Boolean {
    if (!contentEncoding.isNullOrBlank() && !contentEncoding.equals("identity", ignoreCase = true)) return true
    val expected = contentLength?.toLongOrNull() ?: return true
    return expected >= 0 && receivedBytes == expected
}
