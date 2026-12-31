package app.naviamp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp

/**
 * A television page of a fixed size. A direction key that nothing handles moves the focus by position, as the
 * Android host does; the desktop test host ignores it.
 */
@Composable
internal fun NaviampRemoteFocusHost(width: Dp, height: Dp, content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalDensity provides Density(1f)) {
        val focusManager = LocalFocusManager.current
        Box(Modifier.size(width, height).onKeyEvent { event ->
            val direction = when (event.key) {
                Key.DirectionUp -> FocusDirection.Up
                Key.DirectionDown -> FocusDirection.Down
                Key.DirectionLeft -> FocusDirection.Left
                Key.DirectionRight -> FocusDirection.Right
                else -> null
            }
            direction != null && event.type == KeyEventType.KeyDown && focusManager.moveFocus(direction)
        }) { content() }
    }
