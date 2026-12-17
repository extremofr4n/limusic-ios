// SPDX-License-Identifier: GPL-3.0-only
import AVFoundation
import ComposeApp
import Foundation

/// Runs after playback starts. Streaming inspection is for suspect progressive renditions only.
final class PlaybackTimingHost: NSObject, PlaybackTimingAnalyzer {
    static let shared = PlaybackTimingHost()

    func measure(asset: AVAsset, remote: Bool, result: PlaybackTimingResult) -> PlaybackTimingRequest {
        let task = Task.detached(priority: .utility) {
            let end = await Self.endpoint(asset, remote: remote)
            result.completed(endMs: Task.isCancelled ? 0 : end)
        }
        return TimingRequest(task)
    }

    private static func endpoint(_ asset: AVAsset, remote: Bool) async -> Int64 {
        guard let url = (asset as? AVURLAsset)?.url else { return 0 }
        if url.isFileURL {
            return await DurationMediaInspection.decodeLocal(asset)?.endpointMs ?? 0
        }
        guard remote, url.scheme == "https",
              let local = await TimingRenditionDownload.fetch(url) else { return 0 }
        defer { try? FileManager.default.removeItem(at: local) }
        guard !Task.isCancelled else { return 0 }
        let downloaded = AVURLAsset(url: local, options: [AVURLAssetPreferPreciseDurationAndTimingKey: true])
        return await DurationMediaInspection.decodeLocal(downloaded)?.endpointMs ?? 0
    }

    private final class TimingRequest: NSObject, PlaybackTimingRequest {
        private let task: Task<Void, Never>
        init(_ task: Task<Void, Never>) { self.task = task }
        func cancel() { task.cancel() }
    }
}

/// A separately bounded, ephemeral read of the exact signed rendition. Require a complete 200
/// response with matching byte length before presenting it to the decoder.
private final class TimingRenditionDownload: NSObject, URLSessionDownloadDelegate, @unchecked Sendable {
    // Foundation delivers callbacks on this session's default serial delegate queue.
    private static let maxBytes: Int64 = 24 * 1024 * 1024
    private let completion: CheckedContinuation<URL?, Never>
    private var file: URL?

    private init(_ completion: CheckedContinuation<URL?, Never>) {
        self.completion = completion
    }

    static func fetch(_ url: URL) async -> URL? {
        let coordinator = DownloadCancellation()
        return await withTaskCancellationHandler(operation: {
            await withCheckedContinuation { completion in
                let config = URLSessionConfiguration.ephemeral
                config.timeoutIntervalForRequest = 10
                config.timeoutIntervalForResource = 35
                config.httpCookieStorage = nil
                config.urlCache = nil
                config.urlCredentialStorage = nil
                let delegate = TimingRenditionDownload(completion)
                let session = URLSession(configuration: config, delegate: delegate, delegateQueue: nil)
                var request = URLRequest(url: url)
                request.setValue("identity", forHTTPHeaderField: "Accept-Encoding")
                let task = session.downloadTask(with: request)
                task.resume()
                coordinator.install(session)
            }
        }, onCancel: { coordinator.cancel() })
    }

    func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask,
                    didWriteData bytesWritten: Int64, totalBytesWritten: Int64,
                    totalBytesExpectedToWrite: Int64) {
        if totalBytesWritten > Self.maxBytes || totalBytesExpectedToWrite > Self.maxBytes {
            downloadTask.cancel()
        }
    }

    func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask,
                    didFinishDownloadingTo location: URL) {
        guard let response = downloadTask.response as? HTTPURLResponse,
              response.statusCode == 200, response.url?.scheme == "https",
              response.value(forHTTPHeaderField: "Content-Range") == nil,
              let size = (try? location.resourceValues(forKeys: [.fileSizeKey]))?.fileSize,
              size > 0, Int64(size) <= Self.maxBytes, Int64(size) == response.expectedContentLength else { return }
        let destination = FileManager.default.temporaryDirectory
            .appendingPathComponent("duration-\(UUID().uuidString).m4a")
        do {
            try FileManager.default.moveItem(at: location, to: destination)
            file = destination
        } catch { }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        if error != nil, let file { try? FileManager.default.removeItem(at: file) }
        completion.resume(returning: error == nil ? file : nil)
        session.finishTasksAndInvalidate()
    }
}

private final class DownloadCancellation: @unchecked Sendable {
    private let lock = NSLock()
    private var session: URLSession?
    private var cancelled = false

    func install(_ session: URLSession) {
        lock.lock()
        if cancelled {
            lock.unlock()
            session.invalidateAndCancel()
        } else {
            self.session = session
            lock.unlock()
        }
    }

    func cancel() {
        lock.lock()
        cancelled = true
        let current = session
        session = nil
        lock.unlock()
        current?.invalidateAndCancel()
    }
}
