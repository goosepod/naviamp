import org.gradle.process.ExecOperations
import javax.inject.Inject
import java.nio.file.Files
import org.gradle.api.tasks.Sync
import org.gradle.api.tasks.JavaExec
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.bundling.Zip
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kover)
}

abstract class DesktopPackagingProcess {
    @get:Inject abstract val operations: ExecOperations
}
val desktopPackagingProcess = objects.newInstance<DesktopPackagingProcess>()

val naviampVersionName = rootProject.file("VERSION").readText().trim()
val naviampVersionCode = rootProject.file("VERSION_CODE").readText().trim().toInt()
val naviampNativePackageVersion = nativeDistributionPackageVersion(naviampVersionName)
val naviampWindowsPackageVersion = windowsDistributionPackageVersion(naviampVersionName, naviampVersionCode)
val naviampLinuxPackageVersion = linuxDistributionPackageVersion(naviampVersionName)
val desktopExecutableDescription = "Naviamp"
// CVE-2026-114938 is fixed in the OpenJDK 21.0.13.1 security update.
val minimumDesktopPackagingJdk = Runtime.Version.parse("21.0.13.1+2")
val verifyDesktopReleaseJdk by tasks.registering {
    group = "verification"
    description = "Verifies the Windows and Linux release packaging JDK."
    doLast {
        val version = Runtime.version()
        check(version.feature() == 21 && version.pre().isEmpty() &&
            version.compareToIgnoreOptional(minimumDesktopPackagingJdk) >= 0
        ) {
            "Windows and Linux release packaging requires patched Java 21 " +
                "($minimumDesktopPackagingJdk or later). Active JDK: $version."
        }
    }
}
// Skiko backend initialization is native to the Windows JVM host, including transparent HWNDs.
val windowsSkikoRenderApi = providers.gradleProperty("naviamp.windows.skiko.renderApi")
    .orElse("OPENGL").map(String::trim)
val windowsPopupRenderApi = providers.gradleProperty("naviamp.windows.popupRenderApi")
    .orElse(providers.provider {
        if (providers.gradleProperty("naviamp.windows.skiko.renderApi").isPresent) "" else "SOFTWARE_FAST"
    }).map(String::trim)
val macOsFullscreenJvmArgs = listOf(
    "--add-exports=java.desktop/com.apple.eawt=ALL-UNNAMED",
    "--add-exports=java.desktop/sun.awt=ALL-UNNAMED",
    "--add-exports=java.desktop/sun.lwawt=ALL-UNNAMED",
)
val desktopNativePlatform = providers.gradleProperty("naviamp.bass.platform")
    .orElse(providers.provider(::desktopNativePlatformId))
val generatedDesktopNativeAppResources =
    rootProject.layout.projectDirectory.dir("platforms/desktop/build/generated/desktopNativeAppResources")
val desktopPackagedAppName = desktopNativePlatform.map { platform ->
    if (platform.startsWith("macos-")) "Naviamp.app" else "Naviamp"
}
val desktopPackagedAppDir = desktopPackagedAppName.flatMap { appName ->
    layout.buildDirectory.dir("compose/binaries/main/app/$appName")
}
val desktopReleasePackagedAppDir = desktopPackagedAppName.flatMap { appName ->
    layout.buildDirectory.dir("compose/binaries/main-release/app/$appName")
}
val desktopLocalTestAppDir = desktopPackagedAppName.flatMap { appName ->
    rootProject.layout.buildDirectory.dir("local-test/$appName")
}
val desktopReleaseAppDir = desktopPackagedAppName.flatMap { appName ->
    rootProject.layout.buildDirectory.dir("release/$appName")
}
val desktopReleaseArtifactsDir = layout.buildDirectory.dir("release-artifacts")
// Linux app images start through packaging/linux/Naviamp, which runs this native launcher.
val linuxJvmLauncherName = "Naviamp-jvm"
val linuxUtf8LauncherScript = rootProject.file("packaging/linux/Naviamp")
val linuxUtf8LocaleLibrary = rootProject.file("packaging/linux/naviamp-utf8-locale.sh")
val desktopDevelopmentDataProfileJvmOption = "-Dnaviamp.developmentDataProfile=true"
val macSigningIdentity = providers.gradleProperty("naviamp.macos.signingIdentity")
    .map(String::trim).orElse("-")
val macLocalNetworkPackagingInputs = files(
    rootProject.file("scripts/configure-macos-local-network.py"),
    rootProject.file("core/domain/src/commonMain/kotlin/app/naviamp/domain/connect/NaviampConnectProtocol.kt"),
    rootProject.file("core/app/src/commonMain/kotlin/app/naviamp/app/NaviampCastDiscoveryController.kt"),
    rootProject.fileTree("core/ui/src/commonMain/composeResources") { include("values*/strings.xml") },
)
// Per-user packages use a distinct upgrade family so Windows never tries to remove a legacy
// machine-wide installation (and request elevation) while installing the current-user package.
val windowsInstallerUpgradeUuid = "75051da2-0b4b-4f67-81d9-56d2e36a6437"
// Must match WindowsLocalDataDirectoryName in DesktopCoreSettingsValueStore.kt. The installer deletes its
// own %LOCALAPPDATA%\Naviamp folder on uninstall and upgrade, so local data lives in this one instead.
val windowsLocalDataDirectoryName = "Naviamp Data"
val windowsInstallerResourcesDir = layout.buildDirectory.dir("windows-installer-resources")
val windowsInstallerIcon = rootProject.file("platforms/desktop/src/desktopMain/resources/icons/naviamp.ico")

