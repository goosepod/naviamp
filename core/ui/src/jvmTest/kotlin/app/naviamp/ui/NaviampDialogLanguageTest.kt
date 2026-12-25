package app.naviamp.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import app.naviamp.domain.Album
import app.naviamp.domain.AlbumDetails
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.settings.InterfaceLanguage
import app.naviamp.ui.generated.resources.Res
import app.naviamp.ui.generated.resources.settings_about_version_build
import kotlin.test.Test
import org.jetbrains.compose.resources.stringResource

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

    @Test fun smartPlaylistTemplatesAndTheDefaultNameAreInTheSelectedLanguage() = runComposeUiTest {
        inGerman { SmartPlaylistBuilderDialog(NaviampColors(), onDismissRequest = {}, onSave = {}) }
        onNode(hasText("Neue intelligente Playlist") and hasSetTextAction()).assertExists()
        listOf("Zuletzt gespielt", "Nie gespielt", "Hoch bewertet", "Lieblingsalben",
            "Kürzlich hinzugefügt, noch nicht gespielt", "Lange nicht gehörte Favoriten",
            "Titel, die in den letzten 30 Tagen gespielt wurden.").forEach { onNodeWithText(it).assertExists() }
        listOf("New Smart Playlist", "Recently Played", "Never Played", "High Rated", "Favorite Albums",
            "Recently Added but Unplayed", "Long-Unheard Favorites", "Tracks played in the last 30 days.")
            .forEach { onAllNodesWithText(it).assertCountEquals(0) }

        // A new playlist takes the name and description shown on the template.
        onAllNodesWithText("Verwenden").onFirst().performScrollTo().performClick()
        onNode(hasText("Zuletzt gespielt") and hasSetTextAction()).assertExists()
        onNode(hasText("Titel, die in den letzten 30 Tagen gespielt wurden.") and hasSetTextAction()).assertExists()
    }

    @Test fun theSmartPlaylistPasswordRequestIsInTheSelectedLanguage() = runComposeUiTest {
        inGerman {
            SmartPlaylistEditorLoadFailureText(
                SmartPlaylistEditorLoadFailure.PasswordRequired(SmartPlaylistEditorMode.Edit), NaviampColors())
        }
        onNodeWithText("Gib dein Navidrome-Passwort ein, um diese intelligente Playlist zu bearbeiten.").assertExists()
    }

    @Test fun albumDurationsAreInTheSelectedLanguage() {
        listOf(60 to "1 Titel - Gesamt 1 Minute", 720 to "1 Titel - Gesamt 12 Minuten",
            3_900 to "1 Titel - Gesamt 1 Std. 5 Min.", 0 to "1 Titel").forEach { (seconds, expected) ->
            runComposeUiTest {
                val album = Album(AlbumId("album"), "Album", "Artist", null, null)
                val detail = AlbumDetails(album, listOf(Track(TrackId("t"), "Song", artistName = "Artist", albumTitle = "Album",
                    durationSeconds = seconds, coverArtId = null, audioInfo = null, replayGain = null))).toSharedAlbumDetailUi({ null })
                inGerman {
                    NaviampAlbumDetailContent(NaviampColors.Dark, NaviampAlbumDetailScreenUi(detail = detail),
                        actions = NaviampAlbumDetailActions(onBack = {}, onAlbumAction = {}, onTrackAction = {}))
                }
                onNodeWithText(expected).assertExists()
            }
        }
    }

    @Test fun aboutNamesTheBuildNumberInGerman() = runComposeUiTest {
        inGerman { Text(stringResource(Res.string.settings_about_version_build, "v2.14.0", "73")) }
        onNodeWithText("v2.14.0 Build 73").assertExists()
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
