package app.naviamp.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import app.naviamp.domain.settings.InterfaceLanguage
import kotlin.test.Test

/** Dialogs and details built in shared UI follow the selected language, not English literals. */
@OptIn(ExperimentalTestApi::class)
class NaviampDialogLanguageTest {
    private fun ComposeUiTest.inGerman(content: @Composable () -> Unit) = setContent {
        NaviampLocaleEnvironment(InterfaceLanguage.German, createNaviampLocaleEffect()) { content() }
    }

    @Test fun theSmartPlaylistEditorIsInTheSelectedLanguage() = runComposeUiTest {
        inGerman { SmartPlaylistBuilderDialog(NaviampColors(), onDismissRequest = {}, onSave = {}) }
        onNodeWithText("Abbrechen").assertExists()
        onNodeWithText("Speichern").assertExists()
        onNodeWithText("Filter hinzufügen").performScrollTo().assertExists()
        listOf("Cancel", "Save", "Add filter", "Filters").forEach { onAllNodesWithText(it).assertCountEquals(0) }
    }

    @Test fun trackDetailsAndVisualizerNamesAreInTheSelectedLanguage() = runComposeUiTest {
        val sections = listOf(NaviampDetailSectionUi("Song", listOf("Title" to "Fixture", "Year" to "1999")))
        inGerman {
            Column {
                sections.localizedTrackDetailSections().forEach { section ->
                    Text(section.title)
                    section.rows.forEach { (label, value) -> Text("$label=$value") }
                }
                Text(org.jetbrains.compose.resources.stringResource(NaviampVisualizer.VinylGroove.labelResource))
            }
        }
        onNodeWithText("Song").assertExists()
        onNodeWithText("Titel=Fixture").assertExists()
        onNodeWithText("Jahr=1999").assertExists()
        onNodeWithText("Vinylrille").assertExists()
        listOf("Title=Fixture", "Year=1999", "Vinyl Groove").forEach { onAllNodesWithText(it).assertCountEquals(0) }
    }
}
