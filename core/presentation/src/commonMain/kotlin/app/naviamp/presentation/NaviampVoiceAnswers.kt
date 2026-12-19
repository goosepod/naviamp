package app.naviamp.presentation

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** The one answer an assistant that waits, such as Siri, receives for a request. */
sealed interface NaviampVoiceAnswer<out T> {
    /** The request ended. [value] is null when it never ran to an end: the app was not running or closed. */
    data class Finished<out T>(val value: T?) : NaviampVoiceAnswer<T>

    /** The assistant's deadline passed first. The request goes on; its outcome is available later. */
    data object StillWorking : NaviampVoiceAnswer<Nothing>
}

/**
 * Runs [request] and calls [answer] exactly once: [NaviampVoiceAnswer.Finished] with its value,
 * [failed] when it threw, or null when this scope was cancelled first; or
 * [NaviampVoiceAnswer.StillWorking] if [deadline] passes before it ends. An assistant left without an
 * answer would otherwise wait until it gives up. The returned value is the request's own outcome.
 * With [cancelAtDeadline] the request stops at the deadline, for work only worth having in time.
 */
@OptIn(ExperimentalAtomicApi::class)
fun <T> CoroutineScope.answerVoiceRequest(
    request: suspend () -> T?,
    failed: T?,
    deadline: Duration? = null,
    cancelAtDeadline: Boolean = false,
    answer: (NaviampVoiceAnswer<T>) -> Unit,
): Deferred<T?> {
    val answered = AtomicBoolean(false)
    fun once(value: NaviampVoiceAnswer<T>) { if (answered.compareAndSet(false, true)) answer(value) }
    var outcome: T? = null
    val work = async {
        outcome = try {
            request()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed
        }
        outcome
    }
    val timer = deadline?.let {
        launch {
            delay(it)
            once(NaviampVoiceAnswer.StillWorking)
            if (cancelAtDeadline) work.cancel()
        }
    }
    work.invokeOnCompletion { cause ->
        timer?.cancel()
        once(NaviampVoiceAnswer.Finished(if (cause == null) outcome else null))
    }
    return work
}

/**
 * Plays an assistant's requests within its time limit. A request still searching or starting at
 * [HandleDeadline] answers [NaviampVoiceAnswer.StillWorking]; the assistant then hands the request
 * back, through [finish] or [play] again, and collects the outcome instead of starting it twice.
 * Requests are told apart by the assistant's own key; [finish] says how an unfamiliar key is
 * answered. A finished hand-over is kept for [HandOverWindow], long enough for the assistant to come
 * back for it and no longer. A request without a key of its own is kept under one of Core's, where
 * only [finish] finds it.
 */
