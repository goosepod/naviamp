package app.naviamp.ui

import androidx.compose.runtime.Composable
import app.naviamp.ui.generated.resources.Res
import app.naviamp.ui.generated.resources.settings_sync_choose_location_again
import org.jetbrains.compose.resources.stringResource

/** The settings sync status line, worded in the selected language when Core reports a typed state. */
@Composable
fun NaviampSettingsSyncUi.statusText(): String? =
    if (locationNeedsReselection) stringResource(Res.string.settings_sync_choose_location_again) else status
