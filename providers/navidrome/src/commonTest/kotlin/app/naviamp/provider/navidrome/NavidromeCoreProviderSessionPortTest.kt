package app.naviamp.provider.navidrome

import app.naviamp.app.NaviampConnectionAttemptPlan
import app.naviamp.domain.cache.MediaSourceRepository
import app.naviamp.domain.cache.ProviderMediaSourceConnection
import app.naviamp.domain.cache.ProviderMediaSourceRepository
import app.naviamp.domain.cache.ServerDataRepository
import app.naviamp.domain.cache.ServerDataSummary
import app.naviamp.domain.cache.ProviderIdentityMigrationRepository
import app.naviamp.domain.cache.ProviderIdentityMigrationResult
import app.naviamp.domain.cache.ProviderIdentityProbeState
import app.naviamp.domain.provider.ConnectionValidation
import app.naviamp.domain.provider.ProviderIdNavidrome
import app.naviamp.domain.provider.ProviderIdSubsonic
import app.naviamp.domain.provider.ProviderIdBandcamp
import app.naviamp.domain.settings.ConnectionFormState
import app.naviamp.domain.settings.ProviderIdentitySettingsMigrationRepository
import app.naviamp.domain.source.MediaSourceIdentity
import app.naviamp.domain.source.SavedMediaSource
import app.naviamp.domain.source.sourcesOfServer
import app.naviamp.presentation.NaviampCoreConnectionRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NavidromeCoreProviderSessionPortTest {
    @Test fun provisioningReadsTheCurrentCompanionIncludingItsProtectedAccountCredentials() = runTest {
        val companion = app.naviamp.domain.source.AurralCompanion(true, "https://aurral.example", "secondary", "secret")
        val source = savedSource().copy(aurralCompanion = companion)
        val repository = TestMediaSourceRepository(source)
        val primary = NavidromeCoreProviderSessionPort(mediaSources = repository, serverData = repository, initialSource = source,
            sessionOpener = NavidromeProviderSessionOpener { _, _ -> error("No primary login expected") })
        val router = subsonicFamilyProviderSessionRouter(primary)
        assertEquals(companion, router.currentProvisioningConnection()!!.form.aurralCompanion)
        val disabled = companion.copy(enabled = false, password = "new-secret")
        router.saveAurralCompanion(source.id, disabled)
        assertEquals(disabled, router.currentProvisioningConnection()!!.form.aurralCompanion)
        assertEquals(source.password.orEmpty(), router.currentProvisioningConnection()!!.form.password)
    }

    @Test fun provisioningAfterARestartCarriesTheSavedPasswordButNeverAnApiKeyAsOne() = runTest {
        suspend fun provisioningForm(source: SavedMediaSource) = NavidromeCoreProviderSessionPort(
            mediaSources = TestMediaSourceRepository(source), serverData = TestMediaSourceRepository(source), initialSource = source,
            sessionOpener = NavidromeProviderSessionOpener { _, _ -> error("No login expected") },
        ).currentProvisioningConnection()!!.form
        assertEquals("saved-secret", provisioningForm(savedSource().copy(password = "saved-secret")).password)
        val keyed = provisioningForm(savedSource().copy(token = "api-key",
            authenticationMode = app.naviamp.domain.source.SubsonicAuthApiKey))
        assertEquals("", keyed.password)
        assertEquals(app.naviamp.domain.source.SubsonicAuthApiKey, keyed.authenticationMode)
    }

    @Test fun aTransferredAccountIsSavedWithoutSwitchingAccountsOrPruningCaches() = runTest {
        val source = savedSource()
        val repository = TestMediaSourceRepository(source)
        val logins = mutableListOf<NavidromeConnectionLoginRequest>()
        val primary = NavidromeCoreProviderSessionPort(mediaSources = repository, serverData = repository, initialSource = source,
            sessionOpener = NavidromeProviderSessionOpener { login, clearProviderData ->
                logins += login
                assertFalse(clearProviderData, "Saving another account never clears this one's data")
                session(source.toNavidromeConnection()).copy(sourceId = "source-2")
            })
        val router = subsonicFamilyProviderSessionRouter(primary)
        val activeProvider = router.currentProvider()
        val companion = app.naviamp.domain.source.AurralCompanion(true, "https://aurral.example", "secondary", "secret")
        val saved = router.saveValidatedConnection(app.naviamp.domain.settings.ConnectionFormState(
            serverUrl = "https://work.example", username = "ana", password = "pw", aurralCompanion = companion,
        ), savedConnectionId = null)
        assertEquals("source-2", saved)
        assertFalse(logins.single().pruneUnusedSourceScopes, "Other accounts' caches stay untouched")
        assertEquals("pw", logins.single().password)
        assertEquals(source.id, router.currentSourceId(), "The active account does not change")
        assertSame(activeProvider?.cacheNamespace, router.currentProvider()?.cacheNamespace)
        assertEquals(companion, repository.lastCompanionWrite)
    }

    @Test fun settingsImportDuringTheFirstCompanionReadCannotPublishThePreviousAccount() {
        val old = app.naviamp.domain.source.AurralCompanion(true, "https://aurral.example", "old-secondary", "secret")
        val source = savedSource().copy(aurralCompanion = old)
        val repository = TestMediaSourceRepository(source)
        val primary = NavidromeCoreProviderSessionPort(mediaSources = repository, serverData = repository, initialSource = source,
            sessionOpener = NavidromeProviderSessionOpener { _, _ -> error("No primary login expected") })
        val router = subsonicFamilyProviderSessionRouter(primary)
        repository.beforeReturningSource = {
            repository.updateAurralCompanion(source.id, old.copy(username = "new-secondary", password = "new-secret"))
            router.replaceSavedConnections(router.initialInventory().connections)
        }
        val provider = router.currentProvider()!!
        assertTrue(provider.discoveryAccountScope.endsWith(":new-secondary"))
        assertEquals(primary.currentProvider()!!.cacheNamespace, provider.cacheNamespace)
        val reads = repository.sourceReads
        repeat(10) { assertSame(provider, router.currentProvider()) }
        assertEquals(reads, repository.sourceReads, "Playback lookups must not repeatedly read protected settings")
    }

    @Test fun restoringASavedCompanionDoesNotRewriteItsProtectedCredentials() = runTest {
        val source = savedSource().copy(aurralCompanion = app.naviamp.domain.source.AurralCompanion(
            true, "https://aurral.example", "secondary", "secret"))
        val repository = TestMediaSourceRepository(source)
        val primary = NavidromeCoreProviderSessionPort(mediaSources = repository, serverData = repository, initialSource = source,
            sessionOpener = NavidromeProviderSessionOpener { _, _ -> session(source.toNavidromeConnection()) },
            canonicalIdMigrationSupport = { NavidromeCanonicalIdMigrationSupport.Unsupported })
        val router = subsonicFamilyProviderSessionRouter(primary)
        router.connect(NaviampCoreConnectionRequest.Saved(source.id), NaviampConnectionAttemptPlan(true, false, false, false))
        assertNotNull(router.currentProvider()!!.discovery)
        assertEquals(0, repository.companionWrites)
        assertEquals(source.aurralCompanion, repository.mediaSource(source.id)!!.aurralCompanion)
    }

    @Test fun savingAndDisablingACompanionNeverOpensAnotherPrimarySessionOrAddsAnAccount() = runTest {
        val source = savedSource()
        val repository = TestMediaSourceRepository(source)
        var logins = 0
        val primary = NavidromeCoreProviderSessionPort(mediaSources = repository, serverData = repository, initialSource = source,
            sessionOpener = NavidromeProviderSessionOpener { _, _ -> logins++; error("Unexpected primary login") },
            musicFolders = { emptyList() })
        val router = subsonicFamilyProviderSessionRouter(primary)
        val before = router.currentProvider()!!
        val companion = app.naviamp.domain.source.AurralCompanion(true, "https://aurral.example", "secondary", "secret")
        router.saveAurralCompanion(source.id, companion)
        val attached = router.currentProvider()!!
        assertEquals(before.cacheNamespace, attached.cacheNamespace)
        assertNotNull(attached.discovery)
        assertSame(attached, router.currentProvider())
        assertEquals(1, router.initialInventory().connections.size)
        assertEquals(companion, router.editableConnection(source.id).form.aurralCompanion)
        router.saveAurralCompanion(source.id, companion.copy(enabled = false))
        assertSame(before, router.currentProvider())
        assertEquals(0, logins)
    }

    @Test fun aurralSavedAccountRestoresThroughTheSharedRouterWithoutNavidromeLoginOrIdMigration() = runTest {
        val source = savedSource(providerId = app.naviamp.domain.provider.ProviderIdAurral)
        val repository = TestMediaSourceRepository(source)
        val port = NavidromeCoreProviderSessionPort(mediaSources = repository, serverData = repository, initialSource = source,
            sessionOpener = NavidromeProviderSessionOpener { request, _ ->
                assertEquals(app.naviamp.domain.provider.ProviderIdAurral, request.providerId)
                assertFalse(request.nativeAuthEnabled)
                assertFalse(request.nativeAuthRequired)
                session(request.savedConnectionForLogin!!)
            }, canonicalIdMigrationSupport = { error("Aurral must not use Navidrome ID migration") })
        val router = subsonicFamilyProviderSessionRouter(port)
        router.connect(NaviampCoreConnectionRequest.Saved(source.id), NaviampConnectionAttemptPlan(true, false, false, false))
        assertEquals(app.naviamp.domain.provider.ProviderIdAurral, router.currentProvider()?.id?.value)
        assertNotNull(router.currentProvider()?.discovery)
        assertEquals(source.id, router.currentSourceId())
        assertFalse(port.refreshActiveSession())
    }
    @Test
    fun failedPreparationKeepsThePreviousProviderAndCredentials() = runTest {
        val source = savedSource()
        val repository = TestMediaSourceRepository(source)
        val port = NavidromeCoreProviderSessionPort(
            mediaSources = repository,
            serverData = repository,
            initialSource = source,
            sessionOpener = NavidromeProviderSessionOpener { _, _ ->
                session(source.toNavidromeConnection().copy(username = "other"))
            },
            canonicalIdMigrationSupport = { error("identity preparation failed") },
        )
        val previous = port.currentProvider()
        kotlin.test.assertFailsWith<IllegalStateException> {
            port.connect(NaviampCoreConnectionRequest.Saved(source.id),
                NaviampConnectionAttemptPlan(true, false, false, false))
        }
        assertSame(previous, port.currentProvider())
        assertEquals(source.id, port.currentSourceId())
        assertEquals(source.password.orEmpty(), port.currentProvisioningConnection()?.form?.password)
    }

    @Test
    fun genericSubsonicSavedSourceRestoresAndRoutesWithoutNavidromeMigration() = runTest {
        val source = savedSource(providerId = ProviderIdSubsonic)
        val repository = TestMediaSourceRepository(source)
        var migrationChecks = 0
        val port = NavidromeCoreProviderSessionPort(
            mediaSources = repository,
            serverData = repository,
            sessionOpener = NavidromeProviderSessionOpener { request, _ ->
                assertEquals(ProviderIdSubsonic, request.providerId)
                session(request.savedConnectionForLogin ?: error("saved credentials missing"))
            },
            initialSource = source,
            canonicalIdMigrationSupport = {
                migrationChecks += 1
                NavidromeCanonicalIdMigrationSupport.Confirmed
            },
        )

        assertEquals(ProviderIdSubsonic, port.currentProvider()?.id?.value)
        assertEquals("source-1", port.currentSourceId())
        port.connect(
            NaviampCoreConnectionRequest.Saved("source-1"),
            NaviampConnectionAttemptPlan(true, false, false, false),
        )

        assertEquals(0, migrationChecks)
        assertNull(repository.migratedIdentityVersion)
        assertFalse(port.refreshActiveSession())
    }

    @Test
    fun bandcampSavedSourceRoutesThroughTheSharedSubsonicSession() = runTest {
        val source = savedSource(providerId = ProviderIdBandcamp)
        val repository = TestMediaSourceRepository(source)
        val port = NavidromeCoreProviderSessionPort(
            mediaSources = repository,
            serverData = repository,
            sessionOpener = NavidromeProviderSessionOpener { request, _ ->
                assertEquals(ProviderIdBandcamp, request.providerId)
                assertFalse(request.nativeAuthEnabled)
                session(request.savedConnectionForLogin ?: error("saved credentials missing"))
            },
            initialSource = source,
        )
        val router = subsonicFamilyProviderSessionRouter(port)

        val connected = router.connect(
            NaviampCoreConnectionRequest.Saved("source-1"),
            NaviampConnectionAttemptPlan(true, false, false, false),
        )

        assertEquals(ProviderIdBandcamp, router.currentProvider()?.id?.value)
        assertEquals("source-1", connected.sourceId)
        assertFalse(router.refreshActiveSession())
    }

    @Test
    fun savedStartupSourceImmediatelySuppliesTheSharedProviderAndSelectedInventory() {
        val source = savedSource()
        val port = NavidromeCoreProviderSessionPort(
            mediaSources = TestMediaSourceRepository(source),
            serverData = TestMediaSourceRepository(source),
            sessionOpener = NavidromeProviderSessionOpener { _, _ -> error("not used") },
            initialSource = source,
        )

        assertNotNull(port.providerSource.current())
        assertEquals("source-1", port.initialInventory().currentSourceId)
    }

    @Test
    fun activeSessionSuppliesSmartPlaylistProviderAndPersistsItsNativeToken() = runTest {
        val repository = TestMediaSourceRepository(savedSource())
        val port = testPort(repository)
        port.connect(
            NaviampCoreConnectionRequest.Saved("source-1"),
            NaviampConnectionAttemptPlan(true, false, false, false),
        )

        assertSame(port.currentProvider(), port.smartPlaylistProvider(null))
        port.persistActiveSession()

        assertEquals("native-token", repository.lastPersisted?.nativeToken)
        assertEquals("source-1", repository.lastPreferredSourceId)
    }

    @Test
    fun editedConnectionReusesProtectedCredentialsFromTheExplicitCoreIdentity() = runTest {
        val repository = TestMediaSourceRepository(savedSource())
        var opened: NavidromeConnectionLoginRequest? = null
        val port = NavidromeCoreProviderSessionPort(
            mediaSources = repository,
            serverData = repository,
            sessionOpener = NavidromeProviderSessionOpener { request, _ ->
                opened = request
                session(request.savedConnectionForLogin ?: error("saved credentials missing"))
            },
        )

        port.connect(
            request = NaviampCoreConnectionRequest.Form(
                form = ConnectionFormState(
                    displayName = "Renamed",
                    serverUrl = "https://music.example",
                    username = "demo",
                ),
                savedConnectionId = "source-1",
            ),
            plan = NaviampConnectionAttemptPlan(false, true, false, true),
        )

        assertEquals("token", opened?.savedConnectionForLogin?.token)
        assertEquals("Renamed", opened?.displayName)
        assertNotNull(port.providerSource.current())
    }

    @Test
    fun savedConnectionPublishesInventoryAndDeleteClearsTheLiveProvider() = runTest {
        val repository = TestMediaSourceRepository(savedSource())
        val port = testPort(repository)

        val connected = port.connect(
            NaviampCoreConnectionRequest.Saved("source-1"),
            NaviampConnectionAttemptPlan(true, false, false, false),
        )

        assertEquals("source-1", connected.inventory.currentSourceId)
        assertEquals("Home Music", connected.inventory.connections.single().displayName)
        assertNotNull(port.currentProvider())

        val inventory = port.deleteConnection("source-1")

        assertEquals(emptyList(), inventory.connections)
        assertNull(port.currentProvider())
    }

    @Test
    fun theSummaryIsReadFromSavedData() = runTest {
        val repository = TestMediaSourceRepository(savedSource())
        repository.summaries = mapOf("source-1" to ServerDataSummary(2, 15, 3))

        assertEquals(ServerDataSummary(2, 15, 3), testPort(repository).serverDataSummary("source-1"))
        assertNull(testPort(repository).serverDataSummary("gone"))
    }

    @Test
    fun deletingAServerUnderAnotherFolderSelectionEndsTheSession() = runTest {
        val repository = TestMediaSourceRepository(savedSource())
        repository.sources["folder"] = savedSource().copy(id = "folder", selectedMusicFolderIds = listOf("2"),
            tlsSettings = app.naviamp.domain.source.ConnectionTlsSettings(customCertificatePath = "folder.pem"))
        repository.sources["other"] = savedSource().copy(id = "other", baseUrl = "https://other.example")
        val port = testPort(repository)
        port.connect(
            NaviampCoreConnectionRequest.Saved("source-1"),
            NaviampConnectionAttemptPlan(true, false, false, false),
        )
        assertEquals(setOf("source-1", "folder"), port.sourceIdsOfServer("folder"))
        assertEquals(setOf("folder.pem"), port.certificatePathsOnlyOfServer("source-1"))

        val inventory = port.deleteConnection("folder")

        assertEquals(listOf("other"), inventory.connections.map { it.id })
        assertNull(inventory.currentSourceId)
        assertNull(port.currentSourceId())
        assertNull(port.currentProvider())
    }

    @Test
    fun deletingAnotherServerKeepsTheSession() = runTest {
        val repository = TestMediaSourceRepository(savedSource())
        repository.sources["other"] = savedSource().copy(id = "other", baseUrl = "https://other.example")
        val port = testPort(repository)
        port.connect(
            NaviampCoreConnectionRequest.Saved("source-1"),
            NaviampConnectionAttemptPlan(true, false, false, false),
        )

        assertEquals("source-1", port.deleteConnection("other").currentSourceId)
        assertNotNull(port.currentProvider())
    }

    @Test
    fun aSessionSavedWhileItsServerIsBeingDeletedDoesNotBringTheServerBack() = runTest {
        val repository = TestMediaSourceRepository(savedSource())
        val port = testPort(repository)
        port.connect(
            NaviampCoreConnectionRequest.Saved("source-1"),
            NaviampConnectionAttemptPlan(true, false, false, false),
        )
        repository.lastPersisted = null
        repository.afterRowsDeleted = { port.persistActiveSession() }

        port.deleteConnection("source-1")

        assertNull(repository.lastPersisted)
    }

    @Test
    fun aSessionWhoseServerIsDeletedBeforeItsSaveBeginsEndsQuietly() = runTest {
        val repository = TestMediaSourceRepository(savedSource())
        val port = testPort(repository)
        port.connect(NaviampCoreConnectionRequest.Saved("source-1"), NaviampConnectionAttemptPlan(true, false, false, false))
        repository.beforeSave = { repository.sources.clear() }

        port.persistActiveSession()

        assertNull(repository.lastPersisted)

        repository.sources["source-1"] = savedSource()
        repository.beforeSave = { error("disk full") }
        assertFailsWith<IllegalStateException>("Any other failure is still reported") { port.persistActiveSession() }
    }

    /** Its save may already hold other folders or another password than the session that is still open. */
    @Test
    fun theOpenSessionIsNotSavedOverAConnectionThatIsBeingMade() = runTest {
        for (succeeds in listOf(true, false)) {
            val repository = TestMediaSourceRepository(savedSource())
            val connecting = CompletableDeferred<NavidromeProviderConnectionSession>()
            val port = NavidromeCoreProviderSessionPort(
                mediaSources = repository, serverData = repository, initialSource = savedSource(),
                sessionOpener = NavidromeProviderSessionOpener { _, _ -> connecting.await() },
            )
            val open = port.currentProvider() as NavidromeProvider
            val attempt = launch {
                try {
                    port.connect(NaviampCoreConnectionRequest.Saved("source-1"), NaviampConnectionAttemptPlan(true, false, false, false))
                } catch (_: IllegalStateException) {
                }
            }
            runCurrent()

            port.persistActiveSession()
            assertNull(repository.lastPersisted, "succeeds: $succeeds")

            if (succeeds) connecting.complete(session(open.connectionWithCurrentNativeToken().copy(selectedMusicFolderIds = listOf("2"))))
            else connecting.completeExceptionally(IllegalStateException("offline"))
            attempt.join()
            assertEquals(if (succeeds) null else listOf("1"), repository.lastPersisted?.selectedMusicFolderIds, "succeeds: $succeeds")
        }
    }

    @Test
    fun databaseResetDropsTheLiveProviderWithoutMutatingTheRepository() = runTest {
        val repository = TestMediaSourceRepository(savedSource())
        val port = testPort(repository)
        port.connect(
            NaviampCoreConnectionRequest.Saved("source-1"),
            NaviampConnectionAttemptPlan(true, false, false, false),
        )

        port.clearActiveSession()

        assertNull(port.currentProvider())
        assertEquals("source-1", repository.mediaSources().single().id)
    }

    @Test
    fun editableConnectionMapsProviderFoldersAndReportsEffectFailures() = runTest {
        val success = NavidromeCoreProviderSessionPort(
            mediaSources = TestMediaSourceRepository(savedSource()),
            serverData = TestMediaSourceRepository(savedSource()),
            sessionOpener = NavidromeProviderSessionOpener { _, _ -> error("not used") },
            musicFolders = { listOf(NavidromeMusicFolder("1", "Main"), NavidromeMusicFolder("2", "Archive")) },
        ).editableConnection("source-1")
        val failure = NavidromeCoreProviderSessionPort(
            mediaSources = TestMediaSourceRepository(savedSource()),
            serverData = TestMediaSourceRepository(savedSource()),
            sessionOpener = NavidromeProviderSessionOpener { _, _ -> error("not used") },
            musicFolders = { error("offline") },
        ).editableConnection("source-1")

        assertEquals("https://music.example", success.form.serverUrl)
        assertEquals(listOf("Main", "Archive"), success.availableMusicFolders.map { it.name })
        assertFalse(success.requiresMusicFolderSelection)
        assertEquals(emptyList(), failure.availableMusicFolders)
        assertTrue(failure.musicFoldersLoadFailed)
    }

    @Test
    fun editableBandcampConnectionRequiresALibraryChoice() = runTest {
        val repository = TestMediaSourceRepository(savedSource().copy(providerId = app.naviamp.domain.provider.ProviderIdBandcamp))
        val editable = NavidromeCoreProviderSessionPort(
            mediaSources = repository,
            serverData = repository,
            sessionOpener = NavidromeProviderSessionOpener { _, _ -> error("not used") },
            musicFolders = { emptyList() },
        ).editableConnection("source-1")

        assertTrue(editable.requiresMusicFolderSelection)
    }

    @Test
    fun formAuthenticatedSessionExposesPasswordOnlyForLiveProvisioning() = runTest {
        val repository = TestMediaSourceRepository(savedSource())
        val port = NavidromeCoreProviderSessionPort(
            mediaSources = repository,
            serverData = repository,
            sessionOpener = NavidromeProviderSessionOpener { request, _ ->
                assertEquals("session-secret", request.password)
                session(request.savedConnectionForLogin ?: error("saved connection missing"))
            },
        )

        port.connect(
            NaviampCoreConnectionRequest.Form(
                ConnectionFormState(
                    serverUrl = "https://music.example",
                    username = "demo",
                    password = "session-secret",
                ),
                savedConnectionId = "source-1",
            ),
            NaviampConnectionAttemptPlan(true, false, false, false),
        )

        assertEquals("session-secret", port.currentProvisioningConnection()?.form?.password)
        port.clearActiveSession()
        assertNull(port.currentProvisioningConnection())
    }

    @Test
    fun advertisedTopSongsByArtistIdActivatesMigrationWithoutAReleaseNumberGate() = runTest {
        val repository = TestMediaSourceRepository(savedSource())
        val port = NavidromeCoreProviderSessionPort(
            mediaSources = repository,
            serverData = repository,
            sessionOpener = NavidromeProviderSessionOpener { request, _ ->
                session(request.savedConnectionForLogin ?: error("saved credentials missing"), "custom-build")
            },
            canonicalIdMigrationSupport = { NavidromeCanonicalIdMigrationSupport.Confirmed },
        )

        port.connect(
            NaviampCoreConnectionRequest.Saved("source-1"),
            NaviampConnectionAttemptPlan(true, false, false, false),
        )

        assertEquals(NavidromeCanonicalIdentityVersion, repository.migratedIdentityVersion)
        assertEquals(
            "3LyqmwQBm5IRqlVjNYASwb",
            repository.identityTransform?.invoke("zzzzzzzzzzzzzzzzzzzzzz"),
        )
    }

    @Test
    fun restoredSessionRepairsVersionTwoAndDoesNotRepeatTheCurrentMigration() = runTest {
        val source = savedSource().copy(nativeToken = null)
        val repository = TestMediaSourceRepository(source).apply { migratedIdentityVersion = 2L }
        var validations = 0
        val port = NavidromeCoreProviderSessionPort(
            mediaSources = repository,
            serverData = repository,
            sessionOpener = NavidromeProviderSessionOpener { _, _ -> error("not used") },
            initialSource = source,
            validateProvider = {
                validations++
                ConnectionValidation(serverVersion = "custom-build", apiVersion = "1.16.1")
            },
            canonicalIdMigrationSupport = { NavidromeCanonicalIdMigrationSupport.Confirmed },
        )

        assertFalse(port.refreshActiveSession())

        assertEquals(NavidromeCanonicalIdentityVersion, repository.migratedIdentityVersion)
        assertFalse(port.refreshActiveSession())
        assertEquals(1, validations)
    }

    @Test
    fun settingsMigrationRunsWhenSqlIdentityVersionIsAlreadyCurrent() = runTest {
        val repository = TestMediaSourceRepository(savedSource()).apply {
            migratedIdentityVersion = NavidromeCanonicalIdentityVersion
        }
        val settings = TestIdentitySettingsMigrationRepository()
        val port = NavidromeCoreProviderSessionPort(
            mediaSources = repository,
            serverData = repository,
            sessionOpener = NavidromeProviderSessionOpener { request, _ ->
                session(request.savedConnectionForLogin ?: error("saved credentials missing"), "custom-build")
            },
            canonicalIdMigrationSupport = { NavidromeCanonicalIdMigrationSupport.Confirmed },
            identitySettingsMigrations = settings,
        )

        port.connect(
            NaviampCoreConnectionRequest.Saved("source-1"),
            NaviampConnectionAttemptPlan(true, false, false, false),
        )

        assertEquals(NavidromeCanonicalIdentityVersion, settings.version)
        assertEquals("3LyqmwQBm5IRqlVjNYASwb", settings.transform?.invoke("zzzzzzzzzzzzzzzzzzzzzz"))
    }

    @Test
    fun missingExtensionIsSkippedUntilTheReportedServerBuildChanges() = runTest {
        val repository = TestMediaSourceRepository(savedSource())
        var serverVersion = "0.63.2 (old-build)"
        var supportChecks = 0
        val port = NavidromeCoreProviderSessionPort(
            mediaSources = repository,
            serverData = repository,
            sessionOpener = NavidromeProviderSessionOpener { request, _ ->
                session(request.savedConnectionForLogin ?: error("saved credentials missing"), serverVersion)
            },
            canonicalIdMigrationSupport = {
                supportChecks += 1
                NavidromeCanonicalIdMigrationSupport.Unsupported
            },
        )

        port.connect(NaviampCoreConnectionRequest.Saved("source-1"), NaviampConnectionAttemptPlan(true, false, false, false))
        port.connect(NaviampCoreConnectionRequest.Saved("source-1"), NaviampConnectionAttemptPlan(true, false, false, false))
        assertEquals(1, supportChecks)
        assertEquals(ProviderIdentityProbeState(NavidromeCanonicalIdentityVersion, serverVersion), repository.probeState)

        serverVersion = "0.63.3 (new-build)"
        port.connect(NaviampCoreConnectionRequest.Saved("source-1"), NaviampConnectionAttemptPlan(true, false, false, false))
        assertEquals(2, supportChecks)
        assertEquals(ProviderIdentityProbeState(NavidromeCanonicalIdentityVersion, serverVersion), repository.probeState)
    }

    @Test
    fun failedExtensionDiscoveryIsNotCheckpointedAsACompatibilityResult() = runTest {
        val repository = TestMediaSourceRepository(savedSource())
        val port = NavidromeCoreProviderSessionPort(
            mediaSources = repository,
            serverData = repository,
            sessionOpener = NavidromeProviderSessionOpener { request, _ ->
                session(request.savedConnectionForLogin ?: error("saved credentials missing"), "unreachable-build")
            },
            canonicalIdMigrationSupport = { NavidromeCanonicalIdMigrationSupport.Inconclusive },
        )

        port.connect(NaviampCoreConnectionRequest.Saved("source-1"), NaviampConnectionAttemptPlan(true, false, false, false))

        assertNull(repository.probeState)
        assertNull(repository.migratedIdentityVersion)
    }
}

