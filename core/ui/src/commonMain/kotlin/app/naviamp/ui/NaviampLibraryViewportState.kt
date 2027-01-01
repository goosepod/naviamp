package app.naviamp.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember

/** Shared Library viewport state retained while detail routes temporarily replace Library. */
@Stable
class NaviampLibraryViewportState internal constructor(
    private val listStates: Map<NaviampLibraryView, LazyListState>,
) {
    private var consumedJumpGeneration: Long? = null
    private val consumedRefreshes = mutableMapOf<NaviampLibraryView, Long>()

    internal fun hasPendingRefresh(view: NaviampLibraryView, generation: Long): Boolean =
        generation != 0L && consumedRefreshes[view] != generation

    internal fun consumeRefresh(view: NaviampLibraryView, generation: Long): Boolean {
        if (!hasPendingRefresh(view, generation)) return false
        consumedRefreshes[view] = generation
        focusedTargets.remove(view)
        focusedIndices.remove(view)
        return true
    }

    internal fun consumeJump(generation: Long): Boolean {
        if (consumedJumpGeneration == generation) return false
        consumedJumpGeneration = generation
        return true
    }

    private val focusedTargets = mutableStateMapOf<NaviampLibraryView, String>()

    /** Where the focused row stood, for when it is not loaded any more. */
    private val focusedIndices = mutableStateMapOf<NaviampLibraryView, Int>()

    /** Views that showed their list, and not what a query found, when they were on screen last. */
    private val browsing = mutableSetOf<NaviampLibraryView>()

    internal fun wasBrowsing(view: NaviampLibraryView): Boolean = view in browsing

    internal fun recordBrowsing(view: NaviampLibraryView, isBrowsing: Boolean) {
        if (isBrowsing) browsing += view else browsing -= view
    }

    fun listState(view: NaviampLibraryView): LazyListState = listStates.getValue(view)

    internal fun focusedTarget(view: NaviampLibraryView): String? = focusedTargets[view]

    internal fun focusedIndex(view: NaviampLibraryView): Int? = focusedIndices[view]

    internal fun recordFocusedTarget(view: NaviampLibraryView, target: String, index: Int? = null) {
        focusedTargets[view] = target
        if (index == null) focusedIndices.remove(view) else focusedIndices[view] = index
    }
}

@Composable
fun rememberNaviampLibraryViewportState(
    artists: LazyListState = rememberLazyListState(),
    albums: LazyListState = rememberLazyListState(),
    songs: LazyListState = rememberLazyListState(),
): NaviampLibraryViewportState = remember(artists, albums, songs) {
    NaviampLibraryViewportState(
        mapOf(
            NaviampLibraryView.Artists to artists,
            NaviampLibraryView.Albums to albums,
            NaviampLibraryView.Songs to songs,
        ),
    )
}

internal const val LibrarySearchFocusTarget = "search"

internal fun libraryItemFocusTarget(id: String): String = "item:$id"
