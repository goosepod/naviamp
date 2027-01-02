package app.naviamp.domain.library

import app.naviamp.domain.diagnostics.NaviampDiagnosticCode
import app.naviamp.domain.diagnostics.NaviampLog
import app.naviamp.domain.diagnostics.NaviampLogField
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.ProviderFailureKind
import app.naviamp.domain.provider.providerFailureKind
import app.naviamp.domain.provider.requestOr
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

sealed interface FavoriteCheckResult {
    /** The server was not reached or wants a new sign-in. Nothing was saved. */
    data class NotReached(val kind: ProviderFailureKind) : FavoriteCheckResult

    /** The server answered, or refused to. Only a whole answer also says what is no favorite any more. */
    data class Answered(val isWhole: Boolean) : FavoriteCheckResult

    /** The server was changed or deleted meanwhile, or has no favorites. */
    data object Ended : FavoriteCheckResult
}

/** Decides when a server is asked for its favorites, and saves what has changed there. */
class FavoriteChecker(private val favorites: FavoriteRepository, private val nowEpochMillis: () -> Long) {
    /** 0 when a check is due now. */
    suspend fun millisUntilDue(sourceId: String, provider: MediaProvider): Long {
        val checkedAt = favorites.checkTimes(sourceId, provider.libraryCatalogKey)?.lastCheckAtEpochMillis ?: return 0
        val age = nowEpochMillis() - checkedAt
        // With a negative age the clock was wrong then or is wrong now.
        return if (age in 0 until TimeBetweenFavoriteChecks) TimeBetweenFavoriteChecks - age else 0
    }

    /**
     * Asks for all favorites, due or not, and after a whole answer for some that it cannot explain, such as those of other
     * folders. What was saved before a lost connection, a cancellation or the end of [isCurrent] stays saved.
     *
     * [onSaved] gets every change as soon as it is saved, also when the check is cancelled or ends right after, because no
     * later check would find it. It runs together with the save and cannot be cancelled apart from it, so it must be short.
     *
     * A server that does not answer is a result and no exception; only storage and [onSaved] can fail here.
     */
    suspend fun check(
        sourceId: String,
        provider: MediaProvider,
        isCurrent: () -> Boolean,
        onSaved: suspend (FavoriteChanges) -> Unit,
    ): FavoriteCheckResult {
        suspend fun mayGoOn(): Boolean {
            currentCoroutineContext().ensureActive()
            return isCurrent()
        }
        // Every save waits for it, and a large conversion would hold up a cancelled check there.
        favorites.awaitSavedHearts()
        val catalogKey = provider.libraryCatalogKey
        val requestedAt = nowEpochMillis()
        val answer = requestOr(
            onFailure = { return if (mayGoOn()) FavoriteCheckResult.NotReached(providerFailureKind(it)) else FavoriteCheckResult.Ended },
        ) { provider.favorites() }
        if (answer == null || !mayGoOn()) return FavoriteCheckResult.Ended
        answer.failure?.let {
            NaviampLog.warn(
                "favorite.check.notWhole", "kind" to NaviampLogField.EnumName(providerFailureKind(it)),
                "code" to NaviampLogField.Code(NaviampDiagnosticCode.FavoriteCheckNotWhole), throwable = it,
            )
        }
        saveAndHandOut(onSaved) { favorites.saveCheck(sourceId, catalogKey, answer, requestedAt) }
        if (answer.isWhole) {
            for ((index, key) in favorites.favoritesToLookUp(sourceId, catalogKey, LookUpsPerCheck).withIndex()) {
                if (!mayGoOn()) return FavoriteCheckResult.Ended
                val lookedUpAt = nowEpochMillis()
                var wasAnswered = true
                val heart = requestOr(onFailure = { wasAnswered = providerFailureKind(it).isAnswer; null }) {
                    provider.lookUpFavorite(key) ?: ServerHeart(key.id, favoritedAtIso8601 = null)
                }
                if (!mayGoOn()) return FavoriteCheckResult.Ended
                // A failed one keeps its turn, before the others of this run. If it fails as the first, it may itself be the
                // reason, and would keep the others from their turn.
                if (wasAnswered || index == 0) saveAndHandOut(onSaved) { favorites.saveLookUp(sourceId, key, heart, lookedUpAt) }
                if (!wasAnswered) break
            }
        }
        // A saved server has the time of this check by now.
        val isDeleted = favorites.checkTimes(sourceId, catalogKey) == null
        return if (isDeleted || !mayGoOn()) FavoriteCheckResult.Ended else FavoriteCheckResult.Answered(answer.isWhole)
    }
}

internal const val TimeBetweenFavoriteChecks = 60 * 60 * 1_000L
internal const val LookUpsPerCheck = 20
