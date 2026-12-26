package app.naviamp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import app.naviamp.domain.settings.CacheSettings
import app.naviamp.domain.settings.DefaultAudioCacheBytes
import app.naviamp.domain.settings.DefaultDownloadStorageBytes
import app.naviamp.domain.settings.DownloadedTrackPlayback
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.domain.settings.StreamQualityPreference
import app.naviamp.ui.generated.resources.*
import org.jetbrains.compose.resources.stringResource

private const val GiB = 1024L * 1024L * 1024L
internal val PrefetchDepthOptions = listOf(0, 3, 5, 10, 15, 25)
internal val AudioCacheBudgetOptions =
    listOf(DefaultAudioCacheBytes, GiB / 2, GiB, 2 * GiB, 5 * GiB, 10 * GiB, 20 * GiB)
internal val DownloadBudgetOptions =
    listOf(DefaultDownloadStorageBytes, GiB, 2 * GiB, 5 * GiB, 10 * GiB, 25 * GiB, 50 * GiB, 100 * GiB)

@Composable
internal fun NaviampSettingsDownloadsCachePage(
    context: NaviampSettingsContext,
    downloadsDiagnostics: NaviampDiagnosticsUi,
    audioCacheDiagnostics: NaviampDiagnosticsUi,
    downloadLocations: List<NaviampStorageLocationUi>,
    selectedDownloadLocationId: String?,
    audioCacheLocations: List<NaviampStorageLocationUi>,
    selectedAudioCacheLocationId: String?,
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
    onCacheSettingsChanged: (CacheSettings) -> Unit,
    onDownloadLocationChanged: (NaviampStorageLocationUi) -> Unit,
    onAudioCacheLocationChanged: (NaviampStorageLocationUi) -> Unit,
    onOpenNested: (NaviampSettingId) -> Unit,
) {
    val playback = context.playback
    val cache = context.cache.normalized()
    fun write(updated: CacheSettings) = onCacheSettingsChanged(updated.normalized())

    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        NaviampSettingsSectionCards(NaviampSettingsCategory.DownloadsCache, context) { setting ->
            val id = setting.id
            val title = stringResource(setting.title)
            val enabled = setting.enabled(context)
            val summary = setting.summaryText(context)
            when (id) {
                // Codec and bitrate are chosen together, on a page of their own.
                NaviampSettingIds.DownloadsQuality -> NaviampSettingActionRow(
                    id, title, summary, setting.value(context)?.resolve(),
                ) { onOpenNested(id) }

                NaviampSettingIds.DownloadsPlaybackPreference -> NaviampSettingChoiceRow(
                    id, title, summary,
                    options = DownloadedTrackPlayback.entries,
                    selected = playback.downloadedTrackPlayback,
                    label = { it.settingLabel().resolve() },
                    description = { stringResource(it.explanation) },
                ) { onPlaybackSettingsChanged(playback.copy(downloadedTrackPlayback = it)) }

                NaviampSettingIds.DownloadsMobileData -> NaviampSettingToggleRow(
                    id, title, summary, playback.allowMobileDownloads,
                ) { onPlaybackSettingsChanged(playback.copy(allowMobileDownloads = it)) }

                NaviampSettingIds.DownloadsOfflineMode -> NaviampSettingToggleRow(
                    id, title, summary, cache.offlineModeEnabled,
                ) { write(cache.copy(offlineModeEnabled = it)) }

                NaviampSettingIds.DownloadsStorageBudget -> NaviampSettingChoiceRow(
                    id, title, summary,
                    options = DownloadBudgetOptions,
                    selected = cache.maxDownloadBytes,
                    label = { it.storageBytesLabel() },
                ) { write(cache.copy(maxDownloadBytes = it)) }

                NaviampSettingIds.DownloadsLocation -> StorageLocationRow(
                    id, title, summary, downloadLocations, selectedDownloadLocationId, onDownloadLocationChanged,
                )

                NaviampSettingIds.DownloadsStorageSummary ->
                    NaviampSettingInfoRow(id, title, downloadsDiagnostics.storageValue("Downloads"))

                NaviampSettingIds.CacheEnabled -> NaviampSettingToggleRow(
                    id, title, summary, cache.audioCachingEnabled,
                ) { write(cache.copy(audioCachingEnabled = it)) }

                NaviampSettingIds.CachePrefetchUnmetered -> NaviampSettingChoiceRow(
                    id, title, summary,
                    options = PrefetchDepthOptions,
                    selected = cache.unmeteredAudioPrefetchDepth,
                    label = { prefetchDepthSettingLabel(it).resolve() },
                    enabled = enabled,
                ) { write(cache.copy(unmeteredAudioPrefetchDepth = it)) }

                NaviampSettingIds.CachePrefetchMetered -> NaviampSettingChoiceRow(
                    id, title, summary,
                    options = PrefetchDepthOptions,
                    selected = cache.meteredAudioPrefetchDepth,
                    label = { prefetchDepthSettingLabel(it).resolve() },
                    enabled = enabled,
                ) { write(cache.copy(meteredAudioPrefetchDepth = it)) }

                NaviampSettingIds.CacheStorageBudget -> NaviampSettingChoiceRow(
                    id, title, summary,
                    options = AudioCacheBudgetOptions,
                    selected = cache.maxAudioCacheBytes,
                    label = { it.storageBytesLabel() },
                ) { write(cache.copy(maxAudioCacheBytes = it)) }

                NaviampSettingIds.CacheLocation -> StorageLocationRow(
                    id, title, summary, audioCacheLocations, selectedAudioCacheLocationId, onAudioCacheLocationChanged,
                )

                NaviampSettingIds.CacheStorageSummary ->
                    NaviampSettingInfoRow(id, title, audioCacheDiagnostics.storageValue("Audio cache"))
            }
        }
    }
}

