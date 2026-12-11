package app.naviamp.ui

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import kotlin.coroutines.cancellation.CancellationException

enum class NaviampInstallPlatform { Android, Ios, Tvos, MacOs, Windows, Linux, Unknown }

/**
 * Raw device facts that only a host can read. Hosts report what they observe and never decide
 * what it means: [naviampInstallation] owns the interpretation.
 */
data class NaviampInstallSignals(
    val platform: NaviampInstallPlatform = NaviampInstallPlatform.Unknown,
    /** Android: package name of the application that installed Naviamp. */
    val installerPackage: String? = null,
    /** Apple: file name of the application's store receipt (`receipt` or `sandboxReceipt`). */
    val storeReceiptName: String? = null,
    /** iOS and tvOS: the bundle carries a provisioning profile, as development and re-signed builds do. */
    val provisioningProfileEmbedded: Boolean = false,
    /** Windows: package family name when the process runs with package identity. */
    val windowsPackageFamilyName: String? = null,
    /** Linux: application id of the Flatpak sandbox the process runs in. */
    val flatpakApplicationId: String? = null,
    /** macOS: two-letter country code of the Apple Account's App Store storefront, when the store reports one. */
    val storefrontCountry: String? = null,
)

/** The one contract through which a host supplies install detection and its native store hand-off. */
fun interface NaviampInstallHost {
    fun installSignals(): NaviampInstallSignals

    /** Opens [uri] inside the installed application [installerPackage]; false when the host cannot. */
    fun openInInstaller(uri: String, installerPackage: String): Boolean = false
}

/** Where this copy of Naviamp came from. A device fact: never a setting, never exported or synced. */
enum class NaviampInstallSource {
    GooglePlay,
    FDroid,
    AppStore,
    MacAppStore,
    TestFlight,
    MicrosoftStore,
    Flatpak,
    /** A package the user downloaded: APK, IPA, DMG, MSI/EXE or portable, DEB/RPM/ZIP. */
    DirectDownload,
    Unknown,
}

data class NaviampInstallation(
    val source: NaviampInstallSource = NaviampInstallSource.Unknown,
    val platform: NaviampInstallPlatform = NaviampInstallPlatform.Unknown,
    /** Android only: the installing client, so its own page can be opened. */
    val installerPackage: String? = null,
    /** Mac App Store only: the storefront whose listing decides whether an update is available. */
    val storefrontCountry: String? = null,
) {
    companion object {
        val Unknown = NaviampInstallation()
    }
}

/** Interprets host signals. Anything unrecognized on a known platform is a direct download. */
fun naviampInstallation(signals: NaviampInstallSignals): NaviampInstallation {
    val installer = signals.installerPackage?.trim()?.takeIf { it.isNotEmpty() }
    val source = when (signals.platform) {
        NaviampInstallPlatform.Android -> when (installer) {
            in GooglePlayInstallerPackages -> NaviampInstallSource.GooglePlay
            in FDroidInstallerPackages -> NaviampInstallSource.FDroid
            else -> NaviampInstallSource.DirectDownload
        }
        NaviampInstallPlatform.Ios, NaviampInstallPlatform.Tvos -> when {
            signals.provisioningProfileEmbedded -> NaviampInstallSource.DirectDownload
            signals.storeReceiptName == TestFlightReceiptName -> NaviampInstallSource.TestFlight
            signals.storeReceiptName == StoreReceiptName -> NaviampInstallSource.AppStore
            else -> NaviampInstallSource.DirectDownload
        }
        NaviampInstallPlatform.MacOs -> when (signals.storeReceiptName) {
            TestFlightReceiptName -> NaviampInstallSource.TestFlight
            StoreReceiptName -> NaviampInstallSource.MacAppStore
            else -> NaviampInstallSource.DirectDownload
        }
        NaviampInstallPlatform.Windows ->
            if (signals.windowsPackageFamilyName.isNullOrBlank()) NaviampInstallSource.DirectDownload
            else NaviampInstallSource.MicrosoftStore
        NaviampInstallPlatform.Linux ->
            if (signals.flatpakApplicationId.isNullOrBlank()) NaviampInstallSource.DirectDownload
            else NaviampInstallSource.Flatpak
        NaviampInstallPlatform.Unknown -> NaviampInstallSource.Unknown
    }
    return NaviampInstallation(
        source = source,
        platform = signals.platform,
        installerPackage = installer.takeIf {
            source == NaviampInstallSource.GooglePlay || source == NaviampInstallSource.FDroid
        },
        storefrontCountry = signals.storefrontCountry?.trim()?.lowercase()
            ?.takeIf { source == NaviampInstallSource.MacAppStore && it.length == 2 && it.all(Char::isLetter) },
    )
}

