package app.naviamp.domain.diagnostics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NaviampIncidentsTest {
    private val t0 = 1_800_000_000_000L
    private val launched = NaviampIncidentState(featureFirstSeenMillis = t0 - 60_000, newestSeenExitMillis = t0 - 60_000)

    private fun crashLine(id: String, pid: Int, at: String) =
        "NAVIAMP-CRASH id=$id pid=$pid at=$at type=java.lang.IllegalStateException"

    private fun exit(reason: NaviampExitReason, pid: Int, at: Long, importance: NaviampExitImportance = NaviampExitImportance.Foreground) =
        NaviampExitRecord(reason, importance, status = 0, pid = pid, epochMillis = at)

    // 2027-01-15T08:00:00Z == t0
    private val t0Iso = "2027-01-15T08:00:00Z"

    @Test
    fun capturedCrashBecomesLastIncidentAndPrompts() {
        val result = reconcileNaviampIncidents(launched, crashLine("c1", 4242, t0Iso), emptyList(), nowMillis = t0 + 5_000)
        val last = assertNotNull(result.state.last)
        assertEquals("c1", last.id)
        assertEquals(4242, last.pid)
        assertEquals(t0, last.epochMillis)
        assertEquals(NaviampIncidentKind.UnexpectedClose, last.kind)
        assertTrue(last.hasStack)
        assertEquals("java.lang.IllegalStateException", last.errorType)
        assertEquals("c1", result.prompt?.id)
    }

    @Test
    fun acknowledgedIncidentDoesNotPromptAgainAcrossLoads() {
        val store = FakeNaviampLogFileStore()
        val repository = NaviampIncidentRepository(store)
        val first = reconcileNaviampIncidents(launched, crashLine("c1", 1, t0Iso), emptyList(), t0 + 1)
        repository.save(acknowledgeNaviampIncident(first.state))
        val second = reconcileNaviampIncidents(repository.load(), crashLine("c1", 1, t0Iso), emptyList(), t0 + 2)
        assertNull(second.prompt)
        assertEquals("c1", second.state.last?.id)
    }

    @Test
    fun unacknowledgedIncidentPromptsAgainOnNextLaunch() {
        val first = reconcileNaviampIncidents(launched, crashLine("c1", 1, t0Iso), emptyList(), t0 + 1)
        val second = reconcileNaviampIncidents(first.state, crashLine("c1", 1, t0Iso), emptyList(), t0 + 2)
        assertEquals("c1", second.prompt?.id)
    }

    @Test
    fun matchingExitRecordEnrichesCapturedIncidentWithoutReprompt() {
        val captured = acknowledgeNaviampIncident(
            reconcileNaviampIncidents(launched, crashLine("c1", 4242, t0Iso), emptyList(), t0 + 1).state,
        )
        val result = reconcileNaviampIncidents(captured, crashLine("c1", 4242, t0Iso), listOf(exit(NaviampExitReason.Crash, 4242, t0 + 1_500)), t0 + 10_000)
        val last = assertNotNull(result.state.last)
        assertEquals("c1", last.id)
        assertEquals(NaviampExitReason.Crash, last.osReason)
        assertTrue(last.hasStack)
        assertNull(result.prompt)
    }

    @Test
    fun incidentSequenceAlbumsCrashAckOsRecordThenBackgroundReclaim() {
        val captured = reconcileNaviampIncidents(launched, crashLine("albums", 4242, t0Iso), emptyList(), t0 + 1)
        assertEquals("albums", captured.prompt?.id)
        val acknowledged = acknowledgeNaviampIncident(captured.state)

        val osRecord = reconcileNaviampIncidents(
            acknowledged, crashLine("albums", 4242, t0Iso), listOf(exit(NaviampExitReason.Crash, 4242, t0 + 800)), t0 + 60_000,
        )
        assertNull(osRecord.prompt)

        val reclaim = exit(NaviampExitReason.LowMemory, 5555, t0 + 3_600_000, NaviampExitImportance.Background)
        val later = reconcileNaviampIncidents(
            osRecord.state, crashLine("albums", 4242, t0Iso), listOf(exit(NaviampExitReason.Crash, 4242, t0 + 800), reclaim), t0 + 4_000_000,
        )
        assertNull(later.prompt)
        val last = assertNotNull(later.state.last)
        assertEquals("albums", last.id)
        assertTrue(last.hasStack)
        assertEquals(NaviampExitReason.Crash, last.osReason)
        assertEquals("albums", later.state.acknowledgedId)
        assertEquals(listOf(reclaim), later.loggedExits)
    }

    @Test
    fun olderOsRecordNeverReplacesNewerCapturedReport() {
        val captured = reconcileNaviampIncidents(launched, crashLine("c1", 1, t0Iso), emptyList(), t0 + 1).state
        val result = reconcileNaviampIncidents(captured, crashLine("c1", 1, t0Iso), listOf(exit(NaviampExitReason.Anr, 99, t0 - 30_000)), t0 + 2)
        assertEquals("c1", result.state.last?.id)
    }

    @Test
    fun newerPromptingExitReplacesAnOlderIncident() {
        val captured = acknowledgeNaviampIncident(reconcileNaviampIncidents(launched, crashLine("c1", 1, t0Iso), emptyList(), t0 + 1).state)
        val result = reconcileNaviampIncidents(captured, crashLine("c1", 1, t0Iso), listOf(exit(NaviampExitReason.CrashNative, 77, t0 + 90_000)), t0 + 100_000)
        val last = assertNotNull(result.state.last)
        assertEquals(NaviampExitReason.CrashNative, last.osReason)
        assertEquals(false, last.hasStack)
        assertEquals(last.id, result.prompt?.id)
    }

    @Test
    fun foregroundLowMemoryPromptsAsMemoryKill_backgroundDoesNot() {
        val foreground = reconcileNaviampIncidents(launched, null, listOf(exit(NaviampExitReason.LowMemory, 3, t0)), t0 + 1)
        assertEquals(NaviampIncidentKind.ForegroundMemoryKill, foreground.prompt?.kind)
        val background = reconcileNaviampIncidents(
            launched, null, listOf(exit(NaviampExitReason.LowMemory, 3, t0, NaviampExitImportance.Background)), t0 + 1,
        )
        assertNull(background.prompt)
        assertNull(background.state.last)
        assertEquals(1, background.loggedExits.size)
    }

    @Test
    fun nonPromptingExitsNeverPrompt() {
        listOf(NaviampExitReason.Other, NaviampExitReason.UserRequested, NaviampExitReason.ExitSelf, NaviampExitReason.PackageUpdated)
            .forEach { reason ->
                val result = reconcileNaviampIncidents(launched, null, listOf(exit(reason, 3, t0)), t0 + 1)
                assertNull(result.prompt, reason.name)
            }
    }

    @Test
    fun firstLaunchAfterUpgradeSuppressesOlderExits() {
        val exits = (1..20).map { exit(NaviampExitReason.Crash, it, t0 - it * 60_000L) }
        val result = reconcileNaviampIncidents(NaviampIncidentState(), null, exits, nowMillis = t0)
        assertNull(result.prompt)
        assertNull(result.state.last)
        assertEquals(t0, result.state.featureFirstSeenMillis)
        assertEquals(t0 - 60_000, result.state.newestSeenExitMillis)
        assertTrue(result.loggedExits.isEmpty())
    }

    @Test
    fun exitsAreNotReportedTwice() {
        val exits = listOf(exit(NaviampExitReason.LowMemory, 3, t0, NaviampExitImportance.Background))
        val first = reconcileNaviampIncidents(launched, null, exits, t0 + 1)
        val second = reconcileNaviampIncidents(first.state, null, exits, t0 + 2)
        assertEquals(1, first.loggedExits.size)
        assertTrue(second.loggedExits.isEmpty())
    }

    @Test
    fun malformedCrashLineIsIgnored() {
        val result = reconcileNaviampIncidents(launched, "garbage", emptyList(), t0)
        assertNull(result.state.last)
    }

    @Test
    fun corruptIncidentFileLoadsAsEmptyState() {
        val store = FakeNaviampLogFileStore()
        store.files[NaviampLogFiles.Incident] = "{not json"
        assertEquals(NaviampIncidentState(), NaviampIncidentRepository(store).load())
    }
}
