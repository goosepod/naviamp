package app.naviamp.presentation

import app.naviamp.app.NaviampProviderActionController
import app.naviamp.domain.diagnostics.NaviampDiagnosticCode
import app.naviamp.domain.diagnostics.NaviampLog
import app.naviamp.domain.diagnostics.NaviampLogField
import app.naviamp.domain.library.FavoriteCheckResult
import app.naviamp.domain.library.FavoriteChecker
import app.naviamp.domain.library.FavoriteKey
import app.naviamp.domain.library.libraryCatalogKey
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.PendingProviderAction
import app.naviamp.domain.provider.favoriteKindOfAction
import app.naviamp.domain.provider.requestOr
import app.naviamp.ui.NaviampStatusMessage
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Decides when changes are sent that the server does not have yet, and when it is asked for its favorites. */
class NaviampCoreFavoriteSyncController(
    private val stateStore: NaviampCoreStateStore,
    /** Without the wrapper that stores changes while offline; see [NaviampProviderActionController.send]. */
    private val providerSource: NaviampCoreMediaProviderSource,
    private val actions: NaviampProviderActionController,
    /** Null without saved favorites. */
    private val checker: FavoriteChecker?,
    private val savedName: suspend (sourceId: String, FavoriteKey) -> String?,
    private val onHeartsChanged: NaviampCoreShowSavedHearts,
    /**
     * A check has ended, and may have saved more than hearts: names, and in which folders an item is. [wasAnswered] says
     * whether the server sent favorites and they were saved; null when the check was stopped. This must not suspend.
     */
    private val onChecked: (sourceId: String, wasAnswered: Boolean?) -> Unit,
) {
    /** The folders of a server that are in use. Each has its own time of the last check. */
    private data class Place(val sourceId: String, val catalogKey: String)

    /** Where the user wants a sync at once. Only [keepInSync] does it, so there is never a second one beside it. */
    private val asked = MutableStateFlow<Place?>(null)

    /** A cancelled [keepInSync] can still be saving when the next one begins. */
    private val loop = Mutex()

    /**
     * Sends and checks when it is due, for as long as the caller is not cancelled, which has to be when the app leaves the
     * screen. It begins anew whenever the app connects or changes the server or its folders.
     */
    suspend fun keepInSync() = loop.withLock {
        stateStore.state.map { place() }.distinctUntilChanged().collectLatest { place ->
            while (place != null) {
                sync(place)
                // However it ended, or the wait below would end at once.
                asked.compareAndSet(place, null)
                withTimeoutOrNull(TimeBetweenLooks) { asked.first { it == place } }
            }
        }
    }

    /** Sends and checks at once, also what is not due. Away from the screen this waits for the return. Offline it does nothing. */
    fun syncNow() {
        asked.value = place()
    }

    /** Sends the changes that are due, and asks for nothing. It gives nothing up, because nobody might see the notice. */
    suspend fun sendOnly(sourceId: String) {
        val provider = providerSource.current() ?: return
        send(sourceId, provider, includesWaiting = false, mayGiveUp = false) {
            !stateStore.state.value.isOffline() && providerSource.isCurrent(provider)
        }
    }

    /** Null while there is no server to ask. During a switch the provider and the state can name different ones. */
    private fun place(): Place? {
        val state = stateStore.state.value
        val settings = state.shell.connectionSettings
        if (!settings.connection.connected || settings.connection.isConnecting || state.isOffline()) return null
        val sourceId = settings.writableSourceId ?: return null
        return providerSource.current()?.let { Place(sourceId, it.libraryCatalogKey) }
    }

    private suspend fun sync(place: Place) {
        val provider = providerSource.current() ?: return
        val isCurrent = { place() == place }
        var isChecked = false
        do {
            val isAsked = asked.value == place
            // First, so that the answer of the check already has them.
            send(place.sourceId, provider, includesWaiting = isAsked, mayGiveUp = true, isCurrent)
            if (!isChecked) isChecked = check(place.sourceId, provider, isAsked, isCurrent)
            // Asked for while this ran: what waits still has to be sent, but one check is enough.
        } while (!isAsked && asked.value == place)
    }

    /** False when it was not due. */
    private suspend fun check(sourceId: String, provider: MediaProvider, isAsked: Boolean, isCurrent: () -> Boolean): Boolean {
        val can = provider.capabilities
        if (checker == null || !(can.supportsArtistFavorites || can.supportsAlbumFavorites || can.supportsTrackFavorites)) return false
        var isDue = true
        var wasAnswered: Boolean? = null
        try {
            requestOr(onFailure = { warn("favorite.check.failed", NaviampDiagnosticCode.FavoriteCheckFailed, it); wasAnswered = false }) {
                isDue = isAsked || checker.millisUntilDue(sourceId, provider) == 0L
                if (isDue) wasAnswered = when (checker.check(sourceId, provider, isCurrent) { onHeartsChanged(sourceId, it) }) {
                    is FavoriteCheckResult.Answered -> true
                    is FavoriteCheckResult.NotReached -> false
                    FavoriteCheckResult.Ended -> null
                }
            }
        } finally {
            // Also when this is cancelled: the next check may be an hour away.
            if (isDue) onChecked(sourceId, wasAnswered)
        }
        return isDue
    }

    private suspend fun send(
        sourceId: String, provider: MediaProvider, includesWaiting: Boolean, mayGiveUp: Boolean, mayGoOn: () -> Boolean,
    ) {
        val result = requestOr(onFailure = {
            return warn("unsentChange.storageFailed", NaviampDiagnosticCode.UnsentChangesStorageFailed, it)
        }) { actions.send(sourceId, provider, includesWaiting, mayGiveUp, mayGoOn) }
        // Nothing of this is stored any more, so it is told although the app leaves the screen just now.
        withContext(NonCancellable) {
            if (!result.changes.isEmpty) onHeartsChanged(sourceId, result.changes)
            if (result.lost.isNotEmpty()) stateStore.publishStatus(noticeOf(sourceId, result.lost))
        }
    }

    private suspend fun noticeOf(sourceId: String, lost: List<PendingProviderAction>): NaviampStatusMessage {
        val key = lost.singleOrNull()?.let { change -> favoriteKindOfAction(change.actionType)?.let { FavoriteKey(it, change.entityId) } }
        val name = key?.let {
            requestOr(onFailure = { warn("favorite.nameFailed", NaviampDiagnosticCode.UnsentChangesStorageFailed, it); null }) {
                savedName(sourceId, key)
            }
        }
        return if (name == null) NaviampStatusMessage.ChangesNotSaved else NaviampStatusMessage.FavoriteNotSaved(name)
    }

    private fun warn(event: String, code: NaviampDiagnosticCode, failure: Exception) =
        NaviampLog.warn(event, "code" to NaviampLogField.Code(code), throwable = failure)
}

/** Also how soon a server that was not reached is tried again. */
private const val TimeBetweenLooks = 5 * 60 * 1_000L
