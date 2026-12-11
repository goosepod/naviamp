package app.naviamp.desktop.platform

import app.naviamp.ui.NaviampInstallHost
import app.naviamp.ui.NaviampInstallPlatform
import app.naviamp.ui.NaviampInstallSignals
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import java.io.File
import java.util.Locale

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
    private val macStorefrontCountry: () -> String? = ::currentMacStorefrontCountry,
) : NaviampInstallHost {
    override fun installSignals(): NaviampInstallSignals {
        val os = osName.lowercase()
        // "Darwin" contains "win", so Windows is matched by its prefix and after macOS.
        return when {
            os.startsWith("mac") || os.startsWith("darwin") -> {
                val receipt = macStoreReceiptName()
                NaviampInstallSignals(
                    platform = NaviampInstallPlatform.MacOs,
                    storeReceiptName = receipt,
                    // Only a store copy has a storefront; StoreKit is not loaded for any other.
                    storefrontCountry = receipt?.let { runCatching(macStorefrontCountry).getOrNull() },
                )
            }
            os.startsWith("windows") -> NaviampInstallSignals(
                platform = NaviampInstallPlatform.Windows,
                windowsPackageFamilyName = runCatching(windowsPackageFamilyName).getOrNull(),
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

/**
 * Asks StoreKit for the App Store storefront of the signed-in Apple Account (`SKPaymentQueue
 * .defaultQueue.storefront.countryCode`, macOS 10.15+) and returns it as a two-letter country code.
 * Null when StoreKit has no storefront to report.
 */
internal fun currentMacStorefrontCountry(): String? {
    NativeLibrary.getInstance("/System/Library/Frameworks/StoreKit.framework/StoreKit")
    val objc = Native.load("objc", ObjectiveCRuntime::class.java)
    fun send(receiver: Pointer?, selector: String): Pointer? =
        receiver?.let { objc.objc_msgSend(it, objc.sel_registerName(selector)) }
    val queue = send(objc.objc_getClass("SKPaymentQueue"), "defaultQueue")
    val code = send(send(queue, "storefront"), "countryCode")
    val alpha3 = send(code, "UTF8String")?.getString(0)?.trim()?.uppercase() ?: return null
    // StoreKit reports ISO 3166-1 alpha-3 codes; the store lookup takes alpha-2.
    return Locale.getISOCountries().firstOrNull { Locale("", it).isO3Country == alpha3 }
}

@Suppress("FunctionName")
private interface ObjectiveCRuntime : Library {
    fun objc_getClass(name: String): Pointer?
    fun sel_registerName(name: String): Pointer
    fun objc_msgSend(receiver: Pointer, selector: Pointer): Pointer?
}

@Suppress("FunctionName")
private interface WindowsPackageIdentity : StdCallLibrary {
    fun GetCurrentPackageFamilyName(packageFamilyNameLength: IntByReference, packageFamilyName: CharArray?): Int
}

private const val ErrorInsufficientBuffer = 122
