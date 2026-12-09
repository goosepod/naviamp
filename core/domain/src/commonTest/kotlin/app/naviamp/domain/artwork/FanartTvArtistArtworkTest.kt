package app.naviamp.domain.artwork

import app.naviamp.domain.ArtistInfo
import app.naviamp.domain.cache.CachedProviderResponse
import app.naviamp.domain.cache.ProviderResponseCacheService
import app.naviamp.domain.cache.ProviderResponseStore
import app.naviamp.domain.network.SharedHttpClient
import app.naviamp.domain.network.SharedHttpResponse
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val Mbid = "f4a31f0a-51dd-4fa7-986d-3095c40c5ed9"
private const val ProjectKey = "projectkey123"

class FanartTvArtistArtworkTest {
    private val musicJson = """
        {
          "name": "Example",
          "mbid_id": "$Mbid",
          "hdmusiclogo": [
            {"id": "1", "url": "https://assets.fanart.tv/fanart/music/$Mbid/hdmusiclogo/low.png", "likes": "1"},
            {"id": "2", "url": "https://assets.fanart.tv/fanart/music/$Mbid/hdmusiclogo/top.png", "likes": "7"}
          ],
          "musiclogo": [{"id": "3", "url": "https://assets.fanart.tv/fanart/music/$Mbid/musiclogo/sd.png", "likes": "9"}],
          "artistbackground": [
            {"id": "4", "url": "bg-a.jpg", "likes": "2"},
            {"id": "5", "url": "https://assets.fanart.tv/fanart/music/$Mbid/artistbackground/bg-b.jpg", "likes": "5"},
            {"id": "6", "url": "javascript:alert(1)", "likes": "99"}
          ],
          "artistthumb": [{"id": "7", "url": "https://assets.fanart.tv/thumb.jpg", "likes": "3"}]
        }
    """.trimIndent()

    @Test fun mapsMostLikedHdLogoAndBackgroundsAndExpandsBareFileNames() {
        val artwork = parseFanartTvMusicResponse(musicJson, Mbid)!!
        assertEquals("https://assets.fanart.tv/fanart/music/$Mbid/hdmusiclogo/top.png", artwork.logoUrl)
        assertEquals(
            listOf(
                "https://assets.fanart.tv/fanart/music/$Mbid/artistbackground/bg-b.jpg",
                "https://assets.fanart.tv/fanart/music/$Mbid/artistbackground/bg-a.jpg",
            ),
            artwork.backdropUrls,
        )
    }

    @Test fun fallsBackToStandardLogoAndToleratesMissingOrMalformedFields() {
        val artwork = parseFanartTvMusicResponse(
            """{"musiclogo":[{"url":"https://assets.fanart.tv/sd.png"}],"hdmusiclogo":"oops","artistbackground":[{"likes":"3"}]}""",
            Mbid,
        )!!
        assertEquals("https://assets.fanart.tv/sd.png", artwork.logoUrl)
        assertEquals(emptyList(), artwork.backdropUrls)
        assertTrue(parseFanartTvMusicResponse("""{"name":"No art"}""", Mbid)!!.isEmpty)
        assertNull(parseFanartTvMusicResponse("not json", Mbid))
    }

    @Test fun upgradesPlainHttpAssetUrls() {
        val artwork = parseFanartTvMusicResponse("""{"hdmusiclogo":[{"url":"http://assets.fanart.tv/a.png"}]}""", Mbid)!!
        assertEquals("https://assets.fanart.tv/a.png", artwork.logoUrl)
    }

    @Test fun requestUrlCarriesProjectKeyAndOptionalPersonalKey() {
        assertEquals("https://webservice.fanart.tv/v3.2/music/$Mbid?api_key=$ProjectKey",
            fanartTvMusicUrl(Mbid, ProjectKey, null))
        assertEquals("https://webservice.fanart.tv/v3.2/music/$Mbid?api_key=$ProjectKey&client_key=mine",
            fanartTvMusicUrl(Mbid, ProjectKey, "mine"))
    }

    @Test fun acceptsOnlyMusicBrainzIds() {
        assertEquals(Mbid, normalizedMusicBrainzId(" ${Mbid.uppercase()} "))
        assertNull(normalizedMusicBrainzId("Radiohead"))
        assertNull(normalizedMusicBrainzId(""))
        assertNull(normalizedMusicBrainzId(null))
    }

