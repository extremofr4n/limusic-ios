@file:OptIn(ExperimentalForeignApi::class)

package com.simohypers.limusic.expect.ui

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.viewinterop.UIKitView
import com.simohypers.limusic.data.mediaservice.IosPlayback
import com.simohypers.limusic.domain.data.model.metadata.Lyrics
import com.simohypers.limusic.domain.data.model.streams.TimeLine
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readValue
import kotlinx.cinterop.useContents
import kotlinx.coroutines.delay
import platform.AVFoundation.AVLayerVideoGravityResizeAspect
import platform.AVFoundation.AVLayerVideoGravityResizeAspectFill
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemStatusReadyToPlay
import platform.AVFoundation.AVPlayerLayer
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.automaticallyWaitsToMinimizeStalling
import platform.AVFoundation.currentItem
import platform.AVFoundation.play
import platform.AVFoundation.pause
import platform.AVFoundation.presentationSize
import platform.AVFoundation.replaceCurrentItemWithPlayerItem
import platform.AVFoundation.status
import platform.CoreGraphics.CGRectZero
import platform.Foundation.NSURL
import platform.UIKit.UIView

/**
 * Video surfaces built on AVPlayerLayer.
 *
 * Audio playback belongs to `:data` (`AvPlayerMediaPlayer`); [IosPlayback] exposes its AVPlayer so a
 * view can show the same picture without opening a second audio session. The standalone
 * [MediaPlayerView] (the canvas/story player) owns an AVPlayer keyed by its URL.
 */

@Composable
actual fun MediaPlayerView(
    url: String,
    modifier: Modifier,
    cropToBounds: Boolean,
    onFirstFrame: () -> Unit,
) {
    val player =
        remember(url) {
            AVPlayer().apply {
                automaticallyWaitsToMinimizeStalling = false
            }
        }

    LaunchedEffect(url) {
        val nsUrl = NSURL.URLWithString(url) ?: return@LaunchedEffect
        val asset = AVURLAsset(uRL = nsUrl, options = null)
        player.replaceCurrentItemWithPlayerItem(AVPlayerItem(asset = asset))
        player.play()
        // AVPlayer has no "first frame drawn" callback; a ready item is the closest signal.
        while (player.currentItem?.status != AVPlayerItemStatusReadyToPlay) {
            delay(100)
        }
        onFirstFrame()
    }

    DisposableEffect(player) {
        onDispose {
            player.pause()
            player.replaceCurrentItemWithPlayerItem(null)
        }
    }

    PlayerSurface(player = player, modifier = modifier, cropToBounds = cropToBounds)
}

@Composable
actual fun MediaPlayerViewWithSubtitle(
    modifier: Modifier,
    playerName: String,
    shouldPip: Boolean,
    shouldShowSubtitle: Boolean,
    shouldScaleDownSubtitle: Boolean,
    isInPipMode: Boolean,
    timelineState: TimeLine,
    lyricsData: Lyrics?,
    translatedLyricsData: Lyrics?,
    mainTextStyle: TextStyle,
    translatedTextStyle: TextStyle,
) {
    // Subtitles (the media3-ui overlay) are not ported yet; the video itself is the useful half.
    val player by IosPlayback.players.collectAsState()
    PlayerSurface(player = player, modifier = modifier, cropToBounds = false)
}

@Composable
actual fun rememberVideoAspectRatio(playerName: String): Float? {
    val player by IosPlayback.players.collectAsState()
    var ratio by remember(player) { mutableStateOf<Float?>(null) }
    LaunchedEffect(player) {
        while (ratio == null) {
            val size = player?.currentItem?.presentationSize
            if (size != null) {
                val (width, height) = size.useContents { width to height }
                if (width > 0 && height > 0) {
                    ratio = (width / height).toFloat()
                    break
                }
            }
            delay(500)
        }
    }
    return ratio
}

@Composable
actual fun rememberHasPicture(playerName: String): Boolean {
    val player by IosPlayback.players.collectAsState()
    var hasPicture by remember(player) { mutableStateOf(true) }
    LaunchedEffect(player) {
        while (true) {
            val item = player?.currentItem
            if (item != null && item.status == AVPlayerItemStatusReadyToPlay) {
                val (width, height) = item.presentationSize.useContents { width to height }
                hasPicture = width > 0 && height > 0
            }
            delay(500)
        }
    }
    return hasPicture
}

@Composable
private fun PlayerSurface(
    player: AVPlayer?,
    modifier: Modifier,
    cropToBounds: Boolean,
) {
    val playerLayer = remember { AVPlayerLayer() }
    val surface = remember { PlayerSurfaceView(playerLayer) }

    DisposableEffect(player, cropToBounds) {
        playerLayer.player = player
        playerLayer.videoGravity =
            if (cropToBounds) {
                AVLayerVideoGravityResizeAspectFill
            } else {
                AVLayerVideoGravityResizeAspect
            }
        onDispose { playerLayer.player = null }
    }

    UIKitView(factory = { surface }, modifier = modifier)
}

/** UIView that keeps its AVPlayerLayer the size of the view, across rotations and resizes. */
private class PlayerSurfaceView(
    private val playerLayer: AVPlayerLayer,
) : UIView(frame = CGRectZero.readValue()) {
    init {
        layer.addSublayer(playerLayer)
    }

    override fun layoutSubviews() {
        super.layoutSubviews()
        playerLayer.frame = bounds
    }
}
