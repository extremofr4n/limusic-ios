@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
// SPDX-License-Identifier: GPL-3.0-only
package com.simohypers.limusic.data.mediaservice

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.simohypers.limusic.data.dataStore.DataStoreManagerImpl
import com.simohypers.limusic.domain.data.entities.NewFormatEntity
import com.simohypers.limusic.domain.data.player.*
import com.simohypers.limusic.domain.manager.DataStoreManager
import com.simohypers.limusic.domain.mediaservice.player.MediaPlayerListener
import com.simohypers.limusic.domain.repository.StreamRepository
import kotlinx.coroutines.flow.flowOf

/** Hosted-test seam: exercises the actual backend, with immutable configuration flows.
 * No UI or network endpoint invokes it. Uses fresh local fixtures and restores video ownership.
 */
class IosAudioAcceptanceProbe(crossfade: Boolean, nativeQueue: Boolean) {
    private val previous = IosPlayback.player
    private val previousDurationOwner = IosPlayback.durationOwner
    private val backend = AvPlayerMediaPlayer(LocalFixtureStreams, DataStoreManagerImpl(FixturePreferences),
        fadeEnabledChanges = flowOf(if (crossfade) DataStoreManager.TRUE else DataStoreManager.FALSE),
        fadeDurationChanges = flowOf(1000),
        skipAlbumChanges = flowOf(DataStoreManager.FALSE),
        continuousPlaybackChanges = flowOf(nativeQueue))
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
    val duration: Long get() = backend.duration
    val ended: Boolean get() = backend.playbackState == PlayerConstants.STATE_ENDED
    val nextPosition: Long get() = backend.standbyPosition
    val index: Int get() = backend.currentMediaItemIndex
    val overlapping: Boolean get() = backend.overlapping
    val activeItem get() = backend.activeItem
    val standbyItem get() = backend.standbyItem
    val standbyUsesNativeQueue get() = backend.standbyUsesNativeQueue
    val standbyReady get() = backend.standbyReady
    fun enableReferenceEqualizer() = backend.setEqualizer(List(10) { if (it == 5) 6f else 0f }, -6f)
    fun start(url: String) = backend.setQueue(listOf(
        GenericMediaItem("native_fixture_first", url, GenericMediaMetadata.EMPTY),
        GenericMediaItem("native_fixture_second", url, GenericMediaMetadata.EMPTY)), 0, 0, true, true)
    fun startSingle(url: String) = backend.setQueue(listOf(
        GenericMediaItem("native_fixture_first", url, GenericMediaMetadata.EMPTY)), 0, 0, true, true)
    fun pause() = backend.pause()
    fun play() = backend.play()
    fun next() = backend.seekToNext()
    fun selectSecond() = backend.setQueue(backend.getCurrentMediaTimeLine(), 1, 0, true, true)
    fun replaceUpcoming(url: String) = backend.replaceMediaItem(
        1, GenericMediaItem("native_fixture_second", url, GenericMediaMetadata.EMPTY),
    )
    fun append(url: String) = backend.addMediaItem(
        GenericMediaItem("native_fixture_${backend.mediaItemCount}", url, GenericMediaMetadata.EMPTY),
    )
    fun seek(positionMs: Long) = backend.seekTo(positionMs)
    fun close() {
        backend.release()
        if (IosPlayback.player == null) {
            IosPlayback.player = previous
            IosPlayback.durationOwner = previousDurationOwner
        }
    }
}

private object FixturePreferences : DataStore<Preferences> {
    override val data = flowOf(emptyPreferences())
    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
        error("Audio fixtures must not write preferences")
}

private object LocalFixtureStreams : StreamRepository {
    override suspend fun resolveIosPlayback(settings: DataStoreManager, videoId: String, isVideo: Boolean) = unexpectedLookup()
    override suspend fun resolveOfflineAudio(settings: DataStoreManager, videoId: String) = null
    private fun unexpectedLookup(): Nothing = error("Audio fixtures must use local file URLs")

    override suspend fun insertNewFormat(newFormat: NewFormatEntity) = unexpectedLookup()
    override fun getNewFormat(videoId: String) = unexpectedLookup()
    override suspend fun getFormatFlow(videoId: String) = unexpectedLookup()
    override fun getStream(
        dataStoreManager: DataStoreManager,
        videoId: String,
        isDownloading: Boolean,
        isVideo: Boolean,
        muxed: Boolean,
    ) = unexpectedLookup()
    override fun initPlayback(
        playback: String,
        cpn: String,
        playlistId: String?,
        params: Map<String, String>?,
    ) = unexpectedLookup()
    override suspend fun takePlaybackPing(videoId: String) = unexpectedLookup()
    override fun getFullMetadata(videoId: String) = unexpectedLookup()
    override fun is403Url(url: String) = unexpectedLookup()
    // The real backend invalidates a stream on AVPlayer failure even for local fixtures.
    override suspend fun invalidateFormat(videoId: String) = Unit
    override suspend fun expireFormat(videoId: String) = Unit
    override fun getExtractSource(videoId: String, streamUrl: String?) = unexpectedLookup()
}
