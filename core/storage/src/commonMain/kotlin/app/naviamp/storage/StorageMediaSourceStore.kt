package app.naviamp.storage

import app.naviamp.domain.cache.MediaSourceRepository
import app.naviamp.domain.cache.ProviderMediaSourceConnection
import app.naviamp.domain.cache.ProviderMediaSourceRepository
import app.naviamp.domain.cache.ProviderIdentityMigrationRepository
import app.naviamp.domain.cache.ProviderIdentityMigrationResult
import app.naviamp.domain.cache.ProviderIdentityProbeState
import app.naviamp.domain.source.ConnectionHeaderDefinition
import app.naviamp.domain.source.ConnectionSecondaryUrl
import app.naviamp.domain.source.ConnectionTlsSettings
import app.naviamp.domain.source.MediaSourceIdentity
import app.naviamp.domain.source.SavedMediaSource
import app.naviamp.domain.source.normalizedMusicFolderIds
import app.naviamp.domain.source.visibleServerConnections
import app.naviamp.domain.source.stableMediaSourceId
import app.naviamp.domain.source.effectiveServerConnectionKey
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Protects persisted credential values without exposing a platform security API to shared storage. */
interface StorageCredentialProtector {
    fun protect(value: String?): String?

    fun reveal(value: String?): String?

    fun isProtected(value: String?): Boolean
}

/** Explicit fallback for hosts that do not yet provide secure credential storage. */
object PassthroughStorageCredentialProtector : StorageCredentialProtector {
    override fun protect(value: String?): String? = value
    override fun reveal(value: String?): String? = value
    override fun isProtected(value: String?): Boolean = true
}

