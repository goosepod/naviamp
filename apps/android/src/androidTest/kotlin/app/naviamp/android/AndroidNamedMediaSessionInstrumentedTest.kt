package app.naviamp.android

import android.content.ComponentName
import android.os.Bundle
import android.os.SystemClock
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.session.MediaControllerCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import app.naviamp.presentation.NaviampExternalPlaybackState
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Sends a voice search through the real MediaSession, as Android Auto and assistants do, and checks
 * that a request naming nothing in the catalog reports an error instead of starting other media.
 * With no source the error is "no source"; with one it is "no match". Either way nothing new plays
 * and a paused queue is left as it was.
 */
class AndroidNamedMediaSessionInstrumentedTest {
    @Test
    fun unmatchedVoiceSearchReportsAnErrorAndStartsNothing() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        ActivityScenario.launch(MainActivity::class.java).use {
            val bridge = AndroidNaviampPlaybackRuntime.bridge()!!
            // A saved queue is restored shortly after launch; compare against the settled state.
            var settled = bridge.snapshot()
            var stableSince = SystemClock.elapsedRealtime()
            val settleDeadline = stableSince + 20_000
            while (SystemClock.elapsedRealtime() - stableSince < 3_000 && SystemClock.elapsedRealtime() < settleDeadline) {
                SystemClock.sleep(100)
                val next = bridge.snapshot()
                if (next.current?.mediaId != settled.current?.mediaId || next.state != settled.state) {
                    settled = next
                    stableSince = SystemClock.elapsedRealtime()
                }
            }
            // Never interrupt active playback in a non-disposable installation; a paused queue is kept.
            assumeTrue(bridge.snapshot().state != NaviampExternalPlaybackState.Playing)
            val before = bridge.snapshot()
            val connected = CountDownLatch(1)
            lateinit var browser: MediaBrowserCompat
            instrumentation.runOnMainSync {
                browser = MediaBrowserCompat(
                    context,
                    ComponentName(context, AndroidNaviampPlaybackService::class.java),
                    object : MediaBrowserCompat.ConnectionCallback() {
                        override fun onConnected() = connected.countDown()
                    },
                    null,
                )
                browser.connect()
            }
            try {
                assertTrue(connected.await(10, TimeUnit.SECONDS), "MediaBrowser did not connect")
                val controller = MediaControllerCompat(context, browser.sessionToken)
                val actions = controller.playbackState?.actions ?: 0L
                assertTrue(actions and PlaybackStateCompat.ACTION_PLAY_FROM_SEARCH != 0L, "Search is not advertised")
                controller.transportControls.playFromSearch("qqzx unmatched voice request 4f9c", Bundle())
                val deadline = SystemClock.elapsedRealtime() + 60_000
                var state = controller.playbackState
                while (state?.errorMessage.isNullOrEmpty() && SystemClock.elapsedRealtime() < deadline) {
                    SystemClock.sleep(100)
                    state = controller.playbackState
                }
                assertTrue(!state?.errorMessage.isNullOrEmpty(), "No error was reported for an unmatched request")
                assertEquals(PlaybackStateCompat.ERROR_CODE_APP_ERROR, state?.errorCode)
                val after = bridge.snapshot()
                // A failure with nothing loaded is fatal for the session; a loaded queue stays as it was.
                if (before.current == null && after.current == null) {
                    assertEquals(PlaybackStateCompat.STATE_ERROR, state?.state, "before=$before after=$after msg=${state?.errorMessage}")
                }
                assertEquals(before.current?.mediaId, after.current?.mediaId, "An unmatched request changed the current media")
                assertNotEquals(NaviampExternalPlaybackState.Playing, after.state, "An unmatched request started playback")
            } finally {
                instrumentation.runOnMainSync { browser.disconnect() }
            }
        }
    }
}
