package app.naviamp.android

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import app.naviamp.domain.diagnostics.NaviampExitImportance
import app.naviamp.domain.diagnostics.NaviampExitReason
import app.naviamp.domain.diagnostics.NaviampExitRecord
import app.naviamp.presentation.NaviampCoreReportSharePort
import java.io.File

/**
 * Native boundary: ActivityManager.getHistoricalProcessExitReasons (API 30+). Only structured fields
 * are translated; the free-form description is never read. Core decides what to log or prompt.
 */
fun readAndroidExitRecords(context: Context): List<NaviampExitRecord> {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
    val manager = context.getSystemService(ActivityManager::class.java) ?: return emptyList()
    return runCatching { manager.getHistoricalProcessExitReasons(context.packageName, 0, 16) }
        .getOrDefault(emptyList())
        .map { info ->
            NaviampExitRecord(
                reason = info.reason.toNaviampExitReason(),
                importance = androidExitImportance(info.importance),
                status = info.status,
                pid = info.pid,
                epochMillis = info.timestamp,
            )
        }
}

private fun Int.toNaviampExitReason(): NaviampExitReason = when (this) {
    ApplicationExitInfo.REASON_CRASH -> NaviampExitReason.Crash
    ApplicationExitInfo.REASON_CRASH_NATIVE -> NaviampExitReason.CrashNative
    ApplicationExitInfo.REASON_ANR -> NaviampExitReason.Anr
    ApplicationExitInfo.REASON_LOW_MEMORY -> NaviampExitReason.LowMemory
    ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED -> NaviampExitReason.UserRequested
    ApplicationExitInfo.REASON_EXIT_SELF -> NaviampExitReason.ExitSelf
    ApplicationExitInfo.REASON_PACKAGE_UPDATED -> NaviampExitReason.PackageUpdated
    ApplicationExitInfo.REASON_OTHER, ApplicationExitInfo.REASON_SIGNALED -> NaviampExitReason.Other
    else -> NaviampExitReason.Unknown
}

/** Only an on-screen app is user-facing; a playback-only foreground service (125) is background. */
internal fun androidExitImportance(importance: Int): NaviampExitImportance = when (importance) {
    ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND -> NaviampExitImportance.Foreground
    ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE -> NaviampExitImportance.Visible
    else -> NaviampExitImportance.Background
}

/** Native boundary: writes the report to app cache and opens the Android share sheet via FileProvider. */
class AndroidReportSharePort(context: Context) : NaviampCoreReportSharePort {
    private val appContext = context.applicationContext

    override fun clearSharedCopies() {
        File(appContext.cacheDir, "reports").listFiles()?.forEach(File::delete)
    }

    override fun share(fileName: String, text: String) {
        val directory = File(appContext.cacheDir, "reports").apply { mkdirs() }
        directory.listFiles()?.forEach(File::delete)
        val file = File(directory, fileName).apply { writeText(text) }
        val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.reports", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, fileName)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        appContext.startActivity(
            Intent.createChooser(send, null)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
    }
}
