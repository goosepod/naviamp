package app.naviamp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.unit.dp
import app.naviamp.domain.playback.AudioOutputDevice
import app.naviamp.domain.settings.AudioOutputDeviceMode
import app.naviamp.domain.settings.AudioOutputDevicePreference
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.domain.settings.SampleRateConverter
import app.naviamp.domain.settings.SampleRateMatching
import app.naviamp.domain.settings.proposeSampleRateMatching
import app.naviamp.ui.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun NaviampSettingsAudioQualityPage(
    context: NaviampSettingsContext,
    outputDevices: List<AudioOutputDevice>,
    expandedSections: Set<String>,
    onToggleSection: (String) -> Unit,
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
    onOpenNested: (NaviampSettingId) -> Unit,
) {
    val playback = context.playback
    val propose = rememberTransitionProposer(playback, onPlaybackSettingsChanged)

    val row: @Composable (NaviampSettingDefinition) -> Unit = { setting ->
        val id = setting.id
        val title = stringResource(setting.title)
        val summary = setting.summary?.let { stringResource(it) }
        when (id) {
            // Codec and bitrate are chosen together, on a page of their own.
            NaviampSettingIds.AudioQualityWifi, NaviampSettingIds.AudioQualityMobileData -> NaviampSettingActionRow(
                id, title, summary, setting.value(context)?.resolve(),
            ) { onOpenNested(id) }

            NaviampSettingIds.AudioQualityUpgradeCached -> NaviampSettingToggleRow(
                id, title, summary, playback.upgradeCachedAudioOnWifi,
            ) { onPlaybackSettingsChanged(playback.copy(upgradeCachedAudioOnWifi = it)) }

            NaviampSettingIds.AudioQualityOutputDevice ->
                OutputDeviceRow(id, title, summary, playback, outputDevices, onPlaybackSettingsChanged)

            NaviampSettingIds.AudioQualityStereoDownmix -> NaviampSettingToggleRow(
                id, title, summary, playback.stereoDownmixEnabled,
            ) { onPlaybackSettingsChanged(playback.copy(stereoDownmixEnabled = it)) }

            NaviampSettingIds.AudioQualitySampleRateMatching -> NaviampSettingChoiceRow(
                id, title, summary,
                options = SampleRateMatching.entries,
                selected = playback.sampleRateMatching,
                label = { it.settingLabel().resolve() },
                description = { televisionSampleRateSubtitle(it) },
            ) { propose(playback.proposeSampleRateMatching(it)) }

            NaviampSettingIds.AudioQualityResamplingQuality -> NaviampSettingChoiceRow(
                id, title, summary,
                options = SampleRateConverter.entries,
                selected = playback.sampleRateConverter,
                label = { it.settingLabel().resolve() },
                description = { stringResource(it.explanation) },
            ) { onPlaybackSettingsChanged(playback.copy(sampleRateConverter = it)) }
        }
    }

    val (advanced, shown) = NaviampSettingsCatalog.shown(NaviampSettingsCategory.AudioQuality, context)
        .partition { it.advanced }
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        NaviampSettingsSectionCards(shown, row)
        advanced.groupBy { it.section }.forEach { (section, settings) ->
            key(section.id) {
                NaviampSettingDisclosureRow(
                    sectionId = section.id,
                    title = section.title?.let { stringResource(it) }.orEmpty(),
                    hiddenSummary = stringResource(Res.string.settings3_advanced_audio_summary),
                    expanded = section.id in expandedSections,
                    onToggle = { onToggleSection(section.id) },
                ) {
                    settings.forEach { setting -> key(setting.id) { row(setting) } }
                }
            }
        }
    }
}

/** A pinned device that is missing or switched off stays chosen, with a notice saying what plays instead. */
@Composable
private fun OutputDeviceRow(
    id: NaviampSettingId,
    title: String,
    summary: String?,
    playback: PlaybackSettings,
    outputDevices: List<AudioOutputDevice>,
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
) {
    val devices = outputDevices.mapNotNull { it.normalized() }
    val stored = playback.outputDevice.normalized()
    val pinned = stored.mode == AudioOutputDeviceMode.Pinned
    val unavailable = pinned && devices.firstOrNull { it.id == stored.deviceId }?.isEnabled != true
    // The system's placeholder entry is the same choice as following the system.
    val offered = devices.filter { it.isEnabled && !it.isSystemPlaceholder }
    val options = listOf(AudioOutputDevicePreference()) + offered.map { device ->
        AudioOutputDevicePreference(AudioOutputDeviceMode.Pinned, device.id, device.name).normalized()
    }
    fun device(preference: AudioOutputDevicePreference) =
        offered.firstOrNull { preference.mode == AudioOutputDeviceMode.Pinned && it.id == preference.deviceId }

    NaviampSettingChoiceRow(
        id, title,
        summary = if (unavailable) {
            stringResource(Res.string.settings_output_pinned_unavailable, stored.deviceName ?: stored.deviceId.orEmpty())
        } else {
            summary
        },
        options = options,
        // Matched by identity, as a device can have been renamed since it was pinned.
        selected = options.firstOrNull { it.mode == stored.mode && it.deviceId == stored.deviceId } ?: stored,
        label = { option -> device(option)?.displayName() ?: option.settingLabel().resolve() },
        description = { option ->
            val device = device(option)
            when {
                device != null -> device.stateDescription()
                option.mode == AudioOutputDeviceMode.FollowSystem ->
                    stringResource(Res.string.settings_output_default_subtitle)
                else -> null
            }
        },
    ) { onPlaybackSettingsChanged(playback.copy(outputDevice = it)) }
}

private val AudioOutputDevice.isSystemPlaceholder: Boolean
    get() = isDefault && name.equals("Default", ignoreCase = true)

@Composable
private fun AudioOutputDevice.displayName(): String =
    if (isSystemPlaceholder) stringResource(Res.string.settings_output_system_default_device) else name

@Composable
private fun AudioOutputDevice.stateDescription(): String =
    buildList {
        if (isInitialized) add(stringResource(Res.string.common_active))
        add(if (isEnabled) stringResource(Res.string.common_available) else stringResource(Res.string.common_unavailable))
    }.joinToString(" / ")

private val SampleRateConverter.explanation
    get() = when (this) {
        SampleRateConverter.Linear -> Res.string.settings2_converter_linear_subtitle
        SampleRateConverter.Sinc8 -> Res.string.settings2_converter_sinc8_subtitle
        SampleRateConverter.Sinc16 -> Res.string.settings2_converter_sinc16_subtitle
        SampleRateConverter.Sinc32 -> Res.string.settings2_converter_sinc32_subtitle
        SampleRateConverter.Sinc64 -> Res.string.settings2_converter_sinc64_subtitle
    }
