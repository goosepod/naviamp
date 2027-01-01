package app.naviamp.android

import app.naviamp.domain.cache.AudioByteWriter
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Assume.assumeTrue

class AndroidAudioByteStoreSafetyTest {
    @Test
    fun exactDeletionLeavesUnrelatedAndNestedFilesUntouched() {
        val root = Files.createTempDirectory("naviamp-android-audio-delete").toFile()
        val tracked = root.resolve("0123456789abcdef0123456789abcdef.audio").apply { writeBytes(byteArrayOf(1)) }
        val trackedConverted = root.resolve("fedcba9876543210fedcba9876543210.opus").apply { writeBytes(byteArrayOf(1)) }
        val unrelated = root.resolve("music-library-track.flac").apply { writeBytes(byteArrayOf(2)) }
        val unrelatedConverted = root.resolve("personal-conversion.opus").apply { writeBytes(byteArrayOf(2)) }
        val databasePathThatIsNotAFile = root.resolve("not-a-file").apply { mkdirs() }
        val nested = root.resolve("artist/album/track.flac").apply {
            requireNotNull(parentFile).mkdirs()
            writeBytes(byteArrayOf(3))
        }

        AndroidAudioByteStore(root).deleteAudioBytes(tracked.absolutePath)
        AndroidAudioByteStore(root).deleteAudioBytes(trackedConverted.absolutePath)
        AndroidAudioByteStore(root).deleteAudioBytes(databasePathThatIsNotAFile.absolutePath)

        assertFalse(tracked.exists())
        assertFalse(trackedConverted.exists())
        assertTrue(unrelated.exists())
        assertTrue(unrelatedConverted.exists())
        assertTrue(databasePathThatIsNotAFile.isDirectory)
        assertTrue(nested.exists())
        root.deleteRecursively()
    }

    /** The rule itself has common tests; this checks the answers of a real file system. */
    @Test
    fun aMissingFolderIsAvailableOnlyInTheAppsStorageAndNotBehindABrokenLink() {
        val root = Files.createTempDirectory("naviamp-android-folders")
        val app = Files.createDirectories(root.resolve("app"))
        val card = Files.createDirectories(root.resolve("card"))
        val link = app.resolve("link")
        fun available(folder: Path) = isAndroidFolderAvailable(folder.resolve("track.flac").toFile(), app.toFile())
        try {
            assumeTrue("This system does not allow links", createLink(link, card))
            assertTrue(available(card))
            assertTrue(available(link))
            assertTrue(available(app.resolve("never-created")))

            Files.delete(card)
            assertFalse(available(card))
            assertFalse(available(link))
            assertFalse(available(link.resolve("downloads")))
            assertTrue(available(app.resolve("never-created")))
        } finally {
            Files.deleteIfExists(link)
            root.toFile().deleteRecursively()
        }
    }

    /** A Windows account that may not create symbolic links can still create junctions. */
    private fun createLink(link: Path, target: Path): Boolean =
        runCatching { Files.createSymbolicLink(link, target) }.isSuccess || runCatching {
            ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), target.toString()).start().waitFor() == 0
        }.getOrDefault(false)

    @Test
    fun writesRenameTheValidatedTemporaryFileAndFailuresLeaveNothing(): Unit = runBlocking {
        val root = Files.createTempDirectory("naviamp-android-audio-write").toFile()
        val store = AndroidAudioByteStore(root)
        val name = "0123456789abcdef0123456789abcdef.flac"

        val stored = store.writeAudioBytes("0123456789abcdef0123456789abcdef.part", "failed") { writer: AudioByteWriter ->
            writer.write(byteArrayOf(1, 2, 3), 3)
            name
        }
        assertEquals(store.audioFilePath(name), stored.filePath)
        assertContentEquals(byteArrayOf(1, 2, 3), root.resolve(name).readBytes())
        assertFalse(root.resolve("0123456789abcdef0123456789abcdef.part").exists())

        assertFailsWith<IllegalStateException> {
            store.writeAudioBytes("fedcba9876543210fedcba9876543210.part", "failed") { writer ->
                writer.write(byteArrayOf(4), 1)
                throw IllegalStateException("validation failed")
            }
        }
        assertEquals(listOf(name), root.list()!!.toList())
        root.deleteRecursively()
    }
}
