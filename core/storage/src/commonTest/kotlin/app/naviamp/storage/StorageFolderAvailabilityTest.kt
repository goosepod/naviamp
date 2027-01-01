package app.naviamp.storage

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class StorageFolderAvailabilityTest {
    private val disk = FakeDisk()

    @Test fun aFolderThatExistsIsAvailableWhereverItIs() {
        disk.directories += listOf("/data/downloads", "/drive", "/drive/music")

        assertTrue(disk.isAvailable("/data/downloads"))
        assertTrue(disk.isAvailable("/drive/music"))
    }

    @Test fun aMissingFolderInTheAppsOwnStorageWasNeverCreated() {
        assertTrue(disk.isAvailable("/data/downloads"))
        assertTrue(disk.isAvailable("/data/one/two"))
    }

    @Test fun aMissingFolderElsewhereMayBeOnADriveThatIsAway() {
        assertFalse(disk.isAvailable("/drive/music"))
        // Only the name starts like the app's folder.
        assertFalse(disk.isAvailable("/data-of-another-app/music"))
        assertFalse(disk.isAvailable(null))
    }

    @Test fun aLinkCountsAsTheFolderItLeadsTo() {
        disk.directories += "/drive"
        disk.links["/data/link"] = "/drive"

        assertTrue(disk.isAvailable("/data/link"))
        assertTrue(disk.isAvailable("/data/link/never-created"))
    }

    @Test fun aFolderAtOrBelowABrokenLinkWasNotNeverCreated() {
        disk.links["/data/link"] = "/drive"

        assertFalse(disk.isAvailable("/data/link"))
        assertFalse(disk.isAvailable("/data/link/downloads"))
        assertFalse(disk.isAvailable("/data/link/one/two"))
        assertTrue(disk.isAvailable("/data/downloads"))
    }

    @Test fun whatCannotBeReadOrIsAFileIsNotAvailable() {
        disk.unreadable += "/data/locked"
        disk.others += "/data/file"

        assertFalse(disk.isAvailable("/data/locked/downloads"))
        assertFalse(disk.isAvailable("/data/file/downloads"))
        assertFalse(disk.isAvailable("/data/file"))
    }

    @Test fun aRecordedFileWaitsForItsOwnDriveAndOnlyAGeneratedNameIsDeletedThere() = withJournal {
        val kept = "/drive/00000000000000000000000000000001.flac"
        val foreign = "/drive/Holiday recording.flac"
        val neverCreated = "/data/downloads/00000000000000000000000000000002.flac"
        disk.directories += "/earlier"
        val gone = "/earlier/00000000000000000000000000000003.flac"

        assertEquals(listOf(kept), settle(kept, neverCreated, gone))

        disk.directories += "/drive"
        disk.files += listOf(kept, foreign)
        assertEquals(listOf(foreign), settle(foreign))
        assertEquals(setOf(foreign), disk.files)
    }

    @Test fun recordedFilesBehindABrokenLinkStayRecorded() = withJournal {
        disk.links["/data/link"] = "/drive"
        val inLink = "/data/link/00000000000000000000000000000001.flac"
        val belowLink = "/data/link/downloads/00000000000000000000000000000002.flac"
        val neverCreated = "/data/downloads/00000000000000000000000000000003.flac"

        assertEquals(listOf(inLink, belowLink), settle(inLink, belowLink, neverCreated))
    }

    @Test fun aCertificateBehindABrokenLinkStaysRecordedUntilTheLinkWorksAgain() = withJournal {
        disk.links["/data/certificates"] = "/drive"
        val certificate = "/data/certificates/0f8fad5b-d9cb-469f-a165-70867728950e"

        assertEquals(listOf(certificate), settle(certificate, kind = CertificateStoreKind))

        disk.directories += "/drive"
        disk.files += certificate
        assertEquals(emptyList(), settle())
        assertEquals(emptySet(), disk.files)
    }

    private fun withJournal(test: Journal.() -> Unit) {
        val driver = recoveryTestDriver()
        try {
            Journal(disk, NaviampStorageDatabase(driver).naviampStorageQueries).test()
        } finally {
            driver.close()
        }
    }
}

/** A journal whose hosts' file effects are those of a [FakeDisk]. */
private class Journal(private val disk: FakeDisk, private val queries: NaviampStorageQueries) {
    /** Records [paths] as an earlier start did and returns what is still recorded after the next one. */
    fun settle(vararg paths: String, kind: String = DownloadStoreKind): List<String> {
        paths.forEach { queries.insertPendingFile(it, kind, 1L) }
        val available = { path: String -> disk.isAvailable(path.substringBeforeLast('/')) }
        val certificates = StorageCertificateFiles(
            queries, PassthroughStorageCredentialProtector,
            StorageCertificateFolder({ "/data/certificates/$it" }, disk.files::remove, { it !in disk.files }), available,
        )
        val journal = StorageFileJournal(
            queries = queries,
            cachedAudioFileExists = disk.files::contains,
            downloadedAudioFileExists = disk.files::contains,
            deleteKnownAudioCacheFile = { false },
            deleteKnownDownloadFile = { false },
            folderAvailable = available,
            nowEpochMillis = { 1L },
            deleteAudioFileInAnyFolder = disk.files::remove,
            certificates = certificates,
        )
        runBlocking { journal.settleAll(NaviampStorageExecutor(kotlinx.coroutines.Dispatchers.Default)) }
        return queries.selectPendingFiles().executeAsList().map { it.file_path }
    }
}

/** Has the app's own folder `/data`. */
private class FakeDisk {
    val directories = mutableSetOf("/", "/data")
    /** From where to where. */
    val links = mutableMapOf<String, String>()
    val others = mutableSetOf<String>()
    val unreadable = mutableSetOf<String>()
    val files = mutableSetOf<String>()

    fun isAvailable(folder: String?): Boolean = isStorageFolderAvailable(
        foldersUpwards = generateSequence(folder) { path -> if (path == "/") null else path.substringBeforeLast('/').ifEmpty { "/" } },
        appStorage = "/data",
        isDirectory = { resolved(it) in directories },
        isNothing = { path -> listOf(directories, links.keys, others, unreadable).none { path in it || resolved(path) in it } },
    )

    /** Follows a link on the way. */
    private fun resolved(path: String): String =
        links.entries.firstOrNull { (from, _) -> path == from || path.startsWith("$from/") }?.let { (from, to) -> to + path.removePrefix(from) } ?: path
}
