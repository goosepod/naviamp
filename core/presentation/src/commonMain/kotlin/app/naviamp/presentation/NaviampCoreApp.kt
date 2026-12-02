package app.naviamp.presentation

import androidx.compose.runtime.State
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import app.naviamp.ui.NaviampLocaleEnvironment
import app.naviamp.ui.NaviampApplicationUpdateChecker
import app.naviamp.ui.NaviampApplicationSurface
import app.naviamp.ui.LocalNaviampApplicationSurface
import app.naviamp.ui.NaviampBusyDialog
import app.naviamp.ui.resolve
import app.naviamp.ui.NaviampCastOutputUi
import app.naviamp.ui.defaultNaviampApplicationUpdateChecker
import app.naviamp.ui.NaviampDiagnosticsUi
import app.naviamp.ui.NaviampSharedAppShell
import app.naviamp.ui.NaviampStatsForNerdsDialog
import app.naviamp.ui.NaviampTelevisionAppShell
import app.naviamp.ui.SharedRoute
import kotlinx.coroutines.CoroutineScope
import app.naviamp.app.NaviampPlaybackOutputSelection
import app.naviamp.app.NaviampRemoteOutputKind
import app.naviamp.app.NaviampRemoteOutputPhase

/**
 * Complete, host-neutral input boundary for the Naviamp product.
 *
 * Platform clients may provide implementations of service contracts and native capability facts,
 * but they do not get a separate product composition model.
 */
data class NaviampCoreEnvironment(
    val services: NaviampCoreServices,
    val initialState: NaviampCoreInitialState = NaviampCoreInitialState(),
    val actionAvailability: NaviampCoreActionAvailability = NaviampCoreActionAvailability(),
    val applicationUpdateChecker: NaviampApplicationUpdateChecker? = defaultNaviampApplicationUpdateChecker(),
    val onAsyncFailure: (NaviampCoreCommand, Throwable) -> Unit = { command, cause ->
        throw IllegalStateException("Core command failed: $command", cause)
    },
)

/** Constructs the complete product for non-Compose hosts and tests. */
fun createNaviampCore(
    scope: CoroutineScope,
    environment: NaviampCoreEnvironment,
): NaviampCore = NaviampCore.create(
    scope = scope,
    services = environment.services,
    initialState = environment.initialState,
    actionAvailability = environment.actionAvailability,
    onAsyncFailure = environment.onAsyncFailure,
)

/** Constructs the complete product once for a thin host composition. */
@Composable
fun rememberNaviampCore(
    services: NaviampCoreServices,
    initialState: NaviampCoreInitialState = NaviampCoreInitialState(),
    actionAvailability: NaviampCoreActionAvailability = NaviampCoreActionAvailability(),
    lifecycle: NaviampCoreLifecycleController? = null,
    onAsyncFailure: (NaviampCoreCommand, Throwable) -> Unit = { command, cause ->
        throw IllegalStateException("Core command failed: $command", cause)
    },
): NaviampCore {
    val scope = rememberCoroutineScope()
    val core = remember(scope, services, initialState, actionAvailability, onAsyncFailure) {
        NaviampCore.create(
            scope = scope,
            services = services,
            initialState = initialState,
            actionAvailability = actionAvailability,
            onAsyncFailure = onAsyncFailure,
        )
    }
    DisposableEffect(core, lifecycle) {
        val detach = lifecycle?.attach(core::shutdown)
        onDispose { detach?.invoke(); core.close() }
    }
    return core
}

