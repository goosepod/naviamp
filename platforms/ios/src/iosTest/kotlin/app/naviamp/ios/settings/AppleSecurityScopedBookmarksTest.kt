package app.naviamp.ios.settings

import app.naviamp.apple.access.AppleSecurityScopedBookmarks
import app.naviamp.domain.access.PersistedGrantResolution
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AppleSecurityScopedBookmarksTest {
    @Test
    fun plainPathsResolveAsCurrentGrants() {
        assertEquals(
            PersistedGrantResolution.Resolved(stale = false),
            AppleSecurityScopedBookmarks.resolve(NSTemporaryDirectory()),
        )
    }

    @Test
    fun undecodableBookmarkDoesNotResolve() {
        assertEquals(
            PersistedGrantResolution.Unresolved,
            AppleSecurityScopedBookmarks.resolve("ios-bookmark:not base64!"),
        )
    }

    @Test
    fun bookmarkTokenRoundTripsAndCanBeRecreated() {
        val directory = NSURL.fileURLWithPath(NSTemporaryDirectory())
        val token = assertNotNull(AppleSecurityScopedBookmarks.token(directory))

        assertTrue(token.startsWith("ios-bookmark:"))
        assertIs<PersistedGrantResolution.Resolved>(AppleSecurityScopedBookmarks.resolve(token))
        assertNotNull(AppleSecurityScopedBookmarks.url(token))
        assertTrue(assertNotNull(AppleSecurityScopedBookmarks.recreate(token)).startsWith("ios-bookmark:"))
    }
}
