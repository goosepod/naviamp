package app.naviamp.ui

/** The native animation surface a desktop host should use, or the shared in-window fallback. */
internal enum class NaviampDesktopRasterBackend {
    MacLayer, WindowsOverlay, LinuxX11Overlay, LinuxManagedX11Overlay, Skia, SharedFallback,
}

/** Facts a desktop host reports; choosing a backend from them is shared policy. */
internal data class NaviampDesktopRasterFacts(
    val operatingSystem: String,
    val environment: Map<String, String?>,
    val forceSkia: Boolean = false,
    val macLayerAvailable: Boolean = false,
    val windowsOverlayAvailable: Boolean = false,
    val linuxX11OverlayAvailable: Boolean = false,
)

internal fun naviampDesktopRasterBackend(facts: NaviampDesktopRasterFacts): NaviampDesktopRasterBackend {
    val os = facts.operatingSystem
    return when {
        facts.forceSkia -> NaviampDesktopRasterBackend.Skia
        os.contains("Mac") && facts.macLayerAvailable -> NaviampDesktopRasterBackend.MacLayer
        os.startsWith("Windows") && facts.windowsOverlayAvailable -> NaviampDesktopRasterBackend.WindowsOverlay
        // The Linux overlay is an override-redirect X11 window. Wayland compositors (Mutter
        // under XWayland) stack those above every application window and ignore restacking,
        // so the overlay would float over unrelated apps. There it is a window-manager-managed
        // transient of the main window's window group instead, which the compositor stacks and
        // moves with its owner. It must not name the main window as its parent: Plasma's
        // taskbar activates a transient in place of its parent.
        os.contains("Linux") && facts.linuxX11OverlayAvailable -> if (naviampWaylandSession(facts.environment)) {
            NaviampDesktopRasterBackend.LinuxManagedX11Overlay
        } else NaviampDesktopRasterBackend.LinuxX11Overlay
        else -> NaviampDesktopRasterBackend.SharedFallback
    }
}

/** A Flatpak with only the X11 socket hides WAYLAND_DISPLAY, but keeps the session type. */
internal fun naviampWaylandSession(environment: Map<String, String?>): Boolean =
    !environment["WAYLAND_DISPLAY"].isNullOrBlank() ||
        environment["XDG_SESSION_TYPE"]?.trim().equals("wayland", ignoreCase = true)
