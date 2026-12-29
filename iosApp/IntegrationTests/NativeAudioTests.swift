// SPDX-License-Identifier: GPL-3.0-only
import XCTest
import AVFoundation
import ComposeApp
import Foundation
@testable import Limusic

final class AudioCapabilityTests: XCTestCase {
    @MainActor func testRealStartupAndAllAudioCapabilitiesAreEnabled() {
        XCTAssertTrue(NativeAudioDiagnostics.bootSucceeded)
        for feature in ["downloads", "storageStats", "crossfade", "equalizer", "volumeNormalization"] {
            XCTAssertTrue(NativeAudioDiagnostics.capabilities.contains("\(feature)=true"))
        }
    }
}

final class EqualizerDSPTests: XCTestCase {
    func testLinkedNativeProcessorRendersSixDbAtOneKhz() throws {
        let input = (0..<48000).map { Float(0.1 * sin(2 * .pi * 1000 * Double($0) / 48000)) }
        var bands = Array(repeating: 0.0, count: 10); bands[5] = 6
        let output = try XCTUnwrap(NativeAudioDiagnostics.render(input, rate: 48000, bands: bands, preamp: 0))
        let rms = sqrt(output.suffix(24000).reduce(0.0) { $0 + Double($1 * $1) } / 24000)
        let db = 20 * log10(rms / (0.1 / sqrt(2)))
        XCTAssertEqual(db, 6, accuracy: 0.15)
    }
}

final class EqualizerTests: XCTestCase {
    @MainActor func testAVPlayerActuallyDeliversLocalPcmThroughTheTap() async throws {
        continueAfterFailure = false
        assertIsolatedAudioHost()
        try activateFixturePlaybackSession()
        defer { try? AVAudioSession.sharedInstance().setActive(false) }
        let url = try audioFixture()
        defer { try? FileManager.default.removeItem(at: url) }
        let item = AVPlayerItem(url: url)
        let player = AVPlayer(playerItem: item)
        defer { player.pause(); NativeAudioDiagnostics.detach(item) }
        let attached = expectation(description: "native audio tap attached")
        var failure: String?
        NativeAudioDiagnostics.configure(item, bands: "0,0,0,0,0,6,0,0,0,0", preamp: -6) { error in
            failure = error
            attached.fulfill()
        }
        await fulfillment(of: [attached], timeout: 10)
        XCTAssertNil(failure)
        player.play()
        let deadline = Date().addingTimeInterval(10)
        while NativeAudioDiagnostics.processedFrames(item) < 1024 && Date() < deadline {
            try await Task.sleep(nanoseconds: 50_000_000)
        }
        XCTAssertNil(failure)
        XCTAssertGreaterThanOrEqual(NativeAudioDiagnostics.processedFrames(item), 1024,
            "A configured audioMix is not sufficient: real PCM callbacks are required")
    }
}

final class CrossfadeTests: XCTestCase {
    @MainActor func testRealBackendOverlapsEqPausesBothDecksAndPromotesOnce() async throws {
        continueAfterFailure = false
        assertIsolatedAudioHost()
        NativeAudioDiagnostics.installProbeEqualizer()
        let url = try audioFixture()
        defer { try? FileManager.default.removeItem(at: url) }
        let probe = NativePlayerProbeHandle()
        defer { probe.close(); try? AVAudioSession.sharedInstance().setActive(false) }
        defer { logAudioSession("crossfade teardown") }
        probe.enableReferenceEqualizer()
        probe.start(url)
        var deadline = Date().addingTimeInterval(15)
        while !(probe.overlapping && probe.incomingFrames >= 1024) && Date() < deadline && probe.error == nil {
            try await Task.sleep(nanoseconds: 20_000_000)
        }
        XCTAssertNil(probe.error)
        XCTAssertTrue(probe.overlapping)
        XCTAssertGreaterThanOrEqual(probe.activeFrames, 1024)
        XCTAssertGreaterThanOrEqual(probe.incomingFrames, 1024)
        probe.pause()
        let outgoing = probe.position, incoming = probe.nextPosition
        try await Task.sleep(nanoseconds: 200_000_000)
        XCTAssertLessThanOrEqual(abs(probe.position - outgoing), 100)
        XCTAssertLessThanOrEqual(abs(probe.nextPosition - incoming), 100)
        probe.play()
        deadline = Date().addingTimeInterval(10)
        while probe.index != 1 && Date() < deadline && probe.error == nil {
            try await Task.sleep(nanoseconds: 20_000_000)
        }
        XCTAssertNil(probe.error)
        XCTAssertEqual(probe.index, 1)
        XCTAssertEqual(probe.transitions, 2)
        XCTAssertGreaterThan(probe.position, 200, "A zero-position reload is not a crossfade handoff")
    }

