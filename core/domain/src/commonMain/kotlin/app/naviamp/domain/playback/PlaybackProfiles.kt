package app.naviamp.domain.playback

import app.naviamp.domain.settings.PlaybackSettings
import kotlinx.serialization.Serializable

@Serializable
enum class PlaybackProfileTargetType {
    Album,
    Playlist,
    Work,
}

@Serializable
data class PlaybackProfileTarget(
    val type: PlaybackProfileTargetType,
    val id: String,
) {
    fun normalized(): PlaybackProfileTarget? =
        id.trim().takeIf(String::isNotEmpty)?.let { copy(id = it) }
}

@Serializable
enum class PlaybackTransitionMode {
    Inherit,
    Gapless,
    Crossfade,
    Pause,
}

@Serializable
enum class PlaybackReplayGainMode {
    Inherit,
    Off,
    Track,
    Album,
}

@Serializable
data class PlaybackProfile(
    val transitionMode: PlaybackTransitionMode = PlaybackTransitionMode.Inherit,
    val crossfadeDurationSeconds: Int? = null,
    val replayGainMode: PlaybackReplayGainMode = PlaybackReplayGainMode.Inherit,
) {
    val isInherited: Boolean
        get() = transitionMode == PlaybackTransitionMode.Inherit &&
            replayGainMode == PlaybackReplayGainMode.Inherit

    fun normalized(): PlaybackProfile = copy(
        crossfadeDurationSeconds = crossfadeDurationSeconds
            ?.coerceIn(MinPlaybackProfileCrossfadeSeconds, MaxPlaybackProfileCrossfadeSeconds)
            ?.takeIf { transitionMode == PlaybackTransitionMode.Crossfade },
    )
}

data class PlaybackProfileAssignment(
    val target: PlaybackProfileTarget,
    val profile: PlaybackProfile,
)

interface PlaybackProfileRepository {
    fun playbackProfile(sourceId: String, target: PlaybackProfileTarget): PlaybackProfile?

    fun playbackProfiles(sourceId: String): List<PlaybackProfileAssignment>

    fun savePlaybackProfile(sourceId: String, target: PlaybackProfileTarget, profile: PlaybackProfile?)
}

object EmptyPlaybackProfileRepository : PlaybackProfileRepository {
    override fun playbackProfile(sourceId: String, target: PlaybackProfileTarget): PlaybackProfile? = null

    override fun playbackProfiles(sourceId: String): List<PlaybackProfileAssignment> = emptyList()

    override fun savePlaybackProfile(sourceId: String, target: PlaybackProfileTarget, profile: PlaybackProfile?) = Unit
}

fun PlaybackProfile.resolveAgainst(global: PlaybackSettings): PlaybackSettings =
    resolveLayers(group = this, albumDefaults = null, global = global).settings

/** Which layer supplied a resolved playback setting. */
enum class PlaybackProfileLayer {
    Group,
    AlbumDefaults,
    Global,
}

data class ResolvedPlaybackProfile(
    val settings: PlaybackSettings,
    val transitionSource: PlaybackProfileLayer,
    val replayGainSource: PlaybackProfileLayer,
)

/**
 * Resolves each setting independently: the queue group's own profile, then album playback defaults
 * (album groups only), then global settings. A shuffled group no longer plays in order, so neither
 * its own transition nor the album-default transition applies; ReplayGain still does.
 */
fun resolvePlaybackProfile(
    group: app.naviamp.domain.queue.PlaybackQueueGroup?,
    global: PlaybackSettings,
): ResolvedPlaybackProfile {
    if (group == null) return ResolvedPlaybackProfile(global, PlaybackProfileLayer.Global, PlaybackProfileLayer.Global)
    val albumDefaults = global.albumDefaults.takeIf { group.target.type == PlaybackProfileTargetType.Album }
    val own = group.profile.normalized()
    return if (group.shuffled) {
        resolveLayers(
            group = own.copy(transitionMode = PlaybackTransitionMode.Inherit, crossfadeDurationSeconds = null),
            albumDefaults = albumDefaults?.normalized()
                ?.copy(transitionMode = PlaybackTransitionMode.Inherit, crossfadeDurationSeconds = null),
            global = global,
        )
    } else {
        resolveLayers(own, albumDefaults, global)
    }
}

private fun resolveLayers(
    group: PlaybackProfile,
    albumDefaults: PlaybackProfile?,
    global: PlaybackSettings,
): ResolvedPlaybackProfile {
    val own = group.normalized()
    val defaults = albumDefaults?.normalized()
    val (transition, transitionSource) = when {
        own.transitionMode != PlaybackTransitionMode.Inherit -> own to PlaybackProfileLayer.Group
        defaults != null && defaults.transitionMode != PlaybackTransitionMode.Inherit ->
            defaults to PlaybackProfileLayer.AlbumDefaults
        else -> null to PlaybackProfileLayer.Global
    }
    val withTransition = when (transition?.transitionMode) {
        null, PlaybackTransitionMode.Inherit -> global
        PlaybackTransitionMode.Gapless -> global.copy(gaplessEnabled = true, crossfadeDurationSeconds = 0)
        PlaybackTransitionMode.Crossfade -> global.copy(
            gaplessEnabled = false,
            crossfadeDurationSeconds = transition.crossfadeDurationSeconds
                ?: defaults?.takeIf { it.transitionMode == PlaybackTransitionMode.Crossfade }?.crossfadeDurationSeconds
                ?: global.crossfadeDurationSeconds.takeIf { it > 0 }
                ?: DefaultPlaybackProfileCrossfadeSeconds,
        )
        PlaybackTransitionMode.Pause -> global.copy(gaplessEnabled = false, crossfadeDurationSeconds = 0)
    }
    val (replayGain, replayGainSource) = when {
        own.replayGainMode != PlaybackReplayGainMode.Inherit -> own.replayGainMode to PlaybackProfileLayer.Group
        defaults != null && defaults.replayGainMode != PlaybackReplayGainMode.Inherit ->
            defaults.replayGainMode to PlaybackProfileLayer.AlbumDefaults
        else -> PlaybackReplayGainMode.Inherit to PlaybackProfileLayer.Global
    }
    val settings = withTransition.copy(
        replayGainMode = when (replayGain) {
            PlaybackReplayGainMode.Inherit -> global.replayGainMode
            PlaybackReplayGainMode.Off -> ReplayGainMode.Off
            PlaybackReplayGainMode.Track -> ReplayGainMode.Track
            PlaybackReplayGainMode.Album -> ReplayGainMode.Album
        },
    )
    return ResolvedPlaybackProfile(settings, transitionSource, replayGainSource)
}

const val DefaultPlaybackProfileCrossfadeSeconds = 5
const val MinPlaybackProfileCrossfadeSeconds = 1
const val MaxPlaybackProfileCrossfadeSeconds = 12
