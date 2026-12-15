package app.naviamp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

/**
 * Pull to refresh that only a held pointer (a finger, or a pressed mouse or pen) can pull.
 *
 * Material releases a pull when the gesture ends in a fling. A mouse wheel or keyboard scroll past
 * the top never flings, so a pull it started never settled and left the arrow on screen until the
 * page was left (#826). Scrolling past the top without a held pointer is absorbed here instead.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NaviampPullToRefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    state: PullToRefreshState = rememberPullToRefreshState(),
    indicator: @Composable BoxScope.() -> Unit = {
        PullToRefreshDefaults.Indicator(
            state = state,
            isRefreshing = isRefreshing,
            modifier = Modifier.align(Alignment.TopCenter),
        )
    },
    content: @Composable BoxScope.() -> Unit,
) {
    val guard = remember { HeldPointerPullGuard() }
    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier,
        state = state,
        indicator = indicator,
    ) {
        Box(
            modifier = Modifier
                .pointerInput(guard) {
                    awaitPointerEventScope {
                        while (true) {
                            // Initial pass: known before the list turns this event into a scroll.
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            guard.held = event.changes.any { it.pressed }
                        }
                    }
                }
                .nestedScroll(guard),
            propagateMinConstraints = true,
        ) {
            content()
        }
    }
}

/** Keeps leftover downward scroll from reaching the pull unless a pointer is held down. */
internal class HeldPointerPullGuard : NestedScrollConnection {
    var held: Boolean = false

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        if (naviampScrollMayPull(held, source, available.y)) Offset.Zero else Offset(0f, available.y)
}

/** Only user scrolling from a held pointer may pull; positive [overscrollY] is past the top. */
internal fun naviampScrollMayPull(pointerHeld: Boolean, source: NestedScrollSource, overscrollY: Float): Boolean =
    overscrollY <= 0f || source != NestedScrollSource.UserInput || pointerHeld
