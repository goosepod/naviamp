package app.naviamp.domain.settings

import app.naviamp.domain.playback.PlaybackProfile
import app.naviamp.domain.playback.PlaybackTransitionMode as ProfileTransitionMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs

class PlaybackTransitionPolicyTest {
    private val crossfading = PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 5)
    private val strict = PlaybackSettings(gaplessEnabled = true, sampleRateMatching = SampleRateMatching.Strict)

    @Test fun modeIsDerivedFromStoredFields() {
        assertEquals(PlaybackTransitionMode.Crossfade, crossfading.transitionMode)
        assertEquals(PlaybackTransitionMode.Gapless, PlaybackSettings(gaplessEnabled = true).transitionMode)
        assertEquals(PlaybackTransitionMode.Off, PlaybackSettings(gaplessEnabled = false).transitionMode)
    }

    @Test fun strictWhileCrossfadingNeedsAChoiceAndResolvesToNoCrossfade() {
        val change = crossfading.proposeSampleRateMatching(SampleRateMatching.Strict)
        change as PlaybackTransitionChange.NeedsChoice
        assertEquals(listOf(PlaybackTransitionResolution.TurnCrossfadeOff), change.options)
        val applied = change.resolve(crossfading, PlaybackTransitionResolution.TurnCrossfadeOff)
        assertEquals(SampleRateMatching.Strict, applied.sampleRateMatching)
        assertEquals(0, applied.crossfadeDurationSeconds)
    }

    @Test fun strictWhileOnlyAlbumsCrossfadeNeedsAChoiceAndStopsAlbumsCrossfading() {
        val albums = PlaybackProfile(ProfileTransitionMode.Crossfade, crossfadeDurationSeconds = 6)
        val current = PlaybackSettings(gaplessEnabled = false, albumDefaults = albums)
        val change = current.proposeSampleRateMatching(SampleRateMatching.Strict)
        assertIs<PlaybackTransitionChange.NeedsChoice>(change)
        assertEquals(listOf(PlaybackTransitionResolution.TurnCrossfadeOff), change.options)
        val applied = change.resolve(current, PlaybackTransitionResolution.TurnCrossfadeOff)
        assertEquals(SampleRateMatching.Strict, applied.sampleRateMatching)
        assertEquals(PlaybackProfile(), applied.albumDefaults)
        assertEquals(PlaybackTransitionMode.Off, applied.transitionMode)
    }

    @Test fun strictWhileGlobalAndAlbumsCrossfadeTurnsBothOff() {
        val albums = PlaybackProfile(ProfileTransitionMode.Crossfade, crossfadeDurationSeconds = 6)
        val current = crossfading.copy(albumDefaults = albums)
        val change = current.proposeSampleRateMatching(SampleRateMatching.Strict)
        assertIs<PlaybackTransitionChange.NeedsChoice>(change)
        val applied = change.resolve(current, PlaybackTransitionResolution.TurnCrossfadeOff)
        assertEquals(SampleRateMatching.Strict, applied.sampleRateMatching)
        assertEquals(0, applied.crossfadeDurationSeconds)
        assertEquals(ProfileTransitionMode.Inherit, applied.albumDefaults.transitionMode)
        assertEquals(null, applied.albumDefaults.crossfadeDurationSeconds)
    }

    @Test fun turningAlbumCrossfadeOffKeepsTheAlbumVolumeChoice() {
        val albums = PlaybackProfile(
            ProfileTransitionMode.Crossfade,
            crossfadeDurationSeconds = 6,
            replayGainMode = app.naviamp.domain.playback.PlaybackReplayGainMode.entries.last(),
        )
        val current = PlaybackSettings(gaplessEnabled = false, albumDefaults = albums)
        val change = current.proposeSampleRateMatching(SampleRateMatching.Strict) as PlaybackTransitionChange.NeedsChoice
        val applied = change.resolve(current, PlaybackTransitionResolution.TurnCrossfadeOff)
        assertEquals(albums.replayGainMode, applied.albumDefaults.replayGainMode)
    }

    @Test fun strictWhileAlbumsDoNotCrossfadeAppliesDirectly() {
        val current = PlaybackSettings(gaplessEnabled = false, albumDefaults = PlaybackProfile(ProfileTransitionMode.Gapless))
        assertIs<PlaybackTransitionChange.Apply>(current.proposeSampleRateMatching(SampleRateMatching.Strict))
    }

    @Test fun crossfadeWhileStrictOffersSmartOrDisabled() {
        val change = strict.proposeCrossfadeSeconds(8)
        change as PlaybackTransitionChange.NeedsChoice
        assertEquals(
            listOf(PlaybackTransitionResolution.MatchingSmart, PlaybackTransitionResolution.MatchingDisabled),
            change.options,
        )
        val applied = change.resolve(strict, PlaybackTransitionResolution.MatchingSmart)
        assertEquals(SampleRateMatching.Smart, applied.sampleRateMatching)
        assertEquals(8, applied.crossfadeDurationSeconds)
        assertFalse(applied.gaplessEnabled)
    }

    @Test fun choosingCrossfadeModeSeedsFiveSecondsWhenNoneStored() {
        val change = PlaybackSettings(gaplessEnabled = true).proposeTransitionMode(PlaybackTransitionMode.Crossfade)
        change as PlaybackTransitionChange.Apply
        assertEquals(5, change.settings.crossfadeDurationSeconds)
        assertFalse(change.settings.gaplessEnabled)
    }

    @Test fun offWritesGaplessOffAndZeroSeconds() {
        val change = crossfading.proposeTransitionMode(PlaybackTransitionMode.Off) as PlaybackTransitionChange.Apply
        assertFalse(change.settings.gaplessEnabled)
        assertEquals(0, change.settings.crossfadeDurationSeconds)
    }

    @Test fun anOffStepStoredLengthIsLeftAlone() {
        val imported = PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 7)
        assertEquals(PlaybackTransitionMode.Crossfade, imported.transitionMode)
        val same = imported.proposeTransitionMode(PlaybackTransitionMode.Crossfade) as PlaybackTransitionChange.Apply
        assertEquals(7, same.settings.crossfadeDurationSeconds)
    }

    @Test fun nonConflictingChangesApplyDirectly() {
        assertIs<PlaybackTransitionChange.Apply>(crossfading.proposeSampleRateMatching(SampleRateMatching.Smart))
        assertIs<PlaybackTransitionChange.Apply>(strict.proposeCrossfadeSeconds(0))
    }

    @Test fun gaplessModeClearsCrossfade() {
        val change = crossfading.proposeTransitionMode(PlaybackTransitionMode.Gapless) as PlaybackTransitionChange.Apply
        assertEquals(crossfading.copy(gaplessEnabled = true, crossfadeDurationSeconds = 0), change.settings)
    }

    @Test fun zeroSecondsKeepsTheStoredGaplessChoice() {
        val change = strict.proposeCrossfadeSeconds(0) as PlaybackTransitionChange.Apply
        assertEquals(strict, change.settings)
    }

    @Test fun choosingCrossfadeModeRestoresTheLastLength() {
        val change = PlaybackSettings().proposeTransitionMode(PlaybackTransitionMode.Crossfade, 12)
            as PlaybackTransitionChange.Apply
        assertEquals(12, change.settings.crossfadeDurationSeconds)
    }

    @Test fun choosingCrossfadeModeWhileStrictNeedsAChoice() {
        val change = strict.proposeTransitionMode(PlaybackTransitionMode.Crossfade)
        change as PlaybackTransitionChange.NeedsChoice
        val applied = change.resolve(strict, PlaybackTransitionResolution.MatchingDisabled)
        assertEquals(SampleRateMatching.Disabled, applied.sampleRateMatching)
        assertEquals(5, applied.crossfadeDurationSeconds)
        assertFalse(applied.gaplessEnabled)
    }

    private val bothStored = PlaybackSettings(gaplessEnabled = true, crossfadeDurationSeconds = 5)

    @Test fun gaplessWinsOverAStoredCrossfadeLength() {
        assertEquals(PlaybackTransitionMode.Gapless, bothStored.transitionMode)
    }

    @Test fun matchingChangeLeavesTheTransitionFieldsAsStored() {
        val change = bothStored.proposeSampleRateMatching(SampleRateMatching.Smart) as PlaybackTransitionChange.Apply
        assertEquals(bothStored.copy(sampleRateMatching = SampleRateMatching.Smart), change.settings)
    }

    @Test fun reselectingTheCurrentModeChangesNothing() {
        val change = bothStored.proposeTransitionMode(PlaybackTransitionMode.Gapless) as PlaybackTransitionChange.Apply
        assertEquals(bothStored, change.settings)
    }

    @Test fun choosingCrossfadeFromGaplessUsesTheStoredLength() {
        val change = bothStored.proposeTransitionMode(PlaybackTransitionMode.Crossfade) as PlaybackTransitionChange.Apply
        assertEquals(bothStored.copy(gaplessEnabled = false), change.settings)
    }

    @Test fun albumDefaultsWithCrossfadeWhileStrictNeedAChoiceAndLeaveTheGlobalTransitionAlone() {
        val profile = PlaybackProfile(ProfileTransitionMode.Crossfade, crossfadeDurationSeconds = 6)
        val change = strict.proposeAlbumDefaults(profile)
        change as PlaybackTransitionChange.NeedsChoice
        assertEquals(
            listOf(PlaybackTransitionResolution.MatchingSmart, PlaybackTransitionResolution.MatchingDisabled),
            change.options,
        )
        assertEquals(
            strict.copy(albumDefaults = profile, sampleRateMatching = SampleRateMatching.Disabled),
            change.resolve(strict, PlaybackTransitionResolution.MatchingDisabled),
        )
    }

    @Test fun albumDefaultsWithoutAConflictApplyDirectly() {
        val gapless = PlaybackProfile(ProfileTransitionMode.Gapless)
        assertEquals(PlaybackTransitionChange.Apply(strict.copy(albumDefaults = gapless)), strict.proposeAlbumDefaults(gapless))
        val crossfade = PlaybackProfile(ProfileTransitionMode.Crossfade, crossfadeDurationSeconds = 6)
        assertEquals(
            PlaybackTransitionChange.Apply(crossfading.copy(albumDefaults = crossfade)),
            crossfading.proposeAlbumDefaults(crossfade),
        )
    }

    @Test fun resolvingKeepsWhatChangedSinceTheRequest() {
        val profile = PlaybackProfile(ProfileTransitionMode.Crossfade, crossfadeDurationSeconds = 6)
        val quieter = strict.copy(volumePercent = 35)
        fun smart(change: PlaybackTransitionChange) = (change as PlaybackTransitionChange.NeedsChoice)
            .resolve(quieter, PlaybackTransitionResolution.MatchingSmart)
        val smart = quieter.copy(sampleRateMatching = SampleRateMatching.Smart)
        assertEquals(
            smart.copy(gaplessEnabled = false, crossfadeDurationSeconds = 8), smart(strict.proposeCrossfadeSeconds(8)),
        )
        assertEquals(
            smart.copy(gaplessEnabled = false, crossfadeDurationSeconds = 12),
            smart(strict.proposeTransitionMode(PlaybackTransitionMode.Crossfade, 12)),
        )
        assertEquals(smart.copy(albumDefaults = profile), smart(strict.proposeAlbumDefaults(profile)))

        val matching = crossfading.proposeSampleRateMatching(SampleRateMatching.Strict)
            as PlaybackTransitionChange.NeedsChoice
        assertEquals(
            crossfading.copy(
                volumePercent = 35, crossfadeDurationSeconds = 0, sampleRateMatching = SampleRateMatching.Strict,
            ),
            matching.resolve(crossfading.copy(volumePercent = 35), PlaybackTransitionResolution.TurnCrossfadeOff),
        )
    }

    @Test fun aConflictThatIsGoneWhenResolvedAppliesOnlyTheRequest() {
        val crossfade = strict.proposeCrossfadeSeconds(8) as PlaybackTransitionChange.NeedsChoice
        val disabled = strict.copy(sampleRateMatching = SampleRateMatching.Disabled)
        assertEquals(
            disabled.copy(gaplessEnabled = false, crossfadeDurationSeconds = 8),
            crossfade.resolve(disabled, PlaybackTransitionResolution.MatchingSmart),
        )
        val matching = crossfading.proposeSampleRateMatching(SampleRateMatching.Strict)
            as PlaybackTransitionChange.NeedsChoice
        val gapless = PlaybackSettings(gaplessEnabled = true)
        assertEquals(
            gapless.copy(sampleRateMatching = SampleRateMatching.Strict),
            matching.resolve(gapless, PlaybackTransitionResolution.TurnCrossfadeOff),
        )
    }

    @Test fun aChoiceHoldsWhenTheSettingsChangedToConflictTheOtherWayRound() {
        // While the question was open, a sync made matching strict beside a crossfade.
        val synced = PlaybackSettings(
            sampleRateMatching = SampleRateMatching.Strict, gaplessEnabled = false, crossfadeDurationSeconds = 8,
        )
        val matching = crossfading.proposeSampleRateMatching(SampleRateMatching.Strict)
            as PlaybackTransitionChange.NeedsChoice
        assertEquals(
            synced.copy(crossfadeDurationSeconds = 0),
            matching.resolve(synced, PlaybackTransitionResolution.TurnCrossfadeOff),
        )
        val crossfade = strict.proposeTransitionMode(PlaybackTransitionMode.Crossfade)
            as PlaybackTransitionChange.NeedsChoice
        assertEquals(
            synced.copy(sampleRateMatching = SampleRateMatching.Smart),
            crossfade.resolve(synced, PlaybackTransitionResolution.MatchingSmart),
        )
        assertEquals(
            synced.copy(sampleRateMatching = SampleRateMatching.Disabled),
            crossfade.resolve(synced, PlaybackTransitionResolution.MatchingDisabled),
        )
    }
}
