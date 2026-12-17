package app.naviamp.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.LocalUriHandler
import app.naviamp.domain.network.KtorSharedHttpClient
import app.naviamp.domain.network.SharedHttpClient
import app.naviamp.domain.settings.ApplicationUpdateChannel
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.ui.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class NaviampAvailableUpdate(
    val version: String,
    val name: String,
    val releaseUrl: String,
)

fun interface NaviampApplicationUpdateChecker {
    suspend fun latestUpdate(
        currentVersion: String,
        channel: ApplicationUpdateChannel,
    ): NaviampAvailableUpdate?

    /** The version a store's public lookup lists as live, or null when it cannot be learned. */
    suspend fun storeVersion(lookupUrl: String): String? = null
}

class HttpNaviampApplicationUpdateChecker(
    private val client: SharedHttpClient,
) : NaviampApplicationUpdateChecker {
    override suspend fun latestUpdate(
        currentVersion: String,
        channel: ApplicationUpdateChannel,
    ): NaviampAvailableUpdate? = checkForNaviampUpdate(currentVersion, channel, client)

    override suspend fun storeVersion(lookupUrl: String): String? = lookUpNaviampStoreVersion(lookupUrl, client)
}

/** Update discovery is portable product behavior; every host gets the same checker by default. */
fun defaultNaviampApplicationUpdateChecker(): NaviampApplicationUpdateChecker = DefaultNaviampApplicationUpdateChecker

private object DefaultNaviampApplicationUpdateChecker : NaviampApplicationUpdateChecker {
    private val http by lazy { HttpNaviampApplicationUpdateChecker(KtorSharedHttpClient()) }

    override suspend fun latestUpdate(
        currentVersion: String,
        channel: ApplicationUpdateChannel,
    ): NaviampAvailableUpdate? = http.latestUpdate(currentVersion, channel)

    override suspend fun storeVersion(lookupUrl: String): String? = http.storeVersion(lookupUrl)
}

/**
 * Runs the update check for an application shell and provides its result to About through
 * [LocalNaviampUpdateOffer]. The standard and television shells both wrap their content in it, so
 * each offers the same routed update action.
 */
@Composable
fun NaviampApplicationUpdates(
    shellChrome: NaviampShellChromeUi,
    interfaceSettings: InterfaceSettings,
    currentVersion: String,
    checker: NaviampApplicationUpdateChecker?,
    notices: NaviampUpdateNoticeScheduler?,
    content: @Composable () -> Unit,
) {
    // About reads the offer; holding it as state keeps a new release from recomposing the shell.
    val updateOffer = remember { mutableStateOf<NaviampUpdateOffer?>(null) }
    CompositionLocalProvider(LocalNaviampUpdateOffer provides updateOffer) {
        NaviampApplicationUpdateEffect(
            enabled = shellChrome.supportsApplicationUpdates && interfaceSettings.checkForUpdates,
            currentVersion = currentVersion,
            channel = interfaceSettings.applicationUpdateChannel ?: defaultApplicationUpdateChannel(currentVersion),
            checker = checker,
            notices = notices,
            offer = updateOffer,
        )
        content()
    }
}

