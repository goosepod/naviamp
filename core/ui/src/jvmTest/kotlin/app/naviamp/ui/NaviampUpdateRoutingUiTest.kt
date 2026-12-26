package app.naviamp.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import app.naviamp.domain.settings.ApplicationUpdateChannel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The notice and About name the destination this installation came from, and open it. */
@OptIn(ExperimentalTestApi::class)
class NaviampUpdateRoutingUiTest {
    private val releaseUrl = "https://github.com/goosepod/naviamp/releases/tag/v2.14.0"
    private val release = NaviampAvailableUpdate("v2.14.0", "Naviamp v2.14.0", releaseUrl)

    private class Checker(
        private val update: NaviampAvailableUpdate,
        private val store: String? = null,
    ) : NaviampApplicationUpdateChecker {
        override suspend fun latestUpdate(currentVersion: String, channel: ApplicationUpdateChannel) = update
        override suspend fun storeVersion(lookupUrl: String): String? = store
    }

    private class Host(private val signals: NaviampInstallSignals) : NaviampInstallHost {
        val openedInInstaller = mutableListOf<Pair<String, String>>()
        override fun installSignals() = signals
        override fun openInInstaller(uri: String, installerPackage: String): Boolean {
            openedInInstaller += uri to installerPackage
            return true
        }
    }

    private val opened = mutableListOf<String>()
    private val uriHandler = object : UriHandler {
        override fun openUri(uri: String) {
            opened += uri
        }
    }

    private fun ComposeUiTest.show(
        host: NaviampInstallHost?,
        offer: MutableState<NaviampUpdateOffer?> = mutableStateOf(null),
        content: @Composable () -> Unit,
    ) = setContent {
        CompositionLocalProvider(
            LocalNaviampInstallEnvironment provides NaviampInstallEnvironment(host),
            LocalNaviampUpdateOffer provides offer,
            LocalUriHandler provides uriHandler,
        ) { content() }
    }

    private fun ComposeUiTest.installSource(source: String, title: String = "Install source") =
        onNodeWithTag(NaviampSettingIds.AboutInstallSource.value).assertTextContains(title).assertTextContains(source)

    @Composable
    private fun Notice(checker: NaviampApplicationUpdateChecker, offer: MutableState<NaviampUpdateOffer?>) =
        NaviampApplicationUpdateEffect(
            enabled = true,
            currentVersion = "v2.13.0",
            channel = ApplicationUpdateChannel.Stable,
            checker = checker,
            offer = offer,
        )

    @Test fun anUnknownInstallationKeepsTheReleaseNotice() = runComposeUiTest {
        val offer = mutableStateOf<NaviampUpdateOffer?>(null)
        show(host = null, offer) { Notice(Checker(release), offer) }
        onNodeWithText("Naviamp v2.14.0 is available. You are currently running v2.13.0.").assertExists()
        onNodeWithText("View Release").performClick()
        assertEquals(listOf(releaseUrl), opened)
        onAllNodesWithText("View Release").assertCountEquals(0)
    }

    @Test fun aMacAppStoreInstallationIsToldOnceTheStoreListsTheRelease() = runComposeUiTest {
        val host = Host(NaviampInstallSignals(NaviampInstallPlatform.MacOs, storeReceiptName = "receipt", storefrontCountry = "us"))
        val offer = mutableStateOf<NaviampUpdateOffer?>(null)
        show(host, offer) { Notice(Checker(release, store = "2.14.0"), offer) }
        onNodeWithText("Open Mac App Store").performClick()
        assertEquals(listOf(NaviampMacAppStoreListingUrl), opened)
    }

    @Test fun aStoreThatDoesNotListTheReleaseShowsNoNoticeAndLeavesItToAbout() = runComposeUiTest {
        val host = Host(NaviampInstallSignals(NaviampInstallPlatform.MacOs, storeReceiptName = "receipt", storefrontCountry = "us"))
        val offer = mutableStateOf<NaviampUpdateOffer?>(null)
        show(host, offer) { Notice(Checker(release, store = "2.13.0"), offer) }
        waitUntil(timeoutMillis = 5_000) { offer.value != null }
        onAllNodesWithText("Naviamp Update Available").assertCountEquals(0)
        assertNull(offer.value?.announced)
        assertEquals(NaviampUpdateDestinationKind.MacAppStore, offer.value?.route?.kind)
    }

    @Test fun aGooglePlayInstallationGetsNoNoticeAndAboutOpensPlay() = runComposeUiTest {
        val host = Host(NaviampInstallSignals(NaviampInstallPlatform.Android, installerPackage = "com.android.vending"))
        val offer = mutableStateOf<NaviampUpdateOffer?>(null)
        show(host, offer) {
            Column {
                Notice(Checker(release), offer)
                SettingsUnderTest(NaviampSettingsCategory.AboutDiagnostics, about = NaviampAboutUi(version = "v2.13.0"))
            }
        }
        waitUntil(timeoutMillis = 5_000) { offer.value != null }
        installSource("Google Play")
        onNodeWithText("Naviamp v2.14.0 is available. You are currently running v2.13.0.").assertExists()
        onNodeWithText("A new release can take a while to reach the store you installed from.").assertExists()
        onAllNodesWithText("View Release").assertCountEquals(0)
        onAllNodesWithText("Later").assertCountEquals(0)
        onNodeWithText("Open Google Play").performScrollTo().performClick()
        assertEquals(listOf(NaviampGooglePlayListingUrl to "com.android.vending"), host.openedInInstaller)
        assertEquals(emptyList(), opened)
    }

