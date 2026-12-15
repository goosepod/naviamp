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
import androidx.compose.ui.test.onRoot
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
    // Two white blocks with a transparent gap between them; visible pixels span 100..699 × 80..229.
    private val wordmark = logoPng(java.awt.Rectangle(100, 80, 250, 150), java.awt.Rectangle(450, 80, 250, 150))
    // Small marks at the corners of the same visible span, so the logo box matches the wordmark's.
    private val corners = logoPng(java.awt.Rectangle(100, 80, 8, 8), java.awt.Rectangle(692, 222, 8, 8))
    // A small logo in the upper right of its frame, the way padded logo uploads often look.
    private val offCenter = logoPng(java.awt.Rectangle(500, 40, 200, 100))
    private val blank = logoPng()

    @BeforeTest fun bindLoader() {
        resetNaviampCoverArtCache()
        setJvmPlatformCoverArtByteLoader { url ->
            when (url) {
                "logo://wordmark" -> wordmark
                "logo://corners" -> corners
                "logo://off-center" -> offCenter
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
        artwork.value = artwork.value.copy(logoUrl = "logo://corners")
        showArtist()
        awaitLogo()
        settle()
        val beneath = onNodeWithTag("artist-immersive-logo", useUnmergedTree = true).captureToImage().toAwtImage()

        runOnIdle { artwork.value = artwork.value.copy(logoUrl = "logo://wordmark") }
        awaitLogo()
        settle()
        val drawn = onNodeWithTag("artist-immersive-logo", useUnmergedTree = true).captureToImage().toAwtImage()

        assertEquals(beneath.width, drawn.width)
        val block = Color(drawn.getRGB(drawn.width * 125 / 600, drawn.height / 2))
        assertEquals(Color.WHITE, Color(block.red, block.green, block.blue), "wordmark pixel is $block")
        // The transparent gap between the blocks shows exactly what is beneath the logo.
        val x = drawn.width / 2
        val y = drawn.height / 2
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
                val heroWidth = onNodeWithTag("artist-immersive-hero").fetchSemanticsNode().size.width / density.density
                val node = onNodeWithTag("artist-immersive-logo", useUnmergedTree = true).fetchSemanticsNode()
                val w = node.size.width / density.density
                val h = node.size.height / density.density
                assertTrue(w <= heroWidth * 0.7f + 0.5f, "$width: logo is $w wide in a $heroWidth hero")
                assertTrue(h <= maxHeight + 0.5f, "$width: logo is $h tall")
                assertTrue(abs(w / h - 4f) <= 4f * 0.02f, "$width: aspect ${w / h} is not the visible 600 × 150")
            }
        }
    }

    @Test fun visibleLogoSitsAtTheBottomStartOfTheHero() = runDesktopComposeUiTest(400, 900) {
        artwork.value = artwork.value.copy(logoUrl = "logo://off-center")
        showArtist()
        awaitLogo()
        settle()

        // The hero is laid out wider than this window and centred, so measure its real, unclipped box.
        val heroNode = onNodeWithTag("artist-immersive-hero").fetchSemanticsNode()
        val heroLeft = heroNode.positionInRoot.x
        val heroBottom = heroNode.positionInRoot.y + heroNode.size.height
        val logo = onNodeWithTag("artist-immersive-logo", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val inset = 16 * density.density
        assertTrue(abs(logo.left - (heroLeft + inset)) <= 1f, "logo starts at ${logo.left}, hero at $heroLeft")
        assertTrue(abs(logo.bottom - (heroBottom - inset)) <= 1f, "logo ends at ${logo.bottom}, hero at $heroBottom")
        assertTrue(abs(logo.width / logo.height - 2f) <= 0.05f, "box ${logo.width} × ${logo.height} is not the visible 200 × 100")
        val screen = onRoot().captureToImage().toAwtImage()
        val edge = Color(screen.getRGB((logo.left + 3).toInt(), logo.center.y.toInt()))
        // Downscaling softens the edge slightly; the dark backdrop beneath would read far darker.
        assertTrue(minOf(edge.red, edge.green, edge.blue) >= 220, "visible logo does not reach the start edge: $edge")
    }

    @Test fun fullyTransparentLogoKeepsItsWholeFrame() = runDesktopComposeUiTest(400, 900) {
        artwork.value = artwork.value.copy(logoUrl = "logo://blank")
        showArtist()
        awaitLogo()
        val node = onNodeWithTag("artist-immersive-logo", useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(abs(node.size.width.toFloat() / node.size.height - 800f / 310f) <= 0.05f)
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

/** An 800×310 transparent PNG, the size of a fanart.tv HD logo, with pure white [blocks]. */
internal fun logoPng(vararg blocks: java.awt.Rectangle): ByteArray {
    val image = BufferedImage(800, 310, BufferedImage.TYPE_INT_ARGB)
    val g = image.createGraphics()
    g.color = Color.WHITE
    blocks.forEach { g.fill(it) }
    g.dispose()
    return ByteArrayOutputStream().use { ImageIO.write(image, "png", it); it.toByteArray() }
}