    @MainActor func testSeekingDuringOverlapCancelsIncomingWithoutPromotion() async throws {
        continueAfterFailure = false
        assertIsolatedAudioHost()
        let url = try audioFixture()
        defer { try? FileManager.default.removeItem(at: url) }
        let probe = NativePlayerProbeHandle()
        defer { probe.close(); try? AVAudioSession.sharedInstance().setActive(false) }
        defer { logAudioSession("crossfade seek teardown") }
        probe.start(url)
        let deadline = Date().addingTimeInterval(15)
        while !probe.overlapping && Date() < deadline && probe.error == nil {
            try await Task.sleep(nanoseconds: 20_000_000)
        }
        XCTAssertNil(probe.error); XCTAssertTrue(probe.overlapping)
        probe.seek(500)
        try await Task.sleep(nanoseconds: 200_000_000)
        XCTAssertNil(probe.error)
        XCTAssertFalse(probe.overlapping)
        XCTAssertEqual(probe.index, 0)
        XCTAssertEqual(probe.transitions, 1)
        XCTAssertGreaterThanOrEqual(probe.position, 400)
        XCTAssertLessThan(probe.position, 1200)
    }

    @MainActor func testManualNextReusesMatchingDeckAndCancelsObsoleteLoads() async throws {
        continueAfterFailure = false
        assertIsolatedAudioHost()
        NativeAudioDiagnostics.installProbeEqualizer()
        let first = try audioFixture()
        defer { try? FileManager.default.removeItem(at: first) }
        let replacement = try audioFixture()
        defer { try? FileManager.default.removeItem(at: replacement) }
        let probe = NativePlayerProbeHandle(crossfade: false)
        defer { probe.close(); try? AVAudioSession.sharedInstance().setActive(false) }
        probe.enableReferenceEqualizer()
        probe.start(first)
        try await waitForPlayback { probe.standbyItem?.status == .readyToPlay }
        probe.replaceUpcoming(replacement)
        XCTAssertNil(probe.standbyItem)
        try await waitForPlayback { probe.standbyItem?.status == .readyToPlay }
        let matchingItem = try XCTUnwrap(probe.standbyItem)
        // Wait for the EQ attachment and ensure this replacement, rather than the old URL, is ready.
        let replacementAsset = try XCTUnwrap(matchingItem.asset as? AVURLAsset)
        XCTAssertEqual(replacementAsset.url, replacement)
        try await waitForPlayback { probe.standbyReady }
        probe.next()
        XCTAssertTrue(probe.activeItem === matchingItem)
        XCTAssertFalse(probe.overlapping)
        try await waitForPlayback { probe.activeFrames >= 1024 && probe.position > 0 }

        probe.append(replacement)
        probe.append(first)
        probe.next()
        probe.next()
        try await waitForPlayback { probe.activeFrames >= 1024 && probe.position > 0 }
        XCTAssertEqual(probe.index, 3)
        XCTAssertEqual(probe.transitions, 4)
        XCTAssertNil(probe.standbyItem)
        XCTAssertNil(probe.error)
    }

