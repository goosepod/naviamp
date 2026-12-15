package app.naviamp.presentation

import app.naviamp.domain.settings.InterfaceLanguage
import app.naviamp.ui.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.*

/** CarPlay keeps a browse session open across language changes, so its text must follow them live. */
@OptIn(ExperimentalCoroutinesApi::class)
class NaviampVehicleLanguageChangeTest {
    private val english = NaviampVehicleBrowseLabels("Home", "Playlists", "Radio", "Empty", "Loading", "Disconnected", "Failed", "Next", "Previous", "Queue", "Play", "Shuffle", "Retry")
    private val german = NaviampVehicleBrowseLabels("Start", "Wiedergabelisten", "Radio", "Leer", "Lädt", "Getrennt", "Fehler", "Weiter", "Zurück", "Warteschlange", "Abspielen", "Zufall", "Erneut")
    // Fixed labels: shared tests also run as Android host tests, where Compose resources cannot load.
    private fun labelSet(browse: NaviampVehicleBrowseLabels) = NaviampVehicleLabelSet(
        browse = browse,
        playback = NaviampVehiclePlaybackLabels("Radio", "Favorite", "Unfavorite", "Shuffle", "Repeat off", "Repeat all", "Repeat one", "Failed", "Dismiss"),
        library = NaviampVehicleLibraryLabels("Library", "Artists", "Albums", "Tracks", "Favorites", "Unavailable"),
        downloads = NaviampVehicleDownloadsLabels("Downloads", "Refresh", "Play", "Shuffle", "Empty"),
        connection = NaviampVehicleConnectionLabels("Connections", "Reconnect", "Current", "Connecting", "Failed", "Set up on phone", "Unavailable", "Offline"),
        search = NaviampVehicleSearchLabels("Search", "Search your library", "No results"),
    )

    private fun product() = MutableStateFlow(NaviampCoreState(shell = NaviampAppShellUiState(
        connectionSettings = NaviampConnectionSettingsUi(currentSourceId = "source"),
        home = NaviampHomeScreenUi(SharedHomeUi(
            recentlyPlayedTracks = (1..7).map { SharedTrackRowUi("track$it", "Track $it", "Artist") },
            playlists = listOf(SharedMediaItemUi("playlist", "Playlist", "")),
        )),
    )))

    @Test fun aLanguageChangeRelabelsTheOpenSessionAndRejectsRowsFromBeforeIt() = runTest {
        val product = product()
        val updates = MutableSharedFlow<NaviampVehicleLabelSet>()
        val controller = NaviampVehicleBrowseController(backgroundScope, product,
            NaviampCoreExternalPlaybackBridge(product, {}), {}, english, 5, labelUpdates = updates)
        runCurrent()
        val before = controller.state.value
        assertTrue(before.tabs.map { it.title }.containsAll(listOf("Home", "Playlists")))
        assertTrue(before.tabs[0].rows.any { it.title == "Next" })

        updates.emit(labelSet(german))
        runCurrent()

        val after = controller.state.value
        assertTrue(after.tabs.map { it.title }.containsAll(listOf("Start", "Wiedergabelisten")))
        assertFalse(after.tabs.any { it.title == "Home" })
        assertTrue(after.tabs[0].rows.any { it.title == "Weiter" }, "Paging rows use the new language")
        assertTrue(after.revision > before.revision, "The native templates must redraw")
        val stale = before.tabs[0].rows.first { it.title == "Next" }
        var accepted: Boolean? = null
        controller.select(NaviampVehicleBrowseDestination.Home, stale.id, before.revision) { accepted = it }
        assertEquals(false, accepted)
        controller.close()
    }

    @Test fun onlyLanguagesAfterTheOneAlreadyLoadedReloadTheLabels() = runTest {
        var loads = 0
        val languages = flowOf(InterfaceLanguage.English, InterfaceLanguage.Spanish, InterfaceLanguage.Spanish, InterfaceLanguage.English)
        val updates = naviampVehicleLabelUpdates(InterfaceLanguage.English, languages) {
            loads++
            labelSet(english)
        }.toList()
        assertEquals(2, updates.size, "Spanish, then back to English")
        assertEquals(2, loads)
    }
}
