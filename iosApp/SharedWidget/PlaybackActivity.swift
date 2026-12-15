import ActivityKit
import Foundation

@available(iOS 16.1, *)
struct PlaybackActivityAttributes: ActivityAttributes {
    struct ContentState: Codable, Hashable {
        let title: String
        let artist: String?
        let playing: Bool
        let position: Int
        let duration: Int
        let rate: Double
        let capturedAt: Date
        var artworkDate: Date? = nil
    }
}
