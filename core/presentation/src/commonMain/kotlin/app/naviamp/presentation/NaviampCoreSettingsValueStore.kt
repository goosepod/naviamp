package app.naviamp.presentation

import app.naviamp.domain.settings.CacheSettings
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.domain.settings.ProviderIdentitySettingsMigrationRepository
import app.naviamp.domain.settings.RecentRadioStream
import app.naviamp.domain.radio.MaxRecentRadioStreams
import app.naviamp.domain.settings.SavedInternetRadioStation
import app.naviamp.domain.settings.SettingsSyncRuntimeState
import app.naviamp.domain.settings.VisualizerSettings
import app.naviamp.domain.settings.normalized
import app.naviamp.domain.settings.migratedProviderIdentities
import app.naviamp.ui.NaviampUpdateNoticeHistory
import app.naviamp.ui.NaviampUpdateNoticeHistoryStore
import app.naviamp.ui.decodeNaviampUpdateNoticeHistory
import app.naviamp.ui.encodeNaviampUpdateNoticeHistory
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Opaque string persistence effect; hosts implement only their native key/value API. */
interface NaviampCoreSettingsValueStore {
    fun read(key: String): String?
    fun write(key: String, value: String)
}

/** Optional key-removal effect used only after a durable one-way settings migration. */
interface NaviampCoreMutableSettingsValueStore : NaviampCoreSettingsValueStore {
    fun remove(key: String)
}

/** Owns the portable settings keys, serialization, defaults, normalization, and Core mapping. */
data class NaviampCoreSettingsValueCatalog(
    val storedSettings: NaviampCoreStoredSettings,
    val savePlayback: (PlaybackSettings) -> Unit,
)

fun naviampCoreSettingsValueCatalog(
    values: NaviampCoreSettingsValueStore,
    json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
): NaviampCoreSettingsValueCatalog {
    (values as? NaviampCoreLegacySettingsValueStore)?.let { legacy ->
        migrateLegacyNaviampSettings(legacy = legacy, destination = values, json = json)
    }
    return naviampCoreSettingsValueCatalogWithoutMigration(values, json)
}

/**
 * Per-device history of the "update available" notice. It shares the opaque settings store but
 * is not part of the settings sync document or export: each device runs its own installed version.
 */
fun naviampCoreUpdateNoticeHistoryStore(
    values: NaviampCoreSettingsValueStore,
): NaviampUpdateNoticeHistoryStore = object : NaviampUpdateNoticeHistoryStore {
    override fun load(): NaviampUpdateNoticeHistory? =
        decodeNaviampUpdateNoticeHistory(values.read(KeyUpdateNotice))

    override fun save(history: NaviampUpdateNoticeHistory) {
        values.write(KeyUpdateNotice, encodeNaviampUpdateNoticeHistory(history))
    }
}

/** Shared migration for provider-defined IDs stored in portable JSON settings. */
fun naviampCoreProviderIdentitySettingsMigrationRepository(
    values: NaviampCoreSettingsValueStore,
    json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
): ProviderIdentitySettingsMigrationRepository = object : ProviderIdentitySettingsMigrationRepository {
    override fun providerIdentitySettingsVersion(sourceId: String): Long? =
        readProviderIdentitySettingsVersions(values, json)[sourceId]

    override fun migrateProviderIdentitySettings(
        sourceId: String,
        targetVersion: Long,
        transform: (String) -> String,
    ): Boolean {
        val installed = readProviderIdentitySettingsVersions(values, json)
        if ((installed[sourceId] ?: 0L) >= targetVersion) return false

        val recentRadio = read(values, json, KeyRecentRadio, emptyList<RecentRadioStream>())
            .map { it.migratedProviderIdentities(sourceId, transform) }
        val recentInternetRadio = read(values, json, KeyRecentInternetRadio, emptyList<SavedInternetRadioStation>())
            .map { it.migratedProviderIdentities(sourceId, transform) }
        write(values, json, KeyRecentRadio, recentRadio)
        write(values, json, KeyRecentInternetRadio, recentInternetRadio)
        values.write(
            KeyProviderIdentityVersions,
            json.encodeToString(
                MapSerializer(String.serializer(), Long.serializer()),
                installed + (sourceId to targetVersion),
            ),
        )
        return true
    }
}