/** A host that is missing or fails to report leaves the install source unknown. */
fun naviampInstallation(host: NaviampInstallHost?): NaviampInstallation =
    host?.let { runCatching { naviampInstallation(it.installSignals()) }.getOrNull() } ?: NaviampInstallation.Unknown

enum class NaviampUpdateDestinationKind {
    GitHubRelease,
    GooglePlay,
    FDroid,
    AppStore,
    MacAppStore,
    TestFlight,
    MicrosoftStore,
    SoftwareCenter,
}

/** How Naviamp can tell that the destination really offers a release. */
enum class NaviampUpdateAvailability {
    /** The published release is the thing the user installs. */
    ReleasePublished,
    /** The store publishes its live version at [NaviampUpdateRoute.storeLookupUrl]. */
    StoreLookup,
    /** The store's live version cannot be checked cheaply. */
    Unverifiable,
}

sealed interface NaviampUpdateActionLabel {
    data object ViewRelease : NaviampUpdateActionLabel
    data object OpenSoftwareCenter : NaviampUpdateActionLabel
    data class OpenStore(val storeName: String) : NaviampUpdateActionLabel
}

/** Where the update action of one installation leads. */
data class NaviampUpdateRoute(
    val kind: NaviampUpdateDestinationKind,
    val uri: String,
    val availability: NaviampUpdateAvailability,
    /** Opened when [uri] has no handler on the device. */
    val fallbackUri: String = uri,
    val storeLookupUrl: String? = null,
    val installerPackage: String? = null,
    /** A command the user can run instead when the destination does not open. */
    val terminalCommand: String? = null,
) {
    val actionLabel: NaviampUpdateActionLabel
        get() = when (kind) {
            NaviampUpdateDestinationKind.GitHubRelease -> NaviampUpdateActionLabel.ViewRelease
            NaviampUpdateDestinationKind.SoftwareCenter -> NaviampUpdateActionLabel.OpenSoftwareCenter
            NaviampUpdateDestinationKind.GooglePlay -> NaviampUpdateActionLabel.OpenStore(GooglePlayName)
            NaviampUpdateDestinationKind.FDroid -> NaviampUpdateActionLabel.OpenStore(FDroidName)
            NaviampUpdateDestinationKind.AppStore -> NaviampUpdateActionLabel.OpenStore(AppStoreName)
            NaviampUpdateDestinationKind.MacAppStore -> NaviampUpdateActionLabel.OpenStore(MacAppStoreName)
            NaviampUpdateDestinationKind.TestFlight -> NaviampUpdateActionLabel.OpenStore(TestFlightName)
            NaviampUpdateDestinationKind.MicrosoftStore -> NaviampUpdateActionLabel.OpenStore(MicrosoftStoreName)
        }
}

/**
 * Sends each installation back to the place it was installed from. A source with no published
 * listing for its platform keeps the release page, which is also the answer for unknown sources.
 */
