package app.naviamp.domain.playback

import app.naviamp.domain.Track
import app.naviamp.domain.TrackId
import app.naviamp.domain.queue.PlaybackQueue
import app.naviamp.domain.queue.RepeatMode
import app.naviamp.domain.queue.UpcomingShufflePolicy
import app.naviamp.domain.settings.PreviousButtonBehavior
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class PlaybackQueueManagerTest {
    @Test
    fun startQueueValidatesSelectionIndex() {
        val one = track("one")
        val two = track("two")

        assertEquals(
            PlaybackQueueMutationUpdate(
                queue = PlaybackQueue(tracks = listOf(one, two), currentIndex = 1),
                changed = true,
                clearPreparedNext = true,
            ),
            PlaybackQueueManager().startQueue(
                tracks = listOf(one, two),
                index = 1,
            ),
        )
        assertEquals(
            PlaybackQueueMutationUpdate(
                queue = PlaybackQueue(),
                changed = false,
            ),
            PlaybackQueueManager().startQueue(
                tracks = listOf(one, two),
                index = 2,
            ),
        )
    }

    @Test
    fun restoreQueueUsesSameValidationAsStart() {
        val one = track("one")

        assertEquals(
            PlaybackQueueMutationUpdate(
                queue = PlaybackQueue(tracks = listOf(one), currentIndex = 0),
                changed = true,
                clearPreparedNext = true,
            ),
            PlaybackQueueManager().restoreQueue(
                tracks = listOf(one),
                index = 0,
            ),
        )
        assertEquals(
            PlaybackQueueMutationUpdate(
                queue = PlaybackQueue(),
                changed = false,
            ),
            PlaybackQueueManager().restoreQueue(
                tracks = emptyList(),
                index = 0,
            ),
        )
    }

    @Test
    fun clearQueueReturnsEmptyQueueMutation() {
        assertEquals(
            PlaybackQueueMutationUpdate(
                queue = PlaybackQueue(),
                changed = true,
                clearPreparedNext = true,
            ),
            PlaybackQueueManager().clearQueue(),
        )
    }

    @Test
    fun appendTracksStartsInactiveEmptyQueueAtFirstTrack() {
        val one = track("one")

        assertEquals(
            PlaybackQueueUpdate(
                queue = PlaybackQueue(tracks = listOf(one), currentIndex = 0),
                tracksChanged = true,
                status = "Added 1 track to queue.",
                outcome = PlaybackQueueAddOutcome.AddedToQueue,
            ),
            PlaybackQueueManager().appendTracks(
                currentQueue = PlaybackQueue(),
                tracksToAdd = listOf(one),
            ),
        )
    }

    @Test
    fun appendTracksAppendsToExistingQueueAndKeepsCurrentIndex() {
        val one = track("one")
        val two = track("two")

        assertEquals(
            PlaybackQueueUpdate(
                queue = PlaybackQueue(tracks = listOf(one, two), currentIndex = 0),
                tracksChanged = true,
                status = "Added 1 track to queue.",
                outcome = PlaybackQueueAddOutcome.AddedToQueue,
            ),
            PlaybackQueueManager().appendTracks(
                currentQueue = PlaybackQueue(tracks = listOf(one), currentIndex = 0),
                tracksToAdd = listOf(two),
            ),
        )
    }

    @Test
    fun playNextTracksInsertsAfterCurrentAndKeepsCurrentIndex() {
        val one = track("one")
        val two = track("two")
        val three = track("three")

        assertEquals(
            PlaybackQueueUpdate(
                queue = PlaybackQueue(tracks = listOf(one, three, two), currentIndex = 0, playNextCount = 1),
                tracksChanged = true,
                status = "Added 1 track to play next.",
                outcome = PlaybackQueueAddOutcome.AddedToPlayNext,
            ),
            PlaybackQueueManager().playNextTracks(
                currentQueue = PlaybackQueue(tracks = listOf(one, two), currentIndex = 0),
                tracksToAdd = listOf(three),
            ),
        )
    }

    @Test
    fun playNextTracksStartsInactiveEmptyQueueAtFirstTrack() {
        val one = track("one")

        assertEquals(
            PlaybackQueueUpdate(
                queue = PlaybackQueue(tracks = listOf(one), currentIndex = 0),
                tracksChanged = true,
                status = "Added 1 track to play next.",
                outcome = PlaybackQueueAddOutcome.AddedToPlayNext,
            ),
            PlaybackQueueManager().playNextTracks(
                currentQueue = PlaybackQueue(),
                tracksToAdd = listOf(one),
            ),
        )
    }

    @Test
    fun appendTracksDeduplicatesExistingTracksWhenRequested() {
        val one = track("one")
        val two = track("two")

        assertEquals(
            PlaybackQueueUpdate(
                queue = PlaybackQueue(tracks = listOf(one, two), currentIndex = 0),
                tracksChanged = true,
                status = "Added 1 popular tracks to queue.",
                outcome = PlaybackQueueAddOutcome.AddedToQueue,
            ),
            PlaybackQueueManager().appendTracks(
                currentQueue = PlaybackQueue(tracks = listOf(one), currentIndex = 0),
                tracksToAdd = listOf(one, two),
                label = "popular tracks",
                existingTracks = listOf(one),
                deduplicateExisting = true,
            ),
        )
    }

    @Test
    fun appendTracksReportsNoChangeForEmptyOrAlreadyQueuedTracks() {
        val one = track("one")
        val currentQueue = PlaybackQueue(tracks = listOf(one), currentIndex = 0)

        assertEquals(
            PlaybackQueueUpdate(
                queue = currentQueue,
                tracksChanged = false,
                status = "No tracks found.",
                outcome = PlaybackQueueAddOutcome.NothingFound,
            ),
            PlaybackQueueManager().appendTracks(
                currentQueue = currentQueue,
                tracksToAdd = emptyList(),
            ),
        )
        assertEquals(
            PlaybackQueueUpdate(
                queue = currentQueue,
                tracksChanged = false,
                status = "Popular tracks are already in the queue.",
                outcome = PlaybackQueueAddOutcome.AlreadyQueued,
            ),
            PlaybackQueueManager().appendTracks(
                currentQueue = currentQueue,
                tracksToAdd = listOf(one),
                label = "popular tracks",
                existingTracks = listOf(one),
                deduplicateExisting = true,
            ),
        )
    }

    @Test
    fun appendQueueTracksReturnsMutationUpdateWithoutStatus() {
        val one = track("one")
        val two = track("two")
        val queue = PlaybackQueue(tracks = listOf(one), currentIndex = 0)

        assertEquals(
            PlaybackQueueMutationUpdate(
                queue = PlaybackQueue(tracks = listOf(one, two), currentIndex = 0),
                changed = true,
            ),
            PlaybackQueueManager().appendQueueTracks(
                currentQueue = queue,
                tracksToAdd = listOf(two),
            ),
        )
        assertEquals(
            PlaybackQueueMutationUpdate(queue = queue, changed = false),
            PlaybackQueueManager().appendQueueTracks(
                currentQueue = queue,
                tracksToAdd = emptyList(),
            ),
        )
    }

    @Test
    fun applyPlaybackQueueUpdateSetsStatusAndReplacesChangedQueueOnly() {
        val one = track("one")
        val two = track("two")
        val currentQueue = PlaybackQueue(tracks = listOf(one), currentIndex = 0)
        val nextQueue = PlaybackQueue(tracks = listOf(one, two), currentIndex = 0)
        val statuses = mutableListOf<String>()
        val replacements = mutableListOf<PlaybackQueue>()

        assertEquals(
            true,
            applyPlaybackQueueUpdate(
                update = PlaybackQueueUpdate(
                    queue = nextQueue,
                    tracksChanged = true,
                    status = "Added 1 track to queue.",
                outcome = PlaybackQueueAddOutcome.AddedToQueue,
                ),
                setStatus = statuses::add,
                replaceQueue = replacements::add,
            ),
        )
        assertEquals(listOf("Added 1 track to queue."), statuses)
        assertEquals(listOf(nextQueue), replacements)

        assertEquals(
            false,
            applyPlaybackQueueUpdate(
                update = PlaybackQueueUpdate(
                    queue = currentQueue,
                    tracksChanged = false,
                    status = "No tracks found.",
                outcome = PlaybackQueueAddOutcome.NothingFound,
                ),
                setStatus = statuses::add,
                replaceQueue = replacements::add,
            ),
        )
        assertEquals(listOf("Added 1 track to queue.", "No tracks found."), statuses)
        assertEquals(listOf(nextQueue), replacements)
    }

    @Test
    fun updateTrackReplacesMatchingQueueTrackOnly() {
        val one = track("one")
        val two = track("two")
        val updatedTwo = two.copy(title = "Updated")
        val queue = PlaybackQueue(tracks = listOf(one, two), currentIndex = 0)

        assertEquals(
            PlaybackQueueMutationUpdate(
                queue = PlaybackQueue(tracks = listOf(one, updatedTwo), currentIndex = 0),
                changed = true,
            ),
            PlaybackQueueManager().updateTrack(queue, updatedTwo),
        )
        assertEquals(
            PlaybackQueueMutationUpdate(queue = queue, changed = false),
            PlaybackQueueManager().updateTrack(queue, track("missing")),
        )
    }

    @Test
    fun replaceUpcomingTracksClearsPreparedNext() {
        val one = track("one")
        val two = track("two")
        val three = track("three")
        val queue = PlaybackQueue(tracks = listOf(one, two), currentIndex = 0)

        assertEquals(
            PlaybackQueueMutationUpdate(
                queue = PlaybackQueue(tracks = listOf(one, three), currentIndex = 0),
                changed = true,
                clearPreparedNext = true,
            ),
            PlaybackQueueManager().replaceUpcomingTracks(
                currentQueue = queue,
                currentTrack = one,
                upcomingTracks = listOf(three),
            ),
        )
    }

    @Test
    fun cycleRepeatModeUsesSharedQueueOrder() {
        val manager = PlaybackQueueManager()

        assertEquals(RepeatMode.Queue, manager.cycleRepeatMode(RepeatMode.Off))
        assertEquals(RepeatMode.Track, manager.cycleRepeatMode(RepeatMode.Queue))
        assertEquals(RepeatMode.Off, manager.cycleRepeatMode(RepeatMode.Track))
        assertEquals(RepeatMode.Queue, nextRepeatMode(RepeatMode.Off))
    }

    @Test
    fun toggleUpcomingShuffleReturnsQueueAndSnapshotUpdates() {
        val one = track("one")
        val two = track("two")
        val three = track("three")
        val queue = PlaybackQueue(tracks = listOf(one, two, three), currentIndex = 0)
        val manager = PlaybackQueueManager()

        val shuffled = manager.toggleUpcomingShuffle(queue, shuffledSnapshot = null)

        assertEquals(true, shuffled.changed)
        assertEquals(listOf(two, three), shuffled.shuffledSnapshot?.tracks)
        assertEquals(one, shuffled.queue.tracks.first())

        assertEquals(
            PlaybackShuffleUpdate(
                queue = queue,
                shuffledSnapshot = null,
                changed = true,
            ),
            manager.toggleUpcomingShuffle(shuffled.queue, shuffledSnapshot = shuffled.shuffledSnapshot),
        )
    }

    @Test
    fun repeatedShuffleEnablesVaryWhileOffRestoresAndPriorityStaysPinned() {
        val history = track("history")
        val current = track("current")
        val priority = track("priority")
        val upcoming = (1..5).map { track(it.toString()) }
        val original = PlaybackQueue(listOf(history, current, priority) + upcoming, currentIndex = 1, playNextCount = 1)
        val manager = PlaybackQueueManager(mutation = PlaybackQueueMutationManager(
            UpcomingShufflePolicy(object : Random() {
                override fun nextBits(bitCount: Int): Int = 0
                override fun nextInt(until: Int): Int = until - 1
            }),
        ))
        var previous = upcoming
        repeat(6) {
            val enabled = manager.toggleUpcomingShuffle(original, shuffledSnapshot = null)
            assertEquals(true, enabled.changed)
            assertEquals(upcoming, enabled.shuffledSnapshot?.tracks)
            assertEquals(listOf(history, current, priority), enabled.queue.tracks.take(3))
            assertEquals(1, enabled.queue.currentIndex)
            assertEquals(1, enabled.queue.playNextCount)
            assertEquals(upcoming.toSet(), enabled.queue.contextUpNext().toSet())
            assertNotEquals(upcoming, enabled.queue.contextUpNext())
            assertNotEquals(previous, enabled.queue.contextUpNext())
            previous = enabled.queue.contextUpNext()
            val disabled = manager.toggleUpcomingShuffle(enabled.queue, enabled.shuffledSnapshot)
            assertEquals(original, disabled.queue)
            assertEquals(null, disabled.shuffledSnapshot)
        }
    }

    @Test
    fun toggleUpcomingShuffleReportsNoChangeWhenQueueCannotShuffle() {
        val one = track("one")
        val queue = PlaybackQueue(tracks = listOf(one), currentIndex = 0)

        assertEquals(
            PlaybackShuffleUpdate(
                queue = queue,
                shuffledSnapshot = null,
                changed = false,
            ),
            PlaybackQueueManager().toggleUpcomingShuffle(queue, shuffledSnapshot = null),
        )
    }

    @Test
    fun previousCommandRestartsBeforeSelectingPreviousWhenConfigured() {
        val one = track("one")
        val two = track("two")
        val queue = PlaybackQueue(tracks = listOf(one, two), currentIndex = 1)

        assertEquals(
            PlaybackQueueNavigationCommand.RestartCurrent,
            PlaybackQueueManager().previousCommand(
                queue = queue,
                previousButtonBehavior = PreviousButtonBehavior.RestartThenPrevious,
                positionSeconds = 4.0,
                restartThresholdSeconds = 3.0,
            ),
        )
    }

    @Test
    fun previousCommandSelectsPreviousOnlyWhenAvailable() {
        val one = track("one")
        val two = track("two")
        val manager = PlaybackQueueManager()

        assertEquals(
            PlaybackQueueNavigationCommand.Previous,
            manager.previousCommand(
                queue = PlaybackQueue(tracks = listOf(one, two), currentIndex = 1),
                previousButtonBehavior = PreviousButtonBehavior.AlwaysPrevious,
                positionSeconds = 10.0,
                restartThresholdSeconds = 3.0,
            ),
        )
        assertEquals(
            PlaybackQueueNavigationCommand.None,
            manager.previousCommand(
                queue = PlaybackQueue(tracks = listOf(one, two), currentIndex = 0),
                previousButtonBehavior = PreviousButtonBehavior.AlwaysPrevious,
                positionSeconds = 10.0,
                restartThresholdSeconds = 3.0,
            ),
        )
    }

    @Test
    fun nextCommandAllowsQueueRepeatWrap() {
        val one = track("one")
        val two = track("two")
        val queue = PlaybackQueue(tracks = listOf(one, two), currentIndex = 1)
        val manager = PlaybackQueueManager()

        assertEquals(PlaybackQueueNavigationCommand.None, manager.nextCommand(queue, RepeatMode.Off))
        assertEquals(PlaybackQueueNavigationCommand.Next, manager.nextCommand(queue, RepeatMode.Queue))
    }

    @Test
    fun jumpCommandValidatesQueueIndex() {
        val one = track("one")
        val two = track("two")
        val queue = PlaybackQueue(tracks = listOf(one, two), currentIndex = 0)

        assertEquals(
            PlaybackQueueNavigationCommand.JumpTo(index = 1, moveSelectedToCurrent = false),
            PlaybackQueueManager().jumpCommand(
                queue = queue,
                index = 1,
                moveSelectedToCurrent = false,
            ),
        )
        assertEquals(
            PlaybackQueueNavigationCommand.None,
            PlaybackQueueManager().jumpCommand(queue, index = 0),
        )
        assertEquals(
            PlaybackQueueNavigationCommand.None,
            PlaybackQueueManager().jumpCommand(queue, index = 2),
        )
    }

    @Test
    fun planAdjacentActionUsesCurrentQueueAndRestartPolicy() {
        val one = track("one")
        val two = track("two")
        val queue = listOf(one, two)
        val manager = PlaybackQueueManager()

        assertEquals(
            PlaybackAdjacentAction.PlayTrack(track = two, queue = queue),
            manager.planAdjacentAction(
                currentTrack = one,
                activeQueue = queue,
                offset = 1,
                repeatMode = RepeatMode.Off,
                previousButtonBehavior = PreviousButtonBehavior.RestartThenPrevious,
                positionSeconds = 0.0,
                restartThresholdSeconds = 3.0,
            ),
        )
        assertEquals(
            PlaybackAdjacentAction.RestartCurrent,
            manager.planAdjacentAction(
                currentTrack = two,
                activeQueue = queue,
                offset = -1,
                repeatMode = RepeatMode.Off,
                previousButtonBehavior = PreviousButtonBehavior.RestartThenPrevious,
                positionSeconds = 4.0,
                restartThresholdSeconds = 3.0,
            ),
        )
    }

    @Test
    fun finishCurrentTrackAdvancesOrStopsFromRepeatMode() {
        val one = track("one")
        val two = track("two")
        val queue = PlaybackQueue(tracks = listOf(one, two), currentIndex = 0)
        val manager = PlaybackQueueManager()

        assertEquals(
            PlaybackQueueFinishedUpdate(
                queue = PlaybackQueue(tracks = listOf(one, two), currentIndex = 1),
                command = PlaybackQueueFinishedCommand.PlayNext,
            ),
            manager.finishCurrentTrack(queue, RepeatMode.Off),
        )
        assertEquals(
            PlaybackQueueFinishedUpdate(
                queue = PlaybackQueue(tracks = listOf(one, two), currentIndex = 0),
                command = PlaybackQueueFinishedCommand.ReplayCurrent,
            ),
            manager.finishCurrentTrack(queue, RepeatMode.Track),
        )
        assertEquals(
            PlaybackQueueFinishedUpdate(
                queue = PlaybackQueue(tracks = listOf(one, two), currentIndex = 1),
                command = PlaybackQueueFinishedCommand.None,
            ),
            manager.finishCurrentTrack(
                queue = PlaybackQueue(tracks = listOf(one, two), currentIndex = 1),
                repeatMode = RepeatMode.Off,
            ),
        )
    }

    @Test
    fun finishCurrentTrackWrapsQueueRepeat() {
        val one = track("one")
        val two = track("two")
        val queue = PlaybackQueue(tracks = listOf(one, two), currentIndex = 1)

        assertEquals(
            PlaybackQueueFinishedUpdate(
                queue = PlaybackQueue(tracks = listOf(one, two), currentIndex = 0),
                command = PlaybackQueueFinishedCommand.PlayNext,
            ),
            PlaybackQueueManager().finishCurrentTrack(queue, RepeatMode.Queue),
        )
    }

    @Test
    fun finishCurrentTrackCanRemovePlayedHistory() {
        val one = track("one")
        val two = track("two")
        val three = track("three")
        val queue = PlaybackQueue(tracks = listOf(one, two, three), currentIndex = 1)

        assertEquals(
            PlaybackQueueFinishedUpdate(
                queue = PlaybackQueue(tracks = listOf(three), currentIndex = 0),
                command = PlaybackQueueFinishedCommand.PlayNext,
            ),
            PlaybackQueueManager().finishCurrentTrack(
                queue = queue,
                repeatMode = RepeatMode.Off,
                removePlayedTracksFromQueue = true,
            ),
        )
    }

    @Test
    fun finishCurrentTrackCanClearQueueAtEndWhenRemovingPlayedTracks() {
        val one = track("one")
        val queue = PlaybackQueue(tracks = listOf(one), currentIndex = 0)

        assertEquals(
            PlaybackQueueFinishedUpdate(
                queue = PlaybackQueue(),
                command = PlaybackQueueFinishedCommand.None,
            ),
            PlaybackQueueManager().finishCurrentTrack(
                queue = queue,
                repeatMode = RepeatMode.Off,
                removePlayedTracksFromQueue = true,
            ),
        )
    }

    @Test
    fun finishCurrentTrackDoesNotRemoveHistoryWhenRepeatingQueue() {
        val one = track("one")
        val two = track("two")
        val queue = PlaybackQueue(tracks = listOf(one, two), currentIndex = 1)

        assertEquals(
            PlaybackQueueFinishedUpdate(
                queue = PlaybackQueue(tracks = listOf(one, two), currentIndex = 0),
                command = PlaybackQueueFinishedCommand.PlayNext,
            ),
            PlaybackQueueManager().finishCurrentTrack(
                queue = queue,
                repeatMode = RepeatMode.Queue,
                removePlayedTracksFromQueue = true,
            ),
        )
    }

    @Test
    fun preparedNextIndexUsesSharedRepeatModePolicy() {
        val one = track("one")
        val two = track("two")
        val queue = PlaybackQueue(tracks = listOf(one, two), currentIndex = 1)
        val manager = PlaybackQueueManager()

        assertEquals(null, manager.nextPreparedQueueIndex(queue, RepeatMode.Off))
        assertEquals(0, manager.nextPreparedQueueIndex(queue, RepeatMode.Queue))
        assertEquals(1, manager.nextPreparedQueueIndex(queue, RepeatMode.Track))
        assertEquals(true, manager.shouldPrepareNextQueueIndex(preparedNextIndex = null, nextQueueIndex = 1))
        assertEquals(false, manager.shouldPrepareNextQueueIndex(preparedNextIndex = 1, nextQueueIndex = 1))
    }

    @Test
    fun selectAdjacentUsesRepeatAndWrapPolicy() {
        val one = track("one")
        val two = track("two")
        val queue = PlaybackQueue(tracks = listOf(one, two), currentIndex = 0)
        val manager = PlaybackQueueManager()

        assertEquals(
            PlaybackQueueSelectionUpdate(
                queue = PlaybackQueue(tracks = listOf(one, two), currentIndex = 1),
                changed = true,
            ),
            manager.selectAdjacent(
                queue = queue,
                offset = 1,
                repeatMode = RepeatMode.Off,
            ),
        )
        assertEquals(
            PlaybackQueueSelectionUpdate(queue = queue, changed = false),
            manager.selectAdjacent(
                queue = queue,
                offset = -1,
                repeatMode = RepeatMode.Off,
                wrapQueue = false,
            ),
        )
        assertEquals(
            PlaybackQueueSelectionUpdate(
                queue = PlaybackQueue(tracks = listOf(one, two), currentIndex = 1),
                changed = true,
            ),
            manager.selectAdjacent(
                queue = queue,
                offset = -1,
                repeatMode = RepeatMode.Queue,
                wrapQueue = true,
            ),
        )
    }

    @Test
    fun selectCurrentNextAndPreviousUseSharedPolicy() {
        val one = track("one")
        val two = track("two")
        val queue = PlaybackQueue(tracks = listOf(one, two), currentIndex = 0)
        val manager = PlaybackQueueManager()

        assertEquals(
            PlaybackQueueSelectionUpdate(queue = queue, changed = true),
            manager.selectCurrent(queue),
        )
        assertEquals(
            PlaybackQueueSelectionUpdate(queue = PlaybackQueue(tracks = listOf(one, two), currentIndex = 1), changed = true),
            manager.selectNext(queue, RepeatMode.Off),
        )
        assertEquals(
            PlaybackQueueSelectionUpdate(queue = queue, changed = false),
            manager.selectPrevious(queue, RepeatMode.Queue),
        )
    }

    @Test
    fun selectJumpMovesUpcomingTrackWhenRequested() {
        val one = track("one")
        val two = track("two")
        val three = track("three")
        val queue = PlaybackQueue(tracks = listOf(one, two, three), currentIndex = 0)

        assertEquals(
            PlaybackQueueSelectionUpdate(
                queue = PlaybackQueue(tracks = listOf(one, three, two), currentIndex = 1),
                changed = true,
            ),
            PlaybackQueueManager().selectJump(
                queue = queue,
                index = 2,
                moveSelectedToCurrent = true,
            ),
        )
        assertEquals(
            PlaybackQueueSelectionUpdate(
                queue = PlaybackQueue(tracks = listOf(one, two, three), currentIndex = 2),
                changed = true,
            ),
            PlaybackQueueManager().selectJump(
                queue = queue,
                index = 2,
                moveSelectedToCurrent = false,
            ),
        )
        assertEquals(
            PlaybackQueueSelectionUpdate(queue = queue, changed = false),
            PlaybackQueueManager().selectJump(queue = queue, index = 0),
        )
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
