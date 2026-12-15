import ComposeApp
import UIKit
import WidgetKit

final class WidgetSnapshotPublisher: NSObject, NowPlayingWidgetObserver {
    static let shared = WidgetSnapshotPublisher()

    private let worker = DispatchQueue(label: "Limusic widget snapshot", qos: .utility)
    private var lastTitle: String?
    private var lastArtist: String?
    private var lastImage: UIImage?
    private var lastPlaying = false
    private var lastWrite = Date.distantPast
    private var reloadGate = WidgetReloadGate()
    private let inputLock = NSLock()
    private var pendingInput = WidgetLatestValue<(String?, String?, UIImage?, Bool)>()
    private var saveScheduled = false

    func update(title: String?, artist: String?, artwork: UIImage?, playing: Bool,
                elapsedSeconds: Double, durationSeconds: Double, playbackRate: Double,
                liveActivityEnabled: Bool) {
        if #available(iOS 16.1, *) {
            let display = WidgetSnapshot(title: title, artist: artist, artwork: nil, playing: playing)
            let duration = Int(durationSeconds.isFinite ? min(max(durationSeconds, 0), 86_400) : 0)
            let position = Int(elapsedSeconds.isFinite ? min(max(elapsedSeconds, 0), Double(duration)) : 0)
            let state = display.map {
                PlaybackActivityAttributes.ContentState(title: $0.title, artist: $0.artist,
                    playing: playing, position: position, duration: duration,
                    rate: playbackRate.isFinite ? playbackRate : 0, capturedAt: Date())
            }
            Task { @MainActor in
                PlaybackActivityPublisher.shared.submit(liveActivityEnabled ? state : nil)
            }
        }
        // Keep only the newest pending input, rather than queueing every decoded cover.
        inputLock.lock()
        pendingInput.replace(with: (title, artist, artwork, playing))
        let schedule = !saveScheduled
        saveScheduled = true
        inputLock.unlock()
        guard schedule else { return }
        worker.asyncAfter(deadline: .now() + 0.1) {
            self.inputLock.lock()
            let input = self.pendingInput.take()
            self.saveScheduled = false
            self.inputLock.unlock()
            if let input { self.save(title: input.0, artist: input.1, artwork: input.2, playing: input.3) }
        }
    }

    private func save(title: String?, artist: String?, artwork: UIImage?, playing: Bool) {
        let now = Date()
        guard title != lastTitle || artist != lastArtist || artwork !== lastImage || playing != lastPlaying ||
            now.timeIntervalSince(lastWrite) >= WidgetSnapshot.lifetime / 2 else { return }
        let files = FileManager.default
        guard let container = files.containerURL(forSecurityApplicationGroupIdentifier: WidgetSnapshot.group) else {
            return
        }
        let folder = container.appendingPathComponent(WidgetSnapshot.directory, isDirectory: true)
        let file = folder.appendingPathComponent(WidgetSnapshot.filename)

        do {
            if let snapshot = WidgetSnapshot(title: title, artist: artist,
                                             artwork: artwork.flatMap(thumbnail), playing: playing, date: now) {
                try files.createDirectory(at: folder, withIntermediateDirectories: true)
                var values = URLResourceValues()
                values.isExcludedFromBackup = true
                var folderURL = folder
                try folderURL.setResourceValues(values)
                let encoded = try JSONEncoder().encode(snapshot)
                guard encoded.count <= WidgetSnapshot.fileLimit else { return }
                try encoded.write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            } else if files.fileExists(atPath: file.path) {
                try files.removeItem(at: file)
            }
        } catch {
            // App Group provisioning and protected storage can be unavailable.
            return
        }
        lastTitle = title
        lastArtist = artist
        lastImage = artwork
        lastPlaying = playing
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

    private func requestReload(now: Date) {
        guard let delay = reloadGate.request(at: now) else { return }
        if delay == 0 {
            WidgetCenter.shared.reloadTimelines(ofKind: WidgetSnapshot.kind)
        } else {
            worker.asyncAfter(deadline: .now() + delay) {
                if self.reloadGate.fire(at: Date()) {
                    WidgetCenter.shared.reloadTimelines(ofKind: WidgetSnapshot.kind)
                }
            }
        }
    }
}
