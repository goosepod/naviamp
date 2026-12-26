package app.naviamp.ui

import app.naviamp.ui.generated.resources.settings_keep_screen_awake
import app.naviamp.ui.generated.resources.settings_keep_screen_awake_description
import app.naviamp.ui.generated.resources.settings_keep_screen_awake_failed

import app.naviamp.ui.generated.resources.connect_setup_code_consent
import app.naviamp.domain.settings.InterfaceLanguage
import app.naviamp.domain.settings.InterfaceFontFamily
import app.naviamp.domain.settings.InterfaceFontSize
import app.naviamp.domain.settings.withBundledFontFamily
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import app.naviamp.ui.generated.resources.*

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.foundation.focusable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import app.naviamp.domain.playback.ReplayGainMode
import app.naviamp.domain.settings.AppBackgroundStyle
import app.naviamp.domain.settings.AlbumSortOrder
import app.naviamp.domain.settings.ArtistPageStyle
import app.naviamp.domain.settings.AuroraTone
import app.naviamp.domain.settings.DefaultWaveformBucketCount
import app.naviamp.domain.settings.LyricsDisplayPreference
import app.naviamp.domain.settings.LyricsTimingPreference
import app.naviamp.domain.settings.MaxAlbumBlurRadiusDp
import app.naviamp.domain.settings.MaxWaveformBucketCount
import app.naviamp.domain.settings.MinAlbumBlurRadiusDp
import app.naviamp.domain.settings.MinWaveformBucketCount
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.PlaybackCrossfadeLengths
import app.naviamp.domain.settings.PlaybackTransitionChange
import app.naviamp.domain.settings.PlaybackTransitionResolution
import app.naviamp.domain.settings.proposeCrossfadeSeconds
import app.naviamp.domain.settings.proposeSampleRateMatching
import app.naviamp.domain.settings.resolve
import app.naviamp.domain.settings.SampleRateMatching
import app.naviamp.domain.settings.homeSectionPresentation

internal enum class TelevisionSettingsCategory(
    val label: org.jetbrains.compose.resources.StringResource,
    val subtitle: org.jetbrains.compose.resources.StringResource?,
    val icon: ImageVector,
) {
    Sources(Res.string.tv_sources, Res.string.tv_servers_and_music_libraries, NaviampIcons.Library),
    Home(Res.string.home_music_title, null, NaviampIcons.Home),
    Display(Res.string.tv_display, Res.string.tv_background_and_now_playing, NaviampIcons.Experience),
    Playback(Res.string.settings_category_playback_title, null, NaviampTransportIcons.Play),
    Lyrics(Res.string.settings_lyrics_title, null, NaviampTransportIcons.Lyrics),
    Devices(Res.string.settings_devices_title, null, NaviampIcons.Player),
    Diagnostics(Res.string.tv_diagnostics, Res.string.tv_connection_and_local_health, NaviampIcons.Bug),
    About(Res.string.settings_category_about_title, null, NaviampIcons.AppMark),
}

internal fun televisionSettingsCategories(controllersAvailable: Boolean): List<TelevisionSettingsCategory> =
    TelevisionSettingsCategory.entries.filter { category ->
        category != TelevisionSettingsCategory.Devices || controllersAvailable
    }

internal enum class TelevisionSettingsChoicePage(val setting: NaviampSettingId) {
    Language(NaviampSettingIds.AppLanguage),
    Font(NaviampSettingIds.AppearanceFont),
    Background(NaviampSettingIds.AppearanceBackground),
    AlbumSortOrder(NaviampSettingIds.LibraryAlbumSortOrder),
    ReplayGain(NaviampSettingIds.PlaybackLoudnessLeveling),
    SampleRateMatching(NaviampSettingIds.AudioQualitySampleRateMatching),
    Crossfade(NaviampSettingIds.PlaybackCrossfadeLength),
    SleepTimerFade(NaviampSettingIds.PlaybackSleepTimerFade),
    WaveformDensity(NaviampSettingIds.NowPlayingWaveformDetail),
    LyricsDownloadTiming(NaviampSettingIds.LyricsDownloadTiming),
    LyricsDisplayTiming(NaviampSettingIds.LyricsDisplayTiming),
    ;

    val category: TelevisionSettingsCategory
        get() = checkNotNull(NaviampSettingsCatalog.definition(setting)?.televisionCategory)
}

private sealed interface TelevisionSettingsPage {
    data object Root : TelevisionSettingsPage
    data class Category(val category: TelevisionSettingsCategory) : TelevisionSettingsPage
    data class Choice(val choice: TelevisionSettingsChoicePage) : TelevisionSettingsPage

    /** A choice from [choice] that cannot be saved until the user says how to settle it. */
    data class Conflict(
        val choice: TelevisionSettingsChoicePage,
        val change: PlaybackTransitionChange.NeedsChoice,
    ) : TelevisionSettingsPage
}

/** The page to show for [page] now: a page whose setting or category has gone gives way to its parent. */
private fun televisionSettingsAvailablePage(
    page: TelevisionSettingsPage,
    uiState: NaviampAppShellUiState,
): TelevisionSettingsPage {
    val choice = when (page) {
        TelevisionSettingsPage.Root -> return page
        is TelevisionSettingsPage.Category -> {
            val categories = televisionSettingsCategories(controllersAvailable = uiState.connect.available)
            return if (page.category in categories) page else TelevisionSettingsPage.Root
        }
        is TelevisionSettingsPage.Choice -> page.choice
        is TelevisionSettingsPage.Conflict -> page.choice
    }
    val available = when (choice) {
        TelevisionSettingsChoicePage.ReplayGain -> uiState.playback.replayGainAvailable
        TelevisionSettingsChoicePage.Crossfade -> uiState.playback.crossfadeAvailable
        else -> true
    }
    return if (available) page else TelevisionSettingsPage.Category(choice.category)
}

private data class TelevisionChoiceUi(
    val label: String,
    val subtitle: String = "",
    val selected: Boolean,
    /** Saves the choice, or returns what has to be settled before it can be saved. */
    val onSelected: () -> PlaybackTransitionChange.NeedsChoice?,
)

/** Root rows open categories and are not settings, so they have IDs of their own. */
private val TelevisionSettingsCategory.rowId: NaviampSettingId
    get() = NaviampSettingId("television.${name.lowercase()}")

@Composable
internal fun TelevisionSettingsSheet(
    uiState: NaviampAppShellUiState,
    colors: NaviampColors,
    actions: NaviampAppShellActions,
    onDismiss: () -> Unit,
) {
    var requestedPage by remember { mutableStateOf<TelevisionSettingsPage>(TelevisionSettingsPage.Root) }
    val page = televisionSettingsAvailablePage(requestedPage, uiState)
    SideEffect { requestedPage = page }
    val rootFocus = remember { TelevisionSettingsPageFocus() }
    var categoryFocus by remember { mutableStateOf(TelevisionSettingsPageFocus()) }
    var choiceFocus by remember { mutableStateOf(TelevisionSettingsPageFocus()) }
    var conflictFocus by remember { mutableStateOf(TelevisionSettingsPageFocus()) }
    var movingHomeSectionId by remember { mutableStateOf<String?>(null) }
    var homeSectionOrderDraft by remember { mutableStateOf<List<HomeScreenSectionOption>?>(null) }
    val dismissOrGoBack = {
        if (movingHomeSectionId != null) {
            movingHomeSectionId = null
            homeSectionOrderDraft = null
        } else {
            when (val current = requestedPage) {
                TelevisionSettingsPage.Root -> onDismiss()
                is TelevisionSettingsPage.Category -> requestedPage = TelevisionSettingsPage.Root
                is TelevisionSettingsPage.Choice ->
                    requestedPage = TelevisionSettingsPage.Category(current.choice.category)
                is TelevisionSettingsPage.Conflict ->
                    requestedPage = TelevisionSettingsPage.Choice(current.choice)
            }
        }
    }
    val openChoice: (TelevisionSettingsChoicePage) -> Unit = { choice ->
        categoryFocus.remember(TelevisionSettingsRowKey(choice.setting))
        choiceFocus = TelevisionSettingsPageFocus()
        requestedPage = TelevisionSettingsPage.Choice(choice)
    }
    // Every dialog announces itself to the popup registry, which tells the pages when focus is not theirs.
    val popups = LocalNaviampPopupRegistry.current ?: remember { NaviampPopupRegistry() }
    val popupsBeneath = remember(popups) { popups.blockingCount }
    CompositionLocalProvider(
        LocalNaviampPopupRegistry provides popups,
        LocalTelevisionSettingsDialogOpen provides { popups.blockingCount > popupsBeneath + 1 },
    ) {
        NaviampPopupPresence()
        Popup(
            alignment = Alignment.TopStart,
            onDismissRequest = dismissOrGoBack,
            properties = PopupProperties(
                focusable = true,
                dismissOnBackPress = true,
                dismissOnClickOutside = false,
                clippingEnabled = false,
            ),
        ) {
            Box(
                contentAlignment = Alignment.CenterEnd,
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = TelevisionSettingsBackdropDimAlpha))
                    .onPreviewKeyEvent { event ->
                        if (event.key == Key.Back || event.key == Key.Escape) {
                            if (event.type == KeyEventType.KeyUp) dismissOrGoBack()
                            true
                        } else false
                    },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(0.50f)
                        .widthIn(min = 430.dp)
                        .background(colors.background.copy(alpha = 0.98f))
                        .padding(horizontal = 22.dp, vertical = 20.dp),
                ) {
                    TelevisionSettingsHeader(
                        title = televisionSettingsPageTitle(page),
                        colors = colors,
                    )
                    Spacer(Modifier.size(12.dp))
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when (page) {
                            TelevisionSettingsPage.Root -> TelevisionSettingsRoot(
                                uiState = uiState,
                                colors = colors,
                                focus = rootFocus,
                                onCategorySelected = {
                                    rootFocus.remember(TelevisionSettingsRowKey(it.rowId))
                                    categoryFocus = TelevisionSettingsPageFocus()
                                    requestedPage = TelevisionSettingsPage.Category(it)
                                },
                            )
                            is TelevisionSettingsPage.Category -> TelevisionSettingsCategoryPage(
                                category = page.category,
                                uiState = uiState,
                                colors = colors,
                                actions = actions,
                                focus = categoryFocus,
                                onChoiceSelected = openChoice,
                                movingHomeSectionId = movingHomeSectionId,
                                homeSectionOrderDraft = homeSectionOrderDraft,
                                onHomeMoveStarted = { sectionId, sections ->
                                    movingHomeSectionId = sectionId
                                    homeSectionOrderDraft = sections
                                },
                                onHomeMoveChanged = { homeSectionOrderDraft = it },
                                onHomeMoveCommitted = {
                                    homeSectionOrderDraft?.let { sections ->
                                        actions.valueActions.onInterfaceSettingsChanged(
                                            uiState.general.interfaceSettings.withOrderedTelevisionHomeSections(sections),
                                        )
                                    }
                                    movingHomeSectionId = null
                                    homeSectionOrderDraft = null
                                },
                            )
                            is TelevisionSettingsPage.Choice -> when (page.choice) {
                                TelevisionSettingsChoicePage.Background -> TelevisionBackgroundSettings(
                                    uiState = uiState,
                                    colors = colors,
                                    actions = actions.valueActions,
                                    focus = choiceFocus,
                                )
                                TelevisionSettingsChoicePage.Font -> TelevisionFontSettings(
                                    uiState = uiState,
                                    colors = colors,
                                    actions = actions.valueActions,
                                    focus = choiceFocus,
                                )
                                else -> TelevisionSettingsChoiceList(
                                    page = page.choice,
                                    uiState = uiState,
                                    colors = colors,
                                    actions = actions,
                                    focus = choiceFocus,
                                    onSelected = { conflict ->
                                        requestedPage = if (conflict == null) {
                                            TelevisionSettingsPage.Category(page.choice.category)
                                        } else {
                                            conflictFocus = TelevisionSettingsPageFocus()
                                            TelevisionSettingsPage.Conflict(page.choice, conflict)
                                        }
                                    },
                                )
                            }
                            is TelevisionSettingsPage.Conflict -> TelevisionTransitionConflict(
                                page = page,
                                colors = colors,
                                focus = conflictFocus,
                                onResolved = { resolution ->
                                    // Against the settings as they are now, not as they were when the page opened.
                                    actions.valueActions.onPlaybackSettingsChanged(
                                        page.change.resolve(uiState.playback.settings, resolution),
                                    )
                                    requestedPage = TelevisionSettingsPage.Category(page.choice.category)
                                },
                            )
                        }
                    }
                    TelevisionSettingsLegend(colors)
                }
            }
        }
    }
}

