package app.naviamp.domain.diagnostics

import kotlin.test.Test
import kotlin.test.assertTrue

class NaviampLogRenderingJvmTest {
    @Test
    fun causeCycleTerminates() {
        val first = IllegalStateException("a")
        val second = IllegalArgumentException("b", first)
        first.initCause(second)
        val rendered = renderNaviampThrowable(first)
        assertTrue(rendered.contains("[cause cycle]"), rendered)
    }
}
