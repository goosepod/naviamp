package app.naviamp.desktop.platform

import app.naviamp.presentation.NaviampCoreReportSharePort
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import javax.swing.SwingUtilities

/** Native boundary: the AWT save dialog; the report text is written exactly as Core provided it. */
class DesktopReportSavePort : NaviampCoreReportSharePort {
    override fun share(fileName: String, text: String) {
        SwingUtilities.invokeLater {
            val dialog = FileDialog(null as Frame?, null, FileDialog.SAVE).apply {
                file = fileName
                isVisible = true
            }
            val directory = dialog.directory ?: return@invokeLater
            val name = dialog.file ?: return@invokeLater
            runCatching { File(directory, name).writeText(text) }
        }
    }
}
