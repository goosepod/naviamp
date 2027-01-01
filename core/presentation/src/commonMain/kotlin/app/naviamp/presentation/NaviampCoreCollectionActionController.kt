package app.naviamp.presentation

import app.naviamp.domain.media.inAlbumOrder

import app.naviamp.domain.Album
import app.naviamp.domain.Artist
import app.naviamp.domain.Track
import app.naviamp.domain.popular.selectedMatch
import app.naviamp.domain.radio.RecentRadioAction
import app.naviamp.domain.radio.homeStationRadioAction
import app.naviamp.ui.NaviampAlbumDetailCommand
import app.naviamp.ui.NaviampArtistAlbumCommand
import app.naviamp.ui.NaviampArtistDetailCommand
import app.naviamp.ui.NaviampArtistMediaCommand
import app.naviamp.ui.NaviampMediaItemCommand
import app.naviamp.ui.SharedMediaItemUi

/** Owns album, artist, and Home-station actions independently of every platform host. */
class NaviampCoreCollectionActionController(
    private val providerSource: NaviampCoreMediaProviderSource,
    private val registry: NaviampCoreMediaRegistry,
    private val transactions: NaviampCoreMediaTransactions,
    private val mediaDetails: NaviampCoreMediaDetailController,
    private val playbackProfiles: NaviampCorePlaybackProfileController? = null,
    private val settings: NaviampCoreSettingsController? = null,
    /** Issues a resolved command through the full (Connect-aware) handler; local when absent. */
    private val issueResolvedCommand: (suspend (NaviampCoreCommand) -> Unit)? = null,
    /** Opens an artist outside the library in Aurral; false leaves it to the external page. */
    private val openSimilarInAurral: suspend (NaviampSimilarArtistInAurral) -> Boolean = { false },
    /** Items of the saved lists, whose rows can be gone from the page while a menu or a detail page still has them. */
    private val savedAlbum: suspend (String) -> Album? = { null },
    private val savedArtist: suspend (String) -> Artist? = { null },
) : NaviampCoreCommandController {
    override fun dispatch(command: NaviampCoreCommand): NaviampCoreImmediateCommandResult = when (command) {
        is NaviampCoreCommand.Home.SelectStation ->
            if (command.station.id == app.naviamp.domain.home.HomeStationSomethingNew) NaviampCoreImmediateCommandResult.Unhandled
            else NaviampCoreImmediateCommandResult.Deferred
        is NaviampCoreCommand.Home.StartAlbumMix,
        is NaviampCoreCommand.Detail.Album,
        -> NaviampCoreImmediateCommandResult.Deferred
        is NaviampCoreCommand.Detail.Artist -> NaviampCoreImmediateCommandResult.Deferred
        is NaviampCoreCommand.Detail.ArtistAlbum ->
            if (command.request.command == NaviampArtistAlbumCommand.Select) NaviampCoreImmediateCommandResult.Unhandled
            else NaviampCoreImmediateCommandResult.Deferred
        is NaviampCoreCommand.Media.ItemAction -> when (val item = command.request.command) {
            is NaviampMediaItemCommand.Album ->
                if (item.command == NaviampArtistAlbumCommand.Select) NaviampCoreImmediateCommandResult.Unhandled
                else NaviampCoreImmediateCommandResult.Deferred
            is NaviampMediaItemCommand.Artist ->
                if (item.command == NaviampArtistMediaCommand.Select) NaviampCoreImmediateCommandResult.Unhandled
                else NaviampCoreImmediateCommandResult.Deferred
            NaviampMediaItemCommand.PlayAlbum,
            NaviampMediaItemCommand.PlayAlbumMix,
            -> NaviampCoreImmediateCommandResult.Deferred
            is NaviampMediaItemCommand.Playlist -> NaviampCoreImmediateCommandResult.Unhandled
        }
        else -> NaviampCoreImmediateCommandResult.Unhandled
    }

    override suspend fun execute(command: NaviampCoreCommand): NaviampCoreCommandResult? {
        when (command) {
            is NaviampCoreCommand.Home.SelectStation -> executeStation(command.station.id)
            is NaviampCoreCommand.Home.StartAlbumMix -> transactions.startAlbumMix(command.album, command.seed)
            is NaviampCoreCommand.Detail.Album -> executeAlbum(command.request.album, command.request.command)
            is NaviampCoreCommand.Detail.Artist -> executeArtist(command.request.artist.id, command.request.artist, command.request.command)
            is NaviampCoreCommand.Detail.ArtistAlbum -> executeAlbum(command.request.album, command.request.command)
            is NaviampCoreCommand.Media.ItemAction -> when (val item = command.request.command) {
                is NaviampMediaItemCommand.Album -> executeAlbum(command.request.item, item.command)
                is NaviampMediaItemCommand.Artist -> executeArtistMedia(command.request.item.id, command.request.item, item.command)
                NaviampMediaItemCommand.PlayAlbum -> playAlbum(command.request.item.id)
                NaviampMediaItemCommand.PlayAlbumMix -> playAlbumMix(command.request.item.id)
                is NaviampMediaItemCommand.Playlist -> return null
            }
            else -> return null
        }
        return NaviampCoreCommandResult.Completed
    }

    private suspend fun executeStation(id: String) {
        when (val action = homeStationRadioAction(id)) {
            RecentRadioAction.PlayLibrary -> transactions.startLibraryRadio()
            RecentRadioAction.PlayRandomAlbum -> transactions.startRandomAlbumRadio()
            is RecentRadioAction.PlayGenre -> transactions.startGenreRadio(action.genre.name)
            is RecentRadioAction.PlayDecade -> transactions.startDecadeRadio(action.fromYear, action.toYear)
            is RecentRadioAction.PlayArtist -> transactions.startArtistRadio(action.artist)
            is RecentRadioAction.PlayAlbum -> transactions.startAlbumRadio(action.album)
            is RecentRadioAction.PlayTrack -> transactions.startTrackRadio(action.track)
            null -> transactions.publish(app.naviamp.ui.NaviampStatusMessage.ItemUnavailable)
        }
    }

    private suspend fun executeAlbum(item: SharedMediaItemUi, command: NaviampAlbumDetailCommand) {
        val album = album(item.id) ?: return transactions.publish(app.naviamp.ui.NaviampStatusMessage.ItemUnavailable)
        executeAlbum(album, item, command)
    }

    private suspend fun executeAlbum(item: SharedMediaItemUi, command: NaviampArtistAlbumCommand) {
        val album = album(item.id) ?: return transactions.publish(app.naviamp.ui.NaviampStatusMessage.ItemUnavailable)
        when (command) {
            NaviampArtistAlbumCommand.Select -> Unit
            NaviampArtistAlbumCommand.StartRadio -> transactions.startAlbumRadio(album)
            NaviampArtistAlbumCommand.Download -> albumTracks(album).also { transactions.downloadAlbum(album, it) }
            NaviampArtistAlbumCommand.AddToQueue -> transactions.addAlbumToQueue(album, albumTracks(album))
            is NaviampArtistAlbumCommand.AddToPlaylist -> transactions.addToPlaylist(albumTracks(album), command.choice)
            is NaviampArtistAlbumCommand.CreatePlaylistAndAdd -> transactions.createPlaylist(albumTracks(album), command.name)
            NaviampArtistAlbumCommand.ToggleFavorite -> transactions.toggleFavorite(album, item.favoriteActive)
        }
    }

    private suspend fun playAlbum(id: String) {
        val album = album(id) ?: return transactions.publish(app.naviamp.ui.NaviampStatusMessage.ItemUnavailable)
        transactions.playAlbum(album, albumTracks(album))
    }

    private suspend fun playAlbumMix(id: String) {
        val album = album(id) ?: return transactions.publish(app.naviamp.ui.NaviampStatusMessage.ItemUnavailable)
        val seed = transactions.albumMixSeed(album) ?: return
        val resolved = NaviampCoreCommand.Home.StartAlbumMix(album, seed)
        val issue = issueResolvedCommand
        if (issue != null) issue(resolved) else execute(resolved)
    }

    private suspend fun executeAlbum(album: Album, item: SharedMediaItemUi, command: NaviampAlbumDetailCommand) {
        when (command) {
            is NaviampAlbumDetailCommand.Play -> transactions.playAlbum(album, albumTracks(album), command.shuffle)
            NaviampAlbumDetailCommand.StartRadio -> transactions.startAlbumRadio(album)
            NaviampAlbumDetailCommand.Download -> albumTracks(album).also { transactions.downloadAlbum(album, it) }
            NaviampAlbumDetailCommand.AddToQueue -> transactions.addAlbumToQueue(album, albumTracks(album))
            is NaviampAlbumDetailCommand.AddToPlaylist -> transactions.addToPlaylist(albumTracks(album), command.choice)
            is NaviampAlbumDetailCommand.CreatePlaylistAndAdd -> transactions.createPlaylist(albumTracks(album), command.name)
            NaviampAlbumDetailCommand.ToggleFavorite -> transactions.toggleFavorite(album, item.favoriteActive)
            is NaviampAlbumDetailCommand.SavePlaybackProfile ->
                playbackProfiles?.saveAlbumProfile(album.id.value, command.profile)
            is NaviampAlbumDetailCommand.SaveArtworkPreference ->
                settings?.saveAlbumArtworkPreference(album.id.value, command.preference)
        }
    }

    private suspend fun executeArtist(id: String, item: SharedMediaItemUi, command: NaviampArtistDetailCommand) {
        val artist = artist(id) ?: return transactions.publish(app.naviamp.ui.NaviampStatusMessage.ItemUnavailable)
        when (command) {
            is NaviampArtistDetailCommand.PlayCatalog -> transactions.play(catalogTracks(command.albums), shuffle = command.shuffle)
            NaviampArtistDetailCommand.StartRadio -> transactions.startArtistRadio(artist)
            NaviampArtistDetailCommand.AddToQueue -> transactions.addToQueue(catalogTracks())
            is NaviampArtistDetailCommand.AddToPlaylist -> transactions.addToPlaylist(catalogTracks(), command.choice)
            is NaviampArtistDetailCommand.CreatePlaylistAndAdd -> transactions.createPlaylist(catalogTracks(), command.name)
            NaviampArtistDetailCommand.ToggleFavorite -> transactions.toggleFavorite(artist, item.favoriteActive)
            NaviampArtistDetailCommand.PlayPopular -> transactions.play(registry.artistPopularTracks)
            NaviampArtistDetailCommand.StartPopularRadio -> transactions.startPopularTracksRadio(registry.artistPopularTracks)
            NaviampArtistDetailCommand.AddPopularToQueue -> transactions.addToQueue(registry.artistPopularTracks)
            NaviampArtistDetailCommand.FindSimilar -> mediaDetails.toggleSimilarArtists(item)
            is NaviampArtistDetailCommand.SelectSimilar -> {
                val similar = registry.artistSimilarArtists.selectedMatch(command.artist.id, command.artist.localArtistId)
                val localArtist = similar?.matchedArtist
                val resolvedExternalUrl = similar?.candidate?.externalUrl ?: command.artist.externalUrl
                when {
                    localArtist != null -> mediaDetails.selectArtist(localArtist.toItem())
                    openSimilarInAurral(NaviampSimilarArtistInAurral(
                        originArtistId = id,
                        name = similar?.candidate?.name ?: command.artist.title,
                        musicBrainzId = similar?.candidate?.musicBrainzId,
                    )) -> Unit
                    resolvedExternalUrl != null -> transactions.openExternal(resolvedExternalUrl)
                    else -> transactions.publish(app.naviamp.ui.NaviampStatusMessage.ItemUnavailable)
                }
            }
            is NaviampArtistDetailCommand.OpenSimilarExternal -> transactions.openExternal(command.url)
        }
    }

    private suspend fun executeArtistMedia(id: String, item: SharedMediaItemUi, command: NaviampArtistMediaCommand) {
        val artist = artist(id) ?: return transactions.publish(app.naviamp.ui.NaviampStatusMessage.ItemUnavailable)
        when (command) {
            NaviampArtistMediaCommand.Select -> Unit
            NaviampArtistMediaCommand.StartRadio -> transactions.startArtistRadio(artist)
            NaviampArtistMediaCommand.FindSimilar -> mediaDetails.toggleSimilarArtists(item)
            NaviampArtistMediaCommand.AddToQueue -> transactions.addToQueue(artistTracks(artist))
            is NaviampArtistMediaCommand.AddToPlaylist -> transactions.addToPlaylist(artistTracks(artist), command.choice)
            is NaviampArtistMediaCommand.CreatePlaylistAndAdd -> transactions.createPlaylist(artistTracks(artist), command.name)
            NaviampArtistMediaCommand.ToggleFavorite -> transactions.toggleFavorite(artist, item.favoriteActive)
        }
    }

    private suspend fun album(id: String): Album? = registry.album(id) ?: savedAlbum(id)

    private suspend fun artist(id: String): Artist? = registry.artist(id) ?: savedArtist(id)

    private suspend fun albumTracks(album: Album): List<Track> =
        (registry.albumDetails?.takeIf { it.album.id == album.id }?.tracks
            ?: providerSource.current()?.album(album.id)?.tracks.orEmpty()).inAlbumOrder()

    private suspend fun catalogTracks(items: List<SharedMediaItemUi> = registry.artistDetails?.albums.orEmpty().map {
        SharedMediaItemUi(it.id.value, it.title, it.artistName)
    }): List<Track> = items.mapNotNull { album(it.id) }.flatMap { albumTracks(it) }

    private suspend fun artistTracks(artist: Artist): List<Track> {
        val albums = registry.artistDetails?.takeIf { it.artist.id == artist.id }?.albums
            ?: providerSource.current()?.artist(artist.id)?.albums.orEmpty()
        return albums.flatMap { albumTracks(it) }
    }

    private fun Artist.toItem() = SharedMediaItemUi(id.value, name, "")
}
