package app.naviamp.domain.settings

import app.naviamp.domain.playback.PlaybackProfile
import app.naviamp.domain.playback.PlaybackTransitionMode as ProfileTransitionMode

/** How one track hands over to the next, as the engine plays the stored gapless and crossfade fields. */
enum class PlaybackTransitionMode { Off, Gapless, Crossfade }

val PlaybackSettings.transitionMode: PlaybackTransitionMode
    get() = when {
        gaplessEnabled -> PlaybackTransitionMode.Gapless
        crossfadeDurationSeconds > 0 -> PlaybackTransitionMode.Crossfade
        else -> PlaybackTransitionMode.Off
    }

/** Crossfade lengths offered to the user. Stored values may be any length from 0 to 12. */
val PlaybackCrossfadeLengths: List<Int> = listOf(3, 5, 8, 12)

const val DefaultCrossfadeSeconds: Int = 5

private const val MaxCrossfadeSeconds = 12

/** A way out of the conflict between strict sample rate matching and crossfade. */
enum class PlaybackTransitionResolution { TurnCrossfadeOff, MatchingSmart, MatchingDisabled }

/** What the user asked for. It names only the fields it is about, so it can be applied to newer settings. */
sealed interface PlaybackTransitionRequest {
    data class Matching(val matching: SampleRateMatching) : PlaybackTransitionRequest

    data class CrossfadeSeconds(val seconds: Int) : PlaybackTransitionRequest

    /**
     * Choosing the current mode changes nothing. Choosing crossfade keeps a stored length, even one that is
     * not offered, and otherwise restores [lastCrossfadeSeconds].
     */
    data class Mode(
        val mode: PlaybackTransitionMode,
        val lastCrossfadeSeconds: Int = DefaultCrossfadeSeconds,
    ) : PlaybackTransitionRequest

    /** Albums that crossfade conflict with strict matching just as the global transition does. */
    data class AlbumDefaults(val defaults: PlaybackProfile) : PlaybackTransitionRequest
}

sealed interface PlaybackTransitionChange {
    data class Apply(val settings: PlaybackSettings) : PlaybackTransitionChange

    /**
     * [request] cannot be saved until one of [options] has been passed to [resolve]. This holds no settings,
     * because others, such as the volume, can change while the user decides.
     */
    data class NeedsChoice(
        val request: PlaybackTransitionRequest,
        val options: List<PlaybackTransitionResolution>,
    ) : PlaybackTransitionChange
}

fun PlaybackSettings.proposeSampleRateMatching(matching: SampleRateMatching): PlaybackTransitionChange =
    propose(PlaybackTransitionRequest.Matching(matching))

fun PlaybackSettings.proposeCrossfadeSeconds(seconds: Int): PlaybackTransitionChange =
    propose(PlaybackTransitionRequest.CrossfadeSeconds(seconds))

fun PlaybackSettings.proposeAlbumDefaults(defaults: PlaybackProfile): PlaybackTransitionChange =
    propose(PlaybackTransitionRequest.AlbumDefaults(defaults))

fun PlaybackSettings.proposeTransitionMode(
    mode: PlaybackTransitionMode,
    lastCrossfadeSeconds: Int = DefaultCrossfadeSeconds,
): PlaybackTransitionChange = propose(PlaybackTransitionRequest.Mode(mode, lastCrossfadeSeconds))

/**
 * Makes the requested change to the [current] settings, settled by [resolution]. The settings may have changed
 * since the question was asked, so the result decides: it never pairs strict matching with a crossfade, and a
 * request that no longer leads there is applied as it is.
 */
