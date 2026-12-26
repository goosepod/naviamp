package app.naviamp.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import app.naviamp.domain.settings.PlaybackSettings
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.assertFalse

@OptIn(ExperimentalTestApi::class)
class NaviampCacheUpgradeSettingsTest {
    @Test
    fun cacheUpgradeIsAvailableWithoutCellularNetworkControls() = runDesktopComposeUiTest(480, 600) {
        val settings = mutableStateOf(PlaybackSettings())
        setContent { AudioQualityPageUnderTest(settings.value) { settings.value = it } }
        val upgrade = NaviampSettingIds.AudioQualityUpgradeCached.value
        onNodeWithTag(NaviampSettingIds.AudioQualityMobileData.value).assertDoesNotExist()
        onNodeWithTag(upgrade).assertIsDisplayed().performClick()
        runOnIdle { assertTrue(settings.value.upgradeCachedAudioOnWifi) }
        onNodeWithTag(upgrade).performClick()
        runOnIdle { assertFalse(settings.value.upgradeCachedAudioOnWifi) }
    }
}
