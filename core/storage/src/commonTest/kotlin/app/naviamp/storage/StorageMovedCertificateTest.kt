package app.naviamp.storage

import app.cash.sqldelight.db.SqlDriver
import app.naviamp.domain.cache.ProviderMediaSourceConnection
import app.naviamp.domain.source.ConnectionTlsSettings
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

/** On Apple systems an update of the app moves its container, so a saved certificate path names a folder that is gone. */
class StorageMovedCertificateTest {
    @Test fun aCertificateSavedBeforeTheContainerMovedGoesWithItsServer() = withCertificates { queries, files, journal, certificates ->
        val today = "$Today/$Name"
        files += today
        val sources = StorageMediaSourceStore(queries, this, NaviampStorageExecutor(InlineDispatcher), { 1L }, certificates = certificates)
        val id = sources.save("$Earlier/$Name")

        val deleted = StorageServerDataStore(queries, sources, executor, journal).deleteServer(id)

        assertEquals(setOf(id), deleted)
        assertEquals(emptySet(), files)
        assertEquals(emptyList(), queries.selectPendingFiles().executeAsList())
    }

    @Test fun anEntryRecordedBeforeTheContainerMovedIsFinishedAfterIt() = withCertificates { queries, files, journal, _ ->
        files += "$Today/$Name"
        queries.insertPendingFile("$Earlier/$Name", CertificateStoreKind, 1L)

        journal.settleAll(executor)

        assertEquals(emptySet(), files)
        assertEquals(emptyList(), queries.selectPendingFiles().executeAsList())
    }

    @Test fun aServerThatStillUsesTheMovedFileKeepsIt() = withCertificates { queries, files, journal, certificates ->
        files += "$Today/$Name"
        StorageMediaSourceStore(queries, this, NaviampStorageExecutor(InlineDispatcher), { 1L }, certificates = certificates).save("$Earlier/$Name")
        queries.insertPendingFile("$Today/$Name", CertificateStoreKind, 1L)

        journal.settleAll(executor)

        assertEquals(setOf("$Today/$Name"), files)
        assertEquals(emptyList(), queries.selectPendingFiles().executeAsList())
    }

    @Test fun aFileNaviampDidNotImportStays() = withCertificates { queries, files, journal, certificates ->
        val today = "$Today/$Name"
        files += today
        val sources = StorageMediaSourceStore(queries, this, NaviampStorageExecutor(InlineDispatcher), { 1L }, certificates = certificates)
        val foreign = listOf(
            "/private/var/mobile/Containers/Shared/AppGroup/$EarlierId/$Inside/$Name",
            "/var/mobile/Containers/Data/Application/$EarlierId/Documents/$Name",
            "/var/mobile/Containers/Data/Application/$EarlierId/$Inside/more/$Name",
            "/var/mobile/Containers/Data/Application/backup/$Inside/$Name",
            "/mnt/Containers/Data/Application/$EarlierId/$Inside/$Name",
            "/certificates/$Name", Name, "$Earlier/ca.pem", "$Earlier/",
        )
        foreign.forEach { path ->
            StorageServerDataStore(queries, sources, executor, journal).deleteServer(sources.save(path))
            assertEquals(setOf(today), files, path)
            assertEquals(emptyList(), queries.selectPendingFiles().executeAsList(), path)
        }
    }

    @Test fun onlyAFolderInAContainerMoves() {
        assertEquals("$Today/$Name", pathInMovedAppContainer("$Today/", "/private$Earlier/$Name"))
        assertEquals("$Today/$Name", pathInMovedAppContainer(Today, "$Today/$Name"))
        assertEquals("$Earlier/$Name", pathInMovedAppContainer("/data/certificates", "$Earlier/$Name"))
        val simulator = "/Users/me/Library/Developer/CoreSimulator/Devices/$TodayId/data/Containers/Data/Application"
        assertEquals("$simulator/$TodayId/$Inside/$Name",
            pathInMovedAppContainer("$simulator/$TodayId/$Inside", "$simulator/$EarlierId/$Inside/$Name"))
    }

    private val executor = NaviampStorageExecutor(kotlinx.coroutines.Dispatchers.Default)

    private fun StorageMediaSourceStore.save(certificatePath: String): String = upsertProviderMediaSource(
        ProviderMediaSourceConnection(
            displayName = "Home", baseUrl = "https://fixture.invalid", username = "user", token = "", salt = "",
            tlsSettings = ConnectionTlsSettings(customCertificatePath = certificatePath),
        ),
        "scope", "navidrome",
    ).id

    private fun withCertificates(
        test: suspend SqlDriver.(NaviampStorageQueries, MutableSet<String>, StorageFileJournal, StorageCertificateFiles) -> Unit,
    ) {
        val driver = recoveryTestDriver()
        try {
            val queries = NaviampStorageDatabase(driver).naviampStorageQueries
            val files = mutableSetOf<String>()
            val certificates = StorageCertificateFiles(queries, PassthroughStorageCredentialProtector, StorageCertificateFolder(
                filePath = { "$Today/$it" }, deleteRegularFile = files::remove, hasNoRegularFile = { it !in files },
                currentPath = { pathInMovedAppContainer(Today, it) },
            ), folderAvailable = { it.startsWith("$Today/") })
            val journal = StorageFileJournal(
                queries = queries,
                cachedAudioFileExists = { false }, downloadedAudioFileExists = { false },
                deleteKnownAudioCacheFile = { true }, deleteKnownDownloadFile = { true },
                folderAvailable = { true }, nowEpochMillis = { 1L }, certificates = certificates,
            )
            runBlocking { driver.test(queries, files, journal, certificates) }
        } finally { driver.close() }
    }

    private companion object {
        const val Name = "9B2F1C34-5D6E-4F70-8A91-B2C3D4E5F607"
        const val TodayId = "1B4E28BA-2FA1-41D2-883F-0016D3CCA427"
        const val EarlierId = "7C9E6679-7425-40DE-944B-E07FC1F90AE7"
        const val Inside = "Library/Application Support/Naviamp/certificates"
        const val Today = "/var/mobile/Containers/Data/Application/$TodayId/$Inside"
        const val Earlier = "/var/mobile/Containers/Data/Application/$EarlierId/$Inside"
    }
}
