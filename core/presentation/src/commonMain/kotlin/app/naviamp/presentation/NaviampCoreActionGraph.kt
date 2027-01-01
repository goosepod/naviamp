package app.naviamp.presentation

import app.naviamp.ui.NaviampAlbumDetailActions
import app.naviamp.ui.NaviampAppShellActions
import app.naviamp.ui.NaviampArtistDetailActions
import app.naviamp.ui.NaviampConnectionSettingsActions
import app.naviamp.ui.NaviampConnectSettingsActions
import app.naviamp.ui.NaviampDownloadsActions
import app.naviamp.ui.NaviampHomeActions
import app.naviamp.ui.NaviampInternetRadioActions
import app.naviamp.ui.NaviampLibraryActions
import app.naviamp.ui.NaviampMediaActions
import app.naviamp.ui.NaviampNowPlayingActions
import app.naviamp.ui.NaviampPlaylistDetailActions
import app.naviamp.ui.NaviampPlaylistsActions
import app.naviamp.ui.NaviampSearchActions
import app.naviamp.ui.NaviampSettingsMaintenanceActions
import app.naviamp.ui.NaviampSettingsSyncActions
import app.naviamp.ui.NaviampSettingsValueActions
import app.naviamp.ui.NaviampShellNavigationActions
import app.naviamp.ui.NaviampSmartPlaylistActions
import app.naviamp.ui.SharedAlbumMixBuilderActions
import app.naviamp.ui.SharedArtistMixBuilderActions
import app.naviamp.ui.SharedGenreMixBuilderActions
import app.naviamp.ui.SharedSonicMixBuilderActions
import app.naviamp.ui.SharedSonicPathBuilderActions

data class NaviampCoreActions(
    val shell: NaviampAppShellActions,
    val settingsSync: NaviampSettingsSyncActions,
)

/** Optional OS mechanisms affect visibility only; their product intent still terminates in Core. */
data class NaviampCoreActionAvailability(
    val importFile: Boolean = false,
    val chooseSyncFolder: Boolean = false,
    val importFolder: Boolean = false,
    val exportFolder: Boolean = false,
    val chooseCertificate: Boolean = false,
)

