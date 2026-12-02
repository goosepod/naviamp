package app.naviamp.domain.queue

import app.naviamp.domain.Track

enum class RepeatMode {
    Off,
    Queue,
    Track,
}

data class PlaybackQueue(
    val tracks: List<Track> = emptyList(),
    val currentIndex: Int = -1,
    val playNextCount: Int = 0,
    val groups: List<PlaybackQueueGroup> = emptyList(),
) {
    val current: Track?
        get() = tracks.getOrNull(currentIndex)

    /**
     * Groups sorted by start with invalid and overlapping ones dropped. Computed once per queue
     * value, because playback progress looks groups up several times a second.
     */
    internal val sortedGroups: List<PlaybackQueueGroup> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val accepted = ArrayList<PlaybackQueueGroup>(groups.size)
        groups.mapNotNull { it.normalized(tracks.size) }
            .sortedBy(PlaybackQueueGroup::startIndex)
            .forEach { group ->
                if (accepted.lastOrNull()?.let { it.endIndexExclusive > group.startIndex } != true) accepted += group
            }
        accepted
    }

    fun backTo(): List<Track> =
        if (currentIndex in tracks.indices) {
            tracks.take(currentIndex).asReversed()
        } else {
            emptyList()
        }

    fun upNext(): List<Track> =
        if (currentIndex in tracks.indices) {
            tracks.drop(currentIndex + 1)
        } else {
            emptyList()
        }

    fun playNext(): List<Track> =
        upNext().take(effectivePlayNextCount)

    fun contextUpNext(): List<Track> =
        upNext().drop(effectivePlayNextCount)

    private val effectivePlayNextCount: Int
        get() = playNextCount.coerceIn(0, upNext().size)

    fun hasNext(): Boolean =
        currentIndex in tracks.indices && currentIndex + 1 < tracks.size

    fun hasPrevious(): Boolean =
        currentIndex in tracks.indices && currentIndex > 0

    fun next(repeatMode: RepeatMode = RepeatMode.Off): PlaybackQueue {
        val targetIndex = nextIndex(repeatMode = repeatMode, repeatTrack = false) ?: return this
        return jumpTo(targetIndex)
    }

    fun previous(repeatMode: RepeatMode = RepeatMode.Off): PlaybackQueue {
        val targetIndex = previousIndex(repeatMode = repeatMode, repeatTrack = false) ?: return this
        return jumpTo(targetIndex)
    }

    fun adjacentIndex(
        offset: Int,
        repeatMode: RepeatMode = RepeatMode.Off,
        repeatTrack: Boolean = true,
        wrapQueue: Boolean = true,
    ): Int? {
        if (offset == 0) return currentIndex.takeIf { it in tracks.indices }
        if (currentIndex !in tracks.indices) return null
        if (repeatTrack && repeatMode == RepeatMode.Track) return currentIndex

        val nextIndex = currentIndex + offset
        if (nextIndex in tracks.indices) return nextIndex
        if (!wrapQueue || repeatMode != RepeatMode.Queue || tracks.isEmpty()) return null

        return when {
            offset > 0 && currentIndex == tracks.lastIndex -> 0
            offset < 0 && currentIndex == 0 -> tracks.lastIndex
            else -> null
        }
    }

    fun nextIndex(
        repeatMode: RepeatMode = RepeatMode.Off,
        repeatTrack: Boolean = true,
        wrapQueue: Boolean = true,
    ): Int? =
        adjacentIndex(
            offset = 1,
            repeatMode = repeatMode,
            repeatTrack = repeatTrack,
            wrapQueue = wrapQueue,
        )

    fun previousIndex(
        repeatMode: RepeatMode = RepeatMode.Off,
        repeatTrack: Boolean = true,
        wrapQueue: Boolean = true,
    ): Int? =
        adjacentIndex(
            offset = -1,
            repeatMode = repeatMode,
            repeatTrack = repeatTrack,
            wrapQueue = wrapQueue,
        )

    fun withTracks(
        tracks: List<Track>,
        currentIndex: Int = 0,
    ): PlaybackQueue =
        if (tracks.isEmpty()) {
            PlaybackQueue()
        } else {
            PlaybackQueue(
                tracks = tracks,
                currentIndex = currentIndex.coerceIn(tracks.indices),
            )
        }

    fun appendTracks(
        tracks: List<Track>,
        maxHistory: Int? = null,
    ): PlaybackQueue {
        if (tracks.isEmpty()) return this

        val prunedTrackCount = maxHistory
            ?.let { (currentIndex - it.coerceAtLeast(0)).coerceAtLeast(0) }
            ?: 0
        return PlaybackQueue(
            tracks = (this.tracks + tracks).drop(prunedTrackCount),
            currentIndex = currentIndex - prunedTrackCount,
            playNextCount = effectivePlayNextCount,
            groups = groups.afterDroppingPrefix(
                droppedTrackCount = prunedTrackCount,
                remainingTrackCount = this.tracks.size + tracks.size - prunedTrackCount,
            ),
        )
    }

    fun appendGroupedTracks(
        tracks: List<Track>,
        group: PlaybackQueueGroup,
        maxHistory: Int? = null,
    ): PlaybackQueue {
        if (tracks.isEmpty()) return this
        val next = appendTracks(tracks, maxHistory)
        val start = next.tracks.size - tracks.size
        val appendedGroup = group.copy(
            startIndex = start,
            endIndexExclusive = next.tracks.size,
        )
        return next.copy(groups = (next.groups + appendedGroup).normalized(next.tracks.size))
    }

    fun playNextTracks(
        tracks: List<Track>,
        maxHistory: Int? = null,
    ): PlaybackQueue {
        if (tracks.isEmpty()) return this
        if (currentIndex !in this.tracks.indices) return appendTracks(tracks, maxHistory)

        val prunedTrackCount = maxHistory
            ?.let { (currentIndex - it.coerceAtLeast(0)).coerceAtLeast(0) }
            ?: 0
        val insertionIndex = playNextInsertionIndex()
        val retainedGroups = groups
            .afterDroppingPrefix(prunedTrackCount, this.tracks.size - prunedTrackCount)
            .afterInserting(
                insertionIndex = insertionIndex - prunedTrackCount,
                insertedTrackCount = tracks.size,
                resultingTrackCount = this.tracks.size + tracks.size - prunedTrackCount,
            )
        return PlaybackQueue(
            tracks = (
                this.tracks.take(insertionIndex) +
                    tracks +
                    this.tracks.drop(insertionIndex)
                ).drop(prunedTrackCount),
            currentIndex = currentIndex - prunedTrackCount,
            playNextCount = insertionIndex - currentIndex - 1 + tracks.size,
            groups = retainedGroups,
        )
    }

    /** Inserts ahead of every queued priority item, even when the current track belongs to a group. */
    fun playNextTrack(
        track: Track,
        maxHistory: Int? = null,
    ): PlaybackQueue {
        if (currentIndex !in tracks.indices) return appendTracks(listOf(track), maxHistory)

        val prunedTrackCount = maxHistory
            ?.let { (currentIndex - it.coerceAtLeast(0)).coerceAtLeast(0) }
            ?: 0
        val insertionIndex = currentIndex + 1
        val retainedGroups = groups
            .afterDroppingPrefix(prunedTrackCount, tracks.size - prunedTrackCount)
            .afterInserting(
                insertionIndex = insertionIndex - prunedTrackCount,
                insertedTrackCount = 1,
                resultingTrackCount = tracks.size + 1 - prunedTrackCount,
            )
        return PlaybackQueue(
            tracks = (
                tracks.take(insertionIndex) +
                    track +
                    tracks.drop(insertionIndex)
                ).drop(prunedTrackCount),
            currentIndex = currentIndex - prunedTrackCount,
            playNextCount = effectivePlayNextCount + 1,
            groups = retainedGroups,
        )
    }

    fun playNextGroupedTracks(
        tracks: List<Track>,
        group: PlaybackQueueGroup,
        maxHistory: Int? = null,
    ): PlaybackQueue {
        if (tracks.isEmpty()) return this
        if (currentIndex !in this.tracks.indices) {
            return PlaybackQueue(
                tracks = tracks,
                currentIndex = 0,
                groups = listOf(group.copy(startIndex = 0, endIndexExclusive = tracks.size)),
            )
        }

        val prunedTrackCount = maxHistory
            ?.let { (currentIndex - it.coerceAtLeast(0)).coerceAtLeast(0) }
            ?: 0
        val insertionIndex = playNextInsertionIndex() - prunedTrackCount
        val next = playNextTracks(tracks, maxHistory)
        val retainedGroups = groups
            .afterDroppingPrefix(prunedTrackCount, this.tracks.size - prunedTrackCount)
            .afterInserting(insertionIndex, tracks.size, next.tracks.size)
        val insertedGroup = group.copy(
            startIndex = insertionIndex,
            endIndexExclusive = insertionIndex + tracks.size,
        )
        return next.copy(groups = (retainedGroups + insertedGroup).normalized(next.tracks.size))
    }

    private fun playNextInsertionIndex(): Int {
        val priorityEnd = currentIndex + 1 + effectivePlayNextCount
        // A shuffled group no longer plays in order, so Play next does not wait for it to finish.
        val currentGroup = groupAt()?.takeUnless(PlaybackQueueGroup::shuffled) ?: return priorityEnd
        val lineageId = currentGroup.id
            .substringBefore(":after:")
            .substringBefore(":reordered:")
        val groupEnd = normalizedGroups()
            .filter { group ->
                (group == currentGroup || group.id.isGeneratedContinuationOf(lineageId)) &&
                    group.startIndex <= priorityEnd
            }
            .maxOfOrNull(PlaybackQueueGroup::endIndexExclusive)
            ?: currentGroup.endIndexExclusive
        return maxOf(priorityEnd, groupEnd)
    }

    fun replaceUpcomingTracks(
        currentTrack: Track,
        upcomingTracks: List<Track>,
        maxHistory: Int? = null,
    ): PlaybackQueue {
        val currentQueueIndex = resolveTrackOccurrenceIndex(
            tracks = tracks,
            track = currentTrack,
            preferredIndex = currentIndex,
        )
            ?: currentIndex
        val currentQueueTrack = tracks.getOrNull(currentQueueIndex) ?: currentTrack
        val prunedTrackCount = maxHistory
            ?.let { (currentQueueIndex - it.coerceAtLeast(0)).coerceAtLeast(0) }
            ?: 0
        val history = tracks
            .take(currentQueueIndex)
            .drop(prunedTrackCount)
        val priorityTracks = playNext()
        val dedupedUpcoming = upcomingTracks.filterNot { track ->
            track.id == currentQueueTrack.id ||
                history.any { it.id == track.id } ||
                priorityTracks.any { it.id == track.id }
        }

        val resultTracks = history + currentQueueTrack + priorityTracks + dedupedUpcoming
        // Where each resulting track came from, so groups keep only the tracks that remain (#667).
        // The replacement tracks are new (-1) and never join a group.
        val originalIndexes = (prunedTrackCount until currentQueueIndex).toList() +
            (if (currentQueueIndex in tracks.indices) currentQueueIndex else -1) +
            priorityTracks.indices.map { currentIndex + 1 + it } +
            List(dedupedUpcoming.size) { -1 }
        return PlaybackQueue(
            tracks = resultTracks,
            currentIndex = history.size,
            playNextCount = priorityTracks.size,
            groups = normalizedGroups().afterReordering(originalIndexes, resultTracks.size),
        )
    }

    /**
     * Shuffles the context tracks after the current track and Play next prefix. Queue groups follow
     * their tracks as runs and are marked shuffled, so transitions stop while ReplayGain context
     * stays. The snapshot keeps the original order and groups so turning shuffle off restores both.
     */
    fun shuffleUpcoming(
        shuffle: UpcomingShufflePolicy = UpcomingShufflePolicy(),
    ): Pair<PlaybackQueue, UpcomingShuffleSnapshot>? {
        val priorityTracks = playNext()
        val originalUpcoming = contextUpNext()
        if (originalUpcoming.size < 2 || currentIndex !in tracks.indices) return null
        val tailStart = currentIndex + 1 + priorityTracks.size
        val order = shuffle.selectIndexOrder(originalUpcoming)
        val originalIndexes = (0 until tailStart).toList() + order.map { tailStart + it }
        val currentGroups = normalizedGroups()
        // Only the shuffled tail loses its order: a group that also covers the current track or
        // Play next prefix keeps that part unshuffled under its own id.
        val shuffledGroups = currentGroups.afterReordering(originalIndexes, tracks.size)
            .flatMap { group ->
                when {
                    group.endIndexExclusive <= tailStart -> listOf(group)
                    group.startIndex >= tailStart -> listOf(group.copy(shuffled = true))
                    else -> listOf(
                        group.copy(endIndexExclusive = tailStart),
                        group.copy(id = "${group.id}:shuffled:$tailStart", startIndex = tailStart, shuffled = true),
                    )
                }
            }
        return copy(
            tracks = tracks.take(tailStart) + order.map(originalUpcoming::get),
            playNextCount = priorityTracks.size,
            groups = shuffledGroups,
        ) to upcomingShuffleSnapshot().copy(shuffledOrder = order)
    }

    /** The context tracks after the current track and Play next prefix, with their groups rebased. */
    fun upcomingShuffleSnapshot(): UpcomingShuffleSnapshot {
        val context = contextUpNext()
        val tailStart = tracks.size - context.size
        return UpcomingShuffleSnapshot(
            tracks = context,
            groups = normalizedGroups().afterDroppingPrefix(tailStart, context.size),
        )
    }

    fun toggleUpcomingShuffle(
        shuffledSnapshot: UpcomingShuffleSnapshot?,
        shuffle: UpcomingShufflePolicy = UpcomingShufflePolicy(),
    ): UpcomingShuffleToggle? =
        if (shuffledSnapshot == null) {
            val (queue, snapshot) = shuffleUpcoming(shuffle) ?: return null
            UpcomingShuffleToggle(queue = queue, shuffledSnapshot = snapshot)
        } else {
            UpcomingShuffleToggle(queue = restoreUpcoming(shuffledSnapshot), shuffledSnapshot = null)
        }

    /**
     * Puts the snapshot's tracks and groups back after the current track and Play next prefix.
     * Only occurrences still waiting in the shuffled tail come back, so tracks already played or
     * removed while shuffled are not queued again. The remaining tail is matched against the
     * shuffled order from its end, so a repeated track restores the occurrence that did not play.
     */
    fun restoreUpcoming(snapshot: UpcomingShuffleSnapshot): PlaybackQueue {
        if (currentIndex !in this.tracks.indices) return this
        val priorityTracks = playNext()
        val head = this.tracks.take(currentIndex + 1) + priorityTracks
        val keptIndexes = snapshot.remainingIndexes(contextUpNext())
        val restoredTracks = keptIndexes.map(snapshot.tracks::get)
        val keptGroups = snapshot.groups.afterReordering(keptIndexes, restoredTracks.size)
        val headGroups = normalizedGroups().normalized(head.size).toMutableList()
        val restoredGroups = mutableListOf<PlaybackQueueGroup>()
        keptGroups.forEach { snapshotGroup ->
            val group = snapshotGroup.copy(
                startIndex = snapshotGroup.startIndex + head.size,
                endIndexExclusive = snapshotGroup.endIndexExclusive + head.size,
            )
            val sameGroupIndex = headGroups.indexOfFirst { it.id == group.id }
            val sameGroup = headGroups.getOrNull(sameGroupIndex)
            when {
                // The group's earlier part still ends where the restored tracks begin: join them.
                sameGroup != null && sameGroup.endIndexExclusive == group.startIndex &&
                    sameGroup.shuffled == group.shuffled && sameGroup.target == group.target ->
                    headGroups[sameGroupIndex] = sameGroup.copy(endIndexExclusive = group.endIndexExclusive)
                sameGroup != null -> restoredGroups += group.copy(id = "${group.id}:restored:${head.size}")
                else -> restoredGroups += group
            }
        }
        val resultTracks = head + restoredTracks
        return copy(
            tracks = resultTracks,
            playNextCount = priorityTracks.size,
            groups = (headGroups + restoredGroups).normalized(resultTracks.size),
        )
    }

    fun removeAt(index: Int): PlaybackQueue {
        if (index !in tracks.indices) return this
        val nextTracks = tracks.filterIndexed { trackIndex, _ -> trackIndex != index }
        if (nextTracks.isEmpty()) return PlaybackQueue()
        val nextCurrentIndex = when {
            currentIndex !in tracks.indices -> currentIndex
            index < currentIndex -> currentIndex - 1
            index == currentIndex -> currentIndex.coerceAtMost(nextTracks.lastIndex)
            else -> currentIndex
        }
        val priorityRange = (currentIndex + 1) until (currentIndex + 1 + effectivePlayNextCount)
        val nextPlayNextCount = when {
            index in priorityRange -> effectivePlayNextCount - 1
            index == currentIndex && effectivePlayNextCount > 0 -> effectivePlayNextCount - 1
            else -> effectivePlayNextCount
        }
        return PlaybackQueue(
            tracks = nextTracks,
            currentIndex = nextCurrentIndex.takeIf { it in nextTracks.indices } ?: -1,
            playNextCount = nextPlayNextCount.coerceAtLeast(0),
        )
    }

    fun moveToNext(index: Int): PlaybackQueue {
        if (index !in tracks.indices || currentIndex !in tracks.indices) return this
        val priorityRange = (currentIndex + 1) until (currentIndex + 1 + effectivePlayNextCount)
        if (index == currentIndex || index == currentIndex + 1) return this

        val reordered = tracks.toMutableList()
        val selected = reordered.removeAt(index)
        val adjustedCurrentIndex = currentIndex - if (index < currentIndex) 1 else 0
        val selectedWasPriority = index in priorityRange
        val insertionIndex = if (selectedWasPriority) {
            adjustedCurrentIndex + 1
        } else {
            adjustedCurrentIndex + 1 + effectivePlayNextCount
        }
        reordered.add(insertionIndex, selected)
        return PlaybackQueue(
            tracks = reordered,
            currentIndex = adjustedCurrentIndex,
            playNextCount = effectivePlayNextCount + if (selectedWasPriority) 0 else 1,
        )
    }

    /** Reorders one upcoming queue occurrence to an absolute upcoming queue position. */
    fun moveUpcoming(
        fromIndex: Int,
        toIndex: Int,
    ): PlaybackQueue {
        val upcomingRange = (currentIndex + 1)..tracks.lastIndex
        if (currentIndex !in tracks.indices || fromIndex !in upcomingRange || toIndex !in upcomingRange) return this
        if (fromIndex == toIndex) return this

        val originalIndexes = tracks.indices.toMutableList()
        val movedIndex = originalIndexes.removeAt(fromIndex)
        originalIndexes.add(toIndex, movedIndex)
        return copy(
            tracks = originalIndexes.map(tracks::get),
            playNextCount = effectivePlayNextCount,
            groups = normalizedGroups().afterReordering(originalIndexes, tracks.size),
        )
    }

    /** Moves an existing occurrence after the active group and every earlier Play Next request. */
    fun moveToPlayNext(index: Int): PlaybackQueue {
        if (index !in tracks.indices || currentIndex !in tracks.indices || index == currentIndex) return this

        val originalIndexes = tracks.indices.toMutableList()
        val selectedIndex = originalIndexes.removeAt(index)
        var insertionIndex = playNextInsertionIndex()
        if (index < insertionIndex) insertionIndex -= 1
        val adjustedCurrentIndex = currentIndex - if (index < currentIndex) 1 else 0
        originalIndexes.add(insertionIndex, selectedIndex)
        return PlaybackQueue(
            tracks = originalIndexes.map(tracks::get),
            currentIndex = adjustedCurrentIndex,
            playNextCount = insertionIndex - adjustedCurrentIndex,
            groups = normalizedGroups().afterReordering(originalIndexes, tracks.size),
        )
    }

    fun clearUpcoming(): PlaybackQueue {
        if (currentIndex !in tracks.indices) return PlaybackQueue()
        return copy(
            tracks = tracks.take(currentIndex + 1),
            playNextCount = 0,
            groups = normalizedGroups().mapNotNull { it.normalized(currentIndex + 1) },
        )
    }

    /** Removes every queued occurrence except the track that is currently playing. */
    fun retainCurrentOnly(): PlaybackQueue {
        val currentTrack = current ?: return PlaybackQueue()
        return PlaybackQueue(tracks = listOf(currentTrack), currentIndex = 0)
    }

    fun removePlayedHistory(): PlaybackQueue {
        if (currentIndex !in tracks.indices || currentIndex <= 0) return this
        return PlaybackQueue(
            tracks = tracks.drop(currentIndex),
            currentIndex = 0,
            playNextCount = effectivePlayNextCount,
            groups = groups.afterDroppingPrefix(
                droppedTrackCount = currentIndex,
                remainingTrackCount = tracks.size - currentIndex,
            ),
        )
    }

    fun jumpTo(
        index: Int,
        moveSelectedToCurrent: Boolean = true,
    ): PlaybackQueue {
        if (index !in tracks.indices || index == currentIndex) return this
        if (currentIndex !in tracks.indices) return copy(currentIndex = index, playNextCount = 0)
        if (!moveSelectedToCurrent) return copy(currentIndex = index, playNextCount = 0)

        val priorityRange = (currentIndex + 1) until (currentIndex + 1 + effectivePlayNextCount)
        val historyIndexes = if (index > currentIndex) (0..currentIndex).toList() else (0 until index).toList()
        val remainingPriorityIndexes = priorityRange
            .filter { it != index }
        val excludedIndexes = historyIndexes.toSet() + priorityRange.toSet() + index
        val remainingContextIndexes = tracks.indices.filter { it !in excludedIndexes }
        val selectedIndexes = historyIndexes + index + remainingPriorityIndexes + remainingContextIndexes
        return PlaybackQueue(
            tracks = selectedIndexes.map(tracks::get),
            currentIndex = historyIndexes.size,
            playNextCount = remainingPriorityIndexes.size,
            groups = normalizedGroups().afterReordering(selectedIndexes, tracks.size),
        )
    }
}