kotlin {
    jvm("desktop") {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    sourceSets {
        val desktopMain by getting {
            dependencies {
                implementation(project(":core:bootstrap"))
                implementation(project(":core:presentation"))
                implementation(project(":core:ui"))
                implementation(project(":platforms:desktop"))
                implementation(compose.runtime)
                implementation(compose.ui)
                implementation(compose.desktop.currentOs)
                implementation(libs.compose.material3)
                implementation(libs.kotlinx.coroutines.core)
            }
        }
        val desktopTest by getting {
            dependencies {
                implementation(project(":core:testkit"))
                implementation(libs.kotlin.test)
                implementation(libs.kotlinx.coroutines.test)
            }
        }
    }
}

composeCompiler {
    includeSourceInformation = false
    includeTraceMarkers = false
}

compose.desktop {
    application {
        mainClass = "app.naviamp.desktop.MainKt"
        jvmArgs += listOf(
            "-Dcompose.application.name=Naviamp",
            "-Dapple.awt.application.name=Naviamp",
            "-Dsun.awt.application.name=Naviamp",
            "-Xms64m",
            // Track transitions briefly overlap streaming/prefetch TLS buffers, artwork decoding,
            // and sidecar work. The retained heap remains small, but the old 320 MB ceiling could
            // trap G1 in allocation-failure collections before those temporary buffers unwound.
            "-Xmx512m",
            "-XX:SoftMaxHeapSize=320m",
            "-XX:G1PeriodicGCInterval=30000",
        )
        when {
            desktopNativePlatform.get().startsWith("windows-") -> {
                // Keep the primary surface hardware-initialized. The native adapter selects the
                // popup default after primary construction and before any popup constructor.
                // Late per-layer renderer switches do not repair native initialization.
                val renderApi = windowsSkikoRenderApi.get()
                if (renderApi.isNotBlank() && !renderApi.equals("DEFAULT", ignoreCase = true)) {
                    jvmArgs += "-Dskiko.renderApi=$renderApi"
                }
                val popupRenderApi = windowsPopupRenderApi.get()
                if (popupRenderApi.isNotBlank() && !popupRenderApi.equals("DEFAULT", ignoreCase = true)) {
                    jvmArgs += "-Dnaviamp.desktop.popupRenderApi=$popupRenderApi"
                }
                jvmArgs += "-Dnaviamp.visualizer.windowsOpenGl=true"
            }
            desktopNativePlatform.get().startsWith("macos-") -> {
                // Apple's fullscreen completion callbacks live in the java.desktop Apple API package.
                jvmArgs += macOsFullscreenJvmArgs
                jvmArgs += "-Dskiko.renderApi=METAL"
                jvmArgs += "-Dnaviamp.visualizer.macosMetal=true"
                jvmArgs += "-Xdock:icon=\$APPDIR/resources/icons/naviamp.png"
            }
            desktopNativePlatform.get().startsWith("linux-") -> {
                // Pin file contents to UTF-8 explicitly. File names follow the process locale
                // instead: Java ignores -Dsun.jnu.encoding, so packaging/linux/Naviamp selects a
                // UTF-8 LC_CTYPE before the JVM starts.
                jvmArgs += "-Dfile.encoding=UTF-8"
            }
        }

        buildTypes {
            release {
                proguard {
                    isEnabled.set(false)
                }
            }
        }

        nativeDistributions {
            packageName = "Naviamp"
            packageVersion = naviampNativePackageVersion
            // jpackage maps this value to the Windows executable's FileDescription, which is
            // what Task Manager displays as the application name.
            description = desktopExecutableDescription
            vendor = "Naviamp"
            copyright = "Copyright 2026 Naviamp contributors"
            licenseFile.set(rootProject.file("LICENSE"))
            appResourcesRootDir.set(generatedDesktopNativeAppResources)
            modules("java.net.http", "java.sql", "jdk.httpserver", "jdk.localedata")
            if (desktopNativePlatform.get().startsWith("linux-")) {
                // dbus-java obtains the Unix user ID through com.sun.security.auth.module.UnixSystem.
                modules("jdk.security.auth")
                // Linux's Java ATK wrapper subscribes to JVM management notifications.
                modules("java.management")
            }
            if (desktopNativePlatform.get().startsWith("windows-")) {
                // Compose exposes Windows screen-reader semantics through Java Access Bridge.
                modules("jdk.accessibility")
            }
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Exe, TargetFormat.Deb, TargetFormat.Rpm)

            windows {
                iconFile.set(windowsInstallerIcon)
                upgradeUuid = windowsInstallerUpgradeUuid
                msiPackageVersion = naviampWindowsPackageVersion
                exePackageVersion = naviampWindowsPackageVersion
                perUserInstall = true
                menu = true
                menuGroup = "Naviamp"
            }
            macOS {
                iconFile.set(rootProject.file("platforms/desktop/src/desktopMain/resources/icons/naviamp.icns"))
            }
            linux {
                iconFile.set(rootProject.file("platforms/desktop/src/desktopMain/resources/icons/naviamp.png"))
                packageName = "naviamp"
                packageVersion = naviampLinuxPackageVersion
                debPackageVersion = naviampLinuxPackageVersion
                rpmPackageVersion = naviampLinuxPackageVersion
                appRelease = "1"
                shortcut = true
                debMaintainer = "Naviamp Maintainers"
                menuGroup = "AudioVideo"
                appCategory = "AudioVideo"
                rpmLicenseType = "MIT"
            }
        }
    }
}

tasks.withType<JavaExec>().configureEach {
    if (name == "run" || name == "desktopRun") {
        jvmArgs(desktopDevelopmentDataProfileJvmOption)
    }
}

tasks.withType<AbstractJPackageTask>().configureEach {
    when (targetFormat) {
        TargetFormat.Deb -> freeArgs.addAll(
            "--linux-package-deps",
            "libsecret-tools,gnome-keyring",
        )
        TargetFormat.Rpm -> freeArgs.addAll(
            "--linux-package-deps",
            "libsecret,gnome-keyring",
        )
        else -> Unit
    }
    if (targetFormat == TargetFormat.Deb || targetFormat == TargetFormat.Rpm) {
        // Package the finished app image, including its UTF-8 launcher. Without an app image,
        // Compose has jpackage rebuild one from the jars and ships its stock native launcher.
        val release = name.contains("Release")
        dependsOn(if (release) "createReleaseDistributable" else "createDistributable")
        appImage.set(if (release) desktopReleasePackagedAppDir else desktopPackagedAppDir)
    }
}

