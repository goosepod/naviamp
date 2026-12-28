package app.naviamp.desktop.security

import app.naviamp.storage.StorageCredentialServiceException
import app.naviamp.storage.StorageCredentialServiceFailure
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LinuxSecretServiceValueStoreTest {
    private val existingKey = ByteArray(32) { it.toByte() }

    @Test
    fun missingSessionBusReportsUnavailableAndRecoversTheSameKey() {
        val tool = FakeSecretTool(key = existingKey.encoded()).apply { busAvailable = false }

        assertFailure(StorageCredentialServiceFailure.Unavailable, tool)
        assertEquals(listOf("search"), tool.commands)
        assertEquals(existingKey.encoded(), tool.key)

        tool.busAvailable = true
        assertContentEquals(existingKey, loadOrCreateDesktopCredentialKey(LinuxSecretServiceValueStore(tool)).encoded)
    }

    @Test
    fun dismissedUnlockPromptNeverReplacesTheKey() {
        // The user dismisses the prompt for reading, but would accept one for storing.
        val tool = FakeSecretTool(key = existingKey.encoded(), locked = true, acceptPrompts = listOf(false, true))

        assertFailure(StorageCredentialServiceFailure.Locked, tool)
        assertEquals(listOf("search", "lookup"), tool.commands)
        assertEquals(existingKey.encoded(), tool.key)

        assertContentEquals(existingKey, loadOrCreateDesktopCredentialKey(LinuxSecretServiceValueStore(tool)).encoded)
    }

    @Test
    fun lockedKeyringThatHidesItsItemsKeepsTheKeyOnceUnlocked() {
        val tool = FakeSecretTool(
            key = existingKey.encoded(), locked = true, hidesLockedItems = true, acceptPrompts = listOf(true),
        )

        assertContentEquals(existingKey, loadOrCreateDesktopCredentialKey(LinuxSecretServiceValueStore(tool)).encoded)
        assertEquals(existingKey.encoded(), tool.key)
    }

    @Test
    fun lockedKeyringThatHidesItsItemsIsReportedWhenThePromptIsDismissed() {
        val tool = FakeSecretTool(
            key = existingKey.encoded(), locked = true, hidesLockedItems = true, acceptPrompts = listOf(false),
        )

        assertFailure(StorageCredentialServiceFailure.Locked, tool)
        assertEquals(existingKey.encoded(), tool.key)
    }

    @Test
    fun firstRunCreatesOneKeyAndLeavesNoCheckItem() {
        val tool = FakeSecretTool()

        val created = loadOrCreateDesktopCredentialKey(LinuxSecretServiceValueStore(tool)).encoded

        assertEquals(created.encoded(), tool.key)
        assertFalse(tool.checkItemStored)
        assertContentEquals(created, loadOrCreateDesktopCredentialKey(LinuxSecretServiceValueStore(tool)).encoded)
    }

    @Test
    fun serviceThatStopsAnsweringIsReported() {
        assertFailure(StorageCredentialServiceFailure.Unavailable) { _, _, _ -> throw CredentialCommandTimeoutException() }

        // The service answered, so a lookup that never returns is an unlock prompt nobody answered.
        val tool = FakeSecretTool(key = existingKey.encoded(), locked = true)
        assertFailure(StorageCredentialServiceFailure.Locked) { arguments, input, timeoutMillis ->
            if (arguments.first() == "lookup") throw CredentialCommandTimeoutException()
            tool(arguments, input, timeoutMillis)
        }
        assertEquals(existingKey.encoded(), tool.key)
    }

    @Test
    fun everyCommandIsBoundedAndTheOneThatNeverPromptsIsShort() {
        val timeouts = mutableMapOf<String, Long>()
        val tool = FakeSecretTool()

        loadOrCreateDesktopCredentialKey(
            LinuxSecretServiceValueStore { arguments, input, timeoutMillis ->
                timeouts[arguments.first()] = timeoutMillis
                tool(arguments, input, timeoutMillis)
            },
        )

        assertEquals(setOf("search", "lookup", "store", "clear"), timeouts.keys)
        assertTrue(timeouts.values.all { it in 1..120_000 })
        assertTrue(timeouts.getValue("search") <= 20_000)
    }

    @Test
    fun failureMessagesNeverContainTheKey() {
        val tool = FakeSecretTool(key = existingKey.encoded())

        val failure = assertFailsWith<StorageCredentialServiceException> {
            LinuxSecretServiceValueStore { arguments, input, timeoutMillis ->
                if (arguments.first() == "lookup") CredentialCommandResult(1, "", "secret-tool: lost connection")
                else tool(arguments, input, timeoutMillis)
            }.read()
        }

        assertFalse(failure.stackTraceToString().contains(existingKey.encoded()))
    }

    @Test
    fun aStoredKeyThatCannotBeDecodedIsLeftInTheKeyring() {
        listOf("not base64!", ByteArray(8).encoded(), "", " \n").forEach { damaged ->
            val tool = FakeSecretTool(key = damaged)

            assertFailure(StorageCredentialServiceFailure.InvalidKey, tool)
            assertEquals(damaged, tool.key)
        }
    }

    @Test
    fun missingToolIsReportedAsUnavailable() {
        assertFailure(StorageCredentialServiceFailure.Unavailable) { arguments, input, timeoutMillis ->
            runCredentialProcess(listOf("naviamp-test-no-such-tool") + arguments, input, timeoutMillis)
        }
    }

    @Test
    fun hangingProcessIsStoppedAtItsLimit() {
        val hanging = if (System.getProperty("os.name").lowercase().contains("win")) {
            listOf("ping", "-n", "60", "127.0.0.1")
        } else {
            listOf("sleep", "60")
        }
        val started = System.nanoTime()

        assertFailsWith<CredentialCommandTimeoutException> { runCredentialProcess(hanging, null, 200) }

        assertTrue((System.nanoTime() - started) / 1_000_000 < 20_000)
    }

    @Test
    fun revealReportsAnUnreachableKeyInsteadOfAnUnreadableValue() {
        var failure: StorageCredentialServiceException? = null
        val protector = DesktopCredentialProtector {
            failure?.let { throw it }
            loadOrCreateDesktopCredentialKey(LinuxSecretServiceValueStore(FakeSecretTool(key = existingKey.encoded())))
        }
        val stored = assertNotNull(protector.protect("secret-token"))

        failure = StorageCredentialServiceException(StorageCredentialServiceFailure.Unavailable, "test")
        assertFailsWith<StorageCredentialServiceException> { protector.reveal(stored) }

        failure = null
        assertEquals("secret-token", protector.reveal(stored))
    }

    private fun assertFailure(reason: StorageCredentialServiceFailure, tool: SecretToolRunner) = assertEquals(
        reason,
        assertFailsWith<StorageCredentialServiceException> {
            loadOrCreateDesktopCredentialKey(LinuxSecretServiceValueStore(tool))
        }.reason,
    )

    private fun ByteArray.encoded(): String = Base64.getEncoder().encodeToString(this)
}

