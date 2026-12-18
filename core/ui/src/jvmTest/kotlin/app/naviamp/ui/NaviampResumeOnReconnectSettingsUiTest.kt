package app.naviamp.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import app.naviamp.domain.settings.*
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class NaviampResumeOnReconnectSettingsUiTest {
    private val label = "Resume when audio output reconnects"

    @Test fun playerSettingsOfferResumeOnReconnectOnlyWhereTheEngineSupportsIt() = runComposeUiTest {
        val supported = mutableStateOf(true)
        val settings = mutableStateOf(PlaybackSettings())
        setContent {
            Column(Modifier.width(480.dp).height(600.dp).verticalScroll(rememberScrollState())) {
                NaviampExperienceSettingsSection(NaviampColors(), installedVersion = "v2.14.0",
                    interfaceSettings = InterfaceSettings(), playbackSettings = settings.value, cacheSettings = CacheSettings(),
                    showQueueBehavior = true, showLrclibLyrics = true, showSoftwareVolumePreference = false,
                    supportsResumeOnOutputReconnect = supported.value,
                    supportsSonicSimilarity = false, onInterfaceSettingsChanged = {},
                    onPlaybackSettingsChanged = { settings.value = it }, onCacheSettingsChanged = {})
            }
        }
        onNodeWithText("Player").performScrollTo().performClick()
        onNodeWithText("within 30 minutes", substring = true).performScrollTo().assertIsDisplayed()
        onNodeWithText(label).performScrollTo().performClick()
        runOnIdle { assertTrue(settings.value.resumeOnOutputReconnect) }
        onNodeWithText(label).performClick()
        runOnIdle { assertFalse(settings.value.resumeOnOutputReconnect); settings.value = PlaybackSettings(resumeOnOutputReconnect = true) }

        // An engine without the capability hides the row and leaves the saved choice alone.
        runOnIdle { supported.value = false }
        onNodeWithText(label).assertDoesNotExist()
        runOnIdle { assertTrue(settings.value.resumeOnOutputReconnect) }
    }
}