/** Shared SQLDelight-backed media-source persistence and credential migration policy. */
class StorageMediaSourceStore(
    private val queries: NaviampStorageQueries,
    private val nowMillis: () -> Long,
    private val credentialProtector: StorageCredentialProtector = PassthroughStorageCredentialProtector,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val recovery: StorageRecoveryState? = null,
) : MediaSourceRepository,
    ProviderMediaSourceRepository,
    ProviderIdentityMigrationRepository {
    private val identityMigrations = StorageProviderIdentityMigrationStore(queries, json)
    init {
        recovery?.restoreConnections(queries)
        migrateStoredCredentials()
    }

    override fun updateAurralCompanion(sourceId: String, companion: app.naviamp.domain.source.AurralCompanion) = mutate<Unit> {
        val saved = requireNotNull(mediaSource(sourceId))
        require(saved.providerId != app.naviamp.domain.provider.ProviderIdAurral)
        val key = saved.effectiveServerConnectionKey()
        val normalized = companion.normalized()
        fun sameAccount(previous: app.naviamp.domain.source.AurralCompanion): Boolean =
            previous.baseUrl == normalized.baseUrl && previous.username == normalized.username
        val previous = saved.aurralCompanion?.normalized()?.takeIf(::sameAccount)
            ?: mediaSources().asSequence().filter { it.effectiveServerConnectionKey() == key }
                .mapNotNull { it.aurralCompanion?.normalized() }.firstOrNull(::sameAccount)
        val value = normalized.retainingSecretsFrom(previous)
        val payload = protectRequiredCredential(json.encodeToString(app.naviamp.domain.source.AurralCompanion.serializer(), value), "Aurral companion")
        queries.updateAurralCompanion(payload, sourceId, key)
    }

    override fun latestMediaSource(): SavedMediaSource? =
        queries.selectLatestMediaSource().executeAsOneOrNull()?.toSavedMediaSource()

    override fun mediaSources(): List<SavedMediaSource> =
        queries.selectMediaSources().executeAsList().map { it.toSavedMediaSource() }

    override fun mediaSource(sourceId: String): SavedMediaSource? =
        queries.selectMediaSourceById(sourceId).executeAsOneOrNull()?.toSavedMediaSource()

    override fun deleteMediaSource(sourceId: String) = mutate<Unit> {
        queries.deleteMediaSource(sourceId)
    }

    override fun migrateProviderIdentities(
        sourceId: String,
        providerId: String,
        targetVersion: Long,
        transform: (String) -> String,
    ): ProviderIdentityMigrationResult = mutate { identityMigrations.migrate(
        sourceId = sourceId,
        providerId = providerId,
        targetVersion = targetVersion,
        transform = transform,
    ) }

    override fun providerIdentityVersion(sourceId: String): Long? =
        queries.selectProviderIdentityVersion(sourceId).executeAsOneOrNull()

    override fun providerIdentityProbeState(sourceId: String): ProviderIdentityProbeState? =
        queries.selectProviderIdentityProbeState(sourceId).executeAsOneOrNull()?.let { row ->
            val targetVersion = row.provider_identity_probe_target_version ?: return@let null
            val serverVersion = row.provider_identity_probe_server_version ?: return@let null
            ProviderIdentityProbeState(targetVersion, serverVersion)
        }

    override fun recordProviderIdentityProbeState(sourceId: String, state: ProviderIdentityProbeState) {
        queries.recordProviderIdentityProbeState(
            state.targetIdentityVersion,
            state.serverVersion,
            sourceId,
        )
    }

    override fun upsertProviderMediaSource(
        connection: ProviderMediaSourceConnection,
        cacheNamespace: String,
        providerId: String,
        preferredSourceId: String?,
    ): MediaSourceIdentity = saveProviderMediaSource(connection, cacheNamespace, providerId, preferredSourceId, used = true)

    override fun importProviderMediaSource(
        connection: ProviderMediaSourceConnection,
        cacheNamespace: String,
        providerId: String,
        preferredSourceId: String?,
    ): MediaSourceIdentity = saveProviderMediaSource(connection, cacheNamespace, providerId, preferredSourceId, used = false)

    private fun saveProviderMediaSource(
        connection: ProviderMediaSourceConnection,
        cacheNamespace: String,
        providerId: String,
        preferredSourceId: String?,
        used: Boolean,
    ): MediaSourceIdentity = mutate {
        val now = nowMillis()
        val existingForNamespace = queries.selectMediaSourceByCacheNamespace(cacheNamespace).executeAsOneOrNull()
        val preferred = preferredSourceId?.let { sourceId ->
            requireNotNull(queries.selectMediaSourceById(sourceId).executeAsOneOrNull()) {
                "Saved connection is no longer available."
            }
        }
        require(existingForNamespace == null || existingForNamespace.id == preferredSourceId) {
            "A connection with this provider, server, username, and library selection already exists."
        }
        val existing = preferred ?: existingForNamespace
        // The latest connection is the current one, so one that is only imported sorts after it.
        val lastConnected = when {
            used -> now
            existing != null -> existing.last_connected_at_epoch_millis
            else -> queries.selectLatestMediaSource().executeAsOneOrNull()
                ?.let { (it.last_connected_at_epoch_millis ?: it.created_at_epoch_millis) - 1L } ?: now
        }
        val id = preferredSourceId ?: existing?.id ?: stableMediaSourceId(cacheNamespace)
        val serverConnectionKey = connection.serverConnectionKey(providerId)
        val libraryScopeKey = connection.libraryScopeKey()
        val values = connection.toStoredValues(existing?.password, existing?.token, existing?.authentication_mode)
        queries.upsertMediaSource(
            id = id,
            provider_id = providerId,
            cache_namespace = cacheNamespace,
            server_connection_key = serverConnectionKey,
            library_scope_key = libraryScopeKey,
            display_name = connection.displayName,
            base_url = connection.baseUrl,
            username = connection.username,
            password = values.password,
            token = values.token,
            salt = values.salt,
            authentication_mode = values.authenticationMode,
            native_token = values.nativeToken,
            insecure_skip_tls_verification = values.insecureSkipTlsVerification,
            custom_certificate_path = values.customCertificatePath,
            client_certificate_keystore_path = values.clientCertificateKeyStorePath,
            client_certificate_keystore_password = values.clientCertificateKeyStorePassword,
            secondary_urls_json = values.secondaryUrlsJson,
            custom_headers_json = values.customHeadersJson,
            selected_music_folder_ids_json = values.selectedMusicFolderIdsJson,
            created_at_epoch_millis = existing?.created_at_epoch_millis ?: now,
            last_connected_at_epoch_millis = lastConnected,
            last_sync_started_at_epoch_millis = existing?.last_sync_started_at_epoch_millis,
            last_sync_completed_at_epoch_millis = existing?.last_sync_completed_at_epoch_millis,
            last_library_scan_signature = existing?.last_library_scan_signature,
            last_library_scan_checked_at_epoch_millis = existing?.last_library_scan_checked_at_epoch_millis,
        )
        queries.updateMediaSource(
            id = id,
            provider_id = providerId,
            cache_namespace = cacheNamespace,
            server_connection_key = serverConnectionKey,
            library_scope_key = libraryScopeKey,
            display_name = connection.displayName,
            base_url = connection.baseUrl,
            username = connection.username,
            password = values.password,
            token = values.token,
            salt = values.salt,
            authentication_mode = values.authenticationMode,
            native_token = values.nativeToken,
            insecure_skip_tls_verification = values.insecureSkipTlsVerification,
            custom_certificate_path = values.customCertificatePath,
            client_certificate_keystore_path = values.clientCertificateKeyStorePath,
            client_certificate_keystore_password = values.clientCertificateKeyStorePassword,
            secondary_urls_json = values.secondaryUrlsJson,
            custom_headers_json = values.customHeadersJson,
            selected_music_folder_ids_json = values.selectedMusicFolderIdsJson,
            last_connected_at_epoch_millis = lastConnected,
            last_sync_started_at_epoch_millis = existing?.last_sync_started_at_epoch_millis,
            last_sync_completed_at_epoch_millis = existing?.last_sync_completed_at_epoch_millis,
            last_library_scan_signature = existing?.last_library_scan_signature,
            last_library_scan_checked_at_epoch_millis = existing?.last_library_scan_checked_at_epoch_millis,
        )
        connection.aurralCompanion?.let { updateAurralCompanion(id, it) }
        MediaSourceIdentity(
            id = id,
            cacheNamespace = cacheNamespace,
            displayName = connection.displayName,
            serverConnectionKey = serverConnectionKey,
            libraryScopeKey = libraryScopeKey,
        )
    }

    fun pruneUnusedSourceScopes(
        activeSourceIds: Set<String>,
        lastConnectedBeforeEpochMillis: Long,
        limit: Long,
        deleteKnownAudioCacheFile: (String) -> Boolean,
        deleteKnownDownloadFile: (String) -> Boolean,
    ): Int {
        // A configured account is not an obsolete cache scope, even when it has not been used
        // recently. Only superseded library scopes may expire automatically.
        val configuredSourceIds = mediaSources().visibleServerConnections().map { it.id }.toSet()
        val candidateIds = queries.selectPrunableMediaSources(
            lastConnectedBeforeEpochMillis,
            limit,
        ).executeAsList().filterNot { it in activeSourceIds || it in configuredSourceIds }
        return candidateIds.count { sourceId ->
            val cachedAudio = queries.selectCachedAudioForSource(sourceId).executeAsList()
            val downloadedAudio = queries.selectDownloadedAudio(sourceId).executeAsList()
            val cacheFilesDeleted = cachedAudio.all { row -> deleteKnownAudioCacheFile(row.file_path) }
            val downloadFilesDeleted = downloadedAudio.all { row -> deleteKnownDownloadFile(row.file_path) }
            if (cacheFilesDeleted && downloadFilesDeleted) {
                mutate {
                    cachedAudio.forEach { row ->
                        queries.deleteCachedAudio(row.source_id, row.remote_track_id, row.quality_key)
                    }
                    downloadedAudio.forEach { row ->
                        queries.deleteDownloadedAudio(row.source_id, row.remote_track_id, row.quality_key)
                    }
                    deleteMediaSource(sourceId)
                }
                true
            } else {
                false
            }
        }
    }

    fun markLibrarySyncStarted(sourceId: String) {
        queries.markMediaSourceSyncStarted(nowMillis(), sourceId)
    }

    fun markLibrarySyncCompleted(sourceId: String) {
        queries.markMediaSourceSyncCompleted(nowMillis(), sourceId)
    }

    fun markLibraryScanChecked(sourceId: String, signature: String) {
        queries.markMediaSourceLibraryScanChecked(signature, nowMillis(), sourceId)
    }

    private fun ProviderMediaSourceConnection.toStoredValues(
        existingProtectedPassword: String?,
        existingProtectedToken: String?,
        existingAuthenticationMode: String?,
    ) = StoredMediaSourceValues(
        password = if (authenticationMode == app.naviamp.domain.source.SubsonicAuthApiKey) {
            null
        } else {
            password?.takeIf(String::isNotBlank)?.let {
                protectOptionalCredential(it, "source password")
            } ?: existingProtectedPassword
        },
        token = if (
            authenticationMode == app.naviamp.domain.source.SubsonicAuthApiKey &&
            token.isBlank() && existingAuthenticationMode == app.naviamp.domain.source.SubsonicAuthApiKey
        ) existingProtectedToken.orEmpty() else protectRequiredCredential(token, "provider token"),
        salt = protectRequiredCredential(salt, "provider salt"),
        authenticationMode = app.naviamp.domain.source.normalizedSubsonicAuthenticationMode(authenticationMode),
        nativeToken = protectOptionalCredential(nativeToken, "native provider token"),
        insecureSkipTlsVerification = if (tlsSettings.insecureSkipTlsVerification) 1 else 0,
        customCertificatePath = tlsSettings.customCertificatePath?.takeIf { it.isNotBlank() },
        clientCertificateKeyStorePath = tlsSettings.clientCertificateKeyStorePath?.takeIf { it.isNotBlank() },
        clientCertificateKeyStorePassword = protectOptionalCredential(
            tlsSettings.clientCertificateKeyStorePassword,
            "client certificate password",
        ),
        secondaryUrlsJson = encodeSecondaryUrls(secondaryUrls),
        customHeadersJson = encodeCustomHeaders(customHeaders),
        selectedMusicFolderIdsJson = encodeMusicFolderIds(selectedMusicFolderIds),
    )

    private fun encodeSecondaryUrls(urls: List<ConnectionSecondaryUrl>): String? =
        json.encodeToString(
            ListSerializer(ConnectionSecondaryUrl.serializer()),
            urls.mapNotNull { it.normalized() },
        ).takeUnless { it == "[]" }

    private fun encodeCustomHeaders(headers: List<ConnectionHeaderDefinition>): String? =
        json.encodeToString(
            ListSerializer(ConnectionHeaderDefinition.serializer()),
            headers.mapNotNull { header ->
                header.normalized()?.let { normalized ->
                    if (normalized.valueIsSecret) {
                        normalized.copy(
                            value = protectOptionalCredential(normalized.value, "secret connection header"),
                        )
                    } else {
                        normalized
                    }
                }
            },
        ).takeUnless { it == "[]" }

    private fun decodeSecondaryUrls(text: String?): List<ConnectionSecondaryUrl> =
        text?.let {
            runCatching {
                json.decodeFromString(ListSerializer(ConnectionSecondaryUrl.serializer()), it)
                    .mapNotNull { url -> url.normalized() }
            }.getOrDefault(emptyList())
        }.orEmpty()

    private fun decodeCustomHeaders(text: String?): List<ConnectionHeaderDefinition> =
        text?.let {
            runCatching {
                json.decodeFromString(ListSerializer(ConnectionHeaderDefinition.serializer()), it)
                    .mapNotNull { header ->
                        header.normalized()?.let { normalized ->
                            if (normalized.valueIsSecret) {
                                normalized.copy(value = credentialProtector.reveal(normalized.value))
                            } else {
                                normalized
                            }
                        }
                    }
            }.getOrDefault(emptyList())
        }.orEmpty()

    private fun encodeMusicFolderIds(ids: List<String>): String? =
        json.encodeToString(
            ListSerializer(String.serializer()),
            normalizedMusicFolderIds(ids),
        ).takeUnless { it == "[]" }

    private fun decodeMusicFolderIds(text: String?): List<String> =
        text?.let {
            runCatching {
                normalizedMusicFolderIds(json.decodeFromString(ListSerializer(String.serializer()), it))
            }.getOrDefault(emptyList())
        }.orEmpty()

    /** A broken optional account must remain repairable without breaking the primary source. */
    private fun decodeAurralCompanion(payload: String?): app.naviamp.domain.source.AurralCompanion? {
        if (payload == null) return null
        return try {
            credentialProtector.reveal(payload)?.let {
                json.decodeFromString(app.naviamp.domain.source.AurralCompanion.serializer(), it)
            } ?: app.naviamp.domain.source.AurralCompanion(enabled = true)
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (_: Exception) { app.naviamp.domain.source.AurralCompanion(enabled = true) }
    }

    private fun Media_source.toSavedMediaSource(): SavedMediaSource =
        SavedMediaSource(
            id = id,
            aurralCompanion = decodeAurralCompanion(aurral_companion),
            providerId = provider_id,
            cacheNamespace = cache_namespace,
            displayName = display_name.takeUnless { it == "Navidrome" } ?: base_url,
            baseUrl = base_url,
            username = username,
            password = credentialProtector.reveal(password),
            token = credentialProtector.reveal(token).orEmpty(),
            salt = credentialProtector.reveal(salt).orEmpty(),
            authenticationMode = app.naviamp.domain.source.normalizedSubsonicAuthenticationMode(authentication_mode)
                .let { mode ->
                    if (mode == app.naviamp.domain.source.SubsonicAuthToken &&
                        credentialProtector.reveal(token).isNullOrBlank() &&
                        !credentialProtector.reveal(password).isNullOrBlank()
                    ) app.naviamp.domain.source.SubsonicAuthPassword else mode
                },
            nativeToken = credentialProtector.reveal(native_token),
            tlsSettings = ConnectionTlsSettings(
                insecureSkipTlsVerification = insecure_skip_tls_verification != 0L,
                customCertificatePath = custom_certificate_path,
                clientCertificateKeyStorePath = client_certificate_keystore_path,
                clientCertificateKeyStorePassword = credentialProtector.reveal(client_certificate_keystore_password),
            ),
            secondaryUrls = decodeSecondaryUrls(secondary_urls_json),
            customHeaders = decodeCustomHeaders(custom_headers_json),
            selectedMusicFolderIds = decodeMusicFolderIds(selected_music_folder_ids_json),
            serverConnectionKey = server_connection_key.orEmpty(),
            libraryScopeKey = library_scope_key.orEmpty(),
            createdAtEpochMillis = created_at_epoch_millis,
            lastConnectedAtEpochMillis = last_connected_at_epoch_millis,
            lastSyncStartedAtEpochMillis = last_sync_started_at_epoch_millis,
            lastSyncCompletedAtEpochMillis = last_sync_completed_at_epoch_millis,
            lastLibraryScanSignature = last_library_scan_signature,
            lastLibraryScanCheckedAtEpochMillis = last_library_scan_checked_at_epoch_millis,
        )

    private fun migrateStoredCredentials() {
        if (credentialProtector === PassthroughStorageCredentialProtector) return
        queries.selectMediaSources().executeAsList().forEach { source ->
            source.aurral_companion?.takeIf { !credentialProtector.isProtected(it) }?.let { payload ->
                queries.updateAurralCompanion(protectRequiredCredential(payload, "Aurral companion"), source.id,
                    source.server_connection_key?.takeIf { it.isNotBlank() }
                        ?: app.naviamp.domain.source.stableServerConnectionKey(source.provider_id, source.base_url, source.username))
            }
            val customHeaders = source.custom_headers_json?.let {
                runCatching {
                    json.decodeFromString(ListSerializer(ConnectionHeaderDefinition.serializer()), it)
                }.getOrDefault(emptyList())
            }.orEmpty()
            val needsMigration = listOf(
                source.token,
                source.salt,
                source.password,
                source.native_token,
                source.client_certificate_keystore_password,
            ).any { value -> !value.isNullOrEmpty() && !credentialProtector.isProtected(value) } ||
                customHeaders.any { header ->
                    header.valueIsSecret && !header.value.isNullOrEmpty() &&
                        !credentialProtector.isProtected(header.value)
                }
            if (!needsMigration) return@forEach
            queries.updateMediaSource(
                provider_id = source.provider_id,
                cache_namespace = source.cache_namespace,
                server_connection_key = source.server_connection_key,
                library_scope_key = source.library_scope_key,
                display_name = source.display_name,
                base_url = source.base_url,
                username = source.username,
                password = protectOptionalCredential(source.password, "source password"),
                token = protectRequiredCredential(source.token, "provider token"),
                salt = protectRequiredCredential(source.salt, "provider salt"),
                authentication_mode = source.authentication_mode,
                native_token = protectOptionalCredential(source.native_token, "native provider token"),
                insecure_skip_tls_verification = source.insecure_skip_tls_verification,
                custom_certificate_path = source.custom_certificate_path,
                client_certificate_keystore_path = source.client_certificate_keystore_path,
                client_certificate_keystore_password = protectOptionalCredential(
                    source.client_certificate_keystore_password,
                    "client certificate password",
                ),
                secondary_urls_json = source.secondary_urls_json,
                custom_headers_json = encodeCustomHeaders(customHeaders),
                selected_music_folder_ids_json = source.selected_music_folder_ids_json,
                last_connected_at_epoch_millis = source.last_connected_at_epoch_millis,
                last_sync_started_at_epoch_millis = source.last_sync_started_at_epoch_millis,
                last_sync_completed_at_epoch_millis = source.last_sync_completed_at_epoch_millis,
                last_library_scan_signature = source.last_library_scan_signature,
                last_library_scan_checked_at_epoch_millis = source.last_library_scan_checked_at_epoch_millis,
                id = source.id,
            )
        }
    }

    private fun <T> mutate(block: () -> T): T {
        val state = recovery ?: return queries.transactionWithResult { block() }
        return state.transaction(queries) {
            val result = block()
            state.replaceConnections(queries.selectMediaSources().executeAsList().map { it.recoveryConnection() })
            state.captureUserConfiguration(queries)
            result
        }
    }

    private fun protectRequiredCredential(value: String, description: String): String {
        if (value.isEmpty()) return value
        return credentialProtector.protect(value)
            ?: error("Could not securely store $description.")
    }

    private fun protectOptionalCredential(value: String?, description: String): String? {
        if (value.isNullOrEmpty()) return value
        return credentialProtector.protect(value)
            ?: error("Could not securely store $description.")
    }
}

private data class StoredMediaSourceValues(
    val password: String?,
    val token: String,
    val salt: String,
    val authenticationMode: String,
    val nativeToken: String?,
    val insecureSkipTlsVerification: Long,
    val customCertificatePath: String?,
    val clientCertificateKeyStorePath: String?,
    val clientCertificateKeyStorePassword: String?,
    val secondaryUrlsJson: String?,
    val customHeadersJson: String?,
    val selectedMusicFolderIdsJson: String?,
)
