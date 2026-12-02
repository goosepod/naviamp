package app.naviamp.domain.playback

import app.naviamp.domain.queue.PlaybackQueueGroup
import app.naviamp.domain.settings.PlaybackSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AlbumPlaybackDefaultsTest {
    private fun albumGroup(profile: PlaybackProfile = PlaybackProfile(), shuffled: Boolean = false) =
        PlaybackQueueGroup(
            id = "Album:a1",
            target = PlaybackProfileTarget(PlaybackProfileTargetType.Album, "a1"),
            label = "Album",
            startIndex = 0,
            endIndexExclusive = 4,
            profile = profile,
            shuffled = shuffled,
        )

    private val crossfadingGlobal = PlaybackSettings(gaplessEnabled = false, crossfadeDurationSeconds = 6)

    @Test
    fun allInheritDefaultsMatchCurrentBehavior() {
        val resolved = resolvePlaybackProfile(albumGroup(), crossfadingGlobal)

        assertEquals(crossfadingGlobal, resolved.settings)
        assertEquals(PlaybackProfileLayer.Global, resolved.transitionSource)
        assertEquals(PlaybackProfileLayer.Global, resolved.replayGainSource)
    }

    @Test
    fun albumDefaultGaplessOverridesGlobalCrossfade() {
        val global = crossfadingGlobal.copy(albumDefaults = PlaybackProfile(PlaybackTransitionMode.Gapless))

        val resolved = resolvePlaybackProfile(albumGroup(), global)

        assertTrue(resolved.settings.gaplessEnabled)
        assertEquals(0, resolved.settings.crossfadeDurationSeconds)
        assertEquals(PlaybackProfileLayer.AlbumDefaults, resolved.transitionSource)
    }

    @Test
    fun individualTransitionWinsOverDefault() {
        val global = crossfadingGlobal.copy(albumDefaults = PlaybackProfile(PlaybackTransitionMode.Gapless))

        val resolved = resolvePlaybackProfile(albumGroup(PlaybackProfile(PlaybackTransitionMode.Pause)), global)

        assertFalse(resolved.settings.gaplessEnabled)
        assertEquals(0, resolved.settings.crossfadeDurationSeconds)
        assertEquals(PlaybackProfileLayer.Group, resolved.transitionSource)
    }

    @Test
    fun partialIndividualProfileKeepsDefaultTransition() {
        val global = crossfadingGlobal.copy(albumDefaults = PlaybackProfile(PlaybackTransitionMode.Gapless))

        val resolved = resolvePlaybackProfile(
            albumGroup(PlaybackProfile(replayGainMode = PlaybackReplayGainMode.Album)),
            global,
        )

        assertTrue(resolved.settings.gaplessEnabled)
        assertEquals(PlaybackProfileLayer.AlbumDefaults, resolved.transitionSource)
        assertEquals(ReplayGainMode.Album, resolved.settings.replayGainMode)
        assertEquals(PlaybackProfileLayer.Group, resolved.replayGainSource)
    }

    @Test
    fun crossfadeDurationFallbacks() {
        val crossfadeGroup = albumGroup(PlaybackProfile(PlaybackTransitionMode.Crossfade))

        val fromDefault = resolvePlaybackProfile(
            crossfadeGroup,
            PlaybackSettings(albumDefaults = PlaybackProfile(PlaybackTransitionMode.Crossfade, 8)),
        )
        assertEquals(8, fromDefault.settings.crossfadeDurationSeconds)

        val fromGlobal = resolvePlaybackProfile(
            crossfadeGroup,
            PlaybackSettings(
                crossfadeDurationSeconds = 4,
                albumDefaults = PlaybackProfile(PlaybackTransitionMode.Gapless),
            ),
        )
        assertEquals(4, fromGlobal.settings.crossfadeDurationSeconds)

        val fallback = resolvePlaybackProfile(crossfadeGroup, PlaybackSettings(crossfadeDurationSeconds = 0))
        assertEquals(DefaultPlaybackProfileCrossfadeSeconds, fallback.settings.crossfadeDurationSeconds)
    }

    @Test
    fun shuffledAlbumIgnoresTransitionsButKeepsReplayGain() {
        val global = crossfadingGlobal.copy(
            albumDefaults = PlaybackProfile(PlaybackTransitionMode.Gapless, replayGainMode = PlaybackReplayGainMode.Album),
        )

        val individual = resolvePlaybackProfile(
            albumGroup(
                PlaybackProfile(PlaybackTransitionMode.Gapless, replayGainMode = PlaybackReplayGainMode.Track),
                shuffled = true,
            ),
            global,
        )
        assertEquals(6, individual.settings.crossfadeDurationSeconds)
        assertFalse(individual.settings.gaplessEnabled)
        assertEquals(PlaybackProfileLayer.Global, individual.transitionSource)
        assertEquals(ReplayGainMode.Track, individual.settings.replayGainMode)
        assertEquals(PlaybackProfileLayer.Group, individual.replayGainSource)

        val defaults = resolvePlaybackProfile(albumGroup(shuffled = true), global)
        assertEquals(6, defaults.settings.crossfadeDurationSeconds)
        assertEquals(ReplayGainMode.Album, defaults.settings.replayGainMode)
        assertEquals(PlaybackProfileLayer.AlbumDefaults, defaults.replayGainSource)
    }

    @Test
    fun playlistGroupIgnoresAlbumDefaults() {
        val global = crossfadingGlobal.copy(albumDefaults = PlaybackProfile(PlaybackTransitionMode.Gapless))
        val playlist = albumGroup().copy(
            id = "Playlist:p1",
            target = PlaybackProfileTarget(PlaybackProfileTargetType.Playlist, "p1"),
        )

        val resolved = resolvePlaybackProfile(playlist, global)

        assertEquals(6, resolved.settings.crossfadeDurationSeconds)
        assertEquals(PlaybackProfileLayer.Global, resolved.transitionSource)
    }

    @Test
    fun noGroupUsesGlobal() {
        val global = crossfadingGlobal.copy(albumDefaults = PlaybackProfile(PlaybackTransitionMode.Gapless))

        val resolved = resolvePlaybackProfile(null, global)

        assertEquals(global, resolved.settings)
        assertEquals(PlaybackProfileLayer.Global, resolved.transitionSource)
    }
}
