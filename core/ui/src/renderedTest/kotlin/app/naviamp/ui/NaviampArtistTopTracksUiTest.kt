package app.naviamp.ui

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.naviamp.domain.settings.*
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class NaviampArtistTopTracksUiTest {
    @Test fun artistSettingsAlignAtNarrowWidth() = verifyArtistSettingsLayout(320)
    @Test fun artistSettingsAlignAtWideWidth() = verifyArtistSettingsLayout(960)

    private fun verifyArtistSettingsLayout(width: Int) = runLibraryRadioSettingsTest(
        LibraryRadioSettingsHarness(InterfaceSettings(artistTopTracksLimit = 50)),
    ) { ui ->
        with(ui) {
            this@runLibraryRadioSettingsTest.density = Density(1f)
            this@runLibraryRadioSettingsTest.width = width
            height = 600
            openPage()
            open(NaviampSettingIds.LibraryArtistInformation)
            val limit = NaviampSettingIds.LibraryArtistTopTracksLimit
            row(limit).performScrollTo()
            val track = slider(limit).fetchSemanticsNode().boundsInRoot
            val control = row(limit).fetchSemanticsNode().boundsInRoot
            val toggleRow = row(NaviampSettingIds.LibraryArtistTopTracks).fetchSemanticsNode().boundsInRoot
            val viewport = onNodeWithTag(NaviampSettingsDetailTag).fetchSemanticsNode().boundsInRoot
            val title = onNodeWithText("Maximum Top Tracks", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val value = onNodeWithText("50 tracks", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val toggle = onNodeWithText("Show Top Tracks on artist pages", useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            fun aligned(expected: Float, actual: Float) = assertTrue(kotlin.math.abs(expected - actual) <= 1f,
                "Expected aligned edges: $expected and $actual at width $width")
            aligned(toggle.left, title.left)
            aligned(toggleRow.left, control.left)
            aligned(toggleRow.right, control.right)
            // The value ends as far inside the row as the title starts.
            aligned(title.left - control.left, control.right - value.right)
            assertTrue(track.left >= viewport.left && track.right <= viewport.right)
            open(NaviampSettingIds.LibraryArtistPlaylists)
            // Leaving the page and coming back keeps what was chosen.
            // Beside the sidebar there is no Back; another category is chosen instead.
            if (width < 760) {
                pressBack()
            } else {
                onNodeWithTag(NaviampSettingsCategory.Playback.id).performScrollTo().performClick()
                waitForIdle()
            }
            row(limit).assertDoesNotExist()
            onNodeWithTag(NaviampSettingsCategory.LibraryRadio.id).performScrollTo().performClick()
            waitForIdle()
            slider(limit).assertIsEnabled()
            runOnIdle {
                assertFalse(settings.showArtistInformation)
                assertFalse(settings.showArtistPlaylists)
                assertTrue(settings.showArtistTopTracks)
                assertEquals(50, settings.artistTopTracksLimit)
            }
        }
    }

    @Test fun experienceAllowsEveryFiveTrackStepAndDisablesTheLimitWhenHidden() = runLibraryRadioSettingsTest(
        LibraryRadioSettingsHarness(InterfaceSettings(showArtistInformation = false)),
    ) { ui ->
        with(ui) {
            openPage()
            val slider = slider(NaviampSettingIds.LibraryArtistTopTracksLimit)
            for ((index, limit) in ArtistTopTracksLimits.withIndex()) {
                slider.performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(index.toFloat()) }
                runOnIdle { assertEquals(limit, settings.artistTopTracksLimit) }
            }
            open(NaviampSettingIds.LibraryArtistTopTracks)
            slider.assertIsNotEnabled()
            runOnIdle { assertFalse(settings.showArtistTopTracks); assertFalse(settings.showArtistInformation) }
            open(NaviampSettingIds.LibraryArtistTopTracks)
            slider.assertIsEnabled()
            runOnIdle { assertEquals(50, settings.artistTopTracksLimit) }
        }
    }

    @Test fun hiddenSectionSuppressesItsTracksAndErrorWithoutHidingDiscography() = runComposeUiTest {
        val visible = mutableStateOf(false)
        setContent {
            Box(Modifier.width(480.dp).height(640.dp)) {
                NaviampArtistDetailContent(NaviampColors(), NaviampArtistDetailScreenUi(detail = SharedArtistDetailUi(
                    artist = SharedMediaItemUi("artist", "Artist", ""), albums = emptyList(),
                    popularTracksVisible = visible.value,
                    popularTracks = listOf(SharedTrackRowUi("top", "Top track", "Artist")),
                    popularTracksStatus = NaviampLabel.Resolved("Discovery failed"),
                )), albumCollectionLayout = AlbumCollectionLayout.List, albumSortOrder = AlbumSortOrder.Title,
                    groupAlbumsByReleaseType = true, actions = NaviampArtistDetailActions({}, {}, {}, {}))
            }
        }
        onNodeWithText("Top track").assertDoesNotExist()
        onNodeWithText("Discovery failed").assertDoesNotExist()
        onNodeWithText("DISCOGRAPHY").assertExists()
        runOnIdle { visible.value = true }
        onNodeWithText("Top track").performScrollTo().assertIsDisplayed()
        onNodeWithText("Discovery failed").assertExists()
    }

    @Test fun televisionAlsoHidesTopTracks() = runComposeUiTest {
        val visible = mutableStateOf(false)
        setContent {
            Box(Modifier.width(960.dp).height(720.dp)) {
                TelevisionArtistDetail(
                    screen = NaviampArtistDetailScreenUi(detail = SharedArtistDetailUi(
                        artist = SharedMediaItemUi("artist", "Artist", ""), albums = emptyList(),
                        popularTracksVisible = visible.value,
                        popularTracks = listOf(SharedTrackRowUi("top", "Top track", "Artist")),
                    )), colors = NaviampColors(), actions = NaviampArtistDetailActions({}, {}, {}, {}),
                    topNavigationFocusRequester = androidx.compose.runtime.remember { androidx.compose.ui.focus.FocusRequester() },
                )
            }
        }
        onNodeWithText("Top track").assertDoesNotExist()
        runOnIdle { visible.value = true }
        onNodeWithText("Top track").performScrollTo().assertIsDisplayed()
    }

    @Test fun sharedMapperAppliesTheMaximumAndVisibilityForEveryHost() {
        val artist = app.naviamp.domain.Artist(app.naviamp.domain.ArtistId("artist"), "Artist")
        val tracks = (1..60).map { index -> app.naviamp.domain.Track(
            id = app.naviamp.domain.TrackId("$index"), title = "Track $index", artistName = "Artist",
            albumTitle = "Album", durationSeconds = 180, coverArtId = null, audioInfo = null, replayGain = null) }
        val detail = app.naviamp.domain.ArtistDetails(artist, emptyList(), null)
        for (limit in ArtistTopTracksLimits) {
            assertEquals(limit, detail.toSharedArtistDetailUi(coverArtUrl = { null }, popularTracks = tracks, artistTopTracksLimit = limit).popularTracks.size)
        }
        val hidden = detail.toSharedArtistDetailUi(coverArtUrl = { null }, popularTracks = tracks, popularTracksStatus = NaviampLabel.Resolved("Failure"), showArtistTopTracks = false)
        assertFalse(hidden.popularTracksVisible)
        assertTrue(hidden.popularTracks.isEmpty())
        assertNull(hidden.popularTracksStatus)
    }
}
