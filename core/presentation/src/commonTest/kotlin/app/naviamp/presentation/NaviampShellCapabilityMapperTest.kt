package app.naviamp.presentation

import app.naviamp.app.NaviampCapabilityPresentation
import app.naviamp.domain.app.PlatformCapabilities
import app.naviamp.domain.app.PlatformCapability
import app.naviamp.domain.app.PlatformCapabilityStatus
import app.naviamp.domain.playback.EqualizerPlaybackEngine
import app.naviamp.domain.playback.EqualizerSettings
import app.naviamp.domain.playback.PlaybackEngine
import app.naviamp.domain.playback.OutputReconnectResumePlaybackEngine
import app.naviamp.domain.playback.StereoDownmixPlaybackEngine
import app.naviamp.domain.playback.PlaybackProgress
import app.naviamp.domain.playback.PlaybackRequest
import app.naviamp.domain.playback.PlaybackState
import app.naviamp.domain.playback.PlaybackStreamMetadata
import app.naviamp.ui.NaviampShellCapabilitiesUi
import kotlinx.coroutines.CoroutineScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NaviampShellCapabilityMapperTest {
    @Test
    fun settingsPickerActionsRequireBothSharedSettingsAndFileCapabilities() {
        val complete = capabilityPresentation(
            PlatformCapability.SettingsImportExport,
            PlatformCapability.FileSelection,
        ).toCoreActionAvailability()
        val settingsOnly = capabilityPresentation(
            PlatformCapability.SettingsImportExport,
        ).toCoreActionAvailability()

        assertEquals(NaviampCoreActionAvailability(true, true, true, true), complete)
        assertEquals(NaviampCoreActionAvailability(), settingsOnly)
    }

    @Test
    fun mapsHostFactsAndPlaybackContractsWithoutPlatformBranching() {
        val platform = PlatformCapabilities()
            .withStatus(PlatformCapability.Downloads, PlatformCapabilityStatus.Available)
            .withStatus(PlatformCapability.SettingsImportExport, PlatformCapabilityStatus.Experimental)
            .withStatus(PlatformCapability.FileSelection, PlatformCapabilityStatus.Available)
            .withStatus(PlatformCapability.CustomServerCertificates, PlatformCapabilityStatus.Available)
            .withStatus(PlatformCapability.InsecureServerVerification, PlatformCapabilityStatus.Unavailable)
            .withStatus(PlatformCapability.ClientCertificates, PlatformCapabilityStatus.Unavailable)
            .withStatus(PlatformCapability.ApplicationUpdates, PlatformCapabilityStatus.Available)
            .withStatus(PlatformCapability.SoftwareVolumeControl, PlatformCapabilityStatus.Available)
            .withStatus(PlatformCapability.HoverTooltips, PlatformCapabilityStatus.Available)
        val capabilities = NaviampCapabilityPresentation(platform).toShellCapabilitiesUi(
            playbackEngine = TestPlaybackEngine,
            sonicSimilarityAvailable = true,
            showMobileNetworkQuality = true,
        )

        assertTrue(capabilities.downloads)
        assertTrue(capabilities.settingsImportExport)
        assertTrue(capabilities.fileSelection)
        assertTrue(capabilities.applicationUpdates)
        assertTrue(capabilities.replayGain)
        assertTrue(capabilities.gapless)
        assertTrue(capabilities.crossfade)
        assertTrue(capabilities.equalizer)
        assertTrue(capabilities.sonicSimilarity)
        assertTrue(capabilities.softwareVolumeControl)
        assertTrue(capabilities.hoverTooltips)
        assertTrue(capabilities.showMobileNetworkQuality)
        assertFalse(capabilities.connection.insecureServerVerification)
        assertTrue(capabilities.connection.customServerCertificates)
        assertFalse(capabilities.connection.clientCertificates)
    }

    @Test
    fun hidesSoftwareVolumeWhenTheHostDoesNotExposeIt() {
        val capabilities = NaviampCapabilityPresentation(PlatformCapabilities()).toShellCapabilitiesUi(
            playbackEngine = TestPlaybackEngine,
            sonicSimilarityAvailable = false,
        )

        assertFalse(capabilities.softwareVolumeControl)
        assertFalse(capabilities.hoverTooltips)
        assertFalse(capabilities.applicationUpdates)
    }

    @Test
    fun appliesShellPreferencesToTheSharedPlaybackSettingsModel() {
        val capabilities = NaviampShellCapabilitiesUi(
            softwareVolumeControl = false,
            stereoDownmix = false,
        )

        val playback = NaviampCoreInitialState()
            .withShellCapabilities(capabilities)
            .product
            .shell
            .playback

        assertFalse(playback.softwareVolumeControlAvailable)
        assertFalse(playback.stereoDownmixAvailable)
    }

    @Test
    fun hoverTooltipsReachTheSharedPlaybackSettingsModel() {
        val available = NaviampCoreInitialState()
            .withShellCapabilities(NaviampShellCapabilitiesUi(hoverTooltips = true))
        assertTrue(available.product.shell.playback.hoverTooltipsAvailable)
        val unavailable = NaviampCoreInitialState().withShellCapabilities(NaviampShellCapabilitiesUi())
        assertFalse(unavailable.product.shell.playback.hoverTooltipsAvailable)
    }

    @Test
    fun resumeOnOutputReconnectRequiresAnEngineThatObservesOutputs() {
        val presentation = NaviampCapabilityPresentation(PlatformCapabilities())
        assertFalse(presentation.toShellCapabilitiesUi(TestPlaybackEngine, false).resumeOnOutputReconnect)
        val engine = object : PlaybackEngine by TestPlaybackEngine, OutputReconnectResumePlaybackEngine {
            override fun setResumeOnOutputReconnect(enabled: Boolean) = Unit
        }
        val capabilities = presentation.toShellCapabilitiesUi(engine, false)
        assertTrue(capabilities.resumeOnOutputReconnect)
        assertTrue(NaviampCoreInitialState().withShellCapabilities(capabilities)
            .product.shell.playback.resumeOnOutputReconnectAvailable)
        assertFalse(NaviampCoreInitialState().product.shell.playback.resumeOnOutputReconnectAvailable)
    }

    @Test
    fun downmixRequiresTheEngineContractAndItsCurrentCapability() {
        val presentation = NaviampCapabilityPresentation(PlatformCapabilities())
        assertFalse(presentation.toShellCapabilitiesUi(TestPlaybackEngine, false).stereoDownmix)
        for (available in listOf(false, true)) {
            val engine = object : PlaybackEngine by TestPlaybackEngine, StereoDownmixPlaybackEngine {
                override val supportsStereoDownmix = available
                override fun setStereoDownmixEnabled(enabled: Boolean) = Unit
            }
            assertEquals(available, presentation.toShellCapabilitiesUi(engine, false).stereoDownmix)
        }
    }
}

