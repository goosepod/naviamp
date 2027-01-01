package app.naviamp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.PlaybackSettings
import kotlin.test.assertNotNull

/** The whole of Settings on the Library & radio page, with every write recorded. */
@OptIn(ExperimentalTestApi::class)
internal class LibraryRadioSettingsHarness(
    interfaceSettings: InterfaceSettings = InterfaceSettings(),
    playbackSettings: PlaybackSettings = PlaybackSettings(),
) {
    var settings by mutableStateOf(interfaceSettings)
    var playback by mutableStateOf(playbackSettings)
    var sonicSimilarity by mutableStateOf(true)
    var similarityTest by mutableStateOf(NaviampSimilarityTestUi())
    var onTestSimilarity by mutableStateOf<(() -> Unit)?>(null)
    var width by mutableStateOf(390)
    var height by mutableStateOf(1500)
    /** Half by default, so that the whole page fits in the test window. */
    var density by mutableStateOf(Density(0.5f, 1f))
    val interfaceWrites = mutableListOf<InterfaceSettings>()
    val playbackWrites = mutableListOf<PlaybackSettings>()
    val openedUris = mutableListOf<String>()
    val back = NaviampSystemBackDispatcher()

    fun ComposeUiTest.openPage() {
        setContent { Settings() }
        onNodeWithTag(NaviampSettingsCategory.LibraryRadio.id).performScrollTo().performClick()
        waitForIdle()
    }

    fun ComposeUiTest.row(id: NaviampSettingId) = onNodeWithTag(id.value)

    fun ComposeUiTest.open(id: NaviampSettingId) {
        row(id).performScrollTo().performClick()
        waitForIdle()
    }

    fun ComposeUiTest.option(name: String) = onNode(hasText(name) and hasClickAction() and hasAnyAncestor(isPopup()))

    fun ComposeUiTest.choose(id: NaviampSettingId, option: String) {
        open(id)
        option(option).performScrollTo().performClick()
        waitForIdle()
    }

    fun ComposeUiTest.slider(id: NaviampSettingId) = onNode(
        hasAnyAncestor(hasTestTag(id.value)) and
            SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo),
    )

    fun ComposeUiTest.pressBack() {
        runOnIdle { assertNotNull(back.currentHandler).invoke() }
        waitForIdle()
    }

    @Composable
    fun Settings() = CompositionLocalProvider(
        LocalDensity provides density,
        LocalNaviampSystemBackDispatcher provides back,
        LocalUriHandler provides object : UriHandler {
            override fun openUri(uri: String) { openedUris += uri }
        },
    ) {
        Box(Modifier.requiredSize(width.dp, height.dp)) {
            NaviampSharedSettingsContent(
                colors = NaviampColors.Dark,
                interfaceSettings = settings,
                playbackSettings = playback,
                onEditConnection = {}, onNewConnection = {}, onEditSavedConnection = {}, onConnectSavedConnection = {},
                onRequestDeleteSavedConnection = {}, onCancelDeleteSavedConnection = {}, onDeleteSavedConnection = {}, onConnectionFormChanged = {}, onConnect = {}, onCancelConnectionForm = {},
                onInterfaceSettingsChanged = { interfaceWrites += it; settings = it },
                onPlaybackSettingsChanged = { playbackWrites += it; playback = it },
                onPlaybackSettingsChangedAndRedownload = { error("Unexpected download change") },
                onCacheSettingsChanged = { error("Unexpected cache change") },
                onDownloadLocationChanged = {}, onAudioCacheLocationChanged = {},
                supportsSonicSimilarity = sonicSimilarity,
                similarityTest = similarityTest,
                onTestSimilarity = onTestSimilarity,
            )
        }
    }
}

@OptIn(ExperimentalTestApi::class)
internal fun runLibraryRadioSettingsTest(
    harness: LibraryRadioSettingsHarness = LibraryRadioSettingsHarness(),
    test: LibraryRadioSettingsHarness.(ComposeUiTest) -> Unit,
) = runComposeUiTest { harness.test(this) }