fun resolveTrackOccurrenceIndex(
    tracks: List<Track>,
    track: Track,
    preferredIndex: Int? = null,
): Int? =
    preferredIndex
        ?.takeIf { index -> tracks.getOrNull(index)?.id == track.id }
        ?: tracks.indexOfFirst { it.id == track.id }.takeIf { it >= 0 }

data class UpcomingShuffleToggle(
    val queue: PlaybackQueue,
    val shuffledSnapshot: UpcomingShuffleSnapshot?,
)

/**
 * The upcoming context tracks before a shuffle, with their queue groups indexed from 0.
 * [shuffledOrder] lists, for each position of the shuffled tail, the original index it came from.
 */
data class UpcomingShuffleSnapshot(
    val tracks: List<Track>,
    val groups: List<PlaybackQueueGroup> = emptyList(),
    val shuffledOrder: List<Int> = tracks.indices.toList(),
) {
    /**
     * Original indexes of the occurrences still in [remainingTail], in original order. Playback
     * consumes the shuffled tail from its front, so each remaining track is matched to the latest
     * unmatched shuffled position with the same id, walking back from the end.
     */
    internal fun remainingIndexes(remainingTail: List<Track>): List<Int> {
        val order = shuffledOrder.filter { it in tracks.indices }
        val kept = BooleanArray(tracks.size)
        var cursor = order.size
        remainingTail.asReversed().forEach { track ->
            var position = cursor - 1
            while (position >= 0 && tracks[order[position]].id != track.id) position--
            if (position >= 0) {
                kept[order[position]] = true
                cursor = position
            }
        }
        return tracks.indices.filter { kept[it] }
    }
}
