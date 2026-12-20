package app.naviamp.provider.navidrome.v1

import app.naviamp.provider.navidrome.NavidromePasswordRequiredException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile

/**
 * Owns one API v1 grant: logs in lazily, re-logs in at most once when a call is rejected, and
 * lets concurrent callers share a single in-flight login. The secret and password never appear in
 * exception messages or [toString].
 */
internal class NavidromeApiV1Session(
    private val client: NavidromeApiV1Client,
    private val username: String,
    private val passwordProvider: suspend () -> String?,
    private val clientVersion: String,
    private val grantName: String,
    initialSecret: String? = null,
) {
    private val lock = Mutex()

    @Volatile
    private var current: String? = initialSecret

    // Bumped by signOut so calls that began earlier cannot log in again afterwards.
    @Volatile
    private var generation = 0

    val secret: String? get() = current

    suspend fun <T> call(block: suspend NavidromeApiV1Client.(secret: String) -> T): T {
        val startedAt = generation
        val used = lock.withLock {
            if (generation != startedAt) throw NavidromePasswordRequiredException()
            current ?: login()
        }
        try {
            return client.block(used)
        } catch (_: NavidromeApiV1Error.Unauthorized) {
            // Fall through to a single re-login.
        }
        val fresh = lock.withLock {
            if (generation != startedAt) throw NavidromePasswordRequiredException()
            val now = current
            if (now != null && now != used) {
                now // another caller already replaced the rejected grant
            } else {
                current = null
                login()
            }
        }
        try {
            return client.block(fresh)
        } catch (_: NavidromeApiV1Error.Unauthorized) {
            lock.withLock { if (current == fresh) current = null }
            throw NavidromePasswordRequiredException()
        }
    }

    suspend fun signOut() {
        val old = lock.withLock {
            generation++
            val value = current
            current = null
            value
        } ?: return
        try {
            client.logout(old)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // Best effort: the grant is already forgotten locally.
        }
    }

    // Callers hold [lock].
    private suspend fun login(): String {
        val password = passwordProvider() ?: throw NavidromePasswordRequiredException()
        val granted = try {
            client.login(username, password, "Naviamp", clientVersion, grantName)
        } catch (_: NavidromeApiV1Error.Unauthorized) {
            current = null
            throw NavidromePasswordRequiredException()
        }
        current = granted.secret
        return granted.secret
    }

    override fun toString(): String = "NavidromeApiV1Session(username=$username)"
}
