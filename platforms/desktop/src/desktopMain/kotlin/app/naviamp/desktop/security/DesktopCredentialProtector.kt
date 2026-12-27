package app.naviamp.desktop.security

import app.naviamp.storage.StorageCredentialKeyStore
import app.naviamp.storage.StorageCredentialProtector
import app.naviamp.storage.StorageCredentialServiceException
import app.naviamp.storage.StorageCredentialServiceFailure
import app.naviamp.storage.loadOrCreateStorageCredentialKey
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class DesktopCredentialProtector(
    private val key: () -> SecretKey = ::loadOrCreateDesktopCredentialKey,
) : StorageCredentialProtector {
    override fun protect(value: String?): String? {
        value ?: return null
        if (value.isEmpty() || isProtected(value)) return value
        val cipher = Cipher.getInstance(CipherTransformation).apply {
            init(Cipher.ENCRYPT_MODE, key())
            updateAAD(CredentialAad)
        }
        val encrypted = cipher.doFinal(value.encodeToByteArray())
        return CredentialPrefix + Base64.getEncoder().encodeToString(cipher.iv + encrypted)
    }

    override fun reveal(value: String?): String? {
        value ?: return null
        if (!isProtected(value)) return value
        return runCatching {
            val payload = Base64.getDecoder().decode(value.removePrefix(CredentialPrefix))
            require(payload.size > GcmIvBytes)
            val cipher = Cipher.getInstance(CipherTransformation).apply {
                init(
                    Cipher.DECRYPT_MODE,
                    key(),
                    GCMParameterSpec(GcmTagBits, payload.copyOfRange(0, GcmIvBytes)),
                )
                updateAAD(CredentialAad)
            }
            cipher.doFinal(payload.copyOfRange(GcmIvBytes, payload.size)).decodeToString()
        }.getOrElse { failure ->
            // An unreachable key says nothing about this value; null would mean "cannot be decrypted".
            if (failure is StorageCredentialServiceException) throw failure
            null
        }
    }

    override fun isProtected(value: String?): Boolean =
        value?.startsWith(CredentialPrefix) == true
}

private val DesktopCredentialKey: SecretKey by lazy {
    loadOrCreateDesktopCredentialKey(desktopSecureValueStore())
}

internal fun loadOrCreateDesktopCredentialKey(store: StorageCredentialKeyStore): SecretKey = SecretKeySpec(
    loadOrCreateStorageCredentialKey(
        store = store,
        decode = { stored ->
            runCatching { Base64.getDecoder().decode(stored.trim()) }.getOrNull()?.takeIf { it.size == CredentialKeyBytes }
        },
        generate = { ByteArray(CredentialKeyBytes).also(SecureRandom()::nextBytes) },
        encode = Base64.getEncoder()::encodeToString,
    ),
    "AES",
)

/**
 * The blocking key load Core runs before opening stored connections, or null where the secure store
 * is part of the operating system. Linux's Secret Service is a separate session service that can be
 * missing, stopped, or waiting on an unlock prompt.
 */
fun desktopCredentialStartupPreparation(): (() -> Unit)? =
    if (System.getProperty("os.name").lowercase().contains("linux")) {
        { DesktopCredentialKey }
    } else {
        null
    }

private fun loadOrCreateDesktopCredentialKey(): SecretKey = DesktopCredentialKey

private fun desktopSecureValueStore(): StorageCredentialKeyStore {
    val os = System.getProperty("os.name").lowercase()
    return when {
        os.contains("mac") || os.contains("darwin") -> MacOsKeychainValueStore
        os.contains("win") -> WindowsDpapiValueStore(defaultWindowsCredentialKeyPath())
        os.contains("linux") -> LinuxSecretServiceValueStore()
        else -> error("Secure credential storage is not supported on ${System.getProperty("os.name")}.")
    }
}

private object MacOsKeychainValueStore : StorageCredentialKeyStore {
    override fun read(): String? = runCredentialCommand(
        listOf(
            "security",
            "find-generic-password",
            "-s",
            CredentialService,
            "-a",
            CredentialAccount,
            "-w",
        ),
        allowMissing = true,
    )