@Composable
fun NaviampApplicationUpdateEffect(
    enabled: Boolean,
    currentVersion: String,
    channel: ApplicationUpdateChannel,
    checker: NaviampApplicationUpdateChecker?,
    /** Caps and spaces announcements per release; null keeps an in-memory history for this composition. */
    notices: NaviampUpdateNoticeScheduler? = null,
    /** Receives every newer release found, announced or not, so About can offer the routed action. */
    offer: MutableState<NaviampUpdateOffer?> = remember { mutableStateOf(null) },
) {
    var announcedOffer by remember { mutableStateOf<NaviampUpdateOffer?>(null) }
    val fallbackScheduler = remember {
        NaviampUpdateNoticeScheduler(MemoryNaviampUpdateNoticeHistoryStore(), ::naviampUpdateNoticeNowEpochMillis)
    }
    // The check loop outlives recomposition; it must always consult the current device history.
    val scheduler by rememberUpdatedState(notices ?: fallbackScheduler)
    val install by rememberUpdatedState(LocalNaviampInstallEnvironment.current)
    val uriHandler = LocalUriHandler.current
    // Launched before the check, so a release found for the current channel is never cleared after it.
    LaunchedEffect(enabled, channel) {
        if (!enabled) announcedOffer = null
        offer.value = null
    }
    NaviampUpdateCheckEffect(
        enabled = enabled,
        currentVersion = currentVersion,
        channel = channel,
        checker = checker,
        onUpdateAvailable = { release ->
            val found = naviampUpdateOffer(release, currentVersion, install.installation) { lookupUrl ->
                checker?.storeVersion(lookupUrl)
            }
            offer.value = found
            // Showing the notice is what counts, whether it then ends in Later or the routed action.
            val announced = found.announced
            if (announced != null && announcedOffer == null && scheduler.claim(announced)) announcedOffer = found
        },
    )
    announcedOffer?.let { shown ->
        val update = shown.announced ?: return@let
        NaviampPopupPresence()
        NaviampAlertDialog(
            onDismissRequest = { announcedOffer = null },
            title = { Text(stringResource(Res.string.misc2_update_available_title)) },
            text = {
                Text(stringResource(Res.string.misc2_update_available_message, update.name, currentVersion))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        announcedOffer = null
                        install.open(shown.route, uriHandler::openUri)
                    },
                ) {
                    Text(shown.route.actionLabel.text())
                }
            },
            dismissButton = {
                TextButton(onClick = { announcedOffer = null }) {
                    Text(stringResource(Res.string.misc2_later))
                }
            },
        )
    }
}

@Composable
internal fun NaviampUpdateActionLabel.text(): String = when (this) {
    NaviampUpdateActionLabel.ViewRelease -> stringResource(Res.string.misc2_view_release)
    NaviampUpdateActionLabel.OpenSoftwareCenter -> stringResource(Res.string.update_open_software_center)
    is NaviampUpdateActionLabel.OpenStore -> stringResource(Res.string.update_open_store, storeName)
}

/** The install source as About names it; store names are proper nouns and stay untranslated. */
@Composable
internal fun NaviampInstallSource.label(): String = when (this) {
    NaviampInstallSource.GooglePlay -> GooglePlayName
    NaviampInstallSource.FDroid -> FDroidName
    NaviampInstallSource.AppStore -> AppStoreName
    NaviampInstallSource.MacAppStore -> MacAppStoreName
    NaviampInstallSource.TestFlight -> TestFlightName
    NaviampInstallSource.MicrosoftStore -> MicrosoftStoreName
    NaviampInstallSource.Flatpak -> FlatpakName
    NaviampInstallSource.DirectDownload -> stringResource(Res.string.install_source_direct_download)
    NaviampInstallSource.Unknown -> stringResource(Res.string.install_source_unknown)
}

@Composable
fun NaviampUpdateCheckEffect(
    enabled: Boolean,
    currentVersion: String,
    channel: ApplicationUpdateChannel,
    checker: NaviampApplicationUpdateChecker?,
    onUpdateAvailable: suspend (NaviampAvailableUpdate) -> Unit,
) {
    LaunchedEffect(enabled, currentVersion, channel, checker) {
        if (!enabled || checker == null) return@LaunchedEffect
        while (true) {
            runCatching { checker.latestUpdate(currentVersion, channel) }
                .getOrNull()
                ?.let { update -> runCatching { onUpdateAvailable(update) } }
            delay(NaviampUpdateCheckIntervalMillis)
        }
    }
}

