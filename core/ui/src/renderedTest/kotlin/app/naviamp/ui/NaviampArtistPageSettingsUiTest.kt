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
class NaviampArtistPageSettingsUiTest {
    @Test fun artistPageStyleChoiceUpdatesSettingsAndGatesLogoToggle() = runComposeUiTest {
        val settings = mutableStateOf(InterfaceSettings())
        setContent {
            Column(Modifier.width(480.dp).height(600.dp).verticalScroll(rememberScrollState())) {
                NaviampExperienceSettingsSection(NaviampColors(), installedVersion = "v2.14.0",
                    interfaceSettings = settings.value, playbackSettings = PlaybackSettings(), cacheSettings = CacheSettings(),
                    showQueueBehavior = true, showLrclibLyrics = true, showSoftwareVolumePreference = false,
                    supportsSonicSimilarity = false, onInterfaceSettingsChanged = { settings.value = it },
                    onPlaybackSettingsChanged = {}, onCacheSettingsChanged = {})
            }
        }
        onNodeWithText("Artist details").performScrollTo().performClick()
        fun style(name: String) = onNode(hasText(name) and hasAnyAncestor(hasTestTag("artist_page_style")))

        style("Standard").performScrollTo().assertIsSelected()
        onNodeWithText("Show artist logos").performScrollTo().assertIsNotEnabled()

        style("Immersive").performScrollTo().performClick()
        runOnIdle { assertEquals(ArtistPageStyle.Immersive, settings.value.artistPage.style) }
        style("Immersive").assertIsSelected()
        onNodeWithText("Show artist logos").performScrollTo().assertIsEnabled().performClick()
        runOnIdle {
            assertEquals(ArtistPageDisplaySettings(ArtistPageStyle.Immersive, showArtistLogos = false), settings.value.artistPage)
        }
    }
}
