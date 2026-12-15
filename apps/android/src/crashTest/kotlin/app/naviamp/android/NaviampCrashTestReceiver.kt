package app.naviamp.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.naviamp.domain.diagnostics.NaviampFault
import app.naviamp.domain.diagnostics.NaviampFaultInjection

/**
 * Crash-acceptance builds only (`-Pnaviamp.crashTestHook=true`): arms a one-shot fault on the
 * Library → Albums path so a minified release build can be crashed on purpose.
 */
class NaviampCrashTestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == "app.naviamp.android.ARM_FAULT") NaviampFaultInjection.arm(NaviampFault.AlbumCatalogLoad)
    }
}
