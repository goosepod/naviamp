package app.naviamp.domain.provider

import app.naviamp.domain.AlbumId
import app.naviamp.domain.ArtistId
import app.naviamp.domain.TrackId
import app.naviamp.domain.diagnostics.NaviampDiagnosticCode
import app.naviamp.domain.diagnostics.NaviampLog
import app.naviamp.domain.diagnostics.NaviampLogField
import app.naviamp.domain.library.FavoriteChanges
import app.naviamp.domain.library.FavoriteKey
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.ServerHeart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class UnsentChangeResult(
    /** Hearts that are saved differently now, because the server has another one. */
    val changes: FavoriteChanges,
    /** Favorites and listens the user has to be told about. */
    val lost: List<PendingProviderAction>,
)

/** Sends stored changes. It asks for an item before it sends a favorite, and decides about waiting and giving up. */
class UnsentChangeSender(private val repository: PendingProviderActionRepository, private val nowEpochMillis: () -> Long) {
    private val runs = KeyedMutex<String>()
    private val items = KeyedMutex<Item>()

    /** By server: hearts that were saved and not returned yet, because the run was stopped or had nobody to return them to. */
    private val unreturned = MutableStateFlow(emptyMap<String, FavoriteChanges>())

    /** By server: whom the run that waits for its turn in [sendWithoutResult] is going to send to. */
    private val waiting = MutableStateFlow(emptyMap<String, Receiver>())

    /** Changes the server has, although storage could not delete them. A listen sent again would count twice. */
    private val sentButStored = MutableStateFlow(emptySet<Long>())

