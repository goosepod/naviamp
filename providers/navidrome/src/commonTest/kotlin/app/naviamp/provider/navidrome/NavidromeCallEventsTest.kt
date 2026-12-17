package app.naviamp.provider.navidrome

import app.naviamp.domain.diagnostics.NaviampLogLevel
import app.naviamp.domain.diagnostics.NaviampLogRedactor
import app.naviamp.domain.diagnostics.renderNaviampLogLine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NavidromeCallEventsTest {
    private fun render(url: String, success: Boolean = true) =
        renderNaviampLogLine(navidromeCallEvent(url, "GET", success, durationMs = 12), 0, NaviampLogRedactor())

    @Test
    fun subsonicCallKeepsEndpointAndMusicIdOnly() {
        val line = render("https://nd.home.lan:4533/rest/getAlbum.view?u=jb&t=tok&s=salt&id=al-9&c=Naviamp&v=1.16.1&f=json")
        assertTrue(line.contains("provider.call provider=Navidrome method=GET endpoint=getAlbum id=al-9 ms=12 ok=true"), line)
        listOf("nd.home.lan", "jb", "tok", "salt", "Naviamp", "1.16.1", "json").forEach {
            assertFalse(line.contains(it), "leaked $it: $line")
        }
    }

    @Test
    fun everyAllowedIdParameterIsKept() {
        val line = render("https://h/rest/star.view?albumId=a1&artistId=r1&songId=s1&playlistId=p1")
        listOf("id=a1", "id=r1", "id=s1", "id=p1").forEach { assertTrue(line.contains(it), line) }
    }

    @Test
    fun unknownEndpointsAndNonIdParametersAreDropped() {
        val line = render("https://h/rest/getUser.view?username=jb")
        assertTrue(line.contains("endpoint=other"), line)
        assertFalse(line.contains("jb"), line)
    }

    @Test
    fun nativeApiPathsUseTheirFirstSegment() {
        val line = render("https://h/sub/path/api/song?_start=0&title=x")
        assertTrue(line.contains("endpoint=native:song"), line)
        assertFalse(line.contains("sub"), line)
    }

    @Test
    fun failuresAreWarningsWithCodeAndNoMessage() {
        val event = navidromeCallEvent("https://h/rest/stream.view?id=t1", "GET", success = false, durationMs = 5)
        assertEquals(NaviampLogLevel.Warn, event.level)
        val line = renderNaviampLogLine(event, 0, NaviampLogRedactor())
        assertTrue(line.contains("endpoint=stream id=t1"), line)
        assertTrue(line.contains("ok=false code=ProviderCallFailed"), line)
    }

    @Test
    fun suspiciousIdValuesAreDropped() {
        val line = render("https://h/rest/getSong.view?id=me%40mail.com")
        assertFalse(line.contains("mail"), line)
    }
}