/** Exit codes and output as observed from libsecret's secret-tool against a real keyring. */
private class FakeSecretTool(
    var key: String? = null,
    private var locked: Boolean = false,
    private val hidesLockedItems: Boolean = false,
    acceptPrompts: List<Boolean> = emptyList(),
) : SecretToolRunner {
    var busAvailable = true
    var checkItemStored = false
    val commands = mutableListOf<String>()
    private val prompts = ArrayDeque(acceptPrompts)

    override fun invoke(arguments: List<String>, input: String?, timeoutMillis: Long): CredentialCommandResult {
        commands += arguments.first()
        if (!busAvailable) return result(1, error = "secret-tool: Could not connect: No such file or directory")
        val isKey = arguments.last() == "credential-key"
        val visible = isKey && key != null && !(locked && hidesLockedItems)
        return when (arguments.first()) {
            "search" -> result(
                0,
                output = if (visible) "[/1]\nlabel = Naviamp credentials" + (if (locked) "" else "\nsecret = $key") else "",
                error = if (visible) "attribute.application = app.naviamp" else "",
            )
            // A dismissed prompt is reported exactly like a missing item.
            "lookup" -> if (visible && unlock()) result(0, output = key.orEmpty()) else result(1)
            "store" -> if (!unlock()) {
                result(1, error = "secret-tool: Cannot create an item in a locked collection")
            } else {
                if (isKey) key = input else checkItemStored = true
                result(0)
            }
            "clear" -> result(0).also { checkItemStored = false }
            else -> error("Unexpected command ${arguments.first()}")
        }
    }

    private fun unlock(): Boolean {
        if (locked) locked = !(prompts.removeFirstOrNull() ?: false)
        return !locked
    }

    private fun result(exitCode: Int, output: String = "", error: String = "") =
        CredentialCommandResult(exitCode, output, error)
}
