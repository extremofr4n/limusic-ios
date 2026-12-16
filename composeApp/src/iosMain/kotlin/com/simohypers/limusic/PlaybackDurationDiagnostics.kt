// SPDX-License-Identifier: GPL-3.0-only
@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.simohypers.limusic

import com.simohypers.limusic.data.mediaservice.IosPlayback
import com.simohypers.limusic.nowplaying.NowPlayingBridge
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem

interface PlaybackDurationDiagnosticsPresenter {
    fun show()
}

fun installPlaybackDurationDiagnostics(presenter: PlaybackDurationDiagnosticsPresenter) {
    openPlaybackDurationDiagnostics = presenter::show
}

fun playbackDurationPlayer(): AVPlayer? = IosPlayback.player

fun playbackDurationReport(item: AVPlayerItem): String? {
    val catalog = NowPlayingBridge.catalogTiming()
    return IosPlayback.durationReport(item, catalog?.first, catalog?.second, catalog?.third)
}
