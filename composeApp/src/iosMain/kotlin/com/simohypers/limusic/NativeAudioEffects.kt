@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.simohypers.limusic

import com.simohypers.limusic.data.mediaservice.IosEqualizer
import com.simohypers.limusic.data.mediaservice.IosAudioAcceptanceProbe
import com.simohypers.limusic.data.mediaservice.IosEqualizerRenderer
import platform.AVFoundation.AVPlayerItem

/**
 * The Swift side of the native equalizer: `NativeEqualizerHost` in `iosApp/Limusic/Audio` wraps the
 * Objective-C tap and reports back here.
 *
 * A Kotlin function type does not survive into an Objective-C protocol an implementer writes, so
 * the completion is an interface too: `completed(error:)` from Swift becomes `completed(error:)`
 * here. Everything else (queue, session, Now Playing) stays in the existing Kotlin backend.
 */
interface NativeEqualizerResult {
    fun completed(error: String?)
}

interface NativeEqualizerRenderer {
    fun apply(
        item: AVPlayerItem,
        bandsCsv: String,
        preampDb: Double,
        loudnessGain: Double,
        result: NativeEqualizerResult,
    )

    fun detach(item: AVPlayerItem)
}

/** Called by the Swift host before the Compose UI creates the playback backend. */
fun installNativeEqualizer(renderer: NativeEqualizerRenderer) {
    IosEqualizer.install(
        object : IosEqualizerRenderer {
            override fun apply(
                item: AVPlayerItem,
                bandsCsv: String,
                preampDb: Double,
                loudnessGain: Double,
                result: (String?) -> Unit,
            ) {
                renderer.apply(
                    item,
                    bandsCsv,
                    preampDb,
                    loudnessGain,
                    object : NativeEqualizerResult {
                        override fun completed(error: String?) = result(error)
                    },
                )
            }

            override fun detach(item: AVPlayerItem) = renderer.detach(item)
        },
    )
}

fun integratedAudioCapabilities(): String = listOf(
    "downloads" to com.simohypers.limusic.expect.PlatformCapabilities.downloads,
    "storageStats" to com.simohypers.limusic.expect.PlatformCapabilities.storageStats,
    "crossfade" to com.simohypers.limusic.expect.PlatformCapabilities.crossfade,
    "equalizer" to com.simohypers.limusic.expect.PlatformCapabilities.equalizer,
    "volumeNormalization" to com.simohypers.limusic.expect.PlatformCapabilities.volumeNormalization,
).joinToString(";") { "${it.first}=${it.second}" }

interface NativePlayerProbe {
    val duration: Long
    val ended: Boolean
    val position: Long
    val nextPosition: Long
    val index: Int
    val overlapping: Boolean
    val transitions: Int
    val error: String?
    val activeItem: AVPlayerItem?
    val standbyItem: AVPlayerItem?
    val standbyReady: Boolean
    val standbyUsesNativeQueue: Boolean
    fun startSingle(url: String)
    fun start(url: String)
    fun enableReferenceEqualizer()
    fun pause()
    fun play()
    fun next()
    fun selectSecond()
    fun replaceUpcoming(url: String)
    fun append(url: String)
    fun seek(positionMs: Long)
    fun close()
}

/** Called only by the hosted XCTest fixture; no second player is constructed by app flows. */
fun createNativePlayerProbe(crossfade: Boolean, nativeQueue: Boolean): NativePlayerProbe {
    val probe = IosAudioAcceptanceProbe(crossfade, nativeQueue)
    return object : NativePlayerProbe {
        override val duration get() = probe.duration
        override val ended get() = probe.ended
        override val position get() = probe.position
        override val nextPosition get() = probe.nextPosition
        override val index get() = probe.index
        override val overlapping get() = probe.overlapping
        override val transitions get() = probe.transitions
        override val error get() = probe.error
        override val activeItem get() = probe.activeItem
        override val standbyItem get() = probe.standbyItem
        override val standbyReady get() = probe.standbyReady
        override val standbyUsesNativeQueue get() = probe.standbyUsesNativeQueue
        override fun startSingle(url: String) = probe.startSingle(url)
        override fun start(url: String) = probe.start(url)
        override fun enableReferenceEqualizer() = probe.enableReferenceEqualizer()
        override fun pause() = probe.pause()
        override fun play() = probe.play()
        override fun next() = probe.next()
        override fun selectSecond() = probe.selectSecond()
        override fun replaceUpcoming(url: String) = probe.replaceUpcoming(url)
        override fun append(url: String) = probe.append(url)
        override fun seek(positionMs: Long) = probe.seek(positionMs)
        override fun close() = probe.close()
    }
}

interface NativeSignalResult {
    fun completed(lufs: Double, peak: Double, leading: Double, trailing: Double, track: Double, album: Double)
}

interface NativeSignalAnalyzer {
    fun measure(path: String, result: NativeSignalResult)
}

fun installNativeSignalAnalyzer(analyzer: NativeSignalAnalyzer) {
    com.simohypers.limusic.data.mediaservice.IosSignalAnalysis.install { path, completion ->
        analyzer.measure(path, object : NativeSignalResult {
            override fun completed(lufs: Double, peak: Double, leading: Double, trailing: Double, track: Double, album: Double) =
                completion(lufs, peak, leading, trailing, track, album)
        })
    }
}
