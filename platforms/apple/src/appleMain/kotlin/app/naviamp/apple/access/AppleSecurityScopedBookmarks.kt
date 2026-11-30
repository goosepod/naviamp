@file:OptIn(kotlinx.cinterop.BetaInteropApi::class, kotlinx.cinterop.ExperimentalForeignApi::class)

package app.naviamp.apple.access

import app.naviamp.domain.access.PersistedGrantEffect
import app.naviamp.domain.access.PersistedGrantResolution
import kotlinx.cinterop.BooleanVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.Foundation.NSData
import platform.Foundation.NSURL
import platform.Foundation.base64EncodedStringWithOptions
import platform.Foundation.create

/**
 * Foundation security-scoped bookmark operations behind the shared [PersistedGrantEffect]. It only
 * encodes, resolves and recreates bookmark data; whether a stale or unresolvable bookmark is
 * refreshed, persisted or reported is decided by Core's `resolvePersistedGrant`.
 *
 * Tokens that are not bookmarks (plain file paths or URLs) resolve as current and are never
 * recreated.
 */
object AppleSecurityScopedBookmarks : PersistedGrantEffect {
    /** Creates a bookmark token for [url] while its security scope is open, or null if Foundation refuses. */
    fun token(url: NSURL): String? = withAccess(url) { bookmarkToken(it) }

    /** Resolves [token] to a URL, or null when the bookmark no longer resolves. */
    fun url(token: String): NSURL? = resolveUrl(token)?.first

    /** Runs [block] with the security scope of [url] open. */
    fun <T> withAccess(url: NSURL, block: (NSURL) -> T): T {
        val scoped = url.startAccessingSecurityScopedResource()
        return try {
            block(url)
        } finally {
            if (scoped) url.stopAccessingSecurityScopedResource()
        }
    }

    override fun resolve(token: String): PersistedGrantResolution =
        resolveUrl(token)
            ?.let { (_, stale) -> PersistedGrantResolution.Resolved(stale) }
            ?: PersistedGrantResolution.Unresolved

    override fun recreate(token: String): String? {
        val url = resolveUrl(token)?.first ?: return null
        return withAccess(url) { scopedUrl ->
            if (scopedUrl.checkResourceIsReachableAndReturnError(null)) bookmarkToken(scopedUrl) else null
        }
    }

    private fun bookmarkToken(url: NSURL): String? =
        url.bookmarkDataWithOptions(
            options = 0uL,
            includingResourceValuesForKeys = null,
            relativeToURL = null,
            error = null,
        )?.let { BookmarkTokenPrefix + it.base64EncodedStringWithOptions(0uL) }

    private fun resolveUrl(token: String): Pair<NSURL, Boolean>? {
        if (!token.startsWith(BookmarkTokenPrefix)) {
            val url = if (token.startsWith('/')) NSURL.fileURLWithPath(token) else NSURL.URLWithString(token)
            return url?.let { it to false }
        }
        val bookmark = NSData.create(
            base64EncodedString = token.removePrefix(BookmarkTokenPrefix),
            options = 0uL,
        ) ?: return null
        return memScoped {
            val stale = alloc<BooleanVar>()
            NSURL.URLByResolvingBookmarkData(
                bookmarkData = bookmark,
                options = 0uL,
                relativeToURL = null,
                bookmarkDataIsStale = stale.ptr,
                error = null,
            )?.let { it to stale.value }
        }
    }
}

// Persisted in settings since the first iOS release; changing it would orphan saved locations.
private const val BookmarkTokenPrefix = "ios-bookmark:"
