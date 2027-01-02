package app.naviamp.provider.navidrome

import kotlinx.coroutines.ensureActive

import app.naviamp.app.NaviampConnectionAttemptPlan
import app.naviamp.domain.cache.CacheMaintenanceRepository
import app.naviamp.domain.cache.MediaSourceRepository
import app.naviamp.domain.cache.ProviderMediaSourceRepository
import app.naviamp.domain.cache.ServerDataRepository
import app.naviamp.domain.cache.ServerDataSummary
import app.naviamp.domain.cache.ProviderIdentityMigrationRepository
import app.naviamp.domain.cache.ProviderIdentityProbeState
import app.naviamp.domain.provider.ConnectionValidation
import app.naviamp.domain.provider.MediaProvider
import app.naviamp.domain.provider.ProviderIdNavidrome
import app.naviamp.domain.provider.ProviderIdSubsonic
import app.naviamp.domain.provider.ProviderIdBandcamp
import app.naviamp.domain.provider.ProviderProtocolFamily
import app.naviamp.domain.provider.providerDescriptor
import app.naviamp.domain.settings.ConnectionFormHeader
import app.naviamp.domain.settings.ConnectionFormSecondaryUrl
import app.naviamp.domain.settings.ConnectionFormState
import app.naviamp.domain.settings.ProviderIdentitySettingsMigrationRepository
import app.naviamp.domain.settings.ConnectionFormMusicFolder
import app.naviamp.domain.settings.toConnectionHeaderDefinitions
import app.naviamp.domain.settings.toConnectionSecondaryUrls
import app.naviamp.domain.settings.toSelectedMusicFolderIds
import app.naviamp.domain.source.ProviderConnectionLifecycleRequest
import app.naviamp.domain.source.ProviderConnectionSession
import app.naviamp.domain.source.SavedMediaSource
import app.naviamp.domain.source.openProviderConnectionSession
import app.naviamp.domain.source.resolvedConnectionDisplayName
import app.naviamp.domain.source.certificatePathsOnlyOfServer
import app.naviamp.domain.source.sourcesOfServer
import app.naviamp.domain.source.unusedSourceScopeCleanupCutoff
import app.naviamp.domain.source.visibleServerConnections
import app.naviamp.presentation.NaviampCoreConnectedSession
import app.naviamp.presentation.NaviampCoreConnectionInventory
import app.naviamp.presentation.NaviampCoreConnectionRequest
import app.naviamp.presentation.NaviampCoreEditableConnection
import app.naviamp.presentation.NaviampCoreMediaProviderSource
import app.naviamp.presentation.NaviampCoreProviderSessionPort
import app.naviamp.presentation.NaviampCoreProviderSessionRoute
import app.naviamp.presentation.NaviampCoreProviderSessionRouter
import app.naviamp.presentation.NaviampCoreSavedConnectionRecord

typealias NavidromeProviderConnectionSession = ProviderConnectionSession<NavidromeConnection, NavidromeProvider>

fun interface NavidromeProviderSessionOpener {
    suspend fun open(
        request: NavidromeConnectionLoginRequest,
        clearProviderData: Boolean,
    ): NavidromeProviderConnectionSession
}