    @Test fun clientDistinguishesHitMissAndFailure() = runTest {
        val http = FakeHttp { musicJson }
        val client = FanartTvClient(http, ProjectKey, unlimited())
        assertTrue(client.music(Mbid, "  personal ") is FanartTvLookupResult.Found)
        assertEquals("https://webservice.fanart.tv/v3.2/music/$Mbid?api_key=$ProjectKey&client_key=personal", http.urls.single())

        assertEquals(FanartTvLookupResult.NotFound, FanartTvClient(FakeHttp { null }, ProjectKey, unlimited()).music(Mbid, null))
        assertEquals(FanartTvLookupResult.NotFound, FanartTvClient(FakeHttp { "{}" }, ProjectKey, unlimited()).music(Mbid, null))
        assertEquals(FanartTvLookupResult.Failed, FanartTvClient(FakeHttp { "<html>" }, ProjectKey, unlimited()).music(Mbid, null))
        assertEquals(FanartTvLookupResult.Failed,
            FanartTvClient(FakeHttp { error("offline") }, ProjectKey, unlimited()).music(Mbid, null))
    }

    @Test fun cachesHitsForTwoWeeks() = runTest {
        var now = 1_000L
        val http = FakeHttp { musicJson }
        val service = service(http) { now }
        val first = service.artwork(Mbid, null)
        now += FanartTvHitLifetimeMillis - 1
        assertEquals(first, service.artwork(Mbid, null))
        assertEquals(1, http.urls.size)
        now += 1
        assertEquals(first, service.artwork(Mbid, null))
        assertEquals(2, http.urls.size)
    }

    @Test fun cachesMissesForTheShorterMissLifetime() = runTest {
        var now = 1_000L
        val http = FakeHttp { null }
        val service = service(http) { now }
        assertNull(service.artwork(Mbid, null))
        now += FanartTvMissLifetimeMillis - 1
        assertNull(service.artwork(Mbid, null))
        assertEquals(1, http.urls.size)
        now += 1
        assertNull(service.artwork(Mbid, null))
        assertEquals(2, http.urls.size)
    }

    @Test fun failuresAreNotCached() = runTest {
        var fail = true
        val http = FakeHttp { if (fail) error("offline") else musicJson }
        val service = service(http) { 5L }
        assertNull(service.artwork(Mbid, null))
        fail = false
        assertTrue(service.artwork(Mbid, null)!!.logoUrl!!.endsWith("top.png"))
        assertEquals(2, http.urls.size)
    }

    @Test fun cacheIsSharedAcrossServiceInstancesThroughTheDiskStore() = runTest {
        val store = MemoryResponseStore()
        val http = FakeHttp { musicJson }
        service(http, store) { 10L }.artwork(Mbid, null)
        val reopened = service(FakeHttp { error("must not be called") }, store) { 20L }
        assertTrue(reopened.artwork(Mbid, null)!!.backdropUrls.isNotEmpty())
        assertTrue(store.keys.single().startsWith("external:fanart.tv:music-artist:"))
    }

    @Test fun withoutProjectKeyNothingIsRequested() = runTest {
        var created = false
        val lookup = naviampFanartTvArtistArtwork(
            cache = ProviderResponseCacheService(MemoryResponseStore()) { 0L },
            nowMillis = { 0L },
            projectKey = "  ",
            httpClient = { created = true; FakeHttp { musicJson } },
        )
        assertNull(lookup.artwork(Mbid, "personal"))
        assertFalse(created)

        val http = FakeHttp { musicJson }
        assertNull(service(http, projectKey = null) { 0L }.artwork(Mbid, null))
        assertTrue(http.urls.isEmpty())
    }

    @Test fun invalidIdsAreNeverLookedUpByName() = runTest {
        val http = FakeHttp { musicJson }
        assertNull(service(http) { 0L }.artwork("Some Artist", null))
        assertTrue(http.urls.isEmpty())
    }

    @Test fun rateLimiterSpacesRequestsWithinTheWindow() = runTest {
        var now = 0L
        val sleeps = mutableListOf<Long>()
        val limiter = RequestRateLimiter(maxRequests = 2, windowMillis = 1_000, nowMillis = { now },
            sleep = { sleeps += it; now += it })
        limiter.acquire()
        now = 100
        limiter.acquire()
        limiter.acquire()
        assertEquals(listOf(900L), sleeps)
        assertEquals(1_000L, now)
        now = 1_050
        limiter.acquire()
        assertEquals(listOf(900L, 50L), sleeps)
        now = 3_000
        limiter.acquire()
        assertEquals(2, sleeps.size)
    }

    @Test fun rateLimiterBoundsConcurrentCallers() = runTest {
        var now = 0L
        var sleeps = 0
        val limiter = RequestRateLimiter(maxRequests = 1, windowMillis = 500, nowMillis = { now },
            sleep = { sleeps++; now += it })
        List(3) { async { limiter.acquire() } }.forEach { it.await() }
        assertEquals(2, sleeps)
        assertEquals(1_000L, now)
    }

