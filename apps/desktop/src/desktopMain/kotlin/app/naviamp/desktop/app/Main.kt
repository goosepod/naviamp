package app.naviamp.desktop

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.naviamp.bootstrap.NaviampCredentialStartupController
import app.naviamp.bootstrap.NaviampCredentialStartupScreen
import app.naviamp.bootstrap.NaviampCredentialStartupState
import app.naviamp.desktop.platform.DesktopWindowGeometry
import app.naviamp.desktop.platform.DesktopWindowGeometryStore
import app.naviamp.desktop.platform.MinDesktopWindowHeightDp
import app.naviamp.desktop.platform.MinDesktopWindowWidthDp
import app.naviamp.desktop.platform.availableDesktopScreenBounds
import app.naviamp.desktop.platform.configureDesktopHostAppearance
import app.naviamp.desktop.platform.configureDesktopApplicationIcon
import app.naviamp.desktop.platform.configureDesktopWindowAppearance
import app.naviamp.desktop.platform.configureDesktopWindowIcon
import app.naviamp.desktop.security.desktopCredentialStartupPreparation
import app.naviamp.ui.NaviampWindowController
import app.naviamp.ui.NaviampWindowSnapshot
import app.naviamp.ui.naviampAppIconPainter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged

fun main() {
    // Native boundary: AWT reads the host appearance properties once, when it initializes. Set them
    // before anything below touches AWT (the quit handler does), or stock OpenJDK keeps a light
    // macOS title bar in Dark mode.
    configureDesktopHostAppearance()
    // Native boundary: the Windows installer owns the old folder, so this runs before the log opens a file.
    app.naviamp.desktop.settings.migrateDefaultDesktopLocalData()
    // Native boundary: main() is the JVM process entry; install the log and fatal hook before anything else.
    app.naviamp.domain.diagnostics.NaviampLog.install(
        store = app.naviamp.app.diagnostics.JvmNaviampLogFileStore(
            app.naviamp.desktop.settings.defaultDesktopLogDirectory().toFile(),
        ),
        scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO),
        platform = app.naviamp.domain.diagnostics.NaviampReportContext(
            appVersion = app.naviamp.domain.network.NaviampAppVersion,
            appBuild = app.naviamp.domain.network.NaviampAppBuildNumber,
            os = "${System.getProperty("os.name")} ${System.getProperty("os.version")}",
            abi = System.getProperty("os.arch"),
        ),
    )
    app.naviamp.app.diagnostics.installNaviampJvmFatalHook { ProcessHandle.current().pid().toInt() }
    installDesktopCleanQuitHandler()
    armDesktopCrashTestIfPresent()
    app.naviamp.ui.configureNaviampDesktopRasterLayers()
    configureDesktopApplicationIcon()
    // exitProcessOnExit = false: Compose returns here instead of calling exitProcess(0) itself, so the
    // clean exit is recorded first; the process then exits exactly as Compose would have.
    application(exitProcessOnExit = false) {
        val scope = rememberCoroutineScope()
        val lifecycle = remember(scope) { app.naviamp.presentation.NaviampCoreLifecycleController(scope) }
        val credentialStartup = remember(scope) {
            NaviampCredentialStartupController(scope, Dispatchers.IO, desktopCredentialStartupPreparation())
        }
        val credentialState by credentialStartup.state.collectAsState()
        val composition = remember(credentialState == NaviampCredentialStartupState.Ready) {
            if (credentialState == NaviampCredentialStartupState.Ready) DesktopComposition.create(scope) else null
        }
        val windowGeometryStore = remember { DesktopWindowGeometryStore() }
        val initialWindowGeometry = remember {
            windowGeometryStore.load().normalized(availableDesktopScreenBounds())
        }
        val windowState = rememberWindowState(
            size = DpSize(initialWindowGeometry.widthDp.dp, initialWindowGeometry.heightDp.dp),
            position = initialWindowGeometry.windowPosition(),
        )
        val windowEffect = remember(windowState) { DesktopWindowEffect(windowState) }
        val windowController = remember(windowEffect) { NaviampWindowController(windowEffect, windowEffect.snapshot()) }
        LaunchedEffect(windowEffect, windowController) {
            snapshotFlow(windowEffect::snapshot).collect(windowController::observe)
        }
        DisposableEffect(composition) {
            onDispose {
                windowGeometryStore.save(windowController.windowedSnapshot.geometry())
                composition?.close()
            }
        }
        LaunchedEffect(windowController) {
            snapshotFlow { windowController.windowedSnapshot.geometry() }
                .distinctUntilChanged()
                .collectLatest { geometry ->
                    delay(250L)
                    windowGeometryStore.save(geometry)
                }
        }
        Window(
            state = windowState,
            onCloseRequest = { lifecycle.requestClose(::exitApplication) },
            title = "Naviamp",
            icon = naviampAppIconPainter(),
        ) {
            DisposableEffect(window, windowEffect, windowController) {
                val observer = windowEffect.attachNativeFullscreenObserver(window, windowController::observe)
                onDispose { observer.close() }
            }
            val darkTitleBar = isSystemInDarkTheme()
            LaunchedEffect(window, darkTitleBar) {
                configureDesktopWindowIcon(window)
                configureDesktopWindowAppearance(window, darkTitleBar)
            }
            window.minimumSize = java.awt.Dimension(
                MinDesktopWindowWidthDp.toInt(),
                MinDesktopWindowHeightDp.toInt(),
            )
            app.naviamp.ui.NaviampDesktopRasterHost(window, windowState) {
                if (composition == null) {
                    NaviampCredentialStartupScreen(credentialStartup)
                } else {
                    DesktopNaviampCoreHost(composition.environment, window, windowController = windowController, lifecycle = lifecycle)
                }
            }
        }
    }
    // Native boundary: the window loop returned normally, so the JVM is exiting cleanly.
    app.naviamp.domain.diagnostics.NaviampLog.recordCleanExit()
    kotlin.system.exitProcess(0)
}

private fun DesktopWindowGeometry.windowPosition(): WindowPosition =
    xDp?.let { x -> yDp?.let { y -> WindowPosition.Absolute(x.dp, y.dp) } } ?: WindowPosition.PlatformDefault

private fun NaviampWindowSnapshot.geometry(): DesktopWindowGeometry = DesktopWindowGeometry(
    widthDp = width,
    heightDp = height,
    xDp = x,
    yDp = y,
)

/**
 * Native boundary: the AWT application quit handler (macOS Cmd-Q, Dock → Quit). Java's default
 * quit calls System.exit directly, skipping the end of main(); record the clean exit, then quit
 * exactly as the default would.
 */
private fun installDesktopCleanQuitHandler() {
    runCatching {
        if (!java.awt.Desktop.isDesktopSupported()) return
        val desktop = java.awt.Desktop.getDesktop()
        if (!desktop.isSupported(java.awt.Desktop.Action.APP_QUIT_HANDLER)) return
        desktop.setQuitHandler { _, response ->
            app.naviamp.domain.diagnostics.NaviampLog.recordCleanExit()
            response.performQuit()
        }
    }
}

/** Calls the crash-acceptance trigger, which exists only in `-Pnaviamp.crashTestHook=true` builds. */
private fun armDesktopCrashTestIfPresent() {
    runCatching {
        Class.forName("app.naviamp.desktop.app.NaviampDesktopCrashTest").getMethod("arm").invoke(null)
    }
}