/** Provider-common implementation of Core's complete provider-session boundary. */
class NavidromeCoreProviderSessionPort(
    internal val mediaSources: MediaSourceRepository,
    private val serverData: ServerDataRepository,
    private val sessionOpener: NavidromeProviderSessionOpener,
    initialSource: SavedMediaSource? = null,
    private val applyTlsDefaults: (NavidromeConnection) -> Unit = {},
    private val musicFolders: suspend (NavidromeConnection) -> List<NavidromeMusicFolder> = { connection ->
        applyTlsDefaults(connection)
        NavidromeProvider(connection).musicFolders()
    },
    private val validateProvider: suspend (NavidromeProvider) -> ConnectionValidation = { it.validateConnection() },
    private val canonicalIdMigrationSupport: (NavidromeProvider) -> NavidromeCanonicalIdMigrationSupport =
        { provider -> provider.canonicalIdMigrationSupport() },
    private val identitySettingsMigrations: ProviderIdentitySettingsMigrationRepository? = null,
) : NaviampCoreProviderSessionPort {
    private val initialSessionSource = initialSource?.takeIf(SavedMediaSource::supportsSubsonicSession)
    private var provider: NavidromeProvider? = initialSessionSource?.toNavidromeConnection()?.let { connection ->
        applyTlsDefaults(connection)
        NavidromeProvider(connection)
    }
    private var currentSourceId: String? = initialSessionSource?.id
    private var activeSourcePassword: String? = initialSessionSource?.password
    private val nativeSession = NavidromeNativeSessionController(
        currentProvider = { provider },
        currentSourceId = { currentSourceId },
        savedConnection = { currentSourceId?.let(mediaSources::mediaSource)?.toNavidromeConnection() },
        replaceProvider = { provider = it },
        repository = mediaSources as? ProviderMediaSourceRepository,
        prepareConnection = applyTlsDefaults,
    )

    override val providerSource = NaviampCoreMediaProviderSource { provider }

    override fun currentProvider(): MediaProvider? = provider

    override fun currentSourceId(): String? = currentSourceId

    override fun initialInventory(): NaviampCoreConnectionInventory = inventory()

    override suspend fun connect(
        request: NaviampCoreConnectionRequest,
        plan: NaviampConnectionAttemptPlan,
    ): NaviampCoreConnectedSession = nativeSession.holdingSaves {
        val session = sessionOpener.open(request.toLoginRequest(), plan.clearProviderData)
        val password = (request as? NaviampCoreConnectionRequest.Form)
            ?.form
            ?.password
            ?.takeIf(String::isNotBlank)
            ?: mediaSources.mediaSource(session.sourceId)?.password
        migrateProviderIdentities(session.provider, session.sourceId, session.validation.serverVersion)
        val connected = NaviampCoreConnectedSession(
            sourceId = session.sourceId,
            displayName = session.connection.resolvedDisplayName(),
            serverVersion = session.validation.serverVersion,
            inventory = inventory(session.sourceId),
        )
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        provider = session.provider
        currentSourceId = session.sourceId
        activeSourcePassword = password
        connected
    }

    override suspend fun editableConnection(id: String): NaviampCoreEditableConnection {
        val saved = requireSubsonicSaved(id)
        val connection = saved.toNavidromeConnection()
        val folders = runCatching { musicFolders(connection) }
        return NaviampCoreEditableConnection(
            form = saved.toConnectionForm().withActiveSourcePassword(id),
            availableMusicFolders = folders.getOrDefault(emptyList()).map { ConnectionFormMusicFolder(it.id, it.name) },
            musicFoldersLoadFailed = folders.isFailure,
            requiresMusicFolderSelection = subsonicProviderProfile(saved.providerId).requiresMusicFolderSelection,
        )
    }

    override suspend fun saveValidatedConnection(form: ConnectionFormState, savedConnectionId: String?): String =
        // The opened session is discarded: the active provider, account, and caches stay as they are.
        sessionOpener.open(
            NaviampCoreConnectionRequest.Form(form, savedConnectionId).toLoginRequest()
                .copy(pruneUnusedSourceScopes = false),
            clearProviderData = false,
        ).sourceId

    override suspend fun currentProvisioningConnection(): NaviampCoreEditableConnection? {
        val id = currentSourceId ?: return null
        val saved = requireSubsonicSaved(id)
        return NaviampCoreEditableConnection(saved.toConnectionForm().withActiveSourcePassword(id))
    }

    override fun sourceIdsOfServer(id: String): Set<String> =
        mediaSources.mediaSources().sourcesOfServer(id).mapTo(mutableSetOf()) { it.id }

    override fun certificatePathsOnlyOfServer(id: String): Set<String> =
        mediaSources.mediaSources().certificatePathsOnlyOfServer(id)

    override suspend fun serverDataSummary(id: String): ServerDataSummary? = serverData.serverDataSummary(id)

    override suspend fun deleteConnection(id: String): NaviampCoreConnectionInventory {
        requireSaved(id)
        val deleted = serverData.deleteServer(id)
        if (currentSourceId in deleted) {
            currentSourceId = null
            provider = null
            activeSourcePassword = null
        }
        return inventory()
    }

    override suspend fun smartPlaylistProvider(password: String?): MediaProvider? =
        if (provider?.id?.value?.let(::subsonicProviderProfile)?.nativeAuthentication == true) {
            nativeSession.provider(
                password?.takeIf(String::isNotBlank)
                    ?: activeSourcePassword
                    ?: currentSourceId?.let(mediaSources::mediaSource)?.password,
            )
        } else {
            provider
        }

    override suspend fun refreshActiveSession(): Boolean {
        val activeProvider = provider
        val sourceId = currentSourceId
        if (activeProvider != null && sourceId != null) {
            runCatching { migrateProviderIdentities(activeProvider, sourceId) }
        }
        return if (activeProvider?.id?.value?.let(::subsonicProviderProfile)?.nativeAuthentication == true) {
            nativeSession.refresh()
        } else {
            false
        }
    }

    override suspend fun persistActiveSession() = nativeSession.persist()

    override suspend fun clearActiveSession() {
        currentSourceId = null
        provider = null
        activeSourcePassword = null
    }

    private fun ConnectionFormState.withActiveSourcePassword(id: String): ConnectionFormState =
        if (id == currentSourceId && password.isBlank()) copy(password = activeSourcePassword.orEmpty()) else this

    private fun NaviampCoreConnectionRequest.toLoginRequest(): NavidromeConnectionLoginRequest {
        val form = when (this) {
            is NaviampCoreConnectionRequest.Form -> form
            is NaviampCoreConnectionRequest.Saved -> requireSubsonicSaved(id).toConnectionForm()
        }
        val provider = providerDescriptor(form.providerId)
        require(provider.selectable && provider.protocolFamily == ProviderProtocolFamily.Subsonic) {
            "${provider.displayName} support is not available yet."
        }
        val saved = when (this) {
            is NaviampCoreConnectionRequest.Form -> savedConnectionId?.let(::requireSaved)
            is NaviampCoreConnectionRequest.Saved -> requireSubsonicSaved(id)
        }?.toNavidromeConnection()
        val savedSourceId = when (this) {
            is NaviampCoreConnectionRequest.Form -> savedConnectionId
            is NaviampCoreConnectionRequest.Saved -> id
        }
        val profile = subsonicProviderProfile(form.providerId)
        return NavidromeConnectionLoginRequest(
            providerId = form.providerId,
            baseUrl = form.serverUrl,
            secondaryUrls = form.secondaryUrls.toConnectionSecondaryUrls(),
            username = form.username,
            password = if (this is NaviampCoreConnectionRequest.Saved) "" else form.password,
            apiKey = if (this is NaviampCoreConnectionRequest.Saved) "" else form.apiKey,
            authenticationMode = form.authenticationMode,
            displayName = resolvedConnectionDisplayName(form.displayName, form.serverUrl),
            tlsSettings = navidromeTlsSettingsFromForm(
                insecureSkipTlsVerification = form.skipTlsVerification,
                customCertificatePath = form.customCertificatePath,
                clientCertificateKeyStorePath = form.clientCertificatePath,
                clientCertificateKeyStorePassword = form.clientCertificatePassword,
            ),
            customHeaders = form.customHeaders.toConnectionHeaderDefinitions(),
            selectedMusicFolderIds = form.selectedMusicFolderIds.toSelectedMusicFolderIds(),
            savedSourceId = savedSourceId,
            savedConnectionForLogin = saved,
            nativeAuthEnabled = profile.nativeAuthentication,
            nativeAuthRequired = profile.nativeAuthentication,
        )
    }

    private fun requireSaved(id: String): SavedMediaSource =
        requireNotNull(mediaSources.mediaSource(id)) { "Saved connection is no longer available." }

    private fun requireSubsonicSaved(id: String): SavedMediaSource = requireSaved(id).also { saved ->
        val provider = providerDescriptor(saved.providerId)
        require(provider.selectable && provider.protocolFamily == ProviderProtocolFamily.Subsonic) {
            "${provider.displayName} support is not available yet."
        }
    }

    private suspend fun migrateProviderIdentities(
        activeProvider: NavidromeProvider,
        sourceId: String,
        knownServerVersion: String? = null,
    ) {
        if (!subsonicProviderProfile(activeProvider.id.value).canonicalIdMigration) return
        val migrations = mediaSources as? ProviderIdentityMigrationRepository ?: return
        val storageVersion = migrations.providerIdentityVersion(sourceId) ?: 0L
        val settingsVersion = identitySettingsMigrations
            ?.let { it.providerIdentitySettingsVersion(sourceId) ?: 0L }
            ?: NavidromeCanonicalIdentityVersion
        if (storageVersion >= NavidromeCanonicalIdentityVersion && settingsVersion >= NavidromeCanonicalIdentityVersion) return
        val serverVersion = knownServerVersion ?: validateProvider(activeProvider).serverVersion
        val normalizedServerVersion = serverVersion?.trim().orEmpty()
        val previousProbe = migrations.providerIdentityProbeState(sourceId)
        if (
            normalizedServerVersion.isNotEmpty() &&
            previousProbe?.targetIdentityVersion == NavidromeCanonicalIdentityVersion &&
            previousProbe.serverVersion == normalizedServerVersion
        ) return
        when (canonicalIdMigrationSupport(activeProvider)) {
            NavidromeCanonicalIdMigrationSupport.Confirmed -> {
                migrations.migrateProviderIdentities(
                    sourceId = sourceId,
                    providerId = activeProvider.id.value,
                    targetVersion = NavidromeCanonicalIdentityVersion,
                    transform = NavidromeCanonicalId::migrate,
                )
                identitySettingsMigrations?.migrateProviderIdentitySettings(
                    sourceId = sourceId,
                    targetVersion = NavidromeCanonicalIdentityVersion,
                    transform = NavidromeCanonicalId::migrate,
                )
            }
            NavidromeCanonicalIdMigrationSupport.Unsupported,
            -> if (normalizedServerVersion.isNotEmpty()) {
                migrations.recordProviderIdentityProbeState(
                    sourceId,
                    ProviderIdentityProbeState(
                        targetIdentityVersion = NavidromeCanonicalIdentityVersion,
                        serverVersion = normalizedServerVersion,
                    ),
                )
            }
            NavidromeCanonicalIdMigrationSupport.Inconclusive -> Unit
        }
    }

    private fun inventory(currentSourceId: String? = this.currentSourceId): NaviampCoreConnectionInventory {
        val connections = mediaSources.mediaSources().visibleServerConnections(currentSourceId).map { saved ->
            NaviampCoreSavedConnectionRecord(
                id = saved.id,
                providerId = saved.providerId,
                displayName = saved.displayName,
                serverUrl = saved.baseUrl,
                username = saved.username,
                selectedMusicFolderIds = saved.selectedMusicFolderIds,
            )
        }
        return NaviampCoreConnectionInventory(connections, currentSourceId)
    }
}

