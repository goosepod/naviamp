package app.naviamp.domain.settings

import app.naviamp.domain.provider.ProviderIdNavidrome
import app.naviamp.domain.source.normalizedMusicFolderIds
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

const val SettingsSyncFileName = "naviamp-settings.json"
const val CurrentSettingsSyncSchemaVersion = 1

@Serializable
data class SettingsSyncDocument(
    val schemaVersion: Int = CurrentSettingsSyncSchemaVersion,
    val updatedAtEpochMillis: Long = 0L,
    val lastWriterDeviceId: String? = null,
    val serverProfiles: List<SettingsSyncServerProfile> = emptyList(),
    val preferences: SettingsSyncPreferences = SettingsSyncPreferences(),
) {
    /** The text this document was read from, which shows the settings its writer did not know. */
    @Transient
    internal var readFrom: JsonObject? = null

    fun normalized(): SettingsSyncDocument =
        copy(
            lastWriterDeviceId = lastWriterDeviceId?.trim()?.takeIf { it.isNotEmpty() },
            serverProfiles = serverProfiles.mapNotNull { it.normalized() },
            preferences = preferences.normalized(),
        )
}

@Serializable
data class SettingsSyncServerProfile(
    val id: String,
    val providerId: String = ProviderIdNavidrome,
    val displayName: String,
    val username: String,
    val primaryUrl: String,
    val secondaryUrls: List<SettingsSyncServerEndpoint> = emptyList(),
    val tls: SettingsSyncTlsSettings = SettingsSyncTlsSettings(),
    val customHeaders: List<SettingsSyncHeaderDefinition> = emptyList(),
    val selectedMusicFolderIds: List<String> = emptyList(),
    val authenticationMode: String = app.naviamp.domain.source.SubsonicAuthToken,
    val aurralCompanion: app.naviamp.domain.source.AurralCompanion? = null,
) {
    fun normalized(): SettingsSyncServerProfile? {
        val normalizedId = id.trim()
        val normalizedPrimaryUrl = normalizeSyncUrl(primaryUrl)
        if (normalizedId.isEmpty() || normalizedPrimaryUrl == null) return null
        return copy(
            aurralCompanion = aurralCompanion?.withoutSecrets()?.takeUnless { providerId.trim() == app.naviamp.domain.provider.ProviderIdAurral },
            id = normalizedId,
            providerId = providerId.trim().ifEmpty { ProviderIdNavidrome },
            displayName = displayName.trim().ifEmpty { normalizedPrimaryUrl },
            username = username.trim(),
            authenticationMode = app.naviamp.domain.source.normalizedSubsonicAuthenticationMode(authenticationMode),
            primaryUrl = normalizedPrimaryUrl,
            secondaryUrls = secondaryUrls
                .mapNotNull { it.normalized() }
                .filterNot { it.url == normalizedPrimaryUrl }
                .distinctBy { it.url },
            tls = tls.normalized(),
            customHeaders = customHeaders
                .mapNotNull { it.normalized() }
                .distinctBy { it.name.lowercase() },
            selectedMusicFolderIds = normalizedMusicFolderIds(selectedMusicFolderIds),
        )
    }
}

@Serializable
data class SettingsSyncServerEndpoint(
    val url: String,
    val label: String? = null,
    val priority: Int = 0,
) {
    fun normalized(): SettingsSyncServerEndpoint? {
        val normalizedUrl = normalizeSyncUrl(url) ?: return null
        return copy(
            url = normalizedUrl,
            label = label?.trim()?.takeIf { it.isNotEmpty() },
            priority = priority.coerceAtLeast(0),
        )
    }
}

@Serializable
data class SettingsSyncTlsSettings(
    val insecureSkipTlsVerification: Boolean = false,
    val customCertificatePath: String? = null,
    val clientCertificateKeyStorePath: String? = null,
) {
    fun normalized(): SettingsSyncTlsSettings =
        copy(
            customCertificatePath = customCertificatePath?.trim()?.takeIf { it.isNotEmpty() },
            clientCertificateKeyStorePath = clientCertificateKeyStorePath?.trim()?.takeIf { it.isNotEmpty() },
        )
}

@Serializable
data class SettingsSyncHeaderDefinition(
    val name: String,
    val value: String? = null,
    val valueIsSecret: Boolean = false,
) {
    fun normalized(): SettingsSyncHeaderDefinition? {
        val normalizedName = name.trim()
        if (normalizedName.isEmpty()) return null
        val normalizedValue = value?.trim()?.takeIf { it.isNotEmpty() }
        return copy(
            name = normalizedName,
            value = normalizedValue.takeUnless { valueIsSecret },
            valueIsSecret = valueIsSecret,
        )
    }
}

@Serializable
data class SettingsSyncPreferences(
    val interfaceSettings: InterfaceSettings = InterfaceSettings(),
    val playback: PlaybackSettings = PlaybackSettings(),
    val visualizer: VisualizerSettings = VisualizerSettings(),
    val recentRadioStreams: List<RecentRadioStream> = emptyList(),
    val recentInternetRadioStations: List<SavedInternetRadioStation> = emptyList(),
    /** Absent in exports made before per-network prefetch depths; the importer keeps its own. */
    val audioPrefetch: SettingsSyncAudioPrefetch? = null,
) {
    fun normalized(): SettingsSyncPreferences =
        copy(
            interfaceSettings = interfaceSettings.normalized(),
            playback = playback.normalized(),
            audioPrefetch = audioPrefetch?.normalized(),
            recentRadioStreams = app.naviamp.domain.radio.reconciledRecentRadioStreams(recentRadioStreams, MaxSyncedRecentItems),
            recentInternetRadioStations = recentInternetRadioStations.take(MaxSyncedRecentItems),
        )
}

object SettingsSyncJson {
    val format: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    fun encode(document: SettingsSyncDocument): String =
        format.encodeToString(SettingsSyncDocument.serializer(), document.normalized())

    fun decode(text: String): SettingsSyncDocument =
        format.parseToJsonElement(text).let { json ->
            val version = json.jsonObject["schemaVersion"]?.jsonPrimitive?.intOrNull ?: CurrentSettingsSyncSchemaVersion
            // A newer version may hold values this one cannot read, and none of them may be used.
            if (version > CurrentSettingsSyncSchemaVersion) SettingsSyncDocument(schemaVersion = version)
            else format.decodeFromJsonElement(SettingsSyncDocument.serializer(), json).normalized().also { it.readFrom = json.jsonObject }
        }
}

private fun normalizeSyncUrl(url: String): String? =
    url.trim().trimEnd('/').takeIf { it.isNotEmpty() }

private const val MaxSyncedRecentItems = 50
