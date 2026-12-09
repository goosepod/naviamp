package app.naviamp.domain.artwork

import app.naviamp.domain.cache.ProviderResponseCacheRepository
import app.naviamp.domain.network.KtorSharedHttpClient
import app.naviamp.domain.network.SharedHttpClient
import app.naviamp.domain.network.urlEncodedParameter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Logo and backdrops found outside the media server, already filtered to usable absolute URLs. */
@Serializable
data class ExternalArtistArtwork(
    val logoUrl: String? = null,
    val backdropUrls: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = logoUrl == null && backdropUrls.isEmpty()
}

/** Looks up artwork for one MusicBrainz artist ID with the user's optional personal key. */
fun interface ExternalArtistArtworkLookup {
    suspend fun artwork(musicBrainzId: String, personalKey: String?): ExternalArtistArtwork?
}

/** The result of one fanart.tv request: a hit, a definite miss, or a failure that must not be cached. */
sealed interface FanartTvLookupResult {
    data class Found(val artwork: ExternalArtistArtwork) : FanartTvLookupResult
    data object NotFound : FanartTvLookupResult
    data object Failed : FanartTvLookupResult
}

private val MusicBrainzIdPattern =
    Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

/** Returns the canonical lowercase MusicBrainz ID, or null when [value] is not a UUID. */
fun normalizedMusicBrainzId(value: String?): String? =
    value?.trim()?.lowercase()?.takeIf { MusicBrainzIdPattern.matches(it) }

/** Trimmed key, or null when blank. */
fun normalizedFanartTvKey(value: String?): String? = value?.trim()?.takeIf { it.isNotEmpty() }

const val FanartTvApiBaseUrl = "https://webservice.fanart.tv/v3.2/music"
private const val FanartTvAssetBaseUrl = "https://assets.fanart.tv/fanart/music"

fun fanartTvMusicUrl(musicBrainzId: String, projectKey: String, personalKey: String?): String = buildString {
    append(FanartTvApiBaseUrl).append('/').append(musicBrainzId)
    append("?api_key=").append(projectKey.urlEncodedParameter())
    personalKey?.let { append("&client_key=").append(it.urlEncodedParameter()) }
}

private val FanartTvJson = Json { ignoreUnknownKeys = true; isLenient = true }

/**
 * Maps a fanart.tv music response. The logo is the most-liked `hdmusiclogo`, falling back to
 * `musiclogo`; backdrops are `artistbackground` images, most liked first. Bare file names (served
 * briefly by the API in 2025) are expanded to asset URLs; anything else that is not https is dropped.
 */
