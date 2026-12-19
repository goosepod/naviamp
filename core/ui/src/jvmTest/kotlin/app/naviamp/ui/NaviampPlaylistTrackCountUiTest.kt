package app.naviamp.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import app.naviamp.domain.Playlist
import app.naviamp.domain.settings.InterfaceLanguage
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class NaviampPlaylistTrackCountUiTest {
    private val playlistsActions = NaviampPlaylistsActions(
        onRefresh = {},
        onSortModeChanged = {},
        smartPlaylist = NaviampSmartPlaylistActions(
            onSave = {},
            onUpdate = { _, _ -> },
            onSaveWithPassword = { _, _ -> },
            onUpdateWithPassword = { _, _, _ -> },
            onLoad = { error("Not used") },
            onLoadWithPassword = { _, _ -> error("Not used") },
        ),
    )

    private fun playlist(trackCount: Int) =
        Playlist("road", "Road Trip", trackCount).toSharedMediaItemUi(coverArtUrl = { null })

    private fun ComposeUiTest.inGerman(content: @Composable () -> Unit) = setContent {
        NaviampLocaleEnvironment(InterfaceLanguage.German, createNaviampLocaleEffect()) { content() }
    }

    private fun ComposeUiTest.assertNoEnglishCount() =
        assertTrue(onAllNodesWithText("tracks", substring = true).fetchSemanticsNodes().isEmpty())

    @Test fun playlistListShowsTheTrackCountInTheSelectedLanguage() = runComposeUiTest {
        inGerman { list(playlist(1)) }

        onNodeWithText("1 Titel").assertExists()
        assertNoEnglishCount()
    }

    @Test fun playlistHeaderShowsTheTrackCountInTheSelectedLanguage() = runComposeUiTest {
        val playlist = playlist(1)
        inGerman { detail(playlist, tracks = 1) }

        onNodeWithText("1 Titel").assertExists()
        assertNoEnglishCount()
    }

    @Test fun listShuffleNeedsMoreThanOneTrack() = runComposeUiTest {
        var shown by mutableStateOf(playlist(1))
        setContent { list(shown) }

        onAllNodesWithContentDescription("Play playlist in random order")[0].assertIsNotEnabled()
        shown = playlist(2)
        waitForIdle()
        onAllNodesWithContentDescription("Play playlist in random order")[0].assertIsEnabled()
    }

    @Composable
    private fun list(playlist: SharedMediaItemUi) {
        NaviampPlaylistsContent(
            colors = NaviampColors(),
            screen = NaviampPlaylistsScreenUi(playlists = listOf(playlist)),
            actions = playlistsActions,
            mediaActions = NaviampMediaActions(onTrackAction = {}, onMediaItemAction = {}),
            playlistChoices = emptyList(),
        )
    }

    @Composable
    private fun detail(playlist: SharedMediaItemUi, tracks: Int) {
        val rows = (1..tracks).map { SharedTrackRowUi(id = "t$it", title = "Track $it", subtitle = "Artist", meta = "3:00") }
        NaviampPlaylistDetailContent(
            colors = NaviampColors(),
            screen = NaviampPlaylistDetailScreenUi(
                selectedPlaylist = playlist,
                detail = SharedPlaylistDetailUi(playlist, rows),
            ),
            actions = NaviampPlaylistDetailActions({}, {}, { _, _, _ -> }, {}),
            playlistsActions = playlistsActions,
            playlistChoices = emptyList(),
        )
    }
}
