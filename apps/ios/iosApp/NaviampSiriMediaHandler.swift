import Intents
import NaviampShared

/// Hands SiriKit play requests to the shared runtime. Core owns search, matching and playback.
final class NaviampSiriMediaHandler: NSObject, INPlayMediaIntentHandling {
    /// Naviamp searches the library when it handles the request, so what Siri heard is accepted as is.
    func resolveMediaItems(
        for intent: INPlayMediaIntent,
        with completion: @escaping ([INPlayMediaMediaItemResolutionResult]) -> Void
    ) {
        let search = intent.mediaSearch
        let item = INMediaItem(identifier: nil, title: search?.mediaName, type: search?.mediaType ?? .unknown, artwork: nil)
        completion(INPlayMediaMediaItemResolutionResult.successes(with: [item]))
    }

    func handle(intent: INPlayMediaIntent, completion: @escaping (INPlayMediaIntentResponse) -> Void) {
        let search = intent.mediaSearch
        let item = intent.mediaContainer ?? intent.mediaItems?.first
        let searchType = search?.mediaType ?? .unknown
        let type = searchType == .unknown ? (item?.type ?? .unknown) : searchType
        let name = search?.mediaName ?? item?.title
        Task { @MainActor in
            NaviampApplicationDelegate.runtime.application().playSiriMedia(
                mediaType: Int64(type.rawValue),
                name: name,
                artist: search?.artistName ?? item?.artist,
                album: search?.albumName,
                genre: search?.genreNames?.first
            ) { code in
                let response = INPlayMediaIntentResponseCode(rawValue: code.intValue) ?? .failure
                completion(INPlayMediaIntentResponse(code: response, userActivity: nil))
            }
        }
    }
}
