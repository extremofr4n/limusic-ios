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
        try prepareNativeLibrary()
        if action == .play {
            guard (try await NowPlayingBridgeKt.resumePlaybackFromShortcut()).boolValue else {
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
        try prepareNativeLibrary()
        guard let title = NowPlayingBridgeKt.currentShortcutTrack() else {
            throw PlaybackShortcutError.noSession
        }
        return .result(value: title)
    }
}

enum PlaybackShortcutError: LocalizedError {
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
            intent: ShuffleFavoritesShortcutIntent(),
            phrases: ["Shuffle favorites in \(.applicationName)"],
            shortTitle: "Shuffle favorites",
            systemImageName: "shuffle"
        )
        AppShortcut(
            intent: CurrentTrackShortcutIntent(),
            phrases: ["Get the current track in \(.applicationName)"],
            shortTitle: "Current track",
            systemImageName: "music.note"
        )
    }
}

@MainActor
func prepareNativeLibrary() throws {
    NativeAudioEffectsKt.installNativeEqualizer(renderer: NativeEqualizerHost.shared)
    NativeAudioEffectsKt.installNativeSignalAnalyzer(analyzer: NativeSignalHost.shared)
    guard MainViewControllerKt.bootstrapExternalPlayback() else { throw PlaybackShortcutError.noSession }
    PlaybackIntentRouter.perform = { action in
        NowPlayingBridgeKt.performNowPlayingCommand(command: action)
    }
}

struct LibraryChoice: AppEntity {
    static let typeDisplayRepresentation = TypeDisplayRepresentation(name: "Library item")
    static let defaultQuery = LibraryChoiceQuery()

    let id: String
    let title: String
    let subtitle: String

    var displayRepresentation: DisplayRepresentation {
        DisplayRepresentation(title: "\(title)", subtitle: subtitle.isEmpty ? nil : "\(subtitle)")
    }

    init(_ item: ExternalLibraryItem) {
        id = item.identifier
        title = item.title
        subtitle = item.subtitle
    }
}

struct LibraryChoiceQuery: EntityStringQuery {
    @MainActor
    func entities(for identifiers: [String]) async throws -> [LibraryChoice] {
        try prepareNativeLibrary()
        var choices: [LibraryChoice] = []
        for id in identifiers.prefix(40) {
            if let item = try await ExternalLibraryKt.resolveExternalLibraryItem(identifier: id) {
                choices.append(LibraryChoice(item))
            }
        }
        return choices
    }

    @MainActor
    func entities(matching string: String) async throws -> [LibraryChoice] {
        try prepareNativeLibrary()
        var choices: [LibraryChoice] = []
        for category in ["search", "albums", "artists", "playlists"] {
            let entries = try await ExternalLibraryKt.externalLibrary(category: category, query: string)
            choices.append(contentsOf: entries.prefix(10).map(LibraryChoice.init))
        }
        return choices
    }

    @MainActor
    func suggestedEntities() async throws -> [LibraryChoice] {
        try prepareNativeLibrary()
        return try await ExternalLibraryKt.externalLibrary(category: "favorites", query: "").prefix(12).map(LibraryChoice.init)
    }
}

struct PlayLibraryChoiceIntent: AppIntent {
    static let title: LocalizedStringResource = "Play a library item"
    static let openAppWhenRun = true

    @Parameter(title: "Song, artist, album or playlist") var item: LibraryChoice

    @MainActor
    func perform() async throws -> some IntentResult {
        try prepareNativeLibrary()
        guard (try await ExternalLibraryKt.playExternalLibraryItem(identifier: item.id)).boolValue else {
            throw PlaybackShortcutError.noSession
        }
        return .result()
    }
}

struct ShuffleFavoritesShortcutIntent: AppIntent {
    static let title: LocalizedStringResource = "Shuffle favorite songs"
    static let openAppWhenRun = true

    @MainActor
    func perform() async throws -> some IntentResult {
        try prepareNativeLibrary()
        guard (try await ExternalLibraryKt.playExternalLibraryItem(identifier: "favorites:")).boolValue else {
            throw PlaybackShortcutError.noSession
        }
        return .result()
    }
}

struct SearchLibraryShortcutIntent: AppIntent {
    static let title: LocalizedStringResource = "Search the music library"

    @Parameter(title: "Search text") var query: String

    @MainActor
    func perform() async throws -> some IntentResult & ReturnsValue<[LibraryChoice]> {
        .result(value: try await LibraryChoiceQuery().entities(matching: query))
    }
}

struct PlayNamedSavedQueueIntent: AppIntent {
    static let title: LocalizedStringResource = "Play a saved queue"
    static let openAppWhenRun = true

    @Parameter(title: "Queue name") var name: String

    @MainActor
    func perform() async throws -> some IntentResult {
        try prepareNativeLibrary()
        guard (try await ExternalLibraryKt.playExternalSavedQueue(name: name)).boolValue else {
            throw PlaybackShortcutError.noSession
        }
        return .result()
    }
}
