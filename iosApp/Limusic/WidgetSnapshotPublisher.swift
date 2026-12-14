import ComposeApp
import UIKit
import WidgetKit

final class WidgetSnapshotPublisher: NSObject, NowPlayingWidgetObserver {
    static let shared = WidgetSnapshotPublisher()

    private let worker = DispatchQueue(label: "Limusic widget snapshot", qos: .utility)
    private var lastTitle: String?
    private var lastArtist: String?
    private var lastImage: UIImage?
    private var lastWrite = Date.distantPast
    private var lastReload = Date.distantPast
    private var reloadScheduled = false

    func update(title: String?, artist: String?, artwork: UIImage?) {
        worker.async { self.save(title: title, artist: artist, artwork: artwork) }
    }

    private func save(title: String?, artist: String?, artwork: UIImage?) {
        let now = Date()
        guard title != lastTitle || artist != lastArtist || artwork !== lastImage ||
            now.timeIntervalSince(lastWrite) >= WidgetSnapshot.lifetime / 2 else { return }
        let files = FileManager.default
        guard let container = files.containerURL(forSecurityApplicationGroupIdentifier: WidgetSnapshot.group) else {
            return
        }
        let folder = container.appendingPathComponent(WidgetSnapshot.directory, isDirectory: true)
        let file = folder.appendingPathComponent(WidgetSnapshot.filename)

        do {
            if let snapshot = WidgetSnapshot(title: title, artist: artist,
                                             artwork: artwork.flatMap(thumbnail), date: now) {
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
        lastWrite = now
        requestReload(now: now)
    }

    private func thumbnail(_ image: UIImage) -> Data? {
        let width = image.size.width
        let height = image.size.height
        guard width.isFinite, height.isFinite, width > 0, height > 0 else { return nil }
        let scale = min(1, 216 / max(width, height))
        let size = CGSize(width: max(1, width * scale), height: max(1, height * scale))
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = true
        let renderer = UIGraphicsImageRenderer(size: size, format: format)
        return renderer.jpegData(withCompressionQuality: 0.75) { _ in
            image.draw(in: CGRect(origin: .zero, size: size))
        }
    }

    private func requestReload(now: Date) {
        guard !reloadScheduled else { return }
        let delay = 300 - now.timeIntervalSince(lastReload)
        if delay <= 0 {
            lastReload = now
            WidgetCenter.shared.reloadTimelines(ofKind: WidgetSnapshot.kind)
        } else {
            reloadScheduled = true
            worker.asyncAfter(deadline: .now() + delay) {
                self.reloadScheduled = false
                self.requestReload(now: Date())
            }
        }
    }
}
