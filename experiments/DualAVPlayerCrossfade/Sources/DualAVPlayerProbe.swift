import AVFoundation
import QuartzCore

/// EXPERIMENT ONLY: never included in the production Xcode/Gradle targets.
/// Caller owns resolved items, offline leases, audio session, remote commands and video layer.
@MainActor public final class DualAVPlayerProbe {
    public enum Outcome { case completed, cancelled, stalled }
    private var timer: Timer?
    private var outgoing: AVPlayer?
    private var incoming: AVPlayer?
    private var onFinish: ((Outcome) -> Void)?
    private var began = 0.0
    private var duration = 0.0
    public var master: Float = 1
    public var sleepGain: Float = 1
    public var duckGain: Float = 1

    public init() {}
    @discardableResult
    public func start(outgoing: AVPlayer, incoming: AVPlayer, seconds: Double,
                      finish: @escaping (Outcome) -> Void) -> Bool {
        guard timer == nil, outgoing !== incoming, seconds.isFinite, seconds > 0,
              outgoing.currentItem?.status == .readyToPlay,
              incoming.currentItem?.status == .readyToPlay else { return false }
        self.outgoing = outgoing
        self.incoming = incoming
        self.duration = seconds
        self.began = CACurrentMediaTime()
        self.onFinish = finish
        incoming.volume = 0
        incoming.play()
        timer = Timer.scheduledTimer(withTimeInterval: 0.02, repeats: true) { [weak self] _ in
            Task { @MainActor in self?.tick() }
        }
        return true
    }
    private func tick() {
        guard let outgoing, let incoming else { return }
        let elapsed = CACurrentMediaTime() - began
        if incoming.error != nil || incoming.currentItem?.status == .failed ||
            (elapsed > 0.25 && incoming.timeControlStatus != .playing) {
            end(.stalled); return
        }
        let effective = master * sleepGain * duckGain
        let gain = LinearCrossfade.gains(elapsed: elapsed, duration: duration, master: effective)
        outgoing.volume = gain.0
        incoming.volume = gain.1
        if elapsed >= duration { end(.completed) }
    }
    public func cancel() { end(.cancelled) }
    private func end(_ outcome: Outcome) {
        guard let callback = onFinish else { return }
        timer?.invalidate(); timer = nil
        let gain = LinearCrossfade.gains(elapsed: 0, duration: 1, master: master * sleepGain * duckGain).0
        switch outcome {
        case .completed: outgoing?.pause(); outgoing?.volume = 0; incoming?.volume = gain
        case .cancelled, .stalled: incoming?.pause(); incoming?.volume = 0; outgoing?.volume = gain
        }
        outgoing = nil; incoming = nil; onFinish = nil
        callback(outcome) // Exactly one result; owner decides queue/Now Playing/video promotion.
    }
    deinit { timer?.invalidate() }
}