/** The two remote keys the sheet answers to. */
@Composable
private fun TelevisionSettingsLegend(colors: NaviampColors) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(start = 12.dp, top = 10.dp),
    ) {
        Text(stringResource(Res.string.settings3_tv_legend_ok), color = colors.primaryText, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Text(stringResource(Res.string.settings3_tv_legend_select), color = colors.secondaryText, fontSize = 14.sp)
        Spacer(Modifier.size(12.dp))
        Icon(NaviampIcons.Back, contentDescription = null, tint = colors.primaryText, modifier = Modifier.size(16.dp))
        Text(stringResource(Res.string.common_back), color = colors.secondaryText, fontSize = 14.sp)
    }
}

@Composable
private fun TelevisionTransitionConflict(
    page: TelevisionSettingsPage.Conflict,
    colors: NaviampColors,
    focus: TelevisionSettingsPageFocus,
    onResolved: (PlaybackTransitionResolution) -> Unit,
) {
    TelevisionSettingsList(focus) {
        plain("conflict-message") {
            Text(
                stringResource(page.change.message),
                color = colors.secondaryText,
                fontSize = 16.sp,
                lineHeight = 23.sp,
            )
        }
        page.change.options.forEach { option ->
            row(page.choice.setting, option.name) { modifier ->
                TelevisionSettingsRow(
                    title = stringResource(option.label),
                    colors = colors,
                    onClick = { onResolved(option) },
                    modifier = modifier,
                )
            }
        }
    }
}

@Composable
private fun TelevisionSettingsHeader(
    title: String,
    colors: NaviampColors,
) {
    Text(
        text = title,
        color = colors.primaryText,
        fontSize = 28.sp,
        fontWeight = FontWeight.Black,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun TelevisionSettingsRoot(
    uiState: NaviampAppShellUiState,
    colors: NaviampColors,
    focus: TelevisionSettingsPageFocus = remember { TelevisionSettingsPageFocus() },
    onCategorySelected: (TelevisionSettingsCategory) -> Unit,
) {
    val categories = televisionSettingsCategories(
        controllersAvailable = uiState.connect.available,
    )
    TelevisionSettingsList(focus) {
        categories.forEach { category ->
            row(category.rowId, anchored = false) { modifier ->
                TelevisionSettingsRow(
                    title = stringResource(category.label),
                    subtitle = category.subtitle?.let { stringResource(it) }.orEmpty(),
                    value = televisionSettingsCategoryValue(category, uiState),
                    icon = category.icon,
                    disclosure = true,
                    colors = colors,
                    onClick = { onCategorySelected(category) },
                    modifier = modifier,
                )
            }
        }
    }
}

@Composable
private fun TelevisionSettingsCategoryPage(
    category: TelevisionSettingsCategory,
    uiState: NaviampAppShellUiState,
    colors: NaviampColors,
    actions: NaviampAppShellActions,
    focus: TelevisionSettingsPageFocus,
    onChoiceSelected: (TelevisionSettingsChoicePage) -> Unit,
    movingHomeSectionId: String?,
    homeSectionOrderDraft: List<HomeScreenSectionOption>?,
    onHomeMoveStarted: (String, List<HomeScreenSectionOption>) -> Unit,
    onHomeMoveChanged: (List<HomeScreenSectionOption>) -> Unit,
    onHomeMoveCommitted: () -> Unit,
) {
    when (category) {
        TelevisionSettingsCategory.Sources -> TelevisionSourcesSettings(
            uiState,
            colors,
            actions.connectionActions,
            focus,
        )
        TelevisionSettingsCategory.Home -> TelevisionHomeSettings(
            uiState = uiState,
            colors = colors,
            actions = actions.valueActions,
            focus = focus,
            movingSectionId = movingHomeSectionId,
            orderDraft = homeSectionOrderDraft,
            onMoveStarted = onHomeMoveStarted,
            onMoveChanged = onHomeMoveChanged,
            onMoveCommitted = onHomeMoveCommitted,
        )
        TelevisionSettingsCategory.Playback -> TelevisionPlaybackSettings(
            uiState,
            colors,
            actions.valueActions,
            actions.maintenanceActions.onTestSimilarity,
            focus,
            onChoiceSelected,
        )
        TelevisionSettingsCategory.Lyrics -> TelevisionLyricsSettings(
            uiState,
            colors,
            actions.valueActions,
            focus,
            onChoiceSelected,
        )
        TelevisionSettingsCategory.Display -> TelevisionDisplaySettings(
            uiState,
            colors,
            actions.valueActions,
            focus,
            onChoiceSelected,
        )
        TelevisionSettingsCategory.Diagnostics -> TelevisionDiagnosticsSettings(
            uiState,
            colors,
            actions.maintenanceActions,
            focus,
        )
        TelevisionSettingsCategory.About -> TelevisionAboutSettings(uiState, colors, focus)
        TelevisionSettingsCategory.Devices -> TelevisionControllersSettings(
            connect = uiState.connect,
            actions = actions.connectActions,
            colors = colors,
            focus = focus,
        )
    }
}

@Composable
internal fun TelevisionControllersSettings(
    connect: NaviampConnectSettingsUi,
    actions: NaviampConnectSettingsActions?,
    colors: NaviampColors,
    focus: TelevisionSettingsPageFocus = remember { TelevisionSettingsPageFocus() },
) {
    if (!connect.available || actions == null) {
        TelevisionSettingsList(focus) {
            row(NaviampSettingId("television.devices_unavailable"), anchored = false) { modifier ->
                Text(
                    stringResource(Res.string.tv_naviamp_connect_is_unavailable_on_this_device),
                    color = colors.secondaryText,
                    fontSize = 18.sp,
                    lineHeight = 25.sp,
                    modifier = modifier.focusable(),
                )
            }
        }
        return
    }
    // The code exists only while it is shown here; leaving this page ends the offer.
    var codeShown by remember { mutableStateOf(false) }
    if (codeShown) {
        val start by rememberUpdatedState(actions.onStartPairingMode)
        val stop by rememberUpdatedState(actions.onStopPairingMode)
        NaviampWhileVisibleEffect(onVisible = { start() }, onHidden = { stop() })
    }
    NaviampConnectDevicesPresenceWatch(actions)
    var managedDeviceId by remember { mutableStateOf<String?>(null) }
    var renameOpen by remember { mutableStateOf(false) }
    var deviceName by remember(connect.localDeviceName) { mutableStateOf(connect.localDeviceName) }
    if (renameOpen) {
        NaviampPopupPresence()
        NaviampAlertDialog(
            onDismissRequest = { renameOpen = false },
            title = { Text(stringResource(Res.string.tv_name_this_device)) },
            text = {
                OutlinedTextField(
                    colors = naviampOutlinedTextFieldColors(colors),
                    value = deviceName,
                    onValueChange = { if (it.length <= 64) deviceName = it },
                    singleLine = true,
                    label = { Text(stringResource(Res.string.tv_friendly_name)) },
                    modifier = Modifier.naviampTextInputFocus(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = deviceName.trim().isNotEmpty(),
                    onClick = {
                        actions.onLocalDeviceNameChanged(deviceName)
                        renameOpen = false
                    },
                ) { Text(stringResource(Res.string.common_save)) }
            },
            dismissButton = { TextButton(onClick = { renameOpen = false }) { Text(stringResource(Res.string.common_cancel)) } },
        )
    }
    TelevisionSettingsList(focus) {
        row(NaviampSettingIds.DevicesDeviceName) { modifier ->
            TelevisionSettingsRow(
                title = stringResource(Res.string.tv_device_name),
                subtitle = stringResource(Res.string.tv_the_name_other_naviamp_devices_see_when_connecting),
                value = connect.localDeviceName,
                icon = NaviampIcons.Player,
                disclosure = true,
                colors = colors,
                onClick = { renameOpen = true },
                modifier = modifier,
            )
        }
        connect.recovery?.let { recovery ->
            row(NaviampSettingIds.DevicesRecovery) { modifier ->
                Box(modifier) {
                    NaviampConnectRecoveryPanel(recovery, colors, actions.onRetryConnection,
                        actions.onOpenPermissionSettings, television = true)
                }
            }
        }
        if (connect.canAdvertise) {
            row(NaviampSettingIds.DevicesShowCode) { modifier ->
                TelevisionSettingsRow(
                    title = stringResource(Res.string.connect_let_another_device_connect),
                    subtitle = stringResource(if (codeShown && connect.pairingLink != null) Res.string.connect_show_code_or_scan_instructions
                        else Res.string.connect_show_code_instructions) +
                        (connect.listeningPort?.takeIf { codeShown }?.let { port ->
                            "\n" + stringResource(Res.string.connect_port, port)
                        } ?: ""),
                    value = connect.pairingCode?.takeIf { codeShown }?.let(::formatNaviampConnectPairingCode),
                    icon = NaviampIcons.Player,
                    selected = codeShown,
                    colors = colors,
                    onClick = { codeShown = !codeShown },
                    modifier = modifier,
                )
            }
            connect.pairingLink?.takeIf { codeShown && connect.pairingCode != null }?.let { link ->
                plain("pairing-qr") {
                    NaviampConnectQrCode(link, stringResource(Res.string.connect_qr_description, connect.localDeviceName),
                        modifier = Modifier.padding(vertical = 8.dp), size = 220.dp)
                }
            }
        }
        if (connect.canDiscover) {
            connect.connectedTargetName?.let { targetName ->
                row(NaviampSettingIds.DevicesStopControlling) { modifier ->
                    TelevisionSettingsRow(
                        title = stringResource(Res.string.tv_stop_controlling_named, targetName),
                        subtitle = stringResource(Res.string.tv_disconnect_this_controller_while_playback_continues_on_the_target),
                        value = stringResource(Res.string.tv_disconnect),
                        icon = NaviampIcons.Close,
                        colors = colors,
                        onClick = actions.onStopControlling,
                        modifier = modifier,
                    )
                }
            }
            row(NaviampSettingIds.DevicesConnectDevice, "search") { modifier ->
                TelevisionSettingsRow(
                    title = stringResource(Res.string.tv_find_naviamp_targets),
                    subtitle = connect.displayStatus() ?: stringResource(Res.string.tv_search_this_local_network_for_naviamp_devices_ready_to_pair),
                    value = connect.discoveredTargets.size.takeIf { it > 0 }?.toString(),
                    icon = NaviampIcons.Refresh,
                    colors = colors,
                    onClick = { actions.onConnectScreenVisibilityChanged(true) },
                    modifier = modifier,
                )
            }
            connect.discoveredTargets.forEach { target ->
                row(NaviampSettingIds.DevicesConnectDevice, "target-${target.instanceId}", focusable = target.compatible) { modifier ->
                    TelevisionSettingsRow(
                        title = target.displayName,
                        subtitle = target.detail,
                        value = if (target.compatible) stringResource(Res.string.tv_pair) else stringResource(Res.string.tv_update_required),
                        icon = NaviampIcons.Player,
                        disclosure = target.compatible,
                        enabled = target.compatible,
                        colors = colors,
                        onClick = { actions.onTargetSelected(target) },
                        modifier = modifier,
                    )
                }
            }
        }
        // A TV never controls another device, so its rows carry no live status or reconnect action.
        connect.trustedDevices.forEach { device ->
            row(NaviampSettingIds.DevicesTrustedDevices, device.deviceId) { modifier ->
                TelevisionSettingsRow(
                    title = device.displayName,
                    subtitle = stringResource(
                        if (device.playbackTarget) Res.string.connect_device_plays_music else Res.string.connect_device_remote,
                    ),
                    value = stringResource(Res.string.tv_trusted),
                    icon = NaviampIcons.Player,
                    disclosure = true,
                    colors = colors,
                    onClick = { managedDeviceId = device.deviceId },
                    modifier = modifier,
                )
            }
        }
    }
    connect.trustedDevices.firstOrNull { it.deviceId == managedDeviceId }?.let { device ->
        TelevisionTrustedDeviceDialog(device, colors, actions, onDismiss = { managedDeviceId = null })
    }
}

/** Rename or forget one trusted device, with the remote. */
@Composable
private fun TelevisionTrustedDeviceDialog(
    device: NaviampConnectTrustedDeviceUi,
    colors: NaviampColors,
    actions: NaviampConnectSettingsActions,
    onDismiss: () -> Unit,
) {
    var alias by remember(device.deviceId, device.localAlias) { mutableStateOf(device.localAlias.orEmpty()) }
    NaviampPopupPresence()
    NaviampAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(device.displayName) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    colors = naviampOutlinedTextFieldColors(colors),
                    value = alias,
                    onValueChange = { if (it.length <= 64) alias = it },
                    singleLine = true,
                    label = { Text(stringResource(Res.string.connect_device_rename_label)) },
                    modifier = Modifier.testTag("tv-trusted-alias").naviampTextInputFocus(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = alias.trim() != device.localAlias.orEmpty(),
                onClick = {
                    actions.onTrustedDeviceAliasChanged(device.deviceId, alias)
                    onDismiss()
                },
                modifier = Modifier.testTag("tv-trusted-save"),
            ) { Text(stringResource(Res.string.common_save)) }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = {
                        actions.onForgetTrustedDevice(device.deviceId)
                        onDismiss()
                    },
                    modifier = Modifier.testTag("tv-trusted-forget"),
                ) { Text(stringResource(Res.string.connect_forget)) }
                TextButton(onClick = onDismiss) { Text(stringResource(Res.string.common_cancel)) }
            }
        },
    )
}

