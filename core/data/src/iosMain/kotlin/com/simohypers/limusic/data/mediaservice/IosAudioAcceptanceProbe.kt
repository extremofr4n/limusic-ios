@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
// SPDX-License-Identifier: GPL-3.0-only
package com.simohypers.limusic.data.mediaservice

import com.simohypers.limusic.domain.data.player.*
import com.simohypers.limusic.domain.manager.DataStoreManager
import com.simohypers.limusic.domain.mediaservice.player.MediaPlayerListener
import com.simohypers.limusic.domain.repository.StreamRepository
import kotlinx.coroutines.flow.flowOf

/** Hosted-test seam: exercises the actual backend, with immutable configuration flows.
 * No UI or network endpoint invokes it. Uses fresh local fixtures and restores video ownership.
 */
class IosAudioAcceptanceProbe(streams: StreamRepository, settings: DataStoreManager) {
    private val previous = IosPlayback.player
    private val backend = AvPlayerMediaPlayer(streams, settings,
        fadeEnabledChanges = flowOf(DataStoreManager.TRUE), fadeDurationChanges = flowOf(1000),
        skipAlbumChanges = flowOf(DataStoreManager.FALSE))
    var transitions: Int = 0
        private set
    var error: String? = null
        private set
    init {
        backend.addListener(object : MediaPlayerListener {
            override fun onMediaItemTransition(mediaItem: GenericMediaItem?, reason: Int) { transitions++ }
            override fun onPlayerError(error: PlayerError) { this@IosAudioAcceptanceProbe.error = error.message }
        })
    }
    val position: Long get() = backend.currentPosition
    val nextPosition: Long get() = backend.standbyPosition
    val index: Int get() = backend.currentMediaItemIndex
    val overlapping: Boolean get() = backend.overlapping
    val activeItem get() = backend.activeItem
    val standbyItem get() = backend.standbyItem
    fun enableReferenceEqualizer() = backend.setEqualizer(List(10) { if (it == 5) 6f else 0f }, -6f)
    fun start(url: String) = backend.setQueue(listOf(
        GenericMediaItem("native_fixture_first", url, GenericMediaMetadata.EMPTY),
        GenericMediaItem("native_fixture_second", url, GenericMediaMetadata.EMPTY)), 0, 0, true, true)
    fun pause() = backend.pause()
    fun play() = backend.play()
    fun seek(positionMs: Long) = backend.seekTo(positionMs)
    fun close() {
        backend.release()
        if (IosPlayback.player == null) IosPlayback.player = previous
    }
}
