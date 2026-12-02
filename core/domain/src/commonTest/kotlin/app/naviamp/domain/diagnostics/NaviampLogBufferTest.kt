package app.naviamp.domain.diagnostics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NaviampLogBufferTest {
    private fun line(tag: String, bytes: Int) = tag + "x".repeat(bytes - tag.length)
    private fun String.utf8Size() = encodeToByteArray().size
    private val markerPattern = Regex("dropped (\\d+) entries \\(debug (\\d+), info (\\d+), warn (\\d+), error (\\d+)\\)")

    @Test
    fun queueEvictsDebugThenInfoThenWarnThenErrorAndCoalescesMarker() {
        val buffer = NaviampLogBuffer(ringBytes = 100_000, queueBytes = 1024, markerReserveBytes = 160)
        buffer.add(line("D1", 300), NaviampLogLevel.Debug)
        buffer.add(line("I1", 300), NaviampLogLevel.Info)
        buffer.add(line("W1", 300), NaviampLogLevel.Warn)
        buffer.add(line("E1", 300), NaviampLogLevel.Error)
        buffer.add(line("E2", 300), NaviampLogLevel.Error)
        buffer.add(line("E3", 300), NaviampLogLevel.Error)
        val drained = buffer.drainPending()
        assertTrue(drained.sumOf { it.utf8Size() + 1 } <= 1024, "drained ${drained.sumOf { it.utf8Size() + 1 }}")
        assertFalse(drained.any { it.startsWith("D1") || it.startsWith("I1") || it.startsWith("W1") }, drained.toString())
        assertTrue(drained.any { it.startsWith("E3") })
        val markers = drained.filter { markerPattern.containsMatchIn(it) }
        assertEquals(1, markers.size, drained.toString())
        val counts = markerPattern.find(markers.single())!!.groupValues.drop(1).map(String::toInt)
        assertEquals(listOf(1, 1, 1), counts.subList(1, 4))
        assertEquals(counts[0], counts.subList(1, 5).sum())
        assertEquals(markers.single(), drained.first())
    }

    @Test
    fun errorOnlyFloodStaysWithinBudgetWithoutBlocking() {
        val buffer = NaviampLogBuffer(ringBytes = 4096, queueBytes = 4096, markerReserveBytes = 160)
        repeat(10_000) { buffer.add(line("E$it ", 200), NaviampLogLevel.Error) }
        val drained = buffer.drainPending()
        assertTrue(drained.sumOf { it.utf8Size() + 1 } <= 4096, "drained ${drained.sumOf { it.utf8Size() + 1 }}")
        val markers = drained.filter { markerPattern.containsMatchIn(it) }
        assertEquals(1, markers.size)
        val counts = markerPattern.find(markers.single())!!.groupValues.drop(1).map(String::toInt)
        assertEquals(10_000 - (drained.size - 1), counts[0])
        assertEquals(counts[0], counts[4])
        assertTrue(drained.last().startsWith("E9999 "))
    }

    @Test
    fun drainResetsTheMarker() {
        val buffer = NaviampLogBuffer(ringBytes = 4096, queueBytes = 600, markerReserveBytes = 160)
        repeat(5) { buffer.add(line("E$it", 200), NaviampLogLevel.Error) }
        buffer.drainPending()
        buffer.add(line("I", 100), NaviampLogLevel.Info)
        assertEquals(listOf(line("I", 100)), buffer.drainPending())
    }

    @Test
    fun oversizedSingleLineIsTruncatedToFitTheQueue() {
        val buffer = NaviampLogBuffer(ringBytes = 1024, queueBytes = 1024, markerReserveBytes = 160)
        buffer.add("ü".repeat(5_000), NaviampLogLevel.Error)
        val drained = buffer.drainPending()
        assertTrue(drained.sumOf { it.utf8Size() + 1 } <= 1024)
        assertTrue(buffer.ringText().utf8Size() <= 1024)
    }

    @Test
    fun ringKeepsNewestWithinBytes() {
        val buffer = NaviampLogBuffer(ringBytes = 1024, queueBytes = 100_000, markerReserveBytes = 160)
        repeat(20) { buffer.add(line("L" + it.toString().padStart(2, '0'), 100), NaviampLogLevel.Debug) }
        val ring = buffer.ringText()
        assertTrue(ring.utf8Size() <= 1024, "ring ${ring.utf8Size()}")
        assertTrue(ring.trimEnd().endsWith(line("L19", 100)))
        assertFalse(ring.contains("L00"))
    }

    @Test
    fun clearEmptiesRingAndQueueAndBumpsGeneration() {
        val buffer = NaviampLogBuffer()
        buffer.add("a", NaviampLogLevel.Error)
        val before = buffer.generation
        buffer.clear()
        assertEquals(before + 1, buffer.generation)
        assertEquals("", buffer.ringText())
        assertTrue(buffer.drainPending().isEmpty())
    }
}
