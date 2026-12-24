package app.naviamp.ui

import app.naviamp.domain.settings.AudioOutputDevicePreference
import app.naviamp.domain.settings.SampleRateConverter
import app.naviamp.domain.settings.SampleRateMatching
import app.naviamp.ui.generated.resources.*

internal fun audioQualitySettingDefinitions(): List<NaviampSettingDefinition> =
    listOf(
        setting(
            NaviampSettingIds.AudioQualityWifi, NaviampSettingsSections.StreamingQuality,
            Res.string.settings_quality_wifi_title, NaviampSettingControl.Choice,
            aliases = listOf(Res.string.settings3_search_alias_bitrate, Res.string.settings_quality_bitrate_title),
            value = { it.playback.wifiStreamingQuality.settingLabel() },
            options = { streamQualityOptionLabels() },
        ),
        setting(
            NaviampSettingIds.AudioQualityMobileData, NaviampSettingsSections.StreamingQuality,
            Res.string.settings_quality_mobile_title, NaviampSettingControl.Choice,
            aliases = listOf(Res.string.settings3_search_alias_bitrate, Res.string.settings_quality_bitrate_title),
            available = { it.capabilities.showMobileNetworkQuality },
            value = { it.playback.mobileStreamingQuality.settingLabel() },
            options = { streamQualityOptionLabels() },
        ),
        setting(
            NaviampSettingIds.AudioQualityUpgradeCached, NaviampSettingsSections.StreamingQuality,
            Res.string.settings_quality_upgrade_cache_wifi_title, NaviampSettingControl.Toggle,
            summary = Res.string.settings_quality_upgrade_cache_wifi_subtitle,
            value = { onOffLabel(it.playback.upgradeCachedAudioOnWifi) },
        ),
        setting(
            NaviampSettingIds.AudioQualityOutputDevice, NaviampSettingsSections.AudioOutput,
            Res.string.settings_playback_device_title, NaviampSettingControl.Choice,
            aliases = listOf(Res.string.settings3_search_alias_dac, Res.string.settings3_search_alias_output),
            available = { it.host.outputDeviceSelection },
            value = { it.playback.outputDevice.settingLabel() },
            options = { listOf(AudioOutputDevicePreference().settingLabel()) },
        ),
        setting(
            NaviampSettingIds.AudioQualityStereoDownmix, NaviampSettingsSections.AudioOutput,
            Res.string.settings_stereo_downmix_title, NaviampSettingControl.Toggle,
            summary = Res.string.settings_stereo_downmix_subtitle,
            televisionCategory = TelevisionSettingsCategory.Playback,
            available = { it.capabilities.stereoDownmix },
            value = { onOffLabel(it.playback.stereoDownmixEnabled) },
        ),
        setting(
            NaviampSettingIds.AudioQualitySampleRateMatching, NaviampSettingsSections.AdvancedAudio,
            Res.string.settings_sample_rate_matching_title, NaviampSettingControl.Choice,
            aliases = listOf(Res.string.settings3_search_alias_crossfade, Res.string.settings_crossfade_title),
            summary = Res.string.settings_sample_rate_matching_subtitle,
            advanced = true,
            televisionCategory = TelevisionSettingsCategory.Playback,
            value = { it.playback.sampleRateMatching.settingLabel() },
            options = { SampleRateMatching.entries.map { it.settingLabel() } },
        ),
        setting(
            NaviampSettingIds.AudioQualityResamplingQuality, NaviampSettingsSections.AdvancedAudio,
            Res.string.settings_sample_rate_converter_title, NaviampSettingControl.Choice,
            summary = Res.string.settings_sample_rate_converter_subtitle,
            advanced = true,
            value = { it.playback.sampleRateConverter.settingLabel() },
            options = { SampleRateConverter.entries.map { it.settingLabel() } },
        ),
    )