/** Builds the one action graph consumed unchanged by Android, Desktop, and iOS hosts. */
fun createNaviampCoreActions(
    handler: NaviampCoreCommandHandler,
    availability: NaviampCoreActionAvailability = NaviampCoreActionAvailability(),
    connectActions: NaviampConnectSettingsActions? = null,
): NaviampCoreActions {
    fun send(command: NaviampCoreCommand) = handler.dispatch(command)

    suspend fun previewSmartPlaylist(definition: app.naviamp.domain.smartplaylist.SmartPlaylistDefinition) =
        when (val result = handler.execute(NaviampCoreCommand.SmartPlaylist.Preview(definition))) {
            is NaviampCoreCommandResult.SmartPlaylistPreviewed -> result.preview
            NaviampCoreCommandResult.Completed,
            is NaviampCoreCommandResult.SmartPlaylistLoaded,
            is NaviampCoreCommandResult.PlaybackActionApplied,
            is NaviampCoreCommandResult.SavedSourceSelected,
            is NaviampCoreCommandResult.SmartPlaylistInspected,
            is NaviampCoreCommandResult.SmartPlaylistReferencesLoaded,
            -> error("Core did not return a smart-playlist preview.")
        }

    suspend fun loadSmartPlaylist(command: NaviampCoreCommand.SmartPlaylist.Load) =
        when (val result = handler.execute(command)) {
            is NaviampCoreCommandResult.SmartPlaylistLoaded -> result.definition
            is NaviampCoreCommandResult.PlaybackActionApplied,
            is NaviampCoreCommandResult.SavedSourceSelected,
            is NaviampCoreCommandResult.SmartPlaylistInspected,
            is NaviampCoreCommandResult.SmartPlaylistReferencesLoaded,
            is NaviampCoreCommandResult.SmartPlaylistPreviewed ->
                error("Core did not return a smart-playlist definition.")
            NaviampCoreCommandResult.Completed -> error("Core did not return a smart-playlist definition.")
        }

    suspend fun inspectSmartPlaylist(item: app.naviamp.ui.SharedMediaItemUi, password: String? = null) =
        (handler.execute(NaviampCoreCommand.SmartPlaylist.Inspect(item, password)) as? NaviampCoreCommandResult.SmartPlaylistInspected)
            ?.editing ?: error("Core did not return a smart-playlist inspection.")

    val smartPlaylist = NaviampSmartPlaylistActions(
        onReferences = {
            (handler.execute(NaviampCoreCommand.SmartPlaylist.References) as NaviampCoreCommandResult.SmartPlaylistReferencesLoaded).references
        },
        onSyncLibrary = { progress -> handler.execute(NaviampCoreCommand.SmartPlaylist.SyncLibrary(progress)) },
        onPreview = ::previewSmartPlaylist,
        onSave = { definition -> handler.execute(NaviampCoreCommand.SmartPlaylist.Save(definition)) },
        onUpdate = { playlist, definition ->
            handler.execute(NaviampCoreCommand.SmartPlaylist.Update(playlist, definition))
        },
        onSaveWithPassword = { definition, password ->
            handler.execute(NaviampCoreCommand.SmartPlaylist.Save(definition, password))
        },
        onUpdateWithPassword = { playlist, definition, password ->
            handler.execute(NaviampCoreCommand.SmartPlaylist.Update(playlist, definition, password))
        },
        onInspect = { inspectSmartPlaylist(it) },
        onInspectWithPassword = { item, password -> inspectSmartPlaylist(item, password) },
        onLoad = { playlist -> loadSmartPlaylist(NaviampCoreCommand.SmartPlaylist.Load(playlist)) },
        onLoadWithPassword = { playlist, password ->
            loadSmartPlaylist(NaviampCoreCommand.SmartPlaylist.Load(playlist, password))
        },
        onReconnect = { password -> handler.execute(NaviampCoreCommand.SmartPlaylist.Reconnect(password)) },
    )

    val shell = NaviampAppShellActions(
        navigationActions = NaviampShellNavigationActions(
            onPlayerDockedChanged = { send(NaviampCoreCommand.Navigation.SetPlayerDocked(it)) },
            onRouteSelected = { send(NaviampCoreCommand.Navigation.SelectRoute(it)) },
            onOpenNowPlaying = { send(NaviampCoreCommand.Navigation.OpenNowPlaying) },
            onCloseNowPlaying = { send(NaviampCoreCommand.Navigation.CloseNowPlaying) },
        ),
        connectionActions = NaviampConnectionSettingsActions(
            onFormChanged = { send(NaviampCoreCommand.Connection.ChangeForm(it)) },
            onChooseCompanionServerCertificate = if (availability.chooseCertificate) ({ send(NaviampCoreCommand.Connection.ChooseCertificate(NaviampConnectionCertificateKind.ServerAuthority, companion = true)) }) else null,
            onChooseCompanionClientCertificate = if (availability.chooseCertificate) ({ send(NaviampCoreCommand.Connection.ChooseCertificate(NaviampConnectionCertificateKind.ClientIdentity, companion = true)) }) else null,
            onChooseServerCertificate = if (availability.chooseCertificate) ({ send(NaviampCoreCommand.Connection.ChooseCertificate(NaviampConnectionCertificateKind.ServerAuthority)) }) else null,
            onChooseClientCertificate = if (availability.chooseCertificate) ({ send(NaviampCoreCommand.Connection.ChooseCertificate(NaviampConnectionCertificateKind.ClientIdentity)) }) else null,
            onConnect = { send(NaviampCoreCommand.Connection.Connect) },
            onEditCurrentConnection = { send(NaviampCoreCommand.Connection.EditCurrent) },
            onNewConnection = { send(NaviampCoreCommand.Connection.New) },
            onEditConnection = { send(NaviampCoreCommand.Connection.Edit(it)) },
            onRequestDeleteConnection = { send(NaviampCoreCommand.Connection.RequestDelete(it)) },
            onCancelDeleteConnection = { send(NaviampCoreCommand.Connection.CancelDelete) },
            onDeleteConnection = { send(NaviampCoreCommand.Connection.Delete(it)) },
            onConnectSavedConnection = { send(NaviampCoreCommand.Connection.ConnectSaved(it)) },
            onCancelConnectionForm = { send(NaviampCoreCommand.Connection.CancelForm) },
            onOpenAccounts = { send(NaviampCoreCommand.Connection.OpenAccounts) },
            onCloseAccounts = { send(NaviampCoreCommand.Connection.CloseAccounts) },
            onSwitchAccount = { send(NaviampCoreCommand.Connection.SwitchAccount(it)) },
            onAddAccount = { send(NaviampCoreCommand.Connection.AddAccount) },
        ),
        valueActions = NaviampSettingsValueActions(
            onInterfaceSettingsChanged = { send(NaviampCoreCommand.Settings.ChangeInterface(it)) },
            onPlaybackSettingsChanged = { send(NaviampCoreCommand.Settings.ChangePlayback(it, redownload = false)) },
            onPlaybackSettingsChangedAndRedownload = {
                send(NaviampCoreCommand.Settings.ChangePlayback(it, redownload = true))
            },
            onCacheSettingsChanged = { send(NaviampCoreCommand.Settings.ChangeCache(it)) },
            onDownloadLocationChanged = { send(NaviampCoreCommand.Settings.ChangeDownloadLocation(it)) },
            onAudioCacheLocationChanged = { send(NaviampCoreCommand.Settings.ChangeAudioCacheLocation(it)) },
        ),
        maintenanceActions = NaviampSettingsMaintenanceActions(
            onTestSimilarity = { send(NaviampCoreCommand.Settings.TestSimilarity) },
            onCategoryRequestShown = { send(NaviampCoreCommand.Settings.CategoryShown) },
            onOpenStatsForNerds = { send(NaviampCoreCommand.Settings.OpenStats) },
            onClearCache = { send(NaviampCoreCommand.Settings.ClearCache) },
            onClearLibrary = { send(NaviampCoreCommand.Settings.ClearLibrary) },
            onRefreshLibrary = { send(NaviampCoreCommand.Settings.RefreshLibrary) },
            onResetDatabase = { send(NaviampCoreCommand.Settings.ResetDatabase) },
            onOpenDebugReport = { send(NaviampCoreCommand.Diagnostics.OpenReport) },
            onClearDebugLog = { send(NaviampCoreCommand.Diagnostics.ClearLog) },
        ),
        searchActions = NaviampSearchActions(
            onQueryChanged = { send(NaviampCoreCommand.Search.ChangeQuery(it)) },
            onSearch = { send(NaviampCoreCommand.Search.Submit) },
            onClear = { send(NaviampCoreCommand.Search.Clear) },
        ),
        artistMixActions = SharedArtistMixBuilderActions(
            onQueryChanged = { send(NaviampCoreCommand.MixBuilder.Artist(NaviampCoreCommand.ArtistAction.ChangeQuery(it))) },
            onSearch = { send(NaviampCoreCommand.MixBuilder.Artist(NaviampCoreCommand.ArtistAction.Search)) },
            onArtistSelected = { send(NaviampCoreCommand.MixBuilder.Artist(NaviampCoreCommand.ArtistAction.Select(it))) },
            onArtistRemoved = { send(NaviampCoreCommand.MixBuilder.Artist(NaviampCoreCommand.ArtistAction.Remove(it))) },
            onReset = { send(NaviampCoreCommand.MixBuilder.Artist(NaviampCoreCommand.ArtistAction.Reset)) },
            onPlay = { send(NaviampCoreCommand.MixBuilder.Artist(NaviampCoreCommand.ArtistAction.Play)) },
        ),
        albumMixActions = SharedAlbumMixBuilderActions(
            onQueryChanged = { send(NaviampCoreCommand.MixBuilder.Album(NaviampCoreCommand.AlbumAction.ChangeQuery(it))) },
            onSearch = { send(NaviampCoreCommand.MixBuilder.Album(NaviampCoreCommand.AlbumAction.Search)) },
            onAlbumSelected = { send(NaviampCoreCommand.MixBuilder.Album(NaviampCoreCommand.AlbumAction.Select(it))) },
            onAlbumRemoved = { send(NaviampCoreCommand.MixBuilder.Album(NaviampCoreCommand.AlbumAction.Remove(it))) },
            onReset = { send(NaviampCoreCommand.MixBuilder.Album(NaviampCoreCommand.AlbumAction.Reset)) },
            onPlay = { send(NaviampCoreCommand.MixBuilder.Album(NaviampCoreCommand.AlbumAction.Play)) },
        ),
        genreMixActions = SharedGenreMixBuilderActions(
            onBrowseSongs = { send(NaviampCoreCommand.MixBuilder.Genre(NaviampCoreCommand.GenreAction.BrowseSongs)) },
            onSongSelected = { send(NaviampCoreCommand.MixBuilder.Genre(NaviampCoreCommand.GenreAction.PlaySong(it.id))) },
            onQueryChanged = { send(NaviampCoreCommand.MixBuilder.Genre(NaviampCoreCommand.GenreAction.ChangeQuery(it))) },
            onSearch = { send(NaviampCoreCommand.MixBuilder.Genre(NaviampCoreCommand.GenreAction.Search)) },
            onGenreSelected = { send(NaviampCoreCommand.MixBuilder.Genre(NaviampCoreCommand.GenreAction.Select(it))) },
            onGenreRemoved = { send(NaviampCoreCommand.MixBuilder.Genre(NaviampCoreCommand.GenreAction.Remove(it))) },
            onBranchToggled = { send(NaviampCoreCommand.MixBuilder.Genre(NaviampCoreCommand.GenreAction.ToggleBranch(it))) },
            onBranchSelected = { send(NaviampCoreCommand.MixBuilder.Genre(NaviampCoreCommand.GenreAction.SelectBranch(it))) },
            onReset = { send(NaviampCoreCommand.MixBuilder.Genre(NaviampCoreCommand.GenreAction.Reset)) },
            onPlay = { send(NaviampCoreCommand.MixBuilder.Genre(NaviampCoreCommand.GenreAction.Play)) },
        ),
        sonicPathActions = SharedSonicPathBuilderActions(
            onStartQueryChanged = { send(NaviampCoreCommand.MixBuilder.SonicPath(NaviampCoreCommand.SonicPathAction.ChangeStartQuery(it))) },
            onEndQueryChanged = { send(NaviampCoreCommand.MixBuilder.SonicPath(NaviampCoreCommand.SonicPathAction.ChangeEndQuery(it))) },
            onStartSearch = { send(NaviampCoreCommand.MixBuilder.SonicPath(NaviampCoreCommand.SonicPathAction.SearchStart)) },
            onEndSearch = { send(NaviampCoreCommand.MixBuilder.SonicPath(NaviampCoreCommand.SonicPathAction.SearchEnd)) },
            onStartTrackSelected = { send(NaviampCoreCommand.MixBuilder.SonicPath(NaviampCoreCommand.SonicPathAction.SelectStart(it))) },
            onEndTrackSelected = { send(NaviampCoreCommand.MixBuilder.SonicPath(NaviampCoreCommand.SonicPathAction.SelectEnd(it))) },
            onStartTrackCleared = { send(NaviampCoreCommand.MixBuilder.SonicPath(NaviampCoreCommand.SonicPathAction.ClearStart)) },
            onEndTrackCleared = { send(NaviampCoreCommand.MixBuilder.SonicPath(NaviampCoreCommand.SonicPathAction.ClearEnd)) },
            onCountChanged = { send(NaviampCoreCommand.MixBuilder.SonicPath(NaviampCoreCommand.SonicPathAction.ChangeCount(it))) },
            onBuild = { send(NaviampCoreCommand.MixBuilder.SonicPath(NaviampCoreCommand.SonicPathAction.Build)) },
            onReset = { send(NaviampCoreCommand.MixBuilder.SonicPath(NaviampCoreCommand.SonicPathAction.Reset)) },
            onPlay = { send(NaviampCoreCommand.MixBuilder.SonicPath(NaviampCoreCommand.SonicPathAction.Play)) },
            onAddToQueue = { send(NaviampCoreCommand.MixBuilder.SonicPath(NaviampCoreCommand.SonicPathAction.AddToQueue)) },
            onSaveAsPlaylist = { send(NaviampCoreCommand.MixBuilder.SonicPath(NaviampCoreCommand.SonicPathAction.SaveAsPlaylist(it))) },
        ),
        sonicMixActions = SharedSonicMixBuilderActions(
            onQueryChanged = { send(NaviampCoreCommand.MixBuilder.SonicMix(NaviampCoreCommand.SonicMixAction.ChangeQuery(it))) },
            onSearch = { send(NaviampCoreCommand.MixBuilder.SonicMix(NaviampCoreCommand.SonicMixAction.Search)) },
            onTrackSelected = { send(NaviampCoreCommand.MixBuilder.SonicMix(NaviampCoreCommand.SonicMixAction.Select(it))) },
            onTrackRemoved = { send(NaviampCoreCommand.MixBuilder.SonicMix(NaviampCoreCommand.SonicMixAction.Remove(it))) },
            onTargetLengthChanged = { send(NaviampCoreCommand.MixBuilder.SonicMix(NaviampCoreCommand.SonicMixAction.ChangeLength(it))) },
            onBiasChanged = { send(NaviampCoreCommand.MixBuilder.SonicMix(NaviampCoreCommand.SonicMixAction.ChangeBias(it))) },
            onIncludeSeedsChanged = { send(NaviampCoreCommand.MixBuilder.SonicMix(NaviampCoreCommand.SonicMixAction.ChangeIncludeSeeds(it))) },
            onBuild = { send(NaviampCoreCommand.MixBuilder.SonicMix(NaviampCoreCommand.SonicMixAction.Build)) },
            onReset = { send(NaviampCoreCommand.MixBuilder.SonicMix(NaviampCoreCommand.SonicMixAction.Reset)) },
            onPlay = { send(NaviampCoreCommand.MixBuilder.SonicMix(NaviampCoreCommand.SonicMixAction.Play)) },
            onAddToQueue = { send(NaviampCoreCommand.MixBuilder.SonicMix(NaviampCoreCommand.SonicMixAction.AddToQueue)) },
            onSaveAsPlaylist = { send(NaviampCoreCommand.MixBuilder.SonicMix(NaviampCoreCommand.SonicMixAction.SaveAsPlaylist(it))) },
        ),
        downloadsActions = NaviampDownloadsActions(
            onTrackAction = { send(NaviampCoreCommand.Downloads.TrackAction(it)) },
            onCancelJob = { send(NaviampCoreCommand.Downloads.CancelJob(it)) },
            onRetryJob = { send(NaviampCoreCommand.Downloads.RetryJob(it)) },
            onRefresh = { send(NaviampCoreCommand.Downloads.Refresh) },
            onToggleKeepFavoritesDownloaded = { send(NaviampCoreCommand.Downloads.ToggleKeepFavorites) },
            onDeleteAll = { send(NaviampCoreCommand.Downloads.DeleteAll) },
            onConfirmCollection = { send(NaviampCoreCommand.Downloads.ConfirmCollection) },
            onArtistScopeChanged = { send(NaviampCoreCommand.Downloads.ChangeArtistScope(it)) },
            onStopCollection = { send(NaviampCoreCommand.Downloads.StopCollection(it)) },
            onDismissCollection = { send(NaviampCoreCommand.Downloads.DismissCollection) },
            onDownloadWhatFits = { send(NaviampCoreCommand.Downloads.DownloadWhatFits) },
            onDismissBudget = { send(NaviampCoreCommand.Downloads.DismissBudget) },
            onFreeDownloadSpace = {
                send(NaviampCoreCommand.Downloads.DismissBudget)
                send(NaviampCoreCommand.Downloads.DismissCollection)
                send(NaviampCoreCommand.Navigation.SelectRoute(app.naviamp.ui.SharedRoute.Downloads))
            },
            onChangeDownloadLimit = {
                send(NaviampCoreCommand.Downloads.DismissBudget)
                send(NaviampCoreCommand.Downloads.DismissCollection)
                send(
                    NaviampCoreCommand.Settings.ShowCategory(
                        app.naviamp.ui.NaviampSettingsRequest(
                            app.naviamp.ui.NaviampSettingsCategory.DownloadsCache,
                            app.naviamp.ui.NaviampSettingIds.DownloadsStorageBudget,
                        ),
                    ),
                )
                send(NaviampCoreCommand.Navigation.SelectRoute(app.naviamp.ui.SharedRoute.Settings))
            },
        ),
        libraryActions = NaviampLibraryActions(
            onViewChanged = { send(NaviampCoreCommand.Library.ChangeView(it)) },
            onQueryChanged = { send(NaviampCoreCommand.Library.ChangeQuery(it)) },
            onRefresh = { send(NaviampCoreCommand.Library.Refresh) },
            onLoadMore = { send(NaviampCoreCommand.Library.LoadMore) },
            onShowRange = { view, first, last -> send(NaviampCoreCommand.Library.ShowRange(view, first, last)) },
            onJumpToLetter = { send(NaviampCoreCommand.Library.JumpToLetter(it)) },
            onAlbumSortOrderChanged = { send(NaviampCoreCommand.Library.ChangeAlbumSortOrder(it)) },
            onTrackAction = { send(NaviampCoreCommand.Library.TrackAction(it)) },
            onOpenSourcePicker = { send(NaviampCoreCommand.Library.OpenSources) },
            onToggleSource = { send(NaviampCoreCommand.Library.ToggleSource(it)) },
            onSaveSources = { send(NaviampCoreCommand.Library.SaveSources) },
            onCancelSources = { send(NaviampCoreCommand.Library.CancelSources) },
            onRetrySources = { send(NaviampCoreCommand.Library.RetrySources) },
            onAddedItemsDismissed = { view, generation ->
                send(NaviampCoreCommand.Library.AcknowledgeAddedItems(view, generation))
            },
            onAddedItemsSeen = { view, ids -> send(NaviampCoreCommand.Library.MarkAddedItemsSeen(view, ids)) },
        ),
        playlistsActions = NaviampPlaylistsActions(
            onRefresh = { send(NaviampCoreCommand.Playlists.Refresh) },
            onSortModeChanged = { send(NaviampCoreCommand.Playlists.ChangeSort(it)) },
            smartPlaylist = smartPlaylist,
        ),
        radioActions = NaviampInternetRadioActions(
            onRefresh = { send(NaviampCoreCommand.Radio.Refresh) },
            onStationAction = { send(NaviampCoreCommand.Radio.StationAction(it)) },
            onSaveStation = { send(NaviampCoreCommand.Radio.SaveStation(it)) },
        ),
        albumDetailActions = NaviampAlbumDetailActions(
            onBack = { send(NaviampCoreCommand.Navigation.BackFromAlbum) },
            onAlbumAction = { send(NaviampCoreCommand.Detail.Album(it)) },
            onTrackAction = { send(NaviampCoreCommand.Detail.AlbumTrack(it)) },
            onKeepDownloaded = { send(NaviampCoreCommand.Downloads.PrepareAlbum(it.id, it.title)) },
            onArtistSelected = { artist ->
                send(
                    NaviampCoreCommand.Media.ItemAction(
                        app.naviamp.ui.NaviampMediaItemActionRequest(
                            artist,
                            app.naviamp.ui.NaviampMediaItemCommand.Artist(
                                app.naviamp.ui.NaviampArtistMediaCommand.Select,
                            ),
                        ),
                    ),
                )
            },
        ),
        artistDetailActions = NaviampArtistDetailActions(
            onFindInAurral = { source, artist -> send(NaviampCoreCommand.Home.FindInAurral(source, artistId = artist)) },
            onBack = { send(NaviampCoreCommand.Navigation.BackFromArtist) },
            onArtistAction = { send(NaviampCoreCommand.Detail.Artist(it)) },
            onAlbumAction = { send(NaviampCoreCommand.Detail.ArtistAlbum(it)) },
            onPopularTrackAction = { send(NaviampCoreCommand.Detail.ArtistPopularTrack(it)) },
            onKeepDownloaded = { send(NaviampCoreCommand.Downloads.PrepareArtist(it.id, it.title)) },
            onPlaylistSelected = { playlist -> send(NaviampCoreCommand.Media.ItemAction(
                app.naviamp.ui.NaviampMediaItemActionRequest(playlist,
                    app.naviamp.ui.NaviampMediaItemCommand.Playlist(app.naviamp.ui.NaviampPlaylistMediaCommand.Select)),
            )) },
            onPlaylistsRefresh = { send(NaviampCoreCommand.Detail.RefreshArtistPlaylists(it)) },
        ),
        playlistDetailActions = NaviampPlaylistDetailActions(
            onBack = { send(NaviampCoreCommand.Navigation.BackFromPlaylist) },
            onPlaylistAction = { send(NaviampCoreCommand.Playlists.Detail(it)) },
            onUpdateStandardPlaylist = { playlist, expectedTracks, tracks ->
                handler.execute(NaviampCoreCommand.Playlists.UpdateTracks(playlist, tracks, expectedTracks.map { it.id }))
            },
            onTrackAction = { send(NaviampCoreCommand.Detail.PlaylistTrack(it)) },
        ),
        homeActions = NaviampHomeActions(
            onDiscoveryArtistSelected = { send(NaviampCoreCommand.Home.OpenDiscoveryArtist(it)) },
            onDiscoveryArtistDetails = { send(NaviampCoreCommand.Home.SelectDiscoveryArtist(it)) },
            onDiscoveryArtistDismiss = { send(NaviampCoreCommand.Home.DismissDiscoveryArtist) },
            onDiscoveryFeedback = { id, action -> send(NaviampCoreCommand.Home.DiscoveryFeedback(id, action)) },
            onDiscoveryAction = { id, action -> send(NaviampCoreCommand.Home.DiscoveryAction(id, action)) },
            onDiscoveryRelease = { send(NaviampCoreCommand.Home.SelectDiscoveryRelease(it)) },
            onDiscoveryLibraryRelease = { source, generation, id -> send(NaviampCoreCommand.Home.OpenDiscoveryLibraryRelease(source, generation, id)) },
            onDiscoveryReleaseAction = { source, generation, id, action -> send(NaviampCoreCommand.Home.DiscoveryReleaseAction(source, generation, id, action)) },
            onDiscoveryViewport = { index, offset, section -> send(NaviampCoreCommand.Home.DiscoveryViewport(index, offset, section)) },
            onDiscoveryBrowse = { send(NaviampCoreCommand.Home.Browse(it)) },
            onDiscoveryRequests = { send(NaviampCoreCommand.Home.ShowDiscoveryRequests) },
            onDiscoveryRequestsDismiss = { send(NaviampCoreCommand.Home.DismissDiscoveryRequests) },
            onDiscoveryRequestsRefresh = { send(NaviampCoreCommand.Home.RefreshDiscoveryRequests) },
            onDiscoveryRequestSelected = { source, generation, id -> send(NaviampCoreCommand.Home.OpenDiscoveryRequest(source, generation, id)) },
            onDiscoveryRequestsExternal = { source, generation -> send(NaviampCoreCommand.Home.OpenDiscoveryRequestsExternal(source, generation)) },
            onDiscoveryLibraryArtist = { send(NaviampCoreCommand.Home.OpenDiscoveryLibraryArtist(it)) },
            onFavoriteArtistSortChanged = { send(NaviampCoreCommand.Settings.ChangeFavoriteArtistSort(it)) },
            onRefresh = { send(NaviampCoreCommand.Home.Refresh) },
            onRecentRadioSelected = { send(NaviampCoreCommand.Home.SelectRecentRadio(it)) },
            onInternetRadioStationSelected = { send(NaviampCoreCommand.Home.SelectInternetRadio(it)) },
            onMixBuilderSelected = { send(NaviampCoreCommand.Home.SelectMixBuilder(it)) },
            onStationSelected = { send(NaviampCoreCommand.Home.SelectStation(it)) },
            onSonicDiscoveryTrackAction = { send(NaviampCoreCommand.Home.SonicTrackAction(it)) },
            onRecentlyPlayedTrackAction = { send(NaviampCoreCommand.Home.RecentTrackAction(it)) },
            onCollectionSelected = { send(NaviampCoreCommand.Home.OpenCollection(it)) },
            onCollectionBack = { send(NaviampCoreCommand.Home.CloseCollection) },
            onCollectionPageLayoutChanged = { sectionId, layout ->
                send(NaviampCoreCommand.Settings.ChangeHomeSectionPageLayout(sectionId, layout))
            },
        ),
        mediaActions = NaviampMediaActions(
            onTrackAction = { send(NaviampCoreCommand.Media.TrackAction(it)) },
            onMediaItemAction = { send(NaviampCoreCommand.Media.ItemAction(it)) },
        ),
        nowPlayingActions = NaviampNowPlayingActions(
            onFindInAurral = { source, station, metadata -> send(NaviampCoreCommand.Home.FindInAurral(source, radioId = station, radioMetadata = metadata)) },
            onPlaybackAction = { send(NaviampCoreCommand.NowPlaying.Playback(it)) },
            onDisplayAction = { send(NaviampCoreCommand.NowPlaying.Display(it)) },
            onCurrentTrackAction = { send(NaviampCoreCommand.NowPlaying.CurrentTrack(it)) },
            onQueueAction = { send(NaviampCoreCommand.NowPlaying.Queue(it)) },
            onSleepTimerAction = { send(NaviampCoreCommand.NowPlaying.SleepTimer(it)) },
            onSelectionAction = { send(NaviampCoreCommand.NowPlaying.Selection(it)) },
            onQueueItemAction = { send(NaviampCoreCommand.NowPlaying.QueueItem(it)) },
            onPlaylistMembershipToggled = { send(NaviampCoreCommand.NowPlaying.TogglePlaylistMembership(it)) },
            onMembershipPlaylistCreated = { send(NaviampCoreCommand.NowPlaying.CreateMembershipPlaylist(it)) },
            onPlaylistMembershipRetried = { send(NaviampCoreCommand.NowPlaying.RetryPlaylistMembership) },
            onPlaylistMembershipApplied = { send(NaviampCoreCommand.NowPlaying.ApplyPlaylistMembership) },
            onPlaylistMembershipDismissed = { send(NaviampCoreCommand.NowPlaying.DismissPlaylistMembership) },
            onPlaySomethingNew = { send(NaviampCoreCommand.Home.PlaySomethingNew) },
        ),
        connectActions = connectActions,
    )

    val settingsSync = NaviampSettingsSyncActions(
        onDirectoryChanged = { send(NaviampCoreCommand.SettingsSync.ChangeDirectory(it)) },
        onDirectorySelectedForImport = { send(NaviampCoreCommand.SettingsSync.SelectImportDirectory(it)) },
        onAutoExportChanged = { send(NaviampCoreCommand.SettingsSync.ChangeAutoExport(it)) },
        onExport = { send(NaviampCoreCommand.SettingsSync.Export) },
        onImport = { send(NaviampCoreCommand.SettingsSync.Import) },
        onImportFile = if (availability.importFile) ({ send(NaviampCoreCommand.SettingsSync.ImportFile) }) else null,
        onChooseFolder = if (availability.chooseSyncFolder) ({ send(NaviampCoreCommand.SettingsSync.ChooseFolder) }) else null,
        onImportFolder = if (availability.importFolder) ({ send(NaviampCoreCommand.SettingsSync.ImportFolder) }) else null,
        onExportFolder = if (availability.exportFolder) ({ send(NaviampCoreCommand.SettingsSync.ExportFolder) }) else null,
    )

    return NaviampCoreActions(shell = shell, settingsSync = settingsSync)
}