private fun readProviderIdentitySettingsVersions(
    values: NaviampCoreSettingsValueStore,
    json: Json,
): Map<String, Long> = values.read(KeyProviderIdentityVersions)
    ?.let { encoded ->
        runCatching {
            json.decodeFromString(MapSerializer(String.serializer(), Long.serializer()), encoded)
        }.getOrNull()
    }
    .orEmpty()

/** Internal construction seam used by migration to avoid recursively re-entering migration. */
internal fun naviampCoreSettingsValueCatalogWithoutMigration(
    values: NaviampCoreSettingsValueStore,
    json: Json,
): NaviampCoreSettingsValueCatalog {
    return NaviampCoreSettingsValueCatalog(
        savePlayback = { write(values, json, KeyPlayback, it.normalized()) },
        storedSettings = NaviampCoreStoredSettings(
            // An explicit serializer: a reflective lookup could resolve a different serializer than
            // the one that wrote the value, and a failed decode would reset every interface setting.
            loadInterface = {
                values.read(KeyInterface)
                    ?.let { encoded -> runCatching { json.decodeFromString(InterfaceSettings.serializer(), encoded) }.getOrNull() }
                    ?.normalized()
                    ?: InterfaceSettings()
            },
            saveInterface = { values.write(KeyInterface, json.encodeToString(InterfaceSettings.serializer(), it.normalized())) },
            loadPlayback = { read(values, json, KeyPlayback, PlaybackSettings()).normalized() },
            loadCache = { read(values, json, KeyCache, CacheSettings()).normalized() },
            saveCache = { write(values, json, KeyCache, it.normalized()) },
            loadVisualizer = { read(values, json, KeyVisualizer, VisualizerSettings()) },
            saveVisualizer = { write(values, json, KeyVisualizer, it) },
            loadRecentRadioStreams = {
                val stored = read(values, json, KeyRecentRadio, emptyList<RecentRadioStream>())
                val reconciled = app.naviamp.domain.radio.reconciledRecentRadioStreams(stored)
                if (stored != reconciled) write(values, json, KeyRecentRadio, reconciled)
                reconciled
            },
            saveRecentRadioStreams = { write(values, json, KeyRecentRadio, app.naviamp.domain.radio.reconciledRecentRadioStreams(it)) },
            loadRecentInternetRadioStations = {
                read(values, json, KeyRecentInternetRadio, emptyList<SavedInternetRadioStation>())
            },
            saveRecentInternetRadioStations = { write(values, json, KeyRecentInternetRadio, it) },
            loadSyncRuntime = {
                read(values, json, KeySyncRuntime, SettingsSyncRuntimeState()).normalized()
            },
            saveSyncRuntime = { write(values, json, KeySyncRuntime, it.normalized()) },
            loadRecentPlaylistIds = { read(values, json, KeyRecentPlaylists, emptyList<String>()) },
            saveRecentPlaylistIds = { write(values, json, KeyRecentPlaylists, it) },
            updateNotices = naviampCoreUpdateNoticeHistoryStore(values),
        ),
    )
}

private inline fun <reified T> read(
    values: NaviampCoreSettingsValueStore,
    json: Json,
    key: String,
    default: T,
): T = values.read(key)
    ?.let { encoded -> runCatching { json.decodeFromString<T>(encoded) }.getOrNull() }
    ?: default

private inline fun <reified T> write(
    values: NaviampCoreSettingsValueStore,
    json: Json,
    key: String,
    value: T,
) {
    values.write(key, json.encodeToString(value))
}

internal const val KeyInterface = "naviamp.interface"
internal const val KeyPlayback = "naviamp.playback"
internal const val KeyCache = "naviamp.cache"
internal const val KeyVisualizer = "naviamp.visualizer"
internal const val KeyRecentRadio = "naviamp.recentRadio"
internal const val KeyRecentInternetRadio = "naviamp.recentInternetRadio"
internal const val KeySyncRuntime = "naviamp.syncRuntime"
internal const val KeyRecentPlaylists = "naviamp.recentPlaylists"
internal const val KeyProviderIdentityVersions = "naviamp.providerIdentityVersions"
internal const val KeyUpdateNotice = "naviamp.updateNotice"
