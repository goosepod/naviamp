@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package app.naviamp.storage

import app.naviamp.domain.cache.AudioByteStore
import app.naviamp.domain.cache.AudioRangeFile
import app.naviamp.domain.cache.AudioByteWriter
import app.naviamp.domain.cache.StoredAudioBytes
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSFileType
import platform.Foundation.NSFileTypeRegular
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.posix.ENOENT
import platform.posix.S_IFMT
import platform.posix.S_IFREG
import platform.posix.errno
import platform.posix.fclose
import platform.posix.fflush
import platform.posix.fileno
import platform.posix.SEEK_SET
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fseeko
import platform.posix.fsync
import platform.posix.fwrite
import platform.posix.lstat
import platform.posix.rename
import platform.posix.stat

/** Atomic Foundation/POSIX byte effect for Core-owned audio storage behavior. */
class AppleAudioByteStore(
    private val directoryPath: String,
) : AudioByteStore {
    override fun audioFilePath(fileName: String): String = childPath(fileName)

    override suspend fun writeAudioBytes(
        temporaryFileName: String,
        errorMessage: String,
        writeBytes: suspend (AudioByteWriter) -> String,
    ): StoredAudioBytes {
        require('/' !in temporaryFileName) { "Audio file names must not contain path separators." }
        val manager = NSFileManager.defaultManager
        check(manager.createDirectoryAtPath(directoryPath, true, null, null)) {
            "Could not create the audio storage directory."
        }
        val temporaryPath = childPath(temporaryFileName)
        manager.removeItemAtPath(temporaryPath, null)
        check(manager.createFileAtPath(temporaryPath, null, null)) { errorMessage }
        val handle = requireNotNull(fopen(temporaryPath, "wb")) { errorMessage }
        var handleOpen = true
        return try {
            val writer = AudioByteWriter { bytes, count ->
                require(count in 0..bytes.size)
                if (count > 0) {
                    val written = bytes.usePinned { pinned ->
                        fwrite(pinned.addressOf(0), 1.convert(), count.convert(), handle)
                    }
                    check(written.toLong() == count.toLong()) { errorMessage }
                }
            }
            val fileName = writeBytes(writer)
            require('/' !in fileName) { "Audio file names must not contain path separators." }
            check(fflush(handle) == 0) { errorMessage }
            check(fsync(fileno(handle)) == 0) { errorMessage }
            // fclose releases the stream even when it reports an error: never close it twice.
            val closed = fclose(handle)
            handleOpen = false
            check(closed == 0) { errorMessage }
            val targetPath = childPath(fileName)
            if (rename(temporaryPath, targetPath) != 0) throw IllegalStateException(errorMessage)
            StoredAudioBytes(
                filePath = targetPath,
                sizeBytes = requireNotNull(AppleAudioFileSystem.fileSize(targetPath)) { errorMessage },
            )
        } catch (failure: Throwable) {
            if (handleOpen) runCatching { fclose(handle) }
            manager.removeItemAtPath(temporaryPath, null)
            throw failure
        }
    }

    override suspend fun writeAudioRanges(
        temporaryFileName: String,
        errorMessage: String,
        writeRanges: suspend (AudioRangeFile) -> String,
    ): StoredAudioBytes {
        require('/' !in temporaryFileName) { "Audio file names must not contain path separators." }
        val manager = NSFileManager.defaultManager
        check(manager.createDirectoryAtPath(directoryPath, true, null, null)) {
            "Could not create the audio storage directory."
        }
        val temporaryPath = childPath(temporaryFileName)
        manager.removeItemAtPath(temporaryPath, null)
        val handle = requireNotNull(fopen(temporaryPath, "w+b")) { errorMessage }
        var handleOpen = true
        return try {
            val ranges = object : AudioRangeFile {
                override suspend fun write(offset: Long, bytes: ByteArray, count: Int) {
                    require(count in 0..bytes.size)
                    if (count == 0) return
                    check(fseeko(handle, offset, SEEK_SET) == 0) { errorMessage }
                    val written = bytes.usePinned { pinned ->
                        fwrite(pinned.addressOf(0), 1.convert(), count.convert(), handle)
                    }
                    check(written.toLong() == count.toLong()) { errorMessage }
                }

                override suspend fun read(offset: Long, count: Int): ByteArray {
                    if (count <= 0) return ByteArray(0)
                    check(fseeko(handle, offset, SEEK_SET) == 0) { errorMessage }
                    val bytes = ByteArray(count)
                    val read = bytes.usePinned { pinned ->
                        fread(pinned.addressOf(0), 1.convert(), count.convert(), handle)
                    }
                    return bytes.copyOf(read.toInt())
                }
            }
            val fileName = writeRanges(ranges)
            require('/' !in fileName) { "Audio file names must not contain path separators." }
            check(fflush(handle) == 0) { errorMessage }
            check(fsync(fileno(handle)) == 0) { errorMessage }
            // fclose releases the stream even when it reports an error: never close it twice.
            val closed = fclose(handle)
            handleOpen = false
            check(closed == 0) { errorMessage }
            val targetPath = childPath(fileName)
            if (rename(temporaryPath, targetPath) != 0) throw IllegalStateException(errorMessage)
            StoredAudioBytes(
                filePath = targetPath,
                sizeBytes = requireNotNull(AppleAudioFileSystem.fileSize(targetPath)) { errorMessage },
            )
        } catch (failure: Throwable) {
            if (handleOpen) runCatching { fclose(handle) }
            manager.removeItemAtPath(temporaryPath, null)
            throw failure
        }
    }

    override suspend fun readAudioBytes(filePath: String, offset: Long, count: Int): ByteArray {
        if (count <= 0) return ByteArray(0)
        val handle = checkNotNull(fopen(filePath, "rb")) { "Could not open the audio file." }
        try {
            check(fseeko(handle, offset, SEEK_SET) == 0) { "Could not read the audio file." }
            val bytes = ByteArray(count)
            val read = bytes.usePinned { pinned ->
                fread(pinned.addressOf(0), 1.convert(), count.convert(), handle)
            }
            return bytes.copyOf(read.toInt())
        } finally {
            fclose(handle)
        }
    }

    override fun deleteAudioBytes(filePath: String) {
        AppleAudioFileSystem.deleteKnownRegularFile(directoryPath, filePath)
    }

    private fun childPath(fileName: String): String = "${directoryPath.trimEnd('/')}/$fileName"
}

