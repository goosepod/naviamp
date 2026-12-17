package app.naviamp.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class, ExperimentalMaterial3Api::class)
class NaviampPullToRefreshTest {
    @Test
    fun onlyAHeldPointerMayPullPastTheTop() {
        assertTrue(naviampScrollMayPull(pointerHeld = true, NestedScrollSource.UserInput, overscrollY = 40f))
        assertFalse(naviampScrollMayPull(pointerHeld = false, NestedScrollSource.UserInput, overscrollY = 40f))
        assertTrue(naviampScrollMayPull(pointerHeld = false, NestedScrollSource.UserInput, overscrollY = -40f))
        assertTrue(naviampScrollMayPull(pointerHeld = false, NestedScrollSource.SideEffect, overscrollY = 40f))
        assertEquals(Offset(0f, 40f), HeldPointerPullGuard().onPostScroll(Offset.Zero, Offset(0f, 40f), NestedScrollSource.UserInput))
    }

    /** #826: wheeling back up to the top of a list after a refresh left the arrow on screen. */
    @Test
    fun wheelingPastTheTopAfterARefreshLeavesNoArrow() = runComposeUiTest {
        lateinit var state: PullToRefreshState
        var refreshing by mutableStateOf(false)
        var refreshes by mutableIntStateOf(0)
        setContent {
            state = rememberPullToRefreshState()
            NaviampPullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = { refreshes++ },
                modifier = Modifier.size(300.dp, 400.dp).testTag("refresh"),
                state = state,
            ) {
                LazyColumn(Modifier.fillMaxSize(), rememberLazyListState()) {
                    items(60) { Text("Album $it", Modifier.size(300.dp, 48.dp)) }
                }
            }
        }
        refreshing = true
        waitForIdle()
        refreshing = false
        waitForIdle()

        onNodeWithTag("refresh").performMouseInput { scroll(600f) }
        waitForIdle()
        onNodeWithTag("refresh").performMouseInput { repeat(6) { scroll(-400f) } }
        waitForIdle()

        assertEquals(0f, state.distanceFraction, "no pull is left behind at the top")
        assertEquals(0, refreshes)
    }

    @Test
    fun aFingerStillPullsToRefresh() = runComposeUiTest {
        lateinit var state: PullToRefreshState
        var refreshes by mutableIntStateOf(0)
        setContent {
            state = rememberPullToRefreshState()
            NaviampPullToRefreshBox(
                isRefreshing = false,
                onRefresh = { refreshes++ },
                modifier = Modifier.size(300.dp, 400.dp).testTag("refresh"),
                state = state,
            ) {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(60) { Text("Album $it", Modifier.size(300.dp, 48.dp)) }
                }
            }
        }
        onNodeWithTag("refresh").performTouchInput {
            down(topCenter + Offset(0f, 10f))
            repeat(20) { moveBy(Offset(0f, 20f)) }
        }
        waitForIdle()
        assertTrue(state.distanceFraction > 0f, "a held finger shows the pull")
        onNodeWithTag("refresh").performTouchInput { up() }
        waitForIdle()
        assertEquals(1, refreshes)
    }
}
