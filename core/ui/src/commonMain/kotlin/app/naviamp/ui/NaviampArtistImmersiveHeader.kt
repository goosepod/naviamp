package app.naviamp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.naviamp.ui.generated.resources.Res
import app.naviamp.ui.generated.resources.common_back
import org.jetbrains.compose.resources.stringResource

/** The shared reading column pads its content by this much; the immersive hero cancels it. */
internal val ArtistHeroBleed = 12.dp
internal val ArtistHeroMinHeight = 220.dp
internal val ArtistHeroMaxHeight = 420.dp

// On light pages the dark scrim eases into a page-colour wash between these points around the
// hero bottom, so the release count (6 dp down) sits on light without a visible seam.
private val LightWashLead = 40.dp
private val LightWashTail = 4.dp
private const val LightWashSteps = 8

internal fun artistHeroHeight(width: Dp, maxHeight: Dp = ArtistHeroMaxHeight): Dp =
    (width * 9f / 16f).coerceIn(minOf(ArtistHeroMinHeight, maxHeight), maxHeight)

/** Below the hero the backdrop keeps going and fades into the page over this distance. */
internal fun artistBackdropFadeHeight(heroHeight: Dp): Dp = maxOf(heroHeight * 0.8f, 180.dp)

/** Pulls content up over the reading column's top padding so the page starts at the top edge. */
internal fun Modifier.bleedTop(bleed: Dp): Modifier = layout { measurable, constraints ->
    val extra = bleed.roundToPx()
    val placeable = measurable.measure(
        if (constraints.hasBoundedHeight) {
            constraints.copy(minHeight = constraints.minHeight + extra, maxHeight = constraints.maxHeight + extra)
        } else {
            constraints
        },
    )
    val height = if (constraints.hasBoundedHeight) placeable.height - extra else placeable.height
    layout(placeable.width, height.coerceAtLeast(0)) { placeable.place(0, -extra) }
}

/** Logos take at most 70% of the hero width and 96 dp of height, or 128 dp on wide heroes. */
internal fun artistLogoMaxWidth(heroWidth: Dp): Dp = heroWidth * 0.7f
internal fun artistLogoMaxHeight(heroWidth: Dp): Dp = if (heroWidth >= 600.dp) 128.dp else 96.dp

/** The name or logo sits this far above the hero bottom; the logo shadow fades out within it. */
private val ArtistHeroNameBottomInset = 16.dp
private val ArtistHeroNameInset = 16.dp

/** Widens content by [bleed] on each side so it reaches the edges of the padded reading column. */
internal fun Modifier.bleedHorizontally(bleed: Dp): Modifier = layout { measurable, constraints ->
    val extra = bleed.roundToPx() * 2
    val width = constraints.maxWidth + extra
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra / 2, 0) }
}

/**
 * The Immersive artist page header: a static, full-bleed backdrop under a dark scrim with the artist
 * logo, or the name when there is no logo, over it. Nothing here moves with scrolling.
 */
