package com.simohypers.limusic.data.mediaservice

import com.simohypers.limusic.common.MERGING_DATA_TYPE
import com.simohypers.limusic.common.linearAudioGains
import com.simohypers.limusic.common.boundedAudioFadeMs
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import com.simohypers.limusic.domain.data.player.GenericCastState
import com.simohypers.limusic.domain.data.player.GenericMediaItem
import com.simohypers.limusic.domain.data.player.GenericPlaybackParameters
import com.simohypers.limusic.domain.data.player.HlsAudioFallbacks
import com.simohypers.limusic.domain.data.player.LiveStreamRegistry
import com.simohypers.limusic.domain.data.player.PlaybackRefusals
import com.simohypers.limusic.domain.data.player.PlayerConstants
import com.simohypers.limusic.domain.data.player.PlayerError
import com.simohypers.limusic.domain.extension.now
import com.simohypers.limusic.domain.manager.DataStoreManager
import com.simohypers.limusic.domain.mediaservice.player.MediaPlayerInterface
import com.simohypers.limusic.domain.mediaservice.player.MediaPlayerListener
import com.simohypers.limusic.domain.repository.StreamRepository
import com.simohypers.limusic.logger.Logger
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionRouteChangeNotification
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.setActive
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemDidPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemStatusFailed
import platform.AVFoundation.AVPlayerItemStatusReadyToPlay
import platform.AVFoundation.AVPlayerStatusReadyToPlay
import platform.AVFoundation.AVPlayerTimeControlStatusPlaying
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.CMTimeRangeValue
import platform.AVFoundation.addPeriodicTimeObserverForInterval
import platform.AVFoundation.automaticallyWaitsToMinimizeStalling
import platform.AVFoundation.cancelPendingPrerolls
import platform.AVFoundation.currentItem
import platform.AVFoundation.currentTime
import platform.AVFoundation.duration
import platform.AVFoundation.error
import platform.AVFoundation.loadedTimeRanges
import platform.AVFoundation.pause
import platform.AVFoundation.play
import platform.AVFoundation.playImmediatelyAtRate
import platform.AVFoundation.preferredForwardBufferDuration
import platform.AVFoundation.prerollAtRate
import platform.AVFoundation.preventsDisplaySleepDuringVideoPlayback
import platform.AVFoundation.rate
import platform.AVFoundation.removeTimeObserver
import platform.AVFoundation.replaceCurrentItemWithPlayerItem
import platform.AVFoundation.seekToTime
import platform.AVFoundation.status
import platform.AVFoundation.timeControlStatus
import platform.AVFoundation.volume
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMakeWithSeconds
import platform.CoreMedia.CMTimeRangeGetEnd
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSURL
import platform.Foundation.NSValue
import platform.darwin.NSObjectProtocol
import kotlin.math.roundToLong

/**
 * AVPlayer backend for [MediaPlayerInterface].
 *
 * The queue, the shuffle order and the repeat policy are owned by the common playback handler;
 * this class mirrors them and plays one item at a time. It deliberately starts from a single
 * AVPlayer rather than AVQueuePlayer: the handler replaces the whole queue often, and one item
 * makes a replacement an explicit, observable event.
 */
