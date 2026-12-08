package app.naviamp.ui

import androidx.compose.ui.unit.Dp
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
