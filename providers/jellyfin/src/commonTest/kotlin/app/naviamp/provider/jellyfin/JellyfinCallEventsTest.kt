package app.naviamp.provider.jellyfin

import app.naviamp.domain.diagnostics.NaviampLogLevel
import app.naviamp.domain.diagnostics.NaviampLogRedactor
import app.naviamp.domain.diagnostics.renderNaviampLogLine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JellyfinCallEventsTest {
    private val user = "0f0f0f0f0f0f0f0f0f0f0f0f0f0f0f0f"
    private val item = "5d5d5d5d5d5d5d5d5d5d5d5d5d5d5d5d"

    private fun render(url: String, status: Int? = 200, failure: Throwable? = null) =
        renderNaviampLogLine(jellyfinCallEvent(url, "GET", status, durationMs = 7, failure = failure), 0, NaviampLogRedactor())

    @Test
    fun keepsEndpointAndItemIdButNeverUserIdOrCredentials() {
        val line = render("https://jf.home.lan/jellyfin/Users/$user/Items/$item?ApiKey=k3y&deviceId=dev1&api_key=k4")
        assertTrue(line.contains("provider.call provider=Jellyfin method=GET endpoint=Users id=$item status=200 ms=7 ok=true"), line)
        listOf("jf.home.lan", user, "k3y", "dev1", "k4", "jellyfin/").forEach { assertFalse(line.contains(it), "leaked $it: $line") }
    }

    @Test
    fun guidShapedIdsAreRecognized() {
        val guid = "3f2504e0-4f89-11d3-9a0c-0305e82c3301"
        val line = render("https://h/Audio/$guid/universal?UserId=$user")
        assertTrue(line.contains("endpoint=Audio id=$guid"), line)
        assertFalse(line.contains(user), line)
    }

    @Test
    fun unknownEndpointIsOther() {
        assertTrue(render("https://h/Branding/Configuration").contains("endpoint=other"))
    }

    @Test
    fun failuresAreWarningsWithCodeAndNoMessage() {
        val event = jellyfinCallEvent("https://h/Items/$item", "GET", status = 500, durationMs = 3, failure = IllegalStateException("Token=\"s3cret-token\""))
        assertEquals(NaviampLogLevel.Warn, event.level)
        val line = renderNaviampLogLine(event, 0, NaviampLogRedactor())
        assertTrue(line.contains("status=500"), line)
        assertTrue(line.contains("code=ProviderCallFailed"), line)
        // Not a short hex-like value: a native stack trace's addresses could contain one by chance.
        assertFalse(line.contains("s3cret-token"), line)
    }

    @Test
    fun non2xxStatusWithoutExceptionIsAFailure() {
        assertEquals(NaviampLogLevel.Warn, jellyfinCallEvent("https://h/Items", "GET", 401, 1, null).level)
    }
}
