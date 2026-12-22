package app.naviamp.provider.navidrome.v1

import app.naviamp.provider.navidrome.NavidromeHttpClient
import app.naviamp.provider.navidrome.NavidromeHttpException
import app.naviamp.provider.navidrome.NavidromeHttpResponse
import app.naviamp.provider.navidrome.urlEncode
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal data class ApiV1PageRequest(
    val offset: Int = 0,
    val limit: Int = 100,
    val sort: String? = null,
    val total: Boolean = true,
) {
    init {
        require(limit in 1..2000) { "limit must be in 1..2000" }
        require(offset >= 0) { "offset must be >= 0" }
    }

    fun toQuery(): String = buildString {
        append("offset=").append(offset).append("&limit=").append(limit)
        sort?.let { append("&sort=").append(it.urlEncode()) }
        if (!total) append("&total=false")
    }
}

internal class NavidromeApiV1Client(
    baseUrl: String,
    private val httpClient: NavidromeHttpClient,
) {
    private val apiBase = baseUrl.trimEnd('/') + "/api/v1"

    suspend fun server(): ApiV1ServerInfo =
        decode(ApiV1ServerInfo.serializer(), get("/server", null))

    suspend fun capabilities(secret: String): ApiV1Capabilities =
        decode(ApiV1CapabilitiesSerializer, get("/capabilities", secret))

    suspend fun login(
        username: String,
        password: String,
        client: String,
        clientVersion: String,
        grantName: String,
    ): ApiV1GrantCreated {
        val body = buildJsonObject {
            put("username", username)
            put("password", password)
            put("client", client)
            put("clientVersion", clientVersion)
            put("name", grantName)
            put("scopes", JsonArray(listOf(JsonPrimitive("read"))))
        }.toString()
        return decode(ApiV1GrantCreated.serializer(), post("/auth/login", body, null))
    }

    suspend fun logout(secret: String) {
        post("/auth/logout", JsonObject(emptyMap()).toString(), secret)
    }

    suspend fun tracks(secret: String, page: ApiV1PageRequest): ApiV1Page<ApiV1Track> =
        decode(ApiV1Page.serializer(ApiV1Track.serializer()), get("/tracks?${page.toQuery()}", secret))

    suspend fun track(secret: String, id: String): ApiV1Track =
        decode(ApiV1Item.serializer(ApiV1Track.serializer()), get("/tracks/${id.urlEncode()}", secret)).item

    suspend fun releases(secret: String, page: ApiV1PageRequest): ApiV1Page<ApiV1Release> =
        decode(ApiV1Page.serializer(ApiV1Release.serializer()), get("/releases?${page.toQuery()}", secret))

    suspend fun release(secret: String, id: String): ApiV1Release =
        decode(ApiV1Item.serializer(ApiV1Release.serializer()), get("/releases/${id.urlEncode()}", secret)).item

    suspend fun artists(secret: String, page: ApiV1PageRequest): ApiV1Page<ApiV1Artist> =
        decode(ApiV1Page.serializer(ApiV1Artist.serializer()), get("/artists?${page.toQuery()}", secret))

    suspend fun artist(secret: String, id: String): ApiV1Artist =
        decode(ApiV1Item.serializer(ApiV1Artist.serializer()), get("/artists/${id.urlEncode()}", secret)).item

    suspend fun genres(secret: String, page: ApiV1PageRequest): ApiV1Page<ApiV1EntityRef> =
        decode(ApiV1Page.serializer(ApiV1EntityRef.serializer()), get("/genres?${page.toQuery()}", secret))

    private fun headers(secret: String?): Map<String, String> =
        if (secret == null) emptyMap() else mapOf("Authorization" to "Bearer $secret")

    private suspend fun get(path: String, secret: String?): NavidromeHttpResponse = try {
        httpClient.getResponse(apiBase + path, headers(secret))
    } catch (error: NavidromeHttpException) {
        throw error.toApiV1Error()
    }

    private suspend fun post(path: String, body: String, secret: String?): NavidromeHttpResponse = try {
        httpClient.postJsonResponse(apiBase + path, body, headers(secret))
    } catch (error: NavidromeHttpException) {
        throw error.toApiV1Error()
    }

    // Decoding errors can quote response JSON (including grant secrets), so never keep their message or cause.
    // SerializationException is an IllegalArgumentException, so one catch covers both.
    private fun <T> decode(strategy: DeserializationStrategy<T>, response: NavidromeHttpResponse): T = try {
        NavidromeApiV1Json.decodeFromString(strategy, response.body)
    } catch (_: IllegalArgumentException) {
        throw NavidromeApiV1Error.Unknown(
            "Navidrome API v1 returned an unexpected response.",
            response.statusCode,
            null,
        )
    }
}
