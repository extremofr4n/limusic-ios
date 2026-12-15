import Foundation

struct WidgetSnapshot: Codable {
    static let group = "group.com.simohypers.limusic"
    static let kind = "LimusicNowPlaying"
    static let accessoryKind = "LimusicLockScreenNowPlaying"
    static let openURL = URL(string: "limusic://widget")!
    static let directory = "NowPlayingWidget"
    static let filename = "widget-now-playing.json"
    static let artworkLimit = 96 * 1024
    static let fileLimit = 144 * 1024
    static let lifetime: TimeInterval = 60 * 60

    let version: Int
    let date: Date
    let title: String
    let artist: String?
    let artwork: Data?
    let playing: Bool?

    init?(title: String?, artist: String?, artwork: Data?, playing: Bool? = nil, date: Date = Date()) {
        guard let title = Self.displayText(title) else { return nil }
        self.version = 1
        self.date = date
        self.title = title
        self.artist = Self.displayText(artist)
        self.playing = playing
        self.artwork = artwork.flatMap { $0.count <= Self.artworkLimit ? $0 : nil }
    }

    var expiresAt: Date { date.addingTimeInterval(Self.lifetime) }

    static func decode(_ data: Data, now: Date) -> WidgetSnapshot? {
        guard data.count <= fileLimit,
              let value = try? JSONDecoder().decode(Self.self, from: data),
              value.version == 1, value.date <= now, now < value.expiresAt else { return nil }
        return Self(title: value.title, artist: value.artist, artwork: value.artwork, playing: value.playing, date: value.date)
    }

    static func cached(now: Date = Date()) -> WidgetSnapshot? {
        guard let container = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group) else {
            return nil
        }
        let file = container.appendingPathComponent(directory, isDirectory: true)
            .appendingPathComponent(filename)
        guard let handle = try? FileHandle(forReadingFrom: file) else { return nil }
        defer { try? handle.close() }
        guard let data = try? handle.read(upToCount: fileLimit + 1) else { return nil }
        return decode(data, now: now)
    }

    private static func displayText(_ text: String?) -> String? {
        guard let text, !text.contains("://") else { return nil }
        let safe = text.unicodeScalars.filter {
            !CharacterSet.controlCharacters.contains($0) &&
            !(0x202A...0x202E).contains($0.value) && !(0x2066...0x2069).contains($0.value)
        }
        let result = String(String.UnicodeScalarView(safe))
            .split(whereSeparator: \.isWhitespace).joined(separator: " ")
        // Bound Unicode scalars as well as graphemes, which can contain many scalars each.
        let bounded = String(String.UnicodeScalarView(result.unicodeScalars.prefix(160)))
        return bounded.isEmpty ? nil : bounded
    }
}
