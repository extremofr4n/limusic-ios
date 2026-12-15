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
        let playing = WidgetSnapshot(title: "Song", artist: nil, artwork: nil, playing: true, date: now)!
        let playingBytes = try JSONEncoder().encode(playing)
        precondition(WidgetSnapshot.decode(playingBytes, now: now)?.playing == true)
        precondition(decoded?.playing == nil)
        let timed = WidgetSnapshot(title: "Song", artist: nil, artwork: nil, playing: true, date: now,
                                   position: 15, duration: 60, rate: 1.25)!
        let timedRoundTrip = WidgetSnapshot.decode(try JSONEncoder().encode(timed), now: now)
        precondition(timedRoundTrip?.position == 15 && timedRoundTrip?.duration == 60 && timedRoundTrip?.rate == 1.25)
        let invalidTime = WidgetSnapshot(title: "Song", artist: nil, artwork: nil, date: now,
                                         position: 120, duration: 60, rate: 20)!
        precondition(invalidTime.position == nil && invalidTime.rate == nil)
        var gate = WidgetReloadGate()
        precondition(gate.request(at: now) == 0)
        precondition(gate.request(at: now.addingTimeInterval(1)) == 299)
        for tick in 2..<300 { precondition(gate.request(at: now.addingTimeInterval(Double(tick))) == nil) }
        precondition(!gate.fire(at: now.addingTimeInterval(299)))
        precondition(gate.fire(at: now.addingTimeInterval(300)))
        precondition(!gate.fire(at: now.addingTimeInterval(300)))
        precondition(gate.request(at: now.addingTimeInterval(301)) == 299)
        // Latest rapid-track snapshot survives serialization, including clear/no-track state.
        var mailbox = WidgetLatestValue<WidgetSnapshot>()
        var latest: WidgetSnapshot?
        for i in 0..<100 { mailbox.replace(with: WidgetSnapshot(title: "Track \(i)", artist: "Artist", artwork: nil, date: now)!) }
        latest = mailbox.take()
        precondition(mailbox.take() == nil)
        precondition(latest?.title == "Track 99")
        latest = WidgetSnapshot(title: nil, artist: nil, artwork: nil, date: now)
        precondition(latest == nil)
        print("Widget snapshot round trip, privacy, expiry, version, corruption and size checks passed")
    }
}
