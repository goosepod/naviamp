package app.naviamp.domain.access

/**
 * What a host reports after resolving a persisted, host-issued access grant, such as an Apple
 * security-scoped bookmark. Tokens are opaque to Core.
 */
sealed interface PersistedGrantResolution {
    /** The grant resolved to a location. [stale] means the OS asked for the grant data to be recreated. */
    data class Resolved(val stale: Boolean) : PersistedGrantResolution

    /** The grant no longer resolves to any location. */
    data object Unresolved : PersistedGrantResolution
}

/**
 * The native effect behind a persisted grant. Implementations only resolve the token and recreate
 * its data; [resolvePersistedGrant] decides what the result means for the feature.
 */
interface PersistedGrantEffect {
    fun resolve(token: String): PersistedGrantResolution

    /**
     * Recreates the grant data for [token] while access to its location is open, returning the new
     * token, or null when the location can no longer be accessed.
     */
    fun recreate(token: String): String?
}

/** The shared decision for a persisted grant before a feature reads or writes through it. */
sealed interface PersistedGrantAccess {
    /** The grant is current; use [token] as it is. */
    data class Valid(val token: String) : PersistedGrantAccess

    /** The grant was stale and has been recreated; persist [token] in place of the old one. */
    data class Refreshed(val token: String) : PersistedGrantAccess

    /** The location cannot be reached through this grant; the user must choose it again. */
    data object NeedsReselection : PersistedGrantAccess
}

fun resolvePersistedGrant(token: String, effect: PersistedGrantEffect): PersistedGrantAccess =
    when (val resolution = effect.resolve(token)) {
        PersistedGrantResolution.Unresolved -> PersistedGrantAccess.NeedsReselection
        is PersistedGrantResolution.Resolved ->
            if (!resolution.stale) {
                PersistedGrantAccess.Valid(token)
            } else {
                effect.recreate(token)?.let(PersistedGrantAccess::Refreshed)
                    ?: PersistedGrantAccess.NeedsReselection
            }
    }
