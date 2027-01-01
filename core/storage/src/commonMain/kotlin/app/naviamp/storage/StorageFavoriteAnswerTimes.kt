package app.naviamp.storage

import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.ServerHeart

/**
 * Which items the server has answered for lately, and when it was asked. Two requests can be answered in the other
 * order, and the answer to the older one may not know what the newer one said. Not safe on several threads at once.
 */
internal class StorageFavoriteAnswerTimes {
    /** What the requests of one time were answered: all pages of a refresh or a library sync have the same. */
    private class Answers(val sourceId: String, val kind: FavoriteKind, val requestedAtEpochMillis: Long) {
        val ids = hashSetOf<String>()

        /** The folder scopes of which these have all favorites. */
        val wholeScopes = hashSetOf<String>()
    }

    private val answers = mutableListOf<Answers>()

    /** Call before the others. A time in the future is from before the clock was set back, and would count for too long. */
    fun forgetOld(nowEpochMillis: Long) {
        answers.removeAll { nowEpochMillis - it.requestedAtEpochMillis !in 0..LongestRequestMillis }
    }

    /** Whether a later request was answered for the item, also by leaving it out of all favorites of [catalogKey]. */
    fun isAnsweredSince(sourceId: String, kind: FavoriteKind, catalogKey: String, heart: ServerHeart, epochMillis: Long): Boolean =
        answers.any {
            it.requestedAtEpochMillis > epochMillis && it.sourceId == sourceId && it.kind == kind &&
                (heart.id in it.ids || heart.favoritedAtIso8601 != null && catalogKey in it.wholeScopes)
        }

    /** The answer for [ids] is saved. [wholeScope] is the folder scope of which it has all favorites, if it does. */
    fun note(sourceId: String, kind: FavoriteKind, requestedAtEpochMillis: Long, ids: Set<String>, wholeScope: String?) {
        val ofKind = answers.filter { it.sourceId == sourceId && it.kind == kind }
        // Only the newest time of an item matters, and a library can have 100,000 of them.
        ofKind.forEach { it.ids -= ids }
        val same = ofKind.firstOrNull { it.requestedAtEpochMillis == requestedAtEpochMillis }
            ?: Answers(sourceId, kind, requestedAtEpochMillis).also { answers += it }
        same.ids += ids
        wholeScope?.let { same.wholeScopes += it }
    }
}

/**
 * Requests hardly ever take longer. A sync that does, for example because the computer slept meanwhile, can overwrite a
 * newer answer until the next one.
 */
private const val LongestRequestMillis = 60 * 60 * 1_000L