    @Test fun resolverPrefersProviderImagesAndFillsGapsFromFanartTv() {
        val fanart = ExternalArtistArtwork("fanart-logo", listOf("fanart-bd0", "fanart-bd1"))
        val providerLogoOnly = resolveArtistArtwork(
            ArtistInfo(null, null, null, null, logoUrl = "server-logo"), "info", "cover", true, fanart)
        assertEquals("server-logo", providerLogoOnly.logoUrl)
        assertEquals(ArtistArtworkSource.Provider, providerLogoOnly.logoSource)
        assertEquals("fanart-bd0", providerLogoOnly.backdropUrl)
        assertEquals("fanart-bd1", providerLogoOnly.backdropFallbackUrl)
        assertEquals(ArtistArtworkSource.FanartTv, providerLogoOnly.backdropSource)

        val providerBackdrop = resolveArtistArtwork(
            ArtistInfo(null, null, null, null, backdropUrls = listOf("server-bd")), "info", "cover", true, fanart)
        assertEquals("fanart-logo", providerBackdrop.logoUrl)
        assertEquals(ArtistArtworkSource.FanartTv, providerBackdrop.logoSource)
        assertEquals("server-bd", providerBackdrop.backdropUrl)
        assertEquals("fanart-bd0", providerBackdrop.backdropFallbackUrl)

        val logosOff = resolveArtistArtwork(null, "info", "cover", false, fanart)
        assertNull(logosOff.logoUrl)
        assertEquals("fanart-bd0", logosOff.backdropUrl)
    }

    @Test fun lookupIsNeededOnlyWithAnIdAndAGap() {
        fun info(mbid: String?, logo: String? = null, backdrops: List<String> = emptyList()) =
            ArtistInfo(null, null, null, null, musicBrainzId = mbid, logoUrl = logo, backdropUrls = backdrops)
        assertFalse((null as ArtistInfo?).needsExternalArtistArtwork(true))
        assertFalse(info(null).needsExternalArtistArtwork(true))
        assertFalse(info("not-an-id").needsExternalArtistArtwork(true))
        assertTrue(info(Mbid).needsExternalArtistArtwork(true))
        assertTrue(info(Mbid, logo = "l").needsExternalArtistArtwork(true))
        assertTrue(info(Mbid, backdrops = listOf("b")).needsExternalArtistArtwork(true))
        assertFalse(info(Mbid, backdrops = listOf("b")).needsExternalArtistArtwork(false))
        assertFalse(info(Mbid, logo = "l", backdrops = listOf("b")).needsExternalArtistArtwork(true))
    }

    private fun unlimited() = RequestRateLimiter(Int.MAX_VALUE, 1, { 0L })

    private fun service(
        http: SharedHttpClient,
        store: MemoryResponseStore = MemoryResponseStore(),
        projectKey: String? = ProjectKey,
        now: () -> Long,
    ) = FanartTvArtistArtworkService(
        client = FanartTvClient(http, projectKey, unlimited()),
        cache = ProviderResponseCacheService(store, now),
        nowMillis = now,
    )
}

private class FakeHttp(private val body: () -> String?) : SharedHttpClient {
    val urls = mutableListOf<String>()
    override suspend fun get(url: String, headers: Map<String, String>): String? = error("unused")
    override suspend fun getBytes(url: String, headers: Map<String, String>): ByteArray? = error("unused")
    override suspend fun getResponse(url: String, headers: Map<String, String>): SharedHttpResponse? {
        urls += url
        return body()?.let { SharedHttpResponse(url, url, 200, "application/json", it.encodeToByteArray()) }
    }
    override suspend fun download(
        url: String,
        headers: Map<String, String>,
        writeChunk: suspend (bytes: ByteArray, count: Int) -> Unit,
    ): Boolean = error("unused")
}

private class MemoryResponseStore : ProviderResponseStore {
    private val rows = mutableMapOf<String, CachedProviderResponse>()
    val keys: Set<String> get() = rows.keys
    override fun cachedResponse(cacheKey: String) = rows[cacheKey]
    override fun touchResponse(cacheKey: String, lastAccessedEpochMillis: Long) = Unit
    override fun upsertResponse(
        cacheKey: String,
        providerId: String,
        resourceType: String,
        resourceId: String,
        payload: String,
        createdAtEpochMillis: Long,
        lastAccessedEpochMillis: Long,
    ) {
        rows[cacheKey] = CachedProviderResponse(payload, createdAtEpochMillis)
    }
    override fun deleteResponsesByProviderAndType(providerId: String, resourceType: String) = Unit
    override fun deleteResponseByProviderTypeAndId(providerId: String, resourceType: String, resourceId: String) = Unit
}
