package app.naviamp.ios

import app.naviamp.presentation.NaviampCoreSettingsValueStore

/**
 * Apple Keychain effect for Core's device-local identity values, implemented in Swift.
 *
 * NSUserDefaults is included in iCloud and Finder backups and in device-to-device transfer, so a
 * second iPhone restored from the first one's backup would inherit its provider device identifier.
 * The implementation stores items as `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly` and not
 * synchronizable, so they never leave this device.
 */
interface IosDeviceIdentityKeychain {
    fun read(account: String): String?

    /** Returns false when the Keychain is unavailable, for example before first unlock. */
    fun write(account: String, value: String): Boolean
}

/** Type translation only; Core owns the keys, generation, and validation. */
internal class IosDeviceIdentityValueStore(
    private val keychain: IosDeviceIdentityKeychain,
) : NaviampCoreSettingsValueStore {
    override fun read(key: String): String? = keychain.read(key)

    override fun write(key: String, value: String) {
        // On failure Core uses the generated identifier for this launch only.
        keychain.write(key, value)
    }
}
