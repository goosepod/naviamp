package app.naviamp.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.toSize
import app.naviamp.domain.settings.InterfaceLanguage
import kotlin.test.Test
import kotlin.test.assertTrue

/** Main Settings rows show their whole title and subtitle at every text size (#768). */
@OptIn(ExperimentalTestApi::class)
class NaviampSettingsCategoryRowTest {
    private val languagePack = naviampLanguagePack(InterfaceLanguage.entries.first())

    @Test
    fun everyRowShowsItsWholeSubtitleAboveTheNextRowAtLargerTextSizes() {
        listOf(1f, 1.3f, 2f).forEach { fontScale ->
            runDesktopComposeUiTest(width = 412, height = 800) {
                setContent {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                        Column(Modifier.fillMaxWidth()) {
                            SettingsCategoryRow(NaviampSettingsCategory.Source, languagePack, NaviampColors.Dark,
                                enabled = true, subtitle = "music.example.com", onClick = {})
                            SettingsCategoryRow(NaviampSettingsCategory.Language, languagePack, NaviampColors.Dark,
                                enabled = true, subtitle = "English", onClick = {})
                        }
                    }
                }
                waitForIdle()
                val rows = onAllNodes(hasClickAction()).fetchSemanticsNodes().map { it.boundsInRoot }.sortedBy { it.top }
                val subtitle = onNode(hasText("music.example.com"), useUnmergedTree = true).fullBounds()
                val sourceRow = rows[0]
                val nextRow = rows[1]
                val case = "font=$fontScale"
                assertTrue(subtitle.bottom <= sourceRow.bottom + 0.5f, "$case: subtitle $subtitle runs past its row $sourceRow")
                assertTrue(subtitle.bottom <= nextRow.top + 0.5f, "$case: subtitle $subtitle runs into the next row $nextRow")
                // A Text squeezed below its natural height reports the overflow in its layout.
                listOf("music.example.com", "English").forEach { text ->
                    val layouts = mutableListOf<TextLayoutResult>()
                    onNode(hasText(text), useUnmergedTree = true).fetchSemanticsNode()
                        .config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
                    assertTrue(layouts.isNotEmpty() && !layouts.first().didOverflowHeight, "$case: \"$text\" is cut off")
                }
            }
        }
    }

    /** Unclipped layout bounds: `boundsInRoot` is clipped, so it hides text cut off by its row. */
    private fun SemanticsNodeInteraction.fullBounds(): Rect {
        val coordinates = fetchSemanticsNode().layoutInfo.coordinates
        return Rect(coordinates.positionInRoot(), coordinates.size.toSize())
    }
}
