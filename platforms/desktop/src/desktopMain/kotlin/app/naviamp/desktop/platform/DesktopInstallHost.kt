package app.naviamp.desktop.platform

import app.naviamp.ui.NaviampInstallHost
import app.naviamp.ui.NaviampInstallPlatform
import app.naviamp.ui.NaviampInstallSignals
import com.sun.jna.Native
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.io.File

/**
 * Reads the facts only the desktop operating system knows about this copy of Naviamp: Windows
 * package identity, the Flatpak sandbox marker, and the store receipt inside a macOS bundle.
 * It reports them unchanged; Core decides which install source they mean.
 */
class DesktopInstallHost(
    private val osName: String = System.getProperty("os.name").orEmpty(),
    private val environment: (String) -> String? = System::getenv,
    private val javaHome: File? = System.getProperty("java.home")?.let(::File),
    private val flatpakInfo: File = File("/.flatpak-info"),
    private val windowsPackageFamilyName: () -> String? = ::currentWindowsPackageFamilyName,
) : NaviampInstallHost {
    override fun installSignals(): NaviampInstallSignals {
        val os = osName.lowercase()
        return when {
            "win" in os -> NaviampInstallSignals(
                platform = NaviampInstallPlatform.Windows,
                windowsPackageFamilyName = runCatching(windowsPackageFamilyName).getOrNull(),
            )
            "mac" in os || "darwin" in os -> NaviampInstallSignals(
                platform = NaviampInstallPlatform.MacOs,
                storeReceiptName = macStoreReceiptName(),
            )
            "linux" in os -> NaviampInstallSignals(
                platform = NaviampInstallPlatform.Linux,
                flatpakApplicationId = flatpakApplicationId(),
            )
            else -> NaviampInstallSignals()
        }
    }

    /** Flatpak exports FLATPAK_ID and always mounts /.flatpak-info inside the sandbox. */
    private fun flatpakApplicationId(): String? =
        environment("FLATPAK_ID")?.takeIf { it.isNotBlank() }
            ?: runCatching {
                flatpakInfo.takeIf { it.isFile }?.readLines()
                    ?.firstOrNull { it.startsWith("name=") }?.substringAfter('=')?.trim()
            }.getOrNull()?.takeIf { it.isNotBlank() }

    /** The App Store places its receipt in Contents/_MASReceipt of the bundle holding the Java runtime. */
    private fun macStoreReceiptName(): String? = runCatching {
        generateSequence(javaHome?.absoluteFile) { it.parentFile }
            .firstOrNull { it.name == "Contents" && it.parentFile?.name?.endsWith(".app") == true }
            ?.let { contents -> File(contents, "_MASReceipt").list()?.sorted()?.firstOrNull() }
    }.getOrNull()
}

/** Asks Windows for the package identity of this process; an unpackaged process has none. */
private fun currentWindowsPackageFamilyName(): String? {
    val kernel = Native.load("kernel32", WindowsPackageIdentity::class.java)
    val length = IntByReference(0)
    if (kernel.GetCurrentPackageFamilyName(length, null) != ErrorInsufficientBuffer || length.value <= 0) return null
    val buffer = CharArray(length.value)
    if (kernel.GetCurrentPackageFamilyName(length, buffer) != 0) return null
    return String(buffer).substringBefore('\u0000').takeIf { it.isNotBlank() }
}

@Suppress("FunctionName")
private interface WindowsPackageIdentity : StdCallLibrary {
    fun GetCurrentPackageFamilyName(packageFamilyNameLength: IntByReference, packageFamilyName: CharArray?): Int
}

private const val ErrorInsufficientBuffer = 122
