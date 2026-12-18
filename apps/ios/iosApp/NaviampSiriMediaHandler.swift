import Intents
import NaviampShared

/// Hands SiriKit play requests to the shared runtime. Core owns search, matching and playback.
final class NaviampSiriMediaHandler: NSObject, INPlayMediaIntentHandling {
    /// Core searches the library so Siri can confirm the match or ask which one, and decides whether
    /// an item Siri already holds (a choice the listener made, a kept request) is still the one it names.
    func resolveMediaItems(
        for intent: INPlayMediaIntent,
        with completion: @escaping ([INPlayMediaMediaItemResolutionResult]) -> Void
    ) {
        Task { @MainActor in
            NaviampApplicationDelegate.runtime.application().resolveSiriMedia(intent: intent) { resolution in
                completion(Self.results(resolution))
            }
        }
    }

    /// Only SiriKit's result types are built here; what to answer is decided in shared code.
    private static func results(_ resolution: IosSiriMediaResolution) -> [INPlayMediaMediaItemResolutionResult] {
        if resolution.succeeded {
            // An empty success has no SiriKit item to carry, which SiriKit spells as "not required".
            if resolution.items.isEmpty {
                return [INPlayMediaMediaItemResolutionResult.notRequired()]
            }
            return INPlayMediaMediaItemResolutionResult.successes(with: resolution.items)
        }
        if resolution.needsChoice {
            return [INPlayMediaMediaItemResolutionResult(
                mediaItemResolutionResult: .disambiguation(with: resolution.items)
            )]
        }
        if let reason = INPlayMediaMediaItemUnsupportedReason(rawValue: Int(resolution.unsupportedReason)),
           resolution.unsupportedReason != 0 {
            return [INPlayMediaMediaItemResolutionResult.unsupported(forReason: reason)]
        }
        return [INPlayMediaMediaItemResolutionResult(mediaItemResolutionResult: .unsupported())]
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