private fun testPort(repository: TestMediaSourceRepository) = NavidromeCoreProviderSessionPort(
    mediaSources = repository,
    serverData = repository,
    sessionOpener = NavidromeProviderSessionOpener { request, _ ->
        session(request.savedConnectionForLogin ?: error("saved credentials missing"))
    },
)

private fun savedSource(providerId: String = ProviderIdNavidrome) = SavedMediaSource(
    id = "source-1",
    providerId = providerId,
    cacheNamespace = "$providerId:demo",
    displayName = "Home Music",
    baseUrl = "https://music.example",
    username = "demo",
    token = "token",
    salt = "salt",
    nativeToken = "native-token",
    selectedMusicFolderIds = listOf("1"),
    createdAtEpochMillis = 1L,
    lastConnectedAtEpochMillis = 2L,
    lastSyncStartedAtEpochMillis = null,
    lastSyncCompletedAtEpochMillis = null,
)

private fun session(connection: NavidromeConnection, serverVersion: String = "0.58.0"): NavidromeProviderConnectionSession =
    NavidromeProviderConnectionSession(
        connection = connection,
        provider = NavidromeProvider(connection),
        sourceId = "source-1",
        validation = ConnectionValidation(serverVersion = serverVersion, apiVersion = "1.16.1"),
    )

