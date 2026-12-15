import AppIntents
import Foundation
import SwiftUI

@available(iOS 16.0, *)
enum PlaybackCommand: String, AppEnum {
    case play, pause, next, previous

    static let typeDisplayRepresentation = TypeDisplayRepresentation(name: "Playback action")
    static let caseDisplayRepresentations: [Self: DisplayRepresentation] = [
        .play: "Play", .pause: "Pause", .next: "Next track", .previous: "Previous track"
    ]

    var symbol: String {
        switch self {
        case .play: return "play.fill"
        case .pause: return "pause.fill"
        case .next: return "forward.end.fill"
        case .previous: return "backward.end.fill"
        }
    }

    var accessibilityTitle: LocalizedStringKey {
        switch self {
        case .play: return "Play"
        case .pause: return "Pause"
        case .next: return "Next track"
        case .previous: return "Previous track"
        }
    }
}

@available(iOS 16.0, *)
@MainActor enum PlaybackIntentRouter {
    static var perform: ((String) -> Bool)?
}

@available(iOS 17.0, *)
struct NowPlayingTransportIntent: AudioPlaybackIntent {
    static let title: LocalizedStringResource = "Limusic playback"
    static let openAppWhenRun = false
    static let isDiscoverable = false

    @Parameter(title: "Playback action") var action: PlaybackCommand

    init() {}
    init(_ action: PlaybackCommand) { self.action = action }

    @MainActor
    func perform() async throws -> some IntentResult {
        guard PlaybackIntentRouter.perform?(action.rawValue) == true else {
            throw PlaybackError.noSession
        }
        return .result()
    }

    private enum PlaybackError: LocalizedError {
        case noSession
        var errorDescription: String? { "Open Limusic and start a playback session to use these controls." }
    }
}

@available(iOS 17.0, *)
struct PlaybackIntentButtons: View {
    let playing: Bool
    let includePrevious: Bool

    var body: some View {
        HStack(spacing: 12) {
            if includePrevious { control(.previous) }
            control(playing ? .pause : .play)
            control(.next)
        }
        .buttonStyle(.plain)
    }

    private func control(_ command: PlaybackCommand) -> some View {
        Button(intent: NowPlayingTransportIntent(command)) {
            Image(systemName: command.symbol)
                .frame(minWidth: 24, minHeight: 28)
        }
        .accessibilityLabel(Text(command.accessibilityTitle))
    }
}