object AppleAudioFileSystem {
    fun isRegularFile(filePath: String): Boolean =
        NSFileManager.defaultManager.attributesOfItemAtPath(filePath, null)
            ?.get(NSFileType) == NSFileTypeRegular

    fun fileSize(filePath: String): Long? =
        (NSFileManager.defaultManager.attributesOfItemAtPath(filePath, null)
            ?.get(NSFileSize) as? NSNumber)?.longLongValue

    fun deleteKnownRegularFile(directoryPath: String, filePath: String): Boolean {
        val resolvedPath = resolveStoredFilePath(directoryPath, filePath)
        if (!isKnownStoredAudioFilePath(directoryPath, resolvedPath)) return false
        if (!NSFileManager.defaultManager.fileExistsAtPath(resolvedPath)) return true
        return deleteRegularFile(resolvedPath)
    }

    /** A link is no regular file, so it is left alone. */
    fun deleteRegularFile(filePath: String): Boolean =
        isRegularFile(filePath) && NSFileManager.defaultManager.removeItemAtPath(filePath, null)

    /** Whether there certainly is no regular file: nothing at all, or a link. False when that cannot be found out. */
    fun hasNoRegularFile(filePath: String): Boolean = memScoped {
        val info = alloc<stat>()
        if (lstat(filePath, info.ptr) == 0) (info.st_mode.toInt() and S_IFMT) != S_IFREG else errno == ENOENT
    }

    /** Apple may relocate an app's data container during an update, invalidating persisted absolute paths. */
    fun resolveStoredFilePath(directoryPath: String, filePath: String): String =
        resolveStoredAudioFilePath(directoryPath, filePath)

    fun isStoredRegularFile(directoryPath: String, filePath: String): Boolean =
        isRegularFile(resolveStoredFilePath(directoryPath, filePath))

}

/** The folder at [path] that the iOS import copies certificates into. */
fun appleStorageCertificateFolder(path: String): StorageCertificateFolder = StorageCertificateFolder(
    filePath = { fileName -> "$path/$fileName" },
    deleteRegularFile = AppleAudioFileSystem::deleteRegularFile,
    hasNoRegularFile = AppleAudioFileSystem::hasNoRegularFile,
    currentPath = { savedPath -> pathInMovedAppContainer(path, savedPath) },
)

/** Foundation file-URL and filesystem effects consumed by shared storage/playback assembly. */
fun appleStorageAudioDirectory(path: String): StorageAudioDirectory = StorageAudioDirectory(
    path = path,
    byteStore = AppleAudioByteStore(path),
    regularFileExists = AppleAudioFileSystem::isRegularFile,
    deleteFile = { AppleAudioFileSystem.deleteKnownRegularFile(path, it) },
    fileUri = { NSURL.fileURLWithPath(it).absoluteString ?: "file://$it" },
)
