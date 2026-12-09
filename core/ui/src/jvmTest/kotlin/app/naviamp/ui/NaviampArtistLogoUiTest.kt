package app.naviamp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.naviamp.domain.settings.AlbumCollectionLayout
import app.naviamp.domain.settings.AlbumSortOrder
import app.naviamp.domain.settings.ArtistPageDisplaySettings
import app.naviamp.domain.settings.ArtistPageStyle
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class NaviampArtistLogoUiTest {
    private val wordmark = logoPng(drawWordmark = true)
    private val blank = logoPng(drawWordmark = false)

    @BeforeTest fun bindLoader() {
        resetNaviampCoverArtCache()
        setJvmPlatformCoverArtByteLoader { url ->
            when (url) {
                "logo://wordmark" -> wordmark
                "logo://blank" -> blank
                "backdrop://artist" -> previewBackdropPng()
                else -> ByteArray(0)
            }
        }
    }

    @AfterTest fun unbindLoader() {
        resetJvmPlatformCoverArtByteLoader()
        resetNaviampCoverArtCache()
    }

    private val artwork = mutableStateOf(SharedArtistArtworkUi(logoUrl = "logo://wordmark", backdropUrl = "backdrop://artist"))

    private fun ComposeUiTest.showArtist(showLogos: Boolean = true) = setContent {
        Box(Modifier.fillMaxSize()) {
            NaviampArtistDetailContent(
                colors = NaviampColors.Dark,
                screen = NaviampArtistDetailScreenUi(
                    detail = SharedArtistDetailUi(
                        artist = SharedMediaItemUi("artist", "The Example Band", ""),
                        albums = listOf(SharedMediaItemUi("album", "First Album", "The Example Band")),
                        artwork = artwork.value,
                    ),
                ),
                albumCollectionLayout = AlbumCollectionLayout.List,
                albumSortOrder = AlbumSortOrder.Title,
                groupAlbumsByReleaseType = true,
                actions = NaviampArtistDetailActions({}, {}, {}, {}),
                artistPage = ArtistPageDisplaySettings(style = ArtistPageStyle.Immersive, showArtistLogos = showLogos),
            )
        }
    }

    private fun ComposeUiTest.awaitLogo() = waitUntil(timeoutMillis = 5_000) {
        onAllNodesWithTag("artist-immersive-logo", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun ComposeUiTest.settle() {
        waitForIdle()
        Thread.sleep(300)
        waitForIdle()
    }

    @Test fun logoReplacesNameWhenPresent() = runDesktopComposeUiTest(400, 900) {
        showArtist()
        awaitLogo()

        onNodeWithTag("artist-immersive-logo", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertContentDescriptionEquals("The Example Band")
        onNodeWithTag("artist-immersive-name", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun logoPixelsAreDrawnUnmodified() = runDesktopComposeUiTest(400, 900) {
        artwork.value = artwork.value.copy(logoUrl = "logo://blank")
        showArtist()
        awaitLogo()
        settle()
        val beneath = onNodeWithTag("artist-immersive-logo", useUnmergedTree = true).captureToImage().toAwtImage()

        runOnIdle { artwork.value = artwork.value.copy(logoUrl = "logo://wordmark") }
        awaitLogo()
        settle()
        val drawn = onNodeWithTag("artist-immersive-logo", useUnmergedTree = true).captureToImage().toAwtImage()

        assertEquals(beneath.width, drawn.width)
        val center = Color(drawn.getRGB(drawn.width / 2, drawn.height / 2))
        assertEquals(Color.WHITE, Color(center.red, center.green, center.blue), "wordmark pixel is $center")
        val x = (drawn.width * 0.05).toInt()
        val y = (drawn.height * 0.10).toInt()
        val under = Color(beneath.getRGB(x, y))
        val over = Color(drawn.getRGB(x, y))
        assertTrue(
            abs(under.red - over.red) <= 2 && abs(under.green - over.green) <= 2 && abs(under.blue - over.blue) <= 2,
            "transparent logo area changed: $under → $over",
        )
    }

    @Test fun logoIsBoundedAndKeepsAspectRatio() {
        for ((width, maxHeight) in listOf(400 to 96f, 1100 to 128f)) {
            runDesktopComposeUiTest(width, 900) {
                showArtist()
                awaitLogo()
                val node = onNodeWithTag("artist-immersive-logo", useUnmergedTree = true).fetchSemanticsNode()
                val w = node.size.width / density.density
                val h = node.size.height / density.density
                assertTrue(w <= width * 0.7f + 0.5f, "$width: logo is $w wide")
                assertTrue(h <= maxHeight + 0.5f, "$width: logo is $h tall")
                assertTrue(abs(w / h - 800f / 310f) <= 800f / 310f * 0.02f, "$width: aspect ${w / h}")
            }
        }
    }

    @Test fun logoLoadFailureFallsBackToName() = runDesktopComposeUiTest(400, 900) {
        artwork.value = artwork.value.copy(logoUrl = "logo://missing")
        showArtist()
        settle()

        onNodeWithTag("artist-immersive-name", useUnmergedTree = true).assertIsDisplayed()
        onNodeWithTag("artist-immersive-logo", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun logosOffShowsName() = runDesktopComposeUiTest(400, 900) {
        showArtist(showLogos = false)
        settle()

        onNodeWithTag("artist-immersive-name", useUnmergedTree = true).assertIsDisplayed()
        onNodeWithTag("artist-immersive-logo", useUnmergedTree = true).assertDoesNotExist()
    }
}

/** An 800×310 transparent PNG, optionally with a pure white wordmark block in its middle. */
internal fun logoPng(drawWordmark: Boolean): ByteArray {
    val image = BufferedImage(800, 310, BufferedImage.TYPE_INT_ARGB)
    if (drawWordmark) {
        val g = image.createGraphics()
        g.color = Color.WHITE
        g.fillRect(100, 80, 600, 150)
        g.dispose()
    }
    return ByteArrayOutputStream().use { ImageIO.write(image, "png", it); it.toByteArray() }
}
