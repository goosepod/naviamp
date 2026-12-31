package app.naviamp.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NaviampTelevisionLibraryStateTest {
    @Test fun restorationFollowsIdentityAcrossReorderingAndHandlesRemovedOrEmptyItems() {
        fun catalog(vararg ids: String, start: Int = 0, total: Int = ids.size) =
            NaviampLibraryCatalogUi().withItems(ids.map { SharedMediaItemUi(it, it, "") }, start, total)
        assertEquals(2, televisionLibraryRestoreIndex(catalog("new", "a", "b"), "b", 1))
        assertEquals(0, televisionLibraryRestoreIndex(catalog("new", "a"), "removed", 1))
        assertNull(televisionLibraryRestoreIndex(catalog(), "b", 1))
        assertEquals(42, televisionLibraryRestoreIndex(catalog("a", "b", start = 41, total = 100), "b", 7))
        assertEquals(7, televisionLibraryRestoreIndex(catalog("a", start = 41, total = 100), "not loaded", 7))
        assertEquals(0, televisionLibraryRestoreIndex(catalog("a", start = 41, total = 100), "not loaded", 100))
    }

    @Test fun catalogsRetainIndependentIdentitiesAndANewSourceStartsEmpty() {
        val state = state()
        state.record(NaviampLibraryView.Artists, "artist", 0)
        state.record(NaviampLibraryView.Albums, "album", 0)
        state.record(NaviampLibraryView.Songs, "song", 0)
        assertEquals("artist", state.focusedId(NaviampLibraryView.Artists))
        assertEquals("album", state.focusedId(NaviampLibraryView.Albums))
        assertEquals("song", state.focusedId(NaviampLibraryView.Songs))
        assertTrue(state.restoreContent)
        assertNull(state().focusedId(NaviampLibraryView.Songs))
        assertFalse(state().restoreContent)
    }

    @Test fun aLateJumpCannotMoveAnotherCatalogAndCompletedJumpsAreNotReplayed() {
        val state = state()
        val jump = NaviampLibraryJumpUi(NaviampLibraryView.Songs, 'Z', 1, 30)
        assertFalse(state.consumeJump(jump, NaviampLibraryView.Albums))
        assertTrue(state.consumeJump(jump, NaviampLibraryView.Songs))
        assertFalse(state.consumeJump(jump, NaviampLibraryView.Songs))
        assertTrue(state.consumeJump(jump.copy(generation = 2), NaviampLibraryView.Songs))
    }

    @Test fun refreshIsConsumedOncePerCatalogAndClearsOnlyThatCatalogFocus() {
        val lists = state().lists
        lists.recordFocusedTarget(NaviampLibraryView.Albums, "item:old")
        lists.recordFocusedTarget(NaviampLibraryView.Artists, "item:artist")
        assertFalse(lists.consumeRefresh(NaviampLibraryView.Albums, 0))
        assertTrue(lists.consumeRefresh(NaviampLibraryView.Albums, 1))
        assertNull(lists.focusedTarget(NaviampLibraryView.Albums))
        assertEquals("item:artist", lists.focusedTarget(NaviampLibraryView.Artists))
        assertFalse(lists.consumeRefresh(NaviampLibraryView.Albums, 1))
        assertTrue(lists.consumeRefresh(NaviampLibraryView.Artists, 1))
        assertTrue(lists.consumeRefresh(NaviampLibraryView.Albums, 2))
    }

    private fun state() = NaviampTelevisionLibraryState(
        NaviampLibraryViewportState(NaviampLibraryView.entries.associateWith { LazyListState() }),
        mapOf(NaviampLibraryView.Artists to LazyGridState(), NaviampLibraryView.Albums to LazyGridState()),
    )
}
