import AppIntents
import AVFoundation
import XCTest
import UIKit
@testable import Limusic

/// Hosted app tests: execute on an Apple simulator, never treated as passed by Linux lint.
final class NativeIntegrationTests: XCTestCase {
    @MainActor func testHostRetainsAudioAndDeepLinkConfiguration() {
        XCTAssertTrue(Thread.isMainThread)
        // Compiling the hosted app resolves its existing generated ComposeApp bridge.
        // Do not statically link a second Kotlin runtime into the test bundle.
        let _: ComposeRoot.Type = ComposeRoot.self
        let bundle = Bundle.main
        let modes = bundle.object(forInfoDictionaryKey: "UIBackgroundModes") as? [String]
        XCTAssertTrue(modes?.contains("audio") == true)
        let urls = bundle.object(forInfoDictionaryKey: "CFBundleURLTypes") as? [[String: Any]]
        let schemes = urls?.flatMap { $0["CFBundleURLSchemes"] as? [String] ?? [] }
        XCTAssertTrue(schemes?.contains("limusic") == true)
        XCTAssertEqual(bundle.object(forInfoDictionaryKey: "MinimumOSVersion") as? String, "16.0")
    }

    @MainActor func testSwiftHostPresentsTheComposeRoot() async throws {
        // XCTest's hosted app launches the existing SwiftUI/Compose entry point.
        // Do not create a second Compose controller, player or DI container here.
        let deadline = Date().addingTimeInterval(10)
        var root: UIViewController?
        repeat {
            root = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
                .flatMap { $0.windows }.first { $0.isKeyWindow }?.rootViewController
            if root?.viewIfLoaded?.window != nil { break }
            try await Task.sleep(nanoseconds: 50_000_000)
        } while Date() < deadline
        let controller = try XCTUnwrap(root)
        XCTAssertNotNil(controller.viewIfLoaded?.window)
        XCTAssertGreaterThan(controller.view.bounds.width, 0)
        XCTAssertGreaterThan(controller.view.bounds.height, 0)
    }

    func testDurationDiagnosticsDecodeLocalAudioWithoutAnAudioRoute() async throws {
        let url = try XCTUnwrap(Bundle(for: NativeIntegrationTests.self).url(forResource: "overlong-aac", withExtension: "m4a"))
        let asset = AVURLAsset(url: url, options: [AVURLAssetPreferPreciseDurationAndTimingKey: true])
        let report = await DurationMediaInspection.decodeOffMain(asset)
        let prefix = "Decoded audio duration (PCM frames): "
        let line = try XCTUnwrap(report.split(separator: "\n").first { $0.hasPrefix(prefix) })
        let milliseconds = try XCTUnwrap(Int(line.dropFirst(prefix.count).dropLast(3)))
        XCTAssertEqual(Double(milliseconds), 2_000, accuracy: 80)
        XCTAssertFalse(report.contains(url.path))
        let verified = await DurationMediaInspection.decodeLocal(asset)
        let endpoint = try XCTUnwrap(verified).endpointMs
        XCTAssertEqual(Double(endpoint), 2_000, accuracy: 80)
    }

    @MainActor func testBlankSavedQueueShortcutRejectsPlayback() async throws {
        // Check startup separately so a bootstrap error cannot satisfy the shortcut assertion.
        try prepareNativeLibrary()
        var intent = PlayNamedSavedQueueIntent()
        intent.name = ""
        do {
            _ = try await intent.perform()
            XCTFail("The blank queue name should return false from the Kotlin playback bridge")
        } catch PlaybackShortcutError.noSession {
            return
        }
    }
}
