package app.naviamp.android

import app.naviamp.domain.cache.AudioByteStore
import app.naviamp.domain.cache.AudioRangeFile
import app.naviamp.domain.cache.AudioByteStoreService
import app.naviamp.domain.cache.AudioByteWriter
import app.naviamp.domain.cache.StoredAudioBytes
import app.naviamp.domain.cache.isNaviampOwnedAudioFileName
import app.naviamp.domain.network.SharedHttpClient
import app.naviamp.storage.isStorageFolderAvailable
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

internal class AndroidAudioFileServices(
    initialAudioCacheDirectory: File,
    initialDownloadDirectory: File,
    httpClient: SharedHttpClient,
) {
    var audioCacheDirectory: File = initialAudioCacheDirectory
        private set
    var downloadDirectory: File = initialDownloadDirectory
        private set

    private val audioCacheByteStore = AndroidMutableAudioByteStore(audioCacheDirectory)
    private val downloadAudioByteStore = AndroidMutableAudioByteStore(downloadDirectory)

    val audioCacheByteStoreService = AudioByteStoreService(
        store = audioCacheByteStore,
        httpClient = httpClient,
    )
    val downloadAudioByteStoreService = AudioByteStoreService(
        store = downloadAudioByteStore,
        httpClient = httpClient,
    )

    fun updateDownloadDirectory(directory: File) {
        directory.mkdirs()
        downloadDirectory = directory
        downloadAudioByteStore.updateDirectory(directory)
    }

    fun updateAudioCacheDirectory(directory: File) {
        directory.mkdirs()
        audioCacheDirectory = directory
        audioCacheByteStore.updateDirectory(directory)
    }

    fun deleteKnownAudioCacheFile(filePath: String): Boolean = deleteKnownAndroidAudioFile(audioCacheDirectory, filePath)

    fun deleteKnownDownloadFile(filePath: String): Boolean = deleteKnownAndroidAudioFile(downloadDirectory, filePath)

    /** For a file the shared file journal recorded and whose name it checked. A link is left alone. */
    fun deleteRegularFile(filePath: String): Boolean = runCatching {
        val file = File(filePath)
        Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS) && file.delete()
    }.getOrDefault(false)

    /** Whether there certainly is no regular file: nothing at all, or a link. False when that cannot be found out. */
    fun hasNoRegularFile(filePath: String): Boolean {
        val path = File(filePath).toPath()
        return Files.notExists(path, LinkOption.NOFOLLOW_LINKS) ||
            (Files.exists(path, LinkOption.NOFOLLOW_LINKS) && !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
    }
}

/** Returns true when the recorded path holds no audio file to delete. */
private fun deleteKnownAndroidAudioFile(directory: File, filePath: String): Boolean = runCatching {
    val root = directory.canonicalFile
    val file = File(filePath).absoluteFile
    if (file.parentFile?.canonicalFile != root || !isNaviampOwnedAudioFileName(file.name)) return@runCatching false
    // Resolve only the parent. Resolving the tracked leaf could delete another file in this directory.
    val path = root.resolve(file.name).toPath()
    Files.isSymbolicLink(path) || Files.notExists(path, LinkOption.NOFOLLOW_LINKS) ||
        (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && Files.deleteIfExists(path))
}.getOrDefault(false)

/** The file facts for the shared rule. [appStorage] is the folder that Android gives the app. */
internal fun isAndroidFolderAvailable(file: File, appStorage: File): Boolean = isStorageFolderAvailable(
    foldersUpwards = generateSequence(file.toPath().toAbsolutePath().normalize().parent, Path::getParent),
    appStorage = appStorage.toPath().toAbsolutePath().normalize(),
    isDirectory = { Files.isDirectory(it) },
    isNothing = { Files.notExists(it, LinkOption.NOFOLLOW_LINKS) },
)

