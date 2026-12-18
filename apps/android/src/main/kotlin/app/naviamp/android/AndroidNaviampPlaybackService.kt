package app.naviamp.android

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Bundle
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.media.MediaBrowserServiceCompat
import androidx.media.MediaSessionManager
import androidx.media.utils.MediaConstants
import app.naviamp.presentation.NaviampCoreExternalPlaybackBridge
import app.naviamp.presentation.NaviampExternalMediaItem
import app.naviamp.presentation.NaviampExternalMediaRootId
import app.naviamp.presentation.NaviampExternalPlaybackSnapshot
import app.naviamp.presentation.NaviampExternalPlaybackPublicationPlanner
import app.naviamp.presentation.NaviampPlaybackServicePresentationCoordinator
import app.naviamp.presentation.NaviampExternalPlaybackState
import app.naviamp.presentation.NaviampExternalTransportAction
import app.naviamp.presentation.NaviampExternalQueueId
import app.naviamp.presentation.NaviampExternalPlaylistsId
import app.naviamp.presentation.NaviampExternalRadioId
import app.naviamp.presentation.NaviampExternalRecentAlbumsId
import app.naviamp.presentation.NaviampExternalRecentTracksId
import app.naviamp.presentation.automotiveQueue
import app.naviamp.presentation.voiceFailure
import app.naviamp.ui.NaviampRepeatMode
import app.naviamp.ui.NaviampExternalPlaybackAction
import app.naviamp.ui.NaviampExternalPlaybackLabels
import app.naviamp.ui.NaviampExternalTransportLabel
import app.naviamp.ui.naviampExternalPlaybackLabelUpdates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Android MediaSession, foreground notification, and Android Auto API boundary. */
class AndroidNaviampPlaybackService : MediaBrowserServiceCompat() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var session: MediaSessionCompat
    private var bridge: NaviampCoreExternalPlaybackBridge? = null
    private var snapshot = NaviampExternalPlaybackSnapshot()
    private var snapshotJob: Job? = null
    private var labels: NaviampExternalPlaybackLabels? = null
    /** The last voice failure; a PlaybackState is replaced whole, so every rebuild must carry it. */
    private var voiceError: Pair<Int, String>? = null
    private val publicationPlanner = NaviampExternalPlaybackPublicationPlanner()
    private val presentation = NaviampPlaybackServicePresentationCoordinator(
        establish = { startForeground(NotificationId, notification(it)) },
        update = ::updateMediaNotification,
        remove = { stopForeground(STOP_FOREGROUND_REMOVE) },
    )

    override fun onCreate() {
        super.onCreate()
        AndroidNaviampApplicationRuntime.get(this)
        ensureNotificationChannel()
        session = MediaSessionCompat(this, MediaSessionTag).apply {
            setCallback(mediaSessionCallback())
        }
        sessionToken = session.sessionToken
        attachBridge()
        scope.launch {
            naviampExternalPlaybackLabelUpdates().collect { next ->
                labels = next
                describeNotificationChannel(next)
                notifyChildrenChanged(NaviampExternalMediaRootId)
                publishSessionContent(snapshot)
                publishPlaybackState(snapshot)
                presentation.publish(snapshot, notificationChanged = true)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.getBooleanExtra(IntentExtraForegroundStart, false) == true) {
            presentation.startRequested(snapshot)
        }
        attachBridge()
        when (intent?.action) {
            ActionPlayPause -> bridge?.playPause()
            ActionPrevious -> bridge?.previous()
            ActionNext -> bridge?.next()
            ActionFavorite -> bridge?.toggleFavorite()
            ActionStop -> bridge?.stop()
            ActionReleaseForeground -> releaseForeground()
            ActionRefresh, null -> publish(snapshot)
        }
        return START_STICKY
    }

    override fun onGetRoot(
        clientPackageName: String,
        clientUid: Int,
        rootHints: Bundle?,
    ): BrowserRoot? {
        val remote = MediaSessionManager.RemoteUserInfo(clientPackageName, -1, clientUid)
        val trusted = clientUid == applicationInfo.uid ||
            MediaSessionManager.getSessionManager(this).isTrustedForMediaControl(remote)
        if (!trusted) return null
        attachBridge()
        return BrowserRoot(
            NaviampExternalMediaRootId,
            Bundle().apply {
                putBoolean(MediaConstants.BROWSER_SERVICE_EXTRAS_KEY_SEARCH_SUPPORTED, true)
            },
        )
    }

    override fun onLoadChildren(
        parentId: String,
        result: Result<MutableList<MediaBrowserCompat.MediaItem>>,
    ) {
        result.detach()
        scope.launch { result.sendResult(children(parentId)) }
    }

    override fun onLoadChildren(
        parentId: String,
        result: Result<MutableList<MediaBrowserCompat.MediaItem>>,
        options: Bundle,
    ) {
        result.detach()
        scope.launch { result.sendResult(children(parentId).paginated(options)) }
    }

    override fun onSearch(
        query: String,
        extras: Bundle?,
        result: Result<MutableList<MediaBrowserCompat.MediaItem>>,
    ) {
        val matches = bridge?.search(query).orEmpty().map(::playableItem).toMutableList()
        result.sendResult(matches)
    }

    override fun onDestroy() {
        snapshotJob?.cancel()
        session.setCallback(null)
        session.release()
        scope.cancel()
        super.onDestroy()
    }

    private fun attachBridge() {
        val available = AndroidNaviampPlaybackRuntime.bridge() ?: return
        if (bridge === available) return
        bridge = available
        snapshotJob?.cancel()
        publicationPlanner.reset()
        snapshot = available.snapshot()
        snapshotJob = scope.launch {
            available.snapshots.collectLatest(::publish)
        }
        publish(snapshot)
    }

    private fun publish(next: NaviampExternalPlaybackSnapshot) {
        snapshot = next
        val publication = publicationPlanner.plan(next)
        if (publication.sessionContent) publishSessionContent(next)
        if (publication.playbackState) {
            // A real playback change supersedes a reported voice failure; a label refresh does not.
            voiceError = null
            publishPlaybackState(next)
        }
        if (publication.browseCatalog) {
            notifyChildrenChanged(NaviampExternalMediaRootId)
            notifyChildrenChanged(NaviampExternalQueueId)
            notifyChildrenChanged(NaviampExternalRecentTracksId)
            notifyChildrenChanged(NaviampExternalRecentAlbumsId)
            notifyChildrenChanged(NaviampExternalPlaylistsId)
            notifyChildrenChanged(NaviampExternalRadioId)
        }
        presentation.publish(next, publication.notification)

        // AndroidNaviampPlaybackLifecycle applies Core's grace-period retention decision and
        // stops this service after stable idle. Stopping directly from a transient idle snapshot
        // tears down the MediaSession between tracks and makes its background restart illegal.
    }

    private fun publishSessionContent(value: NaviampExternalPlaybackSnapshot) {
        val current = value.current
        val artworkUri = current?.artworkUrl?.let { AndroidNaviampArtworkProvider.uriFor(this, it).toString() }
        session.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, current?.mediaId)
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, current?.title.orEmpty())
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, current?.subtitle.orEmpty())
                .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, current?.description.orEmpty())
                .apply {
                    value.durationMillis?.let { putLong(MediaMetadataCompat.METADATA_KEY_DURATION, it) }
                    artworkUri?.let {
                        putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON_URI, it)
                        putString(MediaMetadataCompat.METADATA_KEY_ART_URI, it)
                        putString(MediaMetadataCompat.METADATA_KEY_ALBUM_ART_URI, it)
                    }
                }
                .build(),
        )
        session.setQueue(value.automotiveQueue().mapIndexed { index, item ->
            MediaSessionCompat.QueueItem(item.description(), item.queueIndex?.toLong() ?: index.toLong())
        })
        session.setQueueTitle(labels?.queueTitle)
    }

    private fun publishPlaybackState(value: NaviampExternalPlaybackSnapshot) {
        session.setExtras(Bundle().apply {
            putBoolean(MediaConstants.SESSION_EXTRAS_KEY_SLOT_RESERVATION_SKIP_TO_PREV, value.reserveTransportSlots)
            putBoolean(MediaConstants.SESSION_EXTRAS_KEY_SLOT_RESERVATION_SKIP_TO_NEXT, value.reserveTransportSlots)
        })
        session.setPlaybackState(playbackState(value))
        session.setShuffleMode(
            if (value.shuffleActive) PlaybackStateCompat.SHUFFLE_MODE_ALL else PlaybackStateCompat.SHUFFLE_MODE_NONE,
        )
        session.setRepeatMode(
            when (value.repeatMode) {
                NaviampRepeatMode.Off -> PlaybackStateCompat.REPEAT_MODE_NONE
                NaviampRepeatMode.Queue -> PlaybackStateCompat.REPEAT_MODE_ALL
                NaviampRepeatMode.Track -> PlaybackStateCompat.REPEAT_MODE_ONE
            },
        )
        session.isActive = value.shouldRetainPlaybackService
    }

    private fun playbackState(value: NaviampExternalPlaybackSnapshot): PlaybackStateCompat =
        PlaybackStateCompat.Builder()
            .setActions(value.androidPlaybackActions())
            .apply {
                value.customActions.forEach { action ->
                    val label = labels?.actions?.get(action) ?: return@forEach
                    addCustomAction(action.androidCustomActionId(), label, action.androidCustomActionIcon())
                }
            }
            .setState(
                when (value.state) {
                    NaviampExternalPlaybackState.Idle -> PlaybackStateCompat.STATE_STOPPED
                    NaviampExternalPlaybackState.Loading -> PlaybackStateCompat.STATE_BUFFERING
                    NaviampExternalPlaybackState.Playing -> PlaybackStateCompat.STATE_PLAYING
                    NaviampExternalPlaybackState.Paused -> PlaybackStateCompat.STATE_PAUSED
                },
                value.positionMillis ?: PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN,
                if (value.state == NaviampExternalPlaybackState.Playing) 1f else 0f,
            )
            .setActiveQueueItemId(value.currentQueueIndex.toLong())
            .apply {
                val (code, message) = voiceError ?: return@apply
                setErrorMessage(code, message)
                if (value.current == null) {
                    setState(PlaybackStateCompat.STATE_ERROR, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, 0f)
                }
            }
            .build()

    private fun mediaSessionCallback() = object : MediaSessionCompat.Callback() {
        override fun onPlay() = bridge?.play() ?: Unit
        override fun onPause() = bridge?.pause() ?: Unit
        override fun onStop() = bridge?.stop() ?: Unit
        override fun onSkipToPrevious() = bridge?.previous() ?: Unit
        override fun onSkipToNext() = bridge?.next() ?: Unit
        override fun onSkipToQueueItem(id: Long) = bridge?.selectQueueItem(id.toInt()) ?: Unit
        override fun onSeekTo(pos: Long) = bridge?.seekTo(pos) ?: Unit
        override fun onRewind() = bridge?.rewind() ?: Unit
        override fun onFastForward() = bridge?.fastForward() ?: Unit
        override fun onSetShuffleMode(shuffleMode: Int) {
            bridge?.setShuffleActive(shuffleMode != PlaybackStateCompat.SHUFFLE_MODE_NONE)
        }
        override fun onSetRepeatMode(repeatMode: Int) {
            val requested = when (repeatMode) {
                PlaybackStateCompat.REPEAT_MODE_ONE -> NaviampRepeatMode.Track
                PlaybackStateCompat.REPEAT_MODE_ALL,
                PlaybackStateCompat.REPEAT_MODE_GROUP,
                -> NaviampRepeatMode.Queue
                else -> NaviampRepeatMode.Off
            }
            bridge?.setRepeatMode(requested)
        }
        override fun onCustomAction(action: String, extras: Bundle?) {
            when (action) {
                CustomActionRadio -> bridge?.startRadio()
                CustomActionFavorite -> bridge?.toggleFavorite()
                CustomActionShuffle -> bridge?.toggleShuffle()
                CustomActionRepeat -> bridge?.cycleRepeatMode()
            }
        }
        override fun onPlayFromMediaId(mediaId: String, extras: Bundle?) {
            bridge?.playMediaId(mediaId)
        }
        // Assistant and Android Auto voice requests. Core interprets, resolves and plays; this
        // callback only reports Core's failure sentence through the MediaSession error state.
        override fun onPlayFromSearch(query: String?, extras: Bundle?) {
            val available = bridge ?: return
            scope.launch {
                val outcome = available.playVoiceRequest(androidVoicePlayRequest(query, extras))
                val failure = outcome.result.status.voiceFailure() ?: return@launch
                reportVoiceFailure(failure.androidPlaybackErrorCode(), outcome.errorMessage.orEmpty())
            }
        }
    }

    /**
     * MediaSession error reporting: with nothing loaded the request failed outright (STATE_ERROR,
     * which assistants speak); otherwise the current playback continues and the message is shown
     * as a non-fatal error. It stays until the next real playback change; a label refresh after a
     * fresh bind rebuilds the state with it rather than erasing it before the caller reads it.
     */
    private fun reportVoiceFailure(code: Int, message: String) {
        voiceError = code to message
        session.setPlaybackState(playbackState(snapshot))
    }

    private suspend fun children(parentId: String): MutableList<MediaBrowserCompat.MediaItem> =
        bridge?.browseChildren(parentId).orEmpty().map { item ->
            if (item.playable) playableItem(item) else browsableItem(item.mediaId, item.title, item.subtitle)
        }.toMutableList()

    // Every notification built below has MediaStyle and this service's MediaSession token.
    // Android exempts media-session notifications from POST_NOTIFICATIONS, including updates.
    // https://developer.android.com/develop/ui/compose/notifications/notification-permission#media-sessions
    @SuppressLint("NotificationPermission")
    private fun updateMediaNotification(value: NaviampExternalPlaybackSnapshot) {
        getSystemService(NotificationManager::class.java).notify(NotificationId, notification(value))
    }

    private fun notification(value: NaviampExternalPlaybackSnapshot): Notification {
        val current = value.current
        val playPause = if (value.state == NaviampExternalPlaybackState.Playing) {
            notificationAction(ActionPlayPause, android.R.drawable.ic_media_pause, transportLabel(NaviampExternalTransportLabel.Pause))
        } else {
            notificationAction(ActionPlayPause, android.R.drawable.ic_media_play, transportLabel(NaviampExternalTransportLabel.Play))
        }
        return Notification.Builder(this, NotificationChannelId)
            .setContentTitle(current?.title ?: "Naviamp")
            .setContentText(current?.subtitle ?: labels?.playback.orEmpty())
            .setSubText(current?.description?.takeIf(String::isNotBlank))
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(contentIntent())
            .setDeleteIntent(servicePendingIntent(ActionStop, 5))
            .addAction(notificationAction(ActionPrevious, android.R.drawable.ic_media_previous, transportLabel(NaviampExternalTransportLabel.Previous)))
            .addAction(playPause)
            .addAction(notificationAction(ActionNext, android.R.drawable.ic_media_next, transportLabel(NaviampExternalTransportLabel.Next)))
            .addAction(
                notificationAction(
                    ActionFavorite,
                    if (value.favorite) R.drawable.ic_favorite_filled_24 else R.drawable.ic_favorite_24,
                    labels?.actions?.get(
                        if (value.favorite) NaviampExternalPlaybackAction.Unfavorite else NaviampExternalPlaybackAction.Favorite,
                    ).orEmpty(),
                ),
            )
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(session.sessionToken.token as android.media.session.MediaSession.Token)
                    .setShowActionsInCompactView(0, 1, 2),
            )
            .setOngoing(value.state == NaviampExternalPlaybackState.Playing)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .build()
    }

    private fun transportLabel(label: NaviampExternalTransportLabel): String = labels?.transport?.get(label).orEmpty()

    private fun notificationAction(action: String, icon: Int, title: String): Notification.Action =
        Notification.Action.Builder(
            Icon.createWithResource(this, icon),
            title,
            servicePendingIntent(action, action.hashCode()),
        ).build()

    private fun servicePendingIntent(action: String, requestCode: Int): PendingIntent =
        PendingIntent.getService(
            this,
            requestCode,
            naviampPlaybackServiceIntent(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun contentIntent(): PendingIntent {
        val launch = packageManager.getLaunchIntentForPackage(packageName)
            ?: Intent(Intent.ACTION_MAIN).setPackage(packageName)
        launch.putExtra(IntentExtraOpenNowPlaying, true)
        return PendingIntent.getActivity(
            this,
            0,
            launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun releaseForeground() {
        presentation.release()
    }

    // A foreground notification needs its channel before the shared labels load. On a first install
    // the app name holds its place; describeNotificationChannel renames it in the selected language.
    private fun ensureNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(NotificationChannelId) == null) {
            createNotificationChannel(applicationInfo.loadLabel(packageManager), null)
        }
    }

    // Re-creating a channel with the same ID updates its name and description in system settings.
    private fun describeNotificationChannel(labels: NaviampExternalPlaybackLabels) {
        if (labels.playback.isNotBlank()) createNotificationChannel(labels.playback, labels.notificationChannelDescription)
    }

    private fun createNotificationChannel(name: CharSequence, description: String?) {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(NotificationChannelId, name, NotificationManager.IMPORTANCE_LOW).apply {
                this.description = description
                setShowBadge(false)
            },
        )
    }

    private fun NaviampExternalMediaItem.description(): MediaDescriptionCompat =
        MediaDescriptionCompat.Builder()
            .setMediaId(mediaId)
            .setTitle(title)
            .setSubtitle(subtitle)
            .setDescription(this.description)
            .apply {
                artworkUrl?.let { setIconUri(AndroidNaviampArtworkProvider.uriFor(this@AndroidNaviampPlaybackService, it)) }
            }
            .build()

    private fun playableItem(item: NaviampExternalMediaItem) = MediaBrowserCompat.MediaItem(
        item.description(),
        MediaBrowserCompat.MediaItem.FLAG_PLAYABLE,
    )

    private fun browsableItem(id: String, title: String, subtitle: String) = MediaBrowserCompat.MediaItem(
        MediaDescriptionCompat.Builder().setMediaId(id).setTitle(title).setSubtitle(subtitle).build(),
        MediaBrowserCompat.MediaItem.FLAG_BROWSABLE,
    )

    private fun MutableList<MediaBrowserCompat.MediaItem>.paginated(options: Bundle): MutableList<MediaBrowserCompat.MediaItem> {
        val page = options.getInt(MediaBrowserCompat.EXTRA_PAGE, -1)
        val size = options.getInt(MediaBrowserCompat.EXTRA_PAGE_SIZE, -1)
        if (page < 0 || size <= 0) return this
        val start = page * size
        if (start !in indices) return mutableListOf()
        return subList(start, (start + size).coerceAtMost(this.size)).toMutableList()
    }

    companion object {
        internal const val ActionRefresh = "app.naviamp.android.v2.action.REFRESH_PLAYBACK"
        private const val IntentExtraForegroundStart = "app.naviamp.android.v2.extra.FOREGROUND_START"
        internal const val ActionReleaseForeground = "app.naviamp.android.v2.action.RELEASE_FOREGROUND"
        private const val ActionPlayPause = "app.naviamp.android.v2.action.PLAY_PAUSE"
        private const val ActionPrevious = "app.naviamp.android.v2.action.PREVIOUS"
        private const val ActionNext = "app.naviamp.android.v2.action.NEXT"
        private const val ActionFavorite = "app.naviamp.android.v2.action.FAVORITE"
        private const val ActionStop = "app.naviamp.android.v2.action.STOP"
        private const val NotificationChannelId = "naviamp-playback-v2"
        private const val NotificationId = 2001
        private const val MediaSessionTag = "NaviampCorePlayback"
        internal const val CustomActionRadio = "app.naviamp.action.START_RADIO"
        internal const val CustomActionFavorite = "app.naviamp.action.FAVORITE"
        internal const val CustomActionShuffle = "app.naviamp.action.SHUFFLE"
        internal const val CustomActionRepeat = "app.naviamp.action.REPEAT"

        fun refreshIntent(context: Context): Intent = context.naviampPlaybackServiceIntent(ActionRefresh)
        fun foregroundStartIntent(context: Context): Intent =
            refreshIntent(context).putExtra(IntentExtraForegroundStart, true)
        fun releaseForegroundIntent(context: Context): Intent =
            context.naviampPlaybackServiceIntent(ActionReleaseForeground)
    }
}

