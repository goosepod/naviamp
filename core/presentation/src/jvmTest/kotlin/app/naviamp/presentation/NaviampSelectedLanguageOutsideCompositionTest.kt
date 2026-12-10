package app.naviamp.presentation

import app.naviamp.domain.settings.InterfaceLanguage
import app.naviamp.ui.NaviampExternalPlaybackAction
import app.naviamp.ui.NaviampExternalPlaybackLabels
import app.naviamp.ui.NaviampExternalTransportLabel
import app.naviamp.ui.loadNaviampExternalPlaybackLabels
import app.naviamp.ui.loadNaviampVehiclePlaybackLabels
import app.naviamp.ui.NaviampAppShellUiState
import app.naviamp.ui.NaviampHomeScreenUi
import app.naviamp.ui.NaviampNowPlayingItemUi
import app.naviamp.ui.NaviampResourceLanguage
import app.naviamp.ui.NowPlayingUi
import app.naviamp.ui.SharedHomeStationUi
import app.naviamp.ui.SharedHomeUi
import app.naviamp.ui.SharedMediaItemUi
import app.naviamp.ui.SharedTrackRowUi
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals

/** Native media surfaces resolve text without any application composition. */
class NaviampSelectedLanguageOutsideCompositionTest {
    @Test fun mediaSurfaceAndVehicleTextFollowTheSelectedLanguageInsteadOfTheSystemLocale() = withSystemLocale(Locale.GERMAN) {
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val core = NaviampCore.create(scope, fakeCoreServices(), initialState = initialLanguage(InterfaceLanguage.English))
            val surface = RecordingSurface()
            try {
                core.externalPlaybackBridge().attachSurface(scope, surface, { null }, { throw it })
                // Android restores the system LocaleList on configuration changes while no activity runs.
                Locale.setDefault(Locale.GERMAN)

                val notification = loadNaviampExternalPlaybackLabels()
                assertEquals("Queue", notification.queueTitle)
                assertEquals("Play", notification.transport[NaviampExternalTransportLabel.Play])
                assertEquals("Start Radio", loadNaviampVehiclePlaybackLabels().radio)
                assertEquals("Queue", surface.awaitLabels { it.queueTitle == "Queue" }.queueTitle)

                val settings = core.state.value.shell.general.interfaceSettings
                core.dispatch(NaviampCoreCommand.Settings.ChangeInterface(settings.copy(language = InterfaceLanguage.Spanish)))

                // Text already published to the native surface refreshes without new playback state.
                val refreshed = surface.awaitLabels { it.queueTitle == "Cola" }
                assertEquals("Iniciar radio", refreshed.actions[NaviampExternalPlaybackAction.StartRadio])
                assertEquals("Iniciar radio", loadNaviampVehiclePlaybackLabels().radio)

                core.dispatch(NaviampCoreCommand.Settings.ChangeInterface(settings.copy(language = InterfaceLanguage.System)))
                assertEquals("Warteschlange", surface.awaitLabels { it.queueTitle == "Warteschlange" }.queueTitle)
            } finally {
                core.close()
                scope.cancel()
            }
        }
    }

    @Test fun closingTheCoreReturnsResourceLookupsToTheSystemLanguage() = withSystemLocale(Locale.GERMAN) {
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val core = NaviampCore.create(scope, fakeCoreServices(), initialState = initialLanguage(InterfaceLanguage.English))
            assertEquals("Queue", loadNaviampExternalPlaybackLabels().queueTitle)
            core.close()
            scope.cancel()
            assertEquals("Warteschlange", loadNaviampExternalPlaybackLabels().queueTitle)
        }
    }

    @Test fun androidAutoRootSectionsFollowTheSelectedLanguage() = withSystemLocale(Locale.GERMAN) {
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val language = MutableStateFlow(InterfaceLanguage.English)
            val follower = NaviampResourceLanguage.follow(scope, language)
            try {
                val bridge = NaviampCoreExternalPlaybackBridge(MutableStateFlow(everyBrowseSection()), dispatch = {})
                Locale.setDefault(Locale.GERMAN)
                assertEquals(listOf(
                    "Playlists" to "Saved playlists",
                    "Recently Played" to "Recent tracks",
                    "Radio" to "Stations",
                    "Recent Albums" to "Recently played albums",
                    "Queue" to "3 tracks",
                    "Now Playing" to "Current playback",
                ), bridge.browseChildren(NaviampExternalMediaRootId).map { it.title to it.subtitle })

                language.value = InterfaceLanguage.Spanish
                val spanish = bridge.browseChildren(NaviampExternalMediaRootId).associate { it.mediaId to it.subtitle }
                assertEquals("Listas guardadas", spanish[NaviampExternalPlaylistsId])
                assertEquals("Reproducción actual", spanish[NaviampExternalNowPlayingId])

                language.value = InterfaceLanguage.System
                val german = bridge.browseChildren(NaviampExternalMediaRootId).associate { it.mediaId to it.title }
                assertEquals("Wiedergabelisten", german[NaviampExternalPlaylistsId])
            } finally {
                follower.cancel()
                scope.cancel()
            }
        }
    }

    @Test fun theNotificationChannelIsDescribedInTheSelectedLanguage() = withSystemLocale(Locale.GERMAN) {
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val follower = NaviampResourceLanguage.follow(scope, MutableStateFlow(InterfaceLanguage.English))
            try {
                Locale.setDefault(Locale.GERMAN)
                val labels = loadNaviampExternalPlaybackLabels()
                assertEquals("Playback", labels.playback)
                assertEquals("Playback controls", labels.notificationChannelDescription)
            } finally {
                follower.cancel()
                scope.cancel()
            }
        }
    }
}

