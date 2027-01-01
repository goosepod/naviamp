package app.naviamp.domain.source

import app.naviamp.domain.Album
import app.naviamp.domain.AlbumDetails
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistDetails
import app.naviamp.domain.ArtistId
import app.naviamp.domain.ProviderId
import app.naviamp.domain.StreamRequest
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.cache.CacheMaintenanceRepository
import app.naviamp.domain.cache.ProviderMediaSourceConnection
import app.naviamp.domain.cache.ProviderMediaSourceRepository
import app.naviamp.domain.provider.ConnectionValidation
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.MediaSearchResults
import app.naviamp.domain.provider.ProviderCapabilities
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProviderConnectionLifecycleTest {
    @Test
    fun onlyABasicChallengeRequestsHttpBasicSignIn() {
        for (basic in listOf("Basic", "basic realm=\"Private\"", "Bearer realm=\"a, b\", Basic realm=\"c\"")) {
            assertTrue(requestsHttpBasicSignIn(listOf(basic)), basic)
        }
        assertTrue(requestsHttpBasicSignIn(listOf("Negotiate", "Basic realm=\"c\"")))
        for (other in listOf("", "Bearer realm=\"x, Basic y\"", "MediaBrowser", "Basically realm=\"x\"")) {
            assertFalse(requestsHttpBasicSignIn(listOf(other)), other)
        }
        assertFalse(requestsHttpBasicSignIn(emptyList()))
    }

    @Test
    fun lifecyclePreparesValidatesClearsAndPersistsMediaSource() = runTest {
        val calls = mutableListOf<String>()
        val cache = FakeCacheMaintenanceRepository(calls)
        val mediaSources = FakeProviderMediaSourceRepository(calls)

        val session = openProviderConnectionSession(
            request = ProviderConnectionLifecycleRequest(
                connection = FakeConnection("https://server", "user"),
                prepareConnection = { connection ->
                    calls += "prepare"
                    FakePreparedConnection(connection.copy(token = "prepared-token"), warning = "warning")
                },
                preparedConnection = { prepared -> prepared.connection },
                provider = { connection -> FakeProvider(connection, calls) },
                mediaSourceConnection = { connection ->
                    ProviderMediaSourceConnection(
                        displayName = "Server",
                        baseUrl = connection.baseUrl,
                        username = connection.username,
                        token = connection.token,
                        salt = "salt",
                    )
                },
                applyTlsDefaults = { calls += "tls" },
                smartPlaylistAuthWarning = { prepared -> prepared.warning },
                preferredSourceId = "existing-source",
                clearProviderData = true,
            ),
            cacheMaintenanceRepository = cache,
            providerMediaSourceRepository = mediaSources,
        )

        assertEquals(listOf("prepare", "tls", "validate", "clear-provider-data", "upsert"), calls)
        assertEquals("source_fake", session.sourceId)
        assertEquals("prepared-token", session.connection.token)
        assertEquals("warning", session.smartPlaylistAuthWarning)
        assertEquals(ConnectionValidation(serverVersion = "1.0", apiVersion = "1.16"), session.validation)
        assertEquals("fake-provider", mediaSources.upsertedProviderId)
        assertEquals("fake-cache", mediaSources.upsertedCacheNamespace)
        assertEquals("existing-source", mediaSources.preferredSourceId)
    }

    @Test
    fun lifecycleSkipsCacheClearWhenNotRequested() = runTest {
        val calls = mutableListOf<String>()

        openProviderConnectionSession(
            request = ProviderConnectionLifecycleRequest(
                connection = FakeConnection("https://server", "user"),
                prepareConnection = { FakePreparedConnection(it, warning = null) },
                preparedConnection = { it.connection },
                provider = { connection -> FakeProvider(connection, calls) },
                mediaSourceConnection = { connection ->
                    ProviderMediaSourceConnection(
                        displayName = "Server",
                        baseUrl = connection.baseUrl,
                        username = connection.username,
                        token = connection.token,
                        salt = "salt",
                    )
                },
                clearProviderData = false,
            ),
            cacheMaintenanceRepository = FakeCacheMaintenanceRepository(calls),
            providerMediaSourceRepository = FakeProviderMediaSourceRepository(calls),
        )

        assertEquals(listOf("validate", "upsert"), calls)
    }

    @Test
    fun connectionFailureKeepsAPlainProviderMessageOrReportsUnknown() {
        assertEquals(ConnectionFailure.ProviderMessage("No route"), connectionFailure(IllegalStateException("No route")))
        assertEquals(ConnectionFailure.Unknown, connectionFailure(IllegalStateException()))
        assertEquals(ConnectionFailure.Timeout, connectionFailure(IllegalStateException("Request timed out")))
        assertEquals(ConnectionFailure.UnresolvedHost, connectionFailure(IllegalStateException("Unable to resolve host")))
    }

    @Test
    fun connectionFailureSanitizesNativeNetworkFailures() {
        val tlsFailure = IllegalStateException(
            "Exception in http request: Error Domain=NSURLErrorDomain Code=-1200 " +
                "UserInfo={NSErrorFailingURLKey=https://server/rest/ping.view?u=user&t=secret}",
        )
        assertEquals(ConnectionFailure.CertificateVerification, connectionFailure(tlsFailure))

        val unexpectedNativeFailure = IllegalStateException(
            "Error UserInfo={NSErrorFailingURLKey=https://server/path?token=secret}",
        )
        assertEquals(ConnectionFailure.Unknown, connectionFailure(unexpectedNativeFailure))
    }

    @Test
    fun onlyReachabilityFailuresAllowSavedSessionsToRestoreOffline() {
        assertTrue(connectionFailureAllowsOfflineRestoration(IllegalStateException("Failed to connect to host")))
        assertTrue(connectionFailureAllowsOfflineRestoration(IllegalStateException("Request timed out")))
        assertTrue(connectionFailureAllowsOfflineRestoration(IllegalStateException("UnknownHostException")))
        assertTrue(connectionFailureAllowsOfflineRestoration(IllegalStateException("Could not connect to the music server.")))
        assertFalse(connectionFailureAllowsOfflineRestoration(IllegalStateException("HTTP 401")))
        assertFalse(connectionFailureAllowsOfflineRestoration(IllegalStateException("Check the username and password")))
        assertFalse(connectionFailureAllowsOfflineRestoration(IllegalStateException("TLS certificate verification failed")))
    }

    @Test
    fun aTemporaryServerFailureDuringLoginIsAnOutageNotARejectedAccount() {
        // Jellyfin wraps every login failure, including an outage, as "authentication failed".
        for (status in listOf(408, 425, 429, 500, 502, 503, 504)) {
            assertTrue(connectionFailureAllowsOfflineRestoration(
                IllegalStateException("Jellyfin authentication failed (HTTP $status)")), "HTTP $status")
        }
        assertTrue(connectionFailureAllowsOfflineRestoration(
            IllegalStateException("Login failed", IllegalStateException("Server returned HTTP 503 Service Unavailable"))))
        for (status in listOf(401, 403)) {
            assertFalse(connectionFailureAllowsOfflineRestoration(
                IllegalStateException("Jellyfin authentication failed (HTTP $status)")), "HTTP $status")
        }
        assertFalse(connectionFailureAllowsOfflineRestoration(IllegalStateException("Jellyfin authentication failed")),
            "Without a transient status, an authentication failure is still a rejection")
    }

    private data class FakeConnection(
        val baseUrl: String,
        val username: String,
        val token: String = "token",
    )

    private data class FakePreparedConnection(
        val connection: FakeConnection,
        val warning: String?,
    )

    private class FakeProvider(
        private val connection: FakeConnection,
        private val calls: MutableList<String>,
    ) : MediaProvider {
        override val id: ProviderId = ProviderId("fake-provider")
        override val displayName: String = connection.baseUrl
        override val capabilities: ProviderCapabilities = ProviderCapabilities(
            supportsStreamingTranscode = false,
            supportsDownloadTranscode = false,
            supportsArtistRadio = false,
            supportsAlbumRadio = false,
            supportsTrackRadio = false,
        )
        override val cacheNamespace: String = "fake-cache"

        override suspend fun validateConnection(): ConnectionValidation {
            calls += "validate"
            return ConnectionValidation(serverVersion = "1.0", apiVersion = "1.16")
        }

        override suspend fun recentlyAddedAlbums(limit: Int): List<Album> = emptyList()
        override suspend fun album(albumId: AlbumId): AlbumDetails =
            AlbumDetails(Album(albumId, "Album", "Artist", null, null), emptyList())
        override suspend fun artist(artistId: ArtistId): ArtistDetails =
            ArtistDetails(Artist(artistId, "Artist"), emptyList())
        override suspend fun artists(limit: Int): List<Artist> = emptyList()
        override suspend fun tracks(limit: Int): List<Track> = emptyList()
        override suspend fun search(query: String, limit: Int): MediaSearchResults = MediaSearchResults()
        override suspend fun streamUrl(request: StreamRequest): String = "stream"
        override fun coverArtUrl(coverArtId: String): String = coverArtId
    }

    private class FakeProviderMediaSourceRepository(
        private val calls: MutableList<String>,
    ) : ProviderMediaSourceRepository {
        var upsertedProviderId: String? = null
        var upsertedCacheNamespace: String? = null
        var preferredSourceId: String? = null

        override fun upsertProviderMediaSource(connection: ProviderMediaSourceConnection, cacheNamespace: String,
            providerId: String, preferredSourceId: String?): MediaSourceIdentity = error("Unused")
        override suspend fun saveProviderMediaSource(
            connection: ProviderMediaSourceConnection,
            cacheNamespace: String,
            providerId: String,
            preferredSourceId: String?,
        ): MediaSourceIdentity {
            calls += "upsert"
            upsertedProviderId = providerId
            upsertedCacheNamespace = cacheNamespace
            this.preferredSourceId = preferredSourceId
            return MediaSourceIdentity(
                id = "source_fake",
                cacheNamespace = cacheNamespace,
                displayName = connection.displayName,
            )
        }
    }

    private class FakeCacheMaintenanceRepository(
        private val calls: MutableList<String>,
    ) : CacheMaintenanceRepository<Unit> {
        override suspend fun clearProviderData() {
            calls += "clear-provider-data"
        }

        override suspend fun clearCacheData() = Unit
        override suspend fun clearDownloadData() = Unit
        override suspend fun clearAll() = Unit
        override fun stats() = Unit
    }
}
