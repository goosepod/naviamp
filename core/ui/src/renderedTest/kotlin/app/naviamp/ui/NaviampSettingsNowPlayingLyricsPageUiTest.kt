package app.naviamp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.naviamp.domain.settings.CacheSettings
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.LyricsDisplayPreference
import app.naviamp.domain.settings.LyricsSourcePreference
import app.naviamp.domain.settings.LyricsTimingPreference
import app.naviamp.domain.settings.NowPlayingAlbumYearPreference
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.domain.settings.TrackSwipeAction
import app.naviamp.domain.settings.TrackSwipeSettings
import app.naviamp.domain.settings.normalizedLyricsSearchOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull

@OptIn(ExperimentalTestApi::class)
class NaviampSettingsNowPlayingLyricsPageUiTest {
    private val back = NaviampSystemBackDispatcher()
    private val preview = NaviampSettingsLivePreview()
    private val interfaceWrites = mutableListOf<InterfaceSettings>()
    private val playbackWrites = mutableListOf<PlaybackSettings>()
    private val cacheWrites = mutableListOf<CacheSettings>()
    private var settings by mutableStateOf(InterfaceSettings())
    private var playback by mutableStateOf(PlaybackSettings())
    private var cache by mutableStateOf(CacheSettings())
    private var softwareVolume by mutableStateOf(true)
    private var request by mutableStateOf<NaviampSettingsRequest?>(null)

    @Test fun theYearFormatNeedsTheAlbumYear() = runComposeUiTest {
        settings = settings.copy(nowPlaying = settings.nowPlaying.copy(showAlbumYear = false))
        openPage()
        row(NaviampSettingIds.NowPlayingAlbumYearFormat).assertIsNotEnabled()
            .assertTextContains("Turn on “Show album year” to use this setting.")
        row(NaviampSettingIds.NowPlayingShowAlbumYear).performClick()
        waitForIdle()
        row(NaviampSettingIds.NowPlayingAlbumYearFormat).assertIsEnabled()
        choose(NaviampSettingIds.NowPlayingAlbumYearFormat, "Release year")
        assertEquals(NowPlayingAlbumYearPreference.Release, interfaceWrites.last().nowPlaying.albumYearPreference)
    }

    @Test fun theVolumeBarNeedsSoftwareVolume() = runComposeUiTest {
        openPage()
        row(NaviampSettingIds.NowPlayingShowVolumeBar).assertExists()
        softwareVolume = false
        waitForIdle()
        row(NaviampSettingIds.NowPlayingShowVolumeBar).assertDoesNotExist()
        assertNothingWritten()
    }

    @Test fun waveformDetailNeedsGeneration() = runComposeUiTest {
        openPage()
        row(NaviampSettingIds.NowPlayingWaveformDetail).assertIsEnabled()
        row(NaviampSettingIds.NowPlayingWaveforms).assertIsOn().performClick()
        waitForIdle()
        row(NaviampSettingIds.NowPlayingWaveformDetail).assertIsNotEnabled()
            .assertTextContains("Turn on “Generate Waveforms” to use this setting.")
        assertEquals(false, cacheWrites.single().waveformsEnabled)
        row(NaviampSettingIds.NowPlayingWaveforms).performClick()
        waitForIdle()
        choose(NaviampSettingIds.NowPlayingWaveformDetail, "250 steps")
        assertEquals(250, cacheWrites.last().waveformBucketCount)
    }

    @Test fun togglesWriteTheirOwnField() = runComposeUiTest {
        openPage()
        val start = settings.nowPlaying
        val toggles = listOf(
            NaviampSettingIds.NowPlayingFillArtwork to start.copy(fillArtworkArea = !start.fillArtworkArea),
            NaviampSettingIds.NowPlayingShowTrackCover to start.copy(showTrackCover = !start.showTrackCover),
            NaviampSettingIds.NowPlayingShowAudioInfo to start.copy(showAudioInfo = !start.showAudioInfo),
            NaviampSettingIds.NowPlayingShowPlaybackSource to start.copy(showPlaybackSource = !start.showPlaybackSource),
            NaviampSettingIds.NowPlayingShowVolumeBar to start.copy(showVolumeBar = !start.showVolumeBar),
            NaviampSettingIds.NowPlayingScrollTitle to start.copy(scrollTrackTitle = !start.scrollTrackTitle),
            NaviampSettingIds.NowPlayingScrollArtist to start.copy(scrollArtistName = !start.scrollArtistName),
            NaviampSettingIds.NowPlayingScrollAlbum to start.copy(scrollAlbumName = !start.scrollAlbumName),
        )
        toggles.forEach { (id, expected) ->
            settings = InterfaceSettings()
            waitForIdle()
            row(id).performClick()
            waitForIdle()
            assertEquals(expected, interfaceWrites.last().nowPlaying, id.value)
        }
        assertEquals(toggles.size, interfaceWrites.size)
    }

