package app.naviamp.presentation

import app.naviamp.domain.connect.NaviampConnectPlaybackState
import app.naviamp.domain.connect.NaviampConnectPresencePlayback
import app.naviamp.domain.connect.NaviampConnectPresenceStatus
import app.naviamp.domain.connect.NaviampConnectTargetSnapshot

private const val MaxPresenceTextLength = 200

/**
 * The summary a target returns to a presence-purpose resume, taken from the same snapshot a
 * controller receives. A missing snapshot or a stopped player reports Idle with no item.
 */
internal fun naviampCoreConnectPresenceStatus(snapshot: NaviampConnectTargetSnapshot?): NaviampConnectPresenceStatus {
    val state = when (snapshot?.playback?.state) {
        NaviampConnectPlaybackState.Playing, NaviampConnectPlaybackState.Buffering -> NaviampConnectPresencePlayback.Playing
        NaviampConnectPlaybackState.Paused -> NaviampConnectPresencePlayback.Paused
        NaviampConnectPlaybackState.Idle, NaviampConnectPlaybackState.Failed, null -> NaviampConnectPresencePlayback.Idle
    }
    if (state == NaviampConnectPresencePlayback.Idle) return NaviampConnectPresenceStatus(state)
    val current = snapshot?.queue?.occurrences?.getOrNull(snapshot.queue.currentIndex)
    return NaviampConnectPresenceStatus(
        state = state,
        title = current?.title?.presenceText(),
        artist = current?.artistName?.presenceText(),
    )
}

/** Bounded to the wire limit without splitting a surrogate pair; blank text is omitted. */
private fun String.presenceText(): String? {
    if (isBlank()) return null
    if (length <= MaxPresenceTextLength) return this
    val cut = take(MaxPresenceTextLength)
    return if (cut.last().isHighSurrogate()) cut.dropLast(1) else cut
}