    @MainActor func testNaturalTransitionPromotesThePreparedItemWithoutOverlap() async throws {
        continueAfterFailure = false
        assertIsolatedAudioHost()
        let url = try audioFixture()
        defer { try? FileManager.default.removeItem(at: url) }
        let probe = NativePlayerProbeHandle(crossfade: false, nativeQueue: true)
        defer { probe.close(); try? AVAudioSession.sharedInstance().setActive(false) }
        probe.start(url)
        try await waitForPlayback { probe.standbyUsesNativeQueue }
        let expected = try XCTUnwrap(probe.standbyItem)
        try await waitForPlayback { probe.index == 1 && probe.position >= 100 }
        XCTAssertEqual(probe.transitions, 2)
        XCTAssertTrue(probe.activeItem === expected)
        XCTAssertFalse(probe.overlapping)
        XCTAssertNil(probe.error)
    }


    @MainActor func testManualSelectionPromotesNativeQueueWithoutRestart() async throws {
        continueAfterFailure = false
        assertIsolatedAudioHost()
        let url = try audioFixture()
        defer { try? FileManager.default.removeItem(at: url) }
        let probe = NativeAudioEffectsKt.createNativePlayerProbe(crossfade: false, nativeQueue: true)
        defer { probe.close(); try? AVAudioSession.sharedInstance().setActive(false) }
        probe.start(url: url.absoluteString)
        try await waitForPlayback { probe.standbyUsesNativeQueue }
        let expected = try XCTUnwrap(probe.standbyItem)
        probe.selectSecond()
        try await waitForPlayback { probe.position >= 100 }
        XCTAssertEqual(probe.index, 1)
        XCTAssertEqual(probe.transitions, 2)
        XCTAssertTrue(probe.activeItem === expected)
        let position = probe.position
        try await waitForPlayback { probe.position >= position + 100 }
        XCTAssertTrue(probe.activeItem === expected)
        XCTAssertNil(probe.error)
    }

    @MainActor func testOverlongAACEndsAtItsAudioTrackAndStopsOnce() async throws {
        continueAfterFailure = false
        assertIsolatedAudioHost()
        let bundle = Bundle(for: CrossfadeTests.self)
        // Two seconds of AAC in an MP4 whose movie header declares four seconds.
        let url = try XCTUnwrap(bundle.url(forResource: "overlong-aac", withExtension: "m4a"))
        let probe = NativeAudioEffectsKt.createNativePlayerProbe(crossfade: false, nativeQueue: false)
        defer { probe.close(); try? AVAudioSession.sharedInstance().setActive(false) }
        probe.startSingle(url: url.absoluteString)
        try await waitForPlayback { probe.duration > 0 && probe.duration < 2_500 && probe.position > 0 }
        XCTAssertEqual(Double(probe.duration), 2_000, accuracy: 80)
        probe.seek(positionMs: 1_250)
        try await waitForPlayback { probe.ended }
        try await Task.sleep(nanoseconds: 600_000_000)
        XCTAssertTrue(probe.ended)
        XCTAssertEqual(probe.transitions, 1)
        XCTAssertEqual(Double(probe.position), 2_000, accuracy: 120)
        XCTAssertNil(probe.error)
    }

    @MainActor private func waitForPlayback(_ condition: () -> Bool) async throws {
        let deadline = ContinuousClock.now + .seconds(5)
        while !condition() && ContinuousClock.now < deadline {
            try await Task.sleep(nanoseconds: 20_000_000)
        }
        XCTAssertTrue(condition(), "The expected playback state did not arrive within five seconds")
    }
}

@MainActor func assertIsolatedAudioHost(file: StaticString = #filePath, line: UInt = #line) {
    XCTAssertTrue(LimusicApp.isAudioTestHost, "Audio test host environment was not applied", file: file, line: line)
}
