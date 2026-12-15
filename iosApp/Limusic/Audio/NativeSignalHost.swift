import AVFoundation
import ComposeApp
import Foundation

final class NativeSignalHost: NSObject, NativeSignalAnalyzer {
    static let shared = NativeSignalHost()
    private let worker = DispatchQueue(label: "Limusic downloaded audio analysis", qos: .utility)

    func measure(path: String, result: NativeSignalResult) {
        worker.async {
            guard !ProcessInfo.processInfo.isLowPowerModeEnabled,
                  let file = try? AVAudioFile(forReading: URL(fileURLWithPath: path)),
                  let values = Self.measure(file) else {
                result.completed(lufs: .nan, peak: 0, leading: 0, trailing: 0, track: .nan, album: .nan)
                return
            }
            let tags = Self.replayGainTags(url: file.url)
            result.completed(lufs: values.integratedLUFS, peak: values.samplePeak,
                             leading: values.leadingSilenceSeconds, trailing: values.trailingSilenceSeconds,
                             track: tags.track, album: tags.album)
        }
    }

    private static func replayGainTags(url: URL) -> (track: Double, album: Double) {
        let asset = AVURLAsset(url: url)
        var track = Double.nan
        var album = Double.nan
        for format in asset.availableMetadataFormats {
            for item in asset.metadata(forFormat: format) {
                guard let key = item.key as? String, let text = item.stringValue,
                      let number = text.split(whereSeparator: \.isWhitespace).first.flatMap({ Double($0) }),
                      (-36...36).contains(number) else { continue }
                switch key.lowercased() {
                case "replaygain_track_gain": track = number
                case "replaygain_album_gain": album = number
                default: continue
                }
            }
        }
        return (track, album)
    }

    private static func measure(_ file: AVAudioFile) -> LiLoudnessResult? {
        let format = file.processingFormat
        guard file.length > 0, Double(file.length) <= format.sampleRate * 1800,
              let chunk = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: 8192),
              let meter = li_loudness_create(format.sampleRate, format.channelCount) else { return nil }
        defer { li_loudness_free(meter) }
        do {
            while file.framePosition < file.length {
                if ProcessInfo.processInfo.isLowPowerModeEnabled { return nil }
                try file.read(into: chunk)
                guard chunk.frameLength > 0, let data = chunk.floatChannelData,
                      li_loudness_feed(meter, data[0], format.channelCount == 2 ? data[1] : nil,
                                       Int(chunk.frameLength)) else { return nil }
            }
        } catch {
            return nil
        }
        var result = LiLoudnessResult()
        return li_loudness_result(meter, &result) ? result : nil
    }
}
