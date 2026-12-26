package app.naviamp.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

/**
 * The desktop test dispatcher cannot cancel a touch. Compose delivers a cancelled one, such as a system edge
 * swipe, as a lift that is already consumed, so while [cancelling] this consumes what passes through it.
 */
internal class PointerCanceller {
    var cancelling by mutableStateOf(false)
    val modifier = Modifier.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (cancelling) event.changes.forEach { it.consume() }
            }
        }
    }
}