/** Renders a borrowed Core; its creator owns cleanup, independently of window lifetime. */
@Composable
fun NaviampCoreApp(
    core: NaviampCore,
    modifier: Modifier = Modifier,
    applicationSurface: NaviampApplicationSurface = NaviampApplicationSurface.Standard,
    windowController: app.naviamp.ui.NaviampWindowController? = null,
    screenAwakeEffect: app.naviamp.app.NaviampScreenAwakeEffect? = null,
    visualizerBandsProvider: () -> List<Float> = {
        core.state.value.shell.nowPlaying?.visualizerFrame?.bands.orEmpty()
    },
    applicationUpdateChecker: NaviampApplicationUpdateChecker? = null,
    /** The host's camera scanner for Connect QR codes (#715); null where there is no camera. */
    qrScanner: app.naviamp.ui.NaviampQrScanner? = null,
    statsForNerdsPresenter: @Composable (State<NaviampDiagnosticsUi>, () -> Unit) -> Unit = { diagnostics, close ->
        NaviampStatsForNerdsDialog(diagnostics.value, close)
    },
) {
    val state by core.state.collectAsState()
    NaviampDiscoveryAcquisitionRefresh(core, state)
    NaviampCoreSettingsStorageRefresh(
        core = core,
        visible = state.shell.shellChrome.selectedRoute == SharedRoute.Settings,
    )
    val playbackOutput by core.playbackOutputs.state.collectAsState()
    val selectedCast = (playbackOutput as? NaviampPlaybackOutputSelection.Remote)
        ?.takeIf { it.target.kind == NaviampRemoteOutputKind.Cast }
    val castOutput = NaviampCastOutputUi(
        available = core.castAvailable,
        selectedTargetName = selectedCast?.target?.displayName,
        selected = selectedCast != null,
        playbackActive = selectedCast?.playbackAuthorityActive == true,
        unavailable = selectedCast?.phase == NaviampRemoteOutputPhase.Unavailable,
    )
    LaunchedEffect(core, state.shell.connectionSettings.currentSourceId) {
        if (state.shell.connectionSettings.currentSourceId != null) {
            core.maintainProviderSession()
        }
    }
    NaviampLocaleEnvironment {
        NaviampScreenAwakeEnvironment(screenAwakeEffect, state.shell.general.interfaceSettings.keepScreenAwake) {
            val noticeAnchor = remember { app.naviamp.ui.NaviampNowPlayingNoticeAnchor() }
            CompositionLocalProvider(
                LocalNaviampApplicationSurface provides applicationSurface,
                app.naviamp.ui.LocalNaviampNowPlayingNoticeAnchor provides noticeAnchor,
                app.naviamp.ui.LocalNaviampQrScanner provides qrScanner,
            ) {
              Box(Modifier.fillMaxSize()) {
                app.naviamp.ui.NaviampWindowEnvironment(
                    controller = windowController,
                    platform = state.shell.capabilities.desktopShortcutPlatform,
                    overlayVisible = state.overlays.busyMessage != null || state.overlays.statsForNerdsVisible ||
                        state.overlays.debugReport != null,
                ) {
                    when (applicationSurface) {
                        NaviampApplicationSurface.Standard -> NaviampSharedAppShell(
                            modifier = modifier,
                            uiState = state.shell,
                            settingsSync = state.settingsSync,
                            playbackProgress = core.presentedPlaybackProgress,
                            visualizerBandsProvider = visualizerBandsProvider,
                            actions = core.actions.shell,
                            syncActions = core.actions.settingsSync,
                            applicationUpdateChecker = applicationUpdateChecker,
                            castOutput = castOutput,
                            onCastPicker = core::showCastPicker,
                            onCastSelectLocal = core::selectLocalPlayback,
                        )
                        NaviampApplicationSurface.Television -> NaviampTelevisionAppShell(
                            modifier = modifier,
                            uiState = state.shell,
                            settingsSync = state.settingsSync,
                            playbackProgress = core.presentedPlaybackProgress,
                            visualizerBandsProvider = visualizerBandsProvider,
                            actions = core.actions.shell,
                            syncActions = core.actions.settingsSync,
                        )
                    }
                }
                app.naviamp.ui.NaviampTypographyScope(state.shell.general.interfaceSettings) {
                    state.overlays.busyMessage?.let { message ->
                        NaviampBusyDialog(message.resolve())
                    }
                    app.naviamp.ui.NaviampBottomNoticeStack(
                        Modifier.align(Alignment.BottomCenter),
                        bottomClearance = if (state.shell.shellChrome.nowPlayingOpen) {
                            app.naviamp.ui.NaviampNowPlayingNoticeClearance
                        } else {
                            0.dp
                        },
                        avoidAboveInRoot = noticeAnchor.controlsTop.takeIf { state.shell.shellChrome.nowPlayingOpen },
                    ) {
                        state.overlays.crashNotice?.let { notice ->
                            app.naviamp.ui.NaviampCrashNotice(
                                app.naviamp.ui.NaviampColors.Dark, notice,
                                app.naviamp.ui.NaviampCrashNoticeActions(
                                    onOpen = { core.dispatch(NaviampCoreCommand.Diagnostics.OpenCrashNotice) },
                                    onDismiss = { core.dispatch(NaviampCoreCommand.Diagnostics.DismissCrashNotice) },
                                ),
                            )
                        }
                        // Offline discovery can report its source while the radio build reports its own outcome.
                        state.overlays.somethingNewNotice?.let { notice ->
                            app.naviamp.ui.NaviampSomethingNewNoticeBar(
                                app.naviamp.ui.NaviampColors.Dark, notice,
                                onDismiss = { core.dispatch(NaviampCoreCommand.Home.DismissSomethingNewNotice) },
                                onLifetime = { action, timeout -> core.dispatch(NaviampCoreCommand.Home.NoticeLifetime(
                                    app.naviamp.ui.NaviampTimedNoticeRequest(app.naviamp.ui.NaviampTimedNotice.SomethingNew, action, timeout))) },
                            )
                        }
                        state.overlays.radioNotice?.let { notice ->
                            app.naviamp.ui.NaviampRadioNotice(
                                app.naviamp.ui.NaviampColors.Dark, notice,
                                onDismiss = { core.dispatch(NaviampCoreCommand.Settings.DismissRadioNotice) },
                                onLifetime = { action, timeout -> core.dispatch(NaviampCoreCommand.Home.NoticeLifetime(
                                    app.naviamp.ui.NaviampTimedNoticeRequest(app.naviamp.ui.NaviampTimedNotice.Radio, action, timeout))) },
                            )
                        }
                        state.overlays.queueUndo?.let { undo ->
                            app.naviamp.ui.NaviampQueueUndoNotice(app.naviamp.ui.NaviampColors.Dark, undo,
                                onAction = { core.dispatch(NaviampCoreCommand.NowPlaying.QueueUndo(it)) })
                        }
                        state.overlays.status?.let { notice ->
                            app.naviamp.ui.NaviampStatusNoticeBar(
                                app.naviamp.ui.NaviampColors.Dark, notice,
                                onDismiss = { core.dispatch(NaviampCoreCommand.Home.DismissStatusNotice(notice.id)) },
                                onLifetime = { action, timeout -> core.dispatch(NaviampCoreCommand.Home.NoticeLifetime(
                                    app.naviamp.ui.NaviampTimedNoticeRequest(app.naviamp.ui.NaviampTimedNotice.Status, action, timeout))) },
                            )
                        }
                    }
                    val outputPicker by core.outputPickerState.collectAsState()
                    if (outputPicker.visible) app.naviamp.ui.NaviampPlaybackOutputPickerDialog(
                        outputPicker, core.outputPicker.actions,
                        interfaceSettings = state.shell.general.interfaceSettings,
                    )
                    if (state.overlays.statsForNerdsVisible) {
                        NaviampCoreDiagnosticsPresentation(core, statsForNerdsPresenter)
                    }
                    state.overlays.debugReport?.let { report ->
                        app.naviamp.ui.NaviampDebugReportContent(
                            app.naviamp.ui.NaviampColors.Dark, report,
                            app.naviamp.ui.NaviampDebugReportActions(
                                onClose = { core.dispatch(NaviampCoreCommand.Diagnostics.CloseReport) },
                                onShare = { id -> core.dispatch(NaviampCoreCommand.Diagnostics.ShareReport(id)) },
                            ),
                        )
                    }
                }
              }
            }
        }
    }
}

