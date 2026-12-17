package app.naviamp.domain.queue

import app.naviamp.domain.Track
import kotlin.random.Random

/** Remembers only the last shuffle, across on/off toggles, for this queue owner. */
class UpcomingShufflePolicy(private val random: Random = Random.Default) {
    private var previousOrder: List<Track>? = null

    fun selectOrder(tracks: List<Track>): List<Track> = selectIndexOrder(tracks).map(tracks::get)

    /** A new order as original positions, so queue groups can follow their tracks. */
    fun selectIndexOrder(tracks: List<Track>): List<Int> {
        fun order(indexes: List<Int>) = indexes.map(tracks::get)
        fun acceptable(candidate: List<Int>) = order(candidate).let { it != tracks && it != previousOrder }
        fun accept(candidate: List<Int>) = candidate.also { previousOrder = order(it) }
        val identity = tracks.indices.toList()

        repeat(8) {
            val candidate = identity.shuffled(random)
            if (acceptable(candidate)) return accept(candidate)
        }

        // Bound the work even for an unlucky (or deterministic) random source. Swapping the
        // first distinct pair supplies another order; either pivot can supply a third order.
        val different = tracks.indexOfFirst { it != tracks.firstOrNull() }
        if (different < 0) return accept(identity)
        var alternative: List<Int> = identity
        for (pivot in listOf(0, different)) {
            for (index in tracks.indices) {
                if (tracks[index] == tracks[pivot]) continue
                val candidate = identity.toMutableList().apply {
                    this[pivot] = index
                    this[index] = pivot
                }
                alternative = candidate
                if (acceptable(candidate)) return accept(candidate)
            }
        }
        // Two distinguishable items have only one order other than the original.
        return accept(alternative)
    }
}
