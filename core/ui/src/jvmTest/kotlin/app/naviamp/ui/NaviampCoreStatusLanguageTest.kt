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
import app.naviamp.domain.home.HomeStationKind
import app.naviamp.domain.media.SimilarArtistsStatus
import app.naviamp.domain.playback.PlaybackState
import app.naviamp.domain.provider.SearchStatus
import app.naviamp.domain.settings.InterfaceLanguage
import app.naviamp.domain.source.ConnectionFailure
import app.naviamp.domain.source.NaviampConnectionStatus
import kotlin.test.Test

/** Status text Core publishes as typed values is worded in the selected language in every area. */
@OptIn(ExperimentalTestApi::class)
class NaviampCoreStatusLanguageTest {
    private fun ComposeUiTest.inGerman(content: @Composable () -> Unit) = setContent {
        NaviampLocaleEnvironment(InterfaceLanguage.German, createNaviampLocaleEffect()) { Column { content() } }
    }

    private fun ComposeUiTest.assertNoEnglish(vararg english: String) =
        english.forEach { onAllNodesWithText(it, substring = true).assertCountEquals(0) }

    @Test fun connectionSyncAndSearchStatusesAreInTheSelectedLanguage() = runComposeUiTest {
        inGerman {
            Text(NaviampConnectionStatus.Connected("Home Music").label().resolve())
            Text(NaviampConnectionStatus.Offline.label().resolve())
            Text(NaviampConnectionStatus.Failed(ConnectionFailure.ProviderMessage("Server said no")).label().resolve())
            Text(NaviampSettingsSyncStatus.AutoExport(enabled = true).label.resolve())
            Text(SearchStatus.Disconnected.label().resolve())
            Text(SearchStatus.Matches(3).label().resolve())
            Text(NaviampLibraryStatus.Scanning.label.resolve())
        }
        onNodeWithText("Verbunden mit Home Music.").assertExists()
        onNodeWithText("Offline. Heruntergeladene Musik bleibt verfügbar.").assertExists()
        // A provider's own message is shown as it is.
        onNodeWithText("Server said no").assertExists()
        onNodeWithText("Automatische Synchronisierung aktiviert.").assertExists()
        onNodeWithText("Verbinde dich mit Navidrome, um zu suchen.").assertExists()
        onNodeWithText("3 Treffer gefunden.").assertExists()
        assertNoEnglish("Connected to", "Downloaded music", "Auto-sync", "Connect to", "Found", "is scanning")
    }

    @Test fun radioPlaylistAndDetailStatusesAreInTheSelectedLanguage() = runComposeUiTest {
        val recent = app.naviamp.domain.radio.libraryRecentRadioStream()
            .copy(sessionTracks = List(10) { app.naviamp.domain.settings.SavedTrack("t$it", "Track $it", artistName = "Artist") })
        inGerman {
            Text(NaviampInternetRadioStatus.Disconnected.label.resolve())
            Text(NaviampInternetRadioStatus.Saved("Jazz FM").label.resolve())
            Text(recent.sessionSubtitleLabel().resolve())
            Text(NaviampPlaylistStatus.LoadingPlaylists.label.resolve())
            Text(NaviampPlaylistStatus.Renamed.label.resolve())
            Text(NaviampPlaylistStatus.AddedTracks(4, "Road Trip").label.resolve())
            Text(NaviampMediaDetailStatus.AlbumDisconnected.label.resolve())
            Text(NaviampMediaDetailStatus.NoAlbums("Björk").label.resolve())
            Text(SimilarArtistsStatus.NoneFound.label().resolve())
        }
        onNodeWithText("Verbinde dich mit Navidrome, um Internetradio zu laden.").assertExists()
        onNodeWithText("Jazz FM gespeichert.").assertExists()
        onNodeWithText("10 Titel").assertExists()
        onNodeWithText("Playlists werden geladen...").assertExists()
        onNodeWithText("Playlist umbenannt.").assertExists()
        onNodeWithText("4 Titel zu Road Trip hinzugefügt.").assertExists()
        onNodeWithText("Verbinde dich mit Navidrome, um ein Album zu laden.").assertExists()
        onNodeWithText("Keine Alben für Björk gefunden.").assertExists()
        assertNoEnglish("tracks", "Saved", "Loading", "Renamed", "Added", "No albums", "similar artists")
    }

