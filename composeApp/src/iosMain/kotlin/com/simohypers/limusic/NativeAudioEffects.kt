@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package com.simohypers.limusic

import com.simohypers.limusic.data.mediaservice.IosEqualizerBridge
import com.simohypers.limusic.data.mediaservice.IosEqualizerRenderer
import platform.AVFoundation.AVPlayerItem

/** ObjC-friendly host adapter; the queue/player/session remain in the existing Kotlin backend. */
interface NativeEqualizerResult { fun completed(error: String?) }
interface NativeEqualizerRenderer {
    fun apply(item: AVPlayerItem, bandsCsv: String, preampDb: Double, result: NativeEqualizerResult)
    fun detach(item: AVPlayerItem)
}
fun installNativeEqualizer(renderer: NativeEqualizerRenderer) {
    IosEqualizerBridge.renderer = object : IosEqualizerRenderer {
        override fun apply(item: AVPlayerItem, bandsCsv: String, preampDb: Double, result: (String?) -> Unit) =
            renderer.apply(item, bandsCsv, preampDb, object : NativeEqualizerResult {
                override fun completed(error: String?) = result(error)
            })
        override fun detach(item: AVPlayerItem) = renderer.detach(item)
    }
}
