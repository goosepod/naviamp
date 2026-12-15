import Security
import XCTest

final class IosKeychainCredentialProtectorTests: XCTestCase {
    func testProtectRevealReferenceIsolationAndDeletionUseTheRealKeychain() throws {
        let protector = IosKeychainVault()
        let secret = "naviamp-keychain-test-\(UUID().uuidString)"
        let first = try XCTUnwrap(protector.store(secret))
        let second = try XCTUnwrap(protector.store(secret))
        defer {
            protector.remove(first)
            protector.remove(second)
        }

        XCTAssertTrue(protector.isReference(first))
        XCTAssertFalse(first.contains(secret))
        XCTAssertNotEqual(first, second)
        XCTAssertEqual(secret, protector.load(first))
        XCTAssertEqual(secret, protector.load(second))
        XCTAssertNil(protector.load("keychain:missing-\(UUID().uuidString)"))
        XCTAssertNil(protector.load(first + "-altered"))

        protector.remove(first)
        XCTAssertNil(protector.load(first))
        XCTAssertEqual(secret, protector.load(second))
    }
}

final class IosDeviceIdentityVaultTests: XCTestCase {
    func testIdentifierPersistsAcrossLaunchesIsReplacedInPlaceAndStaysOnThisDevice() throws {
        let service = "app.naviamp.ios.device-identity.test-\(UUID().uuidString)"
        let account = "naviamp.device.providerDeviceId"
        defer { IosDeviceIdentityVault(service: service).remove(account) }

        XCTAssertNil(IosDeviceIdentityVault(service: service).read(account))
        XCTAssertTrue(IosDeviceIdentityVault(service: service).write(account, "naviamp-ios-first"))
        XCTAssertEqual("naviamp-ios-first", IosDeviceIdentityVault(service: service).read(account))
        XCTAssertTrue(IosDeviceIdentityVault(service: service).write(account, "naviamp-ios-second"))
        XCTAssertEqual("naviamp-ios-second", IosDeviceIdentityVault(service: service).read(account))

        var result: CFTypeRef?
        let status = SecItemCopyMatching([
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnAttributes as String: true,
            kSecMatchLimit as String: kSecMatchLimitAll,
        ] as CFDictionary, &result)
        XCTAssertEqual(errSecSuccess, status)
        let items = try XCTUnwrap(result as? [[String: Any]])
        XCTAssertEqual(1, items.count, "Replacing the identifier must not add a second item")
        XCTAssertEqual(kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly as String, items[0][kSecAttrAccessible as String] as? String)
        XCTAssertNotEqual(true, items[0][kSecAttrSynchronizable as String] as? Bool)
    }
}
