package app.naviamp.domain.playback

import app.naviamp.domain.queue.PlaybackQueue
import app.naviamp.domain.queue.RepeatMode

class PlaybackQueueSelectionManager(
    private val controls: PlaybackQueueControlManager = PlaybackQueueControlManager(),
) {

    fun selectNext(
        queue: PlaybackQueue,
        repeatMode: RepeatMode,
    ): PlaybackQueueSelectionUpdate =
        selectAdjacent(
            queue = queue,
            offset = 1,
            repeatMode = repeatMode,
            wrapQueue = true,
        )

    fun selectPrevious(
        queue: PlaybackQueue,
        repeatMode: RepeatMode,
    ): PlaybackQueueSelectionUpdate =
        selectAdjacent(
            queue = queue,
            offset = -1,
            repeatMode = repeatMode,
            wrapQueue = false,
        )

    fun selectJump(
        queue: PlaybackQueue,
        index: Int,
        moveSelectedToCurrent: Boolean = true,
    ): PlaybackQueueSelectionUpdate =
        if (index in queue.tracks.indices && index != queue.currentIndex) {
            PlaybackQueueSelectionUpdate(
                queue = queue.jumpTo(index, moveSelectedToCurrent),
                changed = true,
            )
        } else {
            PlaybackQueueSelectionUpdate(queue = queue, changed = false)
        }

    fun finishCurrentTrack(
        queue: PlaybackQueue,
        repeatMode: RepeatMode,
        removePlayedTracksFromQueue: Boolean = false,
    ): PlaybackQueueFinishedUpdate {
        val nextIndex = queue.nextIndex(repeatMode = repeatMode)
            ?: return PlaybackQueueFinishedUpdate(
                queue = if (removePlayedTracksFromQueue && repeatMode == RepeatMode.Off) {
                    PlaybackQueue()
                } else {
                    queue
                },
                command = PlaybackQueueFinishedCommand.None,
            )
        val command = if (nextIndex == queue.currentIndex) {
            PlaybackQueueFinishedCommand.ReplayCurrent
        } else {
            PlaybackQueueFinishedCommand.PlayNext
        }
        val nextQueue = queue.jumpTo(nextIndex)
            .let { updatedQueue ->
                if (
                    removePlayedTracksFromQueue &&
                    repeatMode == RepeatMode.Off &&
                    command == PlaybackQueueFinishedCommand.PlayNext
                ) {
                    updatedQueue.removePlayedHistory()
                } else {
                    updatedQueue
                }
            }
        return PlaybackQueueFinishedUpdate(
            queue = nextQueue,
            command = command,
        )
    }

    fun selectAdjacent(
        queue: PlaybackQueue,
        offset: Int,
        repeatMode: RepeatMode,
        wrapQueue: Boolean = true,
    ): PlaybackQueueSelectionUpdate {
        val nextIndex = queue.adjacentIndex(
            offset = offset,
            repeatMode = repeatMode,
            repeatTrack = false,
            wrapQueue = wrapQueue,
        ) ?: return PlaybackQueueSelectionUpdate(queue = queue, changed = false)
        return PlaybackQueueSelectionUpdate(
            queue = queue.jumpTo(nextIndex),
            changed = nextIndex != queue.currentIndex,
        )
    }

}