tasks.matching {
    it.name in setOf(
        "run",
        "prepareAppResources",
        "createDistributable",
        "createReleaseDistributable",
        "packageDistributionForCurrentOS",
        "packageReleaseDistributionForCurrentOS",
    )
}.configureEach {
    dependsOn(":platforms:desktop:verifyDesktopNativeInputs")
    dependsOn(":platforms:desktop:prepareDesktopNativeAppResources")
}

tasks.matching {
    it.name in setOf(
        "createDistributable",
        "createReleaseDistributable",
        "packageDistributionForCurrentOS",
        "packageReleaseDistributionForCurrentOS",
    )
}.configureEach {
    val releaseArtifact = name.contains("Release")
    if (releaseArtifact && desktopNativePlatform.get() in setOf("windows-x64", "linux-x64")) {
        dependsOn(verifyDesktopReleaseJdk)
    }
    doLast {
        val appDirectory = if (releaseArtifact) {
            desktopReleasePackagedAppDir.get().asFile
        } else {
            desktopPackagedAppDir.get().asFile
        }
        syncDesktopNativeAppResources(appDirectory)
        markDesktopVisualizerMetalExecutable(appDirectory)
        installLinuxUtf8Launcher(appDirectory)
        patchMacAppBundleVersion(appDirectory)
        configureDesktopDataProfile(appDirectory, releaseArtifact)
        sealMacAppBundle(appDirectory)
    }
    inputs.files(macLocalNetworkPackagingInputs)
    inputs.files(linuxUtf8LauncherScript, linuxUtf8LocaleLibrary)
    inputs.property("naviampMacSigningIdentity", macSigningIdentity)
}

val verifyDesktopReleaseRuntime by tasks.registering {
    group = "verification"
    description = "Verifies the Java runtime bundled in the Windows or Linux release app image."
    dependsOn("createReleaseDistributable")
    doLast {
        val platform = desktopNativePlatform.get()
        val runtimePath = when (platform) {
            "windows-x64" -> "runtime/release"
            "linux-x64" -> "lib/runtime/release"
            else -> return@doLast
        }
        // jlink's release file records the version number without the build suffix.
        val activeVersion = Runtime.version()
        val runtimeRelease = desktopReleasePackagedAppDir.get().file(runtimePath).asFile
        val javaVersion = runtimeRelease.useLines { lines ->
            lines.first { it.startsWith("JAVA_VERSION=") }.substringAfter('=').trim('"')
        }
        check(Runtime.Version.parse(javaVersion).version() == activeVersion.version()) {
            "Bundled Java $javaVersion differs from the verified packaging JDK $activeVersion."
        }
        logger.lifecycle("Verified bundled Java $javaVersion for $platform.")
    }
}

fun Zip.packageDesktopApp(
    archiveNameSuffix: String,
    release: Boolean = false,
) {
    group = "distribution"
    dependsOn(if (release) "verifyDesktopReleaseRuntime" else "verifyDesktopDistributable")
    archiveFileName.set(
        desktopNativePlatform.map { platform -> "Naviamp-$naviampVersionName-$platform-$archiveNameSuffix.zip" },
    )
    destinationDirectory.set(layout.buildDirectory.dir("compose/distributions"))
    val appDirectory = if (release) desktopReleasePackagedAppDir else desktopPackagedAppDir
    // Gradle 9 archives normalize permissions to 0644 unless told otherwise, which strips the
    // launcher, jspawnhelper and native-library execute bits from the Linux and macOS zips.
    useFileSystemPermissions()
    from(appDirectory) {
        into(desktopPackagedAppName)
    }
    val platform = desktopNativePlatform
    val appName = desktopPackagedAppName
    doLast {
        if (platform.get().startsWith("windows-")) return@doLast
        val source = appDirectory.get().asFile
        val executables = source.walkTopDown()
            .filter { it.isFile && !Files.isSymbolicLink(it.toPath()) && it.canExecute() }
            .map { "${appName.get()}/${it.relativeTo(source).invariantSeparatorsPath}" }
            .toList()
        check(executables.isNotEmpty()) { "Desktop app image ${source.absolutePath} contains no executable files." }
        val modes = zipUnixModes(archiveFile.get().asFile)
        val ownerExecute = 0b001_000_000
        val lost = executables.filter { ((modes[it] ?: 0) and ownerExecute) == 0 }
        check(lost.isEmpty()) {
            "Desktop zip lost the execute permission on ${lost.size} file(s): ${lost.take(10).joinToString()}"
        }
        logger.lifecycle("Verified execute permissions on ${executables.size} file(s) in ${archiveFileName.get()}.")
    }
}

/** Unix permission bits recorded in a zip's central directory, keyed by entry name. */
fun zipUnixModes(file: File): Map<String, Int> {
    val bytes = file.readBytes()
    fun u16(at: Int) = (bytes[at].toInt() and 0xff) or ((bytes[at + 1].toInt() and 0xff) shl 8)
    fun u32(at: Int) = u16(at).toLong() or (u16(at + 2).toLong() shl 16)
    val end = (bytes.size - 22 downTo maxOf(0, bytes.size - 65_557)).first { u32(it) == 0x06054b50L }
    check(u16(end + 10) != 0xffff && u32(end + 16) != 0xffffffffL) { "Zip64 archives are not supported: $file" }
    var at = u32(end + 16).toInt()
    return buildMap {
        repeat(u16(end + 10)) {
            check(u32(at) == 0x02014b50L) { "Corrupt zip central directory in $file" }
            val nameLength = u16(at + 28)
            put(bytes.decodeToString(at + 46, at + 46 + nameLength), ((u32(at + 38) ushr 16).toInt()) and 0xfff)
            at += 46 + nameLength + u16(at + 30) + u16(at + 32)
        }
    }
}

