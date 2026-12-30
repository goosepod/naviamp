package app.naviamp.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.PlaybackSettings

/** Settings opened on one category, writing back to the given state. */
@Composable
internal fun SettingsUnderTest(
    category: NaviampSettingsCategory,
    interfaceSettings: MutableState<InterfaceSettings> = remember { mutableStateOf(InterfaceSettings()) },
    playback: MutableState<PlaybackSettings> = remember { mutableStateOf(PlaybackSettings()) },
    about: NaviampAboutUi = NaviampAboutUi(),
) {
    NaviampSharedSettingsContent(
        colors = NaviampColors.Dark,
        interfaceSettings = interfaceSettings.value,
        playbackSettings = playback.value,
        about = about,
        onEditConnection = {}, onNewConnection = {}, onEditSavedConnection = {}, onConnectSavedConnection = {},
        onRequestDeleteSavedConnection = {}, onCancelDeleteSavedConnection = {}, onDeleteSavedConnection = {}, onConnectionFormChanged = {}, onConnect = {}, onCancelConnectionForm = {},
        onInterfaceSettingsChanged = { interfaceSettings.value = it },
        onPlaybackSettingsChanged = { playback.value = it },
        onPlaybackSettingsChangedAndRedownload = {},
        onCacheSettingsChanged = {},
        onDownloadLocationChanged = {}, onAudioCacheLocationChanged = {},
        categoryRequest = remember { NaviampSettingsRequest(category) },
    )
}
