import SwiftUI
import UIKit
import WidgetKit

private struct NowPlayingEntry: TimelineEntry {
    let date: Date
    let snapshot: WidgetSnapshot?
}

private struct NowPlayingProvider: TimelineProvider {
    func placeholder(in context: Context) -> NowPlayingEntry {
        NowPlayingEntry(date: Date(), snapshot: nil)
    }

    func getSnapshot(in context: Context, completion: @escaping (NowPlayingEntry) -> Void) {
        completion(NowPlayingEntry(date: Date(), snapshot: context.isPreview ? nil : WidgetSnapshot.cached()))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<NowPlayingEntry>) -> Void) {
        let now = Date()
        let snapshot = WidgetSnapshot.cached(now: now)
        var entries = [NowPlayingEntry(date: now, snapshot: snapshot)]
        if let snapshot {
            entries.append(NowPlayingEntry(date: snapshot.expiresAt, snapshot: nil))
        }
        completion(Timeline(entries: entries, policy: .after(now.addingTimeInterval(15 * 60))))
    }


}

private struct NowPlayingView: View {
    @Environment(\.widgetFamily) private var family
    let entry: NowPlayingEntry

    var body: some View {
        Group {
            if family == .systemSmall {
                VStack(alignment: .leading, spacing: 8) {
                    cover.frame(width: 50, height: 50).clipShape(RoundedRectangle(cornerRadius: 10))
                    VStack(alignment: .leading, spacing: 5) {
                        labels
                        if #available(iOS 17.0, *), let playing = entry.snapshot?.playing {
                            PlaybackIntentButtons(playing: playing, includePrevious: family == .systemMedium)
                        }
                    }
                }
            } else {
                HStack(spacing: 14) {
                    cover.frame(width: 86, height: 86).clipShape(RoundedRectangle(cornerRadius: 10))
                    VStack(alignment: .leading, spacing: 5) {
                        labels
                        if #available(iOS 17.0, *), let playing = entry.snapshot?.playing {
                            PlaybackIntentButtons(playing: playing, includePrevious: family == .systemMedium)
                        }
                    }
                }
            }
        }
        .padding()
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        .widgetURL(WidgetSnapshot.openURL)
    }

    private var cover: some View {
        ZStack {
            RoundedRectangle(cornerRadius: 10).fill(Color.accentColor.opacity(0.13))
            if let data = entry.snapshot?.artwork, let image = UIImage(data: data) {
                Image(uiImage: image).resizable().scaledToFill().privacySensitive()
            } else {
                Image(systemName: "music.note").imageScale(.large).foregroundStyle(Color.accentColor)
            }
        }
        .accessibilityHidden(true)
    }

    private var labels: some View {
        VStack(alignment: .leading, spacing: 4) {
            if let snapshot = entry.snapshot {
                Text(snapshot.title).font(.headline).lineLimit(2).privacySensitive()
                if let artist = snapshot.artist {
                    Text(artist).font(.subheadline).foregroundStyle(.secondary)
                        .lineLimit(1).privacySensitive()
                }
            } else {
                Text("Limusic").font(.headline)
                Text("Open Limusic").font(.subheadline).foregroundStyle(.secondary)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

private struct LockScreenNowPlayingView: View {
    @Environment(\.widgetFamily) private var family
    let entry: NowPlayingEntry

    var body: some View {
        Group {
            switch family {
            case .accessoryCircular:
                ZStack {
                    AccessoryWidgetBackground()
                    if #available(iOS 17.0, *), let playing = entry.snapshot?.playing {
                        Button(intent: NowPlayingTransportIntent(playing ? .pause : .play)) {
                            Image(systemName: playing ? "pause.fill" : "play.fill")
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(playing ? Text("Pause") : Text("Play"))
                    } else {
                        Image(systemName: entry.snapshot?.playing == true ? "waveform" : "music.note")
                    }
                }
            case .accessoryInline:
                if let snapshot = entry.snapshot {
                    Label(snapshot.title, systemImage: snapshot.playing == true ? "waveform" : "music.note")
                        .privacySensitive()
                } else {
                    Label("Limusic", systemImage: "music.note")
                }
            default:
                HStack(spacing: 5) {
                    if let data = entry.snapshot?.artwork, let image = UIImage(data: data) {
                        Image(uiImage: image).resizable().scaledToFill()
                            .frame(width: 26, height: 26).clipped().privacySensitive().accessibilityHidden(true)
                    }
                    VStack(alignment: .leading, spacing: 1) {
                        Text(entry.snapshot?.title ?? "Limusic").font(.headline).lineLimit(1).privacySensitive()
                        if let artist = entry.snapshot?.artist {
                            Text(artist).font(.caption).lineLimit(1).privacySensitive()
                        }
                        if let snapshot = entry.snapshot, let position = snapshot.position, let duration = snapshot.duration {
                            if snapshot.playing == true, let rate = snapshot.rate, rate > 0, rate <= 4 {
                                let start = snapshot.date.addingTimeInterval(-position / rate)
                                ProgressView(timerInterval: start...start.addingTimeInterval(duration / rate), countsDown: false)
                                    .labelsHidden().privacySensitive()
                            } else {
                                ProgressView(value: position, total: duration).labelsHidden().privacySensitive()
                            }
                        }
                    }
                    Spacer(minLength: 0)
                    if #available(iOS 17.0, *), let playing = entry.snapshot?.playing {
                        Button(intent: NowPlayingTransportIntent(playing ? .pause : .play)) {
                            Image(systemName: playing ? "pause.fill" : "play.fill")
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(playing ? Text("Pause") : Text("Play"))
                    }
                }
            }
        }
        .widgetURL(WidgetSnapshot.openURL)
    }
}

struct LockScreenNowPlayingWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: WidgetSnapshot.accessoryKind, provider: NowPlayingProvider()) { entry in
            if #available(iOS 17.0, *) {
                LockScreenNowPlayingView(entry: entry).containerBackground(.clear, for: .widget)
            } else {
                LockScreenNowPlayingView(entry: entry)
            }
        }
        .configurationDisplayName("Limusic on Lock Screen")
        .description("See your current track and control playback.")
        .supportedFamilies([.accessoryCircular, .accessoryRectangular, .accessoryInline])
    }
}

@main
struct LimusicWidgetBundle: WidgetBundle {
    var body: some Widget {
        LimusicNowPlayingWidget()
        LockScreenNowPlayingWidget()
        if #available(iOS 16.1, *) {
            NowPlayingLiveActivity()
        }
    }
}

struct LimusicNowPlayingWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: WidgetSnapshot.kind, provider: NowPlayingProvider()) { entry in
            if #available(iOS 17.0, *) {
                NowPlayingView(entry: entry)
                    .containerBackground(Color(uiColor: .secondarySystemBackground), for: .widget)
            } else {
                NowPlayingView(entry: entry)
                    .background(Color(uiColor: .secondarySystemBackground))
            }
        }
        .configurationDisplayName("Now Playing")
        .description("See the current track and open Limusic.")
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}