tasks.register("verifyDesktopPackagingInputs") {
    group = "verification"
    description = "Verifies Desktop icons and platform-native packaging inputs."
    dependsOn(":platforms:desktop:verifyDesktopNativeInputs")

    doLast {
        val icons = listOf(
            rootProject.file("platforms/desktop/src/desktopMain/resources/icons/naviamp.icns"),
            rootProject.file("platforms/desktop/src/desktopMain/resources/icons/naviamp.ico"),
            rootProject.file("platforms/desktop/src/desktopMain/resources/icons/naviamp.png"),
        )
        check(icons.all { it.isFile && it.length() > 0L }) {
            "Desktop packaging icons are missing: ${icons.filterNot { it.isFile && it.length() > 0L }.joinToString()}"
        }
    }
}

tasks.register("verifyReleaseVersionMetadata") {
    group = "verification"
    description = "Verifies prerelease package versions remain installable and release filenames remain descriptive."
    doLast {
        check(windowsDistributionPackageVersion("v2.0.0-alpha.3", 38) == "2.0.38")
        check(windowsDistributionPackageVersion("v2.0.0-beta.1", 40) == "2.0.40")
        check(windowsDistributionPackageVersion("v2.0.0-beta.2", 41) == "2.0.41")
        check(windowsDistributionPackageVersion("v2.0.0", 42) == "2.0.42")
        check(linuxDistributionPackageVersion("v2.0.0-beta.1") == "2.0.0~beta.1")
        check(linuxDistributionPackageVersion("v2.0.0-beta.2") == "2.0.0~beta.2")
        check(nativeDistributionPackageVersion("v2.0.0-beta.1") == "2.0.0")
        check(desktopExecutableDescription == "Naviamp")
        val launchEnabledWindowsTemplate = windowsMainWxsWithOptionalLaunch("<UIRef Id=\"JpUI\"/>")
        check(launchEnabledWindowsTemplate.contains("WIXUI_EXITDIALOGOPTIONALCHECKBOXTEXT"))
        check(launchEnabledWindowsTemplate.contains("Value=\"LaunchNaviamp\""))
        check(launchEnabledWindowsTemplate.contains("[INSTALLDIR]Naviamp.exe"))
        val rescueWindowsTemplate = windowsMainWxsWithLocalDataRescue(
            "<InstallExecuteSequence>\n$windowsRemoveExistingProductsElement",
        )
        check(rescueWindowsTemplate.contains("Before=\"RemoveExistingProducts\">NOT Installed<"))
        check(rescueWindowsTemplate.contains("[LocalAppDataFolder]$windowsLocalDataDirectoryName&quot; device-identity.json"))
        check(rescueWindowsTemplate.endsWith(windowsRemoveExistingProductsElement))
        check(
            rootProject.file(
                "platforms/desktop/src/desktopMain/kotlin/app/naviamp/desktop/settings/DesktopCoreSettingsValueStore.kt",
            ).readText().contains("WindowsLocalDataDirectoryName = \"$windowsLocalDataDirectoryName\""),
        ) { "The Windows installer and the application must use the same local data folder." }
        check("Naviamp-$naviampVersionName-${desktopNativePlatform.get()}.msi".contains(naviampVersionName))
        if (desktopNativePlatform.get().startsWith("linux-")) {
            val packageDependencies = tasks.withType<AbstractJPackageTask>()
                .associate { it.targetFormat to it.freeArgs.get() }
            check(packageDependencies[TargetFormat.Deb].orEmpty().contains("libsecret-tools,gnome-keyring"))
            check(packageDependencies[TargetFormat.Rpm].orEmpty().contains("libsecret,gnome-keyring"))
        }
        logger.lifecycle(
            "Release version metadata: semantic=$naviampVersionName windows=$naviampWindowsPackageVersion " +
                "native=$naviampNativePackageVersion linux=$naviampLinuxPackageVersion",
        )
    }
}