/** Saved file quality. With files already downloaded, a change first asks what happens to them. */
@Composable
internal fun NaviampDownloadQualityEditor(
    colors: NaviampColors,
    playbackSettings: PlaybackSettings,
    downloadBytes: Long,
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
    onPlaybackSettingsChangedAndRedownload: (PlaybackSettings) -> Unit,
) {
    var pending by remember { mutableStateOf<StreamQualityPreference?>(null) }

    QualityBitrateOptions(
        colors = colors,
        preference = playbackSettings.downloadQuality,
        onPreferenceChanged = { preference ->
            val quality = preference.normalized()
            if (downloadBytes > 0L && quality != playbackSettings.downloadQuality.normalized()) {
                pending = quality
            } else {
                onPlaybackSettingsChanged(playbackSettings.copy(downloadQuality = quality))
            }
        },
    )

    pending?.let { quality ->
        // Applied to the settings as they are now, which may have changed while the dialog was open.
        fun confirm(write: (PlaybackSettings) -> Unit) {
            pending = null
            write(playbackSettings.copy(downloadQuality = quality))
        }
        NaviampPopupPresence()
        NaviampAlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(stringResource(Res.string.settings_downloads_change_quality_title)) },
            text = { Text(stringResource(Res.string.settings_downloads_change_quality_message)) },
            confirmButton = {
                TextButton(onClick = { confirm(onPlaybackSettingsChanged) }) {
                    Text(stringResource(Res.string.settings_downloads_keep_existing))
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { confirm(onPlaybackSettingsChangedAndRedownload) }) {
                        Text(stringResource(Res.string.settings_downloads_redownload))
                    }
                    TextButton(onClick = { pending = null }) { Text(stringResource(Res.string.common_cancel)) }
                }
            },
        )
    }
}

@Composable
private fun StorageLocationRow(
    id: NaviampSettingId,
    title: String,
    summary: String?,
    locations: List<NaviampStorageLocationUi>,
    selectedLocationId: String?,
    onLocationChanged: (NaviampStorageLocationUi) -> Unit,
) {
    val selected = locations.firstOrNull { it.id == selectedLocationId } ?: locations.firstOrNull() ?: return
    NaviampSettingChoiceRow(
        id, title, summary,
        options = locations,
        selected = selected,
        label = { it.displayLabel() },
        description = { it.path },
        onSelected = onLocationChanged,
    )
}

private fun NaviampDiagnosticsUi.storageValue(label: String): String? =
    sections.firstOrNull { it.title == "Storage" }?.rows?.firstOrNull { it.first == label }?.second

private val DownloadedTrackPlayback.explanation
    get() = when (this) {
        DownloadedTrackPlayback.PreferDownloaded -> Res.string.settings2_prefer_downloads_subtitle
        DownloadedTrackPlayback.PreferServer -> Res.string.settings2_prefer_server_subtitle
    }