    @Test fun aFlatpakInstallationSeesTheSoftwareCenterAndTheUpdateCommandInAbout() = runComposeUiTest {
        val host = Host(NaviampInstallSignals(NaviampInstallPlatform.Linux, flatpakApplicationId = "io.github.goosepod.Naviamp"))
        val route = naviampUpdateRoute(naviampInstallation(host), releaseUrl)
        show(host, mutableStateOf(NaviampUpdateOffer(release, route, announced = null))) {
            SettingsUnderTest(NaviampSettingsCategory.AboutDiagnostics, about = NaviampAboutUi(version = "v2.13.0"))
        }
        installSource("Flatpak")
        onNodeWithText("Or update from a terminal: flatpak update io.github.goosepod.Naviamp").assertExists()
        onNodeWithText("Open Software Center").performScrollTo().performClick()
        assertEquals(listOf("appstream://io.github.goosepod.Naviamp"), opened)
    }

    @Test fun aboutNamesADirectOrUnknownSourceAndOffersNothingWithoutANewerRelease() = runComposeUiTest {
        show(Host(NaviampInstallSignals(NaviampInstallPlatform.Windows))) {
            SettingsUnderTest(NaviampSettingsCategory.AboutDiagnostics, about = NaviampAboutUi(version = "v2.13.0"))
        }
        installSource("Direct download")
        onAllNodesWithText("Naviamp Update Available").assertCountEquals(0)
        onAllNodesWithText("View Release").assertCountEquals(0)
    }

    @Test fun aboutNamesAnUnknownSourceAndRoutesItsActionToTheRelease() = runComposeUiTest {
        val route = naviampUpdateRoute(NaviampInstallation.Unknown, releaseUrl)
        show(host = null, mutableStateOf(NaviampUpdateOffer(release, route, announced = release))) {
            SettingsUnderTest(NaviampSettingsCategory.AboutDiagnostics, about = NaviampAboutUi(version = "v2.13.0"))
        }
        installSource("Unknown")
        onAllNodesWithText("A new release can take a while to reach the store you installed from.").assertCountEquals(0)
        onNodeWithText("View Release").performScrollTo().performClick()
        assertEquals(listOf(releaseUrl), opened)
    }

    @Test fun televisionAboutNamesTheInstallSource() = runComposeUiTest {
        val host = Host(NaviampInstallSignals(NaviampInstallPlatform.Android, installerPackage = "org.fdroid.fdroid"))
        show(host) {
            TelevisionAboutSettings(
                NaviampAppShellUiState(general = NaviampGeneralSettingsUi(about = NaviampAboutUi(version = "v2.13.0"))),
                NaviampColors.Dark,
            )
        }
        onNodeWithText("Install source").assertExists()
        onNodeWithText("F-Droid").assertExists()
    }

    /** The television shell runs the same update check, so TV About offers the routed action too. */
    @Test fun televisionAboutOffersTheRoutedUpdate() = runComposeUiTest {
        val host = Host(NaviampInstallSignals(NaviampInstallPlatform.Android, installerPackage = "com.android.vending"))
        val state = NaviampAppShellUiState(
            shellChrome = NaviampShellChromeUi(supportsApplicationUpdates = true),
            general = NaviampGeneralSettingsUi(about = NaviampAboutUi(version = "v2.13.0")),
        )
        show(host) {
            NaviampApplicationUpdates(state.shellChrome, state.general.interfaceSettings, "v2.13.0", Checker(release), notices = null) {
                TelevisionAboutSettings(state, NaviampColors.Dark)
            }
        }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Open Google Play").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Naviamp v2.14.0 is available. You are currently running v2.13.0. " +
            "A new release can take a while to reach the store you installed from.").assertExists()
        onAllNodesWithText("Later").assertCountEquals(0)
        onNodeWithText("Open Google Play").performClick()
        assertEquals(listOf(NaviampGooglePlayListingUrl to "com.android.vending"), host.openedInInstaller)
    }

    @Test fun theLabelsFollowTheSelectedLanguage() = runComposeUiTest {
        val host = Host(NaviampInstallSignals(NaviampInstallPlatform.Windows, windowsPackageFamilyName = "Goosepod.Naviamp_x"))
        val route = naviampUpdateRoute(naviampInstallation(host), releaseUrl)
        show(host, mutableStateOf(NaviampUpdateOffer(release, route, announced = null))) {
            NaviampLocaleEnvironment(app.naviamp.domain.settings.InterfaceLanguage.German, createNaviampLocaleEffect()) {
                SettingsUnderTest(NaviampSettingsCategory.AboutDiagnostics, about = NaviampAboutUi(version = "v2.13.0"))
            }
        }
        installSource("Microsoft Store", title = "Installationsquelle")
        onNodeWithText("Microsoft Store öffnen").assertExists()
    }
}
