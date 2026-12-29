// SPDX-License-Identifier: GPL-3.0-only
import AVFoundation
import ComposeApp

/// Native CI entry points exercise the app's linked processor, never a duplicate Kotlin runtime.
enum NativeAudioDiagnostics {
    static var bootSucceeded: Bool { MainViewControllerKt.nativeStartupSucceeded() }
    static var capabilities: String { NativeAudioEffectsKt.integratedAudioCapabilities() }
    static func installProbeEqualizer() {
        NativeAudioEffectsKt.installNativeEqualizer(renderer: NativeEqualizerHost.shared)
    }
    static func processedFrames(_ item: AVPlayerItem) -> UInt64 { LiAudioEqualizer.processedFrames(for: item) }
    static func configure(_ item: AVPlayerItem, bands: String, preamp: Double,
                          callback: @escaping (String?) -> Void) {
        LiAudioEqualizer.apply(to: item, bands: bands, preamp: preamp, loudnessGain: 1.0, callback: callback)
    }
    static func detach(_ item: AVPlayerItem) { LiAudioEqualizer.detach(item) }
    static func render(_ input: [Float], rate: Double, bands: [Double], preamp: Double) -> [Float]? {
        guard let dsp = LiEQCreate() else { return nil }
        defer { LiEQRelease(dsp) }
        let curve = Array((bands + Array(repeating: 0.0, count: 10)).prefix(10))
        curve.withUnsafeBufferPointer { LiEQConfigure(dsp, $0.baseAddress, preamp) }
        guard LiEQPrepare(dsp, rate, 1) != 0 else { return nil }
        LiEQBeginBuffer(dsp)
        return input.map { LiEQSample(dsp, $0, 0) }
    }
}

final class NativePlayerProbeHandle {
    private let probe: NativePlayerProbe
    init(crossfade: Bool = true, nativeQueue: Bool = false) {
        probe = NativeAudioEffectsKt.createNativePlayerProbe(crossfade: crossfade, nativeQueue: nativeQueue)
    }
    var position: Int64 { probe.position }
    var nextPosition: Int64 { probe.nextPosition }
    var index: Int32 { probe.index }
    var overlapping: Bool { probe.overlapping }
    var transitions: Int32 { probe.transitions }
    var error: String? { probe.error }
    var activeItem: AVPlayerItem? { probe.activeItem }
    var standbyItem: AVPlayerItem? { probe.standbyItem }
    var standbyUsesNativeQueue: Bool { probe.standbyUsesNativeQueue }
    var standbyReady: Bool { probe.standbyReady }
    var activeFrames: UInt64 { probe.activeItem.map { LiAudioEqualizer.processedFrames(for: $0) } ?? 0 }
    var incomingFrames: UInt64 { probe.standbyItem.map { LiAudioEqualizer.processedFrames(for: $0) } ?? 0 }
    func start(_ url: URL) { probe.start(url: url.absoluteString) }
    func enableReferenceEqualizer() { probe.enableReferenceEqualizer() }
    func pause() { probe.pause() }
    func play() { probe.play() }
    func next() { probe.next() }
    func replaceUpcoming(_ url: URL) { probe.replaceUpcoming(url: url.absoluteString) }
    func append(_ url: URL) { probe.append(url: url.absoluteString) }
    func seek(_ position: Int64) { probe.seek(positionMs: position) }
    func close() { probe.close() }
}