fun naviampUpdateRoute(installation: NaviampInstallation, releaseUrl: String): NaviampUpdateRoute {
    val release = NaviampUpdateRoute(
        kind = NaviampUpdateDestinationKind.GitHubRelease,
        uri = releaseUrl,
        availability = NaviampUpdateAvailability.ReleasePublished,
    )
    fun store(
        kind: NaviampUpdateDestinationKind,
        uri: String,
        availability: NaviampUpdateAvailability = NaviampUpdateAvailability.Unverifiable,
        storeLookupUrl: String? = null,
        installerPackage: String? = null,
        terminalCommand: String? = null,
    ) = NaviampUpdateRoute(kind, uri, availability, releaseUrl, storeLookupUrl, installerPackage, terminalCommand)
    // A store copy with no published listing to open still cannot install the GitHub build, so
    // the release page is offered in About but never announced.
    val unlistedStore = release.copy(availability = NaviampUpdateAvailability.Unverifiable)
    return when (installation.source) {
        NaviampInstallSource.GooglePlay -> store(
            NaviampUpdateDestinationKind.GooglePlay,
            NaviampGooglePlayListingUrl,
            installerPackage = installation.installerPackage ?: GooglePlayInstallerPackages.first(),
        )
        NaviampInstallSource.FDroid -> store(
            NaviampUpdateDestinationKind.FDroid,
            NaviampAndroidStoreDetailsUri,
            installerPackage = installation.installerPackage,
        )
        // No iPhone, iPad or Apple TV App Store listing is published yet.
        NaviampInstallSource.AppStore -> unlistedStore
        // Availability differs between storefronts, so only the user's own storefront can say a
        // release has arrived. Without it, About offers the store and no popup is shown.
        NaviampInstallSource.MacAppStore -> installation.storefrontCountry?.let { country ->
            store(
                NaviampUpdateDestinationKind.MacAppStore,
                NaviampMacAppStoreListingUrl,
                availability = NaviampUpdateAvailability.StoreLookup,
                storeLookupUrl = naviampMacAppStoreLookupUrl(country),
            )
        } ?: store(NaviampUpdateDestinationKind.MacAppStore, NaviampMacAppStoreListingUrl)
        NaviampInstallSource.TestFlight -> when (installation.platform) {
            NaviampInstallPlatform.Ios -> store(NaviampUpdateDestinationKind.TestFlight, NaviampIosTestFlightUrl)
            NaviampInstallPlatform.MacOs -> store(NaviampUpdateDestinationKind.TestFlight, NaviampMacTestFlightUrl)
            else -> unlistedStore
        }
        NaviampInstallSource.MicrosoftStore ->
            store(NaviampUpdateDestinationKind.MicrosoftStore, NaviampMicrosoftStoreListingUrl)
        NaviampInstallSource.Flatpak -> store(
            NaviampUpdateDestinationKind.SoftwareCenter,
            NaviampFlatpakSoftwareCenterUri,
            terminalCommand = NaviampFlatpakUpdateCommand,
        )
        NaviampInstallSource.DirectDownload, NaviampInstallSource.Unknown -> release
    }
}

/**
 * One newer release as this installation should present it.
 *
 * [announced] is what a popup may announce: null whenever the destination is not known to offer a
 * newer version, in which case About alone reports [release] with the routed action.
 */
data class NaviampUpdateOffer(
    val release: NaviampAvailableUpdate,
    val route: NaviampUpdateRoute,
    val announced: NaviampAvailableUpdate?,
) {
    /** The version About names: what the destination offers, or the release it has yet to offer. */
    val available: NaviampAvailableUpdate get() = announced ?: release

    /** True when the store may not have this release yet. */
    val storePending: Boolean
        get() = announced == null && route.availability != NaviampUpdateAvailability.ReleasePublished
}

/**
 * Store-availability policy. A direct or unknown installation hears about a release as soon as it
 * is published. A store installation gets a popup only when the store itself lists a version newer
 * than the running one; an unknown, failed, or uncheckable store answer means no popup.
 */