private class TestMediaSourceRepository(source: SavedMediaSource) :
    MediaSourceRepository,
    ProviderMediaSourceRepository,
    ServerDataRepository,
    ProviderIdentityMigrationRepository {
    val sources = linkedMapOf(source.id to source)
    /** Runs while a deletion is under way, when the rows are gone and the session is still open. */
    var afterRowsDeleted: suspend () -> Unit = {}
    var lastPersisted: ProviderMediaSourceConnection? = null
    var lastPreferredSourceId: String? = null
    var migratedIdentityVersion: Long? = null
    var identityTransform: ((String) -> String)? = null
    var probeState: ProviderIdentityProbeState? = null

    var companionWrites = 0
    var lastCompanionWrite: app.naviamp.domain.source.AurralCompanion? = null
    override fun updateAurralCompanion(sourceId: String, companion: app.naviamp.domain.source.AurralCompanion) {
        companionWrites++
        lastCompanionWrite = companion
        sources[sourceId]?.let { sources[sourceId] = it.copy(aurralCompanion = companion) }
    }
    override fun latestMediaSource(): SavedMediaSource? = sources.values.lastOrNull()
    override fun mediaSources(): List<SavedMediaSource> = sources.values.toList()
    var sourceReads = 0
    var beforeReturningSource: (() -> Unit)? = null
    override fun mediaSource(sourceId: String): SavedMediaSource? {
        sourceReads++
        val snapshot = sources[sourceId]
        beforeReturningSource?.also { beforeReturningSource = null }?.invoke()
        return snapshot
    }
    var summaries = emptyMap<String, ServerDataSummary>()
    override suspend fun serverDataSummary(sourceId: String): ServerDataSummary? = summaries[sourceId]
    override suspend fun deleteServer(sourceId: String): Set<String> {
        val deleted = mediaSources().sourcesOfServer(sourceId).mapTo(mutableSetOf()) { it.id }
        sources -= deleted
        afterRowsDeleted()
        return deleted
    }

    override fun providerIdentityVersion(sourceId: String): Long = migratedIdentityVersion ?: 0L

    override fun providerIdentityProbeState(sourceId: String): ProviderIdentityProbeState? = probeState

    override fun recordProviderIdentityProbeState(sourceId: String, state: ProviderIdentityProbeState) {
        probeState = state
    }

    override fun upsertProviderMediaSource(connection: ProviderMediaSourceConnection, cacheNamespace: String,
        providerId: String, preferredSourceId: String?): MediaSourceIdentity = error("Unused")
    var beforeSave: () -> Unit = {}
    override suspend fun saveProviderMediaSource(
        connection: ProviderMediaSourceConnection,
        cacheNamespace: String,
        providerId: String,
        preferredSourceId: String?,
    ): MediaSourceIdentity {
        beforeSave()
        require(preferredSourceId == null || preferredSourceId in sources) { "Saved connection is no longer available." }
        lastPersisted = connection
        lastPreferredSourceId = preferredSourceId
        return MediaSourceIdentity("source-1", cacheNamespace, connection.displayName)
    }

    override fun migrateProviderIdentities(
        sourceId: String,
        providerId: String,
        targetVersion: Long,
        transform: (String) -> String,
    ): ProviderIdentityMigrationResult {
        migratedIdentityVersion = targetVersion
        probeState = null
        identityTransform = transform
        return ProviderIdentityMigrationResult(migrated = true)
    }

}

private class TestIdentitySettingsMigrationRepository : ProviderIdentitySettingsMigrationRepository {
    var version: Long? = null
    var transform: ((String) -> String)? = null

    override fun providerIdentitySettingsVersion(sourceId: String): Long? = version

    override fun migrateProviderIdentitySettings(
        sourceId: String,
        targetVersion: Long,
        transform: (String) -> String,
    ): Boolean {
        version = targetVersion
        this.transform = transform
        return true
    }
}
