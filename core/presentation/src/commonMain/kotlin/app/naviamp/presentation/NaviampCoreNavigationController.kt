package app.naviamp.presentation

import app.naviamp.app.NaviampDetailBackCommand
import app.naviamp.app.NaviampDetailKind
import app.naviamp.app.NaviampNavigationController
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import app.naviamp.domain.app.NaviampRoute
import app.naviamp.ui.NaviampAlbumDetailScreenUi
import app.naviamp.ui.NaviampArtistDetailScreenUi
import app.naviamp.ui.NaviampPlaylistDetailScreenUi
import app.naviamp.ui.pageOpen
import app.naviamp.ui.toNaviampRoute
import app.naviamp.ui.toSharedRoute

/** Core-to-Core link used when artist-detail back navigation reveals a prior artist. */
fun interface NaviampCoreArtistNavigator {
    fun openArtist(artist: Artist)
}

/** Owns shell routes, overlays, detail back policy, and their complete UI-state publication. */
class NaviampCoreNavigationController(
    private val navigation: NaviampNavigationController,
    private val stateStore: NaviampCoreStateStore,
    private val artistNavigator: NaviampCoreArtistNavigator,
    private val persistNowPlayingOpen: (Boolean) -> Unit = {},
    private val onLeaveDiscovery: () -> Unit = {},
    /** Told about every route selection, before the new route is published. */
    private val onRouteSelected: (NaviampRoute) -> Unit = {},
) : NaviampCoreCommandController {
    init {
        publishNavigation()
    }

    override fun dispatch(command: NaviampCoreCommand): NaviampCoreImmediateCommandResult {
        val navigationCommand = command as? NaviampCoreCommand.Navigation
            ?: return NaviampCoreImmediateCommandResult.Unhandled
        when (navigationCommand) {
            is NaviampCoreCommand.Navigation.SelectRoute -> selectRoute(navigationCommand.route.toNaviampRoute())
            NaviampCoreCommand.Navigation.OpenNowPlaying -> openNowPlaying()
            NaviampCoreCommand.Navigation.CloseNowPlaying -> setNowPlayingOpen(false)
            is NaviampCoreCommand.Navigation.SetPlayerDocked -> stateStore.updateShell { shell ->
                shell.copy(shellChrome = shell.shellChrome.copy(playerDocked = navigationCommand.docked && shell.shellChrome.nowPlayingOpen))
            }
            NaviampCoreCommand.Navigation.BackFromAlbum -> closeAlbum()
            NaviampCoreCommand.Navigation.BackFromArtist -> closeArtist()
            NaviampCoreCommand.Navigation.BackFromPlaylist -> closePlaylist()
        }
        return NaviampCoreImmediateCommandResult.Handled()
    }

    fun recordAlbumOpened(backRouteOverride: NaviampRoute? = null) {
        navigation.recordAlbumDetailOpened(
            backRouteOverride = backRouteOverride,
            openedFromNowPlaying = stateStore.state.value.shell.shellChrome.nowPlayingOpen,
        )
    }

    fun openAlbumDetail(backRouteOverride: NaviampRoute? = null) {
        showDetailAboveDiscovery()
        recordAlbumOpened(backRouteOverride)
        navigation.navigate(NaviampRoute.AlbumDetail)
        publishDetailRoute()
    }

    fun recordArtistOpened(
        artist: Artist,
        backRouteOverride: NaviampRoute? = null,
        pushCurrentArtist: Boolean = true,
    ) {
        navigation.recordArtistDetailOpened(
            artist = artist,
            backRouteOverride = backRouteOverride,
            pushCurrentArtist = pushCurrentArtist,
            openedFromNowPlaying = stateStore.state.value.shell.shellChrome.nowPlayingOpen,
        )
    }

    fun openArtistDetail(
        artist: Artist,
        backRouteOverride: NaviampRoute? = null,
        pushCurrentArtist: Boolean = true,
    ) {
        showDetailAboveDiscovery()
        recordArtistOpened(artist, backRouteOverride, pushCurrentArtist)
        navigation.navigate(NaviampRoute.ArtistDetail)
        publishDetailRoute()
    }

    fun updateActiveArtist(artist: Artist) {
        navigation.updateActiveArtist(artist)
    }

    fun openDiscoveryPage() {
        navigation.navigate(NaviampRoute.Home)
        publishDetailRoute()
        stateStore.updateShell { it.copy(shellChrome = it.shellChrome.copy(selectedRoute = app.naviamp.ui.SharedRoute.Home)) }
    }

    /** Closing the last discovery page also returns to the library artist it was opened from. */
    fun returnFromDiscoveryPage(route: app.naviamp.ui.SharedRoute) {
        val origin = stateStore.state.value.shell.home.providerDiscovery?.takeIf { !it.pageOpen }?.origin
        navigation.navigate(route.toNaviampRoute())
        stateStore.updateShell { shell ->
            shell.copy(
                shellChrome = shell.shellChrome.copy(selectedRoute = route),
                home = if (origin == null) shell.home else shell.home.copy(
                    providerDiscovery = shell.home.providerDiscovery?.copy(origin = null, aboveDetail = false)),
            )
        }
        if (origin == null) return
        if (stateStore.state.value.shell.artistDetail.selectedArtist?.id == origin.artist.id) {
            navigation.navigate(NaviampRoute.ArtistDetail)
        } else {
            artistNavigator.openArtist(Artist(ArtistId(origin.artist.id), origin.artist.title))
        }
    }

    private fun showDetailAboveDiscovery() = setDiscoveryAboveDetail(false)

    private fun setDiscoveryAboveDetail(above: Boolean) {
        val discovery = stateStore.state.value.shell.home.providerDiscovery ?: return
        if (discovery.aboveDetail == above) return
        stateStore.updateShell { shell -> shell.copy(home = shell.home.copy(
            providerDiscovery = shell.home.providerDiscovery?.copy(aboveDetail = above))) }
    }

    /** A detail opened from a discovery page closed: that page covers its originating artist again. */
    private fun revealDiscoveryAgain() {
        val discovery = stateStore.state.value.shell.home.providerDiscovery ?: return
        if (discovery.origin != null && discovery.pageOpen) setDiscoveryAboveDetail(true)
    }

    fun openPlaylistDetail() {
        showDetailAboveDiscovery()
        navigation.recordPlaylistDetailOpened()
        navigation.navigate(NaviampRoute.PlaylistDetail)
        publishDetailRoute()
    }

    fun openNowPlaying() {
        setNowPlayingOpen(true)
    }

    fun restoreNowPlayingOpen() {
        setNowPlayingOpen(open = true, persist = false)
    }

    fun resetAfterDatabaseClear() {
        selectRoute(NaviampRoute.Settings)
    }

    private fun publishDetailRoute() {
        stateStore.updateShell { shell ->
            shell.copy(
                shellChrome = shell.shellChrome.copy(
                    nowPlayingOpen = shell.shellChrome.playerDocked && shell.shellChrome.nowPlayingOpen,
                ),
            )
        }
        persistNowPlayingOpen(stateStore.state.value.shell.shellChrome.nowPlayingOpen)
    }

    private fun selectRoute(route: NaviampRoute) {
        if (stateStore.state.value.shell.home.providerDiscovery?.let { it.artistPage || it.browser != null } == true) onLeaveDiscovery()
        onRouteSelected(route)
        navigation.navigate(route)
        navigation.updateLastContentRoute(route)
        navigation.clearDetailHistory()
        stateStore.updateShell { shell ->
            shell.copy(
                shellChrome = shell.shellChrome.copy(
                    selectedRoute = route.toSharedRoute(),
                    nowPlayingOpen = shell.shellChrome.playerDocked && shell.shellChrome.nowPlayingOpen,
                ),
                albumDetail = NaviampAlbumDetailScreenUi(),
                artistDetail = NaviampArtistDetailScreenUi(),
                playlistDetail = NaviampPlaylistDetailScreenUi(),
                home = shell.home.copy(collectionPage = if (route == NaviampRoute.Home) null else shell.home.collectionPage,
                    providerDiscovery = shell.home.providerDiscovery?.copy(artistDetail = null, artistPage = false,
                        artistBackStack = emptyList(), releasePage = null, origin = null, aboveDetail = false)),
            )
        }
        persistNowPlayingOpen(stateStore.state.value.shell.shellChrome.nowPlayingOpen)
    }

    private fun setNowPlayingOpen(open: Boolean, persist: Boolean = true) {
        stateStore.updateShell { shell ->
            shell.copy(shellChrome = shell.shellChrome.copy(nowPlayingOpen = open, playerDocked = open && shell.shellChrome.playerDocked))
        }
        if (persist) persistNowPlayingOpen(open)
    }

    private fun closeAlbum() {
        when (val result = navigation.closeActiveDetail(NaviampDetailKind.Album)) {
            is NaviampDetailBackCommand.Navigate -> {
                navigation.navigate(result.route)
                stateStore.updateShell { shell ->
                    shell.copy(
                        shellChrome = shell.shellChrome.copy(selectedRoute = result.route.toSharedRoute()),
                        albumDetail = NaviampAlbumDetailScreenUi(),
                    )
                }
                revealDiscoveryAgain()
                if (result.reopenNowPlaying) setNowPlayingOpen(true)
            }
            is NaviampDetailBackCommand.OpenArtist ->
                error("Album detail history returned an artist destination.")
        }
    }

    private fun closeArtist() {
        when (val result = navigation.closeActiveDetail(NaviampDetailKind.Artist)) {
            is NaviampDetailBackCommand.Navigate -> {
                navigation.navigate(result.route)
                stateStore.updateShell { shell ->
                    shell.copy(
                        shellChrome = shell.shellChrome.copy(selectedRoute = result.route.toSharedRoute()),
                        artistDetail = NaviampArtistDetailScreenUi(),
                    )
                }
                revealDiscoveryAgain()
                if (result.reopenNowPlaying) setNowPlayingOpen(true)
            }
            is NaviampDetailBackCommand.OpenArtist -> artistNavigator.openArtist(result.artist)
        }
    }

    private fun closePlaylist() {
        val fallback = if (stateStore.state.value.shell.home.collectionPage != null) {
            NaviampRoute.Home
        } else {
            NaviampRoute.Playlists
        }
        val result = navigation.closePlaylistDetail(fallback)
        stateStore.updateShell { shell ->
            shell.copy(playlistDetail = NaviampPlaylistDetailScreenUi())
        }
        when (result) {
            is NaviampDetailBackCommand.OpenArtist -> {
                // Mark this as a continuation before loading, preserving the artist's origin/stack.
                navigation.navigate(NaviampRoute.ArtistDetail)
                artistNavigator.openArtist(result.artist)
            }
            is NaviampDetailBackCommand.Navigate -> {
                navigation.navigate(result.route)
                stateStore.updateShell { shell -> shell.copy(
                    shellChrome = shell.shellChrome.copy(selectedRoute = result.route.toSharedRoute()),
                ) }
                revealDiscoveryAgain()
            }
        }
    }

    private fun publishNavigation() {
        val navigationState = navigation.state.value
        stateStore.updateShell { shell ->
            shell.copy(
                shellChrome = shell.shellChrome.copy(
                    selectedRoute = navigationState.route.toSharedRoute(),
                    nowPlayingOpen = navigationState.route == NaviampRoute.Player,
                ),
            )
        }
    }
}
