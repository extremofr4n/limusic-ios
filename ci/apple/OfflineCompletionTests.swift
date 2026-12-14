import XCTest
import UIKit
@testable import Limusic

/// CI-only native fixture for the existing Swift completion wrapper, not URLSession daemon proof.
final class OfflineCompletionTests: XCTestCase {
    @MainActor func testRepeatedCompletionIsOnceOnMain() async {
        let delivered = expectation(description: "background completion")
        delivered.assertForOverFulfill = true
        var calls = 0
        let completion = DownloadCompletion {
            XCTAssertTrue(Thread.isMainThread)
            calls += 1
            delivered.fulfill()
        }
        completion.complete()
        completion.complete()
        await fulfillment(of: [delivered], timeout: 2)
        // Flush both queued calls before asserting exactly once.
        await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
            DispatchQueue.main.async { continuation.resume() }
        }
        XCTAssertEqual(calls, 1)
    }
}
