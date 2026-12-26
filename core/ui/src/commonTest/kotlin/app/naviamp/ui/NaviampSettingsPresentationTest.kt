package app.naviamp.ui

import app.naviamp.ui.NaviampSettingsPresentation.CompactSidebar
import app.naviamp.ui.NaviampSettingsPresentation.SinglePane
import app.naviamp.ui.NaviampSettingsPresentation.Television
import app.naviamp.ui.NaviampSettingsPresentation.WideSidebar
import kotlin.test.Test
import kotlin.test.assertEquals

class NaviampSettingsPresentationTest {
    @Test fun thresholdsAreMeasuredOnTheSettingsArea() {
        fun at(w: Float) = naviampSettingsPresentation(w, television = false)
        assertEquals(SinglePane, at(320f))
        assertEquals(SinglePane, at(390f))
        assertEquals(SinglePane, at(600f))
        assertEquals(SinglePane, at(759f))
        assertEquals(CompactSidebar, at(760f))
        assertEquals(CompactSidebar, at(850f))
        assertEquals(CompactSidebar, at(969f))
        assertEquals(WideSidebar, at(970f))
        assertEquals(WideSidebar, at(1160f))
    }

    @Test fun televisionIgnoresWidth() {
        assertEquals(Television, naviampSettingsPresentation(1920f, television = true))
        assertEquals(Television, naviampSettingsPresentation(320f, television = true, fontScale = 2f))
    }

    @Test fun largeTextFallsBackToOnePaneNearTheThreshold() {
        assertEquals(SinglePane, naviampSettingsPresentation(780f, television = false, fontScale = 2f))
    }

    @Test fun largeTextKeepsASidebarWhenTheDetailStillFits() {
        assertEquals(WideSidebar, naviampSettingsPresentation(1160f, television = false, fontScale = 2f))
    }

    @Test fun largeTextStepsDownFromTheWideToTheCompactSidebarToOnePane() {
        fun at(width: Float, fontScale: Float) = naviampSettingsPresentation(width, television = false, fontScale)
        assertEquals(CompactSidebar, at(969f, 1.7f))
        assertEquals(CompactSidebar, at(970f, 1.7f))
        assertEquals(WideSidebar, at(1000f, 1.7f))

        listOf(1f, 1.3f, 1.5f, 1.75f, 2f).forEach { fontScale ->
            val order = listOf(SinglePane, CompactSidebar, WideSidebar)
            val steps = (320..1400).map { order.indexOf(at(it.toFloat(), fontScale)) }
            assertEquals(steps.sorted(), steps, "a wider area lost its sidebar at font scale $fontScale")
        }
    }
}