fun parseFanartTvMusicResponse(body: String, musicBrainzId: String): ExternalArtistArtwork? {
    val root = runCatching { FanartTvJson.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
    fun images(key: String): List<String> {
        val array = root[key] as? JsonArray ?: return emptyList()
        return array.mapNotNull { element ->
            val image = element as? JsonObject ?: return@mapNotNull null
            val url = image["url"]?.jsonPrimitive?.contentOrNull?.let { assetUrl(it, musicBrainzId, key) }
                ?: return@mapNotNull null
            url to (image["likes"]?.jsonPrimitive?.contentOrNull?.trim()?.toIntOrNull() ?: 0)
        }.sortedByDescending { it.second }.map { it.first }.distinct()
    }
    return ExternalArtistArtwork(
        logoUrl = images("hdmusiclogo").firstOrNull() ?: images("musiclogo").firstOrNull(),
        backdropUrls = images("artistbackground"),
    )
}

private fun assetUrl(raw: String, musicBrainzId: String, key: String): String? {
    val value = raw.trim()
    if (value.isEmpty()) return null
    if (value.startsWith("https://", ignoreCase = true)) return value
    if (value.startsWith("http://", ignoreCase = true)) return "https://" + value.substring("http://".length)
    if (value.contains('/') || value.contains('?') || value.contains(':')) return null
    return "$FanartTvAssetBaseUrl/$musicBrainzId/$key/$value"
}

/** Spaces requests so at most [maxRequests] start within any [windowMillis]. */
class RequestRateLimiter(
    private val maxRequests: Int,
    private val windowMillis: Long,
    private val nowMillis: () -> Long,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    private val mutex = Mutex()
    private val starts = ArrayDeque<Long>()

    init {
        require(maxRequests > 0 && windowMillis > 0)
    }

    suspend fun acquire() = mutex.withLock {
        while (true) {
            val now = nowMillis()
            while (starts.isNotEmpty() && now - starts.first() >= windowMillis) starts.removeFirst()
            if (starts.size < maxRequests) {
                starts.addLast(now)
                return@withLock
            }
            sleep((starts.first() + windowMillis - now).coerceAtLeast(1))
        }
    }
}

/** fanart.tv's v3.2 music endpoint. Without a project key nothing is requested. */
class FanartTvClient(
    private val httpClient: SharedHttpClient,
    private val projectKey: String?,
    private val rateLimiter: RequestRateLimiter,
) {
    val isConfigured: Boolean get() = normalizedFanartTvKey(projectKey) != null

    suspend fun music(musicBrainzId: String, personalKey: String?): FanartTvLookupResult {
        val key = normalizedFanartTvKey(projectKey) ?: return FanartTvLookupResult.Failed
        rateLimiter.acquire()
        val response = try {
            httpClient.getResponse(fanartTvMusicUrl(musicBrainzId, key, normalizedFanartTvKey(personalKey)))
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return FanartTvLookupResult.Failed
        } ?: return FanartTvLookupResult.NotFound // fanart.tv answers unknown IDs with 404; cached as a miss.
        val artwork = parseFanartTvMusicResponse(response.bodyText(), musicBrainzId)
            ?: return FanartTvLookupResult.Failed
        return if (artwork.isEmpty) FanartTvLookupResult.NotFound else FanartTvLookupResult.Found(artwork)
    }
}

@Serializable
private data class CachedFanartTvArtwork(
    val found: Boolean,
    val artwork: ExternalArtistArtwork = ExternalArtistArtwork(),
)

const val FanartTvHitLifetimeMillis: Long = 14L * 24 * 60 * 60 * 1000
const val FanartTvMissLifetimeMillis: Long = 3L * 24 * 60 * 60 * 1000
const val FanartTvCacheNamespace = "fanart.tv"
const val FanartTvCacheResourceType = "music-artist"

/**
 * Cached fanart.tv artwork keyed by MusicBrainz ID. Hits and misses are both stored on disk; failures
 * are not, so a later visit retries. Lookups are skipped silently without a project key.
 */
class FanartTvArtistArtworkService(
    private val client: FanartTvClient,
    private val cache: ProviderResponseCacheRepository,
    private val nowMillis: () -> Long,
) : ExternalArtistArtworkLookup {
    override suspend fun artwork(musicBrainzId: String, personalKey: String?): ExternalArtistArtwork? {
        if (!client.isConfigured) return null
        val id = normalizedMusicBrainzId(musicBrainzId) ?: return null
        cache.cachedExternalResponse(FanartTvCacheNamespace, FanartTvCacheResourceType, id)?.let { cached ->
            val entry = runCatching { FanartTvJson.decodeFromString<CachedFanartTvArtwork>(cached.payload) }.getOrNull()
            val lifetime = if (entry?.found == true) FanartTvHitLifetimeMillis else FanartTvMissLifetimeMillis
            if (entry != null && nowMillis() - cached.createdAtEpochMillis in 0 until lifetime) {
                return entry.artwork.takeIf { entry.found }
            }
        }
        val entry = when (val result = client.music(id, personalKey)) {
            is FanartTvLookupResult.Found -> CachedFanartTvArtwork(found = true, artwork = result.artwork)
            FanartTvLookupResult.NotFound -> CachedFanartTvArtwork(found = false)
            FanartTvLookupResult.Failed -> return null
        }
        cache.storeExternalResponse(FanartTvCacheNamespace, FanartTvCacheResourceType, id,
            FanartTvJson.encodeToString(CachedFanartTvArtwork.serializer(), entry))
        return entry.artwork.takeIf { entry.found }
    }
}

/**
 * The shared fanart.tv lookup. fanart.tv publishes no rate limit; this keeps a session to a light,
 * steady request rate. Without a project key it returns null and never creates an HTTP client.
 */
fun naviampFanartTvArtistArtwork(
    cache: ProviderResponseCacheRepository,
    nowMillis: () -> Long,
    projectKey: String? = NaviampFanartTvProjectKey,
    httpClient: () -> SharedHttpClient = { KtorSharedHttpClient() },
): ExternalArtistArtworkLookup {
    if (normalizedFanartTvKey(projectKey) == null) return ExternalArtistArtworkLookup { _, _ -> null }
    val service by lazy {
        FanartTvArtistArtworkService(
            client = FanartTvClient(httpClient(), projectKey,
                RequestRateLimiter(maxRequests = FanartTvRequestsPerWindow, windowMillis = FanartTvWindowMillis, nowMillis = nowMillis)),
            cache = cache,
            nowMillis = nowMillis,
        )
    }
    return ExternalArtistArtworkLookup { id, personalKey -> service.artwork(id, personalKey) }
}

const val FanartTvRequestsPerWindow = 5
const val FanartTvWindowMillis = 10_000L
