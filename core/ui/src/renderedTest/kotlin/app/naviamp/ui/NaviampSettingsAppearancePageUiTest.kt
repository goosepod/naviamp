package app.naviamp.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.naviamp.domain.settings.AppBackgroundStyle
import app.naviamp.domain.settings.AuroraTone
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.PlaybackSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class NaviampSettingsAppearancePageUiTest {
    private val back = NaviampSystemBackDispatcher()
    private val preview = NaviampSettingsLivePreview()
    private val writes = mutableListOf<InterfaceSettings>()
    private var settings by mutableStateOf(InterfaceSettings())
    private var width by mutableStateOf(390)
    private var tooltips by mutableStateOf(true)
    private val pointer = PointerCanceller()

    @Test fun backgroundControlsFollowTheChosenStyle() = runComposeUiTest {
        openPage()
        val blur = listOf(NaviampSettingIds.AppearanceAlbumBlur)
        val aurora = listOf(
            NaviampSettingIds.AppearanceAuroraTone, NaviampSettingIds.AppearanceAuroraColorSteps,
            NaviampSettingIds.AppearanceAuroraAngle,
        )
        val single = listOf(
            NaviampSettingIds.AppearanceColorHex, NaviampSettingIds.AppearanceColorHue,
            NaviampSettingIds.AppearanceColorSaturation, NaviampSettingIds.AppearanceColorBrightness,
        )
        fun assertOnly(shown: List<NaviampSettingId>) {
            (blur + aurora + single).forEach {
                if (it in shown) row(it).assertExists(it.value) else row(it).assertDoesNotExist()
            }
        }
        listOf("Album Blur" to blur, "Aurora" to aurora, "Single Color" to single).forEach { (option, rows) ->
            choose(NaviampSettingIds.AppearanceBackground, option)
            row(NaviampSettingIds.AppearanceBackground).assertState(option)
            assertOnly(rows)
        }
        assertEquals(AppBackgroundStyle.SingleColor, writes.last().appBackgroundStyle)
        assertEquals(3, writes.size)
    }

    @Test fun auroraToneKeepsItsExplanations() = runComposeUiTest {
        settings = InterfaceSettings(appBackgroundStyle = AppBackgroundStyle.Aurora)
        openPage()
        row(NaviampSettingIds.AppearanceAuroraTone).performClick()
        option("Dark").assertTextContains("Deepen the gradient for a darker background").performClick()
        waitForIdle()
        assertEquals(AuroraTone.DeepDark, writes.single().auroraTone)
    }

    @Test fun squareAlbumArtworkIsOnAppearanceOnceAndNowhereElse() = runComposeUiTest {
        openPage()
        onAllNodesWithText("Square album artwork").assertCountEquals(1)
        row(NaviampSettingIds.AppearanceSquareAlbumArtwork).assertIsOff().performClick()
        assertTrue(writes.single().squareAlbumArtwork)
        listOf(NaviampSettingsCategory.NowPlayingLyrics, NaviampSettingsCategory.LibraryRadio).forEach { category ->
            pressBack()
            onNodeWithTag(category.id).performScrollTo().performClick()
            waitForIdle()
            onNodeWithText("Square album artwork").assertDoesNotExist()
        }
    }

    @Test fun hoverTooltipsNeedTheCapability() = runComposeUiTest {
        openPage()
        row(NaviampSettingIds.AppearanceHoverTooltips).assertIsOn().performClick()
        assertEquals(false, writes.single().showDesktopTooltips)
        tooltips = false
        waitForIdle()
        row(NaviampSettingIds.AppearanceHoverTooltips).assertDoesNotExist()
    }

    @Test fun aDraggedSliderPreviewsWithoutWritingAndWritesOnceOnRelease() = runComposeUiTest {
        settings = InterfaceSettings(appBackgroundStyle = AppBackgroundStyle.AlbumBlur)
        openPage()
        val before = settings.albumBlurRadiusDp
        slider(NaviampSettingIds.AppearanceAlbumBlur).performTouchInput {
            down(center)
            moveTo(Offset(right - 2f, centerY))
        }
        waitForIdle()
        assertEquals(emptyList(), writes)
        val dragged = preview.applyTo(settings).albumBlurRadiusDp
        assertNotEquals(before, dragged)
        slider(NaviampSettingIds.AppearanceAlbumBlur).performTouchInput { up() }
        waitForIdle()
        assertEquals(listOf(dragged), writes.map { it.albumBlurRadiusDp })
        assertEquals(settings, preview.applyTo(settings))
    }

    @Test fun leavingThePageDropsAPreview() = runComposeUiTest {
        settings = InterfaceSettings(appBackgroundStyle = AppBackgroundStyle.AlbumBlur)
        openPage()
        slider(NaviampSettingIds.AppearanceAlbumBlur).performTouchInput {
            down(center)
            moveTo(Offset(right - 2f, centerY))
        }
        waitForIdle()
        assertNotEquals(settings, preview.applyTo(settings))
        pressBack()
        assertEquals(settings, preview.applyTo(settings))
    }

    @Test fun aCancelledDragDropsTheLivePreviewAndWritesNothing() = runComposeUiTest {
        settings = InterfaceSettings(appBackgroundStyle = AppBackgroundStyle.AlbumBlur)
        openPage()
        slider(NaviampSettingIds.AppearanceAlbumBlur).performTouchInput {
            down(center)
            moveTo(Offset(right - 2f, centerY))
        }
        waitForIdle()
        assertNotEquals(settings, preview.applyTo(settings))
        pointer.cancelling = true
        slider(NaviampSettingIds.AppearanceAlbumBlur).performTouchInput { up() }
        waitForIdle()
        assertEquals(settings, preview.applyTo(settings))
        assertEquals(emptyList(), writes)
    }

    @Test fun backWhileASliderIsHeldWritesNothing() = runComposeUiTest {
        settings = InterfaceSettings(appBackgroundStyle = AppBackgroundStyle.AlbumBlur)
        openPage()
        slider(NaviampSettingIds.AppearanceAlbumBlur).performTouchInput {
            down(center)
            moveTo(Offset(right - 2f, centerY))
        }
        waitForIdle()
        pressBack()
        onNodeWithTag(NaviampSettingsRootTag).assertIsDisplayed()
        onRoot().performTouchInput { up() }
        waitForIdle()
        assertEquals(emptyList(), writes)
        assertEquals(settings, preview.applyTo(settings))
    }

    @Test fun theColorSlidersStepByKeyboardFromADarkOrGrayColor() = runComposeUiTest {
        val starts = listOf(InterfaceSettings().singleColorHex, "#202020")
        settings = InterfaceSettings(appBackgroundStyle = AppBackgroundStyle.SingleColor, singleColorHex = starts[0])
        openPage()
        val sliders = listOf(
            NaviampSettingIds.AppearanceColorHue,
            NaviampSettingIds.AppearanceColorSaturation,
            NaviampSettingIds.AppearanceColorBrightness,
        )
        starts.forEach { start ->
            sliders.forEach { id ->
                listOf(Key.DirectionRight to 1, Key.DirectionLeft to -1).forEach { (key, direction) ->
                    // Another color first, so that the start is taken from its hex again.
                    settings = settings.copy(singleColorHex = "#FF8800")
                    waitForIdle()
                    settings = settings.copy(singleColorHex = start)
                    waitForIdle()
                    val from = slider(id).number()
                    val end = if (direction > 0) (if (id == NaviampSettingIds.AppearanceColorHue) 360 else 100) else 0
                    slider(id).performSemanticsAction(SemanticsActions.RequestFocus)
                    repeat(4) { slider(id).performKeyInput { pressKey(key) } }
                    waitForIdle()
                    val expected = if (direction > 0) minOf(from + 4, end) else maxOf(from - 4, end)
                    assertEquals(expected, slider(id).number(), "$start ${id.value} $key")
                }
            }
        }
    }

    @Test fun hueAndSaturationSurviveARoundTripThroughBlack() = runComposeUiTest {
        settings = InterfaceSettings(appBackgroundStyle = AppBackgroundStyle.SingleColor, singleColorHex = "#B20000")
        openPage()
        slider(NaviampSettingIds.AppearanceColorHue).set(200f)
        waitForIdle()
        // A brightness chosen here, so that going back to it gives the same eight bits a channel.
        slider(NaviampSettingIds.AppearanceColorBrightness).set(60f)
        waitForIdle()
        val color = settings.singleColorHex
        slider(NaviampSettingIds.AppearanceColorBrightness).set(0f)
        waitForIdle()
        slider(NaviampSettingIds.AppearanceColorHue).assertState("200°")
        slider(NaviampSettingIds.AppearanceColorSaturation).assertState("100%")
        slider(NaviampSettingIds.AppearanceColorBrightness).set(60f)
        waitForIdle()
        assertEquals(color, settings.singleColorHex)
    }

    private fun SemanticsNodeInteraction.number(): Int =
        fetchSemanticsNode().config[SemanticsProperties.StateDescription].filter(Char::isDigit).toInt()

    @Test fun theColorSlidersWriteTheirOwnPartOfTheColor() = runComposeUiTest {
        // A strong color, so that eight bits a channel can tell one degree of hue from the next.
        settings = InterfaceSettings(appBackgroundStyle = AppBackgroundStyle.SingleColor, singleColorHex = "#B20000")
        openPage()
        row(NaviampSettingIds.AppearanceColorHue).assertExists()
        slider(NaviampSettingIds.AppearanceColorHue).assertState("0°").set(200f)
        waitForIdle()
        slider(NaviampSettingIds.AppearanceColorHue).assertState("200°")
        slider(NaviampSettingIds.AppearanceColorSaturation).assertState("100%")
        slider(NaviampSettingIds.AppearanceColorBrightness).assertState("70%")
        assertEquals(1, writes.size)
    }

    @Test fun aHalfTypedColorIsNotWrittenAndBackDropsItBeforeLeaving() = runComposeUiTest {
        settings = InterfaceSettings(appBackgroundStyle = AppBackgroundStyle.SingleColor, singleColorHex = "#402020")
        openPage()
        field().performTextReplacement("#12")
        waitForIdle()
        assertEquals(emptyList(), writes)
        pressBack()
        field().assertTextContains("#402020")
        row(NaviampSettingIds.AppearanceColorHex).assertExists()
        pressBack()
        onNodeWithTag(NaviampSettingsRootTag).assertIsDisplayed()
        assertEquals(emptyList(), writes)
    }

    @Test fun aWholeColorIsWritten() = runComposeUiTest {
        settings = InterfaceSettings(appBackgroundStyle = AppBackgroundStyle.SingleColor, singleColorHex = "#402020")
        openPage()
        field().performTextReplacement("#203040")
        waitForIdle()
        assertEquals("#203040", writes.single().singleColorHex)
        field().assertTextContains("#203040")
    }

    @Test fun crossingAWidthThresholdKeepsTheColorDraftAndItsFocus() = runComposeUiTest {
        settings = InterfaceSettings(appBackgroundStyle = AppBackgroundStyle.SingleColor, singleColorHex = "#402020")
        width = 969
        openPage()
        field().performClick()
        field().performTextReplacement("#12")
        listOf(970, 600, 969).forEach { next ->
            width = next
            waitForIdle()
            field().assertIsFocused().assertTextContains("#12")
        }
        assertEquals(emptyList(), writes)
    }

    @Test fun theFontPageIsADestinationAndBackReturnsToThePage() = runComposeUiTest {
        openPage()
        row(NaviampSettingIds.AppearanceFont).assertTextContains("Nunito Sans").performClick()
        waitForIdle()
        onNodeWithTag("general-font-size").assertExists()
        row(NaviampSettingIds.AppearanceSquareAlbumArtwork).assertDoesNotExist()
        pressBack()
        row(NaviampSettingIds.AppearanceSquareAlbumArtwork).assertExists()
        assertEquals(emptyList(), writes)
    }

    private fun ComposeUiTest.openPage() {
        setContent { Settings() }
        onNodeWithTag(NaviampSettingsCategory.Appearance.id).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.row(id: NaviampSettingId) = onNodeWithTag(id.value)

    private fun ComposeUiTest.slider(id: NaviampSettingId) =
        onNode(hasAnyAncestor(hasTestTag(id.value)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))

    private fun ComposeUiTest.field() = onNode(hasPageTextInput())

    private fun ComposeUiTest.option(name: String) = onNode(hasText(name) and hasClickAction() and hasAnyAncestor(isPopup()))

    private fun ComposeUiTest.choose(id: NaviampSettingId, option: String) {
        row(id).performClick()
        option(option).performClick()
        waitForIdle()
    }

    private fun ComposeUiTest.pressBack() {
        runOnIdle { assertNotNull(back.currentHandler).invoke() }
        waitForIdle()
    }

    private fun SemanticsNodeInteraction.assertState(state: String) = apply {
        assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, state))
    }

    /** Sets a slider whose detents are its own values, the way a screen reader does. */
    private fun SemanticsNodeInteraction.set(value: Float) = performSemanticsAction(SemanticsActions.SetProgress) { it(value) }

    /** Half density, so that the whole page fits in the test window. */
    @Composable
    private fun Settings() = CompositionLocalProvider(
        LocalDensity provides Density(0.5f, 1f),
        LocalNaviampSystemBackDispatcher provides back,
        LocalNaviampSettingsLivePreview provides preview,
    ) {
        Box(Modifier.requiredSize(width.dp, 1500.dp).then(pointer.modifier)) {
            NaviampSharedSettingsContent(
                colors = NaviampColors.Dark,
                interfaceSettings = settings,
                playbackSettings = PlaybackSettings(),
                onEditConnection = {}, onNewConnection = {}, onEditSavedConnection = {}, onConnectSavedConnection = {},
                onRequestDeleteSavedConnection = {}, onCancelDeleteSavedConnection = {}, onDeleteSavedConnection = {}, onConnectionFormChanged = {}, onConnect = {}, onCancelConnectionForm = {},
                onInterfaceSettingsChanged = { writes += it; settings = it },
                onPlaybackSettingsChanged = { error("Unexpected playback change") },
                onPlaybackSettingsChangedAndRedownload = { error("Unexpected download change") },
                onCacheSettingsChanged = { error("Unexpected cache change") },
                onDownloadLocationChanged = {}, onAudioCacheLocationChanged = {},
                showTooltipPreference = tooltips,
            )
        }
    }
}