internal fun formatNaviampConnectPairingCode(code: String): String =
    code.filter(Char::isDigit).chunked(3).joinToString(" ")

@Composable
private fun TelevisionHomeSettings(
    uiState: NaviampAppShellUiState,
    colors: NaviampColors,
    actions: NaviampSettingsValueActions,
    focus: TelevisionSettingsPageFocus,
    movingSectionId: String?,
    orderDraft: List<HomeScreenSectionOption>?,
    onMoveStarted: (String, List<HomeScreenSectionOption>) -> Unit,
    onMoveChanged: (List<HomeScreenSectionOption>) -> Unit,
    onMoveCommitted: () -> Unit,
) {
    val settings = uiState.general.interfaceSettings
    val sections = orderDraft ?: settings.televisionHomeSectionOptions()
    val listState = focus.list
    LaunchedEffect(movingSectionId, sections.map { it.id }) {
        val movingIndex = sections.indexOfFirst { it.id == movingSectionId }
        if (movingIndex < 0) return@LaunchedEffect
        withFrameNanos { }
        val visibleItems = listState.layoutInfo.visibleItemsInfo
        televisionHomeMoveScrollAnchor(
            movingIndex = movingIndex,
            visibleIndices = visibleItems.map { it.index },
        )?.let { firstVisibleIndex ->
            listState.animateScrollToItem(firstVisibleIndex)
        }
    }
    TelevisionSettingsList(focus) {
        sections.forEach { section ->
            val visible = settings.homeSectionPresentation(section.id).visible
            val moving = movingSectionId == section.id
            val controlsEnabled = movingSectionId == null || moving
            row(NaviampSettingIds.LibraryHomeSections, section.id, focusable = controlsEnabled) { modifier ->
                TelevisionHomeSectionRow(
                    section = section,
                    visible = visible,
                    moving = moving,
                    controlsEnabled = controlsEnabled,
                    colors = colors,
                    onVisibilityClick = {
                        actions.onInterfaceSettingsChanged(
                            settings.withHomeScreenSectionVisible(section.id, !visible),
                        )
                    },
                    onMoveClick = {
                        if (moving) onMoveCommitted() else onMoveStarted(section.id, sections)
                    },
                    onMove = { direction ->
                        val currentIndex = sections.indexOfFirst { it.id == section.id }
                        val targetIndex = (currentIndex + direction).coerceIn(sections.indices)
                        if (currentIndex >= 0 && currentIndex != targetIndex) {
                            onMoveChanged(sections.moveHomeSectionItem(currentIndex, targetIndex))
                        }
                    },
                    onCommit = onMoveCommitted,
                    modifier = modifier,
                )
            }
        }
    }
}

@Composable
private fun TelevisionHomeSectionRow(
    section: HomeScreenSectionOption,
    visible: Boolean,
    moving: Boolean,
    controlsEnabled: Boolean,
    colors: NaviampColors,
    onVisibilityClick: () -> Unit,
    onMoveClick: () -> Unit,
    onMove: (Int) -> Unit,
    onCommit: () -> Unit,
    modifier: Modifier,
) {
    val sectionTitle = section.titleResource?.let { org.jetbrains.compose.resources.stringResource(it) } ?: section.title
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .background(
                if (moving) colors.accent.copy(alpha = 0.2f) else colors.controlSurface.copy(alpha = 0.72f),
                RoundedCornerShape(12.dp),
            )
            .padding(horizontal = 15.dp, vertical = 10.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
            Text(
                sectionTitle,
                color = colors.primaryText,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (moving) stringResource(Res.string.tv_moving_use_up_down_then_press_select_or_right) else if (visible) stringResource(Res.string.home_settings_visible) else stringResource(Res.string.home_settings_hidden),
                color = if (!visible && !moving) colors.secondaryText.copy(alpha = 0.68f) else colors.secondaryText,
                fontSize = 12.sp,
                maxLines = 1,
            )
        }
        TelevisionHomeSectionIconButton(
            icon = if (visible) NaviampIcons.VisibilityOn else NaviampIcons.VisibilityOff,
            contentDescription = if (visible) stringResource(Res.string.tv_hide_section, sectionTitle) else stringResource(Res.string.tv_show_section, sectionTitle),
            selected = !visible,
            enabled = controlsEnabled && !moving,
            colors = colors,
            onClick = onVisibilityClick,
        )
        TelevisionHomeSectionIconButton(
            icon = NaviampIcons.MoveVertical,
            contentDescription = if (moving) stringResource(Res.string.tv_place_section, sectionTitle) else stringResource(Res.string.tv_move_section, sectionTitle),
            selected = moving,
            enabled = controlsEnabled,
            colors = colors,
            onClick = onMoveClick,
            modifier = Modifier.onPreviewKeyEvent { event ->
                if (!moving) return@onPreviewKeyEvent false
                val direction = when (event.key) {
                    Key.DirectionUp -> -1
                    Key.DirectionDown -> 1
                    Key.DirectionRight -> 0
                    else -> return@onPreviewKeyEvent false
                }
                if (event.type == KeyEventType.KeyDown) {
                    if (direction == 0) onCommit() else onMove(direction)
                }
                true
            },
        )
    }
}

@Composable
private fun TelevisionHomeSectionIconButton(
    icon: ImageVector,
    contentDescription: String,
    selected: Boolean,
    enabled: Boolean,
    colors: NaviampColors,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (selected) colors.accent.copy(alpha = 0.32f) else Color.Black.copy(alpha = 0.2f),
            contentColor = colors.primaryText,
            disabledContainerColor = Color.Black.copy(alpha = 0.1f),
            disabledContentColor = colors.secondaryText.copy(alpha = 0.35f),
        ),
        shape = shape,
        contentPadding = PaddingValues(0.dp),
        modifier = modifier
            .size(44.dp)
            .onFocusChanged { focused = it.isFocused }
            .border(
                width = if (focused) TelevisionSettingsFocusedBorderWidth else 0.dp,
                color = if (focused) TelevisionSettingsFocusedColor else Color.Transparent,
                shape = shape,
            ),
    ) {
        Icon(icon, contentDescription = contentDescription, modifier = Modifier.size(23.dp))
    }
}

