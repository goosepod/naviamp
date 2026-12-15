import Intents
import NaviampShared
import UIKit

/// UIApplication is the process boundary; shared code owns runtime reuse and disposal policy.
@MainActor
final class NaviampApplicationDelegate: NSObject, UIApplicationDelegate {
    static let runtime = NaviampIosApplicationOwner(
        applicationSupportDirectory: IosApplicationDirectories.supportDirectory(),
        credentialProtector: IosKeychainCredentialProtector(),
        deviceIdentityKeychain: IosKeychainDeviceIdentity()
    )

    /// SiriKit asks the running app, not an extension, to play: audio must start in this process.
    func application(_ application: UIApplication, handlerFor intent: INIntent) -> Any? {
        intent is INPlayMediaIntent ? NaviampSiriMediaHandler() : nil
    }

    func applicationWillTerminate(_ application: UIApplication) {
        Self.runtime.close()
    }
}
