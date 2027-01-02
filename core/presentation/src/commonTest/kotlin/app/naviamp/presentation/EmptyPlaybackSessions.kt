package app.naviamp.presentation

import app.naviamp.app.NaviampPlaybackSessionController
import app.naviamp.domain.cache.PlaybackSessionRepository
import app.naviamp.domain.settings.PlaybackSessionSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

internal fun emptyPlaybackSessions() = NaviampPlaybackSessionController(
    object : PlaybackSessionRepository {
        override suspend fun loadPlaybackSession(sourceId: String?): PlaybackSessionSettings? = null
        override suspend fun savePlaybackSession(session: PlaybackSessionSettings?, sourceId: String?) = Unit
    },
    CoroutineScope(Dispatchers.Unconfined),
)
