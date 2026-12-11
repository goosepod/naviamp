package app.naviamp.presentation

import app.naviamp.app.NaviampScreenAwakeEffect
import app.naviamp.app.NaviampScreenAwakeLease
import app.naviamp.domain.home.HomeDate
import app.naviamp.ui.NaviampInstallHost
import app.naviamp.ui.NaviampInstallPlatform
import app.naviamp.ui.NaviampInstallSignals
import platform.Foundation.NSBundle
import platform.Foundation.NSCalendar
import platform.Foundation.NSCalendarUnitDay
import platform.Foundation.NSCalendarUnitHour
import platform.Foundation.NSCalendarUnitYear
import platform.Foundation.NSDate
import platform.Foundation.NSURL
import platform.UIKit.UIApplication

/** Foundation's current calendar is the native source of the local date and hour. */
val AppleHomeDateSource = NaviampCoreHomeDateSource {
    val now = NSDate()
    val calendar = NSCalendar.currentCalendar
    HomeDate(calendar.component(NSCalendarUnitYear, now).toInt(),
        calendar.ordinalityOfUnit(NSCalendarUnitDay, NSCalendarUnitYear, now).toInt(),
        calendar.component(NSCalendarUnitHour, now).toInt())
}

/** Executes a Core-approved URI through UIKit. */
class AppleCoreExternalUriPort : NaviampCoreExternalUriPort {
    override fun open(uri: String) { NSURL.URLWithString(uri)?.let(UIApplication.sharedApplication::openURL) }
}

/**
 * Reads the two bundle facts that tell an App Store, TestFlight, or re-signed build apart: the
 * name of the store receipt and whether a provisioning profile is embedded. Core interprets them.
 */
class AppleInstallHost(private val platform: NaviampInstallPlatform) : NaviampInstallHost {
    override fun installSignals(): NaviampInstallSignals {
        val bundle = NSBundle.mainBundle
        return NaviampInstallSignals(
            platform = platform,
            storeReceiptName = bundle.appStoreReceiptURL?.lastPathComponent,
            provisioningProfileEmbedded = bundle.pathForResource("embedded", ofType = "mobileprovision") != null,
        )
    }
}

/** Core decides when a visible surface needs a lease; UIKit only changes its native idle timer. */
class AppleScreenAwakeEffect : NaviampScreenAwakeEffect {
    override fun acquire(reason: String): NaviampScreenAwakeLease {
        val application = UIApplication.sharedApplication
        val previous = application.idleTimerDisabled
        application.idleTimerDisabled = true
        var released = false
        return NaviampScreenAwakeLease {
            if (!released) { application.idleTimerDisabled = previous; released = true }
        }
    }
}