    /**
     * Sends what is due, after any other run for the same server. Only storage can fail here; the rest of the run then
     * waits for the next one.
     *
     * What is given up goes at the end of the run, together with its result. Until then a run that is stopped leaves it
     * stored, so nothing is lost without a word. The result also has the hearts that earlier runs could not return, without
     * the items that were changed since.
     */
    suspend fun send(
        sourceId: String,
        provider: MediaProvider,
        /** The user asked, so what still waits after a refusal is tried too. */
        includesWaiting: Boolean = false,
        /** Whether a notice would be seen now. Otherwise nothing is given up. */
        mayGiveUp: Boolean = false,
        /** False ends the run before the next change, and then nothing is given up. */
        mayGoOn: () -> Boolean = { true },
    ): UnsentChangeResult {
        val hopeless = mutableListOf<Hopeless>()
        return runs.withLock(sourceId) {
            run(sourceId, Receiver(provider, mayGoOn), includesWaiting, hopeless.takeIf { mayGiveUp })
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                leaveOutStored(sourceId)
                val lost = if (mayGoOn()) giveUp(hopeless) else emptyList()
                UnsentChangeResult(unreturned.getAndUpdate { it - sourceId }[sourceId] ?: FavoriteChanges.None, lost)
            }
        }
    }

    /**
     * As [send] in the background, for a caller that cannot show the result: the next [send] returns the hearts.
     * When such a run already waits for its turn, that one sends everything and this returns at once.
     */
    suspend fun sendWithoutResult(sourceId: String, provider: MediaProvider, mayGoOn: () -> Boolean = { true }) {
        if (sourceId in waiting.getAndUpdate { it + (sourceId to Receiver(provider, mayGoOn)) }) return
        var isWaiting = true
        try {
            runs.withLock(sourceId) {
                // It reads the stored changes only now, so a later one needs another run.
                isWaiting = false
                run(sourceId, waiting.getAndUpdate { it - sourceId }.getValue(sourceId), includesWaiting = false, hopeless = null)
            }
        } finally {
            if (isWaiting) waiting.update { it - sourceId }
        }
    }

    /** Runs [change] of one item after any other of the same item. Do not call it again inside [change]. */
    suspend fun <T> inOrder(sourceId: String, actionType: String, entityId: String, change: suspend () -> T): T {
        val item = Item(sourceId, actionType, entityId)
        return items.withLock(item) { change().also { forgetHeart(item) } }
    }

    private class Receiver(val provider: MediaProvider, val mayGoOn: () -> Boolean)

    /** Collects in [hopeless] what is to be given up. Null when nobody would see the notice, so it waits. */
    private suspend fun run(sourceId: String, receiver: Receiver, includesWaiting: Boolean, hopeless: MutableList<Hopeless>?) {
        val stored = repository.pendingProviderActions(sourceId)
        // Of several for one heart only the newest counts, and the same listen counts once.
        val newest = stored.groupBy { it.item to it.longValue }.values.mapTo(mutableSetOf()) { same -> same.maxOf { it.id } }
        val (current, replaced) = stored.partition { it.id in newest }
        replaced.forEach { repository.settlePendingProviderAction(it.id, heart = null, nowEpochMillis()) }

        var lostConnections = 0
        for (listed in current) {
            if (!receiver.mayGoOn()) return
            if (!includesWaiting && !listed.isDue(nowEpochMillis(), mayGiveUp = hopeless != null)) continue
            val failure = items.withLock(listed.item) {
                // Read again, because the user can have changed the item while others were sent.
                val change = repository.pendingProviderAction(listed.id)?.takeIf { it.item == listed.item }
                if (change == null) null else trySending(change, receiver.provider, hopeless)
            }
            when (failure) {
                ProviderFailureKind.SignIn -> return
                ProviderFailureKind.Connection -> if (++lostConnections == LostConnectionsPerRun) return
                else -> lostConnections = 0
            }
        }
    }

    /** Returns why the server did not get it, or null. */
    private suspend fun trySending(
        change: PendingProviderAction, provider: MediaProvider, hopeless: MutableList<Hopeless>?,
    ): ProviderFailureKind? {
        currentCoroutineContext().ensureActive()
        val requestedAt = nowEpochMillis()
        val answer = when {
            change.id in sentButStored.value -> Answer.Sent
            // Nobody can ask the server later whether it has a listen, so this waits for the answer although the run is
            // cancelled meanwhile. The provider's client limits how long that can take.
            change.actionType == PendingActionSubmitListen -> withContext(NonCancellable) { ask(change, provider) }
            else -> ask(change, provider)
        }
        // What the server has done or said is saved, although the run is cancelled just now.
        withContext(NonCancellable) {
            when (answer) {
                Answer.Sent -> deleteSent(change)
                is Answer.Agreed -> settle(change, answer.heart, requestedAt)
                is Answer.Failed ->
                    if (answer.kind.isAnswer) waitOrGiveUp(change, answer, requestedAt, hopeless)
                    else repository.postponePendingProviderAction(change.id)
            }
        }
        return (answer as? Answer.Failed)?.kind
    }

    private sealed interface Answer {
        data object Sent : Answer
        /** The server had it already. */
        class Agreed(val heart: ServerHeart) : Answer
        /** [heart] is what the server has, if it said so. */
        class Failed(val kind: ProviderFailureKind, val heart: ServerHeart?, val cause: Exception?) : Answer
    }

    private class Hopeless(val change: PendingProviderAction, val answer: Answer.Failed, val requestedAt: Long)

    private suspend fun ask(change: PendingProviderAction, provider: MediaProvider): Answer {
        val kind = favoriteKindOfAction(change.actionType)
        val favorite = change.boolValue
        val startedAt = change.longValue
        var heart: ServerHeart? = null
        return requestOr(onFailure = { Answer.Failed(providerFailureKind(it), heart, it) }) {
            if (kind != null && favorite != null) {
                val key = FavoriteKey(kind, change.entityId)
                heart = provider.lookUpFavorite(key) ?: return Answer.Failed(ProviderFailureKind.Gone, heart = null, cause = null)
                if ((heart.favoritedAtIso8601 != null) == favorite) return Answer.Agreed(heart)
                provider.setFavorite(key, favorite)
            } else if (change.actionType == PendingActionSubmitListen && startedAt != null) {
                provider.submitListen(TrackId(change.entityId), startedAt)
            } else {
                // Stored by another version. No server takes it from this one.
                return Answer.Failed(ProviderFailureKind.Refused, heart = null, cause = null)
            }
            Answer.Sent
        }
    }

    private suspend fun deleteSent(change: PendingProviderAction) {
        sentButStored.update { it + change.id }
        repository.deletePendingProviderAction(change.id)
        sentButStored.update { it - change.id }
        forgetHeart(change.item)
    }

    private suspend fun settle(change: PendingProviderAction, heart: ServerHeart?, requestedAtEpochMillis: Long) {
        val changes = repository.settlePendingProviderAction(change.id, heart, requestedAtEpochMillis)
        if (changes.isEmpty) return
        unreturned.update { it + (change.sourceId to (it[change.sourceId] ?: FavoriteChanges.None) + changes) }
    }

    private suspend fun waitOrGiveUp(change: PendingProviderAction, answer: Answer.Failed, requestedAt: Long, hopeless: MutableList<Hopeless>?) {
        val now = nowEpochMillis()
        val refusals = change.refusalCount + 1
        val isHopeless = answer.kind == ProviderFailureKind.Gone || isRefusedForGood(refusals, change.firstRefusedAtEpochMillis ?: now, now)
        if (!isHopeless || hopeless == null) {
            return repository.refusePendingProviderAction(change.id, now + if (isHopeless) Day else waitAfter(refusals))
        }
        // If the run is stopped, the others come first next time.
        repository.postponePendingProviderAction(change.id)
        hopeless += Hopeless(change, answer, requestedAt)
    }

    /** Returns what the user has to be told about. */
    private suspend fun giveUp(hopeless: List<Hopeless>): List<PendingProviderAction> {
        val lost = mutableListOf<PendingProviderAction>()
        try {
            hopeless.forEach { one -> if (items.withLock(one.change.item) { giveUp(one) }) lost += one.change }
        } catch (failure: Exception) {
            // The rest is still stored and has its turn in the next run, but this is the only time to tell about these.
            if (lost.isEmpty()) throw failure
        }
        return lost
    }

    private suspend fun giveUp(hopeless: Hopeless): Boolean {
        val change = hopeless.change
        val answer = hopeless.answer
        // Since then the user can have changed it again, or its row can have got a new item ID. Then nothing is lost.
        if (repository.pendingProviderAction(change.id)?.item != change.item) return false
        val isGone = answer.kind == ProviderFailureKind.Gone
        settle(change, if (isGone) ServerHeart(change.entityId, favoritedAtIso8601 = null) else answer.heart, hopeless.requestedAt)
        NaviampLog.warn(
            "unsentChange.givenUp", "kind" to NaviampLogField.EnumName(answer.kind),
            "code" to NaviampLogField.Code(NaviampDiagnosticCode.UnsentChangeGivenUp), throwable = answer.cause,
        )
        return if (favoriteKindOfAction(change.actionType) != null) !(isGone && change.boolValue == false)
        else change.actionType == PendingActionSubmitListen
    }

    /** The item was changed or sent since, so an older heart must not be shown any more. */
    private fun forgetHeart(item: Item) {
        val kind = favoriteKindOfAction(item.actionType) ?: return
        unreturned.update { all ->
            val changes = all[item.sourceId] ?: return@update all
            all + (item.sourceId to changes.without(kind, item.entityId))
        }
    }

    /** Offline, a change is only stored. It is newer than what a run found before. */
    private suspend fun leaveOutStored(sourceId: String) {
        if (sourceId in unreturned.value) repository.pendingProviderActions(sourceId).forEach { forgetHeart(it.item) }
    }
}