tasks.register("verifyDesktopDistributable") {
    group = "verification"
    description = "Verifies that the Desktop app image contains every required native playback resource."
    dependsOn("verifyDesktopPackagingInputs")
    dependsOn("createDistributable")

    doLast {
        val appDirectory = desktopPackagedAppDir.get().asFile
        syncDesktopNativeAppResources(appDirectory)
        markDesktopVisualizerMetalExecutable(appDirectory)
        val platform = desktopNativePlatform.get()
        val castRuntimeRelease = appDirectory.resolve(when {
            platform.startsWith("macos-") -> "Contents/runtime/Contents/Home/release"
            platform.startsWith("linux-") -> "lib/runtime/release"
            else -> "runtime/release"
        })
        val castRuntimeModules = castRuntimeRelease.readLines().first { it.startsWith("MODULES=") }
            .removePrefix("MODULES=").trim('"').split(' ')
        check("jdk.httpserver" in castRuntimeModules) {
            "Desktop runtime is missing jdk.httpserver, required for Cast media serving."
        }
        check("jdk.localedata" in castRuntimeModules) {
            "Desktop runtime is missing jdk.localedata, required for system-locale date and time formatting."
        }
        if (platform.startsWith("linux-")) {
            val runtimeRelease = appDirectory.resolve("lib/runtime/release")
            val runtimeModules = runtimeRelease.readLines().first { it.startsWith("MODULES=") }
                .removePrefix("MODULES=").trim('"').split(' ')
            check("jdk.security.auth" in runtimeModules) {
                "Linux runtime is missing jdk.security.auth, required for D-Bus Unix session authentication."
            }
            val entryPoint = appDirectory.resolve("bin/Naviamp")
            check(entryPoint.canExecute() && entryPoint.readText() == linuxUtf8LauncherScript.readText()) {
                "Linux app image does not start through the UTF-8 locale launcher."
            }
            check(appDirectory.resolve("lib/${linuxUtf8LocaleLibrary.name}").readText() == linuxUtf8LocaleLibrary.readText()) {
                "Linux app image is missing the UTF-8 locale library."
            }
            check(appDirectory.resolve("bin/$linuxJvmLauncherName").canExecute() &&
                appDirectory.resolve("lib/app/$linuxJvmLauncherName.cfg").isFile
            ) {
                "Linux app image is missing the native jpackage launcher or its configuration."
            }
        }
        val bassResourcesDirectory = desktopPackagedResourcesDir(platform, appDirectory).resolve("playback/bass/$platform")
        val requiredLibraries = buildList {
            add(desktopLibraryName("bass", platform))
            add(desktopLibraryName("bassmix", platform))
            if (platform.startsWith("windows-")) add(desktopLibraryName("bass_fx", platform))
            add(desktopLibraryName("bassflac", platform))
            add(desktopLibraryName("bassopus", platform))
            add(desktopLibraryName("naviamp_bass", platform))
            if (platform.startsWith("macos-")) add(desktopLibraryName("naviamp_visualizer_metal", platform))
            if (platform.startsWith("windows-")) add(desktopLibraryName("naviamp_visualizer_opengl", platform))
        }
        val missing = requiredLibraries.filterNot { bassResourcesDirectory.resolve(it).isFile }
        check(missing.isEmpty()) {
            "Desktop package is missing native playback resources in ${bassResourcesDirectory.absolutePath}: ${missing.joinToString()}"
        }
        if (platform.startsWith("windows-")) {
            val launcherConfig = appDirectory.resolve("app/Naviamp.cfg").readText()
            val expectedRenderer = windowsSkikoRenderApi.get()
            if (expectedRenderer.isNotBlank() && !expectedRenderer.equals("DEFAULT", ignoreCase = true)) {
                check(launcherConfig.lineSequence().any { it == "java-options=-Dskiko.renderApi=$expectedRenderer" }) {
                    "Windows launcher does not select the configured Skiko renderer before surface creation."
                }
            }
            val expectedPopup = windowsPopupRenderApi.get()
            if (expectedPopup.isNotBlank() && !expectedPopup.equals("DEFAULT", ignoreCase = true)) {
                check(launcherConfig.lineSequence().any { it == "java-options=-Dnaviamp.desktop.popupRenderApi=$expectedPopup" }) {
                    "Windows launcher does not configure the future popup renderer."
                }
            }
            check(launcherConfig.contains("java-options=-Dnaviamp.visualizer.windowsOpenGl=true")) {
                "Windows launcher does not enable the native visualizer backend."
            }
        }
        if (platform.startsWith("macos-")) {
            val applicationIcon = desktopPackagedResourcesDir(platform, appDirectory)
                .resolve("icons/naviamp.png")
            check(applicationIcon.isFile && applicationIcon.length() > 0L) {
                "Desktop package is missing its macOS JVM application icon: ${applicationIcon.absolutePath}"
            }
            val launcherConfig = appDirectory.resolve("Contents/app/Naviamp.cfg")
            check(launcherConfig.readText().contains("-Xdock:icon=\$APPDIR/resources/icons/naviamp.png")) {
                "Desktop package does not configure the macOS JVM application icon."
            }
            val visualizer = bassResourcesDirectory.resolve(desktopLibraryName("naviamp_visualizer_metal", platform))
            check(visualizer.canExecute()) {
                "Desktop package Metal visualizer library is not executable: ${visualizer.absolutePath}"
            }
            configureMacLocalNetworkPrivacy(appDirectory, checkOnly = true)
            sealMacAppBundle(appDirectory)
            verifyMacAppBundleSeal(appDirectory)
        }
    }
}

tasks.register<Zip>("packageLocalDistributable") {
    description = "Builds and zips the local packaged Desktop app image."
    packageDesktopApp("local")
}

tasks.register<Zip>("packageReleaseDistributable") {
    description = "Builds and zips the release Desktop app image."
    packageDesktopApp("release", release = true)
}

fun registerWindowsInstaller(format: String) = tasks.register("packageReleaseWindows${format.uppercase()}") {
    group = "distribution"
    description = "Builds the per-user Windows ${format.uppercase()} installer with an optional post-install launch."
    dependsOn(verifyDesktopReleaseRuntime)

    val outputDirectory = layout.buildDirectory.dir("compose/binaries/main-release/$format")
    val outputFile = outputDirectory.map { it.file("Naviamp-$naviampWindowsPackageVersion.$format") }
    inputs.dir(desktopReleasePackagedAppDir)
    inputs.file(rootProject.file("LICENSE"))
    inputs.file(windowsInstallerIcon)
    outputs.file(outputFile)

    doLast {
        check(System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) {
            "Windows installers must be built on Windows."
        }

        val javaHome = File(System.getProperty("java.home"))
        val jmodTool = javaHome.resolve("bin/jmod.exe")
        val jpackageTool = javaHome.resolve("bin/jpackage.exe")
        val jpackageModule = javaHome.resolve("jmods/jdk.jpackage.jmod")
        check(jmodTool.isFile && jpackageTool.isFile && jpackageModule.isFile) {
            "The active JDK must include jmod, jpackage, and jdk.jpackage.jmod."
        }

        val resourcesDirectory = windowsInstallerResourcesDir.get().asFile.resolve(format)
        val extractedJmodDirectory = resourcesDirectory.resolve("jmod")
        delete(resourcesDirectory)
        resourcesDirectory.mkdirs()
        desktopPackagingProcess.operations.exec {
            commandLine(
                jmodTool.absolutePath,
                "extract",
                "--dir",
                extractedJmodDirectory.absolutePath,
                jpackageModule.absolutePath,
            )
        }.assertNormalExitValue()

        val defaultMainWxs = extractedJmodDirectory
            .resolve("classes/jdk/jpackage/internal/resources/main.wxs")
        check(defaultMainWxs.isFile) {
            "The active JDK does not contain the expected Windows jpackage main.wxs template."
        }
        resourcesDirectory.resolve("main.wxs").writeText(
            windowsMainWxsWithLocalDataRescue(windowsMainWxsWithOptionalLaunch(defaultMainWxs.readText())),
        )

        val destination = outputDirectory.get().asFile
        delete(destination)
        destination.mkdirs()
        desktopPackagingProcess.operations.exec {
            commandLine(
                jpackageTool.absolutePath,
                "--type", format,
                "--name", "Naviamp",
                "--app-version", naviampWindowsPackageVersion,
                "--app-image", desktopReleasePackagedAppDir.get().asFile.absolutePath,
                "--dest", destination.absolutePath,
                "--description", desktopExecutableDescription,
                "--vendor", "Naviamp",
                "--copyright", "Copyright 2026 Naviamp contributors",
                "--license-file", rootProject.file("LICENSE").absolutePath,
                "--icon", windowsInstallerIcon.absolutePath,
                "--resource-dir", resourcesDirectory.absolutePath,
                "--win-per-user-install",
                "--win-menu",
                "--win-menu-group", "Naviamp",
                "--win-upgrade-uuid", windowsInstallerUpgradeUuid,
            )
        }.assertNormalExitValue()
        check(outputFile.get().asFile.isFile) {
            "Windows ${format.uppercase()} installer was not produced: ${outputFile.get().asFile.absolutePath}"
        }
    }
}

