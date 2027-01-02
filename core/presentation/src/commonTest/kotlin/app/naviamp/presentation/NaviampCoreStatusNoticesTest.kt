package app.naviamp.presentation

import app.naviamp.ui.NaviampStatusMessage
import kotlin.test.Test
import kotlin.test.assertEquals

class NaviampCoreStatusNoticesTest {
    private val losses = listOf(NaviampStatusMessage.ChangesNotSaved, NaviampStatusMessage.FavoriteNotSaved("Song"))

    private fun shownAfter(vararg messages: NaviampStatusMessage) =
        NaviampCoreStateStore().apply { messages.forEach(::publishStatus) }.state.value.overlays.status?.message

    /** The refresh that made the app give up a change is itself confirmed right after. */
    @Test
    fun aConfirmationDoesNotReplaceTheNoticeOfALoss() {
        for (loss in losses) {
            listOf(
                NaviampStatusMessage.LibraryRefreshed, NaviampStatusMessage.AddedToQueue, NaviampStatusMessage.AddedToPlayNext,
                NaviampStatusMessage.AddedToPlaylist("Mix"), NaviampStatusMessage.AddedToAPlaylist, NaviampStatusMessage.PlaylistCreated("Mix"),
                NaviampStatusMessage.QueueSaved("Mix"), NaviampStatusMessage.CacheCleared, NaviampStatusMessage.LibraryIndexCleared,
                NaviampStatusMessage.DatabaseReset,
            ).forEach { confirmation ->
                assertEquals(loss, shownAfter(loss, confirmation), "$confirmation")
                assertEquals(loss, shownAfter(confirmation, loss), "$confirmation")
            }
        }
    }

    @Test
    fun anErrorOrANewerLossReplacesTheNoticeOfALoss() {
        for (loss in losses) {
            (losses + NaviampStatusMessage.FavoriteFailed + NaviampStatusMessage.RadioFailed).forEach { assertEquals(it, shownAfter(loss, it)) }
        }
    }

    @Test
    fun aConfirmationShowsAgainOnceTheNoticeOfALossIsGone() {
        val store = NaviampCoreStateStore().apply { publishStatus(NaviampStatusMessage.ChangesNotSaved) }
        store.update { it.copy(overlays = it.overlays.withoutStatus(NaviampStatusMessage.ChangesNotSaved)) }
        store.publishStatus(NaviampStatusMessage.LibraryRefreshed)
        assertEquals(NaviampStatusMessage.LibraryRefreshed, store.state.value.overlays.status?.message)
    }
}
