package app.naviamp.domain.queue

import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.playback.PlaybackProfile
import app.naviamp.domain.playback.PlaybackProfileTarget
import app.naviamp.domain.playback.PlaybackProfileTargetType
import app.naviamp.domain.playback.PlaybackTransitionMode
import kotlin.test.assertTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class PlaybackQueueTest {
    @Test
    fun repeatedPlayNextTracksPreserveInsertionOrder() {
        val queue = PlaybackQueue(
            tracks = listOf(track("current"), track("context-1"), track("context-2")),
            currentIndex = 0,
        )
            .playNextTracks(listOf(track("priority-1")))
            .playNextTracks(listOf(track("priority-2")))

        assertEquals(
            listOf(track("current"), track("priority-1"), track("priority-2"), track("context-1"), track("context-2")),
            queue.tracks,
        )
        assertEquals(listOf(track("priority-1"), track("priority-2")), queue.playNext())
        assertEquals(listOf(track("context-1"), track("context-2")), queue.contextUpNext())
    }

    @Test
    fun advancingConsumesOnlyTheStartedPriorityTrack() {
        val queue = PlaybackQueue(
            tracks = listOf(track("current"), track("priority-1"), track("priority-2"), track("context")),
            currentIndex = 0,
            playNextCount = 2,
        ).next()

        assertEquals(track("priority-1"), queue.current)
        assertEquals(listOf(track("priority-2")), queue.playNext())
        assertEquals(listOf(track("context")), queue.contextUpNext())
    }

    @Test
    fun shuffleLeavesPriorityTracksInOrder() {
        val priority = listOf(track("priority-1"), track("priority-2"))
        val context = listOf(track("context-1"), track("context-2"), track("context-3"))
        val result = PlaybackQueue(
            tracks = listOf(track("current")) + priority + context,
            currentIndex = 0,
            playNextCount = priority.size,
        ).shuffleUpcoming()

        assertNotNull(result)
        assertEquals(priority, result.first.playNext())
        assertEquals(context.toSet(), result.first.contextUpNext().toSet())
        assertEquals(context, result.second.tracks)
    }

    @Test
    fun selectingAContextTrackMovesRemainingPriorityTracksAfterIt() {
        val queue = PlaybackQueue(
            tracks = listOf(track("current"), track("priority-1"), track("priority-2"), track("context-1"), track("context-2")),
            currentIndex = 0,
            playNextCount = 2,
        ).jumpTo(3)

        assertEquals(track("context-1"), queue.current)
        assertEquals(listOf(track("priority-1"), track("priority-2")), queue.playNext())
        assertEquals(listOf(track("context-2")), queue.contextUpNext())
    }

    @Test
    fun replacingUpcomingTracksKeepsTheCurrentDuplicateOccurrence() {
        val duplicate = track("duplicate")
        val queue = PlaybackQueue(
            tracks = listOf(track("before"), duplicate, track("middle"), duplicate, track("old-upcoming")),
            currentIndex = 3,
        ).replaceUpcomingTracks(
            currentTrack = duplicate,
            upcomingTracks = listOf(track("replacement")),
        )

        assertEquals(
            listOf(track("before"), duplicate, track("middle"), duplicate, track("replacement")),
            queue.tracks,
        )
        assertEquals(3, queue.currentIndex)
        assertEquals(track("replacement"), queue.upNext().single())
    }

    @Test
    fun resolvingTrackOccurrencePrefersTheValidatedQueueIndex() {
        val duplicate = track("duplicate")
        val tracks = listOf(track("before"), duplicate, track("middle"), duplicate)

        assertEquals(3, resolveTrackOccurrenceIndex(tracks, duplicate, preferredIndex = 3))
        assertEquals(1, resolveTrackOccurrenceIndex(tracks, duplicate, preferredIndex = 2))
    }

    @Test
    fun removingPriorityTrackShrinksPriorityBlock() {
        val queue = PlaybackQueue(
            tracks = listOf(track("current"), track("priority-1"), track("priority-2"), track("context")),
            currentIndex = 0,
            playNextCount = 2,
        ).removeAt(1)

        assertEquals(listOf(track("priority-2")), queue.playNext())
        assertEquals(listOf(track("context")), queue.contextUpNext())
    }

    @Test
    fun movingExistingPriorityTrackNextPromotesItToTheFront() {
        val queue = PlaybackQueue(
            tracks = listOf(track("current"), track("priority-1"), track("priority-2"), track("priority-3"), track("context")),
            currentIndex = 0,
            playNextCount = 3,
        ).moveToNext(2)

        assertEquals(
            listOf(track("priority-2"), track("priority-1"), track("priority-3")),
            queue.playNext(),
        )
        assertEquals(listOf(track("context")), queue.contextUpNext())
    }

    @Test
    fun backToListsRecentTracksFirst() {
        val queue = PlaybackQueue(
            tracks = listOf(track("1"), track("2"), track("3")),
            currentIndex = 2,
        )

        assertEquals(listOf(track("2"), track("1")), queue.backTo())
    }

    @Test
    fun invalidCurrentIndexHasNoHistoryOrUpcomingTracks() {
        val queue = PlaybackQueue(
            tracks = listOf(track("1"), track("2")),
            currentIndex = -1,
        )

        assertEquals(emptyList(), queue.backTo())
        assertEquals(emptyList(), queue.upNext())
        assertEquals(false, queue.hasPrevious())
        assertEquals(false, queue.hasNext())
    }

    @Test
    fun adjacentIndexMovesThroughQueue() {
        val queue = PlaybackQueue(
            tracks = listOf(track("1"), track("2"), track("3")),
            currentIndex = 1,
        )

        assertEquals(2, queue.nextIndex())
        assertEquals(0, queue.previousIndex())
    }

    @Test
    fun adjacentIndexCanWrapWithQueueRepeat() {
        val lastTrackQueue = PlaybackQueue(
            tracks = listOf(track("1"), track("2")),
            currentIndex = 1,
        )
        val firstTrackQueue = lastTrackQueue.copy(currentIndex = 0)

        assertEquals(null, lastTrackQueue.nextIndex(repeatMode = RepeatMode.Off))
        assertEquals(0, lastTrackQueue.nextIndex(repeatMode = RepeatMode.Queue))
        assertEquals(1, firstTrackQueue.previousIndex(repeatMode = RepeatMode.Queue))
        assertEquals(null, firstTrackQueue.previousIndex(repeatMode = RepeatMode.Queue, wrapQueue = false))
    }

    @Test
    fun adjacentIndexCanRepeatCurrentTrack() {
        val queue = PlaybackQueue(
            tracks = listOf(track("1"), track("2")),
            currentIndex = 0,
        )

        assertEquals(0, queue.nextIndex(repeatMode = RepeatMode.Track))
        assertEquals(1, queue.nextIndex(repeatMode = RepeatMode.Track, repeatTrack = false))
    }

    @Test
    fun jumpingToUpcomingKeepsSkippedTracksUpcoming() {
        val queue = PlaybackQueue(
            tracks = listOf(track("1"), track("2"), track("3"), track("4")),
            currentIndex = 0,
        ).jumpTo(2)

        assertEquals(track("3"), queue.tracks[queue.currentIndex])
        assertEquals(listOf(track("1")), queue.backTo())
        assertEquals(listOf(track("2"), track("4")), queue.upNext())
    }

    @Test
    fun jumpingToUpcomingCanSkipThroughQueue() {
        val queue = PlaybackQueue(
            tracks = listOf(track("1"), track("2"), track("3"), track("4")),
            currentIndex = 0,
        ).jumpTo(2, moveSelectedToCurrent = false)

        assertEquals(track("3"), queue.tracks[queue.currentIndex])
        assertEquals(listOf(track("2"), track("1")), queue.backTo())
        assertEquals(listOf(track("4")), queue.upNext())
    }

    @Test
    fun removeAtRemovesUpcomingTrackWithoutChangingCurrent() {
        val queue = PlaybackQueue(
            tracks = listOf(track("1"), track("2"), track("3")),
            currentIndex = 0,
        ).removeAt(1)

        assertEquals(track("1"), queue.current)
        assertEquals(listOf(track("3")), queue.upNext())
    }

    @Test
    fun removeAtAdjustsCurrentIndexWhenRemovingHistory() {
        val queue = PlaybackQueue(
            tracks = listOf(track("1"), track("2"), track("3")),
            currentIndex = 2,
        ).removeAt(0)

        assertEquals(1, queue.currentIndex)
        assertEquals(track("3"), queue.current)
        assertEquals(listOf(track("2")), queue.backTo())
    }

    @Test
    fun clearUpcomingKeepsCurrentAndHistory() {
        val queue = PlaybackQueue(
            tracks = listOf(track("1"), track("2"), track("3"), track("4")),
            currentIndex = 2,
        ).clearUpcoming()

        assertEquals(track("3"), queue.current)
        assertEquals(listOf(track("2"), track("1")), queue.backTo())
        assertEquals(emptyList(), queue.upNext())
    }

    @Test
    fun jumpingToHistoryMakesLaterHistoryUpcoming() {
        val queue = PlaybackQueue(
            tracks = listOf(track("1"), track("2"), track("3"), track("4")),
            currentIndex = 3,
        ).jumpTo(1)

        assertEquals(track("2"), queue.tracks[queue.currentIndex])
        assertEquals(listOf(track("1")), queue.backTo())
        assertEquals(listOf(track("3"), track("4")), queue.upNext())
    }

    @Test
    fun restoringUpcomingPreservesCurrentAndHistory() {
        val queue = PlaybackQueue(
            tracks = listOf(track("1"), track("2"), track("4"), track("3")),
            currentIndex = 1,
        ).restoreUpcoming(UpcomingShuffleSnapshot(listOf(track("3"), track("4")), shuffledOrder = listOf(1, 0)))

        assertEquals(track("2"), queue.tracks[queue.currentIndex])
        assertEquals(listOf(track("1")), queue.backTo())
        assertEquals(listOf(track("3"), track("4")), queue.upNext())
    }

    @Test
    fun shuffleUpcomingReturnsOriginalUpcomingSnapshot() {
        val originalUpcoming = listOf(track("2"), track("3"), track("4"))
        val result = PlaybackQueue(
            tracks = listOf(track("1")) + originalUpcoming,
            currentIndex = 0,
        ).shuffleUpcoming()

        assertNotNull(result)
        val (queue, snapshot) = result
        assertEquals(originalUpcoming, snapshot.tracks)
        assertEquals(track("1"), queue.current)
        assertEquals(originalUpcoming.toSet(), queue.upNext().toSet())
    }

    @Test
    fun toggleUpcomingShuffleSwitchesBetweenShuffledAndRestoredQueue() {
        val originalUpcoming = listOf(track("2"), track("3"), track("4"))
        val queue = PlaybackQueue(
            tracks = listOf(track("1")) + originalUpcoming,
            currentIndex = 0,
        )

        val shuffled = assertNotNull(queue.toggleUpcomingShuffle(shuffledSnapshot = null))
        assertEquals(originalUpcoming, shuffled.shuffledSnapshot?.tracks)
        assertEquals(originalUpcoming.toSet(), shuffled.queue.upNext().toSet())

        val restored = assertNotNull(shuffled.queue.toggleUpcomingShuffle(shuffled.shuffledSnapshot))
        assertEquals(null, restored.shuffledSnapshot)
        assertEquals(originalUpcoming, restored.queue.upNext())
    }

    @Test
    fun shuffleKeepsAlbumGroupsAsShuffledRuns() {
        val album = shuffleGroup("album", PlaybackProfileTargetType.Album, start = 0, end = 6)
        val queue = PlaybackQueue((1..6).map { track(it.toString()) }, currentIndex = 0, groups = listOf(album))

        val shuffled = assertNotNull(queue.toggleUpcomingShuffle(shuffledSnapshot = null)).queue

        assertEquals("1", shuffled.groupAt(0)?.let { shuffled.tracks[it.startIndex].id.value })
        for (index in 1..5) {
            val group = assertNotNull(shuffled.groupAt(index), "index $index keeps album context")
            assertTrue(group.shuffled, "index $index is marked shuffled")
            assertEquals(album.target, group.target)
        }
        assertEquals(null, shuffled.groupForTransition(fromIndex = 1, toIndex = 2)?.takeUnless { it.shuffled })
    }

    @Test
    fun unshuffleRestoresOriginalGroups() {
        val album = shuffleGroup("album", PlaybackProfileTargetType.Album, start = 0, end = 4)
        val queue = PlaybackQueue((1..4).map { track(it.toString()) }, currentIndex = 0, groups = listOf(album))

        val shuffled = assertNotNull(queue.toggleUpcomingShuffle(shuffledSnapshot = null))
        val restored = assertNotNull(shuffled.queue.toggleUpcomingShuffle(shuffled.shuffledSnapshot)).queue

        assertEquals(queue.tracks, restored.tracks)
        val upcoming = assertNotNull(restored.groupAt(1))
        assertEquals(album.target, upcoming.target)
        assertEquals(album.profile, upcoming.profile)
        assertEquals(false, upcoming.shuffled)
        assertEquals(0, upcoming.startIndex, "the current track rejoins its album")
        assertEquals(4, upcoming.endIndexExclusive)
        assertEquals(upcoming, restored.groupForTransition(fromIndex = 1, toIndex = 2))
    }

    @Test
    fun immediateShuffleRoundTripKeepsTheCurrentTrackInItsAlbum() {
        val album = shuffleGroup("album", PlaybackProfileTargetType.Album, start = 0, end = 4)
        val queue = PlaybackQueue((1..4).map { track(it.toString()) }, currentIndex = 0, groups = listOf(album))

        val shuffled = assertNotNull(queue.toggleUpcomingShuffle(shuffledSnapshot = null))
        assertEquals(false, shuffled.queue.groupAt(0)?.shuffled, "the current track still plays in its album")
        val restored = assertNotNull(shuffled.queue.toggleUpcomingShuffle(shuffled.shuffledSnapshot)).queue

        assertEquals(queue.groups, restored.groups)
        assertEquals(album, restored.groupForTransition(fromIndex = 0, toIndex = 1))
        assertEquals("next", restored.playNextTracks(listOf(track("next"))).tracks[4].id.value,
            "Play next still waits for the album")
    }

    @Test
    fun restoreAfterAdvancingRebasesOriginalGroups() {
        val album = shuffleGroup("album", PlaybackProfileTargetType.Album, start = 1, end = 6)
        val queue = PlaybackQueue((0..5).map { track(it.toString()) }, currentIndex = 0, groups = listOf(album))

        val shuffled = assertNotNull(queue.toggleUpcomingShuffle(shuffledSnapshot = null))
        val advanced = shuffled.queue.next().next().playNextTracks(listOf(track("priority")))
        val restored = assertNotNull(advanced.toggleUpcomingShuffle(shuffled.shuffledSnapshot)).queue

        assertEquals(2, restored.currentIndex)
        assertEquals(listOf(track("priority")), restored.playNext())
        val played = shuffled.queue.tracks.subList(1, 3)
        assertEquals(
            (1..5).map { track(it.toString()) }.filterNot(played::contains),
            restored.contextUpNext(),
            "tracks already played from the shuffled order are not queued again",
        )
        val tailStart = restored.currentIndex + 2
        val group = assertNotNull(restored.groupAt(tailStart))
        assertEquals(album.target, group.target)
        assertEquals(tailStart, group.startIndex)
        assertEquals(restored.tracks.size, group.endIndexExclusive)
        assertEquals(false, group.shuffled)
        assertEquals(null, restored.groupAt(tailStart - 1), "the Play next track keeps its own context")
    }

    @Test
    fun restoreAfterAdvancingKeepsRemainingRepeatedTracksInOriginalOrder() {
        val original = listOf("a", "b", "a", "c", "a", "d").map(::track)
        val queue = PlaybackQueue(listOf(track("now")) + original, currentIndex = 0)

        repeat(20) { seed ->
            val shuffled = assertNotNull(
                queue.toggleUpcomingShuffle(null, UpcomingShufflePolicy(kotlin.random.Random(seed))),
            )
            val advanced = shuffled.queue.next().next().next()
            val remaining = advanced.contextUpNext()
            val restored = assertNotNull(advanced.toggleUpcomingShuffle(shuffled.shuffledSnapshot)).queue

            val restoredTail = restored.contextUpNext()
            assertEquals(remaining.groupingBy(Track::id).eachCount(), restoredTail.groupingBy(Track::id).eachCount())
            // The restored tail keeps the original relative order.
            var cursor = 0
            restoredTail.forEach { track ->
                while (cursor < original.size && original[cursor].id != track.id) cursor++
                assertTrue(cursor < original.size, "seed $seed: $restoredTail is not in original order")
                cursor++
            }
        }
    }

    @Test
    fun restoreAfterAdvancingKeepsTheUnplayedOccurrenceOfARepeatedTrack() {
        // "x" is on the album and again in the playlist; each occurrence has its own group.
        val album = shuffleGroup("album", PlaybackProfileTargetType.Album, start = 1, end = 3)
        val playlist = shuffleGroup("playlist", PlaybackProfileTargetType.Playlist, start = 3, end = 5)
        val queue = PlaybackQueue(
            tracks = listOf("now", "x", "y", "z", "x").map(::track),
            currentIndex = 0,
            groups = listOf(album, playlist),
        )

        repeat(40) { seed ->
            val shuffled = assertNotNull(
                queue.toggleUpcomingShuffle(null, UpcomingShufflePolicy(kotlin.random.Random(seed))),
            )
            val advanced = shuffled.queue.next().next()
            val remaining = (advanced.currentIndex + 1 until advanced.tracks.size)
                .map { advanced.tracks[it].id to advanced.groupAt(it)?.target }
            val restored = assertNotNull(advanced.toggleUpcomingShuffle(shuffled.shuffledSnapshot)).queue
            val restoredTail = (restored.currentIndex + 1 until restored.tracks.size)
                .map { restored.tracks[it].id to restored.groupAt(it)?.target }

            assertEquals(
                remaining.groupingBy { it }.eachCount(),
                restoredTail.groupingBy { it }.eachCount(),
                "seed $seed: each remaining occurrence keeps its own group",
            )
        }
    }

    @Test
    fun mixedAlbumAndPlaylistGroupsRoundTrip() {
        val album = shuffleGroup("album", PlaybackProfileTargetType.Album, start = 0, end = 3)
        val playlist = shuffleGroup("playlist", PlaybackProfileTargetType.Playlist, start = 3, end = 6)
        val queue = PlaybackQueue((1..6).map { track(it.toString()) }, currentIndex = 0, groups = listOf(album, playlist))

        val shuffled = assertNotNull(queue.toggleUpcomingShuffle(shuffledSnapshot = null))
        val restored = assertNotNull(shuffled.queue.toggleUpcomingShuffle(shuffled.shuffledSnapshot)).queue

        assertEquals(album.target, restored.groupAt(1)?.target)
        assertEquals(album.target, restored.groupAt(2)?.target)
        assertEquals(playlist.target, restored.groupAt(3)?.target)
        assertEquals(playlist.target, restored.groupAt(5)?.target)
        assertEquals(3, restored.groupAt(3)?.startIndex)
    }

    @Test
    fun moveUpcomingTrackToNextReordersWithoutDuplicating() {
        val queue = PlaybackQueue(
            tracks = listOf(track("1"), track("2"), track("3"), track("4")),
            currentIndex = 0,
        ).moveToNext(3)

        assertEquals(listOf(track("1"), track("4"), track("2"), track("3")), queue.tracks)
        assertEquals(0, queue.currentIndex)
        assertEquals(1, queue.playNextCount)
    }

    @Test
    fun moveHistoryTrackToNextPreservesCurrentTrack() {
        val queue = PlaybackQueue(
            tracks = listOf(track("1"), track("2"), track("3"), track("4")),
            currentIndex = 2,
        ).moveToNext(0)

        assertEquals(listOf(track("2"), track("3"), track("1"), track("4")), queue.tracks)
        assertEquals(track("3"), queue.current)
    }

    @Test
    fun moveUpcomingUsesOccurrenceIndexesAndKeepsCurrentPinned() {
        val firstDuplicate = track("duplicate").copy(title = "First occurrence")
        val secondDuplicate = track("duplicate").copy(title = "Second occurrence")
        val queue = PlaybackQueue(
            tracks = listOf(track("history"), track("current"), firstDuplicate, track("middle"), secondDuplicate),
            currentIndex = 1,
            playNextCount = 1,
        ).moveUpcoming(fromIndex = 4, toIndex = 2)

        assertEquals(
            listOf(track("history"), track("current"), secondDuplicate, firstDuplicate, track("middle")),
            queue.tracks,
        )
        assertEquals(track("current"), queue.current)
        assertEquals(1, queue.currentIndex)
        assertEquals(1, queue.playNextCount)
    }

    @Test
    fun moveUpcomingRejectsCurrentHistoryAndOutOfBoundsPositions() {
        val queue = PlaybackQueue(
            tracks = listOf(track("history"), track("current"), track("next")),
            currentIndex = 1,
        )

        assertEquals(queue, queue.moveUpcoming(fromIndex = 1, toIndex = 2))
        assertEquals(queue, queue.moveUpcoming(fromIndex = 0, toIndex = 2))
        assertEquals(queue, queue.moveUpcoming(fromIndex = 2, toIndex = 3))
    }

    private fun track(id: String): Track =
        Track(
            id = TrackId(id),
            title = "Track $id",
            artistName = "Artist",
            albumTitle = "Album",
            durationSeconds = 180,
            coverArtId = null,
            audioInfo = null,
            replayGain = null,
        )
}

private fun shuffleGroup(id: String, type: PlaybackProfileTargetType, start: Int, end: Int) = PlaybackQueueGroup(
    id = id,
    target = PlaybackProfileTarget(type, "$id-id"),
    label = id,
    startIndex = start,
    endIndexExclusive = end,
    profile = PlaybackProfile(transitionMode = PlaybackTransitionMode.Gapless),
)