/** Only Android's MediaSession ABI constants belong here; availability/priority are in Core. */
internal fun NaviampExternalPlaybackSnapshot.androidPlaybackActions(): Long = transportActions.fold(0L) { flags, action ->
    flags or when (action) {
        NaviampExternalTransportAction.PlayFromMediaId -> PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID
        NaviampExternalTransportAction.PlayFromSearch -> PlaybackStateCompat.ACTION_PLAY_FROM_SEARCH
        NaviampExternalTransportAction.PlayPause -> PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_PAUSE or PlaybackStateCompat.ACTION_PLAY_PAUSE
        NaviampExternalTransportAction.Stop -> PlaybackStateCompat.ACTION_STOP
        NaviampExternalTransportAction.Seek -> PlaybackStateCompat.ACTION_SEEK_TO or PlaybackStateCompat.ACTION_REWIND or PlaybackStateCompat.ACTION_FAST_FORWARD
        NaviampExternalTransportAction.Previous -> PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
        NaviampExternalTransportAction.Next -> PlaybackStateCompat.ACTION_SKIP_TO_NEXT
        NaviampExternalTransportAction.SelectQueueItem -> PlaybackStateCompat.ACTION_SKIP_TO_QUEUE_ITEM
        NaviampExternalTransportAction.Shuffle -> PlaybackStateCompat.ACTION_SET_SHUFFLE_MODE
        NaviampExternalTransportAction.Repeat -> PlaybackStateCompat.ACTION_SET_REPEAT_MODE
    }
}