val packageReleaseWindowsMsi = registerWindowsInstaller("msi")
val packageReleaseWindowsExe = registerWindowsInstaller("exe")

tasks.register("packageReleaseWindowsInstallers") {
    group = "distribution"
    description = "Builds the per-user Windows MSI and EXE installers."
    dependsOn(packageReleaseWindowsMsi, packageReleaseWindowsExe)
}

tasks.register("stageReleaseArtifacts") {
    group = "distribution"
    description = "Builds and stages release packages with the complete semantic version in every filename."
    dependsOn("packageReleaseDistributable")
    dependsOn(
        if (desktopNativePlatform.get().startsWith("windows-")) {
            "packageReleaseWindowsInstallers"
        } else {
            "packageReleaseDistributionForCurrentOS"
        },
    )
    outputs.dir(desktopReleaseArtifactsDir)

    doLast {
        val platform = desktopNativePlatform.get()
        val destination = desktopReleaseArtifactsDir.get().asFile
        delete(destination)
        destination.mkdirs()

        val zip = layout.buildDirectory
            .file("compose/distributions/Naviamp-$naviampVersionName-$platform-release.zip")
            .get()
            .asFile
        check(zip.isFile) { "Versioned Desktop release zip was not produced: ${zip.absolutePath}" }
        copy { from(zip); into(destination) }

        val extensions = when {
            platform.startsWith("windows-") -> listOf("msi", "exe")
            platform.startsWith("macos-") -> listOf("dmg")
            platform.startsWith("linux-") -> listOf("deb", "rpm")
            else -> error("Unsupported Desktop release platform: $platform")
        }
        val binaries = layout.buildDirectory.dir("compose/binaries").get().asFile
        extensions.forEach { extension ->
            val source = binaries.walkTopDown()
                .filter { it.isFile && it.extension.equals(extension, ignoreCase = true) }
                .maxByOrNull(File::lastModified)
                ?: error("Desktop .$extension release package was not produced under ${binaries.absolutePath}")
            copy {
                from(source)
                into(destination)
                rename { "Naviamp-$naviampVersionName-$platform.$extension" }
            }
        }
    }
}

tasks.register<Sync>("stageLocalTestApp") {
    group = "distribution"
    description = "Builds and stages the local Desktop app under build/local-test."
    dependsOn("verifyDesktopDistributable")
    from(desktopPackagedAppDir)
    into(desktopLocalTestAppDir)
    doFirst {
        delete(desktopLocalTestAppDir)
    }
    doLast {
        refreshMacAppBundleModificationTime(desktopLocalTestAppDir.get().asFile)
    }
}

tasks.register<Sync>("stageReleaseApp") {
    group = "distribution"
    description = "Builds and stages the release Desktop app under build/release."
    dependsOn("verifyDesktopDistributable")
    from(desktopPackagedAppDir)
    into(desktopReleaseAppDir)
    doFirst {
        delete(desktopReleaseAppDir)
    }
    doLast {
        refreshMacAppBundleModificationTime(desktopReleaseAppDir.get().asFile)
    }
}

fun syncDesktopNativeAppResources(appDirectory: File) {
    val platform = desktopNativePlatform.get()
    val sourceDirectory = generatedDesktopNativeAppResources.dir(platform).asFile
    if (!sourceDirectory.isDirectory) return
    val resourcesDirectory = desktopPackagedResourcesDir(platform, appDirectory)
    staleDesktopPackagedResourcesDirs(platform, appDirectory).forEach { staleDirectory ->
        delete(staleDirectory.resolve("playback/bass/$platform"))
    }
    copy {
        from(sourceDirectory)
        into(resourcesDirectory)
    }
}

fun desktopPackagedResourcesDir(platform: String, appDirectory: File) = when {
    platform.startsWith("macos-") -> appDirectory.resolve("Contents/app/resources")
    platform.startsWith("linux-") -> appDirectory.resolve("lib/app/resources")
    else -> appDirectory.resolve("app/resources")
}

fun staleDesktopPackagedResourcesDirs(platform: String, appDirectory: File) = when {
    platform.startsWith("linux-") -> listOf(appDirectory.resolve("app/resources"))
    else -> emptyList()
}

fun markDesktopVisualizerMetalExecutable(appDirectory: File) {
    val platform = desktopNativePlatform.get()
    if (!platform.startsWith("macos-")) return
    val visualizer = appDirectory
        .resolve("Contents/app/resources/playback/bass/$platform")
        .resolve(desktopLibraryName("naviamp_visualizer_metal", platform))
    if (visualizer.isFile) visualizer.setExecutable(true, false)
}

/**
 * Java takes its file-name charset from the process locale and ignores -Dsun.jnu.encoding, so
 * Linux launches go through a shell entry point that selects a UTF-8 LC_CTYPE first. jpackage's
 * native launcher reads the configuration named after its own executable, so both move together.
 */