@Composable
internal fun NaviampArtistImmersiveHeader(
    colors: NaviampColors,
    title: String,
    artwork: SharedArtistArtworkUi,
    onBack: () -> Unit,
    onOpenImage: () -> Unit,
    modifier: Modifier = Modifier,
    showLogo: Boolean = true,
    displayedBackdropUrl: String? = null,
    onBackdropLoaded: (String?) -> Unit = {},
    // TV caps the hero lower so its actions stay on screen, lines the name and content up with its
    // wider page padding, and leaves Back to the remote.
    heroMaxHeight: Dp = ArtistHeroMaxHeight,
    nameInset: Dp = ArtistHeroNameInset,
    contentInset: Dp = ArtistHeroBleed,
    showBackButton: Boolean = true,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val heroWidth = maxWidth
        val heroHeight = artistHeroHeight(heroWidth, heroMaxHeight)
        val backdropHeight = heroHeight + artistBackdropFadeHeight(heroHeight)
        val heroFraction = heroHeight / backdropHeight
        // Like filled Now Playing artwork: a black scrim keeps white logos and names legible in
        // both themes, and the whole backdrop then fades out so the page shows through below.
        val lightPage = colors.background.luminance() > 0.5f
        val scrim = remember(heroFraction, lightPage, colors.background) {
            if (lightPage) {
                // Dark text follows the hero on light pages, so just below the name the scrim turns
                // into a wash of the page colour that the fade then carries into the page.
                val darkUntil = (heroHeight - LightWashLead) / backdropHeight
                val washFrom = (heroHeight + LightWashTail) / backdropHeight
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0f),
                    heroFraction * 0.45f to Color.Black.copy(alpha = 0.15f),
                    *easedStops(darkUntil, washFrom, Color.Black.copy(alpha = 0.6f), colors.background.copy(alpha = 0.8f)),
                    1f to colors.background.copy(alpha = 0.8f),
                )
            } else {
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0f),
                    heroFraction * 0.45f to Color.Black.copy(alpha = 0.15f),
                    heroFraction to Color.Black.copy(alpha = 0.6f),
                    1f to Color.Black.copy(alpha = 0.6f),
                )
            }
        }
        val fade = remember(heroFraction) {
            Brush.verticalGradient(
                0f to Color.Black,
                heroFraction to Color.Black.copy(alpha = 0.8f),
                heroFraction + (1f - heroFraction) * 0.5f to Color.Black.copy(alpha = 0.3f),
                1f to Color.Transparent,
            )
        }
        Box(Modifier.fillMaxWidth()) {
            // The backdrop takes no layout height: what follows the hero sits over its fade.
            Box(
                Modifier
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        layout(placeable.width, 0) { placeable.place(0, 0) }
                    }
                    .fillMaxWidth()
                    .height(backdropHeight)
                    .clipToBounds()
                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                    .drawWithContent {
                        drawContent()
                        drawRect(fade, blendMode = BlendMode.DstIn)
                    }
                    .testTag("artist-immersive-backdrop"),
            ) {
                NaviampCoverArt(
                    url = artwork.backdropUrl,
                    colors = colors,
                    size = maxOf(heroWidth, backdropHeight),
                    cornerRadius = 0.dp,
                    modifier = Modifier.matchParentSize(),
                    fallbackUrl = artwork.backdropFallbackUrl,
                    mediaKind = SharedMediaItemKind.ArtistBackdrop,
                    diagnosticLabel = title,
                    onImageLoaded = onBackdropLoaded,
                )
                Box(Modifier.matchParentSize().background(scrim))
            }
            Column(Modifier.fillMaxWidth()) {
                ArtistHero(
                    heroHeight, heroWidth, title, artwork, showLogo, displayedBackdropUrl != null, onBack, onOpenImage,
                    nameInset, showBackButton,
                )
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth().padding(start = contentInset, end = contentInset, top = 6.dp),
                    content = content,
                )
            }
        }
    }
}

/** Colour stops from [start] to [end] along a smoothstep curve, so the change has no hard edge. */
private fun easedStops(from: Float, to: Float, start: Color, end: Color): Array<Pair<Float, Color>> =
    Array(LightWashSteps + 1) { step ->
        val t = step.toFloat() / LightWashSteps
        val eased = t * t * (3f - 2f * t)
        (from + (to - from) * t) to androidx.compose.ui.graphics.lerp(start, end, eased)
    }

@Composable
private fun ArtistHero(
    heroHeight: Dp,
    heroWidth: Dp,
    title: String,
    artwork: SharedArtistArtworkUi,
    showLogo: Boolean,
    canOpenImage: Boolean,
    onBack: () -> Unit,
    onOpenImage: () -> Unit,
    nameInset: Dp,
    showBackButton: Boolean,
) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(heroHeight)
                // The backdrop never takes focus, so clicking it or returning from the enlarged
                // image never outlines it. It stays clickable, and screen readers keep the action.
                .focusProperties { canFocus = false }
                // Only a backdrop that actually decoded can be enlarged; a placeholder opens nothing.
                // The full-bleed backdrop stays clickable but draws no hover or press overlay over it.
                .clickable(
                    interactionSource = null,
                    indication = null,
                    enabled = canOpenImage,
                    onClick = onOpenImage,
                )
                .testTag("artist-immersive-hero"),
        ) {
            if (showBackButton) Box(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .size(36.dp)
                    .background(Color.Black.copy(alpha = 0.35f), CircleShape),
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                    Icon(
                        NaviampIcons.Back,
                        contentDescription = stringResource(Res.string.common_back),
                        tint = Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            val nameModifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = nameInset, end = nameInset, bottom = ArtistHeroNameBottomInset)
            val logoUrl = artwork.logoUrl?.takeIf { showLogo }
            if (logoUrl == null) {
                ArtistHeroName(title, nameModifier)
            } else {
                NaviampArtistLogo(
                    url = logoUrl,
                    artistName = title,
                    maxWidth = artistLogoMaxWidth(heroWidth),
                    maxHeight = artistLogoMaxHeight(heroWidth),
                    modifier = nameModifier,
                    shadowReachBelow = ArtistHeroNameBottomInset,
                    fallback = { ArtistHeroName(title, nameModifier) },
                )
            }
        }
}

@Composable
private fun ArtistHeroName(title: String, modifier: Modifier) {
    Text(
        naviampMediaText(title),
        color = Color.White,
        fontSize = 34.sp,
        lineHeight = 40.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        // Merge into the theme style so the name keeps the font chosen in Settings.
        style = LocalTextStyle.current.merge(TextStyle(shadow = Shadow(Color.Black.copy(alpha = 0.6f), blurRadius = 8f))),
        modifier = modifier.testTag("artist-immersive-name"),
    )
}
