// SPDX-License-Identifier: GPL-3.0-only
@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.simohypers.limusic

import com.simohypers.limusic.data.mediaservice.IosPlayback
import com.simohypers.limusic.data.mediaservice.IosDecodedTiming
import platform.AVFoundation.AVAsset
import platform.AVFoundation.currentItem
import com.simohypers.limusic.nowplaying.NowPlayingBridge
import platform.AVFoundation.AVPlayer

interface PlaybackDurationDiagnosticsPresenter {
    fun show()
}

fun installPlaybackDurationDiagnostics(presenter: PlaybackDurationDiagnosticsPresenter) {
    openPlaybackDurationDiagnostics = presenter::show
}

fun playbackDurationPlayer(): AVPlayer? = IosPlayback.player

fun playbackDurationReport(): String? {
    val item = IosPlayback.player?.currentItem ?: return null
    val catalog = NowPlayingBridge.catalogTiming()
    return IosPlayback.durationReport(item, catalog?.first, catalog?.second, catalog?.third)
}

interface PlaybackTimingResult {
    fun completed(endMs: Long)
}

interface PlaybackTimingRequest {
    fun cancel()
}

interface PlaybackTimingAnalyzer {
    fun measure(asset: AVAsset, remote: Boolean, result: PlaybackTimingResult): PlaybackTimingRequest
}

fun installPlaybackTimingAnalyzer(analyzer: PlaybackTimingAnalyzer) {
    IosDecodedTiming.install { asset, remote, completion ->
        val request = analyzer.measure(asset, remote, object : PlaybackTimingResult {
            override fun completed(endMs: Long) = completion(endMs)
        })
        request::cancel
    }
}