@OptIn(ExperimentalForeignApi::class, ExperimentalTime::class)
internal class AvPlayerMediaPlayer(
    private val streamRepository: StreamRepository,
    private val dataStoreManager: DataStoreManager,
    private val fadeEnabledChanges: kotlinx.coroutines.flow.Flow<String> = dataStoreManager.crossfadeEnabled,
    private val fadeDurationChanges: kotlinx.coroutines.flow.Flow<Int> = dataStoreManager.crossfadeDuration,
    private val skipAlbumChanges: kotlinx.coroutines.flow.Flow<String> = dataStoreManager.crossfadeSkipAlbum,
) : MediaPlayerInterface {
    private var player = AVPlayer().apply {
        automaticallyWaitsToMinimizeStalling = true
        preventsDisplaySleepDuringVideoPlayback = false
    }
    private data class QueueSource(val index: Int, val id: String, val uri: String?)
    private data class ResolvedSource(
        val url: String,
        val kind: String,
        val expiresAt: Long? = null,
    ) {
        fun canStart() = expiresAt?.let { it > Clock.System.now().epochSeconds + 30 } ?: true
    }

    private class Deck(
        val player: AVPlayer,
        val item: AVPlayerItem,
        val source: QueueSource,
        val resolved: ResolvedSource,
        val lease: String?,
        val offlineRevision: Long,
        var effectsReady: Boolean = false,
        var prerollRequested: Boolean = false,
        var prerolled: Boolean = false,
        var prerollVersion: Long = 0L,
    ) {
        val target get() = source.index
        val id get() = source.id
    }
    private var incoming: Deck? = null
    private var incomingJob: Job? = null
    private var preparingSource: QueueSource? = null
    private var preloadStream: Deferred<ResolvedSource?>? = null
    private var fadeJob: Job? = null
    private var edgeJob: Job? = null
    private var preparationVersion = 0L
    private var failedPreloadId: String? = null
    private var fadeFraction = 0.0
    private var fadeEnabled = false
    private var fadeDuration = 5000
    private var skipAlbum = false
    private var eqBands = emptyList<Float>()
    private var eqPreamp = 0f
    private var loadVersion = 0L
    private val listeners = mutableListOf<MediaPlayerListener>()

    // The handler calls into the player from the main thread and AVPlayer wants its item swapped
    // there too; stream resolution is the only thing that leaves it.
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var offlineLease: String? = null
    private val offlineLookup = Mutex()
    private val leaseCleanupJob = SupervisorJob()
    private val leaseCleanup = CoroutineScope(leaseCleanupJob + Dispatchers.IO)
    private fun releaseOfflineLease() {
        val path = offlineLease ?: return
        offlineLease = null
        leaseCleanup.launch { IosOfflineStore.release(path) }
    }
    private var resolveJob: Job? = null
    private var selectedPreloadStream: Deferred<ResolvedSource?>? = null
    private val recentStreams = linkedMapOf<String, ResolvedSource>()
    private var streamPreferencesVersion = 0L

    private var items = emptyList<GenericMediaItem>()
    private var index = -1
    private var playerItem: AVPlayerItem? = null
    private var effectsReady = false
    private var effectsConfiguring = false
    private var effectsVersion = 0L
    private var endObserver: NSObjectProtocol? = null
    private var timeObserver: Any? = null
    private var startupObserver: Any? = null
    private var startupMark: TimeMark? = null
    private var startupSource = "resume"
    private val sessionObservers = mutableListOf<NSObjectProtocol>()

    private var currentState = PlayerConstants.STATE_IDLE
    private var lastIsPlaying = false
    private var lastLoading = false
    private var lastBufferedPosition = 0L
    private var lastDuration = 0L
    private var stopped = false
    private var reportedFailure = false

    /** Where the track should start once its URL is resolved; also holds a seek made meanwhile. */
    private var pendingPositionMs = 0L

    private var _playWhenReady = false
    private var _volume = 1f
    private var _playbackParameters = GenericPlaybackParameters.DEFAULT

    init {
        // Playback, not ambient: otherwise the silent switch mutes the app, like Media3 does not.
        AVAudioSession.sharedInstance().setCategory(AVAudioSessionCategoryPlayback, error = null)
        AVAudioSession.sharedInstance().setActive(true, error = null)
        timeObserver =
            player.addPeriodicTimeObserverForInterval(CMTimeMakeWithSeconds(0.5, 600), null) {
                tick()
            }
        IosPlayback.player = player
        listOf(AVAudioSessionRouteChangeNotification, AVAudioSessionInterruptionNotification).forEach { name ->
            sessionObservers += NSNotificationCenter.defaultCenter.addObserverForName(name,
                AVAudioSession.sharedInstance(), NSOperationQueue.mainQueue) { cancelIncoming() }
        }
        scope.launch { fadeEnabledChanges.collect {
            fadeEnabled = it == DataStoreManager.TRUE
            cancelIncoming()
            if (fadeEnabled) prepareIncoming()
        } }
        scope.launch { fadeDurationChanges.collect {
            fadeDuration = it; cancelIncoming(); prepareIncoming()
        } }
        scope.launch { skipAlbumChanges.collect {
            skipAlbum = it == DataStoreManager.TRUE; cancelIncoming(); prepareIncoming()
        } }
        scope.launch {
            combine(dataStoreManager.quality, dataStoreManager.videoQuality, dataStoreManager.preferredAudioLanguage) { audio, video, language ->
                Triple(audio, video, language)
            }.drop(1).collect {
                streamPreferencesVersion++
                recentStreams.clear()
                cancelIncoming()
                prepareIncoming()
            }
        }
        scope.launch {
            IosOfflineStore.playbackRevision.collect { revision ->
                if (fadeJob == null && incoming?.let { it.offlineRevision != revision } == true) {
                    cancelIncoming()
                    prepareIncoming()
                }
            }
        }
    }

    // ---------------------------------------------------------------- playback control

    override fun play() {
        if (!_playWhenReady && !isPlaying) {
            startupMark = TimeSource.Monotonic.markNow()
            if (playerItem != null) startupSource = "resume"
        }
        _playWhenReady = true
        stopped = false
        val item = playerItem
        if (item != null) {
            if (effectsReady) startOutput(item)
            else if (!effectsConfiguring) configureActiveEqualizer(item)
        }
        if (item == null && currentState == PlayerConstants.STATE_BUFFERING) notifyLoading(true)
        tick()
    }

    override fun pause() {
        _playWhenReady = false
        clearStartupMeasurement()
        player.pause()
        incoming?.player?.pause()
        notifyLoading(false)
        tick()
    }

    override fun stop() {
        cancelIncoming()
        clearStartupMeasurement()
        _playWhenReady = false
        stopped = true
        pendingPositionMs = 0L
        cancelResolution()
        detachItemObserver()
        playerItem = null
        player.replaceCurrentItemWithPlayerItem(null)
        releaseOfflineLease()
        player.pause()
        player.seekToTime(CMTimeMakeWithSeconds(0.0, 600))
        setState(PlayerConstants.STATE_IDLE)
        notifyIsPlaying(false)
        notifyLoading(false)
    }

    override fun seekTo(positionMs: Long) {
        cancelIncoming()
        if (playerItem == null) {
            // Still resolving: remember it, playResolved starts there.
            pendingPositionMs = positionMs
            notifySeeked(positionMs)
            return
        }
        player.seekToTime(
            CMTimeMakeWithSeconds(positionMs / 1000.0, 600),
            toleranceBefore = CMTimeMakeWithSeconds(0.0, 600),
            toleranceAfter = CMTimeMakeWithSeconds(0.0, 600),
        )
        notifySeeked(positionMs)
    }

    override fun seekTo(
        mediaItemIndex: Int,
        positionMs: Long,
    ) {
        if (mediaItemIndex !in items.indices) return
        load(mediaItemIndex, positionMs, _playWhenReady, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_SEEK)
    }

    override fun seekBack() = seekTo((currentPosition - SEEK_STEP_MS).coerceAtLeast(0L))

    override fun seekForward() = seekTo(currentPosition + SEEK_STEP_MS)

    override fun seekToNext() {
        if (hasNextMediaItem()) {
            val target = if (index + 1 in items.indices) index + 1 else 0
            load(target, 0L, _playWhenReady, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_AUTO)
        }
    }

    override fun seekToPrevious() {
        if (currentPosition > PREV_REWIND_MS) {
            seekTo(0L)
        } else {
            seekToPreviousMediaItem()
        }
    }

    override fun seekToPreviousMediaItem() {
        if (hasPreviousMediaItem()) {
            val target = if (index > 0) index - 1 else items.lastIndex
            load(target, 0L, _playWhenReady, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_AUTO)
        }
    }

    override fun prepare() = Unit

    // ---------------------------------------------------------------- queue

    override fun setMediaItem(mediaItem: GenericMediaItem) {
        items = listOf(mediaItem)
        index = -1
        notifyTimeline()
        load(0, 0L, _playWhenReady, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
    }

    override fun addMediaItem(mediaItem: GenericMediaItem) {
        cancelIncoming()
        items = items + mediaItem
        notifyTimeline()
    }

    override fun addMediaItem(
        index: Int,
        mediaItem: GenericMediaItem,
    ) {
        cancelIncoming()
        val at = index.coerceIn(0, items.size)
        items = items.toMutableList().apply { add(at, mediaItem) }
        if (at <= this.index) this.index++
        notifyTimeline()
    }

    override fun removeMediaItem(index: Int) {
        cancelIncoming()
        if (index !in items.indices) return
        val wasCurrent = index == this.index
        items = items.toMutableList().apply { removeAt(index) }
        when {
            wasCurrent -> {
                if (items.isEmpty()) clearMediaItems()
                else load(this.index.coerceAtMost(items.lastIndex), 0L, _playWhenReady, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
            }
            index < this.index -> this.index--
        }
        notifyTimeline()
    }

    override fun moveMediaItem(
        fromIndex: Int,
        toIndex: Int,
    ) {
        cancelIncoming()
        if (fromIndex !in items.indices || toIndex !in items.indices) return
        val list = items.toMutableList()
        val moved = list.removeAt(fromIndex)
        list.add(toIndex, moved)
        items = list
        index =
            when {
                fromIndex == index -> toIndex
                fromIndex < index && toIndex >= index -> index - 1
                fromIndex > index && toIndex <= index -> index + 1
                else -> index
            }
        notifyTimeline()
    }

    override fun clearMediaItems() {
        cancelIncoming()
        clearStartupMeasurement()
        cancelResolution()
        pendingPositionMs = 0L
        items = emptyList()
        index = -1
        detachItemObserver()
        playerItem = null
        player.replaceCurrentItemWithPlayerItem(null)
        releaseOfflineLease()
        setState(PlayerConstants.STATE_IDLE)
        notifyLoading(false)
        notifyTimeline()
    }

    override fun setQueue(
        items: List<GenericMediaItem>,
        currentIndex: Int,
        startPositionMs: Long,
        reload: Boolean,
        playWhenReady: Boolean?,
    ) {
        val target = currentIndex.coerceIn(0, items.lastIndex.coerceAtLeast(0))
        val current = currentMediaItem
        val replacement = items.getOrNull(target)
        val same = !reload &&
            replacement?.mediaId == current?.mediaId && replacement?.uri == current?.uri
        if (!same) cancelIncoming()
        this.items = items
        index = target
        playWhenReady?.let { _playWhenReady = it }
        if (items.isEmpty()) {
            clearMediaItems()
            return
        }
        if (same) {
            // The playing item stays; only the order around it changed.
            val next = queueSource(nextIndex())
            if ((incoming?.source ?: preparingSource)?.let { it != next } == true) cancelIncoming()
            playWhenReady?.let { if (it) play() else pause() }
            notifyTimeline()
            prepareIncoming()
        } else {
            load(target, startPositionMs, _playWhenReady, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
        }
    }

    override fun replaceMediaItem(
        index: Int,
        mediaItem: GenericMediaItem,
    ) {
        if (index !in items.indices) return
        cancelIncoming()
        items = items.toMutableList().apply { this[index] = mediaItem }
        if (index == this.index) {
            load(index, currentPosition, _playWhenReady, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
        }
        notifyTimeline()
    }

    override fun getMediaItemAt(index: Int): GenericMediaItem? = items.getOrNull(index)

    override fun getCurrentMediaTimeLine(): List<GenericMediaItem> = items

    /** The handler owns shuffle order; the player's own timeline is never shuffled. */
    override fun getUnshuffledIndex(shuffledIndex: Int): Int = shuffledIndex

    // ---------------------------------------------------------------- state

    override val isPlaying: Boolean
        get() = player.timeControlStatus == AVPlayerTimeControlStatusPlaying

    override val currentPosition: Long
        get() {
            val seconds = CMTimeGetSeconds(player.currentTime())
            return if (seconds.isFinite() && seconds >= 0.0) (seconds * 1000).roundToLong() else 0L
        }

    override val duration: Long
        get() = lastDuration

    override val bufferedPosition: Long
        get() = lastBufferedPosition

    override val bufferedPercentage: Int
        get() = if (lastDuration <= 0L) 0 else (lastBufferedPosition * 100 / lastDuration).toInt().coerceIn(0, 100)

    override val currentMediaItem: GenericMediaItem?
        get() = items.getOrNull(index)

    override val currentMediaItemIndex: Int
        get() = index

    override val mediaItemCount: Int
        get() = items.size

    override val contentPosition: Long
        get() = currentPosition

    override val playbackState: Int
        get() = currentState

    override fun hasNextMediaItem(): Boolean =
        index + 1 < items.size || (repeatMode == PlayerConstants.REPEAT_MODE_ALL && items.size > 1)

    override fun hasPreviousMediaItem(): Boolean =
        index > 0 || (repeatMode == PlayerConstants.REPEAT_MODE_ALL && items.size > 1)

    override var shuffleModeEnabled: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            listeners.toList().forEach { it.onShuffleModeEnabledChanged(value, items) }
        }

    override var repeatMode: Int = PlayerConstants.REPEAT_MODE_OFF
        set(value) {
            if (field == value) return
            field = value
            cancelIncoming()
            listeners.toList().forEach { it.onRepeatModeChanged(value) }
        }

    override var playWhenReady: Boolean
        get() = _playWhenReady
        set(value) {
            if (value) play() else pause()
        }

    override var playbackParameters: GenericPlaybackParameters
        get() = _playbackParameters
        set(value) {
            _playbackParameters = value
            applyRate()
        }

    override val audioSessionId: Int
        get() = PlayerConstants.AUDIO_SESSION_ID_UNSET

    override var volume: Float
        get() = _volume
        set(value) {
            _volume = value.coerceIn(0f, 1f)
            applyVolume()
            listeners.toList().forEach { it.onVolumeChanged(_volume) }
        }

    override var sleepFadeFactor: Float = 1f
        set(value) {
            field = value.coerceIn(0f, 1f)
            applyVolume()
        }

    override var crossfadeSuppressed: Boolean = false
        set(value) { field = value; if (value) cancelIncoming() else prepareIncoming() }
    override var albumTrackIds: Set<String> = emptySet()
        set(value) { if (field != value) { field = value; cancelIncoming() } }
    override var skipSilenceEnabled: Boolean = false

    // ---------------------------------------------------------------- listeners

    override fun addListener(listener: MediaPlayerListener) {
        listeners += listener
    }

    override fun removeListener(listener: MediaPlayerListener) {
        listeners -= listener
    }

    override fun release() {
        cancelIncoming()
        clearStartupMeasurement()
        sessionObservers.forEach { NSNotificationCenter.defaultCenter.removeObserver(it) }
        sessionObservers.clear()
        detachItemObserver()
        cancelResolution()
        timeObserver?.let {
            player.removeTimeObserver(it)
            timeObserver = null
        }
        player.pause()
        player.replaceCurrentItemWithPlayerItem(null)
        releaseOfflineLease()
        if (IosPlayback.player === player) IosPlayback.player = null
        items = emptyList()
        index = -1
        listeners.clear()
        scope.cancel()
        recentStreams.clear()
        leaseCleanupJob.complete()
    }

    // ---------------------------------------------------------------- internals

    private fun load(
        newIndex: Int,
        positionMs: Long,
        play: Boolean,
        reason: Int,
    ) {
        val item = items.getOrNull(newIndex) ?: return
        val prepared = incoming?.takeIf {
            fadeJob == null && positionMs == 0L && it.source == queueSource(newIndex) &&
                it.effectsReady && it.item.status == AVPlayerItemStatusReadyToPlay && it.resolved.canStart() &&
                it.offlineRevision == IosOfflineStore.playbackRevision.value
        }
        val warmingStream = preloadStream?.takeIf { preparingSource == queueSource(newIndex) }
        // A skip to the track being prepared takes ownership of that extraction.
        if (warmingStream != null) preloadStream = null
        if (prepared != null) incoming = null
        cancelIncoming()
        clearStartupMeasurement()
        startupMark = if (play) TimeSource.Monotonic.markNow() else null
        loadVersion++
        val version = loadVersion
        index = newIndex
        stopped = false
        reportedFailure = false
        _playWhenReady = play
        pendingPositionMs = positionMs
        cancelResolution()
        selectedPreloadStream = warmingStream
        detachItemObserver()
        playerItem = null
        player.replaceCurrentItemWithPlayerItem(null)
        releaseOfflineLease()
        lastDuration = 0L
        lastBufferedPosition = 0L
        if (prepared != null) adopt(prepared)

        setState(PlayerConstants.STATE_BUFFERING)
        notifyLoading(play)
        listeners.toList().forEach { it.onMediaItemTransition(item, reason) }
        notifyTimeline()
        Logger.d("AvPlayer", "load $newIndex ${item.mediaId} at ${positionMs}ms (play=$play)")

        if (prepared != null) {
            if (playerItem === prepared.item && _playWhenReady) {
                startupSource = if (prepared.prerolled) "preloaded" else "prepared"
                startOutput(prepared.item, prepared.prerolled || prepared.resolved.kind == "local")
            }
            return
        }
        if (!isCurrentLoad(version, item)) return

        // The queue only carries video ids; turning one into a playable URL is a network round
        // trip (AVPlayer cannot read youtube.com itself), so it happens off this call.
        resolveJob =
            scope.launch {
                var acquired: String? = null
                try {
                    val raw = item.uri?.takeIf { it.isNotBlank() } ?: item.mediaId
                    val local = if (!raw.startsWith(MERGING_DATA_TYPE.VIDEO)) {
                        inspectOffline {
                            runCatching { IosOfflineStore.acquire(item.mediaId) }.getOrNull()
                                .also { acquired = it }
                        }
                    } else null
                    val source = when {
                        local != null -> ResolvedSource(local, "local")
                        warmingStream != null -> {
                            val warmed = warmingStream.await()
                            when {
                                warmed?.canStart() == true -> warmed
                                warmed == null && (PlaybackRefusals.blocked.value != null ||
                                    PlaybackRefusals.reasonFor(item.mediaId) != null) -> null
                                // The standby request may have lost connectivity before the user tapped Next.
                                else -> resolveUri(item)
                            }
                        }
                        else -> resolveUri(item)
                    }
                    currentCoroutineContext().ensureActive()
                    if (!isCurrentLoad(version, item)) return@launch
                    if (source == null) {
                        failLoad(item, "Aucun flux lisible pour ${item.mediaId}")
                    } else {
                        offlineLease = acquired
                        acquired = null
                        playResolved(item, source)
                    }
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Throwable) {
                    if (isCurrentLoad(version, item)) {
                        releaseOfflineLease()
                        failLoad(item, "Aucun flux lisible pour ${item.mediaId}")
                    }
                } finally {
                    if (selectedPreloadStream === warmingStream) {
                        warmingStream?.cancel()
                        selectedPreloadStream = null
                    }
                    // A cancelled resolver can finish acquiring a link before cancellation is
                    // delivered back to main. Always clean that untransferred lease.
                    withContext(NonCancellable + Dispatchers.IO) {
                        acquired?.let { IosOfflineStore.release(it) }
                    }
                }
        }
    }

    private fun isCurrentLoad(version: Long, item: GenericMediaItem): Boolean =
        version == loadVersion && !stopped && currentMediaItem?.let {
            it.mediaId == item.mediaId && it.uri == item.uri
        } == true

    // Queue edits can cancel a lookup before it starts hashing on the worker.
    private suspend fun <T> inspectOffline(block: () -> T): T =
        offlineLookup.withLock { withContext(Dispatchers.IO) { block() } }

    private fun cancelResolution() {
        resolveJob?.cancel()
        resolveJob = null
        selectedPreloadStream?.cancel()
        selectedPreloadStream = null
    }

    /**
     * Turns a queue entry into something AVPlayer can open.
     *
     * Queue entries are video ids (the Android player resolves them inside its MediaSource), plain
     * sandbox paths for files, or already-resolved http(s)/HLS URLs. Only the first kind needs a
     * lookup: the format row is reused until it expires, then YouTube is asked again.
     */
    private suspend fun resolveUri(item: GenericMediaItem): ResolvedSource? {
        val raw = item.uri?.takeIf { it.isNotBlank() } ?: item.mediaId
        if (raw.startsWith("file://") || raw.startsWith("/")) return ResolvedSource(raw, "local")
        if (raw.startsWith("http://") || raw.startsWith("https://")) return remoteSource(raw, "direct")

        val isVideo = raw.startsWith(MERGING_DATA_TYPE.VIDEO)
        val videoId = raw.removePrefix(MERGING_DATA_TYPE.VIDEO)
        val cacheKey = if (isVideo) "${MERGING_DATA_TYPE.VIDEO}$videoId" else videoId
        recentStreams.remove(cacheKey)?.takeIf { it.canStart() }?.let {
            recentStreams[cacheKey] = it
            return it.copy(kind = "url_cache")
        }
        val preferencesVersion = streamPreferencesVersion
        val cached = streamRepository.getNewFormat(cacheKey).firstOrNull()
        val cachedUrl = if (isVideo) cached?.videoUrl else cached?.audioUrl
        if (cached != null && cachedUrl != null && cached.expiredTime > now()) {
            Logger.d("AvPlayer", "cached stream for $videoId (itag ${cached.itag})")
            val expiresAt = cached.expiredTime.toInstant(TimeZone.currentSystemDefault()).epochSeconds
            val source = remoteSource(cachedUrl, "format_cache", expiresAt)
            if (source.canStart()) {
                if (preferencesVersion == streamPreferencesVersion) cacheStream(cacheKey, source)
                return source
            }
        }

        val fresh =
            streamRepository
                .getStream(dataStoreManager, videoId, isDownloading = false, isVideo = isVideo)
                .filterNotNull()
                .lastOrNull()
        if (fresh == null) Logger.e("AvPlayer", "no stream URL for $videoId")
        return fresh?.let {
            val source = remoteSource(withoutRange(it), "extracted")
            if (!LiveStreamRegistry.isLive(videoId) && !HlsAudioFallbacks.isActive(videoId) &&
                preferencesVersion == streamPreferencesVersion) cacheStream(cacheKey, source)
            source
        }
    }

    private fun remoteSource(url: String, kind: String, formatExpiry: Long? = null): ResolvedSource {
        val expiry = url.substringAfter('?', "").substringBefore('#').split('&')
            .firstNotNullOfOrNull { field -> field.takeIf { it.startsWith("expire=") }?.substringAfter('=')?.toLongOrNull() }
        val expiresAt = if (formatExpiry == null) expiry else minOf(formatExpiry, expiry ?: formatExpiry)
        return ResolvedSource(url, kind, expiresAt)
    }

    private fun cacheStream(key: String, source: ResolvedSource) {
        if (source.expiresAt == null || !source.canStart()) return
        recentStreams[key] = source
        if (recentStreams.size > 4) recentStreams.remove(recentStreams.keys.first())
    }

    /**
     * `getStream` tailors its URL to ExoPlayer: a fixed `range=0-<size>` query keeps the byte
     * window deterministic there. AVPlayer negotiates ranges through HTTP headers itself and the
     * same query would pin it to that one window, so hand it the plain URL.
     */
    private fun withoutRange(url: String): String = url.substringBefore("&range=")

    private fun playbackUrl(url: String): NSURL? =
        if (url.startsWith("http://") || url.startsWith("https://") || url.startsWith("file://")) {
            NSURL.URLWithString(url)
        } else {
            NSURL.fileURLWithPath(url)
        }

    private fun playResolved(
        item: GenericMediaItem,
        source: ResolvedSource,
    ) {
        val nsUrl = playbackUrl(source.url) ?: run {
            failLoad(item, "Invalid playback URL")
            return
        }

        detachItemObserver()
        val asset = AVURLAsset(uRL = nsUrl, options = null)
        val newItem = AVPlayerItem(asset = asset)
        startupSource = source.kind
        startupMark?.let {
            Logger.i("PlaybackLatency", "source=${source.kind} resolved_ms=${it.elapsedNow().inWholeMilliseconds}")
        }
        playerItem = newItem
        player.pause() // Do not render a new item before its requested EQ is attached.
        player.replaceCurrentItemWithPlayerItem(newItem)
        attachItemObserver(newItem)

        if (pendingPositionMs > 0L) {
            player.seekToTime(
                CMTimeMakeWithSeconds(pendingPositionMs / 1000.0, 600),
                toleranceBefore = CMTimeMakeWithSeconds(0.0, 600),
                toleranceAfter = CMTimeMakeWithSeconds(0.0, 600),
            )
        }
        configureActiveEqualizer(newItem, source.kind == "local")
    }

    private fun failLoad(
        item: GenericMediaItem,
        message: String,
    ) {
        clearStartupMeasurement()
        setState(PlayerConstants.STATE_IDLE)
        notifyIsPlaying(false)
        notifyLoading(false)
        Logger.e("AvPlayer", "load failed for ${item.mediaId}: $message")
        listeners.toList().forEach {
            it.onPlayerError(
                PlayerError(
                    errorCode = 0,
                    errorCodeName = "ERROR_CODE_IO_NETWORK_CONNECTION_FAILED",
                    message = message,
                ),
            )
        }
    }

    private fun startOutput(item: AVPlayerItem, startImmediately: Boolean = false) {
        if (playerItem !== item || !effectsReady || !_playWhenReady) return
        val mark = startupMark
        if (mark != null && startupObserver == null) {
            val startPosition = maxOf(currentPosition, pendingPositionMs)
            startupObserver = player.addPeriodicTimeObserverForInterval(CMTimeMakeWithSeconds(0.01, 600), null) {
                if (playerItem === item && startupMark === mark && isPlaying && currentPosition > startPosition) {
                    Logger.i("PlaybackLatency", "source=$startupSource advancing_ms=${mark.elapsedNow().inWholeMilliseconds}")
                    clearStartupMeasurement()
                    tick()
                }
            }
        }
        val rate = _playbackParameters.speed.coerceIn(0.25f, 4f)
        if (startImmediately) player.playImmediatelyAtRate(rate)
        else {
            player.play()
            applyRate()
        }
        if (fadeJob != null) incoming?.takeIf { it.effectsReady }?.player?.let { standby ->
            standby.play()
            standby.rate = rate
        }
    }

    private fun clearStartupObserver() {
        startupObserver?.let { player.removeTimeObserver(it) }
        startupObserver = null
    }

    private fun clearStartupMeasurement() {
        clearStartupObserver()
        startupMark = null
    }

    private fun attachItemObserver(item: AVPlayerItem) {
        endObserver =
            NSNotificationCenter.defaultCenter.addObserverForName(
                name = AVPlayerItemDidPlayToEndTimeNotification,
                `object` = item,
                queue = NSOperationQueue.mainQueue,
            ) {
                if (playerItem === item) onEnded()
            }
    }

    private fun detachItemObserver() {
        effectsReady = false
        effectsConfiguring = false
        effectsVersion++
        playerItem?.let { IosEqualizerBridge.renderer?.detach(it) }
        endObserver?.let {
            NSNotificationCenter.defaultCenter.removeObserver(it)
            endObserver = null
        }
    }

    private fun onEnded() {
        incoming?.takeIf {
            fadeJob != null && fadeFraction > 0.0 && it.effectsReady &&
                it.player.timeControlStatus == AVPlayerTimeControlStatusPlaying
        }
            ?.let { promote(it); return }
        if (repeatMode == PlayerConstants.REPEAT_MODE_ONE) {
            player.seekToTime(CMTimeMakeWithSeconds(0.0, 600))
            if (effectsReady && _playWhenReady) player.play()
            return
        }
        val next =
            when {
                index + 1 < items.size -> index + 1
                repeatMode == PlayerConstants.REPEAT_MODE_ALL && items.isNotEmpty() -> 0
                else -> -1
            }
        if (next >= 0) {
            load(next, 0L, _playWhenReady, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_AUTO)
        } else {
            cancelIncoming()
            setState(PlayerConstants.STATE_ENDED)
            notifyIsPlaying(false)
            notifyLoading(false)
        }
    }

    private fun tick() {
        val item = playerItem ?: return
        if (stopped || (currentState == PlayerConstants.STATE_ENDED && !isPlaying)) return
        if (item.status == AVPlayerItemStatusFailed) {
            if (!reportedFailure) {
                reportedFailure = true
                clearStartupMeasurement()
                cancelIncoming()
                setState(PlayerConstants.STATE_IDLE)
                notifyIsPlaying(false)
                notifyLoading(false)
                val error = item.error
                Logger.e(
                    "AvPlayer",
                    "item failed: code=${error?.code} '${error?.localizedDescription}' userInfo=${error?.userInfo}",
                )
                // The URL may have expired between the format row being written and this play;
                // mark it stale so the next attempt resolves a fresh one.
                currentMediaItem?.let { mediaItem ->
                    val cacheKey = mediaItem.uri?.takeIf { it.isNotBlank() } ?: mediaItem.mediaId
                    if (!cacheKey.startsWith("/") && "://" !in cacheKey) {
                        recentStreams.remove(cacheKey)
                        scope.launch { streamRepository.invalidateFormat(cacheKey) }
                    }
                }
                listeners.toList().forEach {
                    it.onPlayerError(
                        PlayerError(
                            errorCode = (error?.code ?: 0L).toInt(),
                            errorCodeName = "ERROR_CODE_IO_NETWORK_CONNECTION_FAILED",
                            message = error?.localizedDescription,
                        ),
                    )
                }
            }
            return
        }
        val seconds = CMTimeGetSeconds(item.duration)
        lastDuration = if (seconds.isFinite() && seconds > 0.0) (seconds * 1000).roundToLong() else 0L
        lastBufferedPosition = bufferedEndMs(item)

        val state =
            when (item.status) {
                AVPlayerItemStatusReadyToPlay -> if (_playWhenReady && !isPlaying) {
                    PlayerConstants.STATE_BUFFERING
                } else {
                    PlayerConstants.STATE_READY
                }
                else -> PlayerConstants.STATE_BUFFERING
            }
        setState(state)
        notifyIsPlaying(isPlaying)
        notifyLoading(_playWhenReady && !isPlaying)
        prepareIncoming()
        maybeStartFade()
    }

    private fun bufferedEndMs(item: AVPlayerItem): Long {
        val range = (item.loadedTimeRanges.lastOrNull() as? NSValue)?.CMTimeRangeValue ?: return currentPosition
        val end = CMTimeGetSeconds(CMTimeRangeGetEnd(range))
        return if (end.isFinite() && end >= 0.0) (end * 1000).roundToLong() else currentPosition
    }

    private fun setState(state: Int, force: Boolean = false) {
        if (state == currentState && !force) return
        currentState = state
        listeners.toList().forEach { it.onPlaybackStateChanged(state) }
        if (state == PlayerConstants.STATE_ENDED) notifyIsPlaying(false)
    }

    private fun notifyIsPlaying(playing: Boolean) {
        if (playing == lastIsPlaying) return
        lastIsPlaying = playing
        listeners.toList().forEach { it.onIsPlayingChanged(playing) }
    }

    private fun notifyLoading(loading: Boolean) {
        if (loading == lastLoading) return
        lastLoading = loading
        listeners.toList().forEach { it.onIsLoadingChanged(loading) }
    }

    private fun notifyTimeline() {
        listeners.toList().forEach { it.onTimelineChanged(items, "avplayer") }
    }

    private fun notifySeeked(positionMs: Long) {
        listeners.toList().forEach { it.onSeeked(positionMs) }
    }

    private fun applyRate() {
        val speed = _playbackParameters.speed.coerceIn(0.25f, 4f)
        if (effectsReady && (isPlaying || _playWhenReady)) {
            player.rate = speed
            if (fadeJob != null) incoming?.takeIf { it.effectsReady }?.player?.rate = speed
        }
    }

    private fun applyVolume() {
        val gains = linearAudioGains(if (fadeJob != null) fadeFraction else 0.0, _volume * sleepFadeFactor)
        player.volume = gains.first
        incoming?.player?.volume = if (fadeJob != null) gains.second else 0f
    }

    internal val overlapping: Boolean get() = fadeJob != null
    internal val standbyItem: AVPlayerItem? get() = incoming?.item
    internal val standbyReady: Boolean get() = incoming?.let {
        it.effectsReady && it.item.status == AVPlayerItemStatusReadyToPlay
    } == true
    internal val activeItem: AVPlayerItem? get() = playerItem
    internal val standbyPosition: Long get() = incoming?.player?.currentTime()?.let {
        val seconds = CMTimeGetSeconds(it)
        if (seconds.isFinite()) (seconds * 1000).roundToLong() else 0L
    } ?: 0L

    override fun setEqualizer(bandsDb: List<Float>, preampDb: Float) {
        eqBands = bandsDb.take(10).map { if (it.isFinite()) it else 0f }
        eqPreamp = if (preampDb.isFinite()) preampDb else 0f
        playerItem?.let { configureActiveEqualizer(it) }
        incoming?.let(::configureIncomingEqualizer)
    }

    private fun configureActiveEqualizer(item: AVPlayerItem, startImmediately: Boolean = false) {
        val version = ++effectsVersion
        effectsReady = false
        effectsConfiguring = true
        configureEqualizer(item) { error ->
            if (playerItem !== item || version != effectsVersion) return@configureEqualizer
            effectsConfiguring = false
            effectsReady = error == null
            if (error != null) effectFailure(error)
            else if (isPlaying) applyRate()
            else startOutput(item, startImmediately)
        }
    }

    private fun configureIncomingEqualizer(deck: Deck) {
        deck.effectsReady = false
        deck.prerolled = false
        deck.prerollRequested = false
        deck.prerollVersion++
        deck.player.cancelPendingPrerolls()
        configureEqualizer(deck.item) { error ->
            when {
                playerItem === deck.item -> {
                    // The native tap can report loss of processing long after attachment.
                    // Its callback follows the item through promotion to the active deck.
                    if (error != null) effectFailure(error)
                }
                incoming === deck -> {
                    deck.effectsReady = error == null
                    if (error != null) {
                        cancelIncoming()
                        failedPreloadId = deck.id
                        Logger.w("AudioEffects", "Next item cannot apply EQ; normal transition will surface the error")
                    } else if (fadeJob != null && _playWhenReady) {
                        deck.player.play()
                        deck.player.rate = _playbackParameters.speed.coerceIn(0.25f, 4f)
                    }
                }
                else -> Unit
            }
        }
    }

    private fun configureEqualizer(item: AVPlayerItem, completion: (String?) -> Unit) {
        val renderer = IosEqualizerBridge.renderer
        if (renderer == null) {
            completion(if (eqPreamp != 0f || eqBands.any { it != 0f })
                "Native equalizer renderer is unavailable" else null)
        } else renderer.apply(item, eqBands.joinToString(","), eqPreamp.toDouble(), completion)
    }

    private fun effectFailure(message: String) {
        effectsReady = false
        cancelIncoming()
        clearStartupMeasurement()
        player.pause(); _playWhenReady = false
        notifyLoading(false)
        Logger.e("AudioEffects", message)
        listeners.toList().forEach { it.onPlayerError(PlayerError(
            errorCode = -10001, errorCodeName = message, message = message)) }
    }

    private fun nextIndex(): Int = when {
        repeatMode == PlayerConstants.REPEAT_MODE_ONE -> -1
        index + 1 in items.indices -> index + 1
        repeatMode == PlayerConstants.REPEAT_MODE_ALL && items.size > 1 -> 0
        else -> -1
    }
    private fun isAudio(item: GenericMediaItem) =
        !(item.uri?.takeIf { it.isNotBlank() } ?: item.mediaId).startsWith(MERGING_DATA_TYPE.VIDEO)

    private fun queueSource(target: Int): QueueSource? =
        items.getOrNull(target)?.let { QueueSource(target, it.mediaId, it.uri) }

    private fun canFadeInto(next: GenericMediaItem): Boolean {
        val current = currentMediaItem ?: return false
        val sameAlbum = current.mediaId in albumTrackIds && next.mediaId in albumTrackIds
        return fadeEnabled && !crossfadeSuppressed && isAudio(current) && isAudio(next) && !(skipAlbum && sameAlbum)
    }

    private fun prepareIncoming() {
        if (stopped || !_playWhenReady || !isPlaying || incomingJob != null || incoming != null ||
            playerItem?.status != AVPlayerItemStatusReadyToPlay) return
        val target = nextIndex()
        val next = items.getOrNull(target) ?: return
        val key = queueSource(target) ?: return
        if (key.id == failedPreloadId || !isAudio(next)) return
        preparingSource = key
        val version = ++preparationVersion
        incomingJob = scope.launch {
            var acquired: String? = null
            try {
                val offlineRevision = IosOfflineStore.playbackRevision.value
                val local = inspectOffline { IosOfflineStore.acquire(next.mediaId).also { acquired = it } }
                val resolved = if (local != null) {
                    ResolvedSource(local, "local")
                } else {
                    scope.async { resolveUri(next) }.also { preloadStream = it }.await()
                }
                currentCoroutineContext().ensureActive()
                if (version != preparationVersion || key != queueSource(nextIndex()) ||
                    offlineRevision != IosOfflineStore.playbackRevision.value) return@launch
                val adaptive = LiveStreamRegistry.isLive(key.id) || HlsAudioFallbacks.isActive(key.id) ||
                    resolved?.url?.substringBefore('?')?.endsWith(".m3u8", ignoreCase = true) == true
                if (resolved == null || !resolved.canStart() || (adaptive && !canFadeInto(next))) {
                    failedPreloadId = key.id
                    return@launch
                }
                val nsUrl = requireNotNull(playbackUrl(resolved.url))
                val item = AVPlayerItem(asset = AVURLAsset(nsUrl, null)).apply {
                    if (!adaptive) preferredForwardBufferDuration = 1.0
                }
                val standby = AVPlayer().apply {
                    automaticallyWaitsToMinimizeStalling = true
                    preventsDisplaySleepDuringVideoPlayback = false
                    volume = 0f
                    replaceCurrentItemWithPlayerItem(item)
                }
                val deck = Deck(standby, item, key, resolved, acquired, offlineRevision)
                acquired = null
                incoming = deck
                edgeJob?.cancel()
                edgeJob = scope.launch {
                    val preparation = TimeSource.Monotonic.markNow()
                    while (isActive && incoming === deck && fadeJob == null) {
                        if (deck.item.status == AVPlayerItemStatusFailed || !deck.resolved.canStart()) {
                            cancelIncoming()
                            failedPreloadId = key.id
                            break
                        }
                        maybeStartFade()
                        if (incoming !== deck || fadeJob != null) break
                        val canFade = canFadeInto(next)
                        if (!adaptive && !deck.prerollRequested && deck.effectsReady &&
                            deck.item.status == AVPlayerItemStatusReadyToPlay && standby.status == AVPlayerStatusReadyToPlay) {
                            deck.prerollRequested = true
                            val prerollVersion = deck.prerollVersion
                            standby.prerollAtRate(1f) { finished ->
                                scope.launch {
                                    if (incoming === deck && deck.prerollVersion == prerollVersion) {
                                        deck.prerolled = finished
                                    }
                                }
                            }
                        }
                        if (!canFade && deck.prerolled) break
                        if (!canFade && preparation.elapsedNow().inWholeSeconds >= 8) {
                            standby.cancelPendingPrerolls()
                            if (deck.item.status != AVPlayerItemStatusReadyToPlay) {
                                cancelIncoming()
                                failedPreloadId = key.id
                            }
                            break
                        }
                        val speed = _playbackParameters.speed.coerceIn(0.25f, 4f)
                        val near = _playWhenReady && lastDuration > 0 && (lastDuration - currentPosition) / speed <= fadeDuration + 1000
                        delay(if (near) 50 else 500)
                    }
                }
                configureIncomingEqualizer(deck)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                failedPreloadId = next.mediaId
                Logger.w("AudioEffects", "Next track could not be prepared for overlap; normal queue resolution remains available")
            }
            finally {
                withContext(NonCancellable + Dispatchers.IO) { acquired?.let(IosOfflineStore::release) }
                if (version == preparationVersion) {
                    incomingJob = null
                    preparingSource = null
                    preloadStream = null
                }
            }
        }
    }

    private fun cancelIncoming() {
        val wasFading = fadeJob != null
        failedPreloadId = null
        preparationVersion++
        incomingJob?.cancel(); incomingJob = null
        preloadStream?.cancel(); preloadStream = null
        preparingSource = null
        edgeJob?.cancel(); edgeJob = null
        fadeJob?.cancel(); fadeJob = null; fadeFraction = 0.0
        val old = incoming; incoming = null
        old?.player?.cancelPendingPrerolls()
        old?.player?.pause()
        old?.item?.let { IosEqualizerBridge.renderer?.detach(it) }
        old?.player?.replaceCurrentItemWithPlayerItem(null)
        old?.lease?.let { leaseCleanup.launch { IosOfflineStore.release(it) } }
        applyVolume()
        if (wasFading) listeners.toList().forEach { it.onCrossfadeStateChanged(false) }
    }

    private fun maybeStartFade() {
        if (fadeJob != null) return
        val deck = incoming ?: return
        if (deck.offlineRevision != IosOfflineStore.playbackRevision.value) {
            cancelIncoming()
            return
        }
        if (!_playWhenReady || !effectsReady) return
        val next = items.getOrNull(deck.target) ?: return
        if (!canFadeInto(next) || !deck.effectsReady || deck.item.status != AVPlayerItemStatusReadyToPlay ||
            deck.source != queueSource(nextIndex()) || !deck.resolved.canStart()) return
        val seconds = CMTimeGetSeconds(deck.item.duration)
        if (!seconds.isFinite() || seconds <= 0) return
        val speed = _playbackParameters.speed.coerceIn(0.25f, 4f).toDouble()
        val length = boundedAudioFadeMs(fadeDuration, (lastDuration / speed).roundToLong(), (seconds * 1000 / speed).roundToLong())
        val remaining = ((lastDuration - currentPosition) / speed).roundToLong()
        if (length <= 0 || remaining !in 1L..length) return
        fadeFraction = 0.0
        deck.player.cancelPendingPrerolls()
        deck.item.preferredForwardBufferDuration = 0.0
        deck.player.play(); deck.player.rate = _playbackParameters.speed.coerceIn(0.25f, 4f)
        fadeJob = scope.launch {
            var elapsed = 0.0
            var mark = TimeSource.Monotonic.markNow()
            var waiting = 0.0
            var rampDuration = length.toDouble()
            while (isActive && incoming === deck) {
                if (!_playWhenReady) {
                    waiting = 0.0
                    delay(200)
                    mark = TimeSource.Monotonic.markNow()
                    continue
                }
                delay(20)
                val delta = mark.elapsedNow().inWholeNanoseconds / 1_000_000.0
                mark = TimeSource.Monotonic.markNow()
                if (deck.item.status == AVPlayerItemStatusFailed) {
                    Logger.w("AudioEffects", "Incoming item failed; restoring outgoing gain")
                    cancelIncoming(); failedPreloadId = deck.id; return@launch
                }
                if (!_playWhenReady) continue
                if (deck.player.timeControlStatus != AVPlayerTimeControlStatusPlaying) {
                    // Allow AVPlayer to schedule the incoming audio after play or resume.
                    // Hold the current gains during this window and abandon a sustained stall.
                    waiting += delta
                    if (waiting > 250) {
                        Logger.w("AudioEffects", "Incoming overlap stalled; restoring outgoing gain")
                        cancelIncoming(); failedPreloadId = deck.id; return@launch
                    }
                    continue
                }
                if (elapsed == 0.0) {
                    rampDuration = minOf(rampDuration, ((lastDuration - currentPosition) / speed).coerceAtLeast(1.0))
                }
                waiting = 0.0
                elapsed += delta
                fadeFraction = (elapsed / rampDuration).coerceIn(0.0, 1.0)
                applyVolume()
                if (fadeFraction >= 1.0) { promote(deck); return@launch }
            }
        }
        if (incoming === deck && fadeJob != null) listeners.toList().forEach { it.onCrossfadeStateChanged(true) }
    }

    private fun promote(deck: Deck) {
        if (incoming !== deck || deck.source != queueSource(deck.target)) return
        edgeJob?.cancel(); edgeJob = null
        fadeJob?.cancel(); fadeJob = null
        detachItemObserver()
        player.pause(); player.replaceCurrentItemWithPlayerItem(null)
        releaseOfflineLease()
        incoming = null; fadeFraction = 0.0
        clearStartupMeasurement()
        index = deck.target; pendingPositionMs = 0; reportedFailure = false
        adopt(deck)
        applyRate()
        listeners.toList().forEach { it.onMediaItemTransition(currentMediaItem, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_AUTO) }
        notifyTimeline()
        setState(PlayerConstants.STATE_READY, force = true)
        listeners.toList().forEach { it.onCrossfadeStateChanged(false) }
        tick()
    }

    private fun adopt(deck: Deck) {
        clearStartupObserver()
        timeObserver?.let { player.removeTimeObserver(it) }
        deck.player.cancelPendingPrerolls()
        deck.item.preferredForwardBufferDuration = 0.0
        player = deck.player; playerItem = deck.item; offlineLease = deck.lease
        effectsReady = deck.effectsReady
        val durationSeconds = CMTimeGetSeconds(deck.item.duration)
        lastDuration = if (durationSeconds.isFinite() && durationSeconds > 0) (durationSeconds * 1000).roundToLong() else 0
        lastBufferedPosition = bufferedEndMs(deck.item)
        IosPlayback.player = player
        attachItemObserver(deck.item)
        timeObserver = player.addPeriodicTimeObserverForInterval(CMTimeMakeWithSeconds(0.5, 600), null) { tick() }
        applyVolume()
    }

    private companion object {
        const val SEEK_STEP_MS = 10_000L
        const val PREV_REWIND_MS = 3_000L
    }
}
