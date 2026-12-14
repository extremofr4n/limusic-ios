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
}
