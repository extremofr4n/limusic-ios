import ActivityKit
import SwiftUI
import UIKit
import WidgetKit

@available(iOS 16.1, *)
struct NowPlayingLiveActivity: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: PlaybackActivityAttributes.self) { context in
            presentation(context.state)
                .padding()
                .widgetURL(WidgetSnapshot.openURL)
        } dynamicIsland: { context in
            DynamicIsland {
                DynamicIslandExpandedRegion(.leading) { cover(context.state).frame(width: 38, height: 38) }
                DynamicIslandExpandedRegion(.center) { labels(context.state) }
                DynamicIslandExpandedRegion(.bottom) { transport(context.state) }
            } compactLeading: {
                Image(systemName: context.state.playing ? "waveform" : "pause.fill")
            } compactTrailing: {
                Image(systemName: "music.note")
            } minimal: {
                Image(systemName: context.state.playing ? "waveform" : "music.note")
            }
            .widgetURL(WidgetSnapshot.openURL)
        }
    }

    private func presentation(_ state: PlaybackActivityAttributes.ContentState) -> some View {
        HStack {
            cover(state).frame(width: 42, height: 42)
            VStack(alignment: .leading) {
                labels(state)
                transport(state)
            }
        }
    }

    private func cover(_ state: PlaybackActivityAttributes.ContentState) -> some View {
        let snapshot = WidgetSnapshot.cached()
        let picture = snapshot?.title == state.title && snapshot?.artist == state.artist && snapshot?.date == state.artworkDate
            ? snapshot?.artwork.flatMap { UIImage(data: $0) } : nil
        return Group {
            if let picture { Image(uiImage: picture).resizable().scaledToFill() }
            else { Image(systemName: "music.note") }
        }
        .clipShape(RoundedRectangle(cornerRadius: 6))
        .privacySensitive()
    }

    private func labels(_ state: PlaybackActivityAttributes.ContentState) -> some View {
        VStack(alignment: .leading) {
            Text(state.title).font(.headline).lineLimit(1)
            if let artist = state.artist { Text(artist).font(.caption).lineLimit(1) }
        }
        .privacySensitive()
    }

    @ViewBuilder private func transport(_ state: PlaybackActivityAttributes.ContentState) -> some View {
        if state.duration > 0 {
            if state.playing && state.rate > 0 {
                let speed = max(state.rate, 0.1)
                let start = state.capturedAt.addingTimeInterval(-Double(state.position) / speed)
                ProgressView(timerInterval: start...start.addingTimeInterval(Double(state.duration) / speed), countsDown: false)
            } else {
                ProgressView(value: Double(state.position), total: Double(state.duration))
            }
        }
        if #available(iOS 17.0, *) {
            PlaybackIntentButtons(playing: state.playing, includePrevious: true)
        }
    }
}
