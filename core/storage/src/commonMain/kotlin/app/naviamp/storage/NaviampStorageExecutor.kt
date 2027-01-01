package app.naviamp.storage

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Owns the threads that use one database: writes run one at a time, up to [readers] reads run beside them, and
 * neither runs on the caller's thread. The host creates one per database, beside its driver, and gives the same
 * instance to every store.
 *
 * Work that is cancelled while it waits never runs. Work that has begun finishes first; then the caller is cancelled.
 */
class NaviampStorageExecutor(dispatcher: CoroutineDispatcher, readers: Int = 3) {
    private val readDispatcher = dispatcher.limitedParallelism(readers)
    private val writeDispatcher = dispatcher.limitedParallelism(1)
    private val fileDispatcher = dispatcher.limitedParallelism(MaximumFileThreads)

    /** [block] cannot suspend, so it cannot wait for the network or for other storage work. */
    suspend fun <T> read(block: () -> T): T = withContext(readDispatcher) { block() }

    /** Like [read], but alone: no two writes overlap. */
    suspend fun <T> write(block: () -> T): T = withContext(writeDispatcher) { block() }

    /**
     * Runs suspending file work, and the transfer that feeds it, off the caller's thread without occupying a reader
     * or the writer. Database work inside [block] still goes through [read] and [write].
     *
     * At most six threads. A transfer uses one only while it handles bytes that have arrived, never while it waits
     * for the network, so a cache read that playback needs waits at most for a file step, not for a transfer. Six is
     * more than the transfers Naviamp normally runs together: a download, the playing stream's copy, a prefetch and
     * a waveform's audio.
     */
    internal suspend fun <T> files(block: suspend () -> T): T = withContext(fileDispatcher) { block() }
}

/**
 * Runs [transaction] again after a database error that may pass. The drivers have no common exception for those.
 * It is no way to wait for another connection's write: for that a transaction takes the write lock first.
 */
internal fun <T> retryingInterrupted(transaction: () -> T): T {
    repeat(AttemptsPerTransaction - 1) {
        try {
            return transaction()
        } catch (_: Exception) {
            // It was rolled back. A lasting failure is thrown by the last attempt.
        }
    }
    return transaction()
}

private const val MaximumFileThreads = 6
private const val AttemptsPerTransaction = 3
