import AppIntents
import ComposeApp
import Foundation

struct PlaybackShortcutIntent: AppIntent {
    static let title: LocalizedStringResource = "Control playback"
    static let openAppWhenRun = true

    @Parameter(title: "Playback action") var action: PlaybackCommand

    init() {}
    init(_ action: PlaybackCommand) { self.action = action }

    @MainActor
    func perform() async throws -> some IntentResult {
        if action == .play {
            guard try await NowPlayingBridgeKt.resumePlaybackFromShortcut() else {
                throw PlaybackShortcutError.noSession
            }
        } else if PlaybackIntentRouter.perform?(action.rawValue) != true {
            throw PlaybackShortcutError.noSession
        }
        return .result()
    }
}

struct CurrentTrackShortcutIntent: AppIntent {
    static let title: LocalizedStringResource = "Get current track"
    static let openAppWhenRun = true

    @MainActor
    func perform() async throws -> some IntentResult & ReturnsValue<String> {
        guard let title = NowPlayingBridgeKt.currentShortcutTrack() else {
            throw PlaybackShortcutError.noSession
        }
        return .result(value: title)
    }
}

private enum PlaybackShortcutError: LocalizedError {
    case noSession

    var errorDescription: String? {
        "No current track or saved playback queue was available in Limusic."
    }
}

struct LimusicShortcuts: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(
            intent: PlaybackShortcutIntent(.play),
            phrases: ["Resume playback in \(.applicationName)"],
            shortTitle: "Resume playback",
            systemImageName: "play.fill"
        )
        AppShortcut(
            intent: CurrentTrackShortcutIntent(),
            phrases: ["Get the current track in \(.applicationName)"],
            shortTitle: "Current track",
            systemImageName: "music.note"
        )
    }
}