fun PlaybackTransitionChange.NeedsChoice.resolve(
    current: PlaybackSettings,
    resolution: PlaybackTransitionResolution,
): PlaybackSettings {
    require(resolution in options) { "$resolution is not offered for this change" }
    val requested = current.with(request)
    val crossfades = requested.crossfadeDurationSeconds > 0 || requested.albumsCrossfade
    if (requested.sampleRateMatching != SampleRateMatching.Strict || !crossfades) return requested
    return when (resolution) {
        // Albums go back to following the global transition, which no longer crossfades.
        PlaybackTransitionResolution.TurnCrossfadeOff -> requested.copy(
            crossfadeDurationSeconds = 0,
            albumDefaults = if (requested.albumsCrossfade) {
                requested.albumDefaults.copy(
                    transitionMode = ProfileTransitionMode.Inherit,
                    crossfadeDurationSeconds = null,
                )
            } else {
                requested.albumDefaults
            },
        )
        PlaybackTransitionResolution.MatchingSmart -> requested.copy(sampleRateMatching = SampleRateMatching.Smart)
        PlaybackTransitionResolution.MatchingDisabled ->
            requested.copy(sampleRateMatching = SampleRateMatching.Disabled)
    }
}

private fun PlaybackSettings.propose(request: PlaybackTransitionRequest): PlaybackTransitionChange {
    val options = conflictOptions(request)
    return if (options.isEmpty()) {
        PlaybackTransitionChange.Apply(with(request))
    } else {
        PlaybackTransitionChange.NeedsChoice(request, options)
    }
}

/** These settings with only the fields that [request] is about changed. */
private fun PlaybackSettings.with(request: PlaybackTransitionRequest): PlaybackSettings = when (request) {
    is PlaybackTransitionRequest.Matching -> copy(sampleRateMatching = request.matching)
    is PlaybackTransitionRequest.CrossfadeSeconds -> withCrossfade(request.seconds)
    is PlaybackTransitionRequest.AlbumDefaults -> copy(albumDefaults = request.defaults)
    is PlaybackTransitionRequest.Mode -> when (request.mode) {
        transitionMode -> this
        PlaybackTransitionMode.Off -> copy(gaplessEnabled = false, crossfadeDurationSeconds = 0)
        PlaybackTransitionMode.Gapless -> copy(gaplessEnabled = true, crossfadeDurationSeconds = 0)
        PlaybackTransitionMode.Crossfade -> withCrossfade(
            crossfadeDurationSeconds.takeIf { it > 0 }
                ?: request.lastCrossfadeSeconds.takeIf { it > 0 }
                ?: DefaultCrossfadeSeconds,
        )
    }
}

private fun PlaybackSettings.withCrossfade(seconds: Int): PlaybackSettings {
    val length = seconds.coerceIn(0, MaxCrossfadeSeconds)
    return copy(crossfadeDurationSeconds = length, gaplessEnabled = gaplessEnabled && length == 0)
}

/** Album playback resolves its transition from these defaults while keeping the global sample rate mode. */
private val PlaybackSettings.albumsCrossfade: Boolean
    get() = albumDefaults.transitionMode == ProfileTransitionMode.Crossfade

/** The ways out if [request] would combine strict matching with crossfade; empty when it would not. */
private fun PlaybackSettings.conflictOptions(request: PlaybackTransitionRequest): List<PlaybackTransitionResolution> {
    val strict = sampleRateMatching == SampleRateMatching.Strict
    val startsCrossfade = when (request) {
        is PlaybackTransitionRequest.Matching -> return listOf(PlaybackTransitionResolution.TurnCrossfadeOff)
            .takeIf {
                request.matching == SampleRateMatching.Strict && !strict &&
                    (crossfadeDurationSeconds > 0 || albumsCrossfade)
            }
            .orEmpty()
        is PlaybackTransitionRequest.CrossfadeSeconds -> request.seconds > 0
        is PlaybackTransitionRequest.Mode ->
            request.mode == PlaybackTransitionMode.Crossfade && transitionMode != PlaybackTransitionMode.Crossfade
        is PlaybackTransitionRequest.AlbumDefaults ->
            request.defaults.transitionMode == ProfileTransitionMode.Crossfade
    }
    return if (strict && startsCrossfade) {
        listOf(PlaybackTransitionResolution.MatchingSmart, PlaybackTransitionResolution.MatchingDisabled)
    } else {
        emptyList()
    }
}