/** Pass unread state so an independent presentation reads updates in its own surface. */
@Composable
internal fun NaviampCoreDiagnosticsPresentation(
    core: NaviampCore,
    presenter: @Composable (State<NaviampDiagnosticsUi>, () -> Unit) -> Unit,
) {
    val updates = remember(core) { naviampCoreDiagnosticsUpdates(core::statsForNerdsDiagnostics) }
    val diagnostics = updates.collectAsState(remember(core) { core.statsForNerdsDiagnostics() })
    presenter(diagnostics, remember(core) { { core.dispatch(NaviampCoreCommand.Settings.CloseStats) } })
}

@Composable
internal fun NaviampCoreSettingsStorageRefresh(core: NaviampCore, visible: Boolean) {
    LaunchedEffect(core, visible) {
        if (visible) core.maintainSettingsStorage()
    }
}

/** The single product surface mounted unchanged by every thin platform client. */
@Composable
fun NaviampCoreHost(
    environment: NaviampCoreEnvironment,
    modifier: Modifier = Modifier,
    statsForNerdsPresenter: @Composable (State<NaviampDiagnosticsUi>, () -> Unit) -> Unit = { diagnostics, close ->
        NaviampStatsForNerdsDialog(diagnostics.value, close)
    },
) {
    val core = rememberNaviampCore(
        services = environment.services,
        initialState = environment.initialState,
        actionAvailability = environment.actionAvailability,
        onAsyncFailure = environment.onAsyncFailure,
    )
    NaviampCoreApp(
        core = core,
        modifier = modifier,
        applicationUpdateChecker = environment.applicationUpdateChecker,
        statsForNerdsPresenter = statsForNerdsPresenter,
    )
}
