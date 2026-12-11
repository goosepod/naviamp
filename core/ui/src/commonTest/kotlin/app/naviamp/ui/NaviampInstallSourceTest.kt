package app.naviamp.ui

import app.naviamp.domain.network.SharedHttpClient
import app.naviamp.domain.network.SharedHttpResponse
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NaviampInstallSourceTest {
    private val releaseUrl = "https://github.com/goosepod/naviamp/releases/tag/v2.14.0"
    private val release = NaviampAvailableUpdate("v2.14.0", "Naviamp v2.14.0", releaseUrl)

    private fun route(signals: NaviampInstallSignals) = naviampUpdateRoute(naviampInstallation(signals), releaseUrl)

    private fun assertRelease(signals: NaviampInstallSignals, source: NaviampInstallSource) {
        assertEquals(source, naviampInstallation(signals).source)
        val route = route(signals)
        assertEquals(NaviampUpdateDestinationKind.GitHubRelease, route.kind)
        assertEquals(releaseUrl, route.uri)
        assertEquals(NaviampUpdateActionLabel.ViewRelease, route.actionLabel)
        assertEquals(NaviampUpdateAvailability.ReleasePublished, route.availability)
        assertNull(route.installerPackage)
        assertNull(route.terminalCommand)
    }

    private fun assertStore(
        signals: NaviampInstallSignals,
        source: NaviampInstallSource,
        kind: NaviampUpdateDestinationKind,
        uri: String,
        label: NaviampUpdateActionLabel,
        availability: NaviampUpdateAvailability = NaviampUpdateAvailability.Unverifiable,
    ): NaviampUpdateRoute {
        assertEquals(source, naviampInstallation(signals).source)
        val route = route(signals)
        assertEquals(kind, route.kind)
        assertEquals(uri, route.uri)
        assertEquals(label, route.actionLabel)
        assertEquals(availability, route.availability)
        assertEquals(releaseUrl, route.fallbackUri)
        return route
    }

    @Test
    fun androidGooglePlayOpensThePlayListing() {
        val route = assertStore(
            NaviampInstallSignals(NaviampInstallPlatform.Android, installerPackage = "com.android.vending"),
            NaviampInstallSource.GooglePlay,
            NaviampUpdateDestinationKind.GooglePlay,
            "https://play.google.com/store/apps/details?id=app.naviamp.android",
            NaviampUpdateActionLabel.OpenStore("Google Play"),
        )
        assertEquals("com.android.vending", route.installerPackage)
    }

    @Test
    fun androidFDroidAndCompatibleClientsOpenNaviampInThatClient() {
        listOf("org.fdroid.fdroid", "org.fdroid.basic", "com.looker.droidify", "com.machiav3lli.fdroid").forEach { client ->
            val route = assertStore(
                NaviampInstallSignals(NaviampInstallPlatform.Android, installerPackage = client),
                NaviampInstallSource.FDroid,
                NaviampUpdateDestinationKind.FDroid,
                "market://details?id=app.naviamp.android",
                NaviampUpdateActionLabel.OpenStore("F-Droid"),
            )
            assertEquals(client, route.installerPackage)
        }
    }

    @Test
    fun androidDirectApkOpensTheRelease() {
        listOf(null, "", "  ", "com.google.android.packageinstaller", "com.example.files").forEach { installer ->
            assertRelease(
                NaviampInstallSignals(NaviampInstallPlatform.Android, installerPackage = installer),
                NaviampInstallSource.DirectDownload,
            )
        }
    }

    @Test
    fun iosTestFlightOpensTestFlight() {
        assertStore(
            NaviampInstallSignals(NaviampInstallPlatform.Ios, storeReceiptName = "sandboxReceipt"),
            NaviampInstallSource.TestFlight,
            NaviampUpdateDestinationKind.TestFlight,
            "https://testflight.apple.com/join/efbB6TFd",
            NaviampUpdateActionLabel.OpenStore("TestFlight"),
        )
    }

    @Test
    fun macTestFlightOpensTestFlight() {
        assertStore(
            NaviampInstallSignals(NaviampInstallPlatform.MacOs, storeReceiptName = "sandboxReceipt"),
            NaviampInstallSource.TestFlight,
            NaviampUpdateDestinationKind.TestFlight,
            "https://testflight.apple.com/join/vZ48sYNh",
            NaviampUpdateActionLabel.OpenStore("TestFlight"),
        )
    }

    @Test
    fun iosSideloadedIpaOpensTheRelease() {
        assertRelease(NaviampInstallSignals(NaviampInstallPlatform.Ios), NaviampInstallSource.DirectDownload)
        // A re-signed or development build keeps its profile whatever receipt path the system reports.
        listOf("sandboxReceipt", "receipt").forEach { receipt ->
            assertRelease(
                NaviampInstallSignals(
                    NaviampInstallPlatform.Ios,
                    storeReceiptName = receipt,
                    provisioningProfileEmbedded = true,
                ),
                NaviampInstallSource.DirectDownload,
            )
        }
    }

    @Test
    fun appleStoreCopiesWithoutAPublishedListingOfferTheReleaseButAreNeverAnnounced() {
        fun assertUnlisted(signals: NaviampInstallSignals, source: NaviampInstallSource) {
            assertEquals(source, naviampInstallation(signals).source)
            val route = route(signals)
            assertEquals(NaviampUpdateDestinationKind.GitHubRelease, route.kind)
            assertEquals(releaseUrl, route.uri)
            assertEquals(NaviampUpdateActionLabel.ViewRelease, route.actionLabel)
            assertEquals(NaviampUpdateAvailability.Unverifiable, route.availability)
        }
        listOf(NaviampInstallPlatform.Ios, NaviampInstallPlatform.Tvos).forEach { platform ->
            assertUnlisted(NaviampInstallSignals(platform, storeReceiptName = "receipt"), NaviampInstallSource.AppStore)
        }
        // No Apple TV beta link is published either.
        assertUnlisted(
            NaviampInstallSignals(NaviampInstallPlatform.Tvos, storeReceiptName = "sandboxReceipt"),
            NaviampInstallSource.TestFlight,
        )
    }

    @Test
    fun macAppStoreOpensTheMacAppStorePageAndChecksItsLiveVersion() {
        val route = assertStore(
            NaviampInstallSignals(NaviampInstallPlatform.MacOs, storeReceiptName = "receipt", storefrontCountry = "DE"),
            NaviampInstallSource.MacAppStore,
            NaviampUpdateDestinationKind.MacAppStore,
            "https://apps.apple.com/app/naviamp-music-player/id6821135881?platform=mac",
            NaviampUpdateActionLabel.OpenStore("Mac App Store"),
            NaviampUpdateAvailability.StoreLookup,
        )
        assertEquals("https://itunes.apple.com/lookup?id=6821135881&country=de", route.storeLookupUrl)
    }

    /** Availability differs between storefronts; without the user's own, no storefront may decide. */
    @Test
    fun aMacAppStoreCopyWithoutAKnownStorefrontLeavesTheUpdateToAbout() = runTest {
        listOf(null, "", "USA", "1x").forEach { storefront ->
            val installation = naviampInstallation(
                NaviampInstallSignals(NaviampInstallPlatform.MacOs, storeReceiptName = "receipt", storefrontCountry = storefront),
            )
            assertEquals(NaviampInstallSource.MacAppStore, installation.source)
            assertNull(installation.storefrontCountry, "$storefront")
            val offer = naviampUpdateOffer(release, "v2.13.0", installation) { error("no lookup without a storefront") }
            assertNull(offer.announced)
            assertTrue(offer.storePending)
            assertEquals(NaviampUpdateDestinationKind.MacAppStore, offer.route.kind)
            assertEquals(NaviampMacAppStoreListingUrl, offer.route.uri)
        }
        // The storefront belongs only to a Mac App Store copy.
        assertNull(naviampInstallation(NaviampInstallSignals(NaviampInstallPlatform.MacOs, storefrontCountry = "us")).storefrontCountry)
    }

    @Test
    fun macDirectDownloadOpensTheRelease() {
        assertRelease(NaviampInstallSignals(NaviampInstallPlatform.MacOs), NaviampInstallSource.DirectDownload)
        // A provisioning profile says nothing about a Mac bundle's source.
        assertEquals(
            NaviampInstallSource.MacAppStore,
            naviampInstallation(
                NaviampInstallSignals(
                    NaviampInstallPlatform.MacOs,
                    storeReceiptName = "receipt",
                    provisioningProfileEmbedded = true,
                ),
            ).source,
        )
    }

    @Test
    fun windowsMicrosoftStoreOpensTheStoreListing() {
        assertStore(
            NaviampInstallSignals(
                NaviampInstallPlatform.Windows,
                windowsPackageFamilyName = "Goosepod.Naviamp_abcdefghjkmnp",
            ),
            NaviampInstallSource.MicrosoftStore,
            NaviampUpdateDestinationKind.MicrosoftStore,
            "https://apps.microsoft.com/detail/9PCFJ644LXLL",
            NaviampUpdateActionLabel.OpenStore("Microsoft Store"),
        )
    }

    @Test
    fun windowsInstallerOrPortableOpensTheRelease() {
        listOf(null, "", " ").forEach { family ->
            assertRelease(
                NaviampInstallSignals(NaviampInstallPlatform.Windows, windowsPackageFamilyName = family),
                NaviampInstallSource.DirectDownload,
            )
        }
    }

    @Test
    fun linuxFlatpakOpensTheSoftwareCenterAndShowsTheUpdateCommand() {
        val route = assertStore(
            NaviampInstallSignals(NaviampInstallPlatform.Linux, flatpakApplicationId = "io.github.goosepod.Naviamp"),
            NaviampInstallSource.Flatpak,
            NaviampUpdateDestinationKind.SoftwareCenter,
            "appstream://io.github.goosepod.Naviamp",
            NaviampUpdateActionLabel.OpenSoftwareCenter,
        )
        assertEquals("flatpak update io.github.goosepod.Naviamp", route.terminalCommand)
    }

    @Test
    fun linuxPackagesOpenTheRelease() {
        listOf(null, "").forEach { flatpak ->
            assertRelease(
                NaviampInstallSignals(NaviampInstallPlatform.Linux, flatpakApplicationId = flatpak),
                NaviampInstallSource.DirectDownload,
            )
        }
    }

    @Test
    fun unknownKeepsTheReleaseBehavior() {
        assertRelease(NaviampInstallSignals(), NaviampInstallSource.Unknown)
        // Signals from another platform never classify an unknown one.
        assertRelease(
            NaviampInstallSignals(installerPackage = "com.android.vending", storeReceiptName = "receipt"),
            NaviampInstallSource.Unknown,
        )
        assertEquals(NaviampInstallation.Unknown, naviampInstallation(null as NaviampInstallHost?))
        assertEquals(
            NaviampInstallation.Unknown,
            naviampInstallation(NaviampInstallHost { error("detection failed") }),
        )
        assertEquals(NaviampInstallation.Unknown, NaviampInstallEnvironment().installation)
        assertEquals(
            NaviampInstallSource.Flatpak,
            NaviampInstallEnvironment(
                NaviampInstallHost { NaviampInstallSignals(NaviampInstallPlatform.Linux, flatpakApplicationId = "x") },
            ).installation.source,
        )
    }

    @Test
    fun onlyTheInstallingStoreClientIsRemembered() {
        assertNull(
            naviampInstallation(
                NaviampInstallSignals(NaviampInstallPlatform.Android, installerPackage = "com.example.files"),
            ).installerPackage,
        )
        assertNull(
            naviampInstallation(
                NaviampInstallSignals(NaviampInstallPlatform.Windows, installerPackage = "com.android.vending"),
            ).installerPackage,
        )
    }

    @Test
    fun directAndUnknownInstallationsAnnounceAPublishedRelease() = runTest {
        listOf(
            NaviampInstallation.Unknown,
            NaviampInstallation(NaviampInstallSource.DirectDownload, NaviampInstallPlatform.Android),
            NaviampInstallation(NaviampInstallSource.DirectDownload, NaviampInstallPlatform.Ios),
            NaviampInstallation(NaviampInstallSource.DirectDownload, NaviampInstallPlatform.MacOs),
            NaviampInstallation(NaviampInstallSource.DirectDownload, NaviampInstallPlatform.Windows),
            NaviampInstallation(NaviampInstallSource.DirectDownload, NaviampInstallPlatform.Linux),
        ).forEach { installation ->
            val offer = naviampUpdateOffer(release, "v2.13.0", installation) { error("no store to ask") }
            assertEquals(release, offer.announced)
            assertEquals(release, offer.available)
            assertFalse(offer.storePending)
        }
    }

    @Test
    fun storesThatCannotBeCheckedNeverAnnounceButStillOfferTheRoutedAction() = runTest {
        listOf(
            NaviampInstallation(NaviampInstallSource.GooglePlay, NaviampInstallPlatform.Android),
            NaviampInstallation(NaviampInstallSource.FDroid, NaviampInstallPlatform.Android, "org.fdroid.fdroid"),
            NaviampInstallation(NaviampInstallSource.TestFlight, NaviampInstallPlatform.Ios),
            NaviampInstallation(NaviampInstallSource.TestFlight, NaviampInstallPlatform.MacOs),
            NaviampInstallation(NaviampInstallSource.MicrosoftStore, NaviampInstallPlatform.Windows),
            NaviampInstallation(NaviampInstallSource.Flatpak, NaviampInstallPlatform.Linux),
            NaviampInstallation(NaviampInstallSource.AppStore, NaviampInstallPlatform.Ios),
            NaviampInstallation(NaviampInstallSource.AppStore, NaviampInstallPlatform.Tvos),
            NaviampInstallation(NaviampInstallSource.TestFlight, NaviampInstallPlatform.Tvos),
        ).forEach { installation ->
            val offer = naviampUpdateOffer(release, "v2.13.0", installation) { error("no lookup for $installation") }
            assertNull(offer.announced, installation.toString())
            assertEquals(release, offer.available)
            assertTrue(offer.storePending)
        }
    }

    private val macAppStore = NaviampInstallation(NaviampInstallSource.MacAppStore, NaviampInstallPlatform.MacOs, storefrontCountry = "us")
    private val usLookupUrl = naviampMacAppStoreLookupUrl("us")

    @Test
    fun aCheckableStoreAnnouncesOnlyOnceItListsTheRelease() = runTest {
        val asked = mutableListOf<String>()
        val listed = naviampUpdateOffer(release, "v2.13.0", macAppStore) { url -> asked += url; "2.14.0" }
        assertEquals(listOf(usLookupUrl), asked)
        assertEquals(release, listed.announced)
        assertFalse(listed.storePending)

        listOf("2.13.0", "2.12.2").forEach { stillOld ->
            val waiting = naviampUpdateOffer(release, "v2.13.0", macAppStore) { stillOld }
            assertNull(waiting.announced, stillOld)
            assertEquals(release, waiting.available)
            assertTrue(waiting.storePending)
        }
    }

    @Test
    fun aCheckableStoreAnnouncesTheVersionItActuallyOffers() = runTest {
        val newest = NaviampAvailableUpdate("v2.14.1", "Naviamp v2.14.1", releaseUrl)
        val offer = naviampUpdateOffer(newest, "v2.13.0", macAppStore) { "2.14.0" }
        assertEquals(NaviampAvailableUpdate("v2.14.0", "Naviamp v2.14.0", releaseUrl), offer.announced)
        assertEquals("v2.14.0", offer.available.version)
        assertFalse(offer.storePending)

        // A store ahead of the newest release Naviamp found still means that release is obtainable.
        assertEquals(release, naviampUpdateOffer(release, "v2.13.0", macAppStore) { "2.15.0" }.announced)
    }

    @Test
    fun anUnknownStoreAnswerNeverAnnounces() = runTest {
        val answers: List<suspend (String) -> String?> = listOf(
            { null },
            { "" },
            { "not a version" },
            { error("offline") },
        )
        answers.forEach { answer ->
            val offer = naviampUpdateOffer(release, "v2.13.0", macAppStore, answer)
            assertNull(offer.announced)
            assertTrue(offer.storePending)
            assertEquals(NaviampUpdateDestinationKind.MacAppStore, offer.route.kind)
        }
    }

    @Test
    fun theStoreLookupReadsTheLiveVersion() = runTest {
        val requested = mutableListOf<String>()
        val checker = HttpNaviampApplicationUpdateChecker(
            LookupHttpClient { url -> requested += url; """{"resultCount":1,"results":[{"kind":"mac-software","version":"2.13.0"}]}""" },
        )
        assertEquals("2.13.0", checker.storeVersion(usLookupUrl))
        assertEquals(listOf(usLookupUrl), requested)

        listOf(
            """{"resultCount":0,"results":[]}""",
            """{"results":[{"version":""}]}""",
            """{"results":[{"kind":"mac-software"}]}""",
            """{"results":{}}""",
            "<html>unavailable</html>",
            null,
        ).forEach { body ->
            assertNull(lookUpNaviampStoreVersion(usLookupUrl, LookupHttpClient { body }), body)
        }
        // A checker that cannot ask a store reports nothing rather than guessing.
        assertNull(NaviampApplicationUpdateChecker { _, _ -> null }.storeVersion(usLookupUrl))
    }

    private class RecordingHost(private val opens: Boolean) : NaviampInstallHost {
        val opened = mutableListOf<Pair<String, String>>()
        override fun installSignals() = NaviampInstallSignals()
        override fun openInInstaller(uri: String, installerPackage: String): Boolean {
            opened += uri to installerPackage
            return opens
        }
    }

    private val fdroidRoute = naviampUpdateRoute(
        NaviampInstallation(NaviampInstallSource.FDroid, NaviampInstallPlatform.Android, "org.fdroid.fdroid"),
        releaseUrl,
    )

    @Test
    fun theInstallingClientIsPreferred() {
        val host = RecordingHost(opens = true)
        val opened = mutableListOf<String>()
        openNaviampUpdateRoute(fdroidRoute, host, opened::add)
        assertEquals(listOf(NaviampAndroidStoreDetailsUri to "org.fdroid.fdroid"), host.opened)
        assertEquals(emptyList(), opened)
    }

    @Test
    fun aClientThatCannotBeOpenedFallsBackToAnyHandlerThenTheRelease() {
        val opened = mutableListOf<String>()
        openNaviampUpdateRoute(fdroidRoute, RecordingHost(opens = false), opened::add)
        assertEquals(listOf(NaviampAndroidStoreDetailsUri), opened)

        opened.clear()
        val failingHost = object : NaviampInstallHost {
            override fun installSignals() = NaviampInstallSignals()
            override fun openInInstaller(uri: String, installerPackage: String): Boolean = error("no activity")
        }
        openNaviampUpdateRoute(fdroidRoute, failingHost) { uri ->
            opened += uri
            if (uri == NaviampAndroidStoreDetailsUri) error("no handler")
        }
        assertEquals(listOf(NaviampAndroidStoreDetailsUri, releaseUrl), opened)
    }

    @Test
    fun aReleaseRouteOpensOnlyTheRelease() {
        val host = RecordingHost(opens = true)
        val opened = mutableListOf<String>()
        openNaviampUpdateRoute(naviampUpdateRoute(NaviampInstallation.Unknown, releaseUrl), host) { uri ->
            opened += uri
            error("no browser")
        }
        assertEquals(emptyList(), host.opened)
        assertEquals(listOf(releaseUrl), opened)
    }
}

private class LookupHttpClient(private val body: (String) -> String?) : SharedHttpClient {
    override suspend fun get(url: String, headers: Map<String, String>): String? = body(url)
    override suspend fun getBytes(url: String, headers: Map<String, String>): ByteArray? = null
    override suspend fun getResponse(url: String, headers: Map<String, String>): SharedHttpResponse? = null
    override suspend fun download(
        url: String,
        headers: Map<String, String>,
        writeChunk: suspend (bytes: ByteArray, count: Int) -> Unit,
    ): Boolean = false
}
