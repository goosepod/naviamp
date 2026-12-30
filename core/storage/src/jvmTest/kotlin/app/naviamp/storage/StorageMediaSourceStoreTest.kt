package app.naviamp.storage

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.naviamp.domain.settings.toSettingsSyncServerProfile
import app.naviamp.domain.cache.ProviderMediaSourceConnection
import app.naviamp.domain.source.ConnectionHeaderDefinition
import app.naviamp.domain.source.ConnectionSecondaryUrl
import app.naviamp.domain.source.ConnectionTlsSettings
import app.naviamp.domain.settings.importSettingsSyncServerProfiles
import app.naviamp.domain.settings.toSettingsSyncServerProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StorageMediaSourceStoreTest {
    @Test fun importingAnotherLibraryScopeRetainsTheCompanionSecretForTheSamePrimaryConnection() {
        withDatabase { database ->
            val store = StorageMediaSourceStore(database.naviampStorageQueries, { 42L }, ReversingCredentialProtector)
            val first = store.upsertProviderMediaSource(providerConnection().copy(selectedMusicFolderIds = listOf("one")), "scope-one", "navidrome")
            val companion = app.naviamp.domain.source.AurralCompanion(true, "https://aurral.example", "secondary", "companion-secret")
            store.updateAurralCompanion(first.id, companion)
            val profile = store.mediaSource(first.id)!!.toSettingsSyncServerProfile().copy(selectedMusicFolderIds = listOf("two"))
            app.naviamp.domain.settings.importSettingsSyncServerProfiles(listOf(profile), store)
            assertEquals(2, store.mediaSources().size)
            assertTrue(store.mediaSources().all { it.aurralCompanion == companion })
            assertEquals(providerConnection().token, store.mediaSource(first.id)!!.token)
        }
    }

    @Test fun brokenOptionalCompanionPayloadsDoNotHideOrRewriteThePrimaryAccount() {
        for (payload in listOf("broken-json", "unreadable")) withDatabase { database ->
            val queries = database.naviampStorageQueries
            val original = StorageMediaSourceStore(queries, { 42L })
            val source = original.upsertProviderMediaSource(providerConnection(), "primary", "navidrome")
            queries.updateAurralCompanion(payload, source.id, "__none__")
            val protector = object : StorageCredentialProtector {
                override fun protect(value: String?) = value
                override fun reveal(value: String?) = value.takeUnless { it == "unreadable" }
                override fun isProtected(value: String?) = true
            }
            val store = StorageMediaSourceStore(queries, { 43L }, protector)
            val saved = store.mediaSources().single()
            assertEquals(source.id, saved.id)
            assertEquals(providerConnection().token, saved.token)
            val companion = checkNotNull(saved.aurralCompanion)
            assertTrue(companion.enabled)
            assertEquals("", companion.baseUrl)
            assertEquals(payload, queries.selectMediaSourceById(source.id).executeAsOne().aurral_companion)
        }
    }

    @Test fun credentialProtectionMigrationCannotCopyACompanionIntoAnotherLegacyConnection() {
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { driver ->
            NaviampStorageDatabase.Schema.create(driver)
            val database = NaviampStorageDatabase(driver)
            val old = StorageMediaSourceStore(database.naviampStorageQueries, { 42L })
            val first = old.upsertProviderMediaSource(providerConnection(), "first", "navidrome")
            val second = old.upsertProviderMediaSource(providerConnection().copy(username = "other-user"), "second", "navidrome")
            driver.execute(null, "UPDATE media_source SET server_connection_key = ''", 0)
            val companion = app.naviamp.domain.source.AurralCompanion(true, "https://aurral.example", "secondary", "secret")
            old.updateAurralCompanion(first.id, companion)
            val secured = StorageMediaSourceStore(database.naviampStorageQueries, { 43L }, ReversingCredentialProtector)
            assertEquals(companion, secured.mediaSource(first.id)!!.aurralCompanion)
            assertEquals(null, secured.mediaSource(second.id)!!.aurralCompanion)
            assertEquals("other-user", secured.mediaSource(second.id)!!.username)
        }
    }

    @Test fun companionSecretsSurviveReconnectAndPortableImportWithoutChangingThePrimaryIdentity() {
        withDatabase { database ->
            val store = StorageMediaSourceStore(database.naviampStorageQueries, { 42L }, ReversingCredentialProtector)
            val primary = store.upsertProviderMediaSource(providerConnection(), "primary:cache", "navidrome")
            val companion = app.naviamp.domain.source.AurralCompanion(true, "https://aurral.example", "companion-user", "companion-secret")
            store.updateAurralCompanion(primary.id, companion)
            val raw = database.naviampStorageQueries.selectMediaSourceById(primary.id).executeAsOne()
            assertTrue(raw.aurral_companion!!.startsWith("protected:"))
            assertFalse(raw.aurral_companion.contains("companion-secret"))
            val reopened = StorageMediaSourceStore(database.naviampStorageQueries, { 43L }, ReversingCredentialProtector)
            assertEquals(companion, reopened.mediaSource(primary.id)!!.aurralCompanion)
            reopened.upsertProviderMediaSource(providerConnection().copy(aurralCompanion = companion.withoutSecrets()),
                "primary:cache", "navidrome", primary.id)
            val exported = app.naviamp.domain.settings.buildSettingsSyncDocument(
                app.naviamp.domain.settings.SettingsSyncLocalSnapshot(serverProfiles = reopened.mediaSources()), 43L, "device")
            app.naviamp.domain.settings.importSettingsSyncServerProfiles(exported.serverProfiles, reopened)
            val saved = reopened.mediaSource(primary.id)!!
            assertEquals(companion, saved.aurralCompanion)
            assertEquals("navidrome", saved.providerId)
            assertEquals(providerConnection().token, saved.token)
            assertEquals(1, reopened.mediaSources().size)
            reopened.updateAurralCompanion(primary.id, companion.copy(username = "other", password = ""))
            assertEquals("", reopened.mediaSource(primary.id)!!.aurralCompanion!!.password)
        }
    }

    @Test fun aurralReclassificationRetainsProtectedCredentialsAndCachedMediaAcrossStoreRecreation() {
        withDatabase { database ->
            val store = StorageMediaSourceStore(database.naviampStorageQueries, nowMillis = { 42L },
                credentialProtector = ReversingCredentialProtector)
            val original = store.upsertProviderMediaSource(providerConnection(), "subsonic:music", "subsonic")
            database.naviampStorageQueries.insertTestCachedAudio(original.id, "track-1", "/known/track-1.flac")
            store.upsertProviderMediaSource(providerConnection().copy(nativeToken = null, password = null),
                "aurral:music", "aurral", preferredSourceId = original.id)
            val reopened = StorageMediaSourceStore(database.naviampStorageQueries, nowMillis = { 43L },
                credentialProtector = ReversingCredentialProtector)
            val saved = reopened.mediaSource(original.id)!!
            assertEquals("aurral", saved.providerId)
            assertEquals(providerConnection().password, saved.password)
            assertEquals("/known/track-1.flac", database.naviampStorageQueries.selectCachedAudioForSource(original.id).executeAsOne().file_path)
            assertEquals(1, reopened.mediaSources().size)
        }
    }
    @Test
    fun apiKeyModeProtectsTheKeyAndDropsAnObsoletePassword() {
        withDatabase { database ->
            val store = StorageMediaSourceStore(
                queries = database.naviampStorageQueries,
                nowMillis = { 42L },
                credentialProtector = ReversingCredentialProtector,
            )
            val original = store.upsertProviderMediaSource(providerConnection(), "cache", "navidrome")
            store.upsertProviderMediaSource(
                providerConnection().copy(
                    token = "nds_secret", salt = "", password = null,
                    authenticationMode = app.naviamp.domain.source.SubsonicAuthApiKey,
                ),
                "cache", "navidrome", preferredSourceId = original.id,
            )
            val raw = database.naviampStorageQueries.selectMediaSourceById(original.id).executeAsOne()
            assertEquals(app.naviamp.domain.source.SubsonicAuthApiKey, raw.authentication_mode)
            assertTrue(raw.token.startsWith("protected:"))
            assertFalse(raw.token.contains("nds_secret"))
            assertEquals(null, raw.password)
            assertEquals("nds_secret", store.mediaSource(original.id)?.token)

            store.upsertProviderMediaSource(
                providerConnection().copy(
                    token = "", salt = "", password = null,
                    authenticationMode = app.naviamp.domain.source.SubsonicAuthApiKey,
                ),
                "cache", "navidrome", preferredSourceId = original.id,
            )
            assertEquals("nds_secret", store.mediaSource(original.id)?.token)
        }
    }

    @Test
    fun providerReclassificationPreservesTheSourceAndItsRelatedHistory() {
        withDatabase { database ->
            val store = StorageMediaSourceStore(database.naviampStorageQueries, nowMillis = { 42L })
            val original = store.upsertProviderMediaSource(
                providerConnection(),
                "navidrome:https://demo.example:demo",
                "navidrome",
            )
            database.naviampStorageQueries.insertTestCachedAudio(
                original.id,
                "track-1",
                "/known/track-1.opus",
            )

            val reclassified = store.upsertProviderMediaSource(
                connection = providerConnection().copy(nativeToken = null),
                cacheNamespace = "subsonic:https://demo.example:demo",
                providerId = "subsonic",
                preferredSourceId = original.id,
            )

            assertEquals(original.id, reclassified.id)
            assertEquals("subsonic", store.mediaSource(original.id)?.providerId)
            assertEquals(
                "/known/track-1.opus",
                database.naviampStorageQueries.selectCachedAudioForSource(original.id)
                    .executeAsOne()
                    .file_path,
            )
            assertEquals(1, store.mediaSources().size)
        }
    }

    @Test
    fun sharedStoreProtectsAndRestoresAllCredentialFields() {
        withDatabase { database ->
            val store = StorageMediaSourceStore(
                queries = database.naviampStorageQueries,
                nowMillis = { 42L },
                credentialProtector = ReversingCredentialProtector,
            )
            val connection = providerConnection()

            val identity = store.upsertProviderMediaSource(connection, "cache", "navidrome")
            val stored = database.naviampStorageQueries.selectMediaSourceById(identity.id).executeAsOne()
            val restored = store.mediaSource(identity.id)

            assertTrue(stored.token.startsWith("protected:"))
            assertFalse(stored.token.contains(connection.token))
            assertTrue(stored.password?.startsWith("protected:") == true)
            assertFalse(stored.password.orEmpty().contains(connection.password.orEmpty()))
            assertTrue(stored.client_certificate_keystore_password?.startsWith("protected:") == true)
            assertFalse(stored.custom_headers_json.orEmpty().contains("secret-value"))
            assertEquals(connection.token, restored?.token)
            assertEquals(connection.salt, restored?.salt)
            assertEquals(connection.nativeToken, restored?.nativeToken)
            assertEquals(connection.password, restored?.password)
            assertEquals(connection.tlsSettings, restored?.tlsSettings)
            assertEquals(connection.secondaryUrls, restored?.secondaryUrls)
            assertEquals(connection.customHeaders, restored?.customHeaders)
            assertEquals(connection.selectedMusicFolderIds, restored?.selectedMusicFolderIds)
        }
    }

    @Test
    fun protectedStoreMigratesCredentialsWrittenByPassthroughHost() {
        withDatabase { database ->
            val queries = database.naviampStorageQueries
            val plainStore = StorageMediaSourceStore(queries, nowMillis = { 1L })
            val identity = plainStore.upsertProviderMediaSource(providerConnection(), "cache", "navidrome")

            StorageMediaSourceStore(
                queries = queries,
                nowMillis = { 2L },
                credentialProtector = ReversingCredentialProtector,
            )

            val migrated = queries.selectMediaSourceById(identity.id).executeAsOne()
            assertTrue(migrated.token.startsWith("protected:"))
            assertTrue(migrated.salt.startsWith("protected:"))
            assertTrue(migrated.native_token?.startsWith("protected:") == true)
            assertTrue(migrated.password?.startsWith("protected:") == true)
            assertFalse(migrated.custom_headers_json.orEmpty().contains("secret-value"))
        }
    }

    @Test
    fun tokenRefreshPreservesAnExistingProtectedSourcePassword() {
        withDatabase { database ->
            val store = StorageMediaSourceStore(
                queries = database.naviampStorageQueries,
                nowMillis = { 42L },
                credentialProtector = ReversingCredentialProtector,
            )
            val original = store.upsertProviderMediaSource(providerConnection(), "cache", "navidrome")

            store.upsertProviderMediaSource(
                providerConnection().copy(password = null, nativeToken = "refreshed-token"),
                "cache",
                "navidrome",
                preferredSourceId = original.id,
            )

            assertEquals("source-password", store.mediaSource(original.id)?.password)
        }
    }

    @Test
    fun credentialProtectionFailureDoesNotPersistAnUnauthenticatedSource() {
        withDatabase { database ->
            val store = StorageMediaSourceStore(
                queries = database.naviampStorageQueries,
                nowMillis = { 42L },
                credentialProtector = FailingCredentialProtector,
            )

            val failure = assertFailsWith<IllegalStateException> {
                store.upsertProviderMediaSource(providerConnection(), "cache", "navidrome")
            }

            assertEquals("Could not securely store source password.", failure.message)
            assertTrue(database.naviampStorageQueries.selectMediaSources().executeAsList().isEmpty())
        }
    }

    @Test
    fun importedConnectionsNeverReplaceTheCurrentOne() {
        withDatabase { database ->
            var now = 100L
            val store = StorageMediaSourceStore(database.naviampStorageQueries, { now++ })
            val current = store.upsertProviderMediaSource(providerConnection(), "current", "navidrome")
            val account = requireNotNull(store.latestMediaSource()).toSettingsSyncServerProfile()

            // The same account with another library selection, and another server.
            importSettingsSyncServerProfiles(
                listOf(
                    account.copy(selectedMusicFolderIds = listOf("library-1")),
                    account.copy(primaryUrl = "https://second.example"),
                    account,
                ),
                store,
            )

            assertEquals(3, store.mediaSources().size)
            assertEquals(current.id, store.latestMediaSource()?.id)
        }
    }

    @Test
    fun cleanupRetainsDormantConfiguredAccountsAndTheirStoredCredentials() {
        withDatabase { database ->
            var now = 1L
            val store = StorageMediaSourceStore(database.naviampStorageQueries, nowMillis = { now })
            val first = store.upsertProviderMediaSource(providerConnection().copy(username = "first"), "first-cache", "navidrome")
            val second = store.upsertProviderMediaSource(providerConnection().copy(username = "second"), "second-cache", "navidrome")
            val before = store.mediaSources()
            now = 100L
            val active = store.upsertProviderMediaSource(providerConnection().copy(username = "third"), "third-cache", "navidrome")

            val removed = store.pruneUnusedSourceScopes(setOf(active.id), 50L, 20L,
                deleteKnownAudioCacheFile = { error("Configured accounts must not be pruned") },
                deleteKnownDownloadFile = { error("Configured accounts must not be pruned") })

            assertEquals(0, removed)
            assertEquals(before.first { it.id == first.id }, store.mediaSource(first.id))
            assertEquals(before.first { it.id == second.id }, store.mediaSource(second.id))
            assertEquals(3, store.mediaSources().size)
        }
    }

    @Test
    fun pruningDeletesOnlyKnownCacheFilesAndRetainsSourceWhenDeletionCannotBeVerified() {
        withDatabase { database ->
            var now = 1L
            val queries = database.naviampStorageQueries
            val store = StorageMediaSourceStore(queries, nowMillis = { now })
            val removable = store.upsertProviderMediaSource(
                providerConnection().copy(baseUrl = "https://old.example.test"),
                "old-cache",
                "navidrome",
            )
            val retained = store.upsertProviderMediaSource(
                providerConnection().copy(baseUrl = "https://blocked.example.test"),
                "blocked-cache",
                "navidrome",
            )
            now = 100L
            // Keep the accounts themselves configured while making these old scopes obsolete.
            store.upsertProviderMediaSource(providerConnection().copy(baseUrl = "https://old.example.test",
                selectedMusicFolderIds = listOf("current")), "current-old-cache", "navidrome")
            store.upsertProviderMediaSource(providerConnection().copy(baseUrl = "https://blocked.example.test",
                selectedMusicFolderIds = listOf("current")), "current-blocked-cache", "navidrome")
            val active = store.upsertProviderMediaSource(
                providerConnection().copy(baseUrl = "https://active.example.test"),
                "active-cache",
                "navidrome",
            )
            queries.insertTestCachedAudio(removable.id, "cached", "/known/old-cache.opus")
            queries.insertTestCachedAudio(retained.id, "blocked", "/not-a-regular-file")
            val attemptedPaths = mutableListOf<String>()

            val pruned = store.pruneUnusedSourceScopes(
                activeSourceIds = setOf(active.id),
                lastConnectedBeforeEpochMillis = 50L,
                limit = 20L,
                deleteKnownAudioCacheFile = { path ->
                    attemptedPaths += path
                    path != "/not-a-regular-file"
                },
                deleteKnownDownloadFile = { error("Downloaded sources must not be pruning candidates.") },
            )

            assertEquals(1, pruned)
            assertEquals(setOf("/known/old-cache.opus", "/not-a-regular-file"), attemptedPaths.toSet())
            assertEquals(null, queries.selectMediaSourceById(removable.id).executeAsOneOrNull())
            assertTrue(queries.selectCachedAudioForSource(removable.id).executeAsList().isEmpty())
            assertTrue(queries.selectMediaSourceById(retained.id).executeAsOneOrNull() != null)
            assertEquals(
                "/not-a-regular-file",
                queries.selectCachedAudioForSource(retained.id).executeAsOne().file_path,
            )
        }
    }
}

