package app.naviamp.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import app.naviamp.domain.cache.DownloadJobStatus
import app.naviamp.domain.cache.DownloadProgressStatus
import app.naviamp.domain.cache.DownloadStorageLimitExceededMessage
import app.naviamp.domain.cache.KeepDownloadedCollectionKind
import app.naviamp.domain.navibeat.NavibeatMixStatus
import app.naviamp.domain.playback.ReplayGainSource
import app.naviamp.domain.playback.SleepTimerDisplay
import app.naviamp.domain.settings.InterfaceLanguage
import app.naviamp.ui.generated.resources.Res
import app.naviamp.ui.generated.resources.media_internet_radio
import kotlin.test.Test

/** Text Core and the shared mappers publish as typed values is worded in the selected language. */
@OptIn(ExperimentalTestApi::class)
class NaviampCoreTextLanguageTest {
    private fun ComposeUiTest.inGerman(content: @Composable () -> Unit) = setContent {
        NaviampLocaleEnvironment(InterfaceLanguage.German, createNaviampLocaleEffect()) { Column { content() } }
    }

    private fun ComposeUiTest.assertNoEnglish(vararg english: String) =
        english.forEach { onAllNodesWithText(it, substring = true).assertCountEquals(0) }

    @Test fun downloadsStatusesAreInTheSelectedLanguage() = runComposeUiTest {
        inGerman {
            Text(NaviampDownloadsStatus.UpToDate.label.resolve())
            Text(NaviampDownloadsStatus.Deleted(3).label.resolve())
            Text(NaviampDownloadsStatus.Run(DownloadProgressStatus.Progress("Road Trip", position = 2, total = 4)).label.resolve())
            Text(NaviampDownloadsStatus.Run(DownloadProgressStatus.Failed("Road Trip", DownloadStorageLimitExceededMessage)).label.resolve())
            Text(NaviampDownloadsStatus.CollectionUpToDate(NaviampDownloadsCollection.Favorites).label.resolve())
            Text(NaviampDownloadsStatus.DownloadFailed("Road Trip", "Server said no").label.resolve())
        }
        onNodeWithText("Downloads sind auf dem neuesten Stand.").assertExists()
        onNodeWithText("3 Downloads gelöscht.").assertExists()
        onNodeWithText("Road Trip wird heruntergeladen (2/4)...").assertExists()
        onNodeWithText("Download-Speicherlimit überschritten.").assertExists()
        onNodeWithText("Favoriten ist auf dem neuesten Stand.").assertExists()
        // A provider's own message is shown as it is.
        onNodeWithText("Server said no").assertExists()
        assertNoEnglish("up to date", "Deleted", "Downloading", "storage limit", "Favorites")
    }

    @Test fun keptCollectionJobsAreTitledInTheSelectedLanguage() = runComposeUiTest {
        fun job(label: String, kind: KeepDownloadedCollectionKind?) = NaviampDownloadJobUi(
            id = label, label = label, keptCollectionKind = kind, status = DownloadJobStatus.Running,
            completedCount = 0, totalCount = 1, progress = 0f, canCancel = true, canRetry = false,
        )
        inGerman {
            Text(downloadJobTitle(job("Favorite tracks", KeepDownloadedCollectionKind.Favorites)))
            Text(downloadJobTitle(job("Road Trip", KeepDownloadedCollectionKind.Playlist)))
            Text(downloadJobTitle(job("Blue Album", null)))
        }
        onNodeWithText("Favoriten heruntergeladen halten").assertExists()
        onNodeWithText("Road Trip heruntergeladen halten").assertExists()
        onNodeWithText("Blue Album").assertExists()
        assertNoEnglish("Keeping", "Favorite tracks")
    }

    @Test fun homeAndMediaTextIsInTheSelectedLanguage() = runComposeUiTest {
        inGerman {
            Text(NavibeatMixStatus.StillLearning.label().resolve())
            Text(SharedGenreMixItemUi("rock", "Rock", albumCount = 2, trackCount = 1).displaySubtitle())
            Text(SharedSimilarArtistUi("a", "Artist", localArtistId = "local").displaySubtitle())
            Text(SharedMediaItemUi("radio", "Station", subtitle = "Internet radio",
                subtitleLabel = naviampLabel(Res.string.media_internet_radio)).displaySubtitle())
        }
        onNodeWithText("Lernt Ihren Geschmack noch kennen").assertExists()
        onNodeWithText("2 Alben - 1 Titel").assertExists()
        onNodeWithText("In der Bibliothek").assertExists()
        onNodeWithText("Internetradio").assertExists()
        assertNoEnglish("Still learning", "albums", "In library", "Internet radio")
    }

    @Test fun nowPlayingTextIsInTheSelectedLanguage() = runComposeUiTest {
        val empty = NowPlayingUi(title = "Queue is empty", subtitle = "Nothing Playing", stateLabel = "", queueEmpty = true)
        inGerman {
            Text(empty.displayTitle())
            Text(empty.displaySubtitle())
            Text(NowPlayingUi(title = "t", subtitle = "s", stateLabel = "").relatedTabLabel.resolve())
            Text(NaviampNowPlayingItemUi("r", "Song", "Artist", matchPercent = 87).displayMeta())
            Text(SleepTimerDisplay.AfterAlbum.label().resolve())
            listOf(NaviampDetailSectionUi("ReplayGain inspector", listOf("Source" to ReplayGainSource.LocalTags.displayName)))
                .localizedTrackDetailSections().forEach { section ->
                    section.rows.forEach { (label, value) -> Text("$label=$value") }
                }
        }
        onNodeWithText("Warteschlange ist leer").assertExists()
        onNodeWithText("Keine Wiedergabe").assertExists()
        onNodeWithText("ÄHNLICH").assertExists()
        onNodeWithText("87% Übereinstimmung").assertExists()
        onNodeWithText("Nach dem Album ausschalten").assertExists()
        onNodeWithText("Quelle=Lokale Datei-Tags").assertExists()
        assertNoEnglish("Queue is empty", "Nothing Playing", "RELATED", "match", "Sleep after", "Local file tags")
    }
}
