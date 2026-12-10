package app.naviamp.domain.playback

import app.naviamp.domain.StreamQuality
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * Remembers when a server transcoded a request the provider expected it to answer with the original
 * file, so later tracks can skip the range probe that would only start and discard a transcode.
 *
 * A server that sends the original only when the source bit rate is within the requested rate and
 * any player cap, as Navidrome does, and that transcoded a source of B kbps will also transcode every
 * source of B kbps or more at the same requested quality. The memory keeps the lowest such rate per
 * server and quality. Sources below it, and sources of unknown rate, are still probed.
 */
class PlaybackLiveTranscodeMemory {
    private val floorsKbps = MutableStateFlow<Map<Pair<String, StreamQuality>, Int>>(emptyMap())

    /** Whether a source of [sourceBitrateKbps] at [quality] on [serverKey] is known to be transcoded. */
    fun isKnownTranscode(serverKey: String, quality: StreamQuality, sourceBitrateKbps: Int?): Boolean {
        val rate = sourceBitrateKbps?.takeIf { it > 0 } ?: return false
        val floor = floorsKbps.value[serverKey to quality] ?: return false
        return rate >= floor
    }

    /** Records that the server transcoded a source of [sourceBitrateKbps] requested at [quality]. */
    fun recordTranscode(serverKey: String, quality: StreamQuality, sourceBitrateKbps: Int?) {
        val rate = sourceBitrateKbps?.takeIf { it > 0 } ?: return
        floorsKbps.update { floors ->
            val key = serverKey to quality
            floors + (key to minOf(floors[key] ?: rate, rate))
        }
    }

    fun clear() = floorsKbps.update { emptyMap() }
}