    @Test fun splitOpacityPreviewsWhileDraggedAndWritesOnceOnRelease() = runComposeUiTest {
        openPage()
        val slider = onNode(
            hasAnyAncestor(hasTestTag(NaviampSettingIds.NowPlayingSplitBackgroundOpacity.value)) and
                SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo),
        )
        val before = settings.nowPlaying.splitPaneBackgroundOpacityPercent
        slider.performTouchInput {
            down(center)
            moveTo(Offset(left + 2f, centerY))
        }
        waitForIdle()
        assertNothingWritten()
        val dragged = preview.applyTo(settings).nowPlaying.splitPaneBackgroundOpacityPercent
        assertNotEquals(before, dragged)
        slider.performTouchInput { up() }
        waitForIdle()
        assertEquals(listOf(dragged), interfaceWrites.map { it.nowPlaying.splitPaneBackgroundOpacityPercent })
    }

    @Test fun lyricsChoicesWriteTheirOwnFields() = runComposeUiTest {
        playback = PlaybackSettings(preferSyncedLyrics = true, preferWordSyncedLyrics = true)
        openPage()
        row(NaviampSettingIds.LyricsDownloadTiming).performClick()
        option("Line-Synced").assertTextContains("Prefer timed lines; word timing is displayed as line timing.").performClick()
        waitForIdle()
        assertEquals(
            PlaybackSettings(lyricsTimingPreference = LyricsTimingPreference.LineSynced),
            playbackWrites.last(),
        )
        choose(NaviampSettingIds.LyricsDisplayTiming, "Plain")
        assertEquals(LyricsDisplayPreference.Plain, playbackWrites.last().lyricsDisplayPreference)
        val online = playback.lrclibLyricsEnabled
        row(NaviampSettingIds.LyricsOnline).performClick()
        assertEquals(!online, playbackWrites.last().lrclibLyricsEnabled)
    }

    @Test fun theSearchOrderIsADestinationThatKeepsItsMoveActions() = runComposeUiTest {
        openPage()
        row(NaviampSettingIds.LyricsSearchOrder).assertTextContains("Server, Embedded, Online").performClick()
        waitForIdle()
        val rows = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)).fetchSemanticsNodes()
        assertEquals(3, rows.size)
        runOnIdle { rows[1].config[SemanticsActions.CustomActions].first { it.label == "Move up" }.action() }
        waitForIdle()
        assertEquals(
            listOf(LyricsSourcePreference.Embedded, LyricsSourcePreference.Provider),
            playbackWrites.single().lyricsSearchOrder.normalizedLyricsSearchOrder().take(2),
        )
        pressBack()
        row(NaviampSettingIds.LyricsSearchOrder).assertTextContains("Embedded, Server, Online")
    }

    @Test fun aSwipeSlotWritesOnlyItselfAndOffersItsOwnActions() = runComposeUiTest {
        openPage()
        swipeEntry().performClick()
        waitForIdle()
        row(NaviampSettingIds.NowPlayingSwipeQueueLeft).performScrollTo().performClick()
        option("Add to Queue").assertDoesNotExist()
        option("Remove").assertExists()
        option("Play Next").assertTextContains("Insert or move the track", substring = true).performScrollTo().performClick()
        waitForIdle()
        assertEquals(
            TrackSwipeSettings().copy(queueLeft = TrackSwipeAction.PlayNext),
            interfaceWrites.single().trackSwipes,
        )
    }

    @Test fun aRequestForASwipeSlotOpensTheSwipePage() = runComposeUiTest {
        setContent { Settings() }
        request = NaviampSettingsRequest(
            NaviampSettingsCategory.NowPlayingLyrics, NaviampSettingIds.NowPlayingSwipeDownloadsLeft,
        )
        waitForIdle()
        row(NaviampSettingIds.NowPlayingSwipeDownloadsLeft).assertIsDisplayed()
        onNode(isHeading() and hasText("Swipe Actions")).assertExists()
        pressBack()
        row(NaviampSettingIds.NowPlayingFillArtwork).assertExists()
    }

    private fun assertNothingWritten() {
        assertEquals(emptyList(), interfaceWrites)
        assertEquals(emptyList(), playbackWrites)
        assertEquals(emptyList(), cacheWrites)
    }

    private fun ComposeUiTest.openPage() {
        setContent { Settings() }
        onNodeWithTag(NaviampSettingsCategory.NowPlayingLyrics.id).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.row(id: NaviampSettingId) = onNodeWithTag(id.value)

    private fun ComposeUiTest.swipeEntry() = onNodeWithTag(NaviampSettingsSections.SwipeActions.id)

    private fun ComposeUiTest.option(name: String) = onNode(hasText(name) and hasClickAction() and hasAnyAncestor(isPopup()))

    private fun ComposeUiTest.choose(id: NaviampSettingId, option: String) {
        row(id).performClick()
        option(option).performScrollTo().performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.pressBack() {
        runOnIdle { assertNotNull(back.currentHandler).invoke() }
        waitForIdle()
    }

    /** Half density, so that the whole page fits in the test window. */
    @Composable
    private fun Settings() = CompositionLocalProvider(
        LocalDensity provides Density(0.5f, 1f),
        LocalNaviampSystemBackDispatcher provides back,
        LocalNaviampSettingsLivePreview provides preview,
    ) {
        Box(Modifier.requiredSize(390.dp, 1500.dp)) {
            NaviampSharedSettingsContent(
                colors = NaviampColors.Dark,
                interfaceSettings = settings,
                playbackSettings = playback,
                cacheSettings = cache,
                onEditConnection = {}, onNewConnection = {}, onEditSavedConnection = {}, onConnectSavedConnection = {},
                onRequestDeleteSavedConnection = {}, onCancelDeleteSavedConnection = {}, onDeleteSavedConnection = {}, onConnectionFormChanged = {}, onConnect = {}, onCancelConnectionForm = {},
                onInterfaceSettingsChanged = { interfaceWrites += it; settings = it },
                onPlaybackSettingsChanged = { playbackWrites += it; playback = it },
                onPlaybackSettingsChangedAndRedownload = { error("Unexpected download change") },
                onCacheSettingsChanged = { cacheWrites += it; cache = it },
                onDownloadLocationChanged = {}, onAudioCacheLocationChanged = {},
                showSoftwareVolumePreference = softwareVolume,
                categoryRequest = request,
                onCategoryRequestShown = { request = null },
            )
        }
    }
}
