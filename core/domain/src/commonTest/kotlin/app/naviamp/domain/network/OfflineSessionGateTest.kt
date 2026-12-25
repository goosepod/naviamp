package app.naviamp.domain.network

import kotlinx.coroutines.async
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalCoroutinesApi::class)
class OfflineSessionGateTest {
    @AfterTest fun reset() { OfflineSessionGate.offline = false }

    @Test
    fun aLoadBlockedOfflineRunsAgainOnlyWhenTheSessionComesBack() = runTest {
        OfflineSessionGate.offline = true
        var loads = 0
        var missing = 0
        val result = async {
            OfflineSessionGate.loadAcrossReconnects(onMissing = { missing++ }) {
                loads++
                "cover".takeUnless { OfflineSessionGate.offline }
            }
        }
        runCurrent()
        OfflineSessionGate.offline = true
        runCurrent()
        assertFalse(result.isCompleted)
        assertEquals(1, loads)

        OfflineSessionGate.offline = false
        assertEquals("cover", result.await())
        assertEquals(2, loads)
        assertEquals(1, missing)
    }

    @Test
    fun aReconnectWhileTheLoadIsFailingIsNotMissed() = runTest {
        OfflineSessionGate.offline = true
        var loads = 0
        val result = OfflineSessionGate.loadAcrossReconnects {
            if (++loads == 1) {
                OfflineSessionGate.offline = false
                null
            } else "cover"
        }
        assertEquals("cover", result)
    }
}
