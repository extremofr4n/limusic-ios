// SPDX-License-Identifier: GPL-3.0-only
import AVFoundation
import AudioToolbox
import ComposeApp
import CoreMedia
import Foundation
import SwiftUI
import UIKit

final class DurationDiagnosticsPresentation: NSObject, ObservableObject, PlaybackDurationDiagnosticsPresenter {
    @Published var isPresented = false

    func show() {
        DispatchQueue.main.async { self.isPresented = true }
    }
}

struct DurationDiagnosticsView: View {
    @Environment(\.dismiss) private var dismiss
    @State private var item: AVPlayerItem?
    @State private var liveReport = "Start playing a track to inspect its duration."
    @State private var mediaReport = "Choose Inspect media to measure the current asset."
    @State private var inspection: Task<Void, Never>?
    @State private var inspecting = false
    @State private var copied = false

    private var report: String {
        let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "unknown"
        let build = Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "unknown"
        let os = ProcessInfo.processInfo.operatingSystemVersion
        return """
        LiMusic playback duration diagnostics
        App version: \(version) (\(build))
        OS version: \(os.majorVersion).\(os.minorVersion).\(os.patchVersion)

        \(liveReport)

        \(mediaReport)
        """
    }

    var body: some View {
        NavigationStack {
            List {
                Section("Current playback") {
                    Text(liveReport).font(.system(.footnote, design: .monospaced))
                }
                Section("Media timeline") {
                    Text(mediaReport).font(.system(.footnote, design: .monospaced))
                    Button("Inspect media", action: inspect)
                        .disabled(item == nil || inspecting)
                    if inspecting { ProgressView() }
                }
                Section {
                    Button(copied ? "Report copied" : "Copy sanitized report") {
                        UIPasteboard.general.string = report
                        copied = true
                    }
                    ShareLink(item: report) { Label("Share sanitized report", systemImage: "square.and.arrow.up") }
                }
            }
            .navigationTitle("Playback duration")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Done") { dismiss() } } }
        }
        .task {
            while !Task.isCancelled {
                refresh()
                do {
                    try await Task.sleep(nanoseconds: 500_000_000)
                } catch {
                    return
                }
            }
        }
        .onDisappear {
            inspection?.cancel()
            inspection = nil
        }
    }

    @MainActor private func refresh() {
        let player = PlaybackDurationDiagnosticsKt.playbackDurationPlayer()
        let current = player?.currentItem
        if current !== item {
            inspection?.cancel()
            inspection = nil
            inspecting = false
            copied = false
            item = current
            mediaReport = "Choose Inspect media to measure the current asset."
        }
        guard let player, let current,
              let timing = PlaybackDurationDiagnosticsKt.playbackDurationReport(item: current) else {
            liveReport = "No active playback item is ready to inspect."
            return
        }
        liveReport = timing + "\n" + [
            "Current playback position: \(DurationMediaInspection.millis(player.currentTime()))",
            "Actual playback rate: \(player.rate)",
            "Native forward playback limit: \(DurationMediaInspection.millis(current.forwardPlaybackEndTime))",
            "Playback clock state: \(clockState(player.timeControlStatus))"
        ].joined(separator: "\n")
    }

    private func clockState(_ status: AVPlayer.TimeControlStatus) -> String {
        switch status {
        case .paused: return "Paused"
        case .waitingToPlayAtSpecifiedRate: return "Waiting"
        case .playing: return "Playing"
        @unknown default: return "Unknown"
        }
    }

    @MainActor private func inspect() {
        guard let selected = item else { return }
        let asset = selected.asset
        mediaReport = "Reading asset timing and format…"
        inspecting = true
        copied = false
        inspection = Task {
            let metadata = await DurationMediaInspection.metadata(asset)
            guard !Task.isCancelled, selected === item else { return }
            if (asset as? AVURLAsset)?.url.isFileURL == true {
                mediaReport = metadata + "\nDecoded audio duration: Measuring local file…"
                let decoded = await DurationMediaInspection.decodeOffMain(asset)
                guard !Task.isCancelled, selected === item else { return }
                mediaReport = metadata + "\n" + decoded
            } else {
                mediaReport = metadata + "\nDecoded audio duration: Available for downloaded or local media"
            }
            inspecting = false
            inspection = nil
        }
    }
}

/// Values in this report are constructed from AVFoundation scalars and fixed text. Never
/// serialize an asset, URL, track title, file path, NSError, or its userInfo.
enum DurationMediaInspection {
    static func millis(_ time: CMTime) -> String {
        millis(CMTimeGetSeconds(time))
    }

    static func millis(_ seconds: Double) -> String {
        guard seconds.isFinite, abs(seconds) < 1e9 else { return "Unavailable" }
        return "\(Int64((seconds * 1000).rounded())) ms"
    }

