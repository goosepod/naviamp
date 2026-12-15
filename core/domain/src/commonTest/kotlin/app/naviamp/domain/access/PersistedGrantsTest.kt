package app.naviamp.domain.access

import kotlin.test.Test
import kotlin.test.assertEquals

class PersistedGrantsTest {
    @Test
    fun validGrantIsUsedWithoutRecreatingIt() {
        val effect = FakeGrantEffect(PersistedGrantResolution.Resolved(stale = false), recreated = "new")

        assertEquals(PersistedGrantAccess.Valid("old"), resolvePersistedGrant("old", effect))
        assertEquals(emptyList(), effect.recreatedTokens)
    }

    @Test
    fun staleReachableGrantIsRecreatedForPersistence() {
        val effect = FakeGrantEffect(PersistedGrantResolution.Resolved(stale = true), recreated = "new")

        assertEquals(PersistedGrantAccess.Refreshed("new"), resolvePersistedGrant("old", effect))
        assertEquals(listOf("old"), effect.recreatedTokens)
    }

    @Test
    fun staleUnreachableGrantAsksForTheLocationAgain() {
        val effect = FakeGrantEffect(PersistedGrantResolution.Resolved(stale = true), recreated = null)

        assertEquals(PersistedGrantAccess.NeedsReselection, resolvePersistedGrant("old", effect))
        assertEquals(listOf("old"), effect.recreatedTokens)
    }

    @Test
    fun unresolvedGrantAsksForTheLocationAgain() {
        val effect = FakeGrantEffect(PersistedGrantResolution.Unresolved, recreated = "new")

        assertEquals(PersistedGrantAccess.NeedsReselection, resolvePersistedGrant("old", effect))
        assertEquals(emptyList(), effect.recreatedTokens)
    }
}

private class FakeGrantEffect(
    private val resolution: PersistedGrantResolution,
    private val recreated: String?,
) : PersistedGrantEffect {
    val recreatedTokens = mutableListOf<String>()

    override fun resolve(token: String): PersistedGrantResolution = resolution

    override fun recreate(token: String): String? {
        recreatedTokens += token
        return recreated
    }
}
