package app.naviamp.presentation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.LocalLifecycleOwner

/** Keeps the favorites up to date with the server while the app is on screen. */
@Composable
internal fun NaviampFavoriteSyncEffect(core: NaviampCore) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(core, lifecycle) { lifecycle.whileOnScreen(core::keepFavoritesInSync) }
}
