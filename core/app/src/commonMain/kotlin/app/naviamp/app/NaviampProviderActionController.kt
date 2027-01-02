package app.naviamp.app

import app.naviamp.domain.AlbumId
import app.naviamp.domain.AlbumInfo
import app.naviamp.domain.ArtistId
import app.naviamp.domain.TrackId
import app.naviamp.domain.diagnostics.NaviampDiagnosticCode
import app.naviamp.domain.diagnostics.NaviampLog
import app.naviamp.domain.diagnostics.NaviampLogField
import app.naviamp.domain.provider.AlphabeticalLibraryKind
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.PendingActionAlbumFavorite
import app.naviamp.domain.provider.PendingActionArtistFavorite
import app.naviamp.domain.provider.PendingActionSubmitListen
import app.naviamp.domain.provider.PendingActionTrackFavorite
import app.naviamp.domain.provider.PendingProviderActionRepository
import app.naviamp.domain.provider.ProviderFailureKind
import app.naviamp.domain.provider.UnsentChangeResult
import app.naviamp.domain.provider.UnsentChangeSender
import app.naviamp.domain.provider.providerFailureKind
import app.naviamp.domain.provider.requestOr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Coordinates provider mutations that can be sent later after an offline or failed request. */
class NaviampProviderActionController(
    private val repository: PendingProviderActionRepository,
    /** Returns when the hearts of earlier versions are saved, or could not be. What the server answers must come after them. */
    private val awaitSavedHearts: suspend () -> Unit = {},
    nowEpochMillis: () -> Long,
) {
    private val sender = UnsentChangeSender(repository, nowEpochMillis)

    /** Makes looking for a listen and storing it one step. It is never held during a request. */
    private val listenStorage = Mutex()

    /** Tracks whose listens are stored locally but have not reached the server yet. */
    suspend fun pendingListenTrackIds(sourceId: String): Set<TrackId> =
        repository.pendingProviderActions(sourceId)
            .filter { it.actionType == PendingActionSubmitListen }
            .mapTo(mutableSetOf()) { TrackId(it.entityId) }

    /**
     * [offline]: while true, playback presence is not reported and listens and favorites are only
     * stored; [send] sends them once the connection is back.
     * [scope]: the app's. Listens are sent in it, so nobody waits for that.
     */
    fun offlineCapable(
        provider: MediaProvider,
        sourceId: String?,
        scope: CoroutineScope,
        offline: () -> Boolean = { false },
    ): MediaProvider =
        object : MediaProvider by provider {
            // Discovery reaches the network, so it pauses while offline; popular tracks keep the
            // provider's cache key, so saved ones still load.
            override val artistPopularTracksClient
                get() = provider.artistPopularTracksClient?.let { client ->
                    app.naviamp.domain.popular.OfflineAwareArtistPopularTracksClient(client, offline)
                }

            override val similarArtistsClient
                get() = if (offline()) null else provider.similarArtistsClient

            override suspend fun alphabeticalLibraryOffset(
                kind: AlphabeticalLibraryKind,
                letter: Char,
            ): Int? = provider.alphabeticalLibraryOffset(kind, letter)

            override suspend fun albumInfo(albumId: AlbumId): AlbumInfo? =
                provider.albumInfo(albumId)

            override suspend fun replacePlaylistTracks(
                playlistId: String,
                currentTrackIds: List<TrackId>,
                trackIds: List<TrackId>,
            ) {
                provider.replacePlaylistTracks(playlistId, currentTrackIds, trackIds)
            }

            override suspend fun reportNowPlaying(trackId: TrackId) {
                if (!offline()) provider.reportNowPlaying(trackId)
            }

            override suspend fun reportLegacyNowPlaying(trackId: TrackId) {
                if (!offline()) provider.reportLegacyNowPlaying(trackId)
            }

            override suspend fun reportPlaybackState(
                trackId: TrackId,
                state: app.naviamp.domain.provider.PlaybackReportState,
                positionSeconds: Double?,
                stream: app.naviamp.domain.StreamRequest?,
            ) {
                if (!offline()) provider.reportPlaybackState(trackId, state, positionSeconds, stream)
            }

            override suspend fun submitListen(trackId: TrackId, startedAtEpochMillis: Long) {
                if (sourceId == null) {
                    provider.submitListen(trackId, startedAtEpochMillis)
                    return
                }
                // Persist before the network effect, and before waiting for a run, so process death or offline
                // playback does not discard a qualifying listen. The timestamp distinguishes repeated plays.
                withContext(NonCancellable) {
                    listenStorage.withLock {
                        val pending = repository.pendingProviderActions(sourceId)
                        if (pending.none { it.actionType == PendingActionSubmitListen &&
                                it.entityId == trackId.value && it.longValue == startedAtEpochMillis }) {
                            repository.enqueuePendingProviderAction(sourceId, PendingActionSubmitListen,
                                trackId.value, longValue = startedAtEpochMillis)
                        }
                    }
                }
                if (!offline()) scope.launch { sendInBackground(sourceId, provider, offline) }
            }

            override suspend fun setTrackFavorite(trackId: TrackId, favorite: Boolean) {
                changeFavorite(sourceId, PendingActionTrackFavorite, trackId.value, favorite, isOffline = offline()) {
                    provider.setTrackFavorite(trackId, favorite)
                }
            }

            override suspend fun setArtistFavorite(artistId: ArtistId, favorite: Boolean) {
                changeFavorite(sourceId, PendingActionArtistFavorite, artistId.value, favorite, isOffline = offline()) {
                    provider.setArtistFavorite(artistId, favorite)
                }
            }

            override suspend fun setAlbumFavorite(albumId: AlbumId, favorite: Boolean) {
                changeFavorite(sourceId, PendingActionAlbumFavorite, albumId.value, favorite, isOffline = offline()) {
                    provider.setAlbumFavorite(albumId, favorite)
                }
            }
        }

    /**
     * Sends the stored changes of a server; see [UnsentChangeSender.send]. [provider] must not come from [offlineCapable],
     * which would wait for the very change that is being sent.
     */
    suspend fun send(
        sourceId: String,
        provider: MediaProvider,
        includesWaiting: Boolean = false,
        mayGiveUp: Boolean = false,
        mayGoOn: () -> Boolean = { true },
    ): UnsentChangeResult {
        awaitSavedHearts()
        return sender.send(sourceId, provider, includesWaiting, mayGiveUp, mayGoOn)
    }

    private suspend fun sendInBackground(sourceId: String, provider: MediaProvider, offline: () -> Boolean) = try {
        awaitSavedHearts()
        sender.sendWithoutResult(sourceId, provider, mayGoOn = { !offline() })
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        // What could not be sent is still stored, and the next run tries it.
        NaviampLog.warn(
            "unsentChange.storageFailed",
            "code" to NaviampLogField.Code(NaviampDiagnosticCode.UnsentChangesStorageFailed), throwable = failure,
        )
    }

    /** Has the server [change] the favorite, or stores it for later. Fails when the server does not have the item. */
    private suspend fun changeFavorite(
        sourceId: String?,
        actionType: String,
        entityId: String,
        favorite: Boolean,
        isOffline: Boolean,
        change: suspend () -> Unit,
    ) {
        if (sourceId == null) return change()
        suspend fun store() = repository.enqueuePendingProviderAction(
            sourceId, actionType, entityId, boolValue = favorite, replaceMatchingEntityAction = true,
        )
        if (isOffline) return store()
        sender.inOrder(sourceId, actionType, entityId) {
            val failure = requestOr<Exception?>(onFailure = { it }) { change(); null }
            when {
                // An older stored change would undo this one later.
                failure == null -> repository.deletePendingProviderActions(sourceId, actionType, entityId)
                providerFailureKind(failure) == ProviderFailureKind.Gone -> throw failure
                else -> store()
            }
        }
    }
}