    override fun write(value: String) {
        runCredentialCommand(
            listOf(
                "security",
                "add-generic-password",
                "-U",
                "-s",
                CredentialService,
                "-a",
                CredentialAccount,
                "-w",
                value,
            ),
        )
    }
}

/** Runs one secret-tool command; throws when it cannot start or does not answer in time. */
internal typealias SecretToolRunner = (arguments: List<String>, input: String?, timeoutMillis: Long) -> CredentialCommandResult

/**
 * Secret Service through secret-tool. `lookup` exits with 1 and prints nothing both when no key
 * exists and when the user dismissed the unlock prompt, so `search`, which never prompts, first
 * establishes that the service answers and whether it holds a key.
 */
internal class LinuxSecretServiceValueStore(
    private val run: SecretToolRunner = { arguments, input, timeoutMillis ->
        runCredentialProcess(listOf("secret-tool") + arguments, input, timeoutMillis)
    },
) : StorageCredentialKeyStore {
    override fun read(): String? {
        val search = secretTool(listOf("search") + KeyAttributes, timeoutMillis = SearchTimeoutMillis)
        if (search.exitCode != 0) throw unavailable()
        // Search output can contain the key itself, so only its item headers are examined.
        val keyExists = search.output.lineSequence().any { it.startsWith("[") }
        val lookup = secretTool(
            listOf("lookup") + KeyAttributes,
            timeoutFailure = if (keyExists) StorageCredentialServiceFailure.Locked else StorageCredentialServiceFailure.Unavailable,
        )
        // Success means the item was read, so an empty value is a damaged key, not a locked one.
        if (lookup.exitCode == 0) return lookup.output
        if (lookup.errorOutput.lineSequence().any { it.startsWith("secret-tool:") }) throw unavailable()
        if (keyExists) throw locked()
        return null
    }

    /** Storing any item makes the service create or unlock its keyring; the key is not involved. */
    override fun prepareToCreate(): Boolean {
        store("Naviamp keyring check", CheckAttributes, "check")
        runCatching { secretTool(listOf("clear") + CheckAttributes) }
        return true
    }

    override fun write(value: String) = store("Naviamp credentials", KeyAttributes, value)

    private fun store(label: String, attributes: List<String>, value: String) {
        val result = secretTool(
            listOf("store", "--label=$label") + attributes,
            input = value,
            timeoutFailure = StorageCredentialServiceFailure.Locked,
        )
        if (result.exitCode != 0) throw locked()
    }

    private fun secretTool(
        arguments: List<String>,
        input: String? = null,
        timeoutMillis: Long = TimeUnit.SECONDS.toMillis(CredentialCommandTimeoutSeconds),
        timeoutFailure: StorageCredentialServiceFailure = StorageCredentialServiceFailure.Unavailable,
    ): CredentialCommandResult = try {
        run(arguments, input, timeoutMillis)
    } catch (failure: CredentialCommandTimeoutException) {
        throw StorageCredentialServiceException(timeoutFailure, "Secret Service did not respond.", failure)
    } catch (failure: IllegalStateException) {
        throw unavailable(failure)
    } catch (failure: IOException) {
        throw unavailable(failure)
    }

    private fun unavailable(cause: Throwable? = null) = StorageCredentialServiceException(
        StorageCredentialServiceFailure.Unavailable, "Secret Service is unavailable.", cause,
    )

    private fun locked() = StorageCredentialServiceException(
        StorageCredentialServiceFailure.Locked, "The Secret Service keyring is locked.",
    )

    private companion object {
        val KeyAttributes = listOf("application", "app.naviamp", "purpose", "credential-key")
        val CheckAttributes = listOf("application", "app.naviamp", "purpose", "keyring-check")

        /** Search never waits on the user, only on the service starting. */
        val SearchTimeoutMillis = TimeUnit.SECONDS.toMillis(20)
    }
}

