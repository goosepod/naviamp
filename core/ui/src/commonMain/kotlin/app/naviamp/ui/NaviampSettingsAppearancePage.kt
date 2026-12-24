package app.naviamp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.naviamp.domain.settings.AppBackgroundStyle
import app.naviamp.domain.settings.AuroraTone
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.MaxAlbumBlurRadiusDp
import app.naviamp.domain.settings.MinAlbumBlurRadiusDp
import app.naviamp.ui.generated.resources.*
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.stringResource

private val BlurRadiusSteps = (MinAlbumBlurRadiusDp..MaxAlbumBlurRadiusDp).toList()
private val AuroraColorSteps = (2..5).toList()
private val AuroraAngleSteps = (0..180).toList()
private val HueSteps = (0..360).toList()
private val SaturationSteps = (0..100).toList()
private val BrightnessSteps = (8..70).toList()

@Composable
internal fun NaviampSettingsAppearancePage(
    context: NaviampSettingsContext,
    onInterfaceSettingsChanged: (InterfaceSettings) -> Unit,
    onOpenNested: (NaviampSettingId) -> Unit,
    registerPendingCancel: ((() -> Unit)?) -> Unit,
) {
    val settings = context.interfaceSettings
    val colors = LocalNaviampSettingsColors.current
    fun write(change: InterfaceSettings.() -> InterfaceSettings) =
        onInterfaceSettingsChanged(settings.change().normalized())
    val preview = rememberSettingsSliderPreview()

    // Eight bits a channel cannot hold every hue and saturation of a dark or gray color, so what was chosen on
    // the sliders stands for as long as the stored color is the one it made.
    var chosen by remember { mutableStateOf<Pair<String, FloatArray>?>(null) }
    fun hsv(of: InterfaceSettings): FloatArray =
        chosen?.takeIf { it.first == of.singleColorHex }?.second
            ?: naviampColorToHsv(naviampColorFromHex(of.singleColorHex) ?: colors.background)
    fun withHsv(
        of: InterfaceSettings,
        hue: Float? = null,
        saturation: Float? = null,
        brightness: Float? = null,
    ): Pair<InterfaceSettings, FloatArray> {
        val current = hsv(of)
        val next = floatArrayOf(hue ?: current[0], saturation ?: current[1], brightness ?: current[2])
        return of.copy(singleColorHex = naviampColorToHex(naviampColorFromHsv(next[0], next[1], next[2]))) to next
    }
    fun keepAndWrite(change: Pair<InterfaceSettings, FloatArray>) {
        val next = change.first.normalized()
        chosen = next.singleColorHex to change.second
        if (next.singleColorHex != settings.singleColorHex) onInterfaceSettingsChanged(next)
    }

    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        NaviampSettingsSectionCards(NaviampSettingsCategory.Appearance, context) { setting ->
            val id = setting.id
            val title = stringResource(setting.title)
            val summary = setting.summaryText(context)

            /** A slider whose drag shows on the app behind Settings before it is written. */
            @Composable
            fun backgroundSlider(
                value: Int,
                steps: List<Int>,
                valueLabel: @Composable (Int) -> String,
                onChosen: ((Int) -> Unit)? = null,
                change: InterfaceSettings.(Int) -> InterfaceSettings,
            ) = NaviampSettingSliderRow(
                id, title, summary, value, steps, valueLabel,
                onPreview = { dragged -> preview(dragged?.let { to -> { current: InterfaceSettings -> current.change(to) } }) },
            ) { if (onChosen != null) onChosen(it) else write { change(it) } }

            when (id) {
                NaviampSettingIds.AppearanceBackground -> NaviampSettingChoiceRow(
                    id, title, summary,
                    options = AppBackgroundStyle.entries,
                    selected = settings.appBackgroundStyle,
                    label = { it.settingLabel().resolve() },
                    description = { style ->
                        if (style == AppBackgroundStyle.Aurora) {
                            stringResource(Res.string.settings2_background_aurora_subtitle)
                        } else {
                            null
                        }
                    },
                ) { write { copy(appBackgroundStyle = it) } }

                NaviampSettingIds.AppearanceAlbumBlur -> backgroundSlider(
                    settings.albumBlurRadiusDp, BlurRadiusSteps, { stringResource(Res.string.tv_blur_value, it) },
                ) { copy(albumBlurRadiusDp = it) }

                NaviampSettingIds.AppearanceAuroraTone -> NaviampSettingChoiceRow(
                    id, title, summary,
                    options = AuroraTone.entries,
                    selected = settings.auroraTone,
                    label = { it.settingLabel().resolve() },
                    description = { stringResource(it.explanation) },
                ) { write { copy(auroraTone = it) } }

                NaviampSettingIds.AppearanceAuroraColorSteps -> backgroundSlider(
                    settings.auroraColorSteps, AuroraColorSteps, { stringResource(Res.string.aurora_color_count, it) },
                ) { copy(auroraColorSteps = it) }

                NaviampSettingIds.AppearanceAuroraAngle -> backgroundSlider(
                    settings.auroraAngleDegrees, AuroraAngleSteps, { stringResource(Res.string.aurora_angle_value, it) },
                ) { copy(auroraAngleDegrees = it) }

                NaviampSettingIds.AppearanceColorHex ->
                    BackgroundColorField(context, id, title, summary, registerPendingCancel) { hex ->
                        write { copy(singleColorHex = hex) }
                    }

                NaviampSettingIds.AppearanceColorHue -> backgroundSlider(
                    (hsv(settings)[0] * 360f).roundToInt(), HueSteps, { backgroundHueLabel(it).resolve() },
                    onChosen = { keepAndWrite(withHsv(settings, hue = it / 360f)) },
                ) { withHsv(this, hue = it / 360f).first }

                NaviampSettingIds.AppearanceColorSaturation -> backgroundSlider(
                    (hsv(settings)[1] * 100f).roundToInt(), SaturationSteps, { backgroundPercentLabel(it).resolve() },
                    onChosen = { keepAndWrite(withHsv(settings, saturation = it / 100f)) },
                ) { withHsv(this, saturation = it / 100f).first }

                NaviampSettingIds.AppearanceColorBrightness -> backgroundSlider(
                    (hsv(settings)[2] * 100f).roundToInt(), BrightnessSteps, { backgroundPercentLabel(it).resolve() },
                    onChosen = { keepAndWrite(withHsv(settings, brightness = it / 100f)) },
                ) { withHsv(this, brightness = it / 100f).first }

                NaviampSettingIds.AppearanceFont -> NaviampSettingActionRow(
                    id, title, summary, settings.fontSummary(),
                ) { onOpenNested(id) }

                NaviampSettingIds.AppearanceSquareAlbumArtwork -> NaviampSettingToggleRow(
                    id, title, summary, settings.squareAlbumArtwork,
                ) { write { copy(squareAlbumArtwork = it) } }

                NaviampSettingIds.AppearanceHoverTooltips -> NaviampSettingToggleRow(
                    id, title, summary, settings.showDesktopTooltips,
                ) { write { copy(showDesktopTooltips = it) } }
            }
        }
    }
}

