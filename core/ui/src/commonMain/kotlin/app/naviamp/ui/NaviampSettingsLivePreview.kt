package app.naviamp.ui

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.naviamp.domain.settings.InterfaceSettings

/**
 * What a Settings slider is being dragged to, so the app can show it before it is written. It only
 * changes what is drawn; nothing reads it to write a setting.
 */
internal class NaviampSettingsLivePreview {
    private var change by mutableStateOf<((InterfaceSettings) -> InterfaceSettings)?>(null)

    fun show(change: (InterfaceSettings) -> InterfaceSettings) {
        this.change = change
    }

    fun clear() {
        change = null
    }

    fun applyTo(settings: InterfaceSettings): InterfaceSettings = change?.invoke(settings)?.normalized() ?: settings
}

internal val LocalNaviampSettingsLivePreview = compositionLocalOf<NaviampSettingsLivePreview?> { null }
