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
        assertEquals(NaviampUpdateNoticeHistory("v2.14.0", 2, clock.now), store.load())
    }

    @Test
    fun missingOrCorruptHistoryStartsTheCountAtZero() {
        assertNull(decodeNaviampUpdateNoticeHistory(null))
        assertNull(decodeNaviampUpdateNoticeHistory(""))
        assertNull(decodeNaviampUpdateNoticeHistory("{not json"))
        assertNull(decodeNaviampUpdateNoticeHistory("""{"version":"v2.14.0"}"""))
        assertNull(decodeNaviampUpdateNoticeHistory("""{"version":"v2.14.0","timesShown":"x","lastShownEpochMillis":1}"""))
        assertNull(decodeNaviampUpdateNoticeHistory("""{"version":"","timesShown":1,"lastShownEpochMillis":1}"""))
        assertNull(decodeNaviampUpdateNoticeHistory("""{"version":"v2.14.0","timesShown":-1,"lastShownEpochMillis":1}"""))
        assertNull(decodeNaviampUpdateNoticeHistory("""[1,2,3]"""))

        val store = object : NaviampUpdateNoticeHistoryStore {
            var saved: NaviampUpdateNoticeHistory? = null
            override fun load(): NaviampUpdateNoticeHistory? = error("unreadable")
            override fun save(history: NaviampUpdateNoticeHistory) { saved = history }
        }
        assertTrue(NaviampUpdateNoticeScheduler(store, { 5L }).claim(release))
        assertEquals(NaviampUpdateNoticeHistory("v2.14.0", 1, 5L), store.saved)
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
        val history = NaviampUpdateNoticeHistory("v2.15.0-beta.1", 2, 1_765_000_000_000L)
        assertEquals(history, decodeNaviampUpdateNoticeHistory(encodeNaviampUpdateNoticeHistory(history)))
    }

    @Test
    fun capIsThreeAndLongestGapIsThreeDays() {
        val policy = NaviampUpdateNoticePolicy()
        assertEquals(3, policy.maxShowings)
        assertEquals(3 * day, policy.gapsMillis.max())
        assertFalse(policy.shouldShow("v2.14.0", NaviampUpdateNoticeHistory("v2.14.0", 7, 0L), 100 * day))
        assertEquals(3, policy.recordShown("v2.14.0", NaviampUpdateNoticeHistory("v2.14.0", 3, 0L), day).timesShown)
    }

    private class TestClock(var now: Long)
}