    @Test fun mixPlaybackAndHomeStatusesAreInTheSelectedLanguage() = runComposeUiTest {
        val genreGroup = SharedGenreMixTreeRowUi("rock", "Rock", trackCount = 345, albumCount = 12,
            depth = 0, expandable = false, expanded = false, selectableGenreCount = 3)
        inGerman {
            Text(NaviampMixStatus.GenreRequired.label.resolve())
            Text(NaviampMixStatus.SonicUnsupported.label.resolve())
            Text(genreGroup.displaySubtitle())
            Text(NowPlayingUi(title = "t", subtitle = "s", playbackState = PlaybackState.Paused).displayStateLabel())
            Text(NaviampLyricsStatus.Unavailable.label.resolve())
            Text(NaviampBusyMessage.LoadingTrackRadio.label.resolve())
            Text(NaviampPlaybackProfileStatus.Saved.label.resolve())
            Text(NaviampStatusMessage.QueueSaved("Mix").label.resolve())
            Text(SharedHomeStationUi("library", "Library Radio", "",
                titleLabel = HomeStationKind.Library.titleLabel()).titleLabel.resolve())
            Text(localizedDiagnosticLabel("Playback") + "|" + localizedDiagnosticLabel("Queue group"))
        }
        onNodeWithText("Wähle zuerst mindestens ein Genre aus.").assertExists()
        onNodeWithText("Der verbundene Server unterstützt keine Sonic-Funktionen.").assertExists()
        onNodeWithText("3 Genres in der Bibliothek · 345 Titel · 12 Alben").assertExists()
        onNodeWithText("Pausiert").assertExists()
        onNodeWithText("Keine Songtexte verfügbar").assertExists()
        onNodeWithText("Titelradio wird geladen...").assertExists()
        onNodeWithText("Wiedergabeprofil gespeichert.").assertExists()
        onNodeWithText("Warteschlange als Mix gespeichert.").assertExists()
        onNodeWithText("Bibliotheksradio").assertExists()
        onNodeWithText("Wiedergabe|Warteschlangengruppe").assertExists()
        assertNoEnglish("Select at least", "does not support", "library genres", "Paused", "Lyrics unavailable",
            "Loading track radio", "profile saved", "Library Radio", "Queue group")
    }

    @Test fun diagnosticsWordTypedValuesAndKeepLiteralValues() = runComposeUiTest {
        val section = naviampDiagnosticsSection("Playback") {
            row("Title", "Album")
            row("Title", "Idle")
            row("Listen reporting mode", "Idle")
            row("Status", NaviampConnectionStatus.Connected("Home").label(), "Connected")
            row("Lyrics", NaviampLyricsStatus.Loading(online = false), "Loading")
            row("Shuffle", false)
        }
        inGerman {
            section.rows.indices.forEach { index -> Text("${section.rows[index].first}=${section.localizedValue(index)}") }
        }
        // A track titled "Album" keeps its title; only Core's own statuses and fixed values are translated.
        onNodeWithText("Title=Album").assertExists()
        // Listen-reporting vocabulary is translated only in its own rows: a track titled "Idle" keeps its title.
        onNodeWithText("Title=Idle").assertExists()
        onNodeWithText("Listen reporting mode=Inaktiv").assertExists()
        onNodeWithText("Status=Verbunden mit Home.").assertExists()
        onNodeWithText("Lyrics=Songtexte werden geladen...").assertExists()
        assertNoEnglish("Connected(", "Loading lyrics", "Status=Connected", "Shuffle=false", "Title=Inaktiv")
    }
}
