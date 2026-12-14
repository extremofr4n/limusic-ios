import Foundation

/// Worker-confined, deterministic policy: one immediate reload then one trailing reload/window.
struct WidgetReloadGate {
    static let interval: TimeInterval = 300
    private(set) var lastReload: Date?
    private(set) var pending: Date?
    mutating func request(at now: Date) -> TimeInterval? {
        guard pending == nil else { return nil }
        let delay = lastReload.map { max(0, Self.interval - now.timeIntervalSince($0)) } ?? 0
        if delay == 0 { lastReload = now } else { pending = now.addingTimeInterval(delay) }
        return delay
    }
    mutating func fire(at now: Date) -> Bool {
        guard let deadline = pending, now >= deadline else { return false }
        pending = nil
        lastReload = now
        return true
    }
}

/// Shared latest-value mailbox. Caller supplies serialization/locking.
struct WidgetLatestValue<Value> {
    private var value: Value?
    mutating func replace(with value: Value) { self.value = value }
    mutating func take() -> Value? { defer { value = nil }; return value }
}
