package app.naviamp.presentation

import app.naviamp.ui.NaviampLabel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class NaviampCoreBusyIndicatorTest {
    @Test
    fun duringPublishesAndClearsMessage() = runTest {
        val store = NaviampCoreStateStore()
        val indicator = NaviampCoreBusyIndicator(store)

        indicator.during(label("Loading albums...")) {
            assertEquals(label("Loading albums..."), store.state.value.overlays.busyMessage)
        }

        assertNull(store.state.value.overlays.busyMessage)
    }

    @Test
    fun duringClearsMessageAfterFailure() = runTest {
        val store = NaviampCoreStateStore()
        val indicator = NaviampCoreBusyIndicator(store)

        assertFailsWith<IllegalStateException> {
            indicator.during(label("Loading...")) { error("failed") }
        }

        assertNull(store.state.value.overlays.busyMessage)
    }

    @Test
    fun overlappingOperationsKeepAnActiveMessageVisible() = runTest {
        val store = NaviampCoreStateStore()
        val indicator = NaviampCoreBusyIndicator(store)
        val firstCanFinish = CompletableDeferred<Unit>()
        val first = async {
            indicator.during(label("First operation")) { firstCanFinish.await() }
        }

        testScheduler.runCurrent()
        val second = indicator.begin(label("Second operation"))
        assertEquals(label("Second operation"), store.state.value.overlays.busyMessage)

        indicator.finish(second)
        assertEquals(label("First operation"), store.state.value.overlays.busyMessage)

        firstCanFinish.complete(Unit)
        first.await()
        assertNull(store.state.value.overlays.busyMessage)
    }

    @Test
    fun cancellationClearsMessage() = runTest {
        val store = NaviampCoreStateStore()
        val indicator = NaviampCoreBusyIndicator(store)
        val operation = async {
            indicator.during(label("Loading...")) { awaitCancellation() }
        }

        testScheduler.runCurrent()
        assertEquals(label("Loading..."), store.state.value.overlays.busyMessage)

        operation.cancelAndJoin()
        assertNull(store.state.value.overlays.busyMessage)
    }

    private fun label(text: String): NaviampLabel = NaviampLabel.Resolved(text)
}
