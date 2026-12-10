package app.naviamp.domain.playback

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BassStartSeekWaitTest {
    @Test fun keepsWaitingWhileTheDownloadAdvancesPastTheOldFixedWindow() {
        var wait = BassStartSeekWait(stallLimitMillis = 1_000)
        // Thirty seconds of slow but steady download, well beyond the stall limit.
        repeat(300) { attempt ->
            wait = wait.afterFailedAttempt(100, downloadedBytes = 1_000L + attempt * 10L, fileSizeBytes = 1_000_000)
            assertTrue(wait.shouldKeepWaiting)
        }
    }

    @Test fun givesUpAfterTheStallLimitWithoutDownloadProgress() {
        var wait = BassStartSeekWait(stallLimitMillis = 1_000)
            .afterFailedAttempt(100, downloadedBytes = 5_000, fileSizeBytes = 1_000_000)
        repeat(9) {
            wait = wait.afterFailedAttempt(100, downloadedBytes = 5_000, fileSizeBytes = 1_000_000)
            assertTrue(wait.shouldKeepWaiting)
        }
        wait = wait.afterFailedAttempt(100, downloadedBytes = 5_000, fileSizeBytes = 1_000_000)
        assertFalse(wait.shouldKeepWaiting)
    }

    @Test fun progressAfterAStallRestartsTheStallLimit() {
        var wait = BassStartSeekWait(stallLimitMillis = 1_000)
        repeat(9) { wait = wait.afterFailedAttempt(100, downloadedBytes = 5_000, fileSizeBytes = 1_000_000) }
        wait = wait.afterFailedAttempt(100, downloadedBytes = 6_000, fileSizeBytes = 1_000_000)
        assertEquals(0, wait.stalledMillis)
        assertTrue(wait.shouldKeepWaiting)
    }

    @Test fun stopsOnceTheWholeFileHasArrived() {
        val wait = BassStartSeekWait().afterFailedAttempt(100, downloadedBytes = 1_000_000, fileSizeBytes = 1_000_000)
        assertFalse(wait.shouldKeepWaiting)
    }

    @Test fun withoutADownloadPositionItKeepsTheFixedWindow() {
        // Local files and random-access sources report no download position.
        var wait = BassStartSeekWait()
        var attempts = 0
        while (wait.shouldKeepWaiting) {
            wait = wait.afterFailedAttempt(100, downloadedBytes = null, fileSizeBytes = null)
            attempts++
        }
        assertEquals(80, attempts)
    }
}
