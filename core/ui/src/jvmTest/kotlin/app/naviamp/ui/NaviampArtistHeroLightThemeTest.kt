package app.naviamp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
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
import kotlin.math.roundToInt
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue

/** On light pages the hero must blend into the page: no seam under it, and no logo shadow below it. */
@OptIn(ExperimentalTestApi::class)
class NaviampArtistHeroLightThemeTest {
    private val flatBackdrop = run {
        val image = BufferedImage(1600, 900, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        g.color = Color(0x808080)
        g.fillRect(0, 0, 1600, 900)
        g.dispose()
        ByteArrayOutputStream().use { ImageIO.write(image, "png", it); it.toByteArray() }
    }
    private val tallLogo = logoPng(java.awt.Rectangle(100, 40, 400, 200))

    @BeforeTest fun bindLoader() {
        resetNaviampCoverArtCache()
        setJvmPlatformCoverArtByteLoader { url ->
            when (url) {
                "backdrop://flat" -> flatBackdrop
                "logo://tall" -> tallLogo
                else -> ByteArray(0)
            }
        }
    }

    @AfterTest fun unbindLoader() {
        resetJvmPlatformCoverArtByteLoader()
        resetNaviampCoverArtCache()
    }

    private fun ComposeUiTest.showArtist(logoUrl: String?) {
        setContent {
            Box(Modifier.fillMaxSize()) {
                NaviampArtistDetailContent(
                    colors = NaviampColors.Light,
                    screen = NaviampArtistDetailScreenUi(
                        detail = SharedArtistDetailUi(
                            artist = SharedMediaItemUi("artist", "The Example Band", ""),
                            albums = listOf(SharedMediaItemUi("album", "First Album", "The Example Band")),
                            artwork = SharedArtistArtworkUi(logoUrl = logoUrl, backdropUrl = "backdrop://flat"),
                        ),
                    ),
                    albumCollectionLayout = AlbumCollectionLayout.List,
                    albumSortOrder = AlbumSortOrder.Title,
                    groupAlbumsByReleaseType = true,
                    actions = NaviampArtistDetailActions({}, {}, {}, {}),
                    artistPage = ArtistPageDisplaySettings(style = ArtistPageStyle.Immersive),
                )
            }
        }
        if (logoUrl != null) {
            waitUntil(timeoutMillis = 5_000) {
                onAllNodesWithTag("artist-immersive-logo", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
            }
        }
        waitForIdle()
        Thread.sleep(300)
        waitForIdle()
    }

    private fun ComposeUiTest.heroBottom(): Float {
        val hero = onNodeWithTag("artist-immersive-hero").fetchSemanticsNode()
        return hero.positionInRoot.y + hero.size.height
    }

    private fun Int.luminance(): Int = Color(this).let { (it.red * 299 + it.green * 587 + it.blue * 114) / 1000 }

    @Test fun darkHeroEasesIntoTheLightPageWithoutASeam() = runDesktopComposeUiTest(800, 900) {
        showArtist(logoUrl = null)
        val bottom = heroBottom()
        val dp = density.density
        val screen = onRoot().captureToImage().toAwtImage()
        // A column on the right, clear of the name, the release count and the action row.
        val x = screen.width - 4
        val rows = ((bottom - 48 * dp).roundToInt()..(bottom + 8 * dp).roundToInt()).map { screen.getRGB(x, it).luminance() }
        val total = rows.last() - rows.first()
        assertTrue(total >= 100, "the hero should still go from dark to light here: $rows")
        // Distance the luminance takes to go from 10% to 90% of the way; the old seam did it in about 13 dp.
        val start = rows.indexOfFirst { it - rows.first() >= total * 0.1 }
        val end = rows.indexOfFirst { it - rows.first() >= total * 0.9 }
        assertTrue(end - start >= 20 * dp, "the change is too abrupt: ${end - start} px in $rows")
    }

    @Test fun logoShadowStaysInsideTheHero() = runDesktopComposeUiTest(800, 900) {
        showArtist(logoUrl = "logo://tall")
        val bottom = heroBottom()
        val logo = onNodeWithTag("artist-immersive-logo", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val screen = onRoot().captureToImage().toAwtImage()
        // Just under the hero, below the logo's centre and far to its right must look the same.
        val y = (bottom + 2 * density.density).roundToInt()
        val underLogo = Color(screen.getRGB(logo.center.x.roundToInt(), y))
        val clear = Color(screen.getRGB(screen.width - 4, y))
        val difference = maxOf(abs(underLogo.red - clear.red), abs(underLogo.green - clear.green), abs(underLogo.blue - clear.blue))
        assertTrue(difference <= 3, "the logo shadow reaches below the hero: $underLogo under the logo, $clear elsewhere")
    }
}
