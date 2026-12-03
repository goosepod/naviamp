@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package app.naviamp.ios

import app.naviamp.presentation.NaviampCoreReportSharePort
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.create
import platform.Foundation.writeToURL
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIViewController
import platform.UIKit.popoverPresentationController

/** Native boundary: writes the report to a temporary file and presents the iOS share sheet. */
class IosReportSharePort(private val presenter: () -> UIViewController?) : NaviampCoreReportSharePort {
    override fun clearSharedCopies() {
        val manager = platform.Foundation.NSFileManager.defaultManager
        val directory = NSTemporaryDirectory()
        manager.contentsOfDirectoryAtPath(directory, null)?.filterIsInstance<String>()
            ?.filter { it.startsWith("naviamp-report-") }
            ?.forEach { manager.removeItemAtPath(directory + it, null) }
    }

    override fun share(fileName: String, text: String) {
        val host = presenter() ?: return
        val url = NSURL.fileURLWithPath(NSTemporaryDirectory() + fileName)
        val bytes = text.encodeToByteArray()
        val data = if (bytes.isEmpty()) NSData() else bytes.usePinned {
            NSData.create(bytes = it.addressOf(0), length = bytes.size.convert())
        }
        if (!data.writeToURL(url, atomically = true)) return
        val sheet = UIActivityViewController(activityItems = listOf(url), applicationActivities = null)
        // Remove this temporary copy when the sheet finishes, whether the user shared or cancelled.
        sheet.completionWithItemsHandler = { _, _, _, _ ->
            platform.Foundation.NSFileManager.defaultManager.removeItemAtURL(url, null)
        }
        sheet.popoverPresentationController?.sourceView = host.view
        host.presentViewController(sheet, animated = true, completion = null)
    }
}
