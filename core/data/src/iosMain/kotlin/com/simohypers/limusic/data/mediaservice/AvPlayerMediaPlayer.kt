package com.simohypers.limusic.data.mediaservice

import com.simohypers.limusic.common.MERGING_DATA_TYPE
import com.simohypers.limusic.common.linearAudioGains
import com.simohypers.limusic.common.boundedAudioFadeMs
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.collect
import kotlin.time.TimeSource
import com.simohypers.limusic.domain.data.player.GenericCastState
import com.simohypers.limusic.domain.data.player.GenericMediaItem
import com.simohypers.limusic.domain.data.player.GenericPlaybackParameters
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.launch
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
import platform.AVFoundation.AVPlayerTimeControlStatusPlaying
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.CMTimeRangeValue
import platform.AVFoundation.addPeriodicTimeObserverForInterval
import platform.AVFoundation.automaticallyWaitsToMinimizeStalling
import platform.AVFoundation.currentItem
import platform.AVFoundation.currentTime
import platform.AVFoundation.duration
import platform.AVFoundation.error
import platform.AVFoundation.loadedTimeRanges
import platform.AVFoundation.pause
import platform.AVFoundation.play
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
 * How many queue entries [AvPlayerMediaPlayer.preResolveNext] warms. Two, so a skip lands on a
 * track that is already resolved as well as the one that would have played next.
 */
private const val PRE_RESOLVE_AHEAD = 2

/**
 * AVPlayer backend for [MediaPlayerInterface].
 *
 * The queue, the shuffle order and the repeat policy are owned by the common playback handler;
 * this class mirrors them and plays one item at a time. It deliberately starts from a single
 * AVPlayer rather than AVQueuePlayer: the handler replaces the whole queue often, and one item
 * makes a replacement an explicit, observable event.
 */
