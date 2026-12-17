import ComposeApp
import UIKit
import WidgetKit

final class WidgetSnapshotPublisher: NSObject, NowPlayingWidgetObserver {
    static let shared = WidgetSnapshotPublisher()

    private struct Input {
        let title: String?
        let artist: String?
        let artwork: UIImage?
        let playing: Bool
        let elapsed: Double
        let duration: Double
        let rate: Double
        let liveActivityEnabled: Bool
        let capturedAt = Date()
    }

    private let worker = DispatchQueue(label: "Limusic widget snapshot", qos: .utility)
    private var lastTitle: String?
    private var lastArtist: String?
    private var lastImage: UIImage?
    private var lastPlaying = false
    private var lastPosition: Double?
    private var lastRate: Double?
    private var lastDuration: Double?
    private var lastWrite = Date.distantPast
    private var artworkDate: Date?
    private var reloadGate = WidgetReloadGate()
    private let inputLock = NSLock()
    private var pendingInput = WidgetLatestValue<Input>()
    private var saveScheduled = false

    func update(title: String?, artist: String?, artwork: UIImage?, playing: Bool,
                elapsedSeconds: Double, durationSeconds: Double, playbackRate: Double,
                liveActivityEnabled: Bool) {
        // Keep only the newest pending input, rather than queueing every decoded cover.
        inputLock.lock()
        pendingInput.replace(with: Input(title: title, artist: artist, artwork: artwork, playing: playing,
            elapsed: elapsedSeconds, duration: durationSeconds, rate: playbackRate, liveActivityEnabled: liveActivityEnabled))
        let schedule = !saveScheduled
        saveScheduled = true
        inputLock.unlock()
        guard schedule else { return }
        worker.asyncAfter(deadline: .now() + 0.1) {
            self.inputLock.lock()
            let input = self.pendingInput.take()
            self.saveScheduled = false
            self.inputLock.unlock()
            if let input {
                self.save(input)
                if #available(iOS 16.1, *) { self.publishActivity(input) }
            }
        }
    }

    @available(iOS 16.1, *)
    private func publishActivity(_ input: Input) {
        let display = WidgetSnapshot(title: input.title, artist: input.artist, artwork: nil, playing: input.playing)
        let duration = Int(input.duration.isFinite ? min(max(input.duration, 0), 86_400) : 0)
        let position = Int(input.elapsed.isFinite ? min(max(input.elapsed, 0), Double(duration)) : 0)
        let state = display.map {
            PlaybackActivityAttributes.ContentState(title: $0.title, artist: $0.artist,
                playing: input.playing, position: position, duration: duration,
                rate: input.rate.isFinite ? input.rate : 0, capturedAt: input.capturedAt, artworkDate: artworkDate)
        }
        let activity = input.liveActivityEnabled ? state : nil
        Task { @MainActor in PlaybackActivityPublisher.shared.submit(activity) }
    }

    private func save(_ input: Input) {
        let (title, artist, artwork, playing) = (input.title, input.artist, input.artwork, input.playing)
        let now = input.capturedAt
        let observed = input.elapsed.isFinite ? input.elapsed : 0
        let rate = input.rate.isFinite ? input.rate : 0
        let duration = input.duration.isFinite ? input.duration : 0
        let predicted = (lastPosition ?? 0) + (lastPlaying ? now.timeIntervalSince(lastWrite) * (lastRate ?? 0) : 0)
        let discontinuity = lastPosition != nil && abs(predicted - observed) > 10
        guard title != lastTitle || artist != lastArtist || artwork !== lastImage || playing != lastPlaying ||
            lastRate != rate || lastDuration != duration || discontinuity || now.timeIntervalSince(lastWrite) >= WidgetSnapshot.lifetime / 2 else { return }
        let files = FileManager.default
        guard let container = files.containerURL(forSecurityApplicationGroupIdentifier: WidgetSnapshot.group) else {
            return
        }
        let folder = container.appendingPathComponent(WidgetSnapshot.directory, isDirectory: true)
        let file = folder.appendingPathComponent(WidgetSnapshot.filename)

        do {
            if let snapshot = WidgetSnapshot(title: title, artist: artist,
                                             artwork: artwork.flatMap(thumbnail), playing: playing, date: now,
                                             position: observed, duration: duration, rate: rate) {
                try files.createDirectory(at: folder, withIntermediateDirectories: true)
                var values = URLResourceValues()
                values.isExcludedFromBackup = true
                var folderURL = folder
                try folderURL.setResourceValues(values)
                let encoded = try JSONEncoder().encode(snapshot)
                guard encoded.count <= WidgetSnapshot.fileLimit else { return }
                try encoded.write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
                artworkDate = snapshot.artwork == nil ? nil : snapshot.date
            } else {
                if files.fileExists(atPath: file.path) { try files.removeItem(at: file) }
                artworkDate = nil
            }
        } catch {
            // App Group provisioning and protected storage can be unavailable.
            return
        }
        lastTitle = title
        lastArtist = artist
        lastImage = artwork
        lastPlaying = playing
        lastPosition = observed
        lastRate = rate
        lastDuration = duration
        lastWrite = now
        requestReload(now: now)
    }

    func thumbnail(_ image: UIImage) -> Data? {
        let width = image.size.width
        let height = image.size.height
        guard width.isFinite, height.isFinite, width > 0, height > 0 else { return nil }
        // A bounded number of attempts. Never embed an over-budget JPEG or upscale.
        for edge in [CGFloat(216), CGFloat(144), CGFloat(96)] {
            let scale = min(1, edge / max(width, height))
            let size = CGSize(width: max(1, width * scale), height: max(1, height * scale))
            let format = UIGraphicsImageRendererFormat()
            format.scale = 1
            format.opaque = true
            let renderer = UIGraphicsImageRenderer(size: size, format: format)
            for quality in [CGFloat(0.75), CGFloat(0.5), CGFloat(0.3)] {
                let bytes = renderer.jpegData(withCompressionQuality: quality) { _ in
                    image.draw(in: CGRect(origin: .zero, size: size))
                }
                if bytes.count <= WidgetSnapshot.artworkLimit { return bytes }
            }
        }
        return nil
    }

    private static func reloadNowPlayingWidgets() {
        WidgetCenter.shared.reloadTimelines(ofKind: WidgetSnapshot.kind)
        WidgetCenter.shared.reloadTimelines(ofKind: WidgetSnapshot.accessoryKind)
    }

    private func requestReload(now: Date) {
        guard let delay = reloadGate.request(at: now) else { return }
        if delay == 0 {
            Self.reloadNowPlayingWidgets()
        } else {
            worker.asyncAfter(deadline: .now() + delay) {
                if self.reloadGate.fire(at: Date()) {
                    Self.reloadNowPlayingWidgets()
                }
            }
        }
    }
}
