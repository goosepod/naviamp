package app.naviamp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.naviamp.domain.settings.CacheSettings
import app.naviamp.domain.settings.DownloadedTrackPlayback
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.domain.settings.StreamQualityMode
import app.naviamp.domain.settings.StreamQualityPreference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class NaviampSettingsDownloadsCachePageUiTest {
    private val back = NaviampSystemBackDispatcher()
    private val playbackWrites = mutableListOf<PlaybackSettings>()
    private val redownloads = mutableListOf<PlaybackSettings>()
    private val cacheWrites = mutableListOf<CacheSettings>()
    private val locationWrites = mutableListOf<String>()
    private var playback by mutableStateOf(PlaybackSettings())
    private var cache by mutableStateOf(CacheSettings())
    private var downloadBytes by mutableStateOf(0L)
    private var mobile by mutableStateOf(true)
    private var locations by mutableStateOf(true)
    private var diagnostics by mutableStateOf(true)

    @Test fun downloadsAndTemporaryCacheAreSeparateCardsWithTheirOwnStorage() = runComposeUiTest {
        openPage()
        fun top(text: String) = onNode(isHeading() and hasText(text)).fetchSemanticsNode().positionInRoot.y
        fun top(id: NaviampSettingId) = row(id).fetchSemanticsNode().positionInRoot.y
        val downloads = top("Downloads")
        val temporary = top("Temporary cache")
        listOf(NaviampSettingIds.DownloadsOfflineMode, NaviampSettingIds.DownloadsStorageSummary)
            .forEach { assertTrue(top(it) in downloads..temporary, "${it.value} is outside Downloads") }
        assertTrue(top(NaviampSettingIds.CacheStorageSummary) > temporary)
        row(NaviampSettingIds.DownloadsStorageSummary).assertTextContains("613 MB")
        row(NaviampSettingIds.CacheStorageSummary).assertTextContains("247 MB")
    }

    @Test fun hostDependentRowsAreAbsentWithoutTheirSupport() = runComposeUiTest {
        mobile = false
        locations = false
        diagnostics = false
        openPage()
        listOf(
            NaviampSettingIds.DownloadsMobileData, NaviampSettingIds.DownloadsLocation, NaviampSettingIds.CacheLocation,
        ).forEach { row(it).assertDoesNotExist() }
        // The summaries stay, without a figure.
        row(NaviampSettingIds.DownloadsStorageSummary).assertExists()
        row(NaviampSettingIds.CacheStorageSummary).assertExists()
        onNodeWithText("613 MB", useUnmergedTree = true).assertDoesNotExist()
        onNodeWithText("247 MB", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun prefetchIsDisabledAndExplainedWhileCachingIsOff() = runComposeUiTest {
        cache = CacheSettings(audioCachingEnabled = false)
        openPage()
        listOf(NaviampSettingIds.CachePrefetchUnmetered, NaviampSettingIds.CachePrefetchMetered).forEach { id ->
            row(id).assertIsNotEnabled().assertTextContains("Turn on “Enable audio prefetch” to use this setting.")
        }
        row(NaviampSettingIds.CacheStorageBudget).assertIsEnabled()
        row(NaviampSettingIds.CacheEnabled).assertIsOff().performClick()
        waitForIdle()
        assertEquals(true, cacheWrites.single().audioCachingEnabled)
        row(NaviampSettingIds.CachePrefetchUnmetered).assertIsEnabled()
        row(NaviampSettingIds.CachePrefetchMetered).assertIsEnabled()
    }

    @Test fun togglesAndChoicesWriteTheirOwnField() = runComposeUiTest {
        openPage()
        row(NaviampSettingIds.DownloadsMobileData).performClick()
        assertEquals(PlaybackSettings(allowMobileDownloads = !PlaybackSettings().allowMobileDownloads), playbackWrites.last())
        playback = PlaybackSettings()
        choose(NaviampSettingIds.DownloadsPlaybackPreference, "Prefer server")
        assertEquals(DownloadedTrackPlayback.PreferServer, playbackWrites.last().downloadedTrackPlayback)

        row(NaviampSettingIds.DownloadsOfflineMode).performClick()
        waitForIdle()
        assertEquals(true, cacheWrites.last().offlineModeEnabled)
        choose(NaviampSettingIds.DownloadsStorageBudget, "5.0 GB")
        assertEquals(5L * GiB, cacheWrites.last().maxDownloadBytes)
        choose(NaviampSettingIds.CacheStorageBudget, "2.0 GB")
        assertEquals(2L * GiB, cacheWrites.last().maxAudioCacheBytes)
        choose(NaviampSettingIds.CachePrefetchUnmetered, "15 tracks")
        assertEquals(15, cacheWrites.last().unmeteredAudioPrefetchDepth)
        choose(NaviampSettingIds.CachePrefetchMetered, "Off")
        assertEquals(0, cacheWrites.last().meteredAudioPrefetchDepth)
        // Each write starts from the settings as they are.
        assertEquals(true, cacheWrites.last().offlineModeEnabled)

        choose(NaviampSettingIds.DownloadsLocation, "SD card")
        choose(NaviampSettingIds.CacheLocation, "SD card")
        assertEquals(listOf("download:card", "cache:card"), locationWrites)
    }

    @Test fun changingSavedQualityWithDownloadsPresentAsksFirst() = runComposeUiTest {
        downloadBytes = 10L
        openPage()
        openQualityEditor()
        chooseBitrate()
        onNodeWithText("Change saved file quality?").assertIsDisplayed()
        onNodeWithText("Keep existing").assertExists()
        onNodeWithText("Re-download").assertExists()
        onNodeWithText("Cancel").performClick()
        waitForIdle()
        assertNothingWritten()

        chooseBitrate()
        playback = playback.copy(volumePercent = 35)
        waitForIdle()
        onNodeWithText("Keep existing").performClick()
        waitForIdle()
        assertEquals(listOf(PlaybackSettings(volumePercent = 35, downloadQuality = Limited)), playbackWrites)
        assertEquals(emptyList(), redownloads)

        playback = PlaybackSettings()
        waitForIdle()
        chooseBitrate()
        onNodeWithText("Re-download").performClick()
        waitForIdle()
        assertEquals(listOf(PlaybackSettings(downloadQuality = Limited)), redownloads)
        assertEquals(1, playbackWrites.size)

        pressBack()
        row(NaviampSettingIds.DownloadsQuality).assertTextContains("MP3 192 kbps")
    }

    @Test fun changingSavedQualityWithoutDownloadsWritesAtOnce() = runComposeUiTest {
        openPage()
        openQualityEditor()
        chooseBitrate()
        onNodeWithText("Change saved file quality?").assertDoesNotExist()
        assertEquals(listOf(PlaybackSettings(downloadQuality = Limited)), playbackWrites)
    }

    @Test fun storedValuesBetweenTheChoicesAreShownAndLeftAlone() = runComposeUiTest {
        cache = CacheSettings(maxDownloadBytes = 3L * GiB, unmeteredAudioPrefetchDepth = 7)
        openPage()
        row(NaviampSettingIds.DownloadsStorageBudget).assertState("3.0 GB")
        row(NaviampSettingIds.CachePrefetchUnmetered).assertState("7 tracks")
        assertNothingWritten()
    }

    private fun assertNothingWritten() {
        assertEquals(emptyList(), playbackWrites)
        assertEquals(emptyList(), redownloads)
        assertEquals(emptyList(), cacheWrites)
        assertEquals(emptyList(), locationWrites)
    }

    private fun ComposeUiTest.openPage() {
        setContent { Settings() }
        onNodeWithTag(NaviampSettingsCategory.DownloadsCache.id).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.openQualityEditor() {
        row(NaviampSettingIds.DownloadsQuality).assertTextContains("Maximum").performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.chooseBitrate() {
        onNodeWithText("192 kbps").performScrollTo().performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.row(id: NaviampSettingId) = onNodeWithTag(id.value)

    private fun ComposeUiTest.choose(id: NaviampSettingId, option: String) {
        row(id).performClick()
        onNode(hasText(option) and hasClickAction() and hasAnyAncestor(isPopup())).performScrollTo().performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.pressBack() {
        runOnIdle { assertNotNull(back.currentHandler).invoke() }
        waitForIdle()
    }

    private fun SemanticsNodeInteraction.assertState(state: String) =
        assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, state))

    /** Half density, so that the whole page fits in the test window. */
    @Composable
    private fun Settings() = CompositionLocalProvider(
        LocalDensity provides Density(0.5f, 1f),
        LocalNaviampSystemBackDispatcher provides back,
    ) {
        val places = if (locations) {
            listOf(
                NaviampStorageLocationUi("internal", "Internal", "/internal"),
                NaviampStorageLocationUi("card", "SD card", "/card"),
            )
        } else {
            emptyList()
        }
        fun storage(vararg rows: Pair<String, String>) = NaviampDiagnosticsUi(
            if (diagnostics) listOf(NaviampDiagnosticsSectionUi("Storage", rows.toList())) else emptyList(),
        )
        Box(Modifier.requiredSize(390.dp, 1500.dp)) {
            NaviampSharedSettingsContent(
                colors = NaviampColors.Dark,
                playbackSettings = playback,
                cacheSettings = cache,
                downloadsDiagnostics = storage("Audio cache" to "1 MB", "Downloads" to "613 MB"),
                audioCacheDiagnostics = storage("Audio cache" to "247 MB"),
                downloadBytes = downloadBytes,
                showMobileNetworkQuality = mobile,
                downloadLocations = places,
                audioCacheLocations = places,
                onEditConnection = {}, onNewConnection = {}, onEditSavedConnection = {}, onConnectSavedConnection = {},
                onRequestDeleteSavedConnection = {}, onCancelDeleteSavedConnection = {}, onDeleteSavedConnection = {}, onConnectionFormChanged = {}, onConnect = {}, onCancelConnectionForm = {},
                onInterfaceSettingsChanged = { error("Unexpected interface change") },
                onPlaybackSettingsChanged = { playbackWrites += it; playback = it },
                onPlaybackSettingsChangedAndRedownload = { redownloads += it; playback = it },
                onCacheSettingsChanged = { cacheWrites += it; cache = it },
                onDownloadLocationChanged = { locationWrites += "download:${it.id}" },
                onAudioCacheLocationChanged = { locationWrites += "cache:${it.id}" },
            )
        }
    }

    private companion object {
        const val GiB = 1024L * 1024L * 1024L
        val Limited = StreamQualityPreference(mode = StreamQualityMode.Transcode, bitrateKbps = 192)
    }
}
