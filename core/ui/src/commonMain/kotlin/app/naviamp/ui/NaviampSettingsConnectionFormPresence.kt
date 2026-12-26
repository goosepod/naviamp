package app.naviamp.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Whether the connection form is what Settings is showing. An open form stays open when the user moves to
 * another Settings page, and the app only makes room for it while it is on screen.
 */
internal class NaviampSettingsConnectionFormPresence {
    var onScreen by mutableStateOf(false)
        private set

    fun report(onScreen: Boolean) {
        this.onScreen = onScreen
    }
}

internal val LocalNaviampSettingsConnectionFormPresence =
    compositionLocalOf<NaviampSettingsConnectionFormPresence?> { null }

/** Reports the form as on screen for as long as the page showing it is. */
@Composable
internal fun ReportConnectionFormOnScreen(shown: Boolean) {
    val presence = LocalNaviampSettingsConnectionFormPresence.current ?: return
    DisposableEffect(presence, shown) {
        presence.report(shown)
        onDispose { presence.report(false) }
    }
}
