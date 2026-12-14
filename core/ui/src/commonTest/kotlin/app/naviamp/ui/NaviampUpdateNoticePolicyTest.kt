package app.naviamp.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NaviampUpdateNoticePolicyTest {
    private val hour = 60L * 60L * 1_000L
    private val day = 24L * hour
    private val release = NaviampAvailableUpdate("v2.14.0", "Naviamp v2.14.0", "https://example.invalid/v2.14.0")

    @Test
    fun announcesAReleaseThreeTimesWithOneThenThreeDayGaps() {
        val clock = TestClock(1_000L)
        val scheduler = NaviampUpdateNoticeScheduler(MemoryNaviampUpdateNoticeHistoryStore(), { clock.now })

        assertTrue(scheduler.claim(release), "first found")

        clock.now += day - 1
        assertFalse(scheduler.claim(release), "second waits a full day")
        clock.now += 1
        assertTrue(scheduler.claim(release), "second after one day")

        clock.now += 3 * day - 1
        assertFalse(scheduler.claim(release), "third waits three days")
        clock.now += 1
        assertTrue(scheduler.claim(release), "third after three days")

        clock.now += 365 * day
        assertFalse(scheduler.claim(release), "never a fourth time")
    }

    @Test
    fun dailyChecksWhileOpenFollowTheSchedule() {
        val clock = TestClock(0L)
        val scheduler = NaviampUpdateNoticeScheduler(MemoryNaviampUpdateNoticeHistoryStore(), { clock.now })
        val shownOnDays = (0..10).filter { dayIndex ->
            clock.now = dayIndex * day
            scheduler.claim(release)
        }
        assertEquals(listOf(0, 1, 4), shownOnDays)
    }

    @Test
    fun aDifferentReleaseStartsANewCount() {
        val clock = TestClock(0L)
        val scheduler = NaviampUpdateNoticeScheduler(MemoryNaviampUpdateNoticeHistoryStore(), { clock.now })
        assertTrue(scheduler.claim(release))
        clock.now += day
        assertTrue(scheduler.claim(release))
        clock.now += 3 * day
        assertTrue(scheduler.claim(release))

        val beta = release.copy(version = "v2.15.0-beta.1")
        val stable = release.copy(version = "v2.15.0")
        clock.now += hour
        assertTrue(scheduler.claim(beta), "newer prerelease is announced at once")
        clock.now += hour
        assertTrue(scheduler.claim(stable), "the following stable release is counted separately")
        clock.now += hour
        assertFalse(scheduler.claim(stable), "and then waits for its own gap")
    }

    @Test
    fun historySurvivesARestart() {
        val store = MemoryNaviampUpdateNoticeHistoryStore()
        val clock = TestClock(10_000L)
        assertTrue(NaviampUpdateNoticeScheduler(store, { clock.now }).claim(release))

        // A relaunch builds a new scheduler over the same device history.
        clock.now += hour
        assertFalse(NaviampUpdateNoticeScheduler(store, { clock.now }).claim(release))
        clock.now += day
        assertTrue(NaviampUpdateNoticeScheduler(store, { clock.now }).claim(release))
        assertEquals(NaviampUpdateNoticeHistory(NaviampUpdateNoticeRecord("v2.14.0", 2, clock.now)), store.load())
    }

    @Test
    fun missingOrCorruptHistoryStartsTheCountAtZero() {
        assertNull(decodeNaviampUpdateNoticeHistory(null))
        assertNull(decodeNaviampUpdateNoticeHistory(""))
        assertNull(decodeNaviampUpdateNoticeHistory("{not json"))
        assertNull(decodeNaviampUpdateNoticeHistory("""{"version":"v2.14.0","timesShown":1,"lastShownEpochMillis":1}"""))
        assertNull(decodeNaviampUpdateNoticeHistory("""{"releases":7}"""))
        assertNull(decodeNaviampUpdateNoticeHistory("""[1,2,3]"""))
        // Invalid entries are skipped, so only their own release starts again at zero.
        val good = """{"version":"v2.14.0","timesShown":2,"lastShownEpochMillis":9}"""
        assertEquals(
            NaviampUpdateNoticeHistory(NaviampUpdateNoticeRecord("v2.14.0", 2, 9L)),
            decodeNaviampUpdateNoticeHistory(
                """{"releases":[$good,{"version":"v2.15.0"},{"version":"v2.15.0","timesShown":"x","lastShownEpochMillis":1},""" +
                    """{"version":"","timesShown":1,"lastShownEpochMillis":1},{"version":"v2.16.0","timesShown":-1,"lastShownEpochMillis":1},3]}""",
            ),
        )

        val store = object : NaviampUpdateNoticeHistoryStore {
            var saved: NaviampUpdateNoticeHistory? = null
            override fun load(): NaviampUpdateNoticeHistory? = error("unreadable")
            override fun save(history: NaviampUpdateNoticeHistory) { saved = history }
        }
        assertTrue(NaviampUpdateNoticeScheduler(store, { 5L }).claim(release))
        assertEquals(NaviampUpdateNoticeHistory(NaviampUpdateNoticeRecord("v2.14.0", 1, 5L)), store.saved)
    }

    @Test
    fun aFailedSaveStillShowsTheNotice() {
        val store = object : NaviampUpdateNoticeHistoryStore {
            override fun load(): NaviampUpdateNoticeHistory? = null
            override fun save(history: NaviampUpdateNoticeHistory) = error("disk full")
        }
        assertTrue(NaviampUpdateNoticeScheduler(store, { 0L }).claim(release))
    }

    @Test
    fun historyRoundTripsThroughItsEncoding() {
        val history = NaviampUpdateNoticeHistory(
            NaviampUpdateNoticeRecord("v2.15.0-beta.1", 2, 1_765_000_000_000L),
            NaviampUpdateNoticeRecord("v2.14.0", 3, 1_764_000_000_000L),
        )
        assertEquals(history, decodeNaviampUpdateNoticeHistory(encodeNaviampUpdateNoticeHistory(history)))
    }

    @Test
    fun capIsThreeAndLongestGapIsThreeDays() {
        val policy = NaviampUpdateNoticePolicy()
        assertEquals(3, policy.maxShowings)
        assertEquals(3 * day, policy.gapsMillis.max())
        assertFalse(policy.shouldShow("v2.14.0", NaviampUpdateNoticeHistory(NaviampUpdateNoticeRecord("v2.14.0", 7, 0L)), 100 * day))
        assertEquals(3, policy.recordShown("v2.14.0", NaviampUpdateNoticeHistory(NaviampUpdateNoticeRecord("v2.14.0", 3, 0L)), day).record("v2.14.0")?.timesShown)
    }

    /** A stable release shown its 3 times stays done after a beta prerelease is shown and the channel returns. */
    @Test
    fun switchingChannelsKeepsEachReleasesCountAcrossARestart() {
        val store = MemoryNaviampUpdateNoticeHistoryStore()
        val clock = TestClock(0L)
        fun scheduler() = NaviampUpdateNoticeScheduler(store, { clock.now })
        val stable = release
        val beta = release.copy(version = "v2.15.0-beta.1")
        assertTrue(scheduler().claim(stable))
        clock.now += day
        assertTrue(scheduler().claim(stable))
        clock.now += 3 * day
        assertTrue(scheduler().claim(stable))

        clock.now += hour
        assertTrue(scheduler().claim(beta), "Beta channel: the prerelease is announced")
        clock.now += hour
        assertFalse(scheduler().claim(stable), "back on Stable, after a restart: no fourth showing")
        clock.now += 30 * day
        assertFalse(scheduler().claim(stable))
        clock.now += hour
        assertTrue(scheduler().claim(beta), "the prerelease keeps its own count and schedule")
    }

    @Test
    fun onlyRecentReleasesAreRemembered() {
        val policy = NaviampUpdateNoticePolicy()
        val history = (1..12).fold(NaviampUpdateNoticeHistory()) { history, minor ->
            policy.recordShown("v2.$minor.0", history, minor * day)
        }
        assertEquals((12 downTo 5).map { "v2.$it.0" }, history.releases.map { it.version })
    }

    @Test
    fun manyPrereleasesNeverEvictTheCappedStableRelease() {
        val store = MemoryNaviampUpdateNoticeHistoryStore()
        val clock = TestClock(0L)
        fun scheduler() = NaviampUpdateNoticeScheduler(store, { clock.now })
        assertTrue(scheduler().claim(release))
        clock.now += day
        assertTrue(scheduler().claim(release))
        clock.now += 3 * day
        assertTrue(scheduler().claim(release))

        // On Beta without installing, through more prereleases than the history's budget.
        (1..NaviampUpdateNoticeRememberedReleases + 2).forEach { build ->
            clock.now += day
            assertTrue(scheduler().claim(release.copy(version = "v2.15.0-beta.$build")))
        }
        clock.now += day
        assertFalse(scheduler().claim(release), "back on Stable: still no fourth showing")
    }

    @Test
    fun prereleasesHaveTheirOwnBudget() {
        val policy = NaviampUpdateNoticePolicy()
        val history = (1..12).fold(NaviampUpdateNoticeHistory()) { history, build ->
            policy.recordShown("v2.15.0-beta.$build", history, build * day)
        }.let { policy.recordShown("v2.14.0", it, 0L) }
        assertEquals((12 downTo 5).map { "v2.15.0-beta.$it" } + "v2.14.0", history.releases.map { it.version })
    }

    private class TestClock(var now: Long)
}
