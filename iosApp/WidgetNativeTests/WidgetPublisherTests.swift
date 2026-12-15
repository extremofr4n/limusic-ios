import XCTest
import UIKit
@testable import Limusic

final class WidgetPublisherTests: XCTestCase {
    @MainActor func testArtworkIsResizedAndByteBounded() {
        let source = UIGraphicsImageRenderer(size: CGSize(width: 1600, height: 900)).image { context in
            UIColor.systemPurple.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 1600, height: 900))
        }
        let bytes = WidgetSnapshotPublisher.shared.thumbnail(source)
        XCTAssertNotNil(bytes)
        XCTAssertLessThanOrEqual(bytes?.count ?? Int.max, WidgetSnapshot.artworkLimit)
        let image = bytes.flatMap { UIImage(data: $0) }
        XCTAssertNotNil(image)
        XCTAssertLessThanOrEqual(max(image?.size.width ?? 9999, image?.size.height ?? 9999), 216)
        XCTAssertNil(WidgetSnapshotPublisher.shared.thumbnail(UIImage()))
    }

    @MainActor func testPlaybackIntentRoutesOnlyToAnAvailableSession() async throws {
        if #available(iOS 17.0, *) {
            var commands = [String]()
            PlaybackIntentRouter.perform = { commands.append($0); return true }
            defer { PlaybackIntentRouter.perform = nil }
            _ = try await NowPlayingTransportIntent(.play).perform()
            _ = try await NowPlayingTransportIntent(.next).perform()
            XCTAssertEqual(commands, ["play", "next"])
            PlaybackIntentRouter.perform = nil
            do {
                _ = try await NowPlayingTransportIntent(.pause).perform()
                XCTFail("An unavailable playback session should be reported")
            } catch {
                XCTAssertTrue(error.localizedDescription.contains("Open Limusic"))
            }
        }
    }

    @MainActor func testActivityUpdatesOnSeekAndPauseWithoutPerSecondWrites() {
        if #available(iOS 16.1, *) {
            let time = Date(timeIntervalSince1970: 100)
            func state(_ position: Int, _ playing: Bool, offset: Double) -> PlaybackActivityAttributes.ContentState {
                PlaybackActivityAttributes.ContentState(title: "Song", artist: "Artist", playing: playing,
                    position: position, duration: 60, rate: playing ? 1 : 0,
                    capturedAt: time.addingTimeInterval(offset))
            }
            let started = state(2, true, offset: 0)
            XCTAssertTrue(PlaybackActivityPublisher.needsUpdate(started, after: nil))
            XCTAssertFalse(PlaybackActivityPublisher.needsUpdate(state(3, true, offset: 1), after: started))
            XCTAssertTrue(PlaybackActivityPublisher.needsUpdate(state(25, true, offset: 1), after: started))
            XCTAssertTrue(PlaybackActivityPublisher.needsUpdate(state(3, false, offset: 1), after: started))
            var withArtwork = state(3, true, offset: 1)
            withArtwork.artworkDate = time.addingTimeInterval(1)
            XCTAssertTrue(PlaybackActivityPublisher.needsUpdate(withArtwork, after: started))
        }
    }
}
