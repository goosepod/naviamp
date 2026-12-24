package app.naviamp.ui

import app.naviamp.domain.settings.LyricsDisplayPreference
import app.naviamp.domain.settings.LyricsTimingPreference
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.domain.settings.PlaybackTransitionChange
import app.naviamp.domain.settings.SampleRateMatching
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NaviampTelevisionSettingsPolicyTest {
    @Test
    fun televisionExposesOnlyUsefulAvailableTopLevelCategories() {
        val current = televisionSettingsCategories(controllersAvailable = false)

        assertEquals(
            listOf(
                TelevisionSettingsCategory.Sources,
                TelevisionSettingsCategory.Home,
                TelevisionSettingsCategory.Display,
                TelevisionSettingsCategory.Playback,
                TelevisionSettingsCategory.Lyrics,
                TelevisionSettingsCategory.Diagnostics,
                TelevisionSettingsCategory.About,
            ),
            current,
        )
        assertFalse(TelevisionSettingsCategory.Devices in current)
        assertTrue(
            TelevisionSettingsCategory.Devices in televisionSettingsCategories(controllersAvailable = true),
        )
    }


    @Test
    fun televisionGaplessAndCrossfadeSelectionsAreMutuallyExclusive() {
        val gapless = PlaybackSettings(gaplessEnabled = true, crossfadeDurationSeconds = 0)

        val crossfade = televisionCrossfadeChange(gapless, seconds = 8).applied()
        assertFalse(crossfade.gaplessEnabled)
        assertEquals(8, crossfade.crossfadeDurationSeconds)

        val gaplessAgain = televisionPlaybackSettingsWithGapless(crossfade, enabled = true)
        assertTrue(gaplessAgain.gaplessEnabled)
        assertEquals(0, gaplessAgain.crossfadeDurationSeconds)

        val gaplessOff = televisionPlaybackSettingsWithGapless(gaplessAgain, enabled = false)
        assertFalse(gaplessOff.gaplessEnabled)
        assertEquals(0, gaplessOff.crossfadeDurationSeconds)
    }

    @Test
    fun choosingStrictMatchingOverCrossfadeAsksFirst() {
        val crossfading = PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 5)

        assertIs<PlaybackTransitionChange.NeedsChoice>(
            televisionSampleRateMatchingChange(crossfading, SampleRateMatching.Strict),
        )
    }

    @Test
    fun choosingACrossfadeUnderStrictMatchingAsksFirst() {
        val strict = PlaybackSettings(sampleRateMatching = SampleRateMatching.Strict)

        assertIs<PlaybackTransitionChange.NeedsChoice>(televisionCrossfadeChange(strict, seconds = 8))
        assertEquals(0, televisionCrossfadeChange(strict, seconds = 0).applied().crossfadeDurationSeconds)
    }

    @Test
    fun focusReturnsToTheWantedRowOrTheOneNearestItsOldPlace() {
        val rows = listOf("one", "two", "three").map(::NaviampSettingId)
        val gone = NaviampSettingId("gone")

        assertEquals(rows[2], televisionSettingsFocusTarget(rows[2], rows, previousIndex = 0))
        assertEquals(rows[1], televisionSettingsFocusTarget(gone, rows, previousIndex = 1))
        assertEquals(rows[2], televisionSettingsFocusTarget(gone, rows, previousIndex = 7))
        assertEquals(rows[0], televisionSettingsFocusTarget(null, rows, previousIndex = 0))
        assertNull(televisionSettingsFocusTarget(rows[0], emptyList(), previousIndex = 0))
    }

    @Test
    fun televisionDisplaySlidersStepAndClampForRemoteInput() {
        val range = 8f..48f

        assertEquals(30f, televisionSteppedSettingsValue(28f, 2f, range, increase = true))
        assertEquals(26f, televisionSteppedSettingsValue(28f, 2f, range, increase = false))
        assertEquals(48f, televisionSteppedSettingsValue(48f, 2f, range, increase = true))
        assertEquals(8f, televisionSteppedSettingsValue(8f, 2f, range, increase = false))
    }

    @Test
    fun televisionSettingsBackdropKeepsLiveDisplayChangesVisible() {
        assertEquals(0.03f, TelevisionSettingsBackdropDimAlpha)
    }

    @Test
    fun connectPairingCodeUsesReadableTelevisionGrouping() {
        assertEquals("123 456", formatNaviampConnectPairingCode("123456"))
        assertEquals("123 456", formatNaviampConnectPairingCode("123-456"))
    }

    @Test
    fun connectRoleControlsWhichSettingsFlowsAreAvailable() {
        val target = NaviampConnectSettingsUi(role = NaviampConnectUiRole.Target)
        val controller = NaviampConnectSettingsUi(role = NaviampConnectUiRole.Controller)
        val both = NaviampConnectSettingsUi(role = NaviampConnectUiRole.ControllerAndTarget)

        assertTrue(target.canAdvertise)
        assertFalse(target.canDiscover)
        assertFalse(controller.canAdvertise)
        assertTrue(controller.canDiscover)
        assertTrue(both.canAdvertise)
        assertTrue(both.canDiscover)
    }

    private fun PlaybackTransitionChange.applied(): PlaybackSettings =
        assertIs<PlaybackTransitionChange.Apply>(this).settings
}