suspend fun naviampUpdateOffer(
    release: NaviampAvailableUpdate,
    currentVersion: String,
    installation: NaviampInstallation,
    storeVersion: suspend (lookupUrl: String) -> String?,
): NaviampUpdateOffer {
    val route = naviampUpdateRoute(installation, release.releaseUrl)
    val announced = when (route.availability) {
        NaviampUpdateAvailability.ReleasePublished -> release
        NaviampUpdateAvailability.Unverifiable -> null
        NaviampUpdateAvailability.StoreLookup -> {
            val listed = route.storeLookupUrl?.let { url ->
                try {
                    storeVersion(url)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
            }?.trim()
            when {
                listed == null || !isNewerNaviampVersion(listed, currentVersion) -> null
                // The store already has the release, or something newer than Naviamp has seen published.
                !isNewerNaviampVersion(release.version, listed) -> release
                else -> {
                    val version = "v" + listed.removePrefix("v").removePrefix("V")
                    NaviampAvailableUpdate(version = version, name = "Naviamp $version", releaseUrl = release.releaseUrl)
                }
            }
        }
    }
    return NaviampUpdateOffer(release = release, route = route, announced = announced)
}

/** Opens [route], preferring the installing client, then any handler, then the release page. */
fun openNaviampUpdateRoute(route: NaviampUpdateRoute, host: NaviampInstallHost?, openUri: (String) -> Unit) {
    val installer = route.installerPackage
    if (installer != null && host != null &&
        runCatching { host.openInInstaller(route.uri, installer) }.getOrDefault(false)
    ) return
    if (runCatching { openUri(route.uri) }.isSuccess) return
    if (route.fallbackUri != route.uri) runCatching { openUri(route.fallbackUri) }
}

/** The detected installation together with the host able to hand off to its installer. */
@Immutable
class NaviampInstallEnvironment(
    val installation: NaviampInstallation = NaviampInstallation.Unknown,
    private val host: NaviampInstallHost? = null,
) {
    constructor(host: NaviampInstallHost?) : this(naviampInstallation(host), host)

    fun open(route: NaviampUpdateRoute, openUri: (String) -> Unit) = openNaviampUpdateRoute(route, host, openUri)
}

val LocalNaviampInstallEnvironment = staticCompositionLocalOf { NaviampInstallEnvironment() }

private val NoNaviampUpdateOffer: State<NaviampUpdateOffer?> = mutableStateOf(null)

/** The newer release found by the running update check, for About to present. */
val LocalNaviampUpdateOffer = compositionLocalOf { NoNaviampUpdateOffer }

internal const val GooglePlayName = "Google Play"
internal const val FDroidName = "F-Droid"
internal const val AppStoreName = "App Store"
internal const val MacAppStoreName = "Mac App Store"
internal const val TestFlightName = "TestFlight"
internal const val MicrosoftStoreName = "Microsoft Store"
internal const val FlatpakName = "Flatpak"

private const val StoreReceiptName = "receipt"
private const val TestFlightReceiptName = "sandboxReceipt"
private val GooglePlayInstallerPackages = listOf("com.android.vending")

/** F-Droid and clients that install from F-Droid repositories and show a page per application. */
private val FDroidInstallerPackages = listOf(
    "org.fdroid.fdroid",
    "org.fdroid.basic",
    "com.looker.droidify",
    "com.machiav3lli.fdroid",
)

private const val NaviampAndroidPackage = "app.naviamp.android"
const val NaviampGooglePlayListingUrl = "https://play.google.com/store/apps/details?id=$NaviampAndroidPackage"

/** Android's store-neutral application page link; the installing client receives it directly. */
const val NaviampAndroidStoreDetailsUri = "market://details?id=$NaviampAndroidPackage"
private const val NaviampMacAppStoreId = "6821135881"
const val NaviampMacAppStoreListingUrl =
    "https://apps.apple.com/app/naviamp-music-player/id$NaviampMacAppStoreId?platform=mac"
/** The Mac App Store listing as the [country] storefront offers it. */
fun naviampMacAppStoreLookupUrl(country: String): String =
    "https://itunes.apple.com/lookup?id=$NaviampMacAppStoreId&country=$country"
const val NaviampIosTestFlightUrl = "https://testflight.apple.com/join/efbB6TFd"
const val NaviampMacTestFlightUrl = "https://testflight.apple.com/join/vZ48sYNh"
const val NaviampMicrosoftStoreListingUrl = "https://apps.microsoft.com/detail/9PCFJ644LXLL"
private const val NaviampFlatpakApplicationId = "io.github.goosepod.Naviamp"
const val NaviampFlatpakSoftwareCenterUri = "appstream://$NaviampFlatpakApplicationId"
// No --user: the command then updates the app in whichever installation (per-user or system-wide) holds it.
const val NaviampFlatpakUpdateCommand = "flatpak update $NaviampFlatpakApplicationId"
