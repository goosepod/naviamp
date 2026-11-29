package app.naviamp.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import app.naviamp.domain.cache.DownloadJobStatus
import app.naviamp.domain.settings.InterfaceLanguage
import kotlin.test.Test

/** Menus, navigation, transport controls and Downloads follow the selected language, not English literals. */
@OptIn(ExperimentalTestApi::class)
class NaviampSharedLabelsLanguageTest {
    private fun ComposeUiTest.inGerman(content: @Composable () -> Unit) = setContent {
        NaviampLocaleEnvironment(InterfaceLanguage.German, createNaviampLocaleEffect()) { content() }
    }

    @Test fun navigationAndTransportControlsAreAnnouncedInTheSelectedLanguage() = runComposeUiTest {
        inGerman {
            Column {
                SharedBottomNavigationBar(NaviampColors.Dark, SharedRoute.Home, supportsDownloads = true, onRouteSelected = {})
                NaviampMiniNowPlaying(
                    NowPlayingUi(id = "song", title = "Song", subtitle = "Band", stateLabel = "Paused",
                        canPlayPause = true, hasPrevious = true, hasNext = true),
                    NaviampColors.Dark, {}, NaviampNowPlayingActions({}, {}, {}, {}, {}, {}, {}),
                )
            }
        }
        listOf("Heim", "Wiedergabelisten", "Bibliothek", "Suchen", "Einstellungen", "Vorherige", "Spielen", "Nächste")
            .forEach { onNodeWithContentDescription(it).assertExists() }
        listOf("Home", "Playlists", "Library", "Search", "Settings", "Previous", "Play", "Next")
            .forEach { onAllNodesWithContentDescription(it).assertCountEquals(0) }
    }

    @Test fun rowMenuActionsUseTheSharedTranslatedLabels() = runComposeUiTest {
        inGerman {
            Column {
                trackRowActions(canDownload = true, canAddToQueue = true, hasAlbum = true, canToggleFavorite = true)
                    .forEach { Text(it.label.resolve()) }
            }
        }
        listOf("Titel herunterladen", "Zur Warteschlange hinzufügen", "Zum Album").forEach { onNodeWithText(it).assertExists() }
        listOf("Download track", "Add to queue", "Go to album", "Favorite").forEach { onAllNodesWithText(it).assertCountEquals(0) }
    }

    @Test fun downloadJobsAndArtistSubtitlesAreWordedInTheSelectedLanguage() = runComposeUiTest {
        val artist = Artist(ArtistId("artist"), "Band").toSharedMediaItemUi()
        inGerman {
            Column {
                DownloadJobCard(NaviampColors.Dark, NaviampDownloadJobUi(
                    id = "job", label = "Mix", status = DownloadJobStatus.Cancelled, completedCount = 75, totalCount = 176,
                    progress = 0.4f, canCancel = false, canRetry = true, failedTrackTitle = "Song",
                ), {}, {})
                Text(artist.displaySubtitle())
            }
        }
        onNodeWithText("Abgebrochen - 75 von 176 gespeichert").assertExists()
        onNodeWithText("Song: Download fehlgeschlagen").assertExists()
        onNodeWithText("Erneut versuchen").assertExists()
        onNodeWithText("Künstler").assertExists()
        listOf("Cancelled - 75 of 176 saved", "Retry", "Artist").forEach { onAllNodesWithText(it).assertCountEquals(0) }
    }
}