internal suspend fun checkForNaviampUpdate(
    currentVersion: String,
    channel: ApplicationUpdateChannel,
    client: SharedHttpClient,
): NaviampAvailableUpdate? {
    val body = client.get(
        NaviampLatestReleaseApiUrl,
        headers = mapOf("Accept" to "application/vnd.github+json"),
    ) ?: return null
    val release = Json.parseToJsonElement(body).jsonArray
        .map { it.jsonObject }
        .filterNot { it["draft"]?.jsonPrimitive?.booleanOrNull == true }
        .filter { channel == ApplicationUpdateChannel.Beta || it["prerelease"]?.jsonPrimitive?.booleanOrNull != true }
        .mapNotNull { candidate ->
            val tag = candidate["tag_name"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val version = tag.naviampVersion() ?: return@mapNotNull null
            Triple(candidate, tag, version)
        }
        .filter { (_, tag, _) -> isNewerNaviampVersion(tag, currentVersion) }
        .maxByOrNull { (_, _, version) -> version }
        ?: return null
    val (releaseJson, tag) = release
    return NaviampAvailableUpdate(
        version = tag,
        name = releaseJson["name"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: tag,
        releaseUrl = releaseJson["html_url"]?.jsonPrimitive?.content ?: NaviampReleasesUrl,
    )
}

/** Reads the live version from an App Store lookup response; anything else is unknown. */
internal suspend fun lookUpNaviampStoreVersion(lookupUrl: String, client: SharedHttpClient): String? {
    val body = client.get(lookupUrl, headers = mapOf("Accept" to "application/json")) ?: return null
    return runCatching {
        Json.parseToJsonElement(body).jsonObject["results"]?.jsonArray?.firstOrNull()
            ?.jsonObject?.get("version")?.jsonPrimitive?.content
    }.getOrNull()?.takeIf { it.isNotBlank() }
}

internal fun isNewerNaviampVersion(candidate: String, current: String): Boolean {
    val candidateVersion = candidate.naviampVersion() ?: return false
    val currentVersion = current.naviampVersion() ?: return false
    return candidateVersion > currentVersion
}

internal fun isNaviampPrerelease(version: String): Boolean = version.naviampVersion()?.prerelease != null

fun defaultApplicationUpdateChannel(currentVersion: String): ApplicationUpdateChannel =
    if (currentVersion.naviampVersion()?.prerelease != null) {
        ApplicationUpdateChannel.Beta
    } else {
        ApplicationUpdateChannel.Stable
    }

private data class NaviampVersion(
    val numbers: List<Int>,
    val prerelease: List<String>?,
) : Comparable<NaviampVersion> {
    override fun compareTo(other: NaviampVersion): Int {
        val numberCount = maxOf(numbers.size, other.numbers.size)
        repeat(numberCount) { index ->
            val comparison = numbers.getOrElse(index) { 0 }.compareTo(other.numbers.getOrElse(index) { 0 })
            if (comparison != 0) return comparison
        }
        if (prerelease == null) return if (other.prerelease == null) 0 else 1
        if (other.prerelease == null) return -1
        repeat(maxOf(prerelease.size, other.prerelease.size)) { index ->
            val left = prerelease.getOrNull(index) ?: return -1
            val right = other.prerelease.getOrNull(index) ?: return 1
            val leftNumber = left.toIntOrNull()
            val rightNumber = right.toIntOrNull()
            val comparison = when {
                leftNumber != null && rightNumber != null -> leftNumber.compareTo(rightNumber)
                leftNumber != null -> -1
                rightNumber != null -> 1
                else -> left.compareTo(right)
            }
            if (comparison != 0) return comparison
        }
        return 0
    }
}

private fun String.naviampVersion(): NaviampVersion? {
    val value = trim().removePrefix("v").removePrefix("V").substringBefore('+')
    val numberText = value.substringBefore('-')
    val numbers = numberText.split('.').map { it.toIntOrNull() ?: return null }
    if (numbers.isEmpty()) return null
    val prerelease = value.substringAfter('-', missingDelimiterValue = "")
        .takeIf { it.isNotBlank() }
        ?.split('.', '-')
        ?.takeIf { parts -> parts.all { it.isNotBlank() } }
        ?: if ('-' in value) return null else null
    return NaviampVersion(numbers, prerelease)
}

const val NaviampReleasesUrl = "https://github.com/goosepod/naviamp/releases"
private const val NaviampLatestReleaseApiUrl = "https://api.github.com/repos/goosepod/naviamp/releases?per_page=30"
private const val NaviampUpdateCheckIntervalMillis = 24L * 60L * 60L * 1_000L
