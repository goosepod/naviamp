package app.naviamp.desktop.platform

import app.naviamp.ui.NaviampInstallPlatform
import app.naviamp.ui.NaviampInstallSignals
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class DesktopInstallHostTest {
    private val missing = File("does-not-exist/.flatpak-info")

    private fun host(
        osName: String,
        environment: Map<String, String> = emptyMap(),
        javaHome: File? = null,
        flatpakInfo: File = missing,
        windowsPackageFamilyName: () -> String? = { error("not Windows") },
    ) = DesktopInstallHost(osName, environment::get, javaHome, flatpakInfo, windowsPackageFamilyName)

    @Test
    fun windowsReportsThePackageIdentityOfTheProcess() {
        assertEquals(
            NaviampInstallSignals(NaviampInstallPlatform.Windows, windowsPackageFamilyName = "Goosepod.Naviamp_abc"),
            host("Windows 11", windowsPackageFamilyName = { "Goosepod.Naviamp_abc" }).installSignals(),
        )
        assertEquals(
            NaviampInstallSignals(NaviampInstallPlatform.Windows),
            host("Windows 11", windowsPackageFamilyName = { null }).installSignals(),
        )
        assertEquals(
            NaviampInstallSignals(NaviampInstallPlatform.Windows),
            host("Windows 11", windowsPackageFamilyName = { error("kernel32 unavailable") }).installSignals(),
        )
    }

    @Test
    fun linuxReportsTheFlatpakSandbox() {
        assertEquals(
            NaviampInstallSignals(NaviampInstallPlatform.Linux, flatpakApplicationId = "io.github.goosepod.Naviamp"),
            host("Linux", mapOf("FLATPAK_ID" to "io.github.goosepod.Naviamp")).installSignals(),
        )
        val info = Files.createTempFile("flatpak-info", null).toFile().apply {
            deleteOnExit()
            writeText("[Application]\nname=io.github.goosepod.Naviamp\nruntime=runtime/org.freedesktop.Platform/x86_64/25.08\n")
        }
        assertEquals(
            NaviampInstallSignals(NaviampInstallPlatform.Linux, flatpakApplicationId = "io.github.goosepod.Naviamp"),
            host("Linux", flatpakInfo = info).installSignals(),
        )
        assertEquals(NaviampInstallSignals(NaviampInstallPlatform.Linux), host("Linux").installSignals())
    }

    @Test
    fun macReportsTheStoreReceiptOfItsBundle() {
        val root = Files.createTempDirectory("install-host").toFile().apply { deleteOnExit() }
        fun bundle(name: String, receipt: String?): File {
            val contents = File(root, "$name.app/Contents")
            val home = File(contents, "runtime/Contents/Home").apply { mkdirs() }
            receipt?.let { File(contents, "_MASReceipt").apply { mkdirs() }.resolve(it).writeText("receipt") }
            return home
        }
        assertEquals(
            NaviampInstallSignals(NaviampInstallPlatform.MacOs, storeReceiptName = "receipt"),
            host("Mac OS X", javaHome = bundle("Store", "receipt")).installSignals(),
        )
        assertEquals(
            NaviampInstallSignals(NaviampInstallPlatform.MacOs, storeReceiptName = "sandboxReceipt"),
            host("Mac OS X", javaHome = bundle("Beta", "sandboxReceipt")).installSignals(),
        )
        assertEquals(
            NaviampInstallSignals(NaviampInstallPlatform.MacOs),
            host("Mac OS X", javaHome = bundle("Direct", null)).installSignals(),
        )
        assertEquals(NaviampInstallSignals(NaviampInstallPlatform.MacOs), host("Mac OS X").installSignals())
        assertEquals(
            NaviampInstallSignals(NaviampInstallPlatform.MacOs),
            host("Mac OS X", javaHome = File(root, "jdk/Contents/Home")).installSignals(),
        )
    }

    @Test
    fun anUnrecognizedSystemReportsNothing() {
        assertEquals(NaviampInstallSignals(), host("FreeBSD").installSignals())
    }

    @Test
    fun thisMachineAnswersWithoutFailing() {
        // Exercises the real operating-system calls; a development run is never a store package.
        val signals = DesktopInstallHost().installSignals()
        if (signals.platform == NaviampInstallPlatform.Windows) assertEquals(null, signals.windowsPackageFamilyName)
    }
}
