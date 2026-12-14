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
    func testLinearRampIsMonotonicAndConservesMasterGain() {
        for duration in [0.5, 2.0, 5.0] {
            var previousOutgoing: Float = 0.8
            var previousIncoming: Float = 0
            for step in 0...100 {
                let gain = LinearCrossfade.gains(elapsed: duration * Double(step) / 100,
                                                duration: duration, master: 0.8)
                XCTAssertLessThanOrEqual(gain.0, previousOutgoing + 0.00001)
                XCTAssertGreaterThanOrEqual(gain.1, previousIncoming - 0.00001)
                XCTAssertEqual(gain.0 + gain.1, 0.8, accuracy: 0.00001)
                previousOutgoing = gain.0
                previousIncoming = gain.1
            }
        }
    }
    func testBoundsAndNonFiniteInputAreSafe() {
        let before = LinearCrossfade.gains(elapsed: -1, duration: 2, master: 2)
        XCTAssertEqual(before.0, 1); XCTAssertEqual(before.1, 0)
        let immediate = LinearCrossfade.gains(elapsed: 0, duration: 0, master: 0.8)
        XCTAssertEqual(immediate.0, 0); XCTAssertEqual(immediate.1, 0.8)
        let negative = LinearCrossfade.gains(elapsed: 1, duration: 2, master: -1)
        XCTAssertEqual(negative.0, 0); XCTAssertEqual(negative.1, 0)
        for invalid in [Double.nan, Double.infinity, -Double.infinity] {
            let gain = LinearCrossfade.gains(elapsed: invalid, duration: 2, master: 1)
            XCTAssertEqual(gain.0, 0); XCTAssertEqual(gain.1, 0)
        }
    }
    func testMasterSleepAndDuckScaleBothDecks() {
        let master: Float = 0.8, sleep: Float = 0.5, duck: Float = 0.25
        let gain = LinearCrossfade.gains(elapsed: 1, duration: 4, master: master * sleep * duck)
        XCTAssertEqual(gain.0, 0.075, accuracy: 0.00001)
        XCTAssertEqual(gain.1, 0.025, accuracy: 0.00001)
    }

}
