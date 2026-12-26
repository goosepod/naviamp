package app.naviamp.ui

import app.naviamp.domain.settings.DownloadedTrackPlayback
import app.naviamp.ui.generated.resources.*

internal fun downloadsCacheSettingDefinitions(): List<NaviampSettingDefinition> =
    listOf(
        setting(
            NaviampSettingIds.DownloadsQuality, NaviampSettingsSections.Downloads,
            Res.string.settings_downloads_saved_files_title, NaviampSettingControl.Choice,
            aliases = listOf(Res.string.settings3_search_alias_bitrate, Res.string.settings_quality_bitrate_title),
            summary = Res.string.settings_downloads_saved_files_subtitle,
            value = { it.playback.downloadQuality.settingLabel() },
            options = { streamQualityOptionLabels() },
        ),
        setting(
            NaviampSettingIds.DownloadsPlaybackPreference, NaviampSettingsSections.Downloads,
            Res.string.settings_downloads_playback_title, NaviampSettingControl.Choice,
            value = { it.playback.downloadedTrackPlayback.settingLabel() },
            options = { DownloadedTrackPlayback.entries.map { it.settingLabel() } },
        ),
        setting(
            NaviampSettingIds.DownloadsMobileData, NaviampSettingsSections.Downloads,
            Res.string.settings_downloads_mobile_data, NaviampSettingControl.Toggle,
            available = { it.capabilities.showMobileNetworkQuality },
            value = { onOffLabel(it.playback.allowMobileDownloads) },
        ),
        setting(
            NaviampSettingIds.DownloadsOfflineMode, NaviampSettingsSections.Downloads,
            Res.string.settings_downloads_offline_mode, NaviampSettingControl.Toggle,
            aliases = listOf(Res.string.settings3_search_alias_offline),
            summary = Res.string.settings_downloads_offline_mode_subtitle,
            value = { onOffLabel(it.cache.offlineModeEnabled) },
        ),
        setting(
            NaviampSettingIds.DownloadsStorageBudget, NaviampSettingsSections.Downloads,
            Res.string.settings_downloads_storage_budget_title, NaviampSettingControl.Choice,
            value = { NaviampLabel.Resolved(it.cache.normalized().maxDownloadBytes.storageBytesLabel()) },
            options = { DownloadBudgetOptions.map { NaviampLabel.Resolved(it.storageBytesLabel()) } },
        ),
        setting(
            NaviampSettingIds.DownloadsLocation, NaviampSettingsSections.Downloads,
            Res.string.settings2_download_location, NaviampSettingControl.Choice,
            summary = Res.string.settings2_download_location_subtitle,
            available = { it.host.downloadLocations },
            options = { storageLocationOptionLabels() },
        ),
        setting(
            NaviampSettingIds.DownloadsStorageSummary, NaviampSettingsSections.Downloads,
            Res.string.settings_storage_title, NaviampSettingControl.Info,
        ),
        setting(
            NaviampSettingIds.CacheEnabled, NaviampSettingsSections.TemporaryCache,
            Res.string.settings_audio_cache_enable, NaviampSettingControl.Toggle,
            value = { onOffLabel(it.cache.audioCachingEnabled) },
        ),
        setting(
            NaviampSettingIds.CachePrefetchUnmetered, NaviampSettingsSections.TemporaryCache,
            Res.string.settings_audio_cache_prefetch_unmetered_title, NaviampSettingControl.Choice,
            aliases = listOf(Res.string.settings3_search_alias_buffer, Res.string.settings3_search_alias_prefetch),
            summary = Res.string.settings_audio_cache_prefetch_unmetered_subtitle,
            dependsOn = NaviampSettingIds.CacheEnabled,
            dependencyExplanation = Res.string.settings3_requires_on,
            enabled = { it.cache.audioCachingEnabled },
            value = { prefetchDepthSettingLabel(it.cache.normalized().unmeteredAudioPrefetchDepth) },
            options = { PrefetchDepthOptions.map(::prefetchDepthSettingLabel) },
        ),
        setting(
            NaviampSettingIds.CachePrefetchMetered, NaviampSettingsSections.TemporaryCache,
            Res.string.settings_audio_cache_prefetch_metered_title, NaviampSettingControl.Choice,
            aliases = listOf(Res.string.settings3_search_alias_buffer, Res.string.settings3_search_alias_prefetch),
            summary = Res.string.settings_audio_cache_prefetch_metered_subtitle,
            dependsOn = NaviampSettingIds.CacheEnabled,
            dependencyExplanation = Res.string.settings3_requires_on,
            enabled = { it.cache.audioCachingEnabled },
            value = { prefetchDepthSettingLabel(it.cache.normalized().meteredAudioPrefetchDepth) },
            options = { PrefetchDepthOptions.map(::prefetchDepthSettingLabel) },
        ),
        setting(
            NaviampSettingIds.CacheStorageBudget, NaviampSettingsSections.TemporaryCache,
            Res.string.settings_audio_cache_budget_title, NaviampSettingControl.Choice,
            value = { NaviampLabel.Resolved(it.cache.normalized().maxAudioCacheBytes.storageBytesLabel()) },
            options = { AudioCacheBudgetOptions.map { NaviampLabel.Resolved(it.storageBytesLabel()) } },
        ),
        setting(
            NaviampSettingIds.CacheLocation, NaviampSettingsSections.TemporaryCache,
            Res.string.settings2_cache_location, NaviampSettingControl.Choice,
            summary = Res.string.settings2_cache_location_subtitle,
            available = { it.host.cacheLocations },
            options = { storageLocationOptionLabels() },
        ),
        setting(
            NaviampSettingIds.CacheStorageSummary, NaviampSettingsSections.TemporaryCache,
            Res.string.settings_storage_title, NaviampSettingControl.Info,
        ),
    )
