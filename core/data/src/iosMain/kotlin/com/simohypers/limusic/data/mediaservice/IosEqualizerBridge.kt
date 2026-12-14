@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package com.simohypers.limusic.data.mediaservice

import platform.AVFoundation.AVPlayerItem

/** Registered by the Swift host before Koin creates the single playback backend. */
interface IosEqualizerRenderer {
    fun apply(item: AVPlayerItem, bandsCsv: String, preampDb: Double, result: (String?) -> Unit)
    fun detach(item: AVPlayerItem)
}
object IosEqualizerBridge {
    var renderer: IosEqualizerRenderer? = null
}