@Composable
private fun TelevisionSourcesSettings(
    uiState: NaviampAppShellUiState,
    colors: NaviampColors,
    actions: NaviampConnectionSettingsActions,
    focus: TelevisionSettingsPageFocus,
) {
    val connection = uiState.connectionSettings.connection
    val saved = connection.savedConnections
    TelevisionSettingsList(focus) {
        saved.forEach { source ->
            row(NaviampSettingIds.ServersConnections, source.id) { modifier ->
                TelevisionSettingsRow(
                    title = source.displayName,
                    subtitle = listOf(localizedProviderName(source.providerId), source.username).filter(String::isNotBlank).joinToString(" • "),
                    value = if (source.current) stringResource(Res.string.common_current) else source.selectedLibrarySummary,
                    serviceProviderId = source.providerId,
                    selected = source.current,
                    colors = colors,
                    onClick = { if (!source.current) actions.onConnectSavedConnection(source) },
                    modifier = modifier,
                )
            }
        }
        row(NaviampSettingIds.ServersEditCurrent, focusable = connection.connected) { modifier ->
            TelevisionSettingsRow(
                title = stringResource(Res.string.tv_edit_current_source),
                icon = NaviampIcons.Edit,
                enabled = connection.connected,
                colors = colors,
                onClick = actions.onEditCurrentConnection,
                modifier = modifier,
            )
        }
        row(NaviampSettingIds.ServersNewConnection) { modifier ->
            TelevisionSettingsRow(
                title = stringResource(Res.string.tv_add_source),
                icon = NaviampIcons.Plus,
                colors = colors,
                onClick = actions.onNewConnection,
                modifier = modifier,
            )
        }
        connection.status?.let { status ->
            row(NaviampSettingIds.ServersStatus, focusable = false) { modifier ->
                TelevisionSettingsInfo(stringResource(Res.string.tv_status), status.text(), colors, modifier)
            }
        }
    }
}