fun installLinuxUtf8Launcher(appDirectory: File) {
    if (!desktopNativePlatform.get().startsWith("linux-")) return
    val bin = appDirectory.resolve("bin")
    val entryPoint = bin.resolve("Naviamp")
    val jvmLauncher = bin.resolve(linuxJvmLauncherName)
    val jvmConfig = appDirectory.resolve("lib/app/$linuxJvmLauncherName.cfg")
    if (!jvmLauncher.isFile) {
        val elfMagic = byteArrayOf(0x7f, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte())
        check(entryPoint.isFile && entryPoint.readBytes().copyOf(4).contentEquals(elfMagic)) {
            "Linux app image has no native jpackage launcher at ${entryPoint.absolutePath}."
        }
        check(entryPoint.renameTo(jvmLauncher)) { "Could not move the jpackage launcher to ${jvmLauncher.absolutePath}." }
        val config = appDirectory.resolve("lib/app/Naviamp.cfg")
        check(config.renameTo(jvmConfig)) { "Could not move the launcher configuration to ${jvmConfig.absolutePath}." }
    }
    linuxUtf8LauncherScript.copyTo(entryPoint, overwrite = true)
    check(entryPoint.setExecutable(true, false)) { "Could not mark ${entryPoint.absolutePath} executable." }
    linuxUtf8LocaleLibrary.copyTo(appDirectory.resolve("lib/${linuxUtf8LocaleLibrary.name}"), overwrite = true)
}

fun configureDesktopDataProfile(appDirectory: File, releaseArtifact: Boolean) {
    val platform = desktopNativePlatform.get()
    val launcherConfig = when {
        platform.startsWith("macos-") -> appDirectory.resolve("Contents/app/Naviamp.cfg")
        platform.startsWith("linux-") -> appDirectory.resolve("lib/app/$linuxJvmLauncherName.cfg")
        else -> appDirectory.resolve("app/Naviamp.cfg")
    }
    check(launcherConfig.isFile) {
        "Desktop launcher configuration is missing: ${launcherConfig.absolutePath}"
    }
    val existing = launcherConfig.readText()
    if (releaseArtifact) {
        check(desktopDevelopmentDataProfileJvmOption !in existing) {
            "Release Desktop launcher must not use the development data profile."
        }
    } else if (desktopDevelopmentDataProfileJvmOption !in existing) {
        launcherConfig.appendText("\njava-options=$desktopDevelopmentDataProfileJvmOption\n")
    }
}

fun patchMacAppBundleVersion(appDirectory: File) {
    val platform = desktopNativePlatform.get()
    if (!platform.startsWith("macos-")) return
    val infoPlist = appDirectory.resolve("Contents/Info.plist")
    if (!infoPlist.isFile) return
    infoPlist.writeText(
        infoPlist.readText()
            .replacePlistStringValue("CFBundleShortVersionString", naviampNativePackageVersion)
            .replacePlistStringValue("CFBundleVersion", naviampVersionCode.toString()),
    )
    configureMacLocalNetworkPrivacy(appDirectory)
    configureMacLocalNetworkPrivacy(appDirectory, checkOnly = true)
    refreshMacAppBundleModificationTime(appDirectory)
}

fun configureMacLocalNetworkPrivacy(appDirectory: File, checkOnly: Boolean = false) {
    if (!desktopNativePlatform.get().startsWith("macos-")) return
    desktopPackagingProcess.operations.exec {
        commandLine(buildList {
            add("python3")
            add(rootProject.file("scripts/configure-macos-local-network.py").absolutePath)
            addAll(listOf("--repo", rootProject.projectDir.absolutePath, "--app", appDirectory.absolutePath))
            if (checkOnly) add("--check")
        })
    }.assertNormalExitValue()
}

fun sealMacAppBundle(appDirectory: File) {
    val platform = desktopNativePlatform.get()
    if (!platform.startsWith("macos-")) return
    desktopPackagingProcess.operations.exec {
        commandLine(
            "/usr/bin/codesign",
            "--force",
            "--sign",
            macSigningIdentity.get().also { check(it.isNotEmpty()) { "macOS signing identity cannot be empty." } },
            "--options",
            "runtime",
            "--entitlements",
            rootProject.file("apps/desktop/packaging/macos-entitlements.plist").absolutePath,
            appDirectory.absolutePath,
        )
    }.assertNormalExitValue()
}

fun verifyMacAppBundleSeal(appDirectory: File) {
    desktopPackagingProcess.operations.exec {
        commandLine(
            "/usr/bin/codesign",
            "--verify",
            "--deep",
            "--strict",
            "--verbose=2",
            appDirectory.absolutePath,
        )
    }.assertNormalExitValue()
}

fun refreshMacAppBundleModificationTime(appDirectory: File) {
    if (appDirectory.extension == "app" && appDirectory.isDirectory) {
        check(appDirectory.setLastModified(System.currentTimeMillis())) {
            "Could not refresh macOS app bundle modification time: ${appDirectory.absolutePath}"
        }
    }
}

fun String.replacePlistStringValue(key: String, value: String): String = replace(
    Regex("(<key>${Regex.escape(key)}</key>\\s*<string>)([^<]*)(</string>)"),
) { match -> "${match.groupValues[1]}$value${match.groupValues[3]}" }

fun windowsMainWxsWithOptionalLaunch(defaultMainWxs: String): String {
    val uiReference = "<UIRef Id=\"JpUI\"/>"
    check(defaultMainWxs.contains(uiReference)) {
        "The active JDK's Windows installer template no longer contains the expected JpUI reference."
    }
    return defaultMainWxs.replace(
        uiReference,
        """
        <Property Id="WIXUI_EXITDIALOGOPTIONALCHECKBOXTEXT" Value="Launch Naviamp" />
        <Property Id="WIXUI_EXITDIALOGOPTIONALCHECKBOX" Value="1" />
        <Property Id="WixShellExecTarget" Value="[INSTALLDIR]Naviamp.exe" />
        <CustomAction
          Id="LaunchNaviamp"
          BinaryKey="WixCA"
          DllEntry="WixShellExec"
          Execute="immediate"
          Impersonate="yes" />

        <UIRef Id="JpUI"/>
        <UI>
          <Publish
            Dialog="ExitDialog"
            Control="Finish"
            Event="DoAction"
            Value="LaunchNaviamp">WIXUI_EXITDIALOGOPTIONALCHECKBOX = 1 AND NOT Installed</Publish>
        </UI>
        """.trimIndent(),
    )
}

val windowsRemoveExistingProductsElement = "<RemoveExistingProducts Before=\"CostInitialize\"/>"

