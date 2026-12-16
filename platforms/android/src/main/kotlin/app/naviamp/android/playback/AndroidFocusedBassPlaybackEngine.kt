package app.naviamp.android.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import app.naviamp.domain.bass.BassAudioBackend
import app.naviamp.domain.playback.FocusedBassPlaybackEngine
import app.naviamp.domain.playback.PlaybackFocusChange
import app.naviamp.domain.playback.PlaybackFocusEffect
import app.naviamp.domain.playback.PlaybackWakeLockEffect

/** Android AudioManager/PowerManager bindings; all focus, output-loss and renewal policy is shared. */
class AndroidFocusedBassPlaybackEngine(context: Context, bass: BassAudioBackend) : FocusedBassPlaybackEngine(
    bass = bass,
    runtime = AndroidBassPlaybackEngineRuntime(),
    focus = AndroidPlaybackFocusEffect(context.applicationContext),
    wakeLock = AndroidPlaybackWakeLockEffect(context.applicationContext),
)

private class AndroidPlaybackFocusEffect(private val context: Context) : PlaybackFocusEffect {
    private val manager = context.getSystemService(AudioManager::class.java)
    private var callback: ((PlaybackFocusChange) -> Unit)? = null
    // Android announces a disconnecting Bluetooth receiver or headset only through this broadcast.
    private val outputLost = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) callback?.invoke(PlaybackFocusChange.OutputLost)
        }
    }
    private var observingOutput = false
    private val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
        .setOnAudioFocusChangeListener { change ->
            val translated = when (change) {
                AudioManager.AUDIOFOCUS_GAIN -> PlaybackFocusChange.Gain
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> PlaybackFocusChange.TransientLoss
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> PlaybackFocusChange.Duck
                AudioManager.AUDIOFOCUS_LOSS -> PlaybackFocusChange.Loss
                else -> null
            }
            translated?.let { callback?.invoke(it) }
        }
        .setAcceptsDelayedFocusGain(false)
        .setWillPauseWhenDucked(false)
        .build()

    override fun request(onChange: (PlaybackFocusChange) -> Unit): Boolean {
        callback = onChange
        val granted = manager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (granted) observeOutput()
        return granted
    }
    override fun abandon() {
        manager.abandonAudioFocusRequest(request)
        if (observingOutput) {
            observingOutput = false
            runCatching { context.unregisterReceiver(outputLost) }
                .onFailure { Log.w("NaviampBass", "Could not stop observing audio output loss", it) }
        }
    }

    private fun observeOutput() {
        if (observingOutput) return
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(outputLost, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                context.registerReceiver(outputLost, filter)
            }
            observingOutput = true
        }.onFailure { Log.w("NaviampBass", "Could not observe audio output loss", it) }
    }
}

private class AndroidPlaybackWakeLockEffect(context: Context) : PlaybackWakeLockEffect {
    private val lock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Naviamp:Playback")
        .apply { setReferenceCounted(false) }
    override val isHeld: Boolean get() = lock.isHeld
    override fun nowMillis() = SystemClock.elapsedRealtime()
    override fun acquire(timeoutMillis: Long) {
        runCatching { lock.acquire(timeoutMillis) }
            .onFailure { Log.w("NaviampBass", "Could not acquire playback wake lock", it) }
    }
    override fun release() {
        runCatching { if (lock.isHeld) lock.release() }
            .onFailure { Log.w("NaviampBass", "Could not release playback wake lock", it) }
    }
}
