package app.naviamp.android

import android.app.Application
import android.os.Build
import android.os.Process
import app.naviamp.app.diagnostics.JvmNaviampLogFileStore
import app.naviamp.app.diagnostics.installNaviampJvmFatalHook
import app.naviamp.domain.diagnostics.NaviampLog
import app.naviamp.domain.diagnostics.NaviampReportContext
import app.naviamp.domain.network.NaviampAppBuildNumber
import app.naviamp.domain.network.NaviampAppVersion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

/**
 * Process entry point. Native boundary: Android's Application.onCreate is the earliest host hook, so
 * the diagnostic log and fatal-exception handler are installed before any Activity, Service or Core.
 */
class NaviampApplication : Application() {
    override fun onCreate() {
        NaviampLog.install(
            store = JvmNaviampLogFileStore(File(noBackupFilesDir, "logs")),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            platform = NaviampReportContext(
                appVersion = NaviampAppVersion,
                appBuild = NaviampAppBuildNumber,
                os = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                device = "${Build.MANUFACTURER} ${Build.MODEL}",
                abi = Build.SUPPORTED_ABIS.firstOrNull(),
            ),
        )
        installNaviampJvmFatalHook { Process.myPid() }
        super.onCreate()
    }
}
