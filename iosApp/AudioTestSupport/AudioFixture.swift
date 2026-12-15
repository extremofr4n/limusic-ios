// SPDX-License-Identifier: GPL-3.0-only
import AVFoundation
import AVFAudio
import Foundation
import XCTest

func audioFixture() throws -> URL {
    let url = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".caf")
    let format = try XCTUnwrap(AVAudioFormat(standardFormatWithSampleRate: 48000, channels: 1))
    let buffer = try XCTUnwrap(AVAudioPCMBuffer(pcmFormat: format, frameCapacity: 192000))
    buffer.frameLength = 192000
    let samples = try XCTUnwrap(buffer.floatChannelData)[0]
    for i in 0..<192000 { samples[i] = Float(0.05 * sin(2 * .pi * 1000 * Double(i) / 48000)) }
    let file = try AVAudioFile(forWriting: url, settings: format.settings)
    do {
        try file.write(from: buffer)
    } catch {
        try? FileManager.default.removeItem(at: url)
        throw error
    }
    return url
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