/**
 * Shows what a slider is being dragged to; pass null to stop. The preview also stops when the page
 * that asked for it goes away in the middle of a drag.
 */
@Composable
internal fun rememberSettingsSliderPreview(): (((InterfaceSettings) -> InterfaceSettings)?) -> Unit {
    val preview by rememberUpdatedState(LocalNaviampSettingsLivePreview.current)
    DisposableEffect(Unit) { onDispose { preview?.clear() } }
    return { change -> if (change == null) preview?.clear() else preview?.show(change) }
}

/** The single background color as typed; it is written once it is a whole color. */
@Composable
private fun BackgroundColorField(
    context: NaviampSettingsContext,
    id: NaviampSettingId,
    title: String,
    summary: String?,
    registerPendingCancel: ((() -> Unit)?) -> Unit,
    onColorChanged: (String) -> Unit,
) {
    val colors = LocalNaviampSettingsColors.current
    val stored = context.interfaceSettings.singleColorHex
    var draft by remember(stored) { mutableStateOf(stored) }
    val unfinished = draft != stored
    DisposableEffect(unfinished, stored) {
        // Back first drops what has been typed, and only then leaves the page.
        if (unfinished) registerPendingCancel { draft = stored }
        onDispose { if (unfinished) registerPendingCancel(null) }
    }
    val shown = LocalNaviampSettingsLivePreview.current?.applyTo(context.interfaceSettings)?.singleColorHex ?: stored
    val swatch: Color = naviampColorFromHex(if (shown != stored) shown else draft)
        ?: naviampColorFromHex(stored)
        ?: colors.background
    Row(
        Modifier.fillMaxWidth().naviampSettingAnchor(id).padding(horizontal = SettingsRowHorizontalPadding, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).background(swatch, RoundedCornerShape(8.dp)).border(1.dp, colors.border, RoundedCornerShape(8.dp)))
        OutlinedTextField(
            colors = naviampOutlinedTextFieldColors(colors),
            value = draft,
            onValueChange = { input ->
                draft = input.take(7).uppercase()
                if (naviampColorFromHex(draft) != null) onColorChanged(draft)
            },
            singleLine = true,
            label = { Text(title) },
            supportingText = summary?.let { { Text(it) } },
            modifier = Modifier.weight(1f).naviampTextInputFocus(),
        )
    }
}

private val AuroraTone.explanation
    get() = when (this) {
        AuroraTone.Dark -> Res.string.aurora_tone_balanced_description
        AuroraTone.Light -> Res.string.aurora_tone_light_description
        AuroraTone.DeepDark -> Res.string.aurora_tone_dark_description
    }
