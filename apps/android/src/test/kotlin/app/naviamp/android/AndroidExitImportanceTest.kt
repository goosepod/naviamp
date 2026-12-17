package app.naviamp.android

import android.app.ActivityManager.RunningAppProcessInfo
import app.naviamp.domain.diagnostics.NaviampExitImportance
import kotlin.test.Test
import kotlin.test.assertEquals

class AndroidExitImportanceTest {
    @Test
    fun onlyForegroundAndVisibleAreUserFacing() {
        assertEquals(NaviampExitImportance.Foreground, androidExitImportance(RunningAppProcessInfo.IMPORTANCE_FOREGROUND))
        assertEquals(NaviampExitImportance.Visible, androidExitImportance(RunningAppProcessInfo.IMPORTANCE_VISIBLE))
    }

    @Test
    fun aPlaybackOnlyForegroundServiceIsBackground() {
        assertEquals(NaviampExitImportance.Background, androidExitImportance(RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE))
        assertEquals(NaviampExitImportance.Background, androidExitImportance(RunningAppProcessInfo.IMPORTANCE_PERCEPTIBLE))
        assertEquals(NaviampExitImportance.Background, androidExitImportance(RunningAppProcessInfo.IMPORTANCE_CACHED))
    }
}
