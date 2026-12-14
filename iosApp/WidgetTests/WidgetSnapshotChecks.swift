import Foundation

@main
struct WidgetSnapshotChecks {
    static func main() throws {
        let now = Date(timeIntervalSince1970: 1_000)
        let snapshot = WidgetSnapshot(title: " 少女  A ", artist: "Band\u{202E}",
                                      artwork: Data([1, 2, 3]), date: now)!
        let payload = try JSONEncoder().encode(snapshot)
        let decoded = WidgetSnapshot.decode(payload, now: now)
        precondition(decoded?.title == "少女 A" && decoded?.artist == "Band")
        precondition(decoded?.artwork == Data([1, 2, 3]))

        let object = try JSONSerialization.jsonObject(with: payload) as! [String: Any]
        precondition(Set(object.keys) == ["version", "date", "title", "artist", "artwork"])
        precondition(WidgetSnapshot.decode(payload, now: snapshot.expiresAt) == nil)
        precondition(WidgetSnapshot.decode(payload, now: now.addingTimeInterval(-1)) == nil)
        precondition(WidgetSnapshot.decode(Data("corrupt".utf8), now: now) == nil)
        precondition(WidgetSnapshot.decode(Data(repeating: 0, count: WidgetSnapshot.fileLimit + 1), now: now) == nil)
        var futureVersion = object
        futureVersion["version"] = 2
        let unsupported = try JSONSerialization.data(withJSONObject: futureVersion)
        precondition(WidgetSnapshot.decode(unsupported, now: now) == nil)
        precondition(WidgetSnapshot(title: "https://example.com/song", artist: nil, artwork: nil) == nil)
        let oversized = WidgetSnapshot(title: "Track", artist: "https://example.com",
                                       artwork: Data(repeating: 0, count: WidgetSnapshot.artworkLimit + 1))
        precondition(oversized?.artist == nil && oversized?.artwork == nil)
        print("Widget snapshot round trip, privacy, expiry, version, corruption and size checks passed")
    }
}
