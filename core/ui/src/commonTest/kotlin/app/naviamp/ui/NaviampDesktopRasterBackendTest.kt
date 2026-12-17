package app.naviamp.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NaviampDesktopRasterBackendTest {
    private fun linux(vararg environment: Pair<String, String?>, available: Boolean = true) =
        naviampDesktopRasterBackend(NaviampDesktopRasterFacts("Linux", environment.toMap(), linuxX11OverlayAvailable = available))

    @Test
    fun x11SessionsKeepTheNativeOverlay() {
        assertEquals(NaviampDesktopRasterBackend.LinuxX11Overlay, linux("XDG_SESSION_TYPE" to "x11"))
        assertEquals(NaviampDesktopRasterBackend.LinuxX11Overlay, linux())
    }

    @Test
    fun waylandSessionsUseAWindowManagedOverlay() {
        // A Flatpak granted only the X11 socket sees the session type but no WAYLAND_DISPLAY.
        assertEquals(NaviampDesktopRasterBackend.LinuxManagedX11Overlay, linux("XDG_SESSION_TYPE" to "wayland"))
        assertEquals(NaviampDesktopRasterBackend.LinuxManagedX11Overlay, linux("WAYLAND_DISPLAY" to "wayland-0"))
        assertEquals(NaviampDesktopRasterBackend.LinuxManagedX11Overlay, linux("XDG_SESSION_TYPE" to " Wayland "))
    }

    @Test
    fun plasmaWaylandSessionsUseAGroupTransientOverlay() {
        // Plasma's taskbar would activate a direct transient in place of the main window.
        assertEquals(NaviampDesktopRasterBackend.LinuxGroupedX11Overlay,
            linux("XDG_SESSION_TYPE" to "wayland", "XDG_CURRENT_DESKTOP" to "KDE"))
        assertEquals(NaviampDesktopRasterBackend.LinuxGroupedX11Overlay,
            linux("WAYLAND_DISPLAY" to "wayland-0", "XDG_CURRENT_DESKTOP" to "custom: kde"))
        // Mutter moves only direct transients between workspaces.
        assertEquals(NaviampDesktopRasterBackend.LinuxManagedX11Overlay,
            linux("XDG_SESSION_TYPE" to "wayland", "XDG_CURRENT_DESKTOP" to "GNOME"))
        assertEquals(NaviampDesktopRasterBackend.LinuxManagedX11Overlay,
            linux("XDG_SESSION_TYPE" to "wayland", "XDG_CURRENT_DESKTOP" to "KDEish"))
        // A Plasma X11 session keeps the override-redirect overlay.
        assertEquals(NaviampDesktopRasterBackend.LinuxX11Overlay,
            linux("XDG_SESSION_TYPE" to "x11", "XDG_CURRENT_DESKTOP" to "KDE"))
    }

    @Test
    fun missingNativeLibraryFallsBack() {
        assertEquals(NaviampDesktopRasterBackend.SharedFallback, linux("XDG_SESSION_TYPE" to "x11", available = false))
        assertEquals(NaviampDesktopRasterBackend.SharedFallback, linux("XDG_SESSION_TYPE" to "wayland", available = false))
    }

    @Test
    fun otherPlatformsAreUnaffectedBySessionType() {
        val wayland = mapOf("XDG_SESSION_TYPE" to "wayland")
        assertEquals(NaviampDesktopRasterBackend.MacLayer,
            naviampDesktopRasterBackend(NaviampDesktopRasterFacts("Mac OS X", wayland, macLayerAvailable = true)))
        assertEquals(NaviampDesktopRasterBackend.WindowsOverlay,
            naviampDesktopRasterBackend(NaviampDesktopRasterFacts("Windows 11", wayland, windowsOverlayAvailable = true)))
        assertEquals(NaviampDesktopRasterBackend.Skia,
            naviampDesktopRasterBackend(NaviampDesktopRasterFacts("Linux", wayland, forceSkia = true, linuxX11OverlayAvailable = true)))
    }

    @Test
    fun waylandDetection() {
        assertTrue(naviampWaylandSession(mapOf("WAYLAND_DISPLAY" to "wayland-0", "XDG_SESSION_TYPE" to "x11")))
        assertFalse(naviampWaylandSession(mapOf("WAYLAND_DISPLAY" to " ", "XDG_SESSION_TYPE" to "tty")))
        assertFalse(naviampWaylandSession(emptyMap()))
    }
}
