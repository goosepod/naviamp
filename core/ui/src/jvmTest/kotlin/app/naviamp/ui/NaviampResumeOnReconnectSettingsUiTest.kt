package app.naviamp.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import app.naviamp.domain.settings.*
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class NaviampResumeOnReconnectSettingsUiTest {
    @Test fun playbackSettingsOfferResumeOnReconnectOnlyWhereTheEngineSupportsIt() = runComposeUiTest {
        val supported = mutableStateOf(true)
        val settings = mutableStateOf(PlaybackSettings())
        setContent {
            Box(Modifier.width(480.dp).height(600.dp)) {
                PlaybackPageUnderTest(
                    settings.value, AllPlaybackCapabilities.copy(resumeOnOutputReconnect = supported.value),
                ) { settings.value = it }
            }
        }
        val row = onNodeWithTag(NaviampSettingIds.PlaybackResumeOnOutputReconnect.value)
        row.performScrollTo().assertTextContains("within 30 minutes", substring = true).performClick()
        runOnIdle { assertTrue(settings.value.resumeOnOutputReconnect) }
        row.performClick()
        runOnIdle { assertFalse(settings.value.resumeOnOutputReconnect); settings.value = PlaybackSettings(resumeOnOutputReconnect = true) }

        // An engine without the capability hides the row and leaves the saved choice alone.
        runOnIdle { supported.value = false }
        row.assertDoesNotExist()
        runOnIdle { assertTrue(settings.value.resumeOnOutputReconnect) }
    }
}