/**
 * Copies local data out of the installation folder before the previous version is removed. Releases
 * through v2.14.0 kept it there, and their own uninstall step deletes the whole folder before the new
 * application can run. Existing files are never replaced, and a failure never blocks installation.
 */
fun windowsMainWxsWithLocalDataRescue(mainWxs: String): String {
    check(mainWxs.contains(windowsRemoveExistingProductsElement)) {
        "The active JDK's Windows installer template no longer removes previous versions where expected."
    }
    fun copyCommand(folder: String, files: String) =
        "&quot;[System64Folder]robocopy.exe&quot; &quot;[LocalAppDataFolder]Naviamp$folder&quot; " +
            "&quot;[LocalAppDataFolder]$windowsLocalDataDirectoryName$folder&quot; $files /XC /XN /XO /R:1 /W:1"
    // RemoveExistingProducts runs before CostInitialize, so these are immediate actions using the
    // folder properties Windows Installer sets at startup, not the still-unresolved INSTALLDIR.
    val steps = listOf(
        "Identity" to copyCommand("", "device-identity.json"),
        "Logs" to copyCommand("\\logs", "*"),
    )
    val actions = steps.joinToString("\n") { (name, command) ->
        """
        <CustomAction Id="SetRescue$name" Property="WixQuietExecCmdLine" Value="$command" />
        <CustomAction Id="Rescue$name" BinaryKey="WixCA" DllEntry="WixQuietExec" Execute="immediate" Return="ignore" />
        """.trimIndent()
    }
    val order = steps.flatMap { (name, _) -> listOf("SetRescue$name", "Rescue$name") }
    val sequence = order.mapIndexed { index, action ->
        val before = order.getOrElse(index + 1) { "RemoveExistingProducts" }
        "<Custom Action=\"$action\" Before=\"$before\">NOT Installed</Custom>"
    }.joinToString("\n")
    return mainWxs
        .replace("<InstallExecuteSequence>", "$actions\n<InstallExecuteSequence>")
        .replace(windowsRemoveExistingProductsElement, "$sequence\n$windowsRemoveExistingProductsElement")
}

fun desktopNativePlatformId(): String {
    val os = System.getProperty("os.name").lowercase().let { name ->
        when {
            name.contains("mac") || name.contains("darwin") -> "macos"
            name.contains("win") -> "windows"
            name.contains("linux") -> "linux"
            else -> name.filter(Char::isLetterOrDigit).ifBlank { "unknown" }
        }
    }
    val architecture = System.getProperty("os.arch").lowercase().let { name ->
        when (name) {
            "aarch64", "arm64" -> "arm64"
            "x86_64", "amd64" -> "x64"
            else -> name.filter(Char::isLetterOrDigit).ifBlank { "unknown" }
        }
    }
    return "$os-$architecture"
}

fun desktopLibraryName(stem: String, platform: String): String = when {
    platform.startsWith("windows-") -> "$stem.dll"
    platform.startsWith("macos-") -> "lib$stem.dylib"
    else -> "lib$stem.so"
}

fun nativeDistributionPackageVersion(version: String): String {
    val parts = numericDistributionPackageVersion(version).substringBefore('-').substringBefore('+').split('.')
    require(parts.size == 3) { "VERSION must be major.minor.patch for Desktop packaging, got: $version" }
    val major = parts[0].toInt().takeIf { it > 0 } ?: 1
    return "$major.${parts[1].toInt()}.${parts[2].toInt()}"
}

fun windowsDistributionPackageVersion(version: String, versionCode: Int): String {
    val parts = numericDistributionPackageVersion(version).substringBefore('-').substringBefore('+').split('.')
    require(parts.size == 3) { "VERSION must be major.minor.patch for Windows packaging, got: $version" }
    val major = parts[0].toInt()
    val minor = parts[1].toInt()
    parts[2].toInt()
    require(major in 0..255 && minor in 0..255) {
        "Windows installer major/minor must be between 0 and 255, got: $version"
    }
    require(versionCode in 1..65_535) {
        "VERSION_CODE must be between 1 and 65535 for Windows installers, got: $versionCode"
    }
    return "$major.$minor.$versionCode"
}

fun linuxDistributionPackageVersion(version: String): String =
    numericDistributionPackageVersion(version).substringBefore('+').replace('-', '~')

fun numericDistributionPackageVersion(version: String): String = version.removePrefix("v")

// Native adapter tests exercise Apple's fullscreen listener registration on the host JDK.
tasks.withType<Test>().configureEach {
    if (System.getProperty("os.name").startsWith("Mac")) {
        jvmArgs(macOsFullscreenJvmArgs)
    }
}

tasks.register<JavaExec>("desktopFullscreenProbe") {
    group = "verification"
    description = "Checks fullscreen restoration and bottom-edge content in a visible native window."
    dependsOn("desktopTestClasses")
    classpath = tasks.named<Test>("desktopTest").get().classpath
    mainClass.set("app.naviamp.desktop.DesktopFullscreenProbeKt")
    if (System.getProperty("os.name").startsWith("Mac")) {
        jvmArgs(macOsFullscreenJvmArgs)
    }
}

// Crash-acceptance hook: only compiled in when explicitly requested; normal builds never contain it.
if (providers.gradleProperty("naviamp.crashTestHook").orNull == "true") {
    kotlin.sourceSets.getByName("desktopMain").kotlin.srcDir("src/crashTest/kotlin")
    // A throwaway home keeps crash tests away from real data; -Pnaviamp.crashTest=throw fires the trigger.
    val crashTestHome = providers.gradleProperty("naviamp.crashTestHome").orNull
    val crashTestMode = providers.gradleProperty("naviamp.crashTest").orNull
    tasks.withType<JavaExec>().matching { it.name == "run" }.configureEach {
        jvmArgumentProviders.add(CommandLineArgumentProvider {
            listOfNotNull(
                crashTestHome?.let { "-Duser.home=$it" },
                crashTestMode?.let { "-Dnaviamp.crashTest=$it" },
            )
        })
    }
}
