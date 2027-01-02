package app.naviamp.domain.settings

import app.naviamp.domain.InternetRadioStation
import app.naviamp.domain.ArtistCredit
import app.naviamp.domain.ArtistId
import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.playback.PlaybackProgress
import app.naviamp.domain.playback.PlaybackProfileTarget
import app.naviamp.domain.playback.PlaybackProfileTargetType
import app.naviamp.domain.queue.PlaybackQueue
import app.naviamp.domain.queue.PlaybackQueueGroup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaybackSessionMappingTest {
    @Test
    fun playbackSessionPreservesStructuredArtistCredits() {
        val original = track("multi").copy(
            artistCredits = listOf(
                ArtistCredit(ArtistId("artist-1"), "Artist One"),
                ArtistCredit(ArtistId("artist-2"), "Artist Two"),
            ),
        )

        val restored = PlaybackSessionSettings.fromTracks(listOf(original), currentIndex = 0)
            ?.toTracks()
            ?.single()

        assertEquals(original.artistCredits, restored?.artistCredits)
    }

    @Test
    fun playbackSessionPreservesEditionAndOriginalReleaseYears() {
        val original = track("reissue").copy(albumReleaseYear = 2002, originalReleaseYear = 1979)

        val restored = PlaybackSessionSettings.fromTracks(listOf(original), currentIndex = 0)
            ?.toTracks()
            ?.single()

        assertEquals(2002, restored?.albumReleaseYear)
        assertEquals(1979, restored?.originalReleaseYear)
    }

    @Test
    fun restoredTrackSessionBuildsQueueAndProgressFromSavedSession() {
        val session = PlaybackSessionSettings.fromTracks(
            tracks = listOf(track("one"), track("two", durationSeconds = 240)),
            currentIndex = 1,
            positionSeconds = 62.0,
        )

        val restored = session?.restoredTrackSession()

        assertEquals(1, restored?.currentIndex)
        assertEquals(TrackId("two"), restored?.currentTrack?.id)
        assertEquals(
            PlaybackQueue(tracks = session?.toTracks().orEmpty(), currentIndex = 1),
            restored?.playbackQueue,
        )
        assertEquals(
            PlaybackProgress(positionSeconds = 62.0, durationSeconds = 240.0),
            restored?.playbackProgress,
        )
    }

    @Test
    fun restoredTrackSessionRejectsInvalidCurrentIndex() {
        val session = PlaybackSessionSettings(
            tracks = listOf(SavedTrack.fromTrack(track("one"))),
            currentIndex = 4,
            positionSeconds = 12.0,
        )

        assertEquals(null, session.restoredTrackSession())
        assertEquals(PlaybackQueue(), session.restoredPlaybackQueue())
    }

    @Test
    fun playbackSessionFromQueueRejectsInvalidQueueAndDropsNonPositivePosition() {
        assertEquals(null, playbackSessionFromQueue(PlaybackQueue()))

        val session = playbackSessionFromQueue(
            queue = PlaybackQueue(tracks = listOf(track("one")), currentIndex = 0),
            positionSeconds = 0.0,
        )

        assertEquals(null, session?.positionSeconds)
    }

    @Test
    fun groupAwarePlayNextBoundarySurvivesSessionRoundTrip() {
        val group = PlaybackQueueGroup(
            id = "album:album-id",
            target = PlaybackProfileTarget(PlaybackProfileTargetType.Album, "album-id"),
            label = "Album",
            startIndex = 0,
            endIndexExclusive = 3,
        )
        val queue = PlaybackQueue(
            tracks = listOf(track("one"), track("two"), track("three"), track("context")),
            currentIndex = 0,
            groups = listOf(group),
        ).playNextTracks(listOf(track("after-album")))

        val restored = playbackSessionFromQueue(queue)?.restoredPlaybackQueue()

        assertEquals(queue, restored)
        assertEquals(
            listOf("two", "three", "after-album"),
            restored?.playNext()?.map { it.id.value },
        )
    }

    @Test
    fun playbackSessionFromCurrentTrackFallsBackToSingleTrackQueue() {
        val currentTrack = track("current")
        val session = playbackSessionFromCurrentTrack(
            currentTrack = currentTrack,
            queue = PlaybackQueue(tracks = listOf(track("other")), currentIndex = 0),
            positionSeconds = 12.0,
        )

        assertEquals(listOf(currentTrack), session?.toTracks())
        assertEquals(0, session?.currentIndex)
        assertEquals(12.0, session?.positionSeconds)
    }

    @Test
    fun adjacentTrackSessionMovesWithinBoundsAndClearsPosition() {
        val session = PlaybackSessionSettings.fromTracks(
            tracks = listOf(track("one"), track("two"), track("three")),
            currentIndex = 1,
            positionSeconds = 62.0,
        )

        val next = session?.adjacentTrackSession(1)
        val previous = session?.adjacentTrackSession(-1)
        val clamped = session?.adjacentTrackSession(99)

        assertEquals(2, next?.currentIndex)
        assertEquals(null, next?.positionSeconds)
        assertEquals(0, previous?.currentIndex)
        assertEquals(2, clamped?.currentIndex)
    }

    @Test
    fun playbackSessionSavePlanPrefersStationSession() {
        val station = InternetRadioStation(
            id = "station",
            name = "Station",
            streamUrl = "https://example.com/stream",
        )

        val plan = planPlaybackSessionSave(
            activeSourceId = "source",
            station = station,
            currentTrack = track("ignored"),
            playbackQueue = PlaybackQueue(),
            progressPositionSeconds = 10.0,
            existingSession = null,
        )

        val save = plan as PlaybackSessionSavePlan.Save
        assertEquals(PlaybackSessionSavePlan.Kind.InternetRadio, save.kind)
        assertEquals(station, save.session.internetRadioStation?.toStation())
    }

    @Test
    fun playbackSessionSavePlanFallsBackToExistingTrackPosition() {
        val currentTrack = track("current")
        val existing = playbackSessionFromCurrentTrack(
            currentTrack = currentTrack,
            queue = PlaybackQueue(tracks = listOf(currentTrack), currentIndex = 0),
            positionSeconds = 42.0,
        )

        val plan = planPlaybackSessionSave(
            activeSourceId = "source",
            station = null,
            currentTrack = currentTrack,
            playbackQueue = PlaybackQueue(tracks = listOf(currentTrack), currentIndex = 0),
            progressPositionSeconds = null,
            existingSession = existing,
        )

        val save = plan as PlaybackSessionSavePlan.Save
        assertEquals(PlaybackSessionSavePlan.Kind.Track, save.kind)
        assertEquals(42.0, save.session.positionSeconds)
    }

    @Test
    fun playbackSessionSavePlanPreservesNowPlayingVisibility() {
        val currentTrack = track("current")
        val existing = requireNotNull(
            playbackSessionFromCurrentTrack(
                currentTrack = currentTrack,
                queue = PlaybackQueue(tracks = listOf(currentTrack), currentIndex = 0),
            ),
        ).copy(nowPlayingOpen = true)

        val plan = planPlaybackSessionSave(
            activeSourceId = "source",
            station = null,
            currentTrack = currentTrack,
            playbackQueue = PlaybackQueue(tracks = listOf(currentTrack), currentIndex = 0),
            progressPositionSeconds = 10.0,
            existingSession = existing,
        ) as PlaybackSessionSavePlan.Save

        assertTrue(plan.session.nowPlayingOpen)
    }

    @Test
    fun playbackSessionRestorePlanBuildsStationAndTrackPlans() {
        val station = InternetRadioStation(
            id = "station",
            name = "Station",
            streamUrl = "https://example.com/stream",
        )
        val stationPlan = planPlaybackSessionRestore(
            PlaybackSessionSettings.fromInternetRadioStation(station),
        )
        assertEquals(station, (stationPlan as PlaybackSessionRestorePlan.InternetRadio).station)
        assertEquals("Restored Station. Press play to resume.", stationPlan.status)
        assertFalse(stationPlan.nowPlayingOpen)

        val trackSession = PlaybackSessionSettings.fromTracks(
            tracks = listOf(track("one"), track("two")),
            currentIndex = 0,
            playNextCount = 1,
            positionSeconds = 12.0,
        )?.copy(nowPlayingOpen = true)
        val trackPlan = planPlaybackSessionRestore(trackSession)
        val restoredTrack = trackPlan as PlaybackSessionRestorePlan.TrackSession
        assertEquals(TrackId("one"), restoredTrack.currentTrack.id)
        assertEquals(1, restoredTrack.playbackQueue.playNextCount)
        assertEquals(12.0, restoredTrack.restoredStartPositionSeconds)
        assertEquals("Restored Track one. Press play to resume.", restoredTrack.status)
        assertTrue(restoredTrack.nowPlayingOpen)
    }

    @Test
    fun restoredPausedTrackPreparesSidecarsWithoutStartingPlayback() {
        assertEquals(
            PlaybackSessionRestoreEffects(startPlayback = false, prepareSidecars = true),
            planPlaybackSessionRestoreEffects(
                restored = true,
                hasCurrentTrack = true,
                startPlayingOnLaunch = false,
            ),
        )
        assertEquals(
            PlaybackSessionRestoreEffects(startPlayback = true, prepareSidecars = false),
            planPlaybackSessionRestoreEffects(
                restored = true,
                hasCurrentTrack = true,
                startPlayingOnLaunch = true,
            ),
        )
        assertEquals(
            PlaybackSessionRestoreEffects(startPlayback = false, prepareSidecars = false),
            planPlaybackSessionRestoreEffects(
                restored = false,
                hasCurrentTrack = true,
                startPlayingOnLaunch = false,
            ),
        )
    }

    @Test
    fun playbackSessionThrottleRequiresSourceTargetAndElapsedIntervalUnlessForced() {
        assertEquals(
            true,
            shouldThrottlePlaybackSessionSave(
                activeSourceId = null,
                hasPlaybackTarget = true,
                force = true,
                nowMillis = 10_000L,
                lastSavedAtMillis = 9_000L,
                saveIntervalMillis = 5_000L,
            ),
        )
        assertEquals(
            true,
            shouldThrottlePlaybackSessionSave(
                activeSourceId = "source",
                hasPlaybackTarget = false,
                force = true,
                nowMillis = 10_000L,
                lastSavedAtMillis = 9_000L,
                saveIntervalMillis = 5_000L,
            ),
        )
        assertEquals(
            true,
            shouldThrottlePlaybackSessionSave(
                activeSourceId = "source",
                hasPlaybackTarget = true,
                force = false,
                nowMillis = 10_000L,
                lastSavedAtMillis = 8_000L,
                saveIntervalMillis = 5_000L,
            ),
        )
        assertEquals(
            false,
            shouldThrottlePlaybackSessionSave(
                activeSourceId = "source",
                hasPlaybackTarget = true,
                force = true,
                nowMillis = 10_000L,
                lastSavedAtMillis = 8_000L,
                saveIntervalMillis = 5_000L,
            ),
        )
    }

    private fun track(
        id: String,
        durationSeconds: Int = 180,
    ): Track =
        Track(
            id = TrackId(id),
            title = "Track $id",
            artistName = "Artist",
            albumTitle = "Album",
            durationSeconds = durationSeconds,
            coverArtId = null,
            audioInfo = null,
            replayGain = null,
        )
}