internal fun NaviampExternalPlaybackAction.androidCustomActionId(): String = when (this) {
    NaviampExternalPlaybackAction.StartRadio -> AndroidNaviampPlaybackService.CustomActionRadio
    NaviampExternalPlaybackAction.Favorite, NaviampExternalPlaybackAction.Unfavorite -> AndroidNaviampPlaybackService.CustomActionFavorite
    NaviampExternalPlaybackAction.ShuffleOn, NaviampExternalPlaybackAction.ShuffleOff -> AndroidNaviampPlaybackService.CustomActionShuffle
    NaviampExternalPlaybackAction.RepeatOff, NaviampExternalPlaybackAction.RepeatQueue, NaviampExternalPlaybackAction.RepeatTrack -> AndroidNaviampPlaybackService.CustomActionRepeat
}

internal fun NaviampExternalPlaybackAction.androidCustomActionIcon(): Int = when (this) {
    NaviampExternalPlaybackAction.StartRadio -> R.drawable.ic_radio_24
    NaviampExternalPlaybackAction.Favorite -> R.drawable.ic_favorite_24
    NaviampExternalPlaybackAction.Unfavorite -> R.drawable.ic_favorite_filled_24
    NaviampExternalPlaybackAction.ShuffleOn, NaviampExternalPlaybackAction.ShuffleOff -> R.drawable.ic_shuffle_24
    NaviampExternalPlaybackAction.RepeatOff -> R.drawable.ic_repeat_off_24
    NaviampExternalPlaybackAction.RepeatQueue -> R.drawable.ic_repeat_24
    NaviampExternalPlaybackAction.RepeatTrack -> R.drawable.ic_repeat_one_24
}
