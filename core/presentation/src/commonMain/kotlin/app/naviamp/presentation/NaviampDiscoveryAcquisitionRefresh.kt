package app.naviamp.presentation

import androidx.compose.runtime.*
import androidx.lifecycle.compose.LocalLifecycleOwner

/** Product visibility/lifecycle policy is shared; hosts only supply their normal lifecycle. */
@Composable
internal fun NaviampDiscoveryAcquisitionRefresh(core: NaviampCore, state: NaviampCoreState) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val discovery = state.shell.home.providerDiscovery
    val visible = state.shell.shellChrome.selectedRoute == app.naviamp.ui.SharedRoute.Home &&
        (discovery?.requestsOpen == true || discovery?.artistPage == true)
    LaunchedEffect(core, lifecycle, visible, discovery?.sourceGeneration, discovery?.requestsOpen, discovery?.artistDetail?.artist?.id,
        discovery?.releasePage?.release?.id, discovery?.artistDetail?.actionBusy) {
        if (visible && discovery?.artistDetail?.actionBusy != true) lifecycle.whileOnScreen(core::maintainDiscoveryAcquisitions)
    }
}