private fun capabilityPresentation(vararg available: PlatformCapability): NaviampCapabilityPresentation =
    NaviampCapabilityPresentation(
        available.fold(PlatformCapabilities()) { capabilities, capability ->
            capabilities.withStatus(capability, PlatformCapabilityStatus.Available)
        },
    )

private object TestPlaybackEngine : PlaybackEngine, EqualizerPlaybackEngine {
    override val name: String = "Test"
    override val supportsPause: Boolean = true
    override val supportsSeek: Boolean = true
    override val supportsReplayGain: Boolean = true
    override val supportsGapless: Boolean = true
    override val supportsCrossfade: Boolean = true
    override val supportsSoftwareVolume: Boolean = true
    override val prefersOriginalStream: Boolean = false
    override val supportsEqualizer: Boolean = true

    override fun play(
        scope: CoroutineScope,
        request: PlaybackRequest,
        onStateChanged: (PlaybackState) -> Unit,
        onProgressChanged: (PlaybackProgress) -> Unit,
        onMetadataChanged: (PlaybackStreamMetadata) -> Unit,
    ) = Unit

    override fun pause() = Unit
    override fun resume() = Unit
    override fun stop() = Unit
    override fun seek(positionSeconds: Double) = Unit
    override fun setVolume(percent: Int) = Unit
    override fun setEqualizer(settings: EqualizerSettings) = Unit
}
