package app.naviamp.domain.diagnostics

/**
 * App-private, non-backed-up file storage for the diagnostic log. Names are bare file names inside
 * the store's directory. Any method may throw; callers treat failures as best effort.
 */
interface NaviampLogFileStore {
    fun append(name: String, text: String)

    /** The last [maxBytes] bytes of the file, or null if it does not exist. */
    fun read(name: String, maxBytes: Int): String?

    fun size(name: String): Long

    fun rename(from: String, to: String)

    /** Replaces [name] so readers see either the old or the new content, never a partial write. */
    fun replaceAtomically(name: String, text: String)

    fun delete(name: String)
}

object NaviampLogFiles {
    const val Current = "naviamp.log"
    const val Previous = "naviamp.1.log"
    const val Crash = "last-crash.txt"
    const val Incident = "incident.json"

    /** The temporary sibling a store writes before atomically replacing [name]. */
    fun tempFor(name: String): String = "$name.tmp"

    val CrashTemp: String = tempFor(Crash)

    val All = listOf(Current, Previous, Crash, CrashTemp, Incident, tempFor(Incident))
}
