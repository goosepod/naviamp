package app.naviamp.storage

enum class StorageCredentialServiceFailure {
    /** The secure store cannot be reached: not installed, not running, or not answering. */
    Unavailable,

    /** The secure store answered, but the user has not unlocked it. */
    Locked,

    /** The secure store holds a key, but its value is not one this installation can use. */
    InvalidKey,
}

/** The key could not be loaded from the secure store. Nothing was written to it. */
class StorageCredentialServiceException(
    val reason: StorageCredentialServiceFailure,
    message: String,
    cause: Throwable? = null,
) : IllegalStateException(message, cause)

/** Native effects around the one key that protects this installation's stored credentials. */
interface StorageCredentialKeyStore {
    /**
     * The stored key, or null only when the store reports that there is none. A store that can tell
     * that it is unreachable or locked throws [StorageCredentialServiceException] instead.
     */
    fun read(): String?

    fun write(value: String)

    /**
     * Opens the store for writing, without touching the key, where that is a separate step.
     * Returns true when doing so may have made an existing key visible.
     */
    fun prepareToCreate(): Boolean = false
}

/**
 * Returns the stored key, creating one only when the store is open and confirms that none exists.
 * Replacing a key that was merely out of reach, or that is present but damaged and could still be
 * restored, would make every stored credential unreadable. Both fail with nothing written.
 */
fun loadOrCreateStorageCredentialKey(
    store: StorageCredentialKeyStore,
    decode: (String) -> ByteArray?,
    generate: () -> ByteArray,
    encode: (ByteArray) -> String,
): ByteArray {
    val stored = store.read() ?: if (store.prepareToCreate()) store.read() else null
    if (stored != null) {
        return decode(stored) ?: throw StorageCredentialServiceException(
            StorageCredentialServiceFailure.InvalidKey, "The stored credential key is not valid.",
        )
    }
    return generate().also { store.write(encode(it)) }
}
