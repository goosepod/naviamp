package app.naviamp.domain.playback

import app.naviamp.domain.AudioCodec
import app.naviamp.domain.StreamQuality
import app.naviamp.domain.Track
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Measures the bit rate a stream actually delivers from the change in decoder byte position over
 * the change in decoded seconds. Using differences over a window cancels tag bytes, playback
 * buffering and a server-applied start offset. A jump backwards or far ahead, such as a seek,
 * starts a new window.
 *
 * A rate is reported only once [steadyWindows] consecutive windows agree within a few percent, as a
 * constant-bit-rate stream does. A variable-bit-rate file swings between quiet and busy passages, so
 * it never settles, and a settled value is kept rather than replaced by an unsteady window.
 */
class PlaybackBitrateMeter(
    private val windowSeconds: Double = DefaultWindowSeconds,
    private val steadyWindows: Int = DefaultSteadyWindows,
) {
    private var baseline: PlaybackStreamByteSample? = null
    private val recentKbps = ArrayDeque<Double>()

    var measuredKbps: Int? = null
        private set

    fun accept(sample: PlaybackStreamByteSample): Int? {
        val base = baseline
        if (base == null || !sample.decodedSeconds.isFinite()) {
            baseline = sample.takeIf { it.decodedSeconds.isFinite() }
            return measuredKbps
        }
        val seconds = sample.decodedSeconds - base.decodedSeconds
        val bytes = sample.fileBytePosition - base.fileBytePosition
        if (seconds < 0.0 || bytes < 0L || seconds > windowSeconds * MaxWindowStretch) {
            baseline = sample
            return measuredKbps
        }
        if (seconds < windowSeconds) return measuredKbps
        baseline = sample
        val windowKbps = bytes * 8.0 / seconds / 1000.0
        if (windowKbps <= 0.0) return measuredKbps
        recentKbps.addLast(windowKbps)
        while (recentKbps.size > steadyWindows) recentKbps.removeFirst()
        if (recentKbps.size == steadyWindows) {
            val low = recentKbps.min()
            val high = recentKbps.max()
            if (high - low <= high * SteadyTolerance) {
                measuredKbps = recentKbps.average().roundToInt().takeIf { it > 0 } ?: measuredKbps
            }
        }
        return measuredKbps
    }

    companion object {
        const val DefaultWindowSeconds: Double = 8.0
        const val DefaultSteadyWindows: Int = 3
        private const val MaxWindowStretch: Double = 3.0
        private const val SteadyTolerance: Double = 0.03
    }
}

/**
 * The transcode quality to show once a bit rate was measured. A server can only lower the requested
 * bit rate, for example through a player bit-rate cap, so a measurement close to or above the
 * request keeps the requested value. A lower one shows the nearest standard bit rate when it is
 * close to one, otherwise the measured value.
 *
 * Only an MP3 transcode is measured: servers encode it at a constant bit rate, so a steady shortfall
 * means a lower rate (a variable-rate MP3 never gives a steady [PlaybackBitrateMeter] reading). Opus and AAC encoders treat the rate as a variable-rate target and often average
 * well below it on quiet material, so a measurement cannot tell a cap from ordinary variation.
 */
fun StreamQuality.Transcoded.withMeasuredBitrate(measuredKbps: Int?): StreamQuality.Transcoded {
    if (codec != AudioCodec.Mp3) return this
    val measured = measuredKbps?.takeIf { it > 0 } ?: return this
    if (measured >= bitrateKbps * RequestedBitrateTolerance) return this
    val standard = StandardBitratesKbps.minBy { abs(it - measured) }
    val shown = if (abs(standard - measured) <= standard * StandardBitrateTolerance) standard else measured
    return copy(bitrateKbps = shown.coerceAtMost(bitrateKbps))
}

private const val RequestedBitrateTolerance = 0.9
private const val StandardBitrateTolerance = 0.05
private val StandardBitratesKbps = listOf(32, 48, 64, 80, 96, 112, 128, 160, 192, 256, 320)

/**
 * Whether a measured bit rate describes what plays. Servers encode an MP3 transcode at a constant
 * rate, but an original file may use a variable rate, whose quiet and busy passages each give a
 * steady but different reading. So only bytes known to be a server's MP3 transcode are measured:
 * [provenTranscode] (the range probe established a live transcode, or the served length differs from
 * the original size), or a source the server cannot send as is, in another format or above the
 * requested bit rate. A source of unknown format or rate may be the original and is not measured.
 *
 * Known limit: a server transcoding profile that encodes variable-rate MP3, instead of the usual
 * constant rate, can still give steady readings that change with the audio passage, so the badge
 * may change during the track. Averaging bytes cannot tell such an encode from a bit-rate cap.
 */
fun Track.measuredBitrateApplies(requested: StreamQuality.Transcoded, provenTranscode: Boolean): Boolean {
    if (requested.codec != AudioCodec.Mp3) return false
    if (provenTranscode) return true
    val audio = audioInfo ?: return false
    val sourceCodec = audio.codec?.takeIf(String::isNotBlank) ?: return false
    if (!sourceCodec.equals("MP3", ignoreCase = true)) return true
    val sourceKbps = audio.bitrateKbps?.takeIf { it > 0 } ?: return false
    return sourceKbps > requested.bitrateKbps
}