    static func metadata(_ asset: AVAsset) async -> String {
        async let container = try? asset.load(.duration)
        let tracks = (try? await asset.loadTracks(withMediaType: .audio)) ?? []
        let assetDuration = await container ?? .invalid
        guard let track = tracks.first else {
            return "Container duration: \(millis(assetDuration))\nAudio presentation duration: Unavailable\nSelected audio format: Unavailable"
        }
        async let presentation = try? track.load(.timeRange)
        async let descriptions = try? track.load(.formatDescriptions)
        let range = await presentation
        let formats = await descriptions ?? []
        let format = formats.first.flatMap { description -> String? in
            guard let stream = CMAudioFormatDescriptionGetStreamBasicDescription(description)?.pointee else { return nil }
            let bytes: [UInt8] = [24, 16, 8, 0].map { UInt8(truncatingIfNeeded: stream.mFormatID >> $0) }
            let codec = bytes.allSatisfy { (32...126).contains($0) }
                ? String(decoding: bytes, as: UTF8.self) : String(format: "0x%08x", stream.mFormatID)
            return "\(codec), \(stream.mSampleRate) Hz, \(stream.mChannelsPerFrame) ch"
        }
        return [
            "Container duration: \(millis(assetDuration))",
            "Audio track count: \(tracks.count)",
            "Audio presentation duration: \(millis(range?.duration ?? .invalid))",
            "Audio presentation start: \(millis(range?.start ?? .invalid))",
            "Audio presentation endpoint: \(millis(range?.end ?? .invalid))",
            "Selected audio format: \(format ?? "Unavailable")"
        ].joined(separator: "\n")
    }

    static func decodeOffMain(_ asset: AVAsset) async -> String {
        let task = Task.detached(priority: .utility) { await decodeLocal(asset) }
        return await withTaskCancellationHandler(operation: { await task.value }, onCancel: { task.cancel() })
    }

    private static func decodeLocal(_ asset: AVAsset) async -> String {
        let unavailable = "Decoded audio duration: Unavailable"
        guard (asset as? AVURLAsset)?.url.isFileURL == true,
              let tracks = try? await asset.loadTracks(withMediaType: .audio), tracks.count == 1,
              let reader = try? AVAssetReader(asset: asset) else { return unavailable }
        let output = AVAssetReaderTrackOutput(track: tracks[0], outputSettings: [
            AVFormatIDKey: kAudioFormatLinearPCM,
            AVLinearPCMBitDepthKey: 32,
            AVLinearPCMIsFloatKey: true,
            AVLinearPCMIsNonInterleaved: false
        ])
        guard reader.canAdd(output) else { return unavailable }
        reader.add(output)
        guard !Task.isCancelled, reader.startReading() else { return unavailable }
        defer {
            if reader.status == .reading { reader.cancelReading() }
        }

        let started = ProcessInfo.processInfo.systemUptime
        var decoded = 0.0
        var first: Double?
        var end: Double?
        var largestGap = 0.0
        var lastSound: Double?
        var measuredLevels = true
        while !Task.isCancelled {
            guard ProcessInfo.processInfo.systemUptime - started < 20, decoded < 1800 else {
                return "\(unavailable) (inspection limit reached)"
            }
            guard let buffer = output.copyNextSampleBuffer() else { break }
            let pts = CMTimeGetSeconds(CMSampleBufferGetPresentationTimeStamp(buffer))
            let frames = CMSampleBufferGetNumSamples(buffer)
            guard pts.isFinite, frames > 0,
                  let format = CMSampleBufferGetFormatDescription(buffer),
                  let stream = CMAudioFormatDescriptionGetStreamBasicDescription(format)?.pointee,
                  stream.mSampleRate.isFinite, stream.mSampleRate > 0 else { return unavailable }
            let seconds = Double(frames) / stream.mSampleRate
            if first == nil { first = pts }
            if let end { largestGap = max(largestGap, pts - end) }
            end = max(end ?? pts, pts + seconds)
            decoded += seconds
            if let lastFrame = lastAudibleFrame(buffer, frames: frames, channels: Int(stream.mChannelsPerFrame)) {
                if lastFrame >= 0 {
                    let audibleEnd = pts + Double(lastFrame + 1) / stream.mSampleRate
                    lastSound = max(lastSound ?? audibleEnd, audibleEnd)
                }
            } else {
                measuredLevels = false
            }
        }
        guard !Task.isCancelled, reader.status == .completed, let first, let end else { return unavailable }
        return [
            "Decoded audio duration (PCM frames): \(millis(decoded))",
            "Decoded first presentation timestamp: \(millis(first))",
            "Decoded presentation endpoint: \(millis(end))",
            "Largest gap between decoded buffers: \(millis(largestGap))",
            "Last decoded frame above −60 dBFS: \(millis(measuredLevels ? (lastSound ?? .nan) : .nan))"
        ].joined(separator: "\n")
    }

    private static func lastAudibleFrame(_ buffer: CMSampleBuffer, frames: Int, channels: Int) -> Int? {
        guard channels > 0, channels <= 32, frames <= 262_144,
              let block = CMSampleBufferGetDataBuffer(buffer) else { return nil }
        let count = frames * channels
        guard count <= 262_144 else { return nil }
        let size = count * MemoryLayout<Float>.size
        guard CMBlockBufferGetDataLength(block) == size else { return nil }
        var samples = [Float](repeating: 0, count: count)
        let status = samples.withUnsafeMutableBufferPointer { data -> OSStatus in
            guard let address = data.baseAddress else { return -1 }
            return CMBlockBufferCopyDataBytes(block, atOffset: 0, dataLength: size, destination: address)
        }
        guard status == noErr else { return nil }
        return samples.lastIndex { abs($0) > 0.001 }.map { $0 / channels } ?? -1
    }
}
