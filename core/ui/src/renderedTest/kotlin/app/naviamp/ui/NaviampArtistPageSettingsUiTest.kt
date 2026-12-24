package app.naviamp.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import app.naviamp.domain.settings.*
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class NaviampArtistPageSettingsUiTest {
    @Test fun artistPageStyleChoiceUpdatesSettingsAndGatesLogoToggle() = runLibraryRadioSettingsTest { ui ->
        with(ui) {
            openPage()
            fun assertStyle(expected: String) = assertEquals(
                expected,
                row(NaviampSettingIds.LibraryArtistPageStyle).fetchSemanticsNode()
                    .config[SemanticsProperties.StateDescription],
            )

            assertStyle("Standard")
            row(NaviampSettingIds.LibraryArtistLogos).performScrollTo().assertIsNotEnabled()

            choose(NaviampSettingIds.LibraryArtistPageStyle, "Immersive")
            runOnIdle { assertEquals(ArtistPageStyle.Immersive, settings.artistPage.style) }
            assertStyle("Immersive")
            row(NaviampSettingIds.LibraryArtistLogos).performScrollTo().assertIsEnabled().performClick()
            runOnIdle {
                assertEquals(ArtistPageDisplaySettings(ArtistPageStyle.Immersive, showArtistLogos = false), settings.artistPage)
            }
        }
    }
}
