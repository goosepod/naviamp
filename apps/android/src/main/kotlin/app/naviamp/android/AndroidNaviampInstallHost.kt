package app.naviamp.android

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import app.naviamp.ui.NaviampInstallHost
import app.naviamp.ui.NaviampInstallPlatform
import app.naviamp.ui.NaviampInstallSignals

/**
 * Reads the installer recorded by PackageManager and starts an installer's own activity. Both are
 * Android framework calls; Core decides what the installer means and when to open it.
 */
class AndroidNaviampInstallHost(context: Context) : NaviampInstallHost {
    private val context = context.applicationContext

    override fun installSignals(): NaviampInstallSignals = NaviampInstallSignals(
        platform = NaviampInstallPlatform.Android,
        installerPackage = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getInstallerPackageName(context.packageName)
        },
    )

    override fun openInInstaller(uri: String, installerPackage: String): Boolean = runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(uri))
                .setPackage(installerPackage)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }.isSuccess
}
