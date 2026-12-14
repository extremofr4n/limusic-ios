// SPDX-License-Identifier: GPL-3.0-only
import AVFoundation
import ComposeApp

final class NativeEqualizerHost: NSObject, NativeEqualizerRenderer {
    static let shared = NativeEqualizerHost()
    func apply(item: AVPlayerItem, bandsCsv: String, preampDb: Double,
               result: NativeEqualizerResult) {
        LiAudioEqualizer.apply(to: item, bands: bandsCsv, preamp: preampDb, callback: { error in result.completed(error: error) })
    }
    func detach(item: AVPlayerItem) { LiAudioEqualizer.detach(item) }
}
