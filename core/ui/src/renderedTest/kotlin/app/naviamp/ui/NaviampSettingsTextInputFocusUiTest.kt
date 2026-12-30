package app.naviamp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.naviamp.domain.settings.AppBackgroundStyle
import app.naviamp.domain.settings.ArtistPageDisplaySettings
import app.naviamp.domain.settings.ArtistPageStyle
import app.naviamp.domain.settings.ConnectionFormState
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.PlaybackSettings
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Window shortcuts and playback keys stay out of a text field only if it reports its focus. Every field a
 * Settings page or panel composes is focused here, however it got there.
 */
@OptIn(ExperimentalTestApi::class)
class NaviampSettingsTextInputFocusUiTest {
    private val registry = NaviampTextInputFocusRegistry()
    private var request by mutableStateOf<NaviampSettingsRequest?>(null)
    private var formOpen by mutableStateOf(false)

    @Test fun everySettingsTextFieldReportsItsFocus() = runComposeUiTest {
        setContent { Settings() }
        fun open(category: NaviampSettingsCategory) {
            request = NaviampSettingsRequest(category)
            waitForIdle()
        }
        fun press(text: String) {
            onNode(hasText(text) and hasClickAction()).performScrollTo().performClick()
            waitForIdle()
        }
        fun focusEveryField(where: String, atLeast: Int) {
            val fields = onAllNodes(hasPageTextInput())
            val count = fields.fetchSemanticsNodes().size
            assertTrue(count >= atLeast, "$where shows $count fields")
            repeat(count) { position ->
                fields[position].performScrollTo().performSemanticsAction(SemanticsActions.RequestFocus)
                waitForIdle()
                // Otherwise the field before it would still be the one reporting.
                fields[position].assertIsFocused()
                assertTrue(registry.hasFocusedTextInput, "Field $position of $where does not report its focus")
            }
        }

        open(NaviampSettingsCategory.ConnectedDevices)
        press("Trusted TV")
        focusEveryField("a trusted device", 3)
        press("Connect a device")
        press("Can't find it?")
        focusEveryField("the enter-code panel", 5)

        open(NaviampSettingsCategory.Appearance)
        focusEveryField("Appearance", 1)
        open(NaviampSettingsCategory.LibraryRadio)
        focusEveryField("Library & radio", 1)

        open(NaviampSettingsCategory.ServersLibraries)
        formOpen = true
        waitForIdle()
        focusEveryField("the connection form", 3)
    }

    @androidx.compose.runtime.Composable
    private fun Settings() = CompositionLocalProvider(
        LocalDensity provides Density(0.5f, 1f),
        LocalNaviampTextInputFocusRegistry provides registry,
    ) {
        Box(Modifier.requiredSize(600.dp, 1200.dp)) {
            NaviampSharedSettingsContent(
                colors = NaviampColors.Dark,
                playbackSettings = PlaybackSettings(),
                interfaceSettings = InterfaceSettings(
                    appBackgroundStyle = AppBackgroundStyle.SingleColor,
                    artistPage = ArtistPageDisplaySettings(style = ArtistPageStyle.Immersive),
                ),
                isConnectionFormOpen = formOpen,
                connectionForm = ConnectionFormState(),
                connect = NaviampConnectSettingsUi(
                    available = true, localDeviceName = "Desk", role = NaviampConnectUiRole.ControllerAndTarget,
                    trustedDevices = listOf(
                        NaviampConnectTrustedDeviceUi(
                            deviceId = "tv", displayName = "Trusted TV", reconnectAvailable = true, playbackTarget = true,
                        ),
                    ),
                ),
                connectActions = TestConnectActions,
                onEditConnection = {}, onNewConnection = {}, onEditSavedConnection = {}, onConnectSavedConnection = {},
                onRequestDeleteSavedConnection = {}, onCancelDeleteSavedConnection = {}, onDeleteSavedConnection = {}, onConnectionFormChanged = {}, onConnect = {}, onCancelConnectionForm = {},
                onInterfaceSettingsChanged = {}, onPlaybackSettingsChanged = {}, onPlaybackSettingsChangedAndRedownload = {},
                onCacheSettingsChanged = {}, onDownloadLocationChanged = {}, onAudioCacheLocationChanged = {},
                categoryRequest = request,
                onCategoryRequestShown = { request = null },
            )
        }
    }
}
