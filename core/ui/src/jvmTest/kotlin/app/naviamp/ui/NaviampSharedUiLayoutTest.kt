package app.naviamp.ui

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NaviampSharedUiLayoutTest {
    @Test
    fun anOpenConnectionFormHidesTheMiniPlayerOnlyWhereTheFormIsShown() {
        assertTrue(sharedConnectionFormHidesMiniPlayer(true, SharedRoute.Settings, formOnScreenInSettings = true))
        assertFalse(sharedConnectionFormHidesMiniPlayer(true, SharedRoute.Settings, formOnScreenInSettings = false))
        assertTrue(sharedConnectionFormHidesMiniPlayer(true, SharedRoute.Home, formOnScreenInSettings = false))
        assertFalse(sharedConnectionFormHidesMiniPlayer(false, SharedRoute.Settings, formOnScreenInSettings = true))
        assertFalse(sharedConnectionFormHidesMiniPlayer(false, SharedRoute.Home, formOnScreenInSettings = false))
    }

    @Test
    fun anOpenConnectionFormKeepsThePlayerBesideSettings() {
        assertFalse(sharedConnectionFormHidesFullNowPlaying(true, SharedRoute.Settings, sheetPresentation = false))
        assertTrue(sharedConnectionFormHidesFullNowPlaying(true, SharedRoute.Settings, sheetPresentation = true))
        assertTrue(sharedConnectionFormHidesFullNowPlaying(true, SharedRoute.Home, sheetPresentation = false))
        assertFalse(sharedConnectionFormHidesFullNowPlaying(false, SharedRoute.Home, sheetPresentation = false))
        assertFalse(sharedConnectionFormHidesFullNowPlaying(false, SharedRoute.Settings, sheetPresentation = true))
    }

    @Test
    fun connectionEditorKeepsSettingsOwnedScrollOnlyOnSettingsRoute() {
        assertTrue(
            sharedRouteCanUseOwnScroll(
                editingConnection = true,
                selectedRoute = SharedRoute.Settings,
            ),
        )
        assertFalse(
            sharedRouteCanUseOwnScroll(
                editingConnection = true,
                selectedRoute = SharedRoute.Home,
            ),
        )
        assertTrue(
            sharedRouteCanUseOwnScroll(
                editingConnection = false,
                selectedRoute = SharedRoute.Home,
            ),
        )
    }

    @Test
    fun disconnectedSettingsKeepsItsBoundedOwnedScroll() {
        assertTrue(
            sharedRouteUsesOwnScroll(
                connected = false,
                editingConnection = false,
                selectedRoute = SharedRoute.Settings,
            ),
        )
        assertFalse(
            sharedRouteUsesOwnScroll(
                connected = false,
                editingConnection = false,
                selectedRoute = SharedRoute.Home,
            ),
        )
    }

    @Test
    fun remoteNowPlayingRemainsAvailableWithoutALocalProviderConnection() {
        assertTrue(
            sharedCanShowNowPlaying(
                connected = false,
                remoteNowPlayingAvailable = true,
            ),
        )
        assertTrue(
            sharedCanShowNowPlaying(
                connected = true,
                remoteNowPlayingAvailable = false,
            ),
        )
        assertFalse(
            sharedCanShowNowPlaying(
                connected = false,
                remoteNowPlayingAvailable = false,
            ),
        )
    }
}
