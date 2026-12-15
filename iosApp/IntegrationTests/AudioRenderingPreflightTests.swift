// SPDX-License-Identifier: GPL-3.0-only
import AVFoundation
import Foundation
import XCTest
@testable import Limusic

final class AudioRenderingPreflightTests: XCTestCase {
    @MainActor func testLocalFixtureRendersWithoutLimusicAudioCode() async throws {
        continueAfterFailure = false
        assertIsolatedAudioHost()
        let url = try audioFixture()
        defer { try? FileManager.default.removeItem(at: url) }
        let file = try AVAudioFile(forReading: url)
        XCTAssertEqual(file.length, 192_000)
        XCTAssertEqual(file.fileFormat.sampleRate, 48_000)
        XCTAssertEqual(file.fileFormat.channelCount, 1)

        markPreflightStage("session_activation")
        do {
            try activateFixturePlaybackSession()
        } catch {
            XCTFail("preflight stage=session_activation failed error=\(error as NSError)")
            return
        }
        logAudioSession("preflight stage=session_activation passed")
        defer { try? AVAudioSession.sharedInstance().setActive(false) }
        defer { logAudioSession("preflight teardown") }
        try await checkPlayback(item: AVPlayerItem(url: url), tap: nil)

        let asset = AVURLAsset(url: url)
        let tracks = try await asset.loadTracks(withMediaType: .audio)
        XCTAssertEqual(tracks.count, 1)
        let track = try XCTUnwrap(tracks.first)
        let item = AVPlayerItem(asset: asset)
        let tap = AudioPreflightTap()
        let status = tap.attach(to: item, track: track)
        XCTAssertEqual(status, 0, "preflight stage=attach_passthrough OSStatus=\(status)")
        try await checkPlayback(item: item, tap: tap)
    }

    @MainActor private func checkPlayback(item: AVPlayerItem, tap: AudioPreflightTap?) async throws {
        let stage = tap == nil ? "plain_player" : "passthrough_tap"
        markPreflightStage(stage)
        let player = AVPlayer(playerItem: item)
        defer {
            player.pause()
            player.replaceCurrentItem(with: nil)
        }
        player.play()
        let deadline = ContinuousClock.now + .seconds(5)
        while ContinuousClock.now < deadline {
            if item.status == .failed || player.status == .failed || (tap?.sourceStatus ?? 0) != 0 { break }
            if player.timeControlStatus == .playing && player.currentTime().seconds >= 0.15 &&
                (tap.map { $0.frames >= 1024 } ?? true) &&
                !AVAudioSession.sharedInstance().currentRoute.outputs.isEmpty {
                logAudioSession("preflight stage=\(stage) passed frames=\(tap?.frames ?? 0)")
                return
            }
            try await Task.sleep(nanoseconds: 50_000_000)
        }
        XCTFail("""
            preflight stage=\(stage) failed position=\(player.currentTime().seconds) \
            frames=\(tap?.frames ?? 0) tapStatus=\(tap?.sourceStatus ?? 0) \
            playerStatus=\(player.status.rawValue) itemStatus=\(item.status.rawValue) \
            timeControl=\(player.timeControlStatus.rawValue) waiting=\(player.reasonForWaitingToPlay?.rawValue ?? "none") \
            playerError=\(String(describing: player.error as NSError?)) \
            itemError=\(String(describing: item.error as NSError?))
            """)
    }

    private func markPreflightStage(_ stage: String) {
        FileHandle.standardError.write(Data("LiMusic preflight stage=\(stage) started\n".utf8))
    }
}

@MainActor func assertIsolatedAudioHost(file: StaticString = #filePath, line: UInt = #line) {
    XCTAssertTrue(LimusicApp.isAudioTestHost, "Audio test host environment was not applied", file: file, line: line)
}

@MainActor func activateFixturePlaybackSession() throws {
    let session = AVAudioSession.sharedInstance()
    logAudioSession("before activation")
    do {
        try session.setCategory(.playback, mode: .default, options: [])
        try session.setActive(true)
    } catch {
        let error = error as NSError
        logAudioSession("session setup failed domain=\(error.domain) code=\(error.code)")
        throw error
    }
    logAudioSession("after activation")
}

@MainActor func logAudioSession(_ stage: String) {
    let session = AVAudioSession.sharedInstance()
    let outputs = session.currentRoute.outputs.map { "\($0.portType.rawValue):\($0.portName)" }
    print("Audio \(stage) category=\(session.category.rawValue) mode=\(session.mode.rawValue) "
        + "outputs=\(outputs) rate=\(session.sampleRate) bufferSeconds=\(session.ioBufferDuration) "
        + "channels=\(session.outputNumberOfChannels) outputLatency=\(session.outputLatency)")
}