@OptIn(ExperimentalForeignApi::class)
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
    private class Deck(val player: AVPlayer, val item: AVPlayerItem, val target: Int,
                       val id: String, val lease: String?, var effectsReady: Boolean = false)
    private var incoming: Deck? = null
    private var incomingJob: Job? = null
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
    private val leaseCleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private fun releaseOfflineLease() {
        val path = offlineLease ?: return
        offlineLease = null
        leaseCleanup.launch { IosOfflineStore.release(path) }
    }
    private var resolveJob: Job? = null
    private var preResolveJob: Job? = null

    private var items = emptyList<GenericMediaItem>()
    private var index = -1
    private var playerItem: AVPlayerItem? = null
    private var endObserver: NSObjectProtocol? = null
    private var timeObserver: Any? = null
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
    }

    // ---------------------------------------------------------------- playback control

    override fun play() {
        _playWhenReady = true
        stopped = false
        val item = playerItem
        if (item != null) configureEqualizer(item) { error ->
            if (playerItem !== item) return@configureEqualizer
            if (error != null) effectFailure(error)
            else if (_playWhenReady) {
                player.play()
                if (fadeJob != null) incoming?.player?.play()
                applyRate(); tick()
            }
        }
        tick()
    }

    override fun pause() {
        _playWhenReady = false
        player.pause()
        incoming?.player?.pause()
        tick()
    }

    override fun stop() {
        cancelIncoming()
        _playWhenReady = false
        stopped = true
        pendingPositionMs = 0L
        resolveJob?.cancel()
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
        resolveJob?.cancel()
        pendingPositionMs = 0L
        items = emptyList()
        index = -1
        detachItemObserver()
        playerItem = null
        player.replaceCurrentItemWithPlayerItem(null)
        releaseOfflineLease()
        setState(PlayerConstants.STATE_IDLE)
        notifyTimeline()
    }

    override fun setQueue(
        items: List<GenericMediaItem>,
        currentIndex: Int,
        startPositionMs: Long,
        reload: Boolean,
        playWhenReady: Boolean?,
    ) {
        cancelIncoming()
        val target = currentIndex.coerceIn(0, items.lastIndex.coerceAtLeast(0))
        val same = !reload && items.getOrNull(target)?.mediaId == currentMediaItem?.mediaId
        this.items = items
        index = target
        playWhenReady?.let { _playWhenReady = it }
        if (items.isEmpty()) {
            clearMediaItems()
            return
        }
        if (same) {
            // The playing item stays; only the order around it changed.
            if (playWhenReady != null) {
                if (playWhenReady) player.play() else player.pause()
            }
            notifyTimeline()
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
            _playWhenReady = value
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
        sessionObservers.forEach { NSNotificationCenter.defaultCenter.removeObserver(it) }
        sessionObservers.clear()
        detachItemObserver()
        resolveJob?.cancel()
        preResolveJob?.cancel()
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
    }

    // ---------------------------------------------------------------- internals

    private fun load(
        newIndex: Int,
        positionMs: Long,
        play: Boolean,
        reason: Int,
    ) {
        val item = items.getOrNull(newIndex) ?: return
        cancelIncoming()
        loadVersion++
        val version = loadVersion
        index = newIndex
        stopped = false
        reportedFailure = false
        _playWhenReady = play
        pendingPositionMs = positionMs
        resolveJob?.cancel()
        detachItemObserver()
        playerItem = null
        player.replaceCurrentItemWithPlayerItem(null)
        releaseOfflineLease()

        setState(PlayerConstants.STATE_BUFFERING)
        notifyLoading(true)
        listeners.toList().forEach { it.onMediaItemTransition(item, reason) }
        notifyTimeline()
        Logger.d("AvPlayer", "load $newIndex ${item.mediaId} at ${positionMs}ms (play=$play)")

        // The queue only carries video ids; turning one into a playable URL is a network round
        // trip (AVPlayer cannot read youtube.com itself), so it happens off this call.
        resolveJob =
            scope.launch {
                var acquired: String? = null
                try {
                    val raw = item.uri?.takeIf { it.isNotBlank() } ?: item.mediaId
                    val local = if (!raw.startsWith(MERGING_DATA_TYPE.VIDEO)) {
                        withContext(Dispatchers.IO) {
                            runCatching { IosOfflineStore.acquire(item.mediaId) }.getOrNull()
                                .also { acquired = it }
                        }
                    } else null
                    val url = local ?: resolveUri(item, allowOffline = false)
                    currentCoroutineContext().ensureActive()
                    if (version != loadVersion || stopped || index != newIndex || items.getOrNull(newIndex)?.mediaId != item.mediaId)
                        return@launch
                    if (url == null) {
                        failLoad(item, "Aucun flux lisible pour ${item.mediaId}")
                    } else {
                        offlineLease = acquired
                        acquired = null
                        playResolved(newIndex, item, url)
                    }
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Throwable) {
                    if (index == newIndex) {
                        releaseOfflineLease()
                        failLoad(item, "Aucun flux lisible pour ${item.mediaId}")
                    }
                } finally {
                    // A cancelled resolver can finish acquiring a link before cancellation is
                    // delivered back to main. Always clean that untransferred lease.
                    withContext(NonCancellable + Dispatchers.IO) {
                        acquired?.let { IosOfflineStore.release(it) }
                    }
                }
            }

        preResolveNext(newIndex)
    }

    /**
     * Warms the formats of the next queue entries while the current one plays.
     *
     * A cold resolve is a YouTube round trip (`getStream`), measured on device at 0.6–2.5 s, and
     * it is the gap between two songs; a fresh format row already in the database costs one read.
     * Resolving writes that row, so the next [load] finds it warm and starts almost at once. The
     * job is cancelled whenever the queue moves, and its failures are logged quietly because a
     * stream YouTube refuses here will be resolved (and reported) properly when it is reached.
     */
    private fun preResolveNext(from: Int) {
        preResolveJob?.cancel()
        if (fadeEnabled) return // The overlap preloader owns the next resolve in this mode.
        val upcoming = (from + 1..from + PRE_RESOLVE_AHEAD).mapNotNull { items.getOrNull(it) }
        if (upcoming.isEmpty()) return
        preResolveJob =
            scope.launch {
                for (item in upcoming) {
                    try {
                        resolveUri(item)
                    } catch (c: CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        Logger.w("AvPlayer", "pre-resolve failed for ${item.mediaId}: ${t.message}")
                    }
                }
            }
    }

    /**
     * Turns a queue entry into something AVPlayer can open.
     *
     * Queue entries are video ids (the Android player resolves them inside its MediaSource), plain
     * sandbox paths for files, or already-resolved http(s)/HLS URLs. Only the first kind needs a
     * lookup: the format row is reused until it expires, then YouTube is asked again.
     */
    private suspend fun resolveUri(item: GenericMediaItem, allowOffline: Boolean = true): String? {
        val raw = item.uri?.takeIf { it.isNotBlank() } ?: item.mediaId
        if (allowOffline && !raw.startsWith(MERGING_DATA_TYPE.VIDEO)) {
            withContext(Dispatchers.IO) { IosOfflineStore.pathFor(item.mediaId) }?.let { return it }
        }
        if (raw.startsWith("http://") || raw.startsWith("https://") || raw.startsWith("file://")) return raw

        val isVideo = raw.startsWith(MERGING_DATA_TYPE.VIDEO)
        val videoId = raw.removePrefix(MERGING_DATA_TYPE.VIDEO)
        val cacheKey = if (isVideo) "${MERGING_DATA_TYPE.VIDEO}$videoId" else videoId
        val cached = streamRepository.getNewFormat(cacheKey).firstOrNull()
        val cachedUrl = if (isVideo) cached?.videoUrl else cached?.audioUrl
        if (cached != null && cachedUrl != null && cached.expiredTime > now()) {
            Logger.d("AvPlayer", "cached stream for $videoId (itag ${cached.itag})")
            return cachedUrl
        }

        val fresh =
            streamRepository
                .getStream(dataStoreManager, videoId, isDownloading = false, isVideo = isVideo)
                .filterNotNull()
                .lastOrNull()
        if (fresh == null) Logger.e("AvPlayer", "no stream URL for $videoId")
        return fresh?.let(::withoutRange)
    }

    /**
     * `getStream` tailors its URL to ExoPlayer: a fixed `range=0-<size>` query keeps the byte
     * window deterministic there. AVPlayer negotiates ranges through HTTP headers itself and the
     * same query would pin it to that one window, so hand it the plain URL.
     */
    private fun withoutRange(url: String): String = url.substringBefore("&range=")

    private fun playResolved(
        targetIndex: Int,
        item: GenericMediaItem,
        url: String,
    ) {
        if (stopped || index != targetIndex || items.getOrNull(targetIndex)?.mediaId != item.mediaId) return
        val nsUrl =
            if (url.startsWith("http://") || url.startsWith("https://")) {
                NSURL.URLWithString(url)
            } else if (url.startsWith("file://")) NSURL.URLWithString(url)
            else NSURL.fileURLWithPath(url)
            ?: return

        detachItemObserver()
        val asset = AVURLAsset(uRL = nsUrl, options = null)
        val newItem = AVPlayerItem(asset = asset)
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
        configureEqualizer(newItem) { error ->
            if (playerItem !== newItem) return@configureEqualizer
            if (error != null) { effectFailure(error); return@configureEqualizer }
            if (_playWhenReady) { player.play(); applyRate() } else player.pause()
            prepareIncoming()
        }
    }

    private fun failLoad(
        item: GenericMediaItem,
        message: String,
    ) {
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
            if (_playWhenReady) player.play()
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
            setState(PlayerConstants.STATE_ENDED)
            notifyIsPlaying(false)
            notifyLoading(false)
        }
    }

    private fun tick() {
        val item = playerItem ?: return
        if (stopped) return
        if (item.status == AVPlayerItemStatusFailed) {
            if (!reportedFailure) {
                reportedFailure = true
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
                currentMediaItem?.mediaId?.removePrefix(MERGING_DATA_TYPE.VIDEO)?.let { videoId ->
                    scope.launch { streamRepository.invalidateFormat(videoId) }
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
                AVPlayerItemStatusReadyToPlay -> PlayerConstants.STATE_READY
                else -> PlayerConstants.STATE_BUFFERING
            }
        setState(state)
        notifyIsPlaying(isPlaying)
        notifyLoading(_playWhenReady && state == PlayerConstants.STATE_BUFFERING)
        if (fadeEnabled && incoming == null && incomingJob == null) prepareIncoming()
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
        if (player.timeControlStatus == AVPlayerTimeControlStatusPlaying || _playWhenReady) {
            player.rate = speed
            if (fadeJob != null) incoming?.player?.rate = speed
        }
    }

    private fun applyVolume() {
        val gains = linearAudioGains(if (fadeJob != null) fadeFraction else 0.0, _volume * sleepFadeFactor)
        player.volume = gains.first
        incoming?.player?.volume = if (fadeJob != null) gains.second else 0f
    }

    internal val overlapping: Boolean get() = fadeJob != null
    internal val standbyItem: AVPlayerItem? get() = incoming?.item
    internal val activeItem: AVPlayerItem? get() = playerItem
    internal val standbyPosition: Long get() = incoming?.player?.currentTime()?.let {
        val seconds = CMTimeGetSeconds(it)
        if (seconds.isFinite()) (seconds * 1000).roundToLong() else 0L
    } ?: 0L

    override fun setEqualizer(bandsDb: List<Float>, preampDb: Float) {
        eqBands = bandsDb.take(10).map { if (it.isFinite()) it else 0f }
        eqPreamp = if (preampDb.isFinite()) preampDb else 0f
        playerItem?.let { item -> configureEqualizer(item) { error ->
            if (playerItem === item) {
                if (error != null) effectFailure(error)
                else if (_playWhenReady) { player.play(); applyRate() }
            }
        } }
        incoming?.let(::configureIncomingEqualizer)
    }

    private fun configureIncomingEqualizer(deck: Deck) {
        deck.effectsReady = false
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
        cancelIncoming()
        player.pause(); _playWhenReady = false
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

    private fun prepareIncoming() {
        if (!fadeEnabled || crossfadeSuppressed || stopped || incomingJob != null || incoming != null || playerItem == null) return
        val active = playerItem ?: return
        if (active.status != AVPlayerItemStatusReadyToPlay) return
        val activeSeconds = CMTimeGetSeconds(active.duration)
        if (!activeSeconds.isFinite() || activeSeconds <= 0) return
        val target = nextIndex(); val next = items.getOrNull(target) ?: return
        if (next.mediaId == failedPreloadId) return
        val current = currentMediaItem ?: return
        val sameAlbum = current.mediaId in albumTrackIds && next.mediaId in albumTrackIds
        if (!isAudio(current) || !isAudio(next) || (skipAlbum && sameAlbum)) return
        preResolveJob?.cancel()
        val version = ++preparationVersion
        incomingJob = scope.launch {
            var acquired: String? = null
            try {
                val url = withContext(Dispatchers.IO) { IosOfflineStore.acquire(next.mediaId).also { acquired = it } }
                    ?: resolveUri(next, allowOffline = false)
                if (url == null) { failedPreloadId = next.mediaId; return@launch }
                currentCoroutineContext().ensureActive()
                if (version != preparationVersion || target != nextIndex() || items.getOrNull(target)?.mediaId != next.mediaId) return@launch
                val nsUrl = if (url.startsWith("http") || url.startsWith("file://")) NSURL.URLWithString(url)
                    else NSURL.fileURLWithPath(url)
                val item = AVPlayerItem(asset = AVURLAsset(requireNotNull(nsUrl), null))
                val standby = AVPlayer().apply {
                    automaticallyWaitsToMinimizeStalling = true
                    preventsDisplaySleepDuringVideoPlayback = false
                    volume = 0f
                    replaceCurrentItemWithPlayerItem(item)
                }
                val deck = Deck(standby, item, target, next.mediaId, acquired)
                acquired = null
                incoming = deck
                edgeJob?.cancel()
                edgeJob = scope.launch {
                    while (isActive && incoming === deck && fadeJob == null) {
                        maybeStartFade()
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
                if (version == preparationVersion) incomingJob = null
            }
        }
    }

    private fun cancelIncoming() {
        val wasFading = fadeJob != null
        failedPreloadId = null
        preparationVersion++
        incomingJob?.cancel(); incomingJob = null
        edgeJob?.cancel(); edgeJob = null
        fadeJob?.cancel(); fadeJob = null; fadeFraction = 0.0
        val old = incoming; incoming = null
        old?.player?.pause()
        old?.item?.let { IosEqualizerBridge.renderer?.detach(it) }
        old?.player?.replaceCurrentItemWithPlayerItem(null)
        old?.lease?.let { leaseCleanup.launch { IosOfflineStore.release(it) } }
        applyVolume()
        if (wasFading) listeners.toList().forEach { it.onCrossfadeStateChanged(false) }
    }

    private fun maybeStartFade() {
        if (!fadeEnabled || crossfadeSuppressed || !_playWhenReady || fadeJob != null) return
        val deck = incoming ?: return
        if (!deck.effectsReady || deck.item.status != AVPlayerItemStatusReadyToPlay || deck.target != nextIndex()) return
        val seconds = CMTimeGetSeconds(deck.item.duration)
        if (!seconds.isFinite() || seconds <= 0) return
        val speed = _playbackParameters.speed.coerceIn(0.25f, 4f).toDouble()
        val length = boundedAudioFadeMs(fadeDuration, (lastDuration / speed).roundToLong(), (seconds * 1000 / speed).roundToLong())
        val remaining = ((lastDuration - currentPosition) / speed).roundToLong()
        if (length <= 0 || remaining !in 1L..length) return
        fadeFraction = 0.0
        deck.player.play(); deck.player.rate = _playbackParameters.speed.coerceIn(0.25f, 4f)
        fadeJob = scope.launch {
            var elapsed = 0.0
            var mark = TimeSource.Monotonic.markNow()
            var waiting = 0.0
            var rampDuration = length.toDouble()
            while (isActive && incoming === deck) {
                delay(20)
                val delta = mark.elapsedNow().inWholeNanoseconds / 1_000_000.0
                mark = TimeSource.Monotonic.markNow()
                if (deck.item.status == AVPlayerItemStatusFailed) {
                    Logger.w("AudioEffects", "Incoming item failed; restoring outgoing gain")
                    cancelIncoming(); failedPreloadId = deck.id; return@launch
                }
                if (!_playWhenReady) {
                    waiting = 0.0
                    continue
                }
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
        if (incoming !== deck || items.getOrNull(deck.target)?.mediaId != deck.id) return
        edgeJob?.cancel(); edgeJob = null
        fadeJob?.cancel(); fadeJob = null
        detachItemObserver()
        timeObserver?.let { player.removeTimeObserver(it) }; timeObserver = null
        player.pause(); player.replaceCurrentItemWithPlayerItem(null)
        releaseOfflineLease()
        incoming = null; fadeFraction = 0.0
        player = deck.player; playerItem = deck.item; offlineLease = deck.lease
        index = deck.target; pendingPositionMs = 0; reportedFailure = false
        val durationSeconds = CMTimeGetSeconds(deck.item.duration)
        lastDuration = if (durationSeconds.isFinite() && durationSeconds > 0) (durationSeconds * 1000).roundToLong() else 0
        lastBufferedPosition = bufferedEndMs(deck.item)
        IosPlayback.player = player
        attachItemObserver(deck.item)
        timeObserver = player.addPeriodicTimeObserverForInterval(CMTimeMakeWithSeconds(0.5, 600), null) { tick() }
        applyVolume(); applyRate()
        listeners.toList().forEach { it.onMediaItemTransition(currentMediaItem, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_AUTO) }
        notifyTimeline()
        setState(PlayerConstants.STATE_READY, force = true)
        listeners.toList().forEach { it.onCrossfadeStateChanged(false) }
        tick(); preResolveNext(index); prepareIncoming()
    }

    private companion object {
        const val SEEK_STEP_MS = 10_000L
        const val PREV_REWIND_MS = 3_000L
    }
}
