package app.naviamp.domain.diagnostics

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * Byte-bounded in-memory log: a ring of recent rendered lines (for previews and crash reports) and a
 * pending queue awaiting the file writer. Updates are lock-free over immutable state, so a crashing
 * thread can always read the ring and a caller never blocks.
 */
@OptIn(ExperimentalAtomicApi::class)
class NaviampLogBuffer(
    private val ringBytes: Int = 131_072,
    private val queueBytes: Int = 262_144,
    private val markerReserveBytes: Int = 160,
) {
    private data class Entry(val line: String, val level: NaviampLogLevel, val bytes: Int)

    private data class Drops(val debug: Int = 0, val info: Int = 0, val warn: Int = 0, val error: Int = 0) {
        val total get() = debug + info + warn + error

        fun plus(level: NaviampLogLevel) = when (level) {
            NaviampLogLevel.Debug -> copy(debug = debug + 1)
            NaviampLogLevel.Info -> copy(info = info + 1)
            NaviampLogLevel.Warn -> copy(warn = warn + 1)
            NaviampLogLevel.Error -> copy(error = error + 1)
        }

        fun render() = "dropped $total entries (debug $debug, info $info, warn $warn, error $error)"
    }

    private data class State(
        val ring: List<Entry> = emptyList(),
        val ringSize: Int = 0,
        val pending: List<Entry> = emptyList(),
        val pendingSize: Int = 0,
        val drops: Drops = Drops(),
        val generation: Long = 0,
    )

    private val state = AtomicReference(State())

    val generation: Long get() = state.load().generation

    fun add(line: String, level: NaviampLogLevel) {
        val maxLine = minOf(ringBytes, queueBytes - markerReserveBytes) - 1
        val text = truncateUtf8(line, maxLine.coerceAtLeast(0))
        val entry = Entry(text, level, text.encodeToByteArray().size + 1)
        while (true) {
            val current = state.load()
            if (state.compareAndSet(current, current.with(entry))) return
        }
    }

    /** Pending lines oldest first, preceded by one coalesced drop marker when entries were evicted. */
    fun drainPending(): List<String> {
        while (true) {
            val current = state.load()
            val next = current.copy(pending = emptyList(), pendingSize = 0, drops = Drops())
            if (state.compareAndSet(current, next)) {
                val marker = current.drops.takeIf { it.total > 0 }?.render()
                return listOfNotNull(marker) + current.pending.map(Entry::line)
            }
        }
    }

    fun ringText(): String {
        val ring = state.load().ring
        if (ring.isEmpty()) return ""
        return ring.joinToString(separator = "\n", postfix = "\n") { it.line }
    }

    fun clear() {
        while (true) {
            val current = state.load()
            if (state.compareAndSet(current, State(generation = current.generation + 1))) return
        }
    }

    private fun State.with(entry: Entry): State {
        var ring = ring + entry
        var ringSize = ringSize + entry.bytes
        var dropFromRing = 0
        while (ringSize > ringBytes && dropFromRing < ring.size) ringSize -= ring[dropFromRing++].bytes
        if (dropFromRing > 0) ring = ring.subList(dropFromRing, ring.size).toList()

        val pending = (pending + entry).toMutableList()
        var pendingSize = pendingSize + entry.bytes
        var drops = drops
        val budget = queueBytes - markerReserveBytes
        while (pendingSize > budget && pending.isNotEmpty()) {
            val victim = NaviampLogLevel.entries.firstNotNullOf { level ->
                pending.indexOfFirst { it.level == level }.takeIf { it >= 0 }
            }
            val removed = pending.removeAt(victim)
            pendingSize -= removed.bytes
            drops = drops.plus(removed.level)
        }
        return copy(ring = ring, ringSize = ringSize, pending = pending, pendingSize = pendingSize, drops = drops)
    }
}
