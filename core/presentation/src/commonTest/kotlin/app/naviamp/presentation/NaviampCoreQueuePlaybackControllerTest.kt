package app.naviamp.presentation

import app.naviamp.app.NaviampLivePlaybackController
import app.naviamp.app.NaviampPlaybackQueueCoordinator
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.playback.PlaybackProfile
import app.naviamp.domain.playback.PlaybackProfileAssignment
import app.naviamp.domain.playback.PlaybackProfileRepository
import app.naviamp.domain.playback.PlaybackProfileTarget
import app.naviamp.domain.playback.PlaybackProfileTargetType
import app.naviamp.domain.playback.PlaybackReplayGainMode
import app.naviamp.domain.playback.PlaybackSource
import app.naviamp.domain.playback.PlaybackTransitionMode
import app.naviamp.domain.playback.PlaybackQueueNavigationCommand
import app.naviamp.domain.queue.PlaybackQueue
import app.naviamp.domain.queue.groupForTransition
import app.naviamp.domain.playback.resolvePlaybackProfile
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.domain.queue.RepeatMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NaviampCoreQueuePlaybackControllerTest {
    @Test
    fun configuredPlaylistLaunchCreatesProfiledQueueGroup() {
        val target = PlaybackProfileTarget(PlaybackProfileTargetType.Playlist, "playlist-1")
        val profile = PlaybackProfile(
            transitionMode = PlaybackTransitionMode.Gapless,
            replayGainMode = PlaybackReplayGainMode.Album,
        )
        val fixture = fixture(mapOf(target to profile))

        assertTrue(fixture.controller.play(testTracks(), groupTarget = target, groupLabel = "Live set"))

        val queue = fixture.live.state.value.queue
        assertEquals(1, queue.groups.size)
        assertEquals(target, queue.groups.single().target)
        assertEquals(profile, queue.groups.single().profile)
        assertEquals(0, queue.groups.single().startIndex)
        assertEquals(2, queue.groups.single().endIndexExclusive)
        assertEquals(queue, fixture.effects.appliedQueue)
    }

    @Test
    fun unconfiguredPlaylistAndShuffledLaunchRetainContextWithoutApplyingProfile() {
        val target = PlaybackProfileTarget(PlaybackProfileTargetType.Playlist, "playlist-1")
        val fixture = fixture()

        fixture.controller.play(testTracks(), groupTarget = target, groupLabel = "Playlist")
        assertEquals("Playlist", fixture.live.state.value.queue.groups.single().label)
        assertEquals(PlaybackProfile(), fixture.live.state.value.queue.groups.single().profile)

        fixture.controller.play(
            testTracks(),
            shuffle = true,
            groupTarget = target,
            groupLabel = "Playlist",
        )
        assertEquals("Playlist", fixture.live.state.value.queue.groups.single().label)
    }

    @Test
    fun addingConfiguredAlbumToQueueCarriesItsProfile() {
        val target = PlaybackProfileTarget(PlaybackProfileTargetType.Album, "album-1")
        val profile = PlaybackProfile(transitionMode = PlaybackTransitionMode.Gapless)
        val fixture = fixture(mapOf(target to profile))
        fixture.live.replace(
            fixture.live.state.value.copy(
                currentTrack = testTrack("current"),
                queue = PlaybackQueue(listOf(testTrack("current")), currentIndex = 0),
            ),
        )

        val update = fixture.controller.addToQueue(testTracks(), target, "Profiled album")

        val group = update.queue.groups.single()
        assertEquals(target, group.target)
        assertEquals(profile, group.profile)
        assertEquals(1, group.startIndex)
        assertEquals(3, group.endIndexExclusive)
    }

    @Test
    fun playingConfiguredPlaylistNextCarriesItsProfile() {
        val target = PlaybackProfileTarget(PlaybackProfileTargetType.Playlist, "playlist-1")
        val profile = PlaybackProfile(replayGainMode = PlaybackReplayGainMode.Album)
        val fixture = fixture(mapOf(target to profile))
        fixture.live.replace(
            fixture.live.state.value.copy(
                currentTrack = testTrack("current"),
                queue = PlaybackQueue(listOf(testTrack("current"), testTrack("later")), currentIndex = 0),
            ),
        )

        val update = fixture.controller.playNext(testTracks(), target, "Profiled playlist")

        val group = update.queue.groups.single()
        assertEquals(target, group.target)
        assertEquals(profile, group.profile)
        assertEquals(1, group.startIndex)
        assertEquals(3, group.endIndexExclusive)
    }

    @Test
    fun addingUnconfiguredCollectionRetainsItsContext() {
        val target = PlaybackProfileTarget(PlaybackProfileTargetType.Album, "album-1")
        val fixture = fixture()

        val update = fixture.controller.addToQueue(testTracks(), target, "Album")

        assertEquals("Album", update.queue.groups.single().label)
        assertEquals(PlaybackProfile(), update.queue.groups.single().profile)
    }

    @Test
    fun shuffledAlbumStartKeepsProfileMarkedShuffled() {
        val target = PlaybackProfileTarget(PlaybackProfileTargetType.Album, "album-1")
        val profile = PlaybackProfile(
            transitionMode = PlaybackTransitionMode.Gapless,
            replayGainMode = PlaybackReplayGainMode.Track,
        )
        val fixture = fixture(mapOf(target to profile))

        fixture.controller.play(testTracks(), shuffle = true, groupTarget = target, groupLabel = "Album")

        val group = fixture.live.state.value.queue.groups.single()
        assertTrue(group.shuffled)
        assertEquals(profile, group.profile)
    }

    @Test
    fun startingInsideAlbumCreatesAlbumGroup() {
        val target = PlaybackProfileTarget(PlaybackProfileTargetType.Album, "album-1")
        val fixture = fixture()
        val tracks = listOf("one", "two", "three", "four").map(::testTrack)

        fixture.controller.play(tracks, index = 3, groupTarget = target, groupLabel = "Album")

        val queue = fixture.live.state.value.queue
        assertEquals(3, queue.currentIndex)
        val group = queue.groups.single()
        assertEquals(target, group.target)
        assertEquals(0, group.startIndex)
        assertEquals(4, group.endIndexExclusive)
        assertEquals(false, group.shuffled)
    }

    @Test
    fun playlistAndUngroupedQueuesNeverUseAlbumDefaults() {
        val global = PlaybackSettings(
            gaplessEnabled = false,
            crossfadeDurationSeconds = 6,
            albumDefaults = PlaybackProfile(transitionMode = PlaybackTransitionMode.Gapless),
        )
        val sameAlbum = listOf("one", "two", "three").map(::testTrack)
        val fixture = fixture()

        fixture.controller.play(
            sameAlbum,
            groupTarget = PlaybackProfileTarget(PlaybackProfileTargetType.Playlist, "whole-album-playlist"),
            groupLabel = "Playlist",
        )
        assertTransitionsCrossfade(fixture.live.state.value.queue, global)

        // Radio, single songs and mixes replace the queue without an album action.
        fixture.controller.play(sameAlbum)
        assertTransitionsCrossfade(fixture.live.state.value.queue, global)
    }

    private fun assertTransitionsCrossfade(queue: PlaybackQueue, global: PlaybackSettings) {
        for (from in 0 until queue.tracks.lastIndex) {
            val group = queue.groupForTransition(fromIndex = from, toIndex = from + 1)
            assertEquals(6, resolvePlaybackProfile(group, global).settings.crossfadeDurationSeconds, "transition $from")
        }
    }
}

