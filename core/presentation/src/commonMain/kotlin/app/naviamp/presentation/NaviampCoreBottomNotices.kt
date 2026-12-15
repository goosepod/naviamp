package app.naviamp.presentation

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.naviamp.ui.NaviampBottomNoticeStack
import app.naviamp.ui.NaviampColors
import app.naviamp.ui.NaviampCrashNotice
import app.naviamp.ui.NaviampCrashNoticeActions
import app.naviamp.ui.NaviampNowPlayingNoticeClearance
import app.naviamp.ui.NaviampQueueUndoNotice
import app.naviamp.ui.NaviampRadioNotice
import app.naviamp.ui.NaviampSomethingNewNoticeBar
import app.naviamp.ui.NaviampStatusNoticeBar
import app.naviamp.ui.NaviampTimedNotice
import app.naviamp.ui.NaviampTimedNoticeRequest

/**
 * Every transient bottom notice Core publishes. They all render inside the one shared
 * [NaviampBottomNoticeStack], so the system navigation bar, side bars and keyboard never hide
 * a notice or its buttons. Add new bottom notices here, never as separate overlays.
 */
@Composable
internal fun NaviampCoreBottomNotices(
    overlays: NaviampCoreOverlayState,
    nowPlayingOpen: Boolean,
    nowPlayingControlsTop: Float?,
    dispatch: (NaviampCoreCommand) -> Unit,
    modifier: Modifier = Modifier,
    systemInsets: WindowInsets = WindowInsets.safeDrawing,
) {
    NaviampBottomNoticeStack(
        modifier,
        systemInsets = systemInsets,
        bottomClearance = if (nowPlayingOpen) NaviampNowPlayingNoticeClearance else 0.dp,
        avoidAboveInRoot = nowPlayingControlsTop.takeIf { nowPlayingOpen },
    ) {
        overlays.crashNotice?.let { notice ->
            NaviampCrashNotice(
                NaviampColors.Dark, notice,
                NaviampCrashNoticeActions(
                    onOpen = { dispatch(NaviampCoreCommand.Diagnostics.OpenCrashNotice) },
                    onDismiss = { dispatch(NaviampCoreCommand.Diagnostics.DismissCrashNotice) },
                ),
                modifier = Modifier.testTag("crash-notice"),
            )
        }
        // Offline discovery can report its source while the radio build reports its own outcome.
        overlays.somethingNewNotice?.let { notice ->
            NaviampSomethingNewNoticeBar(
                NaviampColors.Dark, notice, modifier = Modifier.testTag("something-new-notice"),
                onDismiss = { dispatch(NaviampCoreCommand.Home.DismissSomethingNewNotice) },
                onLifetime = { action, timeout -> dispatch(NaviampCoreCommand.Home.NoticeLifetime(
                    NaviampTimedNoticeRequest(NaviampTimedNotice.SomethingNew, action, timeout))) },
            )
        }
        overlays.radioNotice?.let { notice ->
            NaviampRadioNotice(
                NaviampColors.Dark, notice, modifier = Modifier.testTag("radio-notice"),
                onDismiss = { dispatch(NaviampCoreCommand.Settings.DismissRadioNotice) },
                onLifetime = { action, timeout -> dispatch(NaviampCoreCommand.Home.NoticeLifetime(
                    NaviampTimedNoticeRequest(NaviampTimedNotice.Radio, action, timeout))) },
            )
        }
        overlays.queueUndo?.let { undo ->
            NaviampQueueUndoNotice(NaviampColors.Dark, undo,
                onAction = { dispatch(NaviampCoreCommand.NowPlaying.QueueUndo(it)) })
        }
        overlays.status?.let { notice ->
            NaviampStatusNoticeBar(
                NaviampColors.Dark, notice,
                onDismiss = { dispatch(NaviampCoreCommand.Home.DismissStatusNotice(notice.id)) },
                onLifetime = { action, timeout -> dispatch(NaviampCoreCommand.Home.NoticeLifetime(
                    NaviampTimedNoticeRequest(NaviampTimedNotice.Status, action, timeout))) },
            )
        }
    }
}