@Composable
internal fun TelevisionPlaybackSettings(
    uiState: NaviampAppShellUiState,
    colors: NaviampColors,
    actions: NaviampSettingsValueActions,
    onTestSimilarity: () -> Unit,
    focus: TelevisionSettingsPageFocus = remember { TelevisionSettingsPageFocus() },
    onChoiceSelected: (TelevisionSettingsChoicePage) -> Unit,
) {
    val capability = uiState.playback
    val settings = capability.settings
    TelevisionSettingsList(focus) {
        group(
            "radio-settings",
            listOf(
                NaviampSettingIds.RadioMethod to true,
                NaviampSettingIds.RadioMinimumTracks to true,
                NaviampSettingIds.RadioAutoplay to true,
                NaviampSettingIds.RadioAutoplayMinimumTracks to settings.sonicAutoplayEnabled,
                NaviampSettingIds.RadioSimilarityTest to capability.similarityDiagnosticsAvailable,
            ),
        ) { rowModifier ->
            Column {
                SettingsSectionTitle(stringResource(Res.string.settings_experience_related_tracks_title), colors)
                // These are the shared controls, so TV adds the outline that shows which one has focus.
                var focusedRadioSetting by remember { mutableStateOf<NaviampSettingId?>(null) }
                RadioSettingsSection(colors, settings, capability.sonicSimilarityAvailable,
                    capability.similarityTest, capability.radioDiagnostics,
                    onTestSimilarity.takeIf { capability.similarityDiagnosticsAvailable }, actions.onPlaybackSettingsChanged,
                    verticalFocusNavigation = true,
                    rowModifier = { id ->
                        rowModifier(id)
                            .onFocusChanged {
                                if (it.hasFocus) focusedRadioSetting = id
                                else if (focusedRadioSetting == id) focusedRadioSetting = null
                            }
                            .televisionFocusOutline(focusedRadioSetting == id)
                    })
            }
        }
        if (capability.replayGainAvailable) {
            row(NaviampSettingIds.PlaybackLoudnessLeveling) { modifier ->
                TelevisionSettingsRow(
                    stringResource(Res.string.tv_replaygain),
                    stringResource(Res.string.tv_normalize_loudness_between_tracks_and_albums),
                    televisionReplayGainLabel(settings.replayGainMode),
                    NaviampIcons.Experience,
                    disclosure = true,
                    colors = colors,
                    onClick = { onChoiceSelected(TelevisionSettingsChoicePage.ReplayGain) },
                    modifier = modifier,
                )
            }
        }
        if (capability.gaplessAvailable) {
            row(NaviampSettingIds.PlaybackTransition) { modifier ->
                TelevisionSettingsToggleRow(
                    stringResource(Res.string.tv_gapless_playback),
                    checked = settings.gaplessEnabled,
                    colors = colors,
                    onClick = {
                        actions.onPlaybackSettingsChanged(
                            televisionPlaybackSettingsWithGapless(settings, !settings.gaplessEnabled),
                        )
                    },
                    modifier = modifier,
                )
            }
        }
        if (capability.crossfadeAvailable) {
            row(NaviampSettingIds.PlaybackCrossfadeLength) { modifier ->
                TelevisionSettingsRow(
                    stringResource(Res.string.settings_crossfade_title),
                    value = televisionCrossfadeLabel(settings.crossfadeDurationSeconds),
                    icon = NaviampIcons.Experience,
                    disclosure = true,
                    colors = colors,
                    onClick = { onChoiceSelected(TelevisionSettingsChoicePage.Crossfade) },
                    modifier = modifier,
                )
            }
        }
        row(NaviampSettingIds.PlaybackAlbumDefaults) { modifier ->
            var albumPlaybackOpen by remember { mutableStateOf(false) }
            TelevisionSettingsRow(
                stringResource(Res.string.settings_album_playback_title),
                stringResource(Res.string.settings_album_playback_subtitle),
                albumPlaybackDefaultsSummary(settings.albumDefaults),
                NaviampIcons.Experience,
                disclosure = true,
                colors = colors,
                onClick = { albumPlaybackOpen = true },
                modifier = modifier,
            )
            if (albumPlaybackOpen) {
                AlbumPlaybackDefaultsDialog(
                    colors = colors,
                    playbackSettings = settings,
                    onPlaybackSettingsChanged = actions.onPlaybackSettingsChanged,
                    onDismissRequest = { albumPlaybackOpen = false },
                )
            }
        }
        row(NaviampSettingIds.PlaybackSleepTimerFade) { modifier ->
            TelevisionSettingsRow(
                stringResource(Res.string.settings_sleep_timer_fade_title),
                value = sleepTimerFadeLabel(settings.sleepTimerFadeMinutes),
                icon = NaviampIcons.Experience,
                disclosure = true,
                colors = colors,
                onClick = { onChoiceSelected(TelevisionSettingsChoicePage.SleepTimerFade) },
                modifier = modifier,
            )
        }
        row(NaviampSettingIds.AudioQualitySampleRateMatching) { modifier ->
            TelevisionSettingsRow(
                stringResource(Res.string.tv_sample_rate_matching),
                stringResource(Res.string.tv_adjust_the_output_rate_for_playback),
                televisionSampleRateLabel(settings.sampleRateMatching),
                NaviampIcons.Experience,
                disclosure = true,
                colors = colors,
                onClick = { onChoiceSelected(TelevisionSettingsChoicePage.SampleRateMatching) },
                modifier = modifier,
            )
        }
        if (capability.stereoDownmixAvailable) row(NaviampSettingIds.AudioQualityStereoDownmix) { modifier ->
            TelevisionSettingsToggleRow(
                stringResource(Res.string.tv_stereo_downmix),
                stringResource(Res.string.tv_mix_multichannel_audio_to_stereo),
                settings.stereoDownmixEnabled,
                colors,
                { actions.onPlaybackSettingsChanged(settings.copy(stereoDownmixEnabled = !settings.stereoDownmixEnabled)) },
                modifier,
            )
        }
        row(NaviampSettingIds.PlaybackRemovePlayedTracks) { modifier ->
            TelevisionSettingsToggleRow(
                stringResource(Res.string.tv_remove_played_tracks),
                checked = settings.removePlayedTracksFromQueue,
                colors = colors,
                onClick = {
                    actions.onPlaybackSettingsChanged(
                        settings.copy(removePlayedTracksFromQueue = !settings.removePlayedTracksFromQueue),
                    )
                },
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun TelevisionLyricsSettings(
    uiState: NaviampAppShellUiState,
    colors: NaviampColors,
    actions: NaviampSettingsValueActions,
    focus: TelevisionSettingsPageFocus,
    onChoiceSelected: (TelevisionSettingsChoicePage) -> Unit,
) {
    val settings = uiState.playback.settings
    TelevisionSettingsList(focus) {
        row(NaviampSettingIds.LyricsOnline) { modifier ->
            TelevisionSettingsToggleRow(
                stringResource(Res.string.tv_online_lyrics),
                stringResource(Res.string.tv_use_online_providers_when_server_and_embedded_lyrics_are_unavailable),
                settings.lrclibLyricsEnabled,
                colors,
                { actions.onPlaybackSettingsChanged(settings.copy(lrclibLyricsEnabled = !settings.lrclibLyricsEnabled)) },
                modifier,
            )
        }
        row(NaviampSettingIds.LyricsDownloadTiming) { modifier ->
            TelevisionSettingsRow(
                stringResource(Res.string.tv_preferred_lyrics),
                stringResource(Res.string.tv_timing_requested_while_loading_lyrics),
                televisionLyricsTimingLabel(settings.lyricsTimingPreference),
                NaviampTransportIcons.Lyrics,
                disclosure = true,
                colors = colors,
                onClick = { onChoiceSelected(TelevisionSettingsChoicePage.LyricsDownloadTiming) },
                modifier = modifier,
            )
        }
        row(NaviampSettingIds.LyricsDisplayTiming) { modifier ->
            TelevisionSettingsRow(
                stringResource(Res.string.tv_lyrics_display),
                stringResource(Res.string.tv_timing_used_in_now_playing),
                televisionLyricsDisplayLabel(settings.lyricsDisplayPreference),
                NaviampTransportIcons.Lyrics,
                disclosure = true,
                colors = colors,
                onClick = { onChoiceSelected(TelevisionSettingsChoicePage.LyricsDisplayTiming) },
                modifier = modifier,
            )
        }
    }
}

@Composable
internal fun TelevisionDisplaySettings(
    uiState: NaviampAppShellUiState,
    colors: NaviampColors,
    actions: NaviampSettingsValueActions,
    focus: TelevisionSettingsPageFocus = remember { TelevisionSettingsPageFocus() },
    onChoiceSelected: (TelevisionSettingsChoicePage) -> Unit,
) {
    val settings = uiState.general.interfaceSettings
    val nowPlaying = settings.nowPlaying
    val screenAwake = LocalNaviampScreenAwakeUi.current
    TelevisionSettingsList(focus) {
        row(NaviampSettingIds.AppLanguage) { modifier ->
            TelevisionSettingsRow(
                title = stringResource(Res.string.settings_language_title),
                value = naviampLanguagePack(settings.language).languageTitle(settings.language),
                icon = NaviampIcons.Experience,
                disclosure = true,
                colors = colors,
                onClick = { onChoiceSelected(TelevisionSettingsChoicePage.Language) },
                modifier = modifier,
            )
        }
        row(NaviampSettingIds.AppearanceFont) { modifier ->
            TelevisionSettingsRow(
                stringResource(Res.string.settings_font_title),
                stringResource(Res.string.settings_font_subtitle),
                settings.fontSummary(),
                NaviampIcons.Experience,
                disclosure = true,
                colors = colors,
                onClick = { onChoiceSelected(TelevisionSettingsChoicePage.Font) },
                subtitleMaxLines = Int.MAX_VALUE,
                modifier = modifier,
            )
        }
        if (screenAwake.available) {
            row(NaviampSettingIds.AppKeepScreenAwake) { modifier ->
                TelevisionSettingsToggleRow(
                    title = stringResource(Res.string.settings_keep_screen_awake),
                    subtitle = stringResource(if (screenAwake.failed) Res.string.settings_keep_screen_awake_failed
                        else Res.string.settings_keep_screen_awake_description),
                    checked = settings.keepScreenAwake,
                    subtitleMaxLines = Int.MAX_VALUE,
                    colors = colors,
                    onClick = { actions.onInterfaceSettingsChanged(settings.copy(keepScreenAwake = !settings.keepScreenAwake)) },
                    modifier = modifier,
                )
            }
        }
        row(NaviampSettingIds.AppearanceBackground) { modifier ->
            TelevisionSettingsRow(
                stringResource(Res.string.tv_background),
                value = televisionBackgroundLabel(settings.appBackgroundStyle),
                icon = NaviampIcons.Experience,
                disclosure = true,
                colors = colors,
                onClick = { onChoiceSelected(TelevisionSettingsChoicePage.Background) },
                modifier = modifier,
            )
        }
        row(NaviampSettingIds.LibraryAlbumSortOrder) { modifier ->
            TelevisionSettingsRow(
                stringResource(Res.string.tv_album_sort_order),
                value = televisionAlbumSortOrderLabel(settings.albumSortOrder),
                icon = NaviampIcons.Library,
                disclosure = true,
                colors = colors,
                onClick = { onChoiceSelected(TelevisionSettingsChoicePage.AlbumSortOrder) },
                modifier = modifier,
            )
        }
        row(NaviampSettingIds.AppearanceSquareAlbumArtwork) { modifier ->
            TelevisionSettingsToggleRow(
                stringResource(Res.string.settings_square_album_artwork),
                checked = settings.squareAlbumArtwork, colors = colors,
                onClick = { actions.onInterfaceSettingsChanged(settings.copy(squareAlbumArtwork = !settings.squareAlbumArtwork)) },
                modifier = modifier,
            )
        }
        row(NaviampSettingIds.LibrarySeparateReleaseTypes) { modifier ->
            TelevisionSettingsToggleRow(
                stringResource(Res.string.tv_group_albums_by_release_type),
                stringResource(Res.string.tv_group_albums_by_release_type_description),
                settings.groupAlbumsByReleaseType,
                colors,
                {
                    actions.onInterfaceSettingsChanged(
                        settings.copy(groupAlbumsByReleaseType = !settings.groupAlbumsByReleaseType),
                    )
                },
                modifier = modifier,
            )
        }
        row(NaviampSettingIds.LibraryArtistPageStyle) { modifier ->
            val immersive = settings.artistPage.style == ArtistPageStyle.Immersive
            TelevisionSettingsRow(
                stringResource(Res.string.settings_artist_page_style),
                subtitle = stringResource(Res.string.settings_artist_page_style_subtitle),
                value = stringResource(
                    if (immersive) Res.string.settings_artist_page_style_immersive
                    else Res.string.settings_artist_page_style_standard,
                ),
                icon = NaviampIcons.Artist,
                colors = colors,
                onClick = {
                    val style = if (immersive) ArtistPageStyle.Standard else ArtistPageStyle.Immersive
                    actions.onInterfaceSettingsChanged(
                        settings.copy(artistPage = settings.artistPage.copy(style = style)).normalized(),
                    )
                },
                modifier = modifier,
            )
        }
        if (settings.artistPage.style == ArtistPageStyle.Immersive) {
            row(NaviampSettingIds.LibraryArtistLogos) { modifier ->
                TelevisionSettingsToggleRow(
                    stringResource(Res.string.settings_show_artist_logos),
                    checked = settings.artistPage.showArtistLogos,
                    colors = colors,
                    onClick = {
                        actions.onInterfaceSettingsChanged(
                            settings.copy(
                                artistPage = settings.artistPage.copy(showArtistLogos = !settings.artistPage.showArtistLogos),
                            ).normalized(),
                        )
                    },
                    modifier = modifier,
                )
            }
        }
        row(NaviampSettingIds.NowPlayingWaveformDetail) { modifier ->
            TelevisionSettingsRow(
                stringResource(Res.string.tv_waveform_density),
                value = televisionWaveformDensityLabel(uiState.cache.settings.waveformBucketCount),
                icon = NaviampIcons.Experience,
                disclosure = true,
                colors = colors,
                onClick = { onChoiceSelected(TelevisionSettingsChoicePage.WaveformDensity) },
                modifier = modifier,
            )
        }
        row(NaviampSettingIds.NowPlayingShowAlbumYear) { modifier ->
            TelevisionSettingsToggleRow(
                stringResource(Res.string.settings_now_playing_show_album_year),
                checked = nowPlaying.showAlbumYear,
                colors = colors,
                onClick = {
                    actions.onInterfaceSettingsChanged(
                        settings.copy(nowPlaying = nowPlaying.copy(showAlbumYear = !nowPlaying.showAlbumYear)),
                    )
                },
                modifier = modifier,
            )
        }
        row(NaviampSettingIds.NowPlayingShowAudioInfo) { modifier ->
            TelevisionSettingsToggleRow(
                stringResource(Res.string.tv_show_audio_information),
                stringResource(Res.string.tv_display_codec_and_playback_quality),
                nowPlaying.showAudioInfo,
                colors,
                {
                    actions.onInterfaceSettingsChanged(
                        settings.copy(nowPlaying = nowPlaying.copy(showAudioInfo = !nowPlaying.showAudioInfo)),
                    )
                },
                modifier = modifier,
            )
        }
        row(NaviampSettingIds.NowPlayingShowPlaybackSource) { modifier ->
            TelevisionSettingsToggleRow(
                stringResource(Res.string.settings_now_playing_show_playback_source),
                stringResource(Res.string.settings_now_playing_show_playback_source_subtitle),
                nowPlaying.showPlaybackSource,
                colors,
                {
                    actions.onInterfaceSettingsChanged(
                        settings.copy(nowPlaying = nowPlaying.copy(showPlaybackSource = !nowPlaying.showPlaybackSource)),
                    )
                },
                modifier = modifier,
            )
        }
        row(NaviampSettingIds.NowPlayingShowTrackCover) { modifier ->
            TelevisionSettingsToggleRow(
                stringResource(Res.string.tv_prefer_track_artwork),
                checked = nowPlaying.showTrackCover,
                colors = colors,
                onClick = {
                    actions.onInterfaceSettingsChanged(
                        settings.copy(nowPlaying = nowPlaying.copy(showTrackCover = !nowPlaying.showTrackCover)),
                    )
                },
                modifier = modifier,
            )
        }
        row(NaviampSettingIds.NowPlayingKeepTvControlsVisible) { modifier ->
            TelevisionSettingsToggleRow(
                stringResource(Res.string.tv_keep_now_playing_controls_visible),
                checked = nowPlaying.keepTelevisionControlsVisible,
                colors = colors,
                onClick = {
                    actions.onInterfaceSettingsChanged(
                        settings.copy(
                            nowPlaying = nowPlaying.copy(
                                keepTelevisionControlsVisible = !nowPlaying.keepTelevisionControlsVisible,
                            ),
                        ),
                    )
                },
                modifier = modifier,
            )
        }

    }
}

@Composable
private fun TelevisionDiagnosticsSettings(
    uiState: NaviampAppShellUiState,
    colors: NaviampColors,
    actions: NaviampSettingsMaintenanceActions,
    focus: TelevisionSettingsPageFocus,
) {
    val connection = uiState.connectionSettings.connection
    TelevisionSettingsList(focus) {
        row(NaviampSettingIds.DiagnosticsStatsForNerds) { modifier ->
            TelevisionSettingsRow(
                stringResource(Res.string.tv_stats_for_nerds),
                stringResource(Res.string.tv_playback_connection_and_cache_details),
                icon = NaviampIcons.Bug,
                colors = colors,
                onClick = actions.onOpenStatsForNerds,
                modifier = modifier,
            )
        }
        row(NaviampSettingIds.DiagnosticsRefreshLibrary) { modifier ->
            TelevisionSettingsRow(
                stringResource(Res.string.tv_refresh_library),
                icon = NaviampIcons.Refresh,
                colors = colors,
                onClick = actions.onRefreshLibrary,
                modifier = modifier,
            )
        }
        connection.serverVersion?.let { version ->
            row(NaviampSettingIds.DiagnosticsServerVersion, focusable = false) { modifier ->
                TelevisionSettingsInfo(stringResource(Res.string.tv_server_version), version, colors, modifier)
            }
        }
        connection.status?.let { status ->
            row(NaviampSettingIds.DiagnosticsConnectionStatus, focusable = false) { modifier ->
                TelevisionSettingsInfo(stringResource(Res.string.tv_connection), status.text(), colors, modifier)
            }
        }
        uiState.cache.diagnostics.sections.forEachIndexed { sectionIndex, section ->
            section.rows.forEachIndexed { index, diagnostic ->
                row(NaviampSettingIds.DiagnosticsReport, "$sectionIndex:${diagnostic.first}", focusable = false) { modifier ->
                    TelevisionSettingsInfo(
                        localizedDiagnosticLabel(diagnostic.first),
                        section.localizedValue(index),
                        colors,
                        modifier,
                    )
                }
            }
        }
    }
}

@Composable
internal fun TelevisionAboutSettings(
    uiState: NaviampAppShellUiState,
    colors: NaviampColors,
    focus: TelevisionSettingsPageFocus = remember { TelevisionSettingsPageFocus() },
) {
    val about = uiState.general.about
    val updateOffer = LocalNaviampUpdateOffer.current.value
    val install = LocalNaviampInstallEnvironment.current
    val uriHandler = LocalUriHandler.current
    TelevisionSettingsList(focus) {
        row(NaviampSettingIds.AboutVersion) { modifier ->
            TelevisionSettingsRow(
                "Naviamp",
                stringResource(Res.string.tv_shared_music_player_for_every_screen),
                about.version,
                NaviampIcons.AppMark,
                colors = colors,
                onClick = {},
                modifier = modifier,
            )
        }
        if (about.buildNumber.isNotBlank()) {
            row(NaviampSettingIds.AboutVersion, "build", focusable = false) { modifier ->
                TelevisionSettingsInfo(stringResource(Res.string.tv_build), about.buildNumber, colors, modifier)
            }
        }
        row(NaviampSettingIds.AboutInstallSource, focusable = false) { modifier ->
            TelevisionSettingsInfo(
                stringResource(Res.string.settings_about_install_source),
                LocalNaviampInstallEnvironment.current.installation.source.label(),
                colors,
                modifier,
            )
        }
        // The same routed update offer as the standard About page, as TV rows.
        updateOffer?.let { offer ->
            plain("update-heading") {
                SettingsSectionTitle(stringResource(Res.string.misc2_update_available_title), colors)
            }
            row(NaviampSettingIds.AboutUpdateOffer) { modifier ->
                TelevisionSettingsRow(
                    title = offer.route.actionLabel.text(),
                    subtitle = listOfNotNull(
                        stringResource(Res.string.misc2_update_available_message, offer.available.name, about.version),
                        if (offer.storePending) stringResource(Res.string.settings_about_update_store_pending) else null,
                    ).joinToString(" "),
                    icon = NaviampIcons.ExternalLink,
                    colors = colors,
                    onClick = { install.open(offer.route, uriHandler::openUri) },
                    modifier = modifier,
                )
            }
            offer.route.terminalCommand?.let { command ->
                row(NaviampSettingIds.AboutUpdateOffer, "command", focusable = false) { modifier ->
                    TelevisionSettingsInfo(stringResource(Res.string.settings_about_update_terminal_command, command), "", colors, modifier)
                }
            }
        }
        row(NaviampSettingIds.AboutThanks, focusable = false) { modifier ->
            TelevisionSettingsInfo(stringResource(Res.string.tv_open_source_libraries), about.libraries.size.toString(), colors, modifier)
        }
        plain("changelog-heading") {
            SettingsSectionTitle(stringResource(Res.string.settings_about_latest_changes_title), colors)
        }
        if (about.changelog.isEmpty()) {
            row(NaviampSettingIds.AboutChangelog, "empty") { modifier ->
                TelevisionSettingsRow(stringResource(Res.string.settings_about_empty_changelog), colors = colors, onClick = {}, modifier = modifier)
            }
        }
        about.changelog.forEachIndexed { sectionIndex, section ->
            plain("changelog-section:$sectionIndex") { SettingsSectionTitle(section.title, colors) }
            section.entries.forEachIndexed { index, entry ->
                // Each complete entry is focusable so D-pad movement brings it into view.
                row(NaviampSettingIds.AboutChangelog, "$sectionIndex:$index") { modifier ->
                    TelevisionSettingsRow(entry, colors = colors, onClick = {}, titleMaxLines = Int.MAX_VALUE, modifier = modifier)
                }
            }
        }
        plain("artwork-heading") { SettingsSectionTitle(stringResource(Res.string.settings_about_artwork_title), colors) }
        row(NaviampSettingIds.AboutFanartTvCredit) { modifier ->
            TelevisionSettingsRow(stringResource(Res.string.settings_about_fanart_tv_credit), colors = colors, onClick = {},
                titleMaxLines = Int.MAX_VALUE, modifier = modifier)
        }
    }
}

@Composable
internal fun TelevisionBackgroundSettings(
    uiState: NaviampAppShellUiState,
    colors: NaviampColors,
    actions: NaviampSettingsValueActions,
    focus: TelevisionSettingsPageFocus = remember { TelevisionSettingsPageFocus() },
) {
    val settings = uiState.general.interfaceSettings
    if (focus.wanted == null) {
        focus.wanted = TelevisionSettingsRowKey(NaviampSettingIds.AppearanceBackground, settings.appBackgroundStyle.name)
    }
    val selectedColor = naviampColorFromHex(settings.singleColorHex) ?: colors.background
    val hsv = naviampColorToHsv(selectedColor)
    val updateColor: (Float, Float, Float) -> Unit = { hue, saturation, brightness ->
        actions.onInterfaceSettingsChanged(
            settings.copy(
                singleColorHex = naviampColorToHex(naviampColorFromHsv(hue, saturation, brightness)),
            ).normalized(),
        )
    }
    TelevisionSettingsList(focus) {
        AppBackgroundStyle.entries.forEach { style ->
            row(NaviampSettingIds.AppearanceBackground, style.name) { modifier -> TelevisionSettingsRow(
                title = televisionBackgroundLabel(style),
                value = if (settings.appBackgroundStyle == style) "✓" else null,
                selected = settings.appBackgroundStyle == style,
                colors = colors,
                onClick = {
                    actions.onInterfaceSettingsChanged(settings.copy(appBackgroundStyle = style).normalized())
                },
                modifier = modifier,
            ) }
        }
        plain("background-options-divider") {
            HorizontalDivider(
                color = colors.border.copy(alpha = 0.78f),
                modifier = Modifier.padding(vertical = 9.dp),
            )
        }
        when (settings.appBackgroundStyle) {
            AppBackgroundStyle.Aurora -> {
                AuroraTone.entries.forEach { tone ->
                    row(NaviampSettingIds.AppearanceAuroraTone, tone.name) { modifier -> TelevisionSettingsRow(
                        title = televisionAuroraToneLabel(tone),
                        subtitle = stringResource(when (tone) {
                            AuroraTone.Dark -> Res.string.aurora_tone_balanced_description
                            AuroraTone.Light -> Res.string.aurora_tone_light_description
                            AuroraTone.DeepDark -> Res.string.aurora_tone_dark_description
                        }),
                        value = if (settings.auroraTone == tone) "✓" else null,
                        selected = settings.auroraTone == tone,
                        colors = colors,
                        onClick = {
                            actions.onInterfaceSettingsChanged(settings.copy(auroraTone = tone).normalized())
                        },
                        modifier = modifier,
                    ) }
                }
                row(NaviampSettingIds.AppearanceAuroraColorSteps) { modifier ->
                    TelevisionSettingsSliderRow(
                        label = stringResource(Res.string.aurora_color_steps),
                        value = settings.auroraColorSteps.toFloat(),
                        valueRange = 2f..5f,
                        step = 1f,
                        valueText = stringResource(Res.string.aurora_color_count, settings.auroraColorSteps),
                        colors = colors,
                        onValueChange = { value ->
                            actions.onInterfaceSettingsChanged(
                                settings.copy(auroraColorSteps = value.toInt()).normalized(),
                            )
                        },
                        modifier = modifier,
                    )
                }
                row(NaviampSettingIds.AppearanceAuroraAngle) { modifier ->
                    TelevisionSettingsSliderRow(
                        label = stringResource(Res.string.aurora_gradient_angle),
                        value = settings.auroraAngleDegrees.toFloat(),
                        valueRange = 0f..180f,
                        step = 15f,
                        valueText = stringResource(Res.string.aurora_angle_value, settings.auroraAngleDegrees),
                        colors = colors,
                        onValueChange = { value ->
                            actions.onInterfaceSettingsChanged(
                                settings.copy(auroraAngleDegrees = value.toInt()).normalized(),
                            )
                        },
                        modifier = modifier,
                    )
                }
            }
            AppBackgroundStyle.AlbumBlur -> row(NaviampSettingIds.AppearanceAlbumBlur) { modifier ->
                TelevisionSettingsSliderRow(
                    label = stringResource(Res.string.tv_blur_amount),
                    value = settings.albumBlurRadiusDp.toFloat(),
                    valueRange = MinAlbumBlurRadiusDp.toFloat()..MaxAlbumBlurRadiusDp.toFloat(),
                    step = 2f,
                    valueText = stringResource(Res.string.tv_blur_value, settings.albumBlurRadiusDp),
                    colors = colors,
                    onValueChange = { value ->
                        actions.onInterfaceSettingsChanged(
                            settings.copy(albumBlurRadiusDp = value.toInt()).normalized(),
                        )
                    },
                    modifier = modifier,
                )
            }
            AppBackgroundStyle.SingleColor -> {
                plain("color-preview") {
                    TelevisionSettingsColorPreview(settings.singleColorHex, selectedColor, colors)
                }
                row(NaviampSettingIds.AppearanceColorHue) { modifier ->
                    TelevisionSettingsSliderRow(
                        label = stringResource(Res.string.tv_hue),
                        value = hsv[0] * 360f,
                        valueRange = 0f..360f,
                        step = 10f,
                        valueText = stringResource(Res.string.aurora_angle_value, (hsv[0] * 360f).toInt()),
                        colors = colors,
                        onValueChange = { hue -> updateColor(hue / 360f, hsv[1], hsv[2]) },
                        modifier = modifier,
                    )
                }
                row(NaviampSettingIds.AppearanceColorSaturation) { modifier ->
                    TelevisionSettingsSliderRow(
                        label = stringResource(Res.string.tv_saturation),
                        value = hsv[1] * 100f,
                        valueRange = 0f..100f,
                        step = 5f,
                        valueText = stringResource(Res.string.tv_percentage_value, (hsv[1] * 100f).toInt()),
                        colors = colors,
                        onValueChange = { saturation -> updateColor(hsv[0], saturation / 100f, hsv[2]) },
                        modifier = modifier,
                    )
                }
                row(NaviampSettingIds.AppearanceColorBrightness) { modifier ->
                    TelevisionSettingsSliderRow(
                        label = stringResource(Res.string.tv_brightness),
                        value = hsv[2] * 100f,
                        valueRange = 8f..70f,
                        step = 5f,
                        valueText = stringResource(Res.string.tv_percentage_value, (hsv[2] * 100f).toInt()),
                        colors = colors,
                        onValueChange = { brightness -> updateColor(hsv[0], hsv[1], brightness / 100f) },
                        modifier = modifier,
                    )
                }
            }
        }
    }
}

@Composable
private fun TelevisionSettingsColorPreview(
    hex: String,
    previewColor: Color,
    colors: NaviampColors,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.controlSurface.copy(alpha = 0.46f), RoundedCornerShape(12.dp))
            .padding(horizontal = 15.dp, vertical = 12.dp),
    ) {
        Box(
            Modifier
                .size(46.dp)
                .background(previewColor, RoundedCornerShape(10.dp))
                .border(1.dp, colors.border, RoundedCornerShape(10.dp)),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(Res.string.tv_selected_color), color = colors.primaryText, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(hex, color = colors.secondaryText, fontSize = 14.sp)
        }
    }
}

@Composable
private fun TelevisionSettingsSliderRow(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    step: Float,
    valueText: String,
    colors: NaviampColors,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    val adjustedValue: (Boolean) -> Unit = { increase ->
        onValueChange(televisionSteppedSettingsValue(value, step, valueRange, increase))
    }
    Button(
        onClick = { adjustedValue(true) },
        colors = ButtonDefaults.buttonColors(
            containerColor = if (focused) TelevisionSettingsFocusedColor else colors.controlSurface.copy(alpha = 0.72f),
            contentColor = if (focused) TelevisionSettingsFocusedTextColor else colors.primaryText,
        ),
        contentPadding = PaddingValues(horizontal = 15.dp, vertical = 12.dp),
        shape = shape,
        modifier = modifier
            .fillMaxWidth()
            .onPreviewKeyEvent { event ->
                val increase = when (event.key) {
                    Key.DirectionLeft -> false
                    Key.DirectionRight -> true
                    else -> return@onPreviewKeyEvent false
                }
                if (event.type == KeyEventType.KeyDown) adjustedValue(increase)
                true
            }
            .onFocusChanged { focused = it.isFocused },
    ) {
        val strong = if (focused) TelevisionSettingsFocusedTextColor else colors.primaryText
        val soft = if (focused) TelevisionSettingsFocusedTextColor else colors.secondaryText
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(label, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(valueText, color = soft, fontSize = 15.sp)
            }
            val fraction = ((value - valueRange.start) / (valueRange.endInclusive - valueRange.start))
                .coerceIn(0f, 1f)
            Canvas(Modifier.fillMaxWidth().height(18.dp)) {
                val centerY = size.height / 2f
                val trackInset = 7.dp.toPx()
                val trackStart = trackInset
                val trackEnd = (size.width - trackInset).coerceAtLeast(trackStart)
                drawLine(
                    color = soft.copy(alpha = 0.3f),
                    start = Offset(trackStart, centerY),
                    end = Offset(trackEnd, centerY),
                    strokeWidth = 7.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                val thumbX = trackStart + (trackEnd - trackStart) * fraction
                drawLine(
                    color = strong.copy(alpha = if (focused) 1f else 0.76f),
                    start = Offset(trackStart, centerY),
                    end = Offset(thumbX, centerY),
                    strokeWidth = 7.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                drawCircle(
                    color = if (focused) strong else soft,
                    radius = 7.dp.toPx(),
                    center = Offset(thumbX, centerY),
                )
            }
        }
    }
}

@Composable
private fun TelevisionSettingsChoiceList(
    page: TelevisionSettingsChoicePage,
    uiState: NaviampAppShellUiState,
    colors: NaviampColors,
    actions: NaviampAppShellActions,
    focus: TelevisionSettingsPageFocus,
    onSelected: (PlaybackTransitionChange.NeedsChoice?) -> Unit,
) {
    val choices = televisionSettingsChoices(page, uiState, actions)
    if (focus.wanted == null) {
        focus.wanted = choices.indexOfFirst { it.selected }.takeIf { it >= 0 }
            ?.let { TelevisionSettingsRowKey(page.setting, it.toString()) }
    }
    TelevisionSettingsList(focus) {
        // Option order is fixed within each page; translated labels must never identify focus nodes.
        choices.forEachIndexed { index, choice ->
            row(page.setting, index.toString()) { modifier ->
                TelevisionSettingsRow(
                    title = choice.label,
                    subtitle = choice.subtitle,
                    value = if (choice.selected) "✓" else null,
                    selected = choice.selected,
                    colors = colors,
                    onClick = {
                        focus.remember(TelevisionSettingsRowKey(page.setting, index.toString()))
                        onSelected(choice.onSelected())
                    },
                    modifier = modifier,
                )
            }
        }
    }
}

@Composable
private fun televisionSettingsChoices(
    page: TelevisionSettingsChoicePage,
    uiState: NaviampAppShellUiState,
    actions: NaviampAppShellActions,
): List<TelevisionChoiceUi> {
    val interfaceSettings = uiState.general.interfaceSettings
    val playback = uiState.playback.settings
    fun interfaceChoice(label: String, selected: Boolean, subtitle: String = "", updated: () -> InterfaceSettings) =
        TelevisionChoiceUi(label, subtitle, selected) {
            if (!selected) actions.valueActions.onInterfaceSettingsChanged(updated())
            null
        }
    fun playbackChoice(label: String, selected: Boolean, updated: () -> PlaybackSettings) =
        TelevisionChoiceUi(label, selected = selected) {
            if (!selected) actions.valueActions.onPlaybackSettingsChanged(updated())
            null
        }
    fun transitionChoice(label: String, selected: Boolean, subtitle: String = "", change: () -> PlaybackTransitionChange) =
        TelevisionChoiceUi(label, subtitle, selected) {
            // Confirming what is already saved asks nothing and writes nothing.
            when (val proposed = if (selected) null else change()) {
                null -> null
                is PlaybackTransitionChange.Apply -> {
                    actions.valueActions.onPlaybackSettingsChanged(proposed.settings)
                    null
                }
                is PlaybackTransitionChange.NeedsChoice -> proposed
            }
        }
    return when (page) {
        // These two are editors with pages of their own.
        TelevisionSettingsChoicePage.Font,
        TelevisionSettingsChoicePage.Background,
        -> emptyList()
        TelevisionSettingsChoicePage.Language -> InterfaceLanguage.entries.map { value ->
            val pack = naviampLanguagePack(interfaceSettings.language)
            interfaceChoice(pack.languageTitle(value), value == interfaceSettings.language, pack.languageSubtitle(value)) {
                interfaceSettings.copy(language = value).normalized()
            }
        }
        TelevisionSettingsChoicePage.AlbumSortOrder -> AlbumSortOrder.entries.map { value ->
            interfaceChoice(televisionAlbumSortOrderLabel(value), value == interfaceSettings.albumSortOrder) {
                interfaceSettings.copy(albumSortOrder = value)
            }
        }
        TelevisionSettingsChoicePage.ReplayGain -> ReplayGainMode.entries.map { value ->
            playbackChoice(televisionReplayGainLabel(value), value == playback.replayGainMode) {
                playback.copy(replayGainMode = value)
            }
        }
        TelevisionSettingsChoicePage.SampleRateMatching -> SampleRateMatching.entries.map { value ->
            transitionChoice(
                televisionSampleRateLabel(value),
                value == playback.sampleRateMatching,
                televisionSampleRateSubtitle(value),
            ) { televisionSampleRateMatchingChange(playback, value) }
        }
        TelevisionSettingsChoicePage.Crossfade -> (listOf(0) + PlaybackCrossfadeLengths).map { seconds ->
            transitionChoice(televisionCrossfadeLabel(seconds), seconds == playback.crossfadeDurationSeconds) {
                televisionCrossfadeChange(playback, seconds)
            }
        }
        TelevisionSettingsChoicePage.SleepTimerFade -> app.naviamp.domain.playback.SleepTimerFadeMinuteOptions.map { minutes ->
            playbackChoice(sleepTimerFadeLabel(minutes), minutes == playback.sleepTimerFadeMinutes) {
                playback.copy(sleepTimerFadeMinutes = minutes)
            }
        }
        TelevisionSettingsChoicePage.WaveformDensity -> TelevisionWaveformBucketCountOptions.map { count ->
            val selected = count == uiState.cache.settings.waveformBucketCount
            TelevisionChoiceUi(televisionWaveformDensityLabel(count), selected = selected) {
                if (!selected) {
                    actions.valueActions.onCacheSettingsChanged(
                        uiState.cache.settings.copy(waveformBucketCount = count).normalized(),
                    )
                }
                null
            }
        }
        TelevisionSettingsChoicePage.LyricsDownloadTiming -> LyricsTimingPreference.entries.map { value ->
            playbackChoice(televisionLyricsTimingLabel(value), value == playback.lyricsTimingPreference) {
                playback.copy(lyricsTimingPreference = value)
            }
        }
        TelevisionSettingsChoicePage.LyricsDisplayTiming -> LyricsDisplayPreference.entries.map { value ->
            playbackChoice(televisionLyricsDisplayLabel(value), value == playback.lyricsDisplayPreference) {
                playback.copy(lyricsDisplayPreference = value)
            }
        }
    }
}

@Composable
internal fun TelevisionSettingsToggleRow(
    title: String,
    subtitle: String = "",
    checked: Boolean,
    colors: NaviampColors,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitleMaxLines: Int = 2,
) {
    TelevisionSettingsRow(
        title = title,
        subtitle = subtitle,
        subtitleMaxLines = subtitleMaxLines,
        value = onOffLabel(checked).resolve(),
        selected = checked,
        colors = colors,
        onClick = onClick,
        modifier = modifier,
        toggleState = checked,
    )
}

@Composable
private fun TelevisionSettingsRow(
    title: String,
    subtitle: String = "",
    value: String? = null,
    icon: ImageVector? = null,
    serviceProviderId: String? = null,
    disclosure: Boolean = false,
    selected: Boolean = false,
    enabled: Boolean = true,
    colors: NaviampColors,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitleMaxLines: Int = 2,
    titleMaxLines: Int = 2,
    // Non-null for an on/off row: exposes switch semantics instead of a plain button.
    toggleState: Boolean? = null,
) {
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = when {
                focused -> TelevisionSettingsFocusedColor
                selected -> colors.accent.copy(alpha = 0.22f)
                else -> colors.controlSurface.copy(alpha = 0.72f)
            },
            contentColor = if (focused) TelevisionSettingsFocusedTextColor else colors.primaryText,
            disabledContainerColor = colors.controlSurface.copy(alpha = 0.46f),
            disabledContentColor = colors.secondaryText,
        ),
        contentPadding = PaddingValues(horizontal = 15.dp, vertical = 12.dp),
        shape = shape,
        modifier = modifier
            .fillMaxWidth()
            .then(if (toggleState != null) Modifier.naviampToggleSemantics(toggleState) else Modifier)
            .onPreviewKeyEvent { event ->
                val direction = when (event.key) {
                    Key.DirectionUp -> FocusDirection.Up
                    Key.DirectionDown -> FocusDirection.Down
                    else -> return@onPreviewKeyEvent false
                }
                if (event.type == KeyEventType.KeyDown) focusManager.moveFocus(direction)
                true
            }
            .onFocusChanged { focused = it.isFocused },
    ) {
        val strong = if (focused) TelevisionSettingsFocusedTextColor else colors.primaryText
        val soft = if (focused) TelevisionSettingsFocusedTextColor else colors.secondaryText
        if (serviceProviderId != null) {
            NaviampServiceIcon(serviceProviderId, strong, size = 25.dp)
            Spacer(Modifier.size(13.dp))
        } else icon?.let {
            Icon(it, contentDescription = null, modifier = Modifier.size(25.dp))
            Spacer(Modifier.size(13.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold, maxLines = titleMaxLines, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) {
                Text(
                    subtitle,
                    color = soft,
                    fontSize = 13.sp,
                    maxLines = subtitleMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        value?.takeIf(String::isNotBlank)?.let {
            Text(it, color = if (selected) strong else soft, fontSize = 14.sp, maxLines = 1, softWrap = false,
                // The switch state already announces on/off.
                modifier = if (toggleState != null) Modifier.clearAndSetSemantics {} else Modifier)
        }
        if (disclosure) {
            Spacer(Modifier.size(9.dp))
            Icon(NaviampIcons.ChevronRight, contentDescription = null, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun TelevisionSettingsInfo(label: String, value: String, colors: NaviampColors, modifier: Modifier = Modifier) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
            .fillMaxWidth()
            .background(colors.controlSurface.copy(alpha = 0.46f), RoundedCornerShape(10.dp))
            .padding(horizontal = 15.dp, vertical = 12.dp),
    ) {
        Text(label, color = colors.secondaryText, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Text(value, color = colors.primaryText, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun televisionSettingsCategoryValue(
    category: TelevisionSettingsCategory,
    uiState: NaviampAppShellUiState,
): String? = when (category) {
    TelevisionSettingsCategory.Sources -> uiState.connectionSettings.connection.savedConnections
        .firstOrNull { it.current }?.displayName
    TelevisionSettingsCategory.Home -> uiState.general.interfaceSettings.let { settings ->
        val sections = settings.televisionHomeSectionOptions()
        val visible = sections.count { settings.homeSectionPresentation(it.id).visible }
        stringResource(Res.string.tv_sections_visible, visible, sections.size)
    }
    TelevisionSettingsCategory.Playback -> if (uiState.playback.settings.gaplessEnabled) stringResource(Res.string.settings_gapless_title) else null
    TelevisionSettingsCategory.Lyrics -> if (uiState.playback.settings.lrclibLyricsEnabled) stringResource(Res.string.tv_online_on) else stringResource(Res.string.tv_server_tags)
    TelevisionSettingsCategory.Devices -> when {
        uiState.connect.pairingCode != null -> formatNaviampConnectPairingCode(uiState.connect.pairingCode)
        uiState.connect.trustedDevices.isNotEmpty() -> pluralStringResource(Res.plurals.tv_trusted_devices_count, uiState.connect.trustedDevices.size, uiState.connect.trustedDevices.size)
        else -> null
    }
    TelevisionSettingsCategory.Display -> televisionBackgroundLabel(uiState.general.interfaceSettings.appBackgroundStyle)
    TelevisionSettingsCategory.Diagnostics -> uiState.connectionSettings.connection.serverVersion
    TelevisionSettingsCategory.About -> uiState.general.about.version
}

@Composable
private fun televisionSettingsPageTitle(page: TelevisionSettingsPage): String = when (page) {
    TelevisionSettingsPage.Root -> stringResource(Res.string.nav_settings)
    is TelevisionSettingsPage.Category -> stringResource(page.category.label)
    is TelevisionSettingsPage.Choice -> when (page.choice) {
        TelevisionSettingsChoicePage.Language -> stringResource(Res.string.settings_language_title)
        TelevisionSettingsChoicePage.Font -> stringResource(Res.string.settings_font_title)
        TelevisionSettingsChoicePage.Background -> stringResource(Res.string.tv_background)
        TelevisionSettingsChoicePage.AlbumSortOrder -> stringResource(Res.string.tv_album_sort_order)
        TelevisionSettingsChoicePage.ReplayGain -> stringResource(Res.string.tv_replaygain)
        TelevisionSettingsChoicePage.SampleRateMatching -> stringResource(Res.string.tv_sample_rate_matching)
        TelevisionSettingsChoicePage.Crossfade -> stringResource(Res.string.settings_crossfade_title)
        TelevisionSettingsChoicePage.SleepTimerFade -> stringResource(Res.string.settings_sleep_timer_fade_title)
        TelevisionSettingsChoicePage.WaveformDensity -> stringResource(Res.string.tv_waveform_density)
        TelevisionSettingsChoicePage.LyricsDownloadTiming -> stringResource(Res.string.tv_preferred_lyrics)
        TelevisionSettingsChoicePage.LyricsDisplayTiming -> stringResource(Res.string.tv_lyrics_display)
    }
    is TelevisionSettingsPage.Conflict -> stringResource(page.change.title)
}

@Composable
internal fun televisionCrossfadeLabel(seconds: Int): String = if (seconds <= 0) stringResource(Res.string.common_off) else pluralStringResource(Res.plurals.tv_seconds, seconds, seconds)

@Composable
internal fun televisionWaveformDensityLabel(bucketCount: Int): String = pluralStringResource(Res.plurals.tv_waveform_steps, bucketCount, bucketCount)

@Composable
internal fun televisionAlbumSortOrderLabel(order: AlbumSortOrder): String = when (order) {
    AlbumSortOrder.ReleaseYearAscending -> stringResource(Res.string.tv_album_sort_oldest_first)
    AlbumSortOrder.ReleaseYearDescending -> stringResource(Res.string.tv_album_sort_newest_first)
    AlbumSortOrder.Title -> stringResource(Res.string.tv_album_sort_title)
}

internal fun televisionSteppedSettingsValue(
    value: Float,
    step: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    increase: Boolean,
): Float = (value + if (increase) step else -step).coerceIn(valueRange.start, valueRange.endInclusive)

internal const val TelevisionSettingsBackdropDimAlpha = 0.03f

internal fun televisionPlaybackSettingsWithGapless(
    settings: PlaybackSettings,
    enabled: Boolean,
): PlaybackSettings = settings.copy(
    gaplessEnabled = enabled,
    crossfadeDurationSeconds = if (enabled) 0 else settings.crossfadeDurationSeconds,
)

internal fun televisionCrossfadeChange(settings: PlaybackSettings, seconds: Int): PlaybackTransitionChange =
    settings.proposeCrossfadeSeconds(seconds)

internal fun televisionSampleRateMatchingChange(
    settings: PlaybackSettings,
    matching: SampleRateMatching,
): PlaybackTransitionChange = settings.proposeSampleRateMatching(matching)

private val TelevisionWaveformBucketCountOptions = listOf(
    MinWaveformBucketCount,
    DefaultWaveformBucketCount,
    250,
    320,
    400,
    MaxWaveformBucketCount,
)

@Composable
internal fun televisionLyricsTimingLabel(value: LyricsTimingPreference): String = when (value) {
    LyricsTimingPreference.FirstAvailable -> stringResource(Res.string.tv_first_available)
    LyricsTimingPreference.Plain -> stringResource(Res.string.settings_lyrics_timing_plain)
    LyricsTimingPreference.LineSynced -> stringResource(Res.string.tv_line_synced)
    LyricsTimingPreference.WordSynced -> stringResource(Res.string.tv_word_synced)
}

@Composable
internal fun televisionLyricsDisplayLabel(value: LyricsDisplayPreference): String = when (value) {
    LyricsDisplayPreference.MatchDownload -> stringResource(Res.string.tv_match_preferred_lyrics)
    LyricsDisplayPreference.Plain -> stringResource(Res.string.settings_lyrics_timing_plain)
    LyricsDisplayPreference.LineSynced -> stringResource(Res.string.tv_line_synced)
    LyricsDisplayPreference.WordSynced -> stringResource(Res.string.tv_word_synced)
}

private val TelevisionSettingsFocusedBorderWidth = 3.dp
private val TelevisionSettingsFocusedColor = Color(0xFFBDEBFF)
private val TelevisionSettingsFocusedTextColor = Color(0xFF0E1622)

/** For controls that draw no filled highlight of their own. */
private fun Modifier.televisionFocusOutline(focused: Boolean): Modifier = border(
    width = if (focused) TelevisionSettingsFocusedBorderWidth else 0.dp,
    color = if (focused) TelevisionSettingsFocusedColor else Color.Transparent,
    shape = RoundedCornerShape(12.dp),
)

/** The same choices as the Font page elsewhere: typeface, then each text size, with one preview. */
@Composable
internal fun TelevisionFontSettings(
    uiState: NaviampAppShellUiState,
    colors: NaviampColors,
    actions: NaviampSettingsValueActions,
    focus: TelevisionSettingsPageFocus = remember { TelevisionSettingsPageFocus() },
) {
    val settings = uiState.general.interfaceSettings
    NaviampFontPageScope(settings) {
        val selection = rememberNaviampFontSelection(settings)
        val selectedFamily = selection.family.takeIf { selection.installedFamily == null }
        if (focus.wanted == null) {
            focus.wanted = selectedFamily?.let {
                TelevisionSettingsRowKey(NaviampSettingIds.AppearanceFont, "family:${it.name}")
            }
        }
        TelevisionSettingsList(focus) {
            // On top, where remote focus starts, so it reserves room for the largest sizes.
            plain("font-preview") { NaviampFontPreview(colors, selection, settings, reserveLargestSizes = true) }
            InterfaceFontFamily.entries.forEach { family ->
                val chosen = selectedFamily == family
                row(NaviampSettingIds.AppearanceFont, "family:${family.name}") { modifier ->
                    TelevisionSettingsRow(
                        title = family.title(),
                        subtitle = family.subtitle(),
                        value = if (chosen) "✓" else null,
                        selected = chosen,
                        colors = colors,
                        onClick = { actions.onInterfaceSettingsChanged(settings.withBundledFontFamily(family)) },
                        modifier = modifier,
                    )
                }
            }
            televisionFontSizeChoices(
                key = "general-font-size",
                title = { stringResource(Res.string.settings_font_size_general_title) },
                value = settings.generalFontSize,
                colors = colors,
            ) { actions.onInterfaceSettingsChanged(settings.copy(generalFontSize = it).normalized()) }
            televisionFontSizeChoices(
                key = "now-playing-font-size",
                title = { stringResource(Res.string.settings_font_size_now_playing_title) },
                value = settings.nowPlayingFontSize,
                colors = colors,
            ) { actions.onInterfaceSettingsChanged(settings.copy(nowPlayingFontSize = it).normalized()) }
        }
    }
}

private fun TelevisionSettingsRows.televisionFontSizeChoices(
    key: String,
    title: @Composable () -> String,
    value: InterfaceFontSize,
    colors: NaviampColors,
    onSelected: (InterfaceFontSize) -> Unit,
) {
    plain("$key-title") {
        Text(
            title(),
            color = colors.primaryText,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 14.dp, bottom = 2.dp),
        )
    }
    InterfaceFontSize.Steps.forEach { size ->
        val chosen = size == value.normalized()
        row(NaviampSettingIds.AppearanceFont, "$key:${size.percent}") { modifier ->
            TelevisionSettingsRow(
                title = size.optionLabel(),
                value = if (chosen) "✓" else null,
                selected = chosen,
                colors = colors,
                onClick = { onSelected(size) },
                modifier = modifier,
            )
        }
    }
}
