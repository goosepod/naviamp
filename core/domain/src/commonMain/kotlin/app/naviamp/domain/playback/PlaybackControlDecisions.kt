package app.naviamp.domain.playback

import app.naviamp.domain.queue.RepeatMode
import app.naviamp.domain.queue.PlaybackQueue
import app.naviamp.domain.settings.PreviousButtonBehavior

fun shouldRestartInsteadOfPrevious(
    previousButtonBehavior: PreviousButtonBehavior,
    positionSeconds: Double?,
    restartThresholdSeconds: Double,
): Boolean =
    PlaybackQueueManager().shouldRestartInsteadOfPrevious(
        previousButtonBehavior = previousButtonBehavior,
        positionSeconds = positionSeconds,
        restartThresholdSeconds = restartThresholdSeconds,
    )

fun canUsePreviousButton(
    queue: PlaybackQueue,
    previousButtonBehavior: PreviousButtonBehavior,
    positionSeconds: Double?,
    restartThresholdSeconds: Double,
): Boolean =
    PlaybackQueueManager().canUsePreviousButton(
        queue = queue,
        previousButtonBehavior = previousButtonBehavior,
        positionSeconds = positionSeconds,
        restartThresholdSeconds = restartThresholdSeconds,
    )

fun canUseNextButton(
    queue: PlaybackQueue,
    repeatMode: RepeatMode,
): Boolean =
    PlaybackQueueManager().canUseNextButton(
        queue = queue,
        repeatMode = repeatMode,
    )
