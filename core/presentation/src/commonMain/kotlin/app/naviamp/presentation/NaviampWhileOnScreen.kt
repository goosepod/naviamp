package app.naviamp.presentation

import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Runs [work] while the app is on screen: cancelled when it leaves, and begun again when it returns. Call it in an effect.
 * A state that is read while composing is not enough, because iOS draws no frame any more once the app has left the screen.
 */
internal suspend fun Lifecycle.whileOnScreen(work: suspend () -> Unit) =
    currentStateFlow.map { it.isAtLeast(Lifecycle.State.STARTED) }.distinctUntilChanged().collectLatest { if (it) work() }
