import Foundation
import Security

/// Irreducible Apple Security-framework effect used by the shared credential contract adapter.
final class IosKeychainVault {
    private let referencePrefix = "keychain:"
    private let service = "app.naviamp.ios.provider-credentials"

    func isReference(_ value: String?) -> Bool {
        value?.hasPrefix(referencePrefix) == true
    }

    func store(_ value: String?) -> String? {
        guard let value, !value.isEmpty else { return value }
        if isReference(value) { return value }
        let account = UUID().uuidString
        let status = SecItemAdd([
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
            kSecValueData as String: Data(value.utf8),
        ] as CFDictionary, nil)
        return status == errSecSuccess ? referencePrefix + account : nil
    }

    func load(_ reference: String?) -> String? {
        guard let reference, isReference(reference) else { return reference }
        let account = String(reference.dropFirst(referencePrefix.count))
        var result: CFTypeRef?
        let status = SecItemCopyMatching([
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ] as CFDictionary, &result)
        guard status == errSecSuccess, let data = result as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    func remove(_ reference: String) {
        guard isReference(reference) else { return }
        let account = String(reference.dropFirst(referencePrefix.count))
        SecItemDelete([
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ] as CFDictionary)
    }
}

/// Device-only Keychain items for identity values that must never reach another device.
///
/// UserDefaults travels with iCloud and Finder backups and device-to-device transfer. These items
/// are `AfterFirstUnlockThisDeviceOnly` and not synchronizable, so a backup restored onto another
/// iPhone or iPad does not carry them.
final class IosDeviceIdentityVault {
    private let service: String

    init(service: String = "app.naviamp.ios.device-identity") {
        self.service = service
    }

    func read(_ account: String) -> String? {
        var result: CFTypeRef?
        var lookup = query(account)
        lookup[kSecReturnData as String] = true
        lookup[kSecMatchLimit as String] = kSecMatchLimitOne
        guard SecItemCopyMatching(lookup as CFDictionary, &result) == errSecSuccess,
              let data = result as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    @discardableResult
    func write(_ account: String, _ value: String) -> Bool {
        let data = Data(value.utf8)
        let attributes: [String: Any] = [
            kSecValueData as String: data,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
        ]
        let status = SecItemUpdate(query(account) as CFDictionary, attributes as CFDictionary)
        if status == errSecSuccess { return true }
        guard status == errSecItemNotFound else { return false }
        return SecItemAdd(query(account).merging(attributes) { $1 } as CFDictionary, nil) == errSecSuccess
    }

    func remove(_ account: String) {
        SecItemDelete(query(account) as CFDictionary)
    }

    private func query(_ account: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword,
         kSecAttrService as String: service,
         kSecAttrAccount as String: account,
         kSecAttrSynchronizable as String: false]
    }
}