private fun NaviampStorageQueries.insertTestCachedAudio(sourceId: String, trackId: String, filePath: String) {
    upsertCachedAudio(
        source_id = sourceId,
        remote_track_id = trackId,
        quality_key = "transcoded:opus:128",
        file_path = filePath,
        size_bytes = 3L,
        content_type = "audio/ogg",
        created_at_epoch_millis = 1L,
        last_accessed_epoch_millis = 1L,
    )
}

private inline fun withDatabase(block: (NaviampStorageDatabase) -> Unit) {
    val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
    try {
        NaviampStorageDatabase.Schema.create(driver)
        block(NaviampStorageDatabase(driver))
    } finally {
        driver.close()
    }
}

private fun providerConnection() = ProviderMediaSourceConnection(
    displayName = "Server",
    baseUrl = "https://music.example.test",
    username = "listener",
    password = "source-password",
    token = "token-value",
    salt = "salt-value",
    nativeToken = "native-token",
    tlsSettings = ConnectionTlsSettings(
        insecureSkipTlsVerification = true,
        customCertificatePath = "/cert.pem",
        clientCertificateKeyStorePath = "/client.p12",
        clientCertificateKeyStorePassword = "certificate-password",
    ),
    secondaryUrls = listOf(ConnectionSecondaryUrl("https://backup.example.test", "Backup", 1)),
    customHeaders = listOf(
        ConnectionHeaderDefinition("X-Public", "public-value"),
        ConnectionHeaderDefinition("X-Secret", "secret-value", valueIsSecret = true),
    ),
    selectedMusicFolderIds = listOf("folder-one", "folder-two"),
)

private object ReversingCredentialProtector : StorageCredentialProtector {
    override fun protect(value: String?): String? = value?.let {
        if (isProtected(it)) it else "protected:${it.reversed()}"
    }

    override fun reveal(value: String?): String? = value?.let {
        if (isProtected(it)) it.removePrefix("protected:").reversed() else it
    }

    override fun isProtected(value: String?): Boolean = value?.startsWith("protected:") == true
}

private object FailingCredentialProtector : StorageCredentialProtector {
    override fun protect(value: String?): String? = null

    override fun reveal(value: String?): String? = value

    override fun isProtected(value: String?): Boolean = false
}
