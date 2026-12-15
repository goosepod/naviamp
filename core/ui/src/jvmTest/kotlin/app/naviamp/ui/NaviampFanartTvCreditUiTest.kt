package app.naviamp.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runDesktopComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** fanart.tv's terms require apps that show its images to tell users about the service. */
@OptIn(ExperimentalTestApi::class)
class NaviampFanartTvCreditUiTest {
    @Test
    fun aboutThanksCreditsFanartTvAndOpensItsWebsite() = runDesktopComposeUiTest(720, 900) {
        val opened = mutableListOf<String>()
        setContent {
            CompositionLocalProvider(LocalUriHandler provides object : UriHandler {
                override fun openUri(uri: String) { opened += uri }
            }) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        NaviampAboutSettingsSection(NaviampColors.Dark, NaviampAboutUi())
                    }
                }
            }
        }
        onNodeWithText("Thanks").performScrollTo().performClick()
        onNodeWithText("Artwork").performScrollTo().assertIsDisplayed()
        onNodeWithTag("fanart_tv_credit").performScrollTo().assertIsDisplayed().performClick()
        onNodeWithText("Artist logos and backgrounds are provided by fanart.tv.").assertIsDisplayed()
        assertEquals(listOf("https://fanart.tv"), opened)
    }
}