/** One item of one server, with the kind of its change. */
private data class Item(val sourceId: String, val actionType: String, val entityId: String)

private val PendingProviderAction.item get() = Item(sourceId, actionType, entityId)

private fun FavoriteChanges.without(kind: FavoriteKind, id: String) =
    FavoriteChanges((byKind + (kind to (byKind[kind].orEmpty() - id))).filterValues { it.isNotEmpty() })

private suspend fun MediaProvider.setFavorite(key: FavoriteKey, favorite: Boolean) = when (key.kind) {
    FavoriteKind.Artist -> setArtistFavorite(ArtistId(key.id), favorite)
    FavoriteKind.Album -> setAlbumFavorite(AlbumId(key.id), favorite)
    FavoriteKind.Track -> setTrackFavorite(TrackId(key.id), favorite)
}

private fun PendingProviderAction.isDue(nowEpochMillis: Long, mayGiveUp: Boolean): Boolean {
    val nextTryAt = nextTryAtEpochMillis ?: return true
    // Nothing waits longer than a day, so otherwise the clock was wrong then or is wrong now.
    if (nextTryAt - nowEpochMillis !in 1..Day) return true
    // On screen, what was only kept because nobody would have seen the notice waits no longer.
    return mayGiveUp && (isRefusedForGood(refusalCount, firstRefusedAtEpochMillis ?: nowEpochMillis, nowEpochMillis) ||
        // After so few refusals only an item that is gone waits a whole day.
        nextTryAt - (lastAttemptAtEpochMillis ?: nowEpochMillis) > waitAfter(refusalCount))
}

/** Counted from the first refusal too, because the user can have all tried at once again and again. */
private fun isRefusedForGood(refusals: Int, firstRefusedAtEpochMillis: Long, nowEpochMillis: Long) =
    refusals >= RefusalsBeforeGivingUp && nowEpochMillis - firstRefusedAtEpochMillis >= Day

private fun waitAfter(refusals: Int): Long = WaitsAfterRefusals.getOrElse(refusals - 1) { Day }

/** One mutex for each key in use. */
private class KeyedMutex<K> {
    private class Entry(val mutex: Mutex = Mutex(), var users: Int = 0)

    private val guard = Mutex()
    private val inUse = mutableMapOf<K, Entry>()

    suspend fun <T> withLock(key: K, work: suspend () -> T): T {
        val entry = guard.withLock { inUse.getOrPut(key) { Entry() }.also { it.users++ } }
        try {
            return entry.mutex.withLock { work() }
        } finally {
            withContext(NonCancellable) { guard.withLock { if (--entry.users == 0) inUse -= key } }
        }
    }
}

private const val Hour = 60 * 60 * 1_000L
private const val Day = 24 * Hour
private val WaitsAfterRefusals = listOf(Hour / 4, Hour, 6 * Hour, 18 * Hour)
private const val RefusalsBeforeGivingUp = 5
private const val LostConnectionsPerRun = 3
