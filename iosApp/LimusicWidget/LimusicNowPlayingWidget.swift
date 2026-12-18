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
        completion(NowPlayingEntry(date: Date(), snapshot: context.isPreview ? nil : read(now: Date())))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<NowPlayingEntry>) -> Void) {
        let now = Date()
        let snapshot = read(now: now)
        var entries = [NowPlayingEntry(date: now, snapshot: snapshot)]
        if let snapshot {
            entries.append(NowPlayingEntry(date: snapshot.expiresAt, snapshot: nil))
        }
        completion(Timeline(entries: entries, policy: .after(now.addingTimeInterval(15 * 60))))
    }

    private func read(now: Date) -> WidgetSnapshot? {
        guard let container = FileManager.default.containerURL(
            forSecurityApplicationGroupIdentifier: WidgetSnapshot.group
        ) else { return nil }
        let file = container.appendingPathComponent(WidgetSnapshot.directory, isDirectory: true)
            .appendingPathComponent(WidgetSnapshot.filename)
        guard let handle = try? FileHandle(forReadingFrom: file) else { return nil }
        defer { try? handle.close() }
        guard let data = try? handle.read(upToCount: WidgetSnapshot.fileLimit + 1) else { return nil }
        return WidgetSnapshot.decode(data, now: now)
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
                    labels
                }
            } else {
                HStack(spacing: 14) {
                    cover.frame(width: 86, height: 86).clipShape(RoundedRectangle(cornerRadius: 10))
                    labels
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

@main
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
