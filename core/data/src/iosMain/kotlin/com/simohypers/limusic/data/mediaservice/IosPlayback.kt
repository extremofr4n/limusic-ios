@file:OptIn(ExperimentalForeignApi::class)

package com.simohypers.limusic.data.mediaservice

import kotlinx.cinterop.ExperimentalForeignApi
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVAsset
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The AVPlayer the audio backend is currently driving.
 *
 * Compose needs the same player to draw its video surface (AVPlayerLayer), and this module owns
 * the player, so it publishes it here instead of composeApp constructing a second one.
 */
object IosPlayback {
    private val current = MutableStateFlow<AVPlayer?>(null)
    val players = current.asStateFlow()
    internal var durationOwner: AvPlayerMediaPlayer? = null

    /** Main-thread inspection of the same item used for playback. No resolution or I/O. */
    fun durationReport(item: AVPlayerItem, catalogId: String?, catalogSeconds: Int?, songSeconds: Int?): String? =
        durationOwner?.durationReport(item, catalogId, catalogSeconds, songSeconds)

    var player: AVPlayer?
        get() = current.value
        internal set(value) { current.value = value }
}

/** iOS-only decoder supplied by Swift. A null result is never cached as a verified endpoint. */
object IosDecodedTiming {
    private var inspect: ((AVAsset, Boolean, (Long) -> Unit) -> (() -> Unit))? = null

    fun install(analyzer: (AVAsset, Boolean, (Long) -> Unit) -> (() -> Unit)) {
        inspect = analyzer
    }

    internal val available: Boolean get() = inspect != null

    internal suspend fun measure(asset: AVAsset, remote: Boolean): Long? {
        val analyzer = inspect ?: return null
        return suspendCancellableCoroutine { continuation ->
            val cancel = analyzer(asset, remote) { end ->
                continuation.resume(end.takeIf { it in 1..3_600_000L })
            }
            continuation.invokeOnCancellation { cancel() }
        }
    }
}
