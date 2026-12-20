package app.naviamp.provider.navidrome.v1

import app.naviamp.domain.AlbumId
import app.naviamp.domain.TrackId
import app.naviamp.provider.navidrome.NavidromeConnection
import app.naviamp.provider.navidrome.NavidromeProvider
import app.naviamp.provider.navidrome.NavidromeTlsSettings
import app.naviamp.provider.navidrome.createDefaultNavidromeHttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Opt-in acceptance against the disposable API v1 test server (docs/testing/navidrome-api-v1.md).
 * Does nothing, and contacts no server, unless NAVIAMP_API_V1_TEST_URL is set.
 */
class NavidromeApiV1LiveTest {
    private class Target(val url: String, val user: String, val password: String)

    private fun target(): Target? {
        val url = System.getenv("NAVIAMP_API_V1_TEST_URL")?.takeIf { it.isNotBlank() } ?: return null
        return Target(
            url,
            checkNotNull(System.getenv("NAVIAMP_API_V1_TEST_USER")) { "NAVIAMP_API_V1_TEST_USER is not set" },
            checkNotNull(System.getenv("NAVIAMP_API_V1_TEST_PASSWORD")) { "NAVIAMP_API_V1_TEST_PASSWORD is not set" },
        )
    }

    private fun session(target: Target, client: NavidromeApiV1Client) = NavidromeApiV1Session(
        client = client,
        username = target.user,
        passwordProvider = { target.password },
        clientVersion = "live-test",
        grantName = "Naviamp live test",
    )

    @Test
    fun discoveryLoginAndPagingAgainstTestServer() = runBlocking {
        val target = target()
        assumeTrue("API v1 test server is not configured", target != null)
        target!!
        val http = createDefaultNavidromeHttpClient(NavidromeTlsSettings())
        val client = NavidromeApiV1Client(target.url, http)
        assertTrue(client.server().supportsPasswordLogin, "Server must offer password login")

        val session = session(target, client)
        try {
            val limit = 25
            val page = ApiV1PageRequest(limit = limit)
            session.call { secret -> assertTrue("core" in capabilities(secret).modules, "capabilities must contain core") }
            val tracks = session.call { tracks(it, page) }
            val releases = session.call { releases(it, page) }
            val artists = session.call { artists(it, page) }
            val genres = session.call { genres(it, page) }
            assertTrue(tracks.items.size <= limit && tracks.items.all { it.id.isNotBlank() })
            assertTrue(releases.items.size <= limit && releases.items.all { it.id.isNotBlank() })
            assertTrue(artists.items.size <= limit && artists.items.all { it.id.isNotBlank() })
            assertTrue(genres.items.size <= limit && genres.items.all { it.id.isNotBlank() })
            assertTrue(session.secret != null)
        } finally {
            session.signOut()
        }
        assertNull(session.secret)
    }

    /** Records whether v1 IDs are accepted by the Subsonic API. Asserts nothing about the counts. */
    @Test
    fun idCompatibilityProbe() = runBlocking {
        val target = target()
        assumeTrue("API v1 test server is not configured", target != null)
        target!!
        val connection = NavidromeConnection.fromPassword(
            baseUrl = target.url, username = target.user, password = target.password,
        )
        val http = createDefaultNavidromeHttpClient(connection.tlsSettings)
        val subsonic = NavidromeProvider(connection, http)
        val client = NavidromeApiV1Client(target.url, http)
        val session = session(target, client)
        val page = ApiV1PageRequest(limit = 20, total = false)
        try {
            val tracks = session.call { tracks(it, page) }.items
            val releases = session.call { releases(it, page) }.items

            val matched = tracks.count { track ->
                try {
                    subsonic.track(TrackId(track.id))?.title == track.title
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    false
                }
            }
            val releasesMatched = releases.count { release ->
                try {
                    subsonic.album(AlbumId(release.id)).album.title == release.name
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    false
                }
            }
            val line = if (tracks.isEmpty() || releases.isEmpty()) {
                "ID_PROBE EMPTY tracks=${tracks.size} releases=${releases.size}"
            } else {
                "ID_PROBE matched=$matched/${tracks.size} releasesMatched=$releasesMatched/${releases.size}"
            }
            println(line)
            System.err.println(line)
            assertTrue(tracks.size <= 20)
        } finally {
            session.signOut()
        }
    }
}
