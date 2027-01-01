package app.naviamp.storage

import app.naviamp.domain.diagnostics.NaviampLog
import app.naviamp.domain.source.AurralCompanion
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json

/** The folder a host copies imported certificates into, with the file effects that are allowed there. */
class StorageCertificateFolder(
    /** The path the host saves for an imported certificate with this file name. */
    val filePath: (fileName: String) -> String,
    /** Deletes one regular file, never through a link, and returns whether it did. */
    val deleteRegularFile: (filePath: String) -> Boolean,
    /** Whether there certainly is no regular file: nothing at all, or a link. False when that cannot be found out. */
    val hasNoRegularFile: (filePath: String) -> Boolean,
    /** Where a file saved under this path is today. Only for a system that moves the app's own folder. */
    val currentPath: (savedPath: String) -> String = { it },
)

/**
 * The path today of a file that was saved in the folder now at [directoryPath], if an update of the app moved the
 * container that both are in: Apple gives it a new random name. Every other path is returned unchanged.
 */
internal fun pathInMovedAppContainer(directoryPath: String, savedPath: String): String {
    val directory = directoryPath.trimEnd('/')
    val today = AppContainer.matchEntire(directory) ?: return savedPath
    val saved = AppContainer.matchEntire(savedPath.substringBeforeLast('/')) ?: return savedPath
    if (today.groupValues.drop(1) != saved.groupValues.drop(1)) return savedPath
    return "$directory/${savedPath.substringAfterLast('/')}"
}

/** What is before the container's random name, and what is inside it. `/var` is a link to `/private/var`. */
private val AppContainer = Regex(
    "(?:/private(?=/var/))?(/.+/Containers/Data/Application/)[0-9A-Fa-f]{8}(?:-[0-9A-Fa-f]{4}){3}-[0-9A-Fa-f]{12}(/.+)",
)

/**
 * Decides which certificate files Naviamp may delete. Saved paths can come from an import or an older version and may
 * name the user's own file, so only a path this installation's import could have produced is ever deleted.
 */
class StorageCertificateFiles(
    private val queries: NaviampStorageQueries,
    private val credentialProtector: StorageCredentialProtector,
    private val folder: StorageCertificateFolder,
    /** Whether the folder a file belongs in can be looked into, so that a file missing there is really gone. */
    private val folderAvailable: (filePath: String) -> Boolean,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** The certificates of a connection form that is still open. */
    @Volatile
    internal var inOpenForm: () -> Set<String> = { emptySet() }

    /** Where the imported certificates of a saved source and its Aurral setup are today. */
    internal fun importedBy(source: Media_source): List<String> =
        (source.certificatePaths() + source.aurralCertificatePaths().orEmpty()).map(folder.currentPath).filter(::isImported)

    /**
     * Deletes the file unless something still uses it. Returns false when that has to be tried again on a later start.
     * Call it in a transaction. From before it looks at the sources until that transaction ends, no other connection
     * can save one that uses the file; a save that waits for it sees the file already gone.
     */
    internal fun settle(recordedPath: String): Boolean {
        val path = folder.currentPath(recordedPath)
        if (!isImported(path)) return true
        queries.takeWriteLock()
        val sources = queries.selectMediaSources().executeAsList()
        val aurralPaths = sources.map { it.aurralCertificatePaths() }
        val fileName = path.takeLast(FileNameLength)
        // The random name is compared, not the path, so that another spelling of the same path counts as well.
        fun isUsedBy(paths: Collection<String>) = paths.any { it.contains(fileName, ignoreCase = true) }
        if (isUsedBy(sources.flatMap { it.certificatePaths() } + aurralPaths.filterNotNull().flatten())) return true
        if (null in aurralPaths || isUsedBy(inOpenForm())) return false
        return isGone(path)
    }

    /** A file the host fails to handle is not known to be gone. Database failures are not caught: they undo the write. */
    private fun isGone(path: String): Boolean = try {
        // The folder is asked last: a drive removed at any point before makes its files look gone.
        (folder.deleteRegularFile(path) || folder.hasNoRegularFile(path)) && folderAvailable(path)
    } catch (failure: Exception) {
        NaviampLog.warn("storage.certificate.settle_failed", throwable = failure)
        false
    }

    /** Whether this installation's import could have produced [path]. */
    internal fun isImported(path: String): Boolean {
        val fileName = path.takeLast(FileNameLength)
        return ImportedFileName.matches(fileName) && folder.currentPath(path) == folder.filePath(fileName)
    }

    private fun Media_source.certificatePaths(): List<String> =
        listOfNotNull(custom_certificate_path, client_certificate_keystore_path)

    /** Null when the Aurral setup cannot be read, so that its certificates are unknown. */
    private fun Media_source.aurralCertificatePaths(): List<String>? {
        val tls = (credentialProtector.readAurralCompanion(aurral_companion ?: return emptyList(), json) ?: return null).tlsSettings
        return listOfNotNull(tls.customCertificatePath, tls.clientCertificateKeyStorePath)
    }
}

/** Null when it cannot be read. */
internal fun StorageCredentialProtector.readAurralCompanion(payload: String, json: Json): AurralCompanion? = try {
    reveal(payload)?.let { json.decodeFromString(AurralCompanion.serializer(), it) }
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}

private const val FileNameLength = 36

/** A random UUID: the hosts write it in lower case, except Apple's in capitals. */
private val ImportedFileName = Regex(
    "[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}|" +
        "[0-9A-F]{8}-[0-9A-F]{4}-4[0-9A-F]{3}-[89AB][0-9A-F]{3}-[0-9A-F]{12}",
)
