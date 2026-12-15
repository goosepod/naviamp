package app.naviamp.ui

import app.naviamp.domain.diagnostics.NaviampLog
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NaviampArtworkDiagnosticsTest {
    @AfterTest
    fun cleanUp() = NaviampLog.resetForTest()

    @Test
    fun artworkFailureCarriesTheAlbumTitleButNeverTheUrl() {
        NaviampLog.resetForTest()
        logArtworkDecodeFailure(targetSidePx = 128, title = "(həd) p.e. – Back 2 Base(X)", failure = IllegalStateException("https://h/rest/getCoverArt?u=me"))
        val ring = NaviampLog.ringText()
        assertTrue(ring.contains("artwork.decode.failed"), ring)
        assertTrue(ring.contains("title=\"(həd) p.e. – Back 2 Base(X)\""), ring)
        assertTrue(ring.contains("code=ArtworkDecodeFailed"), ring)
        assertFalse(ring.contains("getCoverArt"), ring)
    }

    @Test
    fun artworkFailureWithoutATitleStillLogs() {
        NaviampLog.resetForTest()
        logArtworkDecodeFailure(targetSidePx = 64, title = null, failure = null)
        assertTrue(NaviampLog.ringText().contains("artwork.decode.failed px=64"), NaviampLog.ringText())
    }
}
