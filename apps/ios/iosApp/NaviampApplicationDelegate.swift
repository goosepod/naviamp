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

    /// A play request Siri handed over (handle in app) after Core's deadline: Core reports the outcome
    /// of the request already under way, or plays it now if none is.
    func application(
        _ application: UIApplication,
        handle intent: INIntent,
        completionHandler: @escaping (INIntentResponse) -> Void
    ) {
        guard let intent = intent as? INPlayMediaIntent else {
            completionHandler(INPlayMediaIntentResponse(code: .failure, userActivity: nil))
            return
        }
        Self.runtime.application().finishSiriMedia(intent: intent) { code in
            let response = INPlayMediaIntentResponseCode(rawValue: code.intValue) ?? .failure
            completionHandler(INPlayMediaIntentResponse(code: response, userActivity: nil))
        }
    }

    func applicationWillTerminate(_ application: UIApplication) {
        Self.runtime.close()
    }
}
