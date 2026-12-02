import NaviampShared

/// Apple Keychain effect behind the shared device-identity contract.
final class IosKeychainDeviceIdentity: NSObject, IosDeviceIdentityKeychain {
    private let vault = IosDeviceIdentityVault()

    func read(account: String) -> String? {
        vault.read(account)
    }

    func write(account: String, value: String) -> Bool {
        vault.write(account, value)
    }
}
