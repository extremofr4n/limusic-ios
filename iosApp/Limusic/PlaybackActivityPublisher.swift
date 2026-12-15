import ActivityKit
import UIKit

@available(iOS 16.1, *)
@MainActor final class PlaybackActivityPublisher {
    static let shared = PlaybackActivityPublisher()

    private typealias State = PlaybackActivityAttributes.ContentState
    private enum Request { case update(State), end }
    private var pending: Request?
    private var updating = false
    private var lastSent: State?

    func submit(_ value: PlaybackActivityAttributes.ContentState?) {
        pending = value.map(Request.update) ?? .end
        if updating { return }
        updating = true
        Task { await drain() }
    }

    private func drain() async {
        while let request = pending {
            pending = nil
            let activities = Activity<PlaybackActivityAttributes>.activities
            switch request {
            case .end:
                for activity in activities {
                    await activity.end(using: nil, dismissalPolicy: .immediate)
                }
                lastSent = nil
            case .update(let state):
                if let activity = activities.first {
                    if Self.needsUpdate(state, after: lastSent) {
                        if #available(iOS 16.2, *) {
                            await activity.update(ActivityContent(state: state, staleDate: .now.addingTimeInterval(3600)))
                        } else {
                            await activity.update(using: state)
                        }
                        lastSent = state
                    }
                    for duplicate in activities.dropFirst() {
                        await duplicate.end(using: nil, dismissalPolicy: .immediate)
                    }
                } else if state.playing && UIApplication.shared.applicationState == .active &&
                            ActivityAuthorizationInfo().areActivitiesEnabled {
                    do {
                        if #available(iOS 16.2, *) {
                            _ = try Activity<PlaybackActivityAttributes>.request(
                                attributes: PlaybackActivityAttributes(),
                                content: ActivityContent(state: state, staleDate: .now.addingTimeInterval(3600)),
                                pushType: nil)
                        } else {
                            _ = try Activity<PlaybackActivityAttributes>.request(
                                attributes: PlaybackActivityAttributes(), contentState: state, pushType: nil)
                        }
                        lastSent = state
                    } catch {
                        // The OS may decline a start due to authorization, device policy, or budget.
                        lastSent = nil
                    }
                }
            }
        }
        updating = false
    }

    static func needsUpdate(
        _ value: PlaybackActivityAttributes.ContentState,
        after lastSent: PlaybackActivityAttributes.ContentState?
    ) -> Bool {
        guard let lastSent else { return true }
        if value.title != lastSent.title || value.artist != lastSent.artist ||
            value.playing != lastSent.playing || value.duration != lastSent.duration ||
            value.rate != lastSent.rate || value.artworkDate != lastSent.artworkDate {
            return true
        }
        let predicted = Double(lastSent.position) +
            (lastSent.playing ? value.capturedAt.timeIntervalSince(lastSent.capturedAt) * lastSent.rate : 0)
        return abs(Double(value.position) - predicted) >= 3
    }
}