internal class AndroidAudioByteStore(
    private val directory: File,
) : AudioByteStore {
    override fun audioFilePath(fileName: String): String = File(directory, fileName).absolutePath

    override suspend fun writeAudioBytes(
        temporaryFileName: String,
        errorMessage: String,
        writeBytes: suspend (AudioByteWriter) -> String,
    ): StoredAudioBytes {
        directory.mkdirs()
        val temp = File(directory, temporaryFileName)
        return try {
            val fileName = temp.outputStream().use { output ->
                val writer = AudioByteWriter { bytes, count -> output.write(bytes, 0, count) }
                writeBytes(writer).also {
                    output.flush()
                    output.fd.sync()
                }
            }
            val target = File(directory, fileName)
            require(target.parentFile == temp.parentFile) { errorMessage }
            moveAudioFile(temp, target)
            StoredAudioBytes(
                filePath = target.absolutePath,
                sizeBytes = target.length(),
            )
        } catch (exception: Exception) {
            temp.delete()
            throw exception
        }
    }

    override suspend fun writeAudioRanges(
        temporaryFileName: String,
        errorMessage: String,
        writeRanges: suspend (AudioRangeFile) -> String,
    ): StoredAudioBytes {
        directory.mkdirs()
        val temp = File(directory, temporaryFileName)
        return try {
            val fileName = java.io.RandomAccessFile(temp, "rw").use { file ->
                file.setLength(0)
                val ranges = object : AudioRangeFile {
                    override suspend fun write(offset: Long, bytes: ByteArray, count: Int) {
                        file.seek(offset)
                        file.write(bytes, 0, count)
                    }

                    override suspend fun read(offset: Long, count: Int): ByteArray {
                        val bytes = ByteArray(count)
                        var filled = 0
                        file.seek(offset)
                        while (filled < count) {
                            val read = file.read(bytes, filled, count - filled)
                            if (read < 0) break
                            filled += read
                        }
                        return bytes.copyOf(filled)
                    }
                }
                writeRanges(ranges).also { file.fd.sync() }
            }
            val target = File(directory, fileName)
            require(target.parentFile == temp.parentFile) { errorMessage }
            moveAudioFile(temp, target)
            StoredAudioBytes(
                filePath = target.absolutePath,
                sizeBytes = target.length(),
            )
        } catch (exception: Exception) {
            temp.delete()
            throw exception
        }
    }

    override suspend fun readAudioBytes(filePath: String, offset: Long, count: Int): ByteArray =
        java.io.RandomAccessFile(filePath, "r").use { file ->
            val bytes = ByteArray(count)
            var filled = 0
            file.seek(offset)
            while (filled < count) {
                val read = file.read(bytes, filled, count - filled)
                if (read < 0) break
                filled += read
            }
            bytes.copyOf(filled)
        }

    override fun deleteAudioBytes(filePath: String) {
        deleteKnownAndroidAudioFile(directory, filePath)
    }
}

internal class AndroidMutableAudioByteStore(initialDirectory: File) : AudioByteStore {
    @Volatile
    private var store = AndroidAudioByteStore(initialDirectory)

    fun updateDirectory(directory: File) {
        store = AndroidAudioByteStore(directory)
    }

    override fun snapshotForWrite(): AudioByteStore = store

    override fun audioFilePath(fileName: String): String = store.audioFilePath(fileName)

    override suspend fun writeAudioBytes(
        temporaryFileName: String,
        errorMessage: String,
        writeBytes: suspend (AudioByteWriter) -> String,
    ): StoredAudioBytes = store.writeAudioBytes(temporaryFileName, errorMessage, writeBytes)

    override suspend fun writeAudioRanges(
        temporaryFileName: String,
        errorMessage: String,
        writeRanges: suspend (AudioRangeFile) -> String,
    ): StoredAudioBytes = store.writeAudioRanges(temporaryFileName, errorMessage, writeRanges)

    override suspend fun readAudioBytes(filePath: String, offset: Long, count: Int): ByteArray =
        store.readAudioBytes(filePath, offset, count)

    override fun deleteAudioBytes(filePath: String) = store.deleteAudioBytes(filePath)
}

private fun moveAudioFile(temp: File, target: File) {
    if (!temp.renameTo(target)) {
        temp.copyTo(target, overwrite = true)
        temp.delete()
    }
}
