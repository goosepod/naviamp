package app.naviamp.presentation

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import app.naviamp.domain.cache.StorageCacheStats
import app.naviamp.ui.NaviampColors
import app.naviamp.ui.NaviampSettingId
import app.naviamp.ui.NaviampSettingIds
import app.naviamp.ui.NaviampSettingsCategory
import app.naviamp.ui.NaviampSettingsRequest
import app.naviamp.ui.NaviampSharedSettingsContent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class NaviampCoreSettingsStoragePresentationTest {
    @Test
    fun bothSettingsPagesRenderLiveTotalsAndRefreshStopsWhenSettingsCloses() = runComposeUiTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var reads = 0
        var stats = StorageCacheStats(audioBytes = 247L * 1024 * 1024, downloadBytes = 613L * 1024 * 1024)
        val core = NaviampCore.create(scope, fakeCoreServices().copy(
            diagnostics = NaviampCoreDiagnosticsPort {
                reads++
                NaviampCoreDiagnosticsSnapshot(storage = stats)
            },
        ))
        val visible = mutableStateOf(false)
        fun total(id: NaviampSettingId) = onNodeWithTag(id.value).performScrollTo()
        try {
            setContent {
                NaviampCoreSettingsStorageRefresh(core, visible.value)
                if (visible.value) {
                    val shell = core.state.collectAsState().value.shell
                    NaviampSharedSettingsContent(
                        colors = NaviampColors(),
                        playbackSettings = shell.playback.settings,
                        cacheSettings = shell.cache.settings,
                        downloadsDiagnostics = shell.cache.downloadsDiagnostics,
                        audioCacheDiagnostics = shell.cache.audioCacheDiagnostics,
                        downloadBytes = shell.playback.downloadBytes,
                        categoryRequest = NaviampSettingsRequest(NaviampSettingsCategory.DownloadsCache),
                        onEditConnection = {}, onNewConnection = {}, onEditSavedConnection = {},
                        onConnectSavedConnection = {}, onRequestDeleteSavedConnection = {}, onCancelDeleteSavedConnection = {}, onDeleteSavedConnection = {}, onConnectionFormChanged = {},
                        onConnect = {}, onCancelConnectionForm = {}, onInterfaceSettingsChanged = {},
                        onPlaybackSettingsChanged = {}, onPlaybackSettingsChangedAndRedownload = {},
                        onCacheSettingsChanged = {}, onDownloadLocationChanged = {}, onAudioCacheLocationChanged = {},
                    )
                }
            }
            waitForIdle()
            assertEquals(0, reads)
            runOnIdle { visible.value = true }
            waitForIdle()
            // Both cards of the Downloads & cache page show their own total.
            total(NaviampSettingIds.CacheStorageSummary).assertTextContains("247 MB")
            total(NaviampSettingIds.DownloadsStorageSummary).assertTextContains("613 MB")

            runOnIdle { stats = stats.copy(downloadBytes = 700L * 1024 * 1024) }
            waitUntil(timeoutMillis = 5_000) { core.state.value.shell.playback.downloadBytes == stats.downloadBytes }
            waitForIdle()
            total(NaviampSettingIds.DownloadsStorageSummary).assertTextContains("700 MB")

            runOnIdle { visible.value = false }
            waitForIdle()
            val stoppedAt = reads
            Thread.sleep(2_100)
            waitForIdle()
            assertEquals(stoppedAt, reads)

            runOnIdle {
                stats = StorageCacheStats()
                visible.value = true
            }
            waitForIdle()
            total(NaviampSettingIds.DownloadsStorageSummary).assertTextContains("0 B")
            total(NaviampSettingIds.CacheStorageSummary).assertTextContains("0 B")
        } finally {
            core.close()
            scope.cancel()
        }
    }
}
