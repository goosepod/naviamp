package app.naviamp.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp

private const val ArtistLogoShadowAlpha = 0.45f

/**
 * Draws an artist logo exactly as served: fitted inside [maxWidth] × [maxHeight] at its own aspect
 * ratio, with no clip, background, color filter or alpha. A soft dark shadow is drawn behind its
 * bounds for contrast. While the logo loads, or if it fails, [fallback] is shown instead.
 */
@Composable
internal fun NaviampArtistLogo(
    url: String,
    artistName: String,
    maxWidth: Dp,
    maxHeight: Dp,
    modifier: Modifier = Modifier,
    fallback: @Composable () -> Unit,
) {
    val sidePx = with(LocalDensity.current) { naviampCoverArtDecodeSidePx(maxOf(maxWidth, maxHeight).toPx()) }
    var image by remember(url) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url, sidePx) { image = naviampArtworkImage(url, sidePx) }
    val logo = image
    if (logo == null || logo.width <= 0 || logo.height <= 0) {
        fallback()
        return
    }
    Image(
        bitmap = logo,
        contentDescription = artistName,
        contentScale = ContentScale.Fit,
        modifier = modifier
            .sizeIn(maxWidth = maxWidth, maxHeight = maxHeight)
            .aspectRatio(logo.width.toFloat() / logo.height)
            .drawBehind {
                // A separate draw under the logo; the logo's own pixels are never touched. A circle
                // stretched into an ellipse fades fully to transparent at its edge, so the shadow
                // has no visible boundary.
                val radius = size.height
                if (radius > 0f) {
                    scale(scaleX = size.width * 0.75f / radius, scaleY = 1f, pivot = center) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(Color.Black.copy(alpha = ArtistLogoShadowAlpha), Color.Transparent),
                                center = center,
                                radius = radius,
                            ),
                            radius = radius,
                            center = center,
                        )
                    }
                }
            }
            .testTag("artist-immersive-logo"),
    )
}
