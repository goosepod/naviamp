package app.naviamp.bootstrap

import app.naviamp.host.DeviceIdentityKeychain
import app.naviamp.presentation.NaviampCoreSettingsValueStore

/** Core value-store view of a host's device-only identity storage. Core owns keys and generation. */
class NaviampDeviceIdentityValueStore(private val keychain: DeviceIdentityKeychain) : NaviampCoreSettingsValueStore {
    override fun read(key: String): String? = keychain.read(key)

    override fun write(key: String, value: String) {
        // A rejected write keeps the generated identifier for this launch only.
        keychain.write(key, value)
    }
}
