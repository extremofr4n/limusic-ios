import Foundation

/// Matches Android CrossfadeExoPlayerAdapter: outgoing = master*(1-t), incoming = master*t.
public enum LinearCrossfade {
    public static func gains(elapsed: Double, duration: Double, master: Float) -> (Float, Float) {
        guard elapsed.isFinite, duration.isFinite, master.isFinite else { return (0, 0) }
        let t = duration <= 0 ? 1 : min(1, max(0, elapsed / duration))
        let volume = min(1, max(0, master))
        return (volume * Float(1 - t), volume * Float(t))
    }
}