fun subsonicFamilyProviderSessionRouter(
    sessionPort: NavidromeCoreProviderSessionPort,
    additionalRoutes: List<NaviampCoreProviderSessionRoute> = emptyList(),
): NaviampCoreProviderSessionPort = app.naviamp.provider.aurral.AurralCompanionSessionPort(NaviampCoreProviderSessionRouter(
    routes = listOf(
        NaviampCoreProviderSessionRoute(
            providerIds = setOf(ProviderIdNavidrome, ProviderIdSubsonic, ProviderIdBandcamp, app.naviamp.domain.provider.ProviderIdAurral),
            sessionPort = sessionPort,
        ),
    ) + additionalRoutes,
), sessionPort.mediaSources)

private fun SavedMediaSource.supportsSubsonicSession(): Boolean = providerDescriptor(providerId).let { provider ->
    provider.selectable && provider.protocolFamily == ProviderProtocolFamily.Subsonic
}

fun navidromeProviderSessionOpener(
    cacheMaintenanceRepository: CacheMaintenanceRepository<*>,
    providerMediaSourceRepository: ProviderMediaSourceRepository,
    applyTlsDefaults: (NavidromeConnection) -> Unit = {},
    nowEpochMillis: () -> Long,
): NavidromeProviderSessionOpener = NavidromeProviderSessionOpener { login, clearProviderData ->
    openProviderConnectionSession(
        request = ProviderConnectionLifecycleRequest(
            connection = login,
            prepareConnection = { prepareNavidromeConnection(it) },
            preparedConnection = { it.connection },
            provider = ::NavidromeProvider,
            mediaSourceConnection = NavidromeConnection::toProviderMediaSourceConnection,
            sourcePassword = { request ->
                request.password.takeIf { request.authenticationMode != app.naviamp.domain.source.SubsonicAuthApiKey }
            },
            applyTlsDefaults = { applyTlsDefaults(it) },
            smartPlaylistAuthWarning = { it.nativeAuthErrorMessage },
            preferredSourceId = login.savedSourceId,
            clearProviderData = clearProviderData,
            pruneUnusedSourceScopesBeforeEpochMillis = unusedSourceScopeCleanupCutoff(nowEpochMillis())
                .takeIf { login.pruneUnusedSourceScopes },
        ),
        cacheMaintenanceRepository = cacheMaintenanceRepository,
        providerMediaSourceRepository = providerMediaSourceRepository,
    )
}

private fun SavedMediaSource.toConnectionForm(): ConnectionFormState = ConnectionFormState(
    providerId = providerId,
    displayName = displayName.takeUnless { it == baseUrl }.orEmpty(),
    serverUrl = baseUrl,
    username = username,
    authenticationMode = authenticationMode,
    password = password.orEmpty(),
    skipTlsVerification = tlsSettings.insecureSkipTlsVerification,
    customCertificatePath = tlsSettings.customCertificatePath.orEmpty(),
    clientCertificatePath = tlsSettings.clientCertificateKeyStorePath.orEmpty(),
    clientCertificatePassword = tlsSettings.clientCertificateKeyStorePassword.orEmpty(),
    secondaryUrls = secondaryUrls.map { ConnectionFormSecondaryUrl(it.url, it.label.orEmpty()) },
    customHeaders = customHeaders.map { ConnectionFormHeader(it.name, it.value.orEmpty(), it.valueIsSecret) },
    selectedMusicFolderIds = selectedMusicFolderIds,
)