private fun everyBrowseSection() = NaviampCoreState(shell = NaviampAppShellUiState(
    home = NaviampHomeScreenUi(SharedHomeUi(
        playlists = listOf(SharedMediaItemUi("playlist", "Mix", "")),
        recentlyPlayedTracks = listOf(SharedTrackRowUi("track", "Recent", "Artist")),
        recentAlbums = listOf(SharedMediaItemUi("album", "Album", "Artist")),
        stations = listOf(SharedHomeStationUi("library", "Library Radio", "")),
    )),
    nowPlaying = NowPlayingUi(id = "current", title = "Current", subtitle = "Artist", stateLabel = "Playing",
        backTo = listOf(NaviampNowPlayingItemUi("earlier", "Earlier", "Artist")),
        upNext = listOf(NaviampNowPlayingItemUi("later", "Later", "Artist"))),
))

private fun initialLanguage(language: InterfaceLanguage): NaviampCoreInitialState {
    val initial = NaviampCoreInitialState()
    val shell = initial.product.shell
    return initial.copy(product = initial.product.copy(shell = shell.copy(general = shell.general.copy(
        interfaceSettings = shell.general.interfaceSettings.copy(language = language),
    ))))
}

private fun withSystemLocale(locale: Locale, block: () -> Unit) {
    val original = Locale.getDefault()
    Locale.setDefault(locale)
    try { block() } finally { Locale.setDefault(original) }
}

private class RecordingSurface : NaviampExternalPlaybackSurface<Unit> {
    @Volatile private var published: List<NaviampExternalPlaybackLabels> = emptyList()

    override fun attach(command: (NaviampExternalPlaybackSurfaceCommand) -> Boolean, audioEvent: (NaviampExternalPlaybackAudioEvent) -> Unit) = Unit
    override fun decodeArtwork(bytes: ByteArray) = Unit
    override fun publish(snapshot: NaviampExternalPlaybackSnapshot, actions: Set<NaviampExternalPlaybackSurfaceAction>, artwork: Unit?, labels: NaviampExternalPlaybackLabels) {
        published = published + labels
    }
    override fun close() = Unit

    suspend fun awaitLabels(matches: (NaviampExternalPlaybackLabels) -> Boolean): NaviampExternalPlaybackLabels = withTimeout(10_000) {
        while (published.lastOrNull()?.let(matches) != true) delay(10)
        published.last()
    }
}
