package app.naviamp.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import app.naviamp.domain.network.OfflineSessionGate
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class NaviampCoverArtContinuityTest {
    @Test fun changingDecodeSizeDoesNotBlankAnAlreadyDisplayedCover() = runDesktopComposeUiTest(180, 180) {
        val size = mutableStateOf(96.dp)
        val gate = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        val bytes = assertNotNull(jvmGeneratedCoverArtBytes("naviamp-radio-tile://cover?label=A&from=AA2244&to=AA2244"))
        resetNaviampCoverArtCache()
        setJvmPlatformCoverArtByteLoader {
            if (calls.incrementAndGet() > 1) gate.await()
            bytes
        }
        try {
            setContent { NaviampCoverArt("https://art.invalid/cover", NaviampColors.Dark, size.value, 0.dp, mediaKind = SharedMediaItemKind.Album) }
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("cover-art-image", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            mainClock.advanceTimeBy(300)
            val before = onRoot().captureToImage().toPixelMap()[20, 20]
            runOnIdle { size.value = 160.dp }
            waitUntil(timeoutMillis = 5_000) { calls.get() > 1 }
            mainClock.advanceTimeBy(500)
            onNodeWithTag("cover-art-image", useUnmergedTree = true).assertExists()
            val during = onRoot().captureToImage().toPixelMap()[20, 20]
            assertEquals(before, during)
        } finally {
            gate.complete(Unit)
            resetJvmPlatformCoverArtByteLoader()
            resetNaviampCoverArtCache()
        }
    }

    @Test fun aCoverThatStaysOnScreenLoadsOnceTheSessionIsBackOnline() = runDesktopComposeUiTest(180, 180) {
        val bytes = assertNotNull(jvmGeneratedCoverArtBytes("naviamp-radio-tile://cover?label=A&from=AA2244&to=AA2244"))
        val blocked = AtomicInteger()
        var palette: NaviampPlayerColors? = null
        resetNaviampCoverArtCache()
        OfflineSessionGate.offline = true
        setJvmPlatformCoverArtByteLoader {
            if (OfflineSessionGate.offline) {
                blocked.incrementAndGet()
                error("Artwork is not fetched while offline.")
            }
            bytes
        }
        try {
            setContent {
                NaviampCoverArt("https://art.invalid/mini", NaviampColors.Dark, 96.dp, 0.dp, mediaKind = SharedMediaItemKind.Album)
                palette = rememberNaviampCoverArtPlayerColors("https://art.invalid/mini", NaviampColors.Dark)
            }
            waitUntil(timeoutMillis = 5_000) { blocked.get() >= 2 }
            waitForIdle()
            onNodeWithTag("cover-art-image", useUnmergedTree = true).assertDoesNotExist()
            assertEquals(NaviampPlayerColors.fallback(NaviampColors.Dark), palette)

            OfflineSessionGate.offline = false

            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("cover-art-image", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            waitUntil(timeoutMillis = 5_000) { palette != NaviampPlayerColors.fallback(NaviampColors.Dark) }
        } finally {
            OfflineSessionGate.offline = false
            resetJvmPlatformCoverArtByteLoader()
            resetNaviampCoverArtCache()
        }
    }
}
