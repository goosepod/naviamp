package app.naviamp.domain.diagnostics

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

enum class NaviampFault { AlbumCatalogLoad }

/**
 * One-shot fault injection for release-build crash acceptance tests. Only a crash-test build's
 * receiver can [arm] it; shipped builds never call [arm], so [consume] is always false there.
 */
@OptIn(ExperimentalAtomicApi::class)
object NaviampFaultInjection {
    private val armed = AtomicReference<Set<NaviampFault>>(emptySet())

    fun arm(fault: NaviampFault) {
        while (true) {
            val current = armed.load()
            if (armed.compareAndSet(current, current + fault)) return
        }
    }

    fun consume(fault: NaviampFault): Boolean {
        while (true) {
            val current = armed.load()
            if (fault !in current) return false
            if (armed.compareAndSet(current, current - fault)) return true
        }
    }

    fun resetForTest() {
        armed.store(emptySet())
    }
}