private data class QueuePlaybackFixture(
    val live: NaviampLivePlaybackController,
    val effects: QueuePlaybackEffects,
    val controller: NaviampCoreQueuePlaybackController,
)

private fun fixture(profiles: Map<PlaybackProfileTarget, PlaybackProfile> = emptyMap()): QueuePlaybackFixture {
    val live = NaviampLivePlaybackController()
    val effects = QueuePlaybackEffects()
    val controller = NaviampCoreQueuePlaybackController(
        playback = live,
        queue = NaviampPlaybackQueueCoordinator(live),
        effects = effects,
        publishNowPlaying = {},
        openNowPlaying = { effects.playerOpenCount++ },
        activeSourceId = { "source-1" },
        profiles = MapPlaybackProfileRepository(profiles),
    )
    return QueuePlaybackFixture(live, effects, controller)
}

private class MapPlaybackProfileRepository(
    private val profiles: Map<PlaybackProfileTarget, PlaybackProfile>,
) : PlaybackProfileRepository {
    override fun playbackProfile(sourceId: String, target: PlaybackProfileTarget) = profiles[target]

    override fun playbackProfiles(sourceId: String) = profiles.map { PlaybackProfileAssignment(it.key, it.value) }

    override fun savePlaybackProfile(sourceId: String, target: PlaybackProfileTarget, profile: PlaybackProfile?) = Unit
}

private class QueuePlaybackEffects : NaviampCorePlaybackEffectPort {
    override val capabilities = NaviampCorePlaybackCapabilities()
    override val playbackSource = PlaybackSource.ProviderStream
    var appliedQueue: PlaybackQueue? = null
    var playerOpenCount = 0
    var pauses = 0
    var resumes = 0

    override fun pause() { pauses++ }
    override fun resume() { resumes++ }
    override fun startOrRestore() = true
    override fun seek(positionSeconds: Double) = Unit
    override fun replayCurrent(positionSeconds: Double) = Unit
    override fun setVolume(percent: Int) = Unit
    override fun stop() = Unit
    override fun applyQueue(queue: PlaybackQueue, clearPreparedNext: Boolean) { appliedQueue = queue }
    override fun applyNavigation(command: PlaybackQueueNavigationCommand) = Unit
    override fun applyRepeatMode(mode: RepeatMode) = Unit
    override fun playQueueSelection(queue: PlaybackQueue, index: Int) = Unit
}

private fun testTracks() = listOf("one", "two").map { id ->
    testTrack(id)
}

private fun testTrack(id: String) = Track(
        id = TrackId(id),
        title = id,
        artistName = "Artist",
        albumTitle = "Album",
        durationSeconds = 180,
        coverArtId = null,
        audioInfo = null,
        replayGain = null,
    )
