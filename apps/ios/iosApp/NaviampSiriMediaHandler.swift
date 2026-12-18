import Intents
import NaviampShared

/// Hands SiriKit play requests to the shared runtime. Core owns search, matching and playback.
final class NaviampSiriMediaHandler: NSObject, INPlayMediaIntentHandling {
    /// Naviamp searches the library when it handles the request, so what Siri heard is accepted as is.
    /// Items Siri already resolved (a shortcut or a follow-up) keep their artist and type.
    func resolveMediaItems(
        for intent: INPlayMediaIntent,
        with completion: @escaping ([INPlayMediaMediaItemResolutionResult]) -> Void
    ) {
        if let items = intent.mediaItems, !items.isEmpty {
            completion(INPlayMediaMediaItemResolutionResult.successes(with: items))
            return
        }
        let search = intent.mediaSearch
        let item = INMediaItem(identifier: nil, title: search?.mediaName, type: search?.mediaType ?? .unknown, artwork: nil)
        completion(INPlayMediaMediaItemResolutionResult.successes(with: [item]))
    }

    func handle(intent: INPlayMediaIntent, completion: @escaping (INPlayMediaIntentResponse) -> Void) {
        Task { @MainActor in
            NaviampApplicationDelegate.runtime.application().playSiriMedia(intent: intent) { code in
                let response = INPlayMediaIntentResponseCode(rawValue: code.intValue) ?? .failure
                completion(INPlayMediaIntentResponse(code: response, userActivity: nil))
            }
        }
    }
}
