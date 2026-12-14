import XCTest
import AVFoundation
@testable import CrossfadeProbe
final class CrossfadeProbeTests: XCTestCase {
    @MainActor func testUnpreparedPlayersCannotStartOrPromote() {
        let probe = DualAVPlayerProbe()
        var events = 0
        XCTAssertFalse(probe.start(outgoing: AVPlayer(), incoming: AVPlayer(), seconds: 2) { _ in events += 1 })
        probe.cancel(); probe.cancel()
        XCTAssertEqual(events, 0)
    }
    func testLinearMidpoint() {
        let gain = LinearCrossfade.gains(elapsed: 2, duration: 4, master: 1)
        XCTAssertEqual(gain.0, 0.5); XCTAssertEqual(gain.1, 0.5)
    }
}
