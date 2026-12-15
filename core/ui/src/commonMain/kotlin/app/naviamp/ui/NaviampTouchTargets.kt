package app.naviamp.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp

/** The smallest touch target a control may have, whatever size it is drawn at. */
internal val NaviampMinimumTouchTarget = 48.dp

/**
 * The narrowest a control in a dense, evenly spaced row (such as rating stars or the Now Playing
 * bottom actions) may be. It keeps the full [NaviampMinimumTouchTarget] height.
 */
internal val NaviampCompactTouchTargetWidth = 24.dp

/**
 * The gap between neighbouring controls drawn at [buttonSize] that keeps their expanded
 * [NaviampMinimumTouchTarget] touch areas from overlapping, so each tap reaches the control under it.
 */
internal fun naviampTouchTargetGap(buttonSize: Dp): Dp = (NaviampMinimumTouchTarget - buttonSize).coerceAtLeast(0.dp)

/**
 * A button drawn as a [visualSize] circle whose hit area is exactly [hitArea]. Neighbouring buttons
 * placed edge to edge tile their hit areas without overlapping: a tap inside one's bounds always
 * reaches it, ahead of any neighbour's expanded minimum touch bounds. The press indication stays on
 * the drawn circle.
 */
@Composable
internal fun NaviampCompactHitAreaButton(
    hitArea: DpSize,
    visualSize: Dp,
    /** Read by accessibility services; the drawn content should not repeat it. */
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    background: Color = Color.Transparent,
    content: @Composable BoxScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .requiredSize(hitArea)
            .clickable(interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .requiredSize(visualSize)
                .clip(CircleShape)
                .background(background)
                .indication(interaction, LocalIndication.current),
            content = content,
        )
    }
}

/**
 * Claims touches inside this element's own bounds without handling them, so they keep going to its
 * clickable ancestor (such as a whole row). Use it on non-interactive content drawn right next to
 * small inline links: Compose otherwise gives a touch that lands on plain content to the nearest
 * link within that link's enlarged [NaviampMinimumTouchTarget] area.
 */
internal fun Modifier.naviampPassTouchesToParent(): Modifier = pointerInput(Unit) {}