internal class WindowsDpapiValueStore(
    private val path: Path,
) : StorageCredentialKeyStore {
    override fun read(): String? {
        if (!Files.isRegularFile(path)) return null
        return runCredentialCommand(
            listOf(
                "powershell.exe",
                "-NoProfile",
                "-NonInteractive",
                "-Command",
                "\$ErrorActionPreference='Stop';Add-Type -AssemblyName System.Security;" +
                    "[Convert]::ToBase64String([Security.Cryptography.ProtectedData]::Unprotect(" +
                    "[Convert]::FromBase64String([Console]::In.ReadToEnd()),\$null," +
                    "[Security.Cryptography.DataProtectionScope]::CurrentUser))",
            ),
            input = Base64.getEncoder().encodeToString(Files.readAllBytes(path)),
        )
    }

    override fun write(value: String) {
        val protected = requireNotNull(
            runCredentialCommand(
                listOf(
                    "powershell.exe",
                    "-NoProfile",
                    "-NonInteractive",
                    "-Command",
                    "\$ErrorActionPreference='Stop';Add-Type -AssemblyName System.Security;" +
                        "\$plain=[Convert]::FromBase64String([Console]::In.ReadToEnd());" +
                        "\$protected=[Security.Cryptography.ProtectedData]::Protect(" +
                        "\$plain,\$null,[Security.Cryptography.DataProtectionScope]::CurrentUser);" +
                        "[Convert]::ToBase64String(\$protected)",
                ),
                input = value,
            ),
        )
        // Keep file IO in this process: a DPAPI helper can have a different MSIX filesystem view.
        val bytes = Base64.getDecoder().decode(protected)
        Files.createDirectories(path.parent)
        Files.write(path, bytes)
    }
}

private fun runCredentialCommand(
    command: List<String>,
    input: String? = null,
    allowMissing: Boolean = false,
): String? {
    val result = runCredentialProcess(command, input, TimeUnit.SECONDS.toMillis(CredentialCommandTimeoutSeconds))
    if (result.exitCode == 0) return result.output.takeIf { it.isNotEmpty() }
    if (allowMissing) return null
    throw IllegalStateException(
        "Secure credential service failed with exit code ${result.exitCode}" +
            result.errorOutput.takeIf { it.isNotEmpty() }?.let { ": $it" }.orEmpty(),
    )
}

internal class CredentialCommandResult(val exitCode: Int, val output: String, val errorOutput: String)

internal class CredentialCommandTimeoutException : IllegalStateException("Secure credential service did not respond.")

internal fun runCredentialProcess(command: List<String>, input: String?, timeoutMillis: Long): CredentialCommandResult {
    val process = runCatching {
        ProcessBuilder(command).start()
    }.getOrElse { error ->
        throw IllegalStateException("Secure credential service is unavailable.", error)
    }
    if (input != null) {
        process.outputStream.bufferedWriter().use { writer -> writer.write(input) }
    } else {
        process.outputStream.close()
    }
    // A keyring unlock prompt waits on the user, and a broken secret agent may never answer.
    // Bound the native call so callers get a failure they can report and retry.
    if (!process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS)) {
        process.destroyForcibly()
        throw CredentialCommandTimeoutException()
    }
    val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
    val errorOutput = process.errorStream.bufferedReader().use { it.readText() }.trim()
    return CredentialCommandResult(process.exitValue(), output, errorOutput)
}

private fun defaultWindowsCredentialKeyPath(): Path {
    val home = Path.of(System.getProperty("user.home"))
    return Path.of(System.getenv("APPDATA") ?: home.resolve("AppData/Roaming").toString())
        .resolve("Naviamp")
        .resolve("credential-key.dpapi")
}

private const val CredentialCommandTimeoutSeconds = 120L
private const val CredentialService = "app.naviamp.credentials.v1"
private val CredentialAccount = System.getProperty("user.name").orEmpty().ifBlank { "Naviamp" }
private const val CredentialPrefix = "naviamp-desktop-secure-v1:"
private const val CipherTransformation = "AES/GCM/NoPadding"
private const val CredentialKeyBytes = 32
private const val GcmIvBytes = 12
private const val GcmTagBits = 128
private val CredentialAad = "app.naviamp.desktop.credentials.v1".encodeToByteArray()
