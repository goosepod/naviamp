package app.naviamp.host

/**
 * Device-only native storage for identity values, such as a provider device identifier, that must
 * never be copied to another device or share a size-limited settings record. Apple hosts implement
 * it with a non-synchronizing `AfterFirstUnlockThisDeviceOnly` Keychain item.
 */
interface DeviceIdentityKeychain {
    fun read(account: String): String?

    /** Returns false when the native store rejects the write. */
    fun write(account: String, value: String): Boolean
}