class NaviampVoiceAnswers(
    private val scope: CoroutineScope,
    private val timeSource: TimeSource = TimeSource.Monotonic,
) {
    private class HandedOver(val work: Deferred<NaviampNamedMediaStatus?>, val since: TimeMark)

    private val pending = LinkedHashMap<String, HandedOver>()
    private var unkeyed = 0L

    fun play(
        key: String?,
        request: suspend () -> NaviampNamedMediaStatus?,
        deadline: Duration? = HandleDeadline,
        answer: (NaviampVoiceAnswer<NaviampNamedMediaStatus>) -> Unit,
    ) {
        forgetExpired()
        // The assistant asking again for a request it handed over collects it, running or finished.
        val handedOver = key?.let(pending::get)
        if (handedOver != null) {
            scope.answerVoiceRequest({ handedOver.work.await() }, NaviampNamedMediaStatus.Failed, deadline) { result ->
                if (result is NaviampVoiceAnswer.Finished && pending[key] === handedOver) pending.remove(key)
                answer(result)
            }
            return
        }
        // Two requests without a key never share an entry, so neither replaces the other's.
        val slot = key ?: "$UnkeyedPrefix${++unkeyed}"
        fun handOver(work: Deferred<NaviampNamedMediaStatus?>) {
            pending.remove(slot)
            pending[slot] = HandedOver(work, timeSource.markNow())
            trim()
        }
        var work: Deferred<NaviampNamedMediaStatus?>? = null
        // A deadline that passes before the request is even under way is handed over once it is.
        var handedOverEarly = false
        work = scope.answerVoiceRequest(request, NaviampNamedMediaStatus.Failed, deadline) { result ->
            when (result) {
                // Answered in time: no later hand-over will ask for this request.
                is NaviampVoiceAnswer.Finished -> if (work != null && pending[slot]?.work === work) pending.remove(slot)
                NaviampVoiceAnswer.StillWorking -> work?.let(::handOver) ?: run { handedOverEarly = true }
            }
            answer(result)
        }
        if (handedOverEarly) handOver(work)
    }

    /**
     * The outcome of the request [key] that answered [NaviampVoiceAnswer.StillWorking], running or
     * finished. A request is never started twice, and never taken from another:
     * - an unknown key with exactly one request waiting collects that one, as the assistant may
     *   change its key on the way;
     * - an unknown key with several waiting reports the latest but leaves it for its own key;
     * - with none waiting, as when the app was launched just to handle the request, [request] runs
     *   now and is kept under [key], so a second delivery collects it.
     *
     * A request of this call's own still unfinished at [FinishDeadline] stops and answers
     * [NaviampNamedMediaStatus.Failed], so the assistant is never left waiting nor told one thing
     * while the app does another.
     */
    fun finish(key: String?, request: suspend () -> NaviampNamedMediaStatus?, answer: (NaviampNamedMediaStatus?) -> Unit) {
        forgetExpired()
        val own = key?.let(pending::get)
        val (work, owned) = when {
            own != null -> { pending.remove(key); own.work to true }
            pending.size == 1 -> pending.remove(pending.keys.single())!!.work to true
            pending.isNotEmpty() -> pending.values.last().work to false
            else -> scope.answerVoiceRequest(request, NaviampNamedMediaStatus.Failed) {}.also { started ->
                if (key != null) {
                    pending[key] = HandedOver(started, timeSource.markNow())
                    trim()
                }
            } to true
        }
        scope.answerVoiceRequest({ work.await() }, NaviampNamedMediaStatus.Failed, FinishDeadline) { result ->
            when (result) {
                is NaviampVoiceAnswer.Finished -> answer(result.value)
                NaviampVoiceAnswer.StillWorking -> {
                    if (owned) work.cancel()
                    answer(NaviampNamedMediaStatus.Failed)
                }
            }
        }
    }

    /** Past [PendingLimit], the oldest finished requests go; one still running is kept until it ends. */
    private fun trim() {
        while (pending.size > PendingLimit) {
            val finished = pending.entries.firstOrNull { it.value.work.isCompleted } ?: return
            pending.remove(finished.key)
        }
    }

    /**
     * Runs an assistant's resolve step. A search that ends in time answers with what it found; one
     * still going at [ResolveDeadline] stops, and like a request the app could not run it answers
     * [NaviampVoiceResolution.Unnamed]: the request is accepted as heard and searched when played.
     */
    fun resolve(request: suspend () -> NaviampVoiceResolution?, answer: (NaviampVoiceResolution) -> Unit) {
        scope.answerVoiceRequest(request, failed = null, deadline = ResolveDeadline, cancelAtDeadline = true) { result ->
            answer((result as? NaviampVoiceAnswer.Finished)?.value ?: NaviampVoiceResolution.Unnamed)
        }
    }

    /** Finished requests nobody came back for go after [HandOverWindow]; a running one stays until it ends. */
    private fun forgetExpired() {
        pending.entries.removeAll { it.value.work.isCompleted && it.value.since.elapsedNow() > HandOverWindow }
    }

    companion object {
        /** Time an assistant's resolve step may take before the spoken words are accepted as they are. */
        val ResolveDeadline: Duration = 4.seconds
        /** Time an assistant's play step may take before the request is handed to the app. */
        val HandleDeadline: Duration = 5.seconds
        /** Time a handed-over request waits for the assistant to come back for its outcome. */
        val HandOverWindow: Duration = 60.seconds
        /**
         * Time the assistant waits for a handed-over request's outcome before it is told it failed.
         * Longer than Core's own limits for a source to connect and a selection to start, so only a
         * request that hangs reaches it.
         */
        val FinishDeadline: Duration = 60.seconds
        private const val PendingLimit = 4
        private const val UnkeyedPrefix = "naviamp-voice-unkeyed:"
    }
}
