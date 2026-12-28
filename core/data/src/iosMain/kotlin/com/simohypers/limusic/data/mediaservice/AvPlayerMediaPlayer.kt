package com.simohypers.limusic.data.mediaservice

import com.simohypers.limusic.common.IOS_ALBUM_REPLAY_GAIN
import com.simohypers.limusic.common.taggedReplayGain
import com.simohypers.limusic.common.IOS_AUTOMIX
import com.simohypers.limusic.common.measuredTrackGain
import com.simohypers.limusic.common.silenceAwareFadeMs
import com.simohypers.limusic.common.Connectivity
import com.simohypers.limusic.common.AppVisible
import com.simohypers.limusic.common.IOS_CELLULAR_QUALITY
import com.simohypers.limusic.common.ITAG
import com.simohypers.limusic.common.STREAM_QUALITY
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import com.simohypers.limusic.common.MERGING_DATA_TYPE
import com.simohypers.limusic.common.boundedAudioFadeMs
import com.simohypers.limusic.common.linearAudioGains
import com.simohypers.limusic.common.playbackLoudnessGain
import com.simohypers.limusic.data.io.iosPathOf
import com.simohypers.limusic.domain.data.player.GenericCastState
import com.simohypers.limusic.domain.data.player.correctedAudioEndMs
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.IO
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.time.Clock
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionRouteChangeNotification
import platform.AVFAudio.setActive
import platform.AVFoundation.AVQueuePlayer
import platform.AVFoundation.AVPlayerActionAtItemEndAdvance
import platform.AVFoundation.AVPlayerActionAtItemEndPause
import platform.AVFoundation.actionAtItemEnd
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemDidPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemFailedToPlayToEndTimeErrorKey
import platform.AVFoundation.AVPlayerItemFailedToPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemPlaybackStalledNotification
import platform.AVFoundation.AVPlayerItemStatusFailed
import platform.AVFoundation.AVPlayerItemStatusReadyToPlay
import platform.AVFoundation.AVPlayerTimeControlStatusPaused
import platform.AVFoundation.AVPlayerStatusReadyToPlay
import platform.AVFoundation.cancelPendingPrerolls
import platform.AVFoundation.preferredForwardBufferDuration
import platform.AVFoundation.AVAudioTimePitchAlgorithmTimeDomain
import platform.AVFoundation.audioTimePitchAlgorithm
import platform.AVFoundation.prerollAtRate
import platform.AVFoundation.playImmediatelyAtRate
import platform.AVFoundation.playbackLikelyToKeepUp
import platform.AVFoundation.AVPlayerTimeControlStatusPlaying
import platform.AVFoundation.AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.AVURLAssetPreferPreciseDurationAndTimingKey
import platform.AVFoundation.AVAssetTrack
import platform.AVFoundation.AVKeyValueStatusLoaded
import platform.AVFoundation.AVMediaTypeAudio
import platform.AVFoundation.AVMediaTypeVideo
import platform.AVFoundation.forwardPlaybackEndTime
import platform.AVFoundation.tracksWithMediaType
import platform.AVFoundation.timeRange
import kotlinx.cinterop.readValue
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
import platform.AVFoundation.resourceLoader
import platform.darwin.dispatch_get_main_queue
import kotlinx.coroutines.withTimeoutOrNull
import platform.AVFoundation.seekToTime
import platform.AVFoundation.status
import platform.AVFoundation.timeControlStatus
import platform.AVFoundation.volume
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMakeWithSeconds
import platform.CoreMedia.CMTimeRangeGetEnd
import platform.CoreMedia.kCMTimeInvalid
import platform.Foundation.NSNotificationCenter
import platform.UIKit.UIBackgroundTaskIdentifier
import platform.UIKit.UIApplication
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSError
import platform.Foundation.NSURL
import platform.Foundation.NSValue
import platform.darwin.NSObjectProtocol
import kotlin.math.roundToLong

/**
 * Never adopt a signed URL close to expiry. Bound native preroll for a standby item.
 */
private const val PRELOAD_EXPIRY_MARGIN_MS = 15_000L
private const val PRELOAD_TIMEOUT_MS = 8_000L

/**
 * A playing item whose clock stops without a command is a stall. AVPlayer reports it as
 * `WaitingToPlayAtSpecifiedRate` and is supposed to resume by itself; in practice a connection
 * that dies mid-track can leave it waiting forever (the reported "song stops halfway" symptom).
 * The periodic time observer cannot detect it, because AVPlayer stops calling it once the clock
 * stops. A watchdog on its own clock calls [AvPlayerMediaPlayer.tick] every 500 ms, and a track
 * that has not moved for [STALL_AFTER_MS] is reloaded at the same position with a fresh URL.
 */
private const val WATCHDOG_INTERVAL_MS = 500L
private const val STALL_AFTER_MS = 4_000L

/**
 * How long an item that has never produced a sample may sit at 0 ms before it counts as stalled.
 *
 * A freshly created `AVPlayerItem` takes a variable time to answer: the URL round trip, the first
 * moov atom, the first samples. On a phone that can take several seconds, and AVPlayer usually
 * posts a playback-stalled notification meanwhile. Flagging that as a dead stream reloaded the
 * track five seconds in, then blamed the extractor for the stream that had never failed.
 */
private const val STARTUP_STALL_AFTER_MS = 12_000L

/** Uninterrupted sound for this long clears the retry budget from an earlier recovery. */
private const val HEALTHY_AFTER_MS = 10_000L

/** Reloads after a stall before giving up, so a dead network cannot reload forever. */
private const val MAX_STALL_RECOVERIES = 3

/**
 * How close to the end counts as "finished", not "stalled": inside that window AVPlayer may sit
 * in `waiting` for a moment before delivering the end notification, and a reload there would
 * replay the last second instead of moving on.
 */
private const val STALL_MIN_REMAINING_MS = 2_000L

/** URL and timing for the same progressive rendition. Unknown or adaptive streams have no hint. */
private data class ResolvedStream(
    val url: String,
    val durationMs: Long,
    val offlineId: String? = null,
    val expiresAt: LocalDateTime? = null,
    val fromFormatCache: Boolean = false,
    val loudnessDb: Float? = null,
    val signal: SignalMeasurement? = null,
    val itag: Int? = null,
    val extractorDurationMs: Long? = null,
    val extractorCatalogSeconds: Int? = null,
    val timingIdentity: String? = null,
    val decodedEndMs: Long? = null,
    val contentLength: Long? = null,
    val mimeType: String? = null,
    val hlsPlaylist: String? = null,
)

/**
 * AVPlayer backend for [MediaPlayerInterface].
 *
 * The queue, the shuffle order and the repeat policy are owned by the common playback handler;
 * this class mirrors them with one authoritative AVPlayer item and at most one prepared
 * successor. An explicit promotion keeps queue transitions observable.
 */
@OptIn(ExperimentalForeignApi::class)
internal class AvPlayerMediaPlayer(
    private val streamRepository: StreamRepository,
    private val dataStoreManager: DataStoreManager,
    fadeEnabledChanges: Flow<String> = dataStoreManager.crossfadeEnabled,
    fadeDurationChanges: Flow<Int> = dataStoreManager.crossfadeDuration,
    skipAlbumChanges: Flow<String> = dataStoreManager.crossfadeSkipAlbum,
    continuousPlaybackChanges: Flow<Boolean> = dataStoreManager.iosContinuousPlayback,
) : MediaPlayerInterface {
    private fun makePlayer() = AVQueuePlayer().apply {
        actionAtItemEnd = AVPlayerActionAtItemEndPause
        automaticallyWaitsToMinimizeStalling = true
        preventsDisplaySleepDuringVideoPlayback = false
    }

    private data class QueueSlot(val index: Int, val mediaId: String, val uri: String?)
    private class Deck(
        val slot: QueueSlot,
        private val standbyPlayer: Lazy<AVQueuePlayer>,
        val item: AVPlayerItem,
        val asset: AVURLAsset,
        val resources: PlaybackResources,
        val resolved: ResolvedStream,
        val lease: String?,
        val offlineRevision: Long,
    ) {
        var effectsReady = false
        var prerolled = false
        var prerollCompleted = false
        var nativeQueue: AVQueuePlayer? = null
        var audioTrackEndMs = 0L
        var decodedEndMs = resolved.decodedEndMs
        var timingRequested = false
        var timingJob: Job? = null

        val player: AVQueuePlayer get() = standbyPlayer.value
        val hasStandbyPlayer: Boolean get() = standbyPlayer.isInitialized()

        val buffered: Boolean
            get() = prerolled || resolved.offlineId != null || item.playbackLikelyToKeepUp
    }

    private class PlaybackResources(
        val asset: AVURLAsset,
        val rangeLoader: IosStreamResourceLoader? = null,
        val playlistLoader: IosHlsPlaylistLoader? = null,
    ) {
        fun close() { rangeLoader?.close() }
    }

    private var player = makePlayer()
    private var prepared: Deck? = null
    private var activeStream: ResolvedStream? = null
    private var activeAsset: AVURLAsset? = null
    private var activeResources: PlaybackResources? = null
    private var hlsSession = 0L
    private var seekPending = false
    private var seekGeneration = 0L
    private var playbackRequested = false
    private var edgeWatch: Job? = null
    private var fadeJob: Job? = null
    private var fadeFraction = 0.0
    private var fadeEnabled = false
    private var continuousPlayback = true
    private var normalizeLoudness = false
    private var autoMix = false
    private var albumReplayGain = false
    private var loudnessTargetOffset = 0
    private var requestedFadeMs = 5_000
    private var skipAlbumFade = false
    private var warmingSlot: QueueSlot? = null
    private var warmingSecondSlot: QueueSlot? = null
    private var selectionGeneration = 0L
    private var warmingUrl: Deferred<ResolvedStream?>? = null
    private var warmRevision = 0L
    private var blockedWarmSlot: QueueSlot? = null
    private var startupMark: TimeMark? = null
    private var startupObserver: Any? = null
    private var startupTimeout: Job? = null
    private var startupSource = "pending"
    private var startupContext = "cold"
    private var outputHasAdvanced = false
    private var sessionPrepared = false
    private var firstOutputJob: Job? = null
    private val sessionObservers = mutableListOf<NSObjectProtocol>()
    private val listeners = mutableListOf<MediaPlayerListener>()

    // The handler calls into the player from the main thread and AVPlayer wants its item swapped
    // there too; stream resolution is the only thing that leaves it.
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var resolveJob: Job? = null
    private var preResolveJob: Job? = null

    private var items = emptyList<GenericMediaItem>()
    private var index = -1
    private var playerItem: AVPlayerItem? = null
    private var activeLease: String? = null
    private var effectsReady = false
    private var effectsVersion = 0L
    private var effectTimeout: Job? = null
    private val leaseCleanup = CoroutineScope(Dispatchers.IO)
    private var endObserver: NSObjectProtocol? = null
    private var failureObserver: NSObjectProtocol? = null
    private var stallObserver: NSObjectProtocol? = null
    private var timeObserver: Any? = null
    private var watchdogJob: Job? = null

    private var currentState = PlayerConstants.STATE_IDLE
    private var lastIsPlaying = false
    private var lastLoading = false
    private var lastBufferedPosition = 0L
    private var lastDuration = 0L

    /** Rendition endpoint hint, or 0 when unavailable. */
    private var expectedDurationMs = 0L
    private var audioTrackEndMs = 0L
    private var decodedEndMs: Long? = null
    private var timingRequested = false
    private var timingJob: Job? = null
    // Process-only: signed stream URLs may change bytes after a rendition or URL change.
    private val verifiedStreamEnds = LinkedHashMap<String, Long>()
    private var correctedEndMs: Long? = null
    private var lastDurationCompletion: String? = null

    /** Guards [onEnded] against firing twice on the same item. */
    private var endHandled = false

    /** Whether the duration mismatch has been logged for the current item. */
    private var durationMismatchLogged = false

    private var stopped = false
    private var reportedFailure = false

    /** Reloads already tried for the current item, and whether the last one was reported. */
    private var recoveryAttempts = 0
    private var stallReported = false
    private var lastTimeControlStatus: Long = -1L

    /** Last position the clock actually reached, with the wall-clock mark when it did. */
    private var progressPositionMs = 0L
    private var progressMark = TimeSource.Monotonic.markNow()
    private var healthyMark: TimeMark? = null

    /**
     * Whether the current item has produced sound at all. A new item starts at 0 ms and stays
     * there while it buffers, which is not a stall; only an item that played and then stopped is.
     */
    private var itemHasPlayed = false

    /** Where the track should start once its URL is resolved; also holds a seek made meanwhile. */
    private var pendingPositionMs = 0L

    /**
     * The furthest second actually heard. AVPlayer can reset `currentTime` to 0 when an item fails;
     * a retry should resume where the sound stopped, not at the start of the song.
     */
    private var lastKnownPositionMs = 0L

    private var _playWhenReady = false
    private var _volume = 1f
    private var _playbackParameters = GenericPlaybackParameters.DEFAULT

    private var preferredAudioItag: Int? = null
    private val cacheRenditions = linkedMapOf<String, Pair<Int, String>>()
    private val resolvedStreams = linkedMapOf<String, ResolvedStream>()
    private var streamPreferencesGeneration = 0
    private val sessionPreparation = scope.async(Dispatchers.IO) {
        val mark = TimeSource.Monotonic.markNow()
        val session = AVAudioSession.sharedInstance()
        // Prepare in parallel with Compose, URL resolution, buffering and EQ.
        val category = session.setCategory(AVAudioSessionCategoryPlayback, error = null)
        val active = session.setActive(true, error = null)
        Logger.i("PlaybackLatency", "stage=audio_session category=$category active=$active elapsed_ms=${mark.elapsedNow().inWholeMilliseconds}")
    }

    init {
        observePlayerClock()
        val session = AVAudioSession.sharedInstance()
        for (name in listOf(AVAudioSessionRouteChangeNotification, AVAudioSessionInterruptionNotification)) {
            sessionObservers += NSNotificationCenter.defaultCenter.addObserverForName(
                name, session, NSOperationQueue.mainQueue,
            ) { changeBoundaryPolicy() }
        }
        scope.launch {
            AppVisible.state.collect { visible ->
                if (!visible && outputHasAdvanced) startupContext = "foreground_return"
            }
        }
        scope.launch {
            IosOfflineStore.playbackRevision.drop(1).collect { changeBoundaryPolicy() }
        }
        scope.launch {
            combine(dataStoreManager.quality, dataStoreManager.videoQuality, dataStoreManager.cookie) { audio, video, cookie ->
                Triple(audio, video, cookie)
            }
                .drop(1).collect {
                    streamPreferencesGeneration++
                    resolvedStreams.clear()
                    cacheRenditions.clear()
                    changeBoundaryPolicy()
                }
        }
        scope.launch {
            combine(dataStoreManager.quality, dataStoreManager.getString(IOS_CELLULAR_QUALITY),
                Connectivity.state.map { it.cellular }.distinctUntilChanged()) { wifi, cellular, onCellular ->
                cellular?.takeIf { it.isNotBlank() }?.let {
                    ITAG.aacTwinOf(STREAM_QUALITY.itagOf(if (onCellular) it else wifi))
                }
            }.distinctUntilChanged().collect { itag ->
                if (preferredAudioItag != itag) {
                    preferredAudioItag = itag
                    streamPreferencesGeneration++
                    resolvedStreams.clear()
                    if (fadeJob == null) changeBoundaryPolicy()
                }
            }
        }
        // AVPlayer's time observer stops firing when the time stops moving: exactly the state
        // the stall detector is looking for. Keep a timer that does not depend on playback.
        watchdogJob =
            scope.launch {
                while (isActive) {
                    delay(WATCHDOG_INTERVAL_MS)
                    tick()
                }
            }
        scope.launch {
            fadeEnabledChanges.collect {
                val changed = fadeEnabled != (it == DataStoreManager.TRUE)
                fadeEnabled = it == DataStoreManager.TRUE
                if (changed) changeBoundaryPolicy()
            }
        }
        scope.launch { fadeDurationChanges.collect { requestedFadeMs = it; updateFadePolicy() } }
        scope.launch { skipAlbumChanges.collect { skipAlbumFade = it == DataStoreManager.TRUE; updateFadePolicy() } }
        scope.launch {
            continuousPlaybackChanges.collect {
                if (continuousPlayback != it) {
                    continuousPlayback = it
                    changeBoundaryPolicy()
                }
            }
        }
        scope.launch {
            dataStoreManager.normalizeVolume.collect {
                val desired = it == DataStoreManager.TRUE
                if (normalizeLoudness != desired) {
                    normalizeLoudness = desired
                    changeBoundaryPolicy()
                    applyVolume()
                }
            }
        }
        scope.launch {
            dataStoreManager.getString(IOS_AUTOMIX).collect {
                val enabled = it == "true"
                if (autoMix != enabled) {
                    autoMix = enabled
                    changeBoundaryPolicy()
                }
            }
        }
        scope.launch {
            dataStoreManager.getString(IOS_ALBUM_REPLAY_GAIN).collect {
                albumReplayGain = it == "true"
                applyVolume()
            }
        }
        scope.launch { dataStoreManager.iosLoudnessTargetOffset.collect { loudnessTargetOffset = it; applyVolume() } }
        IosPlayback.durationOwner = this
        IosPlayback.player = player
    }

    // ---------------------------------------------------------------- playback control

    override fun play() {
        syncNativeBoundary()
        if (currentState == PlayerConstants.STATE_ENDED && playerItem != null) {
            load(index, 0L, true, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
            return
        }
        if (_playWhenReady && !stopped && !endHandled &&
            (resolveJob?.isActive == true || playbackRequested && player.timeControlStatus != AVPlayerTimeControlStatusPaused)
        ) return
        _playWhenReady = true
        stopped = false
        recoveryAttempts = 0
        stallReported = false
        endHandled = false
        progressPositionMs = currentPosition
        progressMark = TimeSource.Monotonic.markNow()
        healthyMark = null
        if (!isPlaying && startupMark == null) {
            startupMark = TimeSource.Monotonic.markNow()
            if (playerItem != null) startupSource = "resume"
        }
        Logger.i("AvPlayer", "play at ${currentPosition}ms")
        playerItem?.let { if (effectsReady) { if (!isPlaying) startOutput() } else if (effectTimeout?.isActive != true) configureActiveEqualizer(it) }
        if (fadeJob != null) prepared?.player?.let { standby ->
            standby.play()
            standby.rate = _playbackParameters.speed.coerceIn(0.25f, 4f)
        }
        tick()
    }

    override fun pause() {
        syncNativeBoundary()
        _playWhenReady = false
        playbackRequested = false
        clearStartupMeasurement()
        Logger.i("AvPlayer", "pause at ${currentPosition}ms")
        player.pause()
        if (fadeJob != null) prepared?.player?.pause()
        tick()
    }

    override fun stop() {
        selectionGeneration++
        invalidateWarmup()
        clearStartupMeasurement()
        _playWhenReady = false
        stopped = true
        pendingPositionMs = 0L
        resolveJob?.cancel()
        IosEqualizer.detach(playerItem)
        playerItem = null
        detachItemObserver()
        player.replaceCurrentItemWithPlayerItem(null)
        releaseActiveLease()
        player.pause()
        player.seekToTime(CMTimeMakeWithSeconds(0.0, 600))
        setState(PlayerConstants.STATE_IDLE)
        notifyIsPlaying(false)
        notifyLoading(false)
    }

    override fun seekTo(positionMs: Long) {
        syncNativeBoundary()
        if (fadeJob != null) invalidateWarmup()
        // A seek is deliberate progress, not a stall: restart the watchdog window from here.
        val target = positionMs.coerceIn(0L, lastDuration.takeIf { it > 0L } ?: Long.MAX_VALUE)
        progressPositionMs = target
        progressMark = TimeSource.Monotonic.markNow()
        stallReported = false
        endHandled = false
        healthyMark = null
        if (playerItem == null) {
            // Still resolving: remember it, playResolved starts there.
            pendingPositionMs = target
            lastKnownPositionMs = target
            notifySeeked(target)
            return
        }
        val targetItem = playerItem
        seekPending = true
        val token = ++seekGeneration
        player.seekToTime(
            CMTimeMakeWithSeconds(target / 1000.0, 600),
            toleranceBefore = CMTimeMakeWithSeconds(0.0, 600),
            toleranceAfter = CMTimeMakeWithSeconds(0.0, 600),
            completionHandler = { _ -> scope.launch {
                if (playerItem !== targetItem || seekGeneration != token) return@launch
                seekPending = false
                progressMark = TimeSource.Monotonic.markNow()
                if (_playWhenReady && !isPlaying) startOutput()
            } },
        )
        pendingPositionMs = target
        lastKnownPositionMs = target
        notifySeeked(target)
    }

    override fun seekTo(
        mediaItemIndex: Int,
        positionMs: Long,
    ) {
        if (syncNativeBoundary() && mediaItemIndex == index && positionMs == 0L) return
        if (mediaItemIndex !in items.indices) return
        load(mediaItemIndex, positionMs, _playWhenReady, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_SEEK)
    }

    override fun seekBack() = seekTo((currentPosition - SEEK_STEP_MS).coerceAtLeast(0L))

    override fun seekForward() = seekTo(currentPosition + SEEK_STEP_MS)

    override fun seekToNext() {
        syncNativeBoundary()
        if (hasNextMediaItem()) {
            load((index + 1) % items.size, 0L, _playWhenReady, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_AUTO)
        }
    }

    override fun seekToPrevious() {
        syncNativeBoundary()
        if (currentPosition > PREV_REWIND_MS) {
            seekTo(0L)
        } else {
            seekToPreviousMediaItem()
        }
    }

    override fun seekToPreviousMediaItem() {
        syncNativeBoundary()
        if (hasPreviousMediaItem()) {
            load((index - 1 + items.size) % items.size, 0L, _playWhenReady, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_AUTO)
        }
    }

    override fun prepare() = Unit

    // ---------------------------------------------------------------- queue

    override fun setMediaItem(mediaItem: GenericMediaItem) {
        syncNativeBoundary()
        items = listOf(mediaItem)
        index = -1
        notifyTimeline()
        load(0, 0L, _playWhenReady, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
    }

    override fun addMediaItem(mediaItem: GenericMediaItem) {
        syncNativeBoundary()
        items = items + mediaItem
        notifyTimeline()
    }

    override fun addMediaItem(
        index: Int,
        mediaItem: GenericMediaItem,
    ) {
        syncNativeBoundary()
        val at = index.coerceIn(0, items.size)
        items = items.toMutableList().apply { add(at, mediaItem) }
        if (at <= this.index) this.index++
        notifyTimeline()
    }

    override fun removeMediaItem(index: Int) {
        syncNativeBoundary()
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
        syncNativeBoundary()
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
        selectionGeneration++
        invalidateWarmup()
        clearStartupMeasurement()
        resolveJob?.cancel()
        pendingPositionMs = 0L
        IosEqualizer.detach(playerItem)
        items = emptyList()
        index = -1
        playerItem = null
        detachItemObserver()
        player.replaceCurrentItemWithPlayerItem(null)
        releaseActiveLease()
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
        syncNativeBoundary()
        val target = currentIndex.coerceIn(0, items.lastIndex.coerceAtLeast(0))
        val selected = items.getOrNull(target)
        val previous = currentMediaItem
        val oldSlotPreserved = items.getOrNull(index)?.let { it.mediaId == previous?.mediaId && it.uri == previous?.uri } == true
        if (!oldSlotPreserved) invalidateWarmup()
        val same = !reload && selected != null &&
            selected.mediaId == currentMediaItem?.mediaId && selected.uri == currentMediaItem?.uri
        // Keep the old logical index until load() has promoted or replaced the current item.
        this.items = items
        playWhenReady?.let { _playWhenReady = it }
        if (items.isEmpty()) {
            clearMediaItems()
            return
        }
        if (same) {
            index = target
            // The playing item stays; only the order around it changed.
            if (playWhenReady != null) {
                if (playWhenReady) play() else pause()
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
        syncNativeBoundary()
        if (index !in items.indices) return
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
            if ((playerItem == null || seekPending || recoveryAttempts > 0 && !playbackRequested) && !stopped && index >= 0) return pendingPositionMs
            val seconds = CMTimeGetSeconds(player.currentTime())
            val position = if (seconds.isFinite() && seconds >= 0.0) (seconds * 1000).roundToLong() else 0L
            return correctedEndMs?.let(position::coerceAtMost) ?: position
        }

    internal fun durationReport(item: AVPlayerItem, catalogId: String?, catalogSeconds: Int?, songSeconds: Int?): String? {
        // A queue change can temporarily leave AVFoundation and the shared queue on different items.
        if (item !== playerItem || item !== player.currentItem) return null
        val stream = activeStream
        val assetMs = itemDurationMs(item)
        fun millis(value: Long?) = value?.takeIf { it > 0 }?.let { "$it ms" } ?: "Unavailable"
        val id = currentMediaItem?.mediaId?.removePrefix(MERGING_DATA_TYPE.VIDEO)
        val catalogMs = catalogSeconds?.takeIf { id != null && id == catalogId }?.toLong()?.times(1000)
        val songMs = songSeconds?.takeIf { id != null && id == catalogId }?.toLong()?.times(1000)
        val source = when {
            stream?.offlineId != null -> "Offline download"
            stream?.fromFormatCache == true -> "Cached stream"
            stream?.expiresAt != null -> "Fresh stream"
            else -> "Direct media"
        }
        val correction = when {
            correctedEndMs != null && decodedEndMs != null -> "Applied from complete decoded presentation"
            correctedEndMs != null -> "Applied"
            decodedEndMs != null -> "Complete decode supports the item timeline"
            timingJob?.isActive == true -> "Measuring decoded presentation"
            timingRequested -> "Decoded presentation unavailable"
            assetMs <= 0L -> "Awaiting item duration"
            audioTrackEndMs > 0L -> "No earlier audio presentation endpoint"
            expectedDurationMs <= 0L -> "No independent endpoint hint"
            else -> "Stream hint does not establish an earlier endpoint"
        }
        return listOf(
            "Source: $source",
            "Catalog duration: ${millis(catalogMs)}",
            "Song record duration (may reflect player): ${millis(songMs)}",
            "Extractor duration (selected rendition): ${millis(stream?.extractorDurationMs)}",
            "Extractor video details duration: ${millis(stream?.extractorCatalogSeconds?.toLong()?.times(1000))}",
            "Selected format itag: ${stream?.itag?.takeIf { it > 0 } ?: "Unavailable"}",
            "AVPlayerItem duration: ${millis(assetMs)}",
            "Endpoint hint used by player: ${millis(expectedDurationMs)}",
            "Audio track endpoint used by player: ${millis(audioTrackEndMs)}",
            "Verified decoded endpoint: ${millis(decodedEndMs)}",
            "Effective playback endpoint: ${millis(lastDuration)}",
            "Published playback position: $currentPosition ms",
            "Requested playback speed: ${_playbackParameters.speed}",
            "Duration correction: $correction",
            "Logical completion recorded: $endHandled",
            "Most recent item completion: ${lastDurationCompletion ?: "Unavailable"}",
        ).joinToString("\n")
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
            syncNativeBoundary()
            field = value
            invalidateWarmup()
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
            syncNativeBoundary()
            if (value.speed != _playbackParameters.speed && fadeJob == null && prepared?.nativeQueue == null) invalidateWarmup()
            _playbackParameters = value
            applyRate()
            if (fadeJob != null && _playWhenReady) prepared?.player?.rate = value.speed.coerceIn(0.25f, 4f)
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
        set(value) {
            if (field == value) return
            field = value
            updateFadePolicy()
        }
    override var albumTrackIds: Set<String> = emptySet()
        set(value) {
            if (field == value) return
            field = value
            updateFadePolicy()
        }
    override var skipSilenceEnabled: Boolean = false

    override fun setEqualizer(
        bandsDb: List<Float>,
        preampDb: Float,
    ) {
        syncNativeBoundary()
        invalidateWarmup()
        IosEqualizer.settings(bandsDb, preampDb)
        // The handler emits the stored curve at startup and on every change, including while a
        // track plays: re-attaching is what makes the slider audible without a restart.
        playerItem?.let(::configureActiveEqualizer)
    }

    // ---------------------------------------------------------------- listeners

    override fun addListener(listener: MediaPlayerListener) {
        listeners += listener
    }

    override fun removeListener(listener: MediaPlayerListener) {
        listeners -= listener
    }

    override fun release() {
        selectionGeneration++
        invalidateWarmup()
        clearStartupMeasurement()
        detachItemObserver()
        IosEqualizer.detach(playerItem)
        playerItem = null
        resolveJob?.cancel()
        sessionObservers.forEach { NSNotificationCenter.defaultCenter.removeObserver(it) }
        sessionObservers.clear()
        watchdogJob?.cancel()
        watchdogJob = null
        timeObserver?.let {
            player.removeTimeObserver(it)
            timeObserver = null
        }
        player.pause()
        player.replaceCurrentItemWithPlayerItem(null)
        releaseActiveLease()
        if (IosPlayback.durationOwner === this) IosPlayback.durationOwner = null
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
        naturalBoundary: Boolean = false,
    ) {
        val item = items.getOrNull(newIndex) ?: return
        val generation = ++selectionGeneration
        val slot = queueSlot(newIndex)
        val native = prepared?.takeIf { it.nativeQueue === player && it.slot == slot && nextSlots().firstOrNull() == slot }
        if (positionMs == 0L && native != null && native.effectsReady &&
            native.item.status != AVPlayerItemStatusFailed && freshEnough(native.resolved) &&
            native.offlineRevision == IosOfflineStore.playbackRevision.value
        ) {
            _playWhenReady = play
            startupMark = if (play) TimeSource.Monotonic.markNow() else null
            logPlaybackStage("native_queue_next", "slot=$newIndex")
            if (!play) player.pause()
            player.advanceToNextItem()
            if (syncNativeBoundary(reason)) {
                if (play && !isPlaying) startOutput(preparedItem = true)
                return
            }
        }
        if (positionMs == 0L && play && fadeJob != null && nextSlots().firstOrNull() == slot) {
            val deck = prepared
            if (deck != null && deck.slot == slot && deck.effectsReady && deckPosition(deck) > 0L) {
                promoteDeck(deck, reason)
                return
            }
        }
        val readyDeck = prepared?.takeIf {
            it.nativeQueue == null && fadeJob == null && positionMs == 0L && it.slot == slot && validDeck(it) &&
                (it.buffered || !naturalBoundary || continuousPlayback) &&
                (!naturalBoundary || continuousPlayback || fadeEnabled)
        }
        val warmed = if (warmRevision == IosOfflineStore.playbackRevision.value) {
            when {
                warmingSlot == slot -> warmingUrl.also { warmingUrl = null }
                warmingSecondSlot == slot -> secondWarmJob.also { secondWarmJob = null }
                else -> null
            }
        } else null
        if (readyDeck != null) prepared = null
        invalidateWarmup()
        clearStartupMeasurement()
        startupMark = if (play) TimeSource.Monotonic.markNow() else null
        startupSource = "pending"
        logPlaybackStage("selection", "slot=$newIndex prepared=${readyDeck != null} joined_extraction=${warmed != null}")
        index = newIndex
        stopped = false
        reportedFailure = false
        itemHasPlayed = false
        recoveryAttempts = 0
        stallReported = false
        endHandled = false
        expectedDurationMs = 0L
        audioTrackEndMs = 0L
        correctedEndMs = null
        durationMismatchLogged = false
        lastDuration = 0L
        lastBufferedPosition = 0L
        progressPositionMs = positionMs
        progressMark = TimeSource.Monotonic.markNow()
        healthyMark = null
        _playWhenReady = play
        pendingPositionMs = positionMs
        lastKnownPositionMs = positionMs
        resolveJob?.cancel()
        // AVQueuePlayer can retain its previous rate across item replacement. Stop the old
        // output before the new item is attached so its first samples cannot escape before
        // effect configuration or an asynchronous seek has completed.
        player.pause()
        detachItemObserver()
        IosEqualizer.detach(playerItem)
        playerItem = null
        player.replaceCurrentItemWithPlayerItem(null)
        releaseActiveLease()

        setState(PlayerConstants.STATE_BUFFERING)
        notifyLoading(true)
        listeners.toList().forEach { it.onMediaItemTransition(item, reason) }
        notifyTimeline()
        Logger.d("AvPlayer", "load $newIndex ${item.mediaId} at ${positionMs}ms (play=$play)")

        if (selectionGeneration != generation) {
            warmed?.cancel()
            readyDeck?.let(::discardDeck)
            return
        }
        if (readyDeck != null) {
            warmed?.cancel()
            adoptDeck(readyDeck)
            return
        }
        // Claim the in-flight upstream warmup when Next arrives before it finishes resolving.
        resolveJob = scope.launch {
            try {
                val resolved = try {
                    warmed?.await()?.takeIf(::freshEnough)
                } catch (_: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    null
                } ?: resolveSafely(item, allowOffline = true)
                currentCoroutineContext().ensureActive()
                if (resolved == null) failLoad(item, "Aucun flux lisible pour ${item.mediaId}")
                else playResolved(item, resolved)
            } finally {
                warmed?.cancel()
            }
        }
    }

    private fun queueSlot(index: Int): QueueSlot? =
        items.getOrNull(index)?.let { QueueSlot(index, it.mediaId, it.uri) }

    private fun nextSlots(): List<QueueSlot> {
        if (index !in items.indices) return emptyList()
        return (1..minOf(2, items.lastIndex)).mapNotNull { distance ->
            val target = index + distance
            val wrapped = if (repeatMode == PlayerConstants.REPEAT_MODE_ALL) target % items.size else target
            queueSlot(wrapped)
        }
    }

    private fun freshEnough(stream: ResolvedStream): Boolean =
        stream.expiresAt?.let { it.toInstant(TimeZone.currentSystemDefault()) > Clock.System.now() + PRELOAD_EXPIRY_MARGIN_MS.milliseconds }
            ?: true

    private fun validDeck(deck: Deck): Boolean =
        deck.effectsReady && deck.item.status == AVPlayerItemStatusReadyToPlay &&
            deck.offlineRevision == IosOfflineStore.playbackRevision.value && freshEnough(deck.resolved)

    /** Extends the existing two-URL warmup with at most one prepared audio item. */
    private fun preResolveNext() {
        if (stopped || !_playWhenReady || !itemHasPlayed || !isPlaying) return
        val slots = nextSlots()
        val next = slots.firstOrNull() ?: return
        if (blockedWarmSlot == next) return
        if (warmingSlot == next && prepared?.resolved?.expiresAt?.let { it <= now() } != true) return
        invalidateWarmup()
        warmingSlot = next
        warmRevision = IosOfflineStore.playbackRevision.value
        val first = items[next.index]
        logPlaybackStage("warmup_requested", "slot=${next.index}")
        val resolving = scope.async { resolveSafely(first, allowOffline = true) }
        warmingUrl = resolving
        preResolveJob = scope.launch {
            val stream = resolving.await()
            if (stream != null && freshEnough(stream) && canPrepare(first, stream)) {
                prepareDeck(next, stream)
            }
        }
        // The second entry still warms the same persisted format cache. Keep one extraction
        // in flight, and avoid tying the second lookup to AVPlayer preroll completion.
        val second = slots.getOrNull(1) ?: return
        warmingSecondSlot = second
        if (second.mediaId == next.mediaId && second.uri == next.uri) return
        secondWarmJob = scope.async {
            resolving.join()
            val item = items.getOrNull(second.index)?.takeIf { queueSlot(second.index) == second } ?: return@async null
            resolveSafely(item, allowOffline = true)
        }
    }

    private fun canPrepare(item: GenericMediaItem, stream: ResolvedStream): Boolean =
        !sourceId(item).startsWith(MERGING_DATA_TYPE.VIDEO) &&
            stream.hlsPlaylist == null &&
            !stream.url.substringBefore('?').endsWith(".m3u8", ignoreCase = true)

    private fun sourceId(item: GenericMediaItem): String = item.uri?.takeIf { it.isNotBlank() } ?: item.mediaId

    private var secondWarmJob: Deferred<ResolvedStream?>? = null

    private suspend fun prepareDeck(slot: QueueSlot, stream: ResolvedStream) {
        var lease: String? = null
        try {
            val revision = warmRevision
            val offlineId = stream.offlineId
            val resolved = if (offlineId != null) {
                val timed = withContext(Dispatchers.IO) {
                    runCatching { IosOfflineStore.acquireForPlayback(offlineId) }.getOrNull().also { lease = it?.path }
                } ?: return
                stream.copy(timingIdentity = timed.identity, decodedEndMs = timed.decodedEndMs)
            } else stream
            if (warmingSlot != slot || queueSlot(slot.index) != slot) return
            val url = playerURL(lease ?: stream.url) ?: return
            val playback = resolved
            if (warmingSlot != slot || queueSlot(slot.index) != slot) return
            val resources = buildPlaybackResources(url, playback)
            val asset = resources.asset
            val item = AVPlayerItem(asset = asset).apply {
                audioTimePitchAlgorithm = AVAudioTimePitchAlgorithmTimeDomain
                preferredForwardBufferDuration = 1.0
            }
            val standby = lazy { makePlayer().apply { volume = 0f } }
            val deck = Deck(slot, standby, item, asset, resources, playback, lease, revision)
            prepared = deck
            readLocalAudioEnd(url, asset) { end ->
                if (prepared === deck) deck.audioTrackEndMs = end
                if (playerItem === item) {
                    audioTrackEndMs = end
                    tick()
                }
            }
            lease = null
            val started = TimeSource.Monotonic.markNow()
            logPlaybackStage("standby_item", "slot=${slot.index} local=${deck.lease != null}")
            IosEqualizer.applyTo(item) { error ->
                if (playerItem === item && error != null) effectFailure(error)
                else if (prepared === deck) {
                    if (error == null) {
                        deck.effectsReady = true
                        logPlaybackStage("standby_eq_ready", "slot=${slot.index} elapsed_ms=${started.elapsedNow().inWholeMilliseconds}")
                        val active = playerItem
                        if (canUseNativeQueue(deck) && active != null && player.currentItem === active &&
                            player.canInsertItem(item, afterItem = active)
                        ) {
                            // Schedule on AVFoundation's queue without ever attaching this item to a
                            // second player. The app queue still owns the single logical advancement.
                            deck.nativeQueue = player
                            player.insertItem(item, afterItem = active)
                            player.actionAtItemEnd = AVPlayerActionAtItemEndAdvance
                            logPlaybackStage("native_gapless_queued", "slot=${slot.index}")
                        } else {
                            deck.player.replaceCurrentItemWithPlayerItem(item)
                            updateFadePolicy()
                        }
                    } else {
                        invalidateWarmup()
                        blockedWarmSlot = slot
                    }
                }
            }

            while (prepared === deck && started.elapsedNow().inWholeMilliseconds < PRELOAD_TIMEOUT_MS) {
                if (deck.nativeQueue != null) return
                if (item.status == AVPlayerItemStatusFailed) break
                if (validDeck(deck) && deck.player.status == AVPlayerStatusReadyToPlay) {
                    val speed = _playbackParameters.speed.coerceIn(0.25f, 4f)
                    deck.player.prerollAtRate(speed) { ok ->
                        scope.launch {
                            if (prepared === deck) {
                                deck.prerolled = ok
                                deck.prerollCompleted = true
                                logPlaybackStage("standby_preroll", "slot=${slot.index} success=$ok elapsed_ms=${started.elapsedNow().inWholeMilliseconds}")
                                updateFadePolicy()
                            }
                        }
                    }
                    // Keep the preroll result and deck for promotion. Cancel a stalled preroll.
                    while (prepared === deck && !deck.prerollCompleted && started.elapsedNow().inWholeMilliseconds < PRELOAD_TIMEOUT_MS) {
                        delay(50)
                    }
                    if (prepared !== deck) return
                    deck.player.cancelPendingPrerolls()
                    // Preroll failure is separate from readiness. Keep the same item so AVPlayer
                    // can continue buffering and the boundary can adopt it once playable.
                    updateFadePolicy()
                    return
                }
                delay(50)
            }
            if (prepared === deck) {
                logPlaybackStage("standby_readiness_timeout", "slot=${slot.index} status=${item.status}")
                if (item.status == AVPlayerItemStatusFailed) {
                    prepared = null
                    discardDeck(deck)
                    blockedWarmSlot = slot
                }
            }
        } finally {
            lease?.let { path -> withContext(NonCancellable + Dispatchers.IO) { IosOfflineStore.release(path) } }
        }
    }

    private fun invalidateWarmup() {
        edgeWatch?.cancel()
        edgeWatch = null
        val wasFading = fadeJob != null
        fadeJob?.cancel()
        fadeJob = null
        fadeFraction = 0.0
        warmingUrl?.cancel()
        warmingUrl = null
        warmingSlot = null
        blockedWarmSlot = null
        secondWarmJob?.cancel()
        secondWarmJob = null
        warmingSecondSlot = null
        preResolveJob?.cancel()
        preResolveJob = null
        val deck = prepared
        prepared = null
        if (deck != null) discardDeck(deck)
        if (wasFading) {
            applyVolume()
            listeners.toList().forEach { it.onCrossfadeStateChanged(false) }
        }
    }

    private fun discardDeck(deck: Deck) {
        deck.timingJob?.cancel()
        deck.resources.close()
        deck.nativeQueue?.let { queue ->
            queue.actionAtItemEnd = AVPlayerActionAtItemEndPause
            queue.removeItem(deck.item)
            deck.nativeQueue = null
        }
        IosEqualizer.detach(deck.item)
        if (deck.hasStandbyPlayer) {
            deck.player.cancelPendingPrerolls()
            deck.player.pause()
            deck.player.replaceCurrentItemWithPlayerItem(null)
        }
        deck.lease?.let { leaseCleanup.launch { IosOfflineStore.release(it) } }
    }

    private fun adoptDeck(deck: Deck, start: Boolean = true, output: AVQueuePlayer = deck.player) {
        timeObserver?.let { player.removeTimeObserver(it) }
        if (deck.hasStandbyPlayer) deck.player.cancelPendingPrerolls()
        deck.item.preferredForwardBufferDuration = 0.0
        player = output
        player.actionAtItemEnd = AVPlayerActionAtItemEndPause
        playerItem = deck.item
        activeLease = deck.lease
        effectsReady = true
        activeStream = deck.resolved
        activeAsset = deck.asset
        activeResources = deck.resources
        playbackRequested = true
        expectedDurationMs = deck.resolved.durationMs
        audioTrackEndMs = deck.audioTrackEndMs
        decodedEndMs = deck.decodedEndMs
        timingRequested = deck.timingRequested
        timingJob = deck.timingJob
        correctedEndMs = null
        updateDuration(deck.item, announce = false)
        startupSource = "preloaded"
        progressMark = TimeSource.Monotonic.markNow()
        IosPlayback.player = player
        attachItemObserver(deck.item)
        observePlayerClock()
        applyVolume()
        if (start) {
            logPlaybackStage("promotion", "slot=${deck.slot.index} incoming_ms=0 overlap=false")
            startOutput(preparedItem = deck.buffered)
            tick()
        }
    }

    private fun changeBoundaryPolicy() {
        syncNativeBoundary()
        invalidateWarmup()
    }

    private fun canUseNativeQueue(deck: Deck): Boolean {
        if (fadeEnabled || adaptiveFade(deck) != null || !continuousPlayback || normalizeLoudness || repeatMode == PlayerConstants.REPEAT_MODE_ONE) return false
        val current = currentMediaItem ?: return false
        val stream = activeStream ?: return false
        val item = playerItem ?: return false
        // For progressive AAC, keep the same prepared deck but leave native advancement to
        // the app until the active item has demonstrated a normal container timeline.
        val duration = itemDurationMs(item)
        if (duration <= 0L || playbackCorrection(duration, stream, audioTrackEndMs, decodedEndMs) != null) return false
        return canPrepare(current, stream)
    }

    private fun syncNativeBoundary(reason: Int = PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_AUTO): Boolean {
        val deck = prepared ?: return false
        if (deck.nativeQueue !== player || player.currentItem !== deck.item ||
            nextSlots().firstOrNull() != deck.slot
        ) return false
        promoteDeck(deck, reason)
        return true
    }

    private fun canFade(deck: Deck): Boolean {
        if (deck.nativeQueue != null) return false
        val current = currentMediaItem ?: return false
        val currentStream = activeStream ?: return false
        val sameAlbum = current.mediaId in albumTrackIds && deck.slot.mediaId in albumTrackIds
        val adaptive = adaptiveFade(deck) != null
        return (fadeEnabled || adaptive) && repeatMode != PlayerConstants.REPEAT_MODE_ONE &&
            !crossfadeSuppressed && canPrepare(current, currentStream) &&
            !((skipAlbumFade || autoMix) && sameAlbum) && nextSlots().firstOrNull() == deck.slot
    }

    private fun adaptiveFade(deck: Deck): Int? {
        if (!autoMix || (currentMediaItem?.mediaId in albumTrackIds && deck.slot.mediaId in albumTrackIds)) return null
        val outgoing = activeStream?.signal ?: return null
        val incoming = deck.resolved.signal ?: return null
        return silenceAwareFadeMs(incoming.leadingSeconds, outgoing.trailingSeconds,
            kotlin.math.abs(outgoing.integratedLufs - incoming.integratedLufs)).toInt()
    }

    private fun updateFadePolicy() {
        val deck = prepared ?: return
        if (fadeJob != null) {
            if (!canFade(deck)) invalidateWarmup()
            return
        }
        if (!canFade(deck) || edgeWatch?.isActive == true) return
        // Use the normal player clock to update duration and the watchdog. Poll only while a
        // successor is ready, so the fade edge has finer resolution than the UI tick.
        edgeWatch = scope.launch {
            while (prepared === deck && canFade(deck) && freshEnough(deck.resolved)) {
                if (beginFade(deck)) return@launch
                val speed = _playbackParameters.speed.coerceIn(0.25f, 4f)
                val untilFadeMs = ((lastDuration - currentPosition) / speed - (adaptiveFade(deck) ?: requestedFadeMs)).toLong()
                delay(if (isPlaying) untilFadeMs.coerceIn(60L, 1_000L) else 400L)
            }
        }
    }

    private fun beginFade(deck: Deck): Boolean {
        if (!_playWhenReady || !isPlaying || !effectsReady || !validDeck(deck) || !deck.buffered) return false
        val itemDuration = itemDurationMs(deck.item)
        val incomingMs = playbackCorrection(itemDuration, deck.resolved, deck.audioTrackEndMs, deck.decodedEndMs) ?: itemDuration
        if (incomingMs <= 0L) return false
        val speed = _playbackParameters.speed.coerceIn(0.25f, 4f)
        val outgoing = (lastDuration / speed).roundToLong()
        val incoming = (incomingMs / speed).roundToLong()
        val remaining = ((lastDuration - currentPosition) / speed).roundToLong()
        val adaptive = adaptiveFade(deck)
        val length = boundedAudioFadeMs(adaptive ?: requestedFadeMs, outgoing, incoming)
        if (remaining !in 1L..length) return false
        deck.player.cancelPendingPrerolls()
        deck.item.preferredForwardBufferDuration = 0.0
        logPlaybackStage("crossfade_attempt", "from=$index to=${deck.slot.index} remaining_ms=$remaining planned_ms=$length strategy=${if (adaptive != null) "measured_boundaries" else "fixed"}")
        deck.player.playImmediatelyAtRate(speed)
        fadeJob = scope.launch {
            val start = deckPosition(deck)
            var lastSample = start
            var lastProgress = TimeSource.Monotonic.markNow()
            var rampDuration = remaining.toDouble()
            while (prepared === deck && isActive) {
                delay(20)
                if (!_playWhenReady) {
                    delay(150)
                    lastProgress = TimeSource.Monotonic.markNow()
                    continue
                }
                val position = deckPosition(deck)
                if (deck.item.status == AVPlayerItemStatusFailed ||
                    (position <= lastSample && lastProgress.elapsedNow().inWholeMilliseconds > 750)
                ) {
                    logPlaybackStage("crossfade_aborted", "slot=${deck.slot.index} incoming_ms=$position reason=standby_stall")
                    if (fadeFraction > 0.0 && position > 0L) {
                        promoteDeck(deck, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_AUTO)
                        if (playerItem === deck.item && !isPlaying) startOutput()
                    } else {
                        invalidateWarmup()
                        blockedWarmSlot = deck.slot
                    }
                    return@launch
                }
                if (position <= lastSample || deck.player.timeControlStatus != AVPlayerTimeControlStatusPlaying) continue
                if (lastSample == start) {
                    rampDuration = minOf(rampDuration, ((lastDuration - currentPosition) / speed).toDouble().coerceAtLeast(1.0))
                }
                lastSample = position
                lastProgress = TimeSource.Monotonic.markNow()
                fadeFraction = ((position - start) / speed / rampDuration).coerceIn(0.0, 1.0)
                applyVolume()
                if (fadeFraction >= 1.0) {
                    promoteDeck(deck, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_AUTO)
                    return@launch
                }
            }
        }
        listeners.toList().forEach { it.onCrossfadeStateChanged(true) }
        return true
    }

    private fun deckPosition(deck: Deck): Long {
        val seconds = CMTimeGetSeconds(deck.item.currentTime())
        return if (seconds.isFinite() && seconds >= 0) (seconds * 1000).roundToLong() else 0L
    }

    private fun promoteDeck(deck: Deck, reason: Int) {
        if (prepared !== deck || nextSlots().firstOrNull() != deck.slot) return
        selectionGeneration++
        val position = deckPosition(deck)
        val queued = deck.nativeQueue
        val overlapped = fadeJob != null
        logPlaybackStage("promotion", "from=$index to=${deck.slot.index} incoming_ms=$position overlap=$overlapped native_queue=${queued != null}")
        prepared = null
        deck.nativeQueue = null
        fadeJob?.cancel()
        fadeJob = null
        invalidateWarmup()
        clearStartupMeasurement()
        resolveJob?.cancel()
        detachItemObserver()
        IosEqualizer.detach(playerItem)
        if (queued == null) {
            player.pause()
            player.replaceCurrentItemWithPlayerItem(null)
        }
        releaseActiveLease()
        index = deck.slot.index
        pendingPositionMs = position
        lastKnownPositionMs = position
        progressPositionMs = position
        healthyMark = null
        recoveryAttempts = 0
        reportedFailure = false
        stallReported = false
        endHandled = false
        durationMismatchLogged = false
        itemHasPlayed = position > 0L
        adoptDeck(deck, start = false, output = queued ?: deck.player)
        lastBufferedPosition = bufferedEndMs(deck.item)
        listeners.toList().forEach { it.onMediaItemTransition(currentMediaItem, reason) }
        if (lastDuration > 0L) listeners.toList().forEach { it.onDurationChanged(lastDuration) }
        notifyTimeline()
        if (overlapped) listeners.toList().forEach { it.onCrossfadeStateChanged(false) }
        if (playerItem === deck.item) tick()
    }

    internal val overlapping: Boolean get() = fadeJob != null
    internal val activeItem: AVPlayerItem? get() = playerItem
    internal val standbyItem: AVPlayerItem? get() = prepared?.item
    internal val standbyUsesNativeQueue: Boolean get() = prepared?.nativeQueue != null
    internal val standbyReady: Boolean get() = prepared?.let { (it.buffered || it.nativeQueue != null) && validDeck(it) } == true
    internal val standbyPosition: Long get() = prepared?.let(::deckPosition) ?: 0L

    private fun observePlayerClock() {
        timeObserver = player.addPeriodicTimeObserverForInterval(CMTimeMakeWithSeconds(0.5, 600), null) { tick() }
    }

    /**
     * Turns a queue entry into something AVPlayer can open.
     *
     * Queue entries are video ids (the Android player resolves them inside its MediaSource), plain
     * sandbox paths for files, or already-resolved http(s)/HLS URLs. Only the first kind needs a
     * lookup: the format row is reused until it expires, then YouTube is asked again.
     */
    private suspend fun resolveSafely(item: GenericMediaItem, allowOffline: Boolean): ResolvedStream? =
        try {
            resolveUri(item, allowOffline)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Logger.e("AvPlayer", "resolve failed for ${item.mediaId}: ${failure.message}")
            null
        }

    private suspend fun resolveUri(item: GenericMediaItem, allowOffline: Boolean = true): ResolvedStream? {
        val raw = item.uri?.takeIf { it.isNotBlank() } ?: item.mediaId
        if (raw.startsWith("http://") || raw.startsWith("https://") || raw.startsWith("file://") || raw.startsWith("/")) {
            return ResolvedStream(raw, 0L)
        }

        val isVideo = raw.startsWith(MERGING_DATA_TYPE.VIDEO)
        val videoId = raw.removePrefix(MERGING_DATA_TYPE.VIDEO)
        val cacheKey = if (isVideo) "${MERGING_DATA_TYPE.VIDEO}$videoId" else videoId
        // The local path acquires and verifies its lease without requiring a format row.
        if (allowOffline) {
            val available = withContext(Dispatchers.IO) {
                runCatching { IosOfflineStore.hasCandidate(videoId) }.getOrDefault(false)
            }
            if (available) {
                val storedLoudness = if (normalizeLoudness) streamRepository.getNewFormat(videoId).firstOrNull()?.loudnessDb else null
                logPlaybackStage("local_candidate")
                val signal = if (normalizeLoudness || autoMix) {
                    withContext(Dispatchers.IO) { IosOfflineStore.signalMeasurement(videoId) }.also {
                        if (it == null) IosSignalAnalysis.request(videoId)
                    }
                } else null
                return ResolvedStream(url = "", durationMs = 0L, offlineId = videoId, loudnessDb = storedLoudness, signal = signal)
            }
        }

        resolvedStreams[cacheKey]?.takeIf(::freshEnough)?.let { cached ->
            logPlaybackStage("stream_memory_hit", "itag=${cached.itag}")
            return cached.copy(fromFormatCache = true)
        }
        val preferencesGeneration = streamPreferencesGeneration
        val lookupStart = TimeSource.Monotonic.markNow()
        val cached = streamRepository.getNewFormat(cacheKey).firstOrNull()
        logPlaybackStage("stream_format_lookup", "elapsed_ms=${lookupStart.elapsedNow().inWholeMilliseconds}")

        val cachedUrl = if (isVideo) cached?.videoUrl else cached?.audioUrl
        val selectedItag = if (isVideo) null else preferredAudioItag
        val matchingQuality = selectedItag == null || cached?.itag == selectedItag ||
            cacheRenditions[cacheKey] == (selectedItag to cachedUrl)
        if (cached != null && cachedUrl != null && matchingQuality) {
            val cachedStream = ResolvedStream(
                withoutRange(cachedUrl),
                if (!isVideo && cached.mimeType?.substringBefore(';')?.trim() == "audio/mp4") {
                    cached.lengthSeconds?.takeIf { it > 0 }?.let { it * 1000L } ?: 0L
                } else 0L,
                expiresAt = cached.expiredTime,
                fromFormatCache = true, loudnessDb = cached.loudnessDb, itag = cached.itag,
                contentLength = cached.contentLength, mimeType = cached.mimeType,
            )
            if (freshEnough(cachedStream)) {
                logPlaybackStage("stream_cache_hit", "itag=${cached.itag}")
                Logger.d("AvPlayer", "cached stream for $videoId (itag ${cached.itag})")
                if (preferencesGeneration == streamPreferencesGeneration) rememberStream(cacheKey, cachedStream)
                return cachedStream
            }
        }

        val extractionStart = TimeSource.Monotonic.markNow()
        logPlaybackStage("extraction_started", "stale_cache=${cachedUrl != null}")
        val fresh = streamRepository.resolveIosPlayback(dataStoreManager, videoId, isVideo)
        logPlaybackStage(
            "extraction_finished",
            "success=${fresh != null} itag=${fresh?.itag} elapsed_ms=${extractionStart.elapsedNow().inWholeMilliseconds}",
        )
        if (fresh == null) {
            Logger.e("AvPlayer", "no stream URL for $videoId")
            return null
        }
        if (selectedItag != null && selectedItag == preferredAudioItag) {
            if (cacheRenditions.size >= 24) cacheRenditions.remove(cacheRenditions.keys.first())
            cacheRenditions[cacheKey] = selectedItag to withoutRange(fresh.url).substringBefore("&cpn=")
        }
        return ResolvedStream(
            withoutRange(fresh.url), fresh.aacEndMs ?: 0L, expiresAt = fresh.expiresAt, loudnessDb = fresh.loudnessDb,
            itag = fresh.itag, extractorDurationMs = fresh.extractorDurationMs,
            extractorCatalogSeconds = fresh.extractorCatalogSeconds,
            contentLength = fresh.contentLength, mimeType = fresh.mimeType,
        ).also {
            if (preferencesGeneration == streamPreferencesGeneration) rememberStream(cacheKey, it)
        }
    }

    private fun rememberStream(key: String, stream: ResolvedStream) {
        if (stream.expiresAt == null) return
        if (resolvedStreams.size >= 24) resolvedStreams.remove(resolvedStreams.keys.first())
        resolvedStreams[key] = stream
    }

    /**
     * `getStream` tailors its URL to ExoPlayer: a fixed `range=0-<size>` query keeps the byte
     * window deterministic there. AVPlayer negotiates ranges through HTTP headers itself and the
     * same query would pin it to that one window, so hand it the plain URL.
     */
    private fun withoutRange(url: String): String = com.simohypers.limusic.common.offlineRequestUrl(url)

    /**
     * The row [resolveUri] caches a stream under: the id itself, video prefix included. Null for
     * entries that already carry their own URL (`http(s)://`, `file://`), which have no row to
     * invalidate and whose string must never be fed to the stream failure tracker.
     */
    private fun formatCacheKey(item: GenericMediaItem?): String? {
        val raw = item?.uri?.takeIf { it.isNotBlank() } ?: item?.mediaId ?: return null
        if (raw.startsWith("http://") || raw.startsWith("https://") || raw.startsWith("file://") || raw.startsWith("/")) return null
        return raw
    }

    private fun releaseActiveLease() {
        timingJob?.cancel()
        timingJob = null
        activeResources?.close()
        activeResources = null
        val lease = activeLease ?: return
        activeLease = null
        leaseCleanup.launch { IosOfflineStore.release(lease) }
    }

    private suspend fun playResolved(
        item: GenericMediaItem,
        resolved: ResolvedStream,
    ) {
        var lease: String? = null
        try {
            val offlineId = resolved.offlineId
            val stream =
                if (offlineId == null) resolved
                else {
                    val leaseStart = TimeSource.Monotonic.markNow()
                    val timed = withContext(Dispatchers.IO) {
                        runCatching { IosOfflineStore.acquireForPlayback(offlineId) }.getOrNull().also { lease = it?.path }
                    }
                    logPlaybackStage("offline_lease", "verified=${timed != null} elapsed_ms=${leaseStart.elapsedNow().inWholeMilliseconds}")
                    if (timed == null) resolveSafely(item, allowOffline = false)
                    else resolved.copy(url = timed.path, timingIdentity = timed.identity, decodedEndMs = timed.decodedEndMs)
                }
            currentCoroutineContext().ensureActive()
            if (stopped || currentMediaItem?.mediaId != item.mediaId || currentMediaItem?.uri != item.uri) return
            if (stream == null) {
                failLoad(item, "Aucun flux lisible pour ${item.mediaId}")
                return
            }
            val playback = prepareLongStream(stream)
            currentCoroutineContext().ensureActive()
            if (stopped || currentMediaItem?.mediaId != item.mediaId || currentMediaItem?.uri != item.uri) return
            if (attachResolved(playback, lease)) lease = null
            else failLoad(item, "URL audio invalide")
        } finally {
            lease?.let { path -> withContext(NonCancellable + Dispatchers.IO) { IosOfflineStore.release(path) } }
        }
    }

    private fun playerURL(url: String): NSURL? =
        if (url.startsWith("http://") || url.startsWith("https://")) NSURL.URLWithString(url)
        else NSURL.fileURLWithPath(iosPathOf(url))

    private fun attachResolved(
        stream: ResolvedStream,
        lease: String?,
    ): Boolean {
        val nsUrl = playerURL(stream.url) ?: return false
        startupSource = when {
            lease != null -> "download"
            stream.fromFormatCache -> "cached-stream"
            stream.expiresAt != null -> "uncached-stream"
            else -> "direct"
        }
        startupMark?.let { Logger.i("PlaybackLatency", "source=$startupSource resolved_ms=${it.elapsedNow().inWholeMilliseconds}") }

        activeStream = stream
        applyVolume()
        expectedDurationMs = stream.durationMs
        audioTrackEndMs = 0L
        decodedEndMs = stream.decodedEndMs ?: verifiedStreamEnds[stream.url]
        timingRequested = false
        correctedEndMs = null
        durationMismatchLogged = false
        lastDuration = 0L
        endHandled = false

        detachItemObserver()
        val resources = buildPlaybackResources(nsUrl, stream)
        val asset = resources.asset
        activeAsset = asset
        val newItem = AVPlayerItem(asset = asset).apply {
            audioTimePitchAlgorithm = AVAudioTimePitchAlgorithmTimeDomain
            // A short initial buffer avoids excessive startup wait without disabling rebuffering.
            preferredForwardBufferDuration = 1.0
        }
        player.pause()
        IosEqualizer.detach(playerItem)
        playerItem = newItem
        player.replaceCurrentItemWithPlayerItem(newItem)
        releaseActiveLease()
        activeResources = resources
        activeLease = lease
        playbackRequested = false
        attachItemObserver(newItem)
        readLocalAudioEnd(nsUrl, asset) { end ->
            if (playerItem === newItem) {
                audioTrackEndMs = end
                tick()
            }
        }
        // A reload starts a fresh watch window: the stall report belongs to the item we just left.
        // recoveryAttempts is deliberately kept so a track that keeps dying still stops after 3 tries.
        stallReported = false
        progressPositionMs = pendingPositionMs
        progressMark = TimeSource.Monotonic.markNow()
        healthyMark = null
        itemHasPlayed = false
        reportedFailure = false

        // A position saved while the item declared twice its length can sit past the real end.
        // Use the verified end when available to avoid restoring an obsolete position.
        val resumeEnd = decodedEndMs ?: expectedDurationMs.takeIf { !IosDecodedTiming.available } ?: 0L
        val startMs = if (resumeEnd > 0L && pendingPositionMs >= resumeEnd) 0L else pendingPositionMs
        if (startMs != pendingPositionMs) {
            Logger.i("AvPlayer", "resume at ${pendingPositionMs}ms is past ${resumeEnd}ms, starting at ${startMs}ms")
            pendingPositionMs = startMs
            lastKnownPositionMs = startMs
        }
        if (startMs > 0L) {
            seekPending = true
            val token = ++seekGeneration
            player.pause()
            player.seekToTime(
                CMTimeMakeWithSeconds(startMs / 1000.0, 600),
                toleranceBefore = CMTimeMakeWithSeconds(0.0, 600),
                toleranceAfter = CMTimeMakeWithSeconds(0.0, 600),
                completionHandler = { finished ->
                    scope.launch {
                        if (playerItem !== newItem || token != seekGeneration) return@launch
                        seekPending = false
                        progressMark = TimeSource.Monotonic.markNow()
                        if (finished) startOutput()
                        else if (_playWhenReady) tryRecover("initial seek interrupted")
                    }
                },
            )
            lastKnownPositionMs = startMs
        }
        logPlaybackStage("active_item_created", "source=$startupSource")
        configureActiveEqualizer(newItem)
        return true
    }

    private fun startOutput(preparedItem: Boolean = false) {
        if (!_playWhenReady || !effectsReady || seekPending || playerItem == null) return
        if (!sessionPrepared) {
            if (firstOutputJob?.isActive != true) {
                val wait = TimeSource.Monotonic.markNow()
                firstOutputJob = scope.launch {
                    sessionPreparation.await()
                    sessionPrepared = true
                    logPlaybackStage("audio_session_ready", "wait_ms=${wait.elapsedNow().inWholeMilliseconds}")
                    startOutput(preparedItem = startupSource == "preloaded")
                }
            }
            return
        }
        progressMark = TimeSource.Monotonic.markNow()
        val mark = startupMark
        val initialPosition = currentPosition
        if (mark != null && startupObserver == null) {
            startupObserver = player.addPeriodicTimeObserverForInterval(CMTimeMakeWithSeconds(0.05, 600), null) {
                if (startupMark === mark && isPlaying && currentPosition > initialPosition) {
                    Logger.i("PlaybackLatency", "source=$startupSource context=$startupContext advancing_ms=${mark.elapsedNow().inWholeMilliseconds}")
                    outputHasAdvanced = true
                    startupContext = "warm"
                    clearStartupMeasurement()
                }
            }
            startupTimeout = scope.launch {
                delay(STARTUP_STALL_AFTER_MS)
                clearStartupMeasurement()
            }
        }
        logPlaybackStage("play_requested", "source=$startupSource buffered=$preparedItem")
        playbackRequested = true
        // Local and prepared items can start immediately. For cold network playback let AVPlayer
        // wait for its minimum buffer; avoid resetting its stall-minimizing status via rate=.
        val speed = _playbackParameters.speed.coerceIn(0.25f, 4f)
        if (preparedItem || activeStream?.offlineId != null) player.playImmediatelyAtRate(speed)
        else player.rate = speed
    }

    private fun logPlaybackStage(stage: String, fields: String = "") {
        val elapsed = startupMark?.elapsedNow()?.inWholeMilliseconds
        Logger.i("PlaybackLatency", "stage=$stage generation=$selectionGeneration startup_elapsed_ms=$elapsed $fields")
    }

    private fun clearStartupMeasurement() {
        startupObserver?.let { player.removeTimeObserver(it) }
        startupObserver = null
        startupMark = null
        startupTimeout?.cancel()
        startupTimeout = null
    }

    private fun configureActiveEqualizer(item: AVPlayerItem) {
        val version = ++effectsVersion
        effectTimeout?.cancel()
        effectsReady = false
        effectTimeout = scope.launch {
            delay(STARTUP_STALL_AFTER_MS)
            if (playerItem === item && version == effectsVersion) {
                ++effectsVersion
                IosEqualizer.detach(item)
                effectFailure("Equalizer did not finish configuring. Playback paused.")
            }
        }
        IosEqualizer.applyTo(item) { error ->
            if (playerItem !== item || version != effectsVersion) return@applyTo
            effectTimeout?.cancel()
            effectsReady = error == null
            logPlaybackStage("active_eq_ready", "success=$effectsReady")
            if (error != null) effectFailure(error)
            else if (isPlaying) applyRate()
            else startOutput()
        }
    }

    private fun effectFailure(message: String) {
        effectsReady = false
        invalidateWarmup()
        _playWhenReady = false
        clearStartupMeasurement()
        player.pause()
        notifyLoading(false)
        notifyIsPlaying(false)
        Logger.e("Equalizer", message)
        listeners.toList().forEach { listener ->
            listener.onPlayerError(PlayerError(errorCode = -10001, errorCodeName = message, message = message))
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
                if (playerItem === item) onEnded("AVFoundation end notification")
            }
        // The other way an item stops: not an error status, just no more sound leaving the player.
        // AVFoundation posts this when the connection dies past the buffered part, and the item
        // stays READY, so without this listener the stop had no explanation in the log.
        failureObserver =
            NSNotificationCenter.defaultCenter.addObserverForName(
                name = AVPlayerItemFailedToPlayToEndTimeNotification,
                `object` = item,
                queue = NSOperationQueue.mainQueue,
            ) { notification ->
                if (playerItem !== item) return@addObserverForName
                val error = notification?.userInfo?.get(AVPlayerItemFailedToPlayToEndTimeErrorKey) as? NSError
                Logger.e(
                    "AvPlayer",
                    "failed to play to end at ${currentPosition}ms: code=${error?.code} '${error?.localizedDescription}'",
                )
                onFailedToPlayToEnd()
            }
        // AVFoundation tells us itself when the bytes stop arriving, which is faster than the
        // watchdog and also covers the background case where timers may be throttled.
        stallObserver =
            NSNotificationCenter.defaultCenter.addObserverForName(
                name = AVPlayerItemPlaybackStalledNotification,
                `object` = item,
                queue = NSOperationQueue.mainQueue,
            ) {
                if (playerItem !== item || stopped || !_playWhenReady) return@addObserverForName
                Logger.w("AvPlayer", "AVFoundation reports a stall at ${currentPosition}ms")
                // Early in an item's life AVPlayer posts this while it buffers the first samples.
                // That is not a dead stream: the watchdog owns the startup window.
                if (!itemHasPlayed || seekPending) return@addObserverForName
                // Let AVPlayer rebuffer briefly; the watchdog uses the same progress window.
                if (progressMark.elapsedNow().inWholeMilliseconds >= STALL_AFTER_MS) tryRecover("stalled")
            }
    }

    private fun detachItemObserver() {
        effectsReady = false
        seekPending = false
        seekGeneration++
        playbackRequested = false
        effectTimeout?.cancel()
        effectTimeout = null
        effectsVersion++
        endObserver?.let {
            NSNotificationCenter.defaultCenter.removeObserver(it)
            endObserver = null
        }
        failureObserver?.let {
            NSNotificationCenter.defaultCenter.removeObserver(it)
            failureObserver = null
        }
        stallObserver?.let {
            NSNotificationCenter.defaultCenter.removeObserver(it)
            stallObserver = null
        }
    }

    private fun onEnded(source: String) {
        if (syncNativeBoundary()) return
        if (endHandled) return
        endHandled = true
        val rawSeconds = CMTimeGetSeconds(player.currentTime())
        val rawMs = rawSeconds.takeIf { it.isFinite() && it >= 0.0 }?.let { (it * 1000).roundToLong() }
        lastDurationCompletion = "$source; position_ms=${rawMs ?: "unknown"} endpoint_ms=$lastDuration"
        val nextQueued = prepared?.takeIf { it.nativeQueue === player && it.slot == nextSlots().firstOrNull() }
        if (nextQueued != null && player.currentItem === playerItem) {
            player.advanceToNextItem()
            if (syncNativeBoundary()) return
        }
        Logger.i("AvPlayer", "ended at ${currentPosition}ms of ${lastDuration}ms")
        val deck = prepared
        if (deck != null && fadeJob != null && deck.effectsReady && deckPosition(deck) > 0L) {
            promoteDeck(deck, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_AUTO)
            return
        }
        if (repeatMode == PlayerConstants.REPEAT_MODE_ONE) {
            val repeatItem = playerItem ?: return
            progressPositionMs = 0L
            progressMark = TimeSource.Monotonic.markNow()
            lastKnownPositionMs = 0L
            pendingPositionMs = 0L
            listeners.toList().forEach {
                it.onMediaItemTransition(currentMediaItem, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
            }
            player.seekToTime(CMTimeMakeWithSeconds(0.0, 600), completionHandler = { finished ->
                scope.launch {
                    if (playerItem !== repeatItem) return@launch
                    endHandled = false
                    if (finished && _playWhenReady) startOutput()
                }
            })
            return
        }
        val next =
            when {
                index + 1 < items.size -> index + 1
                repeatMode == PlayerConstants.REPEAT_MODE_ALL && items.isNotEmpty() -> 0
                else -> -1
            }
        if (next >= 0) {
            load(next, 0L, _playWhenReady, PlayerConstants.MEDIA_ITEM_TRANSITION_REASON_AUTO, naturalBoundary = true)
        } else {
            player.pause()
            _playWhenReady = false
            invalidateWarmup()
            setState(PlayerConstants.STATE_ENDED)
            notifyIsPlaying(false)
            notifyLoading(false)
        }
    }

    private fun playbackAsset(url: NSURL): AVURLAsset = AVURLAsset(
        uRL = url,
        options = if (url.fileURL) mapOf(AVURLAssetPreferPreciseDurationAndTimingKey to true) else null,
    )

    private fun wantsBoundedStream(stream: ResolvedStream): Boolean =
        stream.offlineId == null && stream.url.startsWith("https://") &&
            stream.mimeType?.substringBefore(';') == "audio/mp4" &&
            (stream.contentLength ?: 0L) > 8L * 1024 * 1024

    private suspend fun prepareLongStream(stream: ResolvedStream): ResolvedStream {
        if (!wantsBoundedStream(stream) || recoveryAttempts > 0 || IosEqualizer.hasActiveCurve || fadeEnabled || autoMix) return stream
        val length = stream.contentLength ?: return stream
        val playlist = withTimeoutOrNull(2_500L) { IosFmp4Hls.preparePlaylist(stream.url, length) }
        return stream.copy(hlsPlaylist = playlist)
    }

    private fun buildPlaybackResources(url: NSURL, stream: ResolvedStream): PlaybackResources {
        val playlist = stream.hlsPlaylist
        if (playlist != null) {
            val proxy = NSURL.URLWithString("limusic-hls://stream/"+ (++hlsSession) +"/stream.m3u8")
            if (proxy != null) {
                val loader = IosHlsPlaylistLoader(playlist)
                val asset = playbackAsset(proxy)
                asset.resourceLoader.setDelegate(loader, dispatch_get_main_queue())
                return PlaybackResources(asset, playlistLoader = loader)
            }
        }
        if (wantsBoundedStream(stream)) {
            val proxy = NSURL.URLWithString("limusic-stream://"+stream.url.substringAfter("://"))
            val length = stream.contentLength
            if (proxy != null && length != null) {
                val loader = IosStreamResourceLoader(stream.url, length, stream.mimeType)
                val asset = playbackAsset(proxy)
                asset.resourceLoader.setDelegate(loader, dispatch_get_main_queue())
                return PlaybackResources(asset, rangeLoader = loader)
            }
        }
        return PlaybackResources(playbackAsset(url))
    }

    private fun readLocalAudioEnd(url: NSURL, asset: AVURLAsset, ready: (Long) -> Unit) {
        if (!url.fileURL) return
        // The async legacy API is available on iOS 16 through the Objective-C bridge. It avoids
        // parsing local MP4 tables on Main and does not start a second network request for streams.
        asset.loadValuesAsynchronouslyForKeys(listOf("tracks")) {
            if (asset.statusOfValueForKey("tracks", error = null) != AVKeyValueStatusLoaded) return@loadValuesAsynchronouslyForKeys
            if (asset.tracksWithMediaType(AVMediaTypeVideo).isNotEmpty()) return@loadValuesAsynchronouslyForKeys
            val track = asset.tracksWithMediaType(AVMediaTypeAudio).singleOrNull() as? AVAssetTrack
                ?: return@loadValuesAsynchronouslyForKeys
            track.loadValuesAsynchronouslyForKeys(listOf("timeRange")) {
                if (track.statusOfValueForKey("timeRange", error = null) == AVKeyValueStatusLoaded) {
                    val end = CMTimeGetSeconds(CMTimeRangeGetEnd(track.timeRange))
                    if (end.isFinite() && end > 0.0) scope.launch { ready((end * 1_000).roundToLong()) }
                }
            }
        }
    }

    private fun playbackCorrection(
        duration: Long,
        stream: ResolvedStream,
        trackEnd: Long,
        decodedEnd: Long?,
    ): Long? {
        // Provider estimates locate suspect streams. A live app never clips audio based only on
        // a catalog estimate. Keep the existing audio-track fallback for movie-header inflation.
        val hint = if (IosDecodedTiming.available) 0L else stream.durationMs
        return correctedAudioEndMs(duration, hint, trackEnd, decodedEnd)
    }

    private fun shouldVerifyTiming(item: AVPlayerItem, asset: AVURLAsset, stream: ResolvedStream): Boolean {
        if (!IosDecodedTiming.available || stream.hlsPlaylist != null || wantsBoundedStream(stream)) return false
        if (asset.URL.fileURL) return true
        // Avoid downloading ordinary streams a second time. Only an extracted progressive
        // rendition whose declared duration is substantially shorter merits a second read.
        if (stream.durationMs <= 0L) return false
        val catalog = currentMediaItem?.metadata?.catalogDurationSeconds?.takeIf { it > 0 }?.times(1_000L)
        val suspectFrom = minOf(stream.durationMs, catalog ?: stream.durationMs)
        return itemDurationMs(item) - suspectFrom > 3_000L
    }

    private fun verifyPlaybackTiming(item: AVPlayerItem) {
        val stream = activeStream ?: return
        val asset = activeAsset ?: return
        if (!timingRequested && decodedEndMs == null && shouldVerifyTiming(item, asset, stream)) {
            timingRequested = true
            timingJob = measureTiming(asset, stream) { end ->
                if (playerItem === item) {
                    decodedEndMs = end
                    tick()
                }
            }
        }
        // Never start redundant network work for standby. Local assets can be checked once the
        // active analysis is finished, without holding up preparation or deck promotion.
        val deck = prepared ?: return
        if (timingJob?.isActive == true || deck.timingRequested || deck.decodedEndMs != null ||
            !deck.asset.URL.fileURL
        ) return
        deck.timingRequested = true
        deck.timingJob = measureTiming(deck.asset, deck.resolved) { end ->
            if (prepared === deck) {
                deck.decodedEndMs = end
                val endpoint = playbackCorrection(itemDurationMs(deck.item), deck.resolved, deck.audioTrackEndMs, end)
                if (endpoint != null) deck.item.forwardPlaybackEndTime = CMTimeMakeWithSeconds(endpoint / 1_000.0, 60_000)
                updateFadePolicy()
            }
            if (playerItem === deck.item) {
                decodedEndMs = end
                tick()
            }
        }
    }

    private fun measureTiming(asset: AVURLAsset, stream: ResolvedStream, publish: (Long) -> Unit): Job = scope.launch {
        val url = asset.URL
        val cached = if (!url.fileURL) verifiedStreamEnds[stream.url] else null
        val endpoint = cached ?: IosDecodedTiming.measure(asset, remote = !url.fileURL) ?: return@launch
        val offlineId = stream.offlineId
        val identity = stream.timingIdentity
        if (offlineId != null && identity != null) {
            leaseCleanup.launch { runCatching { IosOfflineStore.storeDecodedEndpoint(offlineId, identity, endpoint) } }
        } else if (!url.fileURL && cached == null) {
            if (verifiedStreamEnds.size >= 24) verifiedStreamEnds.remove(verifiedStreamEnds.keys.first())
            verifiedStreamEnds[stream.url] = endpoint
        }
        publish(endpoint)
    }

    private fun itemDurationMs(item: AVPlayerItem): Long {
        if (item.status != AVPlayerItemStatusReadyToPlay) return 0L
        val seconds = CMTimeGetSeconds(item.duration)
        return if (seconds.isFinite() && seconds > 0.0) (seconds * 1_000).roundToLong() else 0L
    }

    private fun updateDuration(item: AVPlayerItem, announce: Boolean = true) {
        val duration = itemDurationMs(item)
        val corrected = activeStream?.let { playbackCorrection(duration, it, audioTrackEndMs, decodedEndMs) }
        if (corrected != correctedEndMs) {
            correctedEndMs = corrected
            item.forwardPlaybackEndTime = corrected?.let { CMTimeMakeWithSeconds(it / 1_000.0, 60_000) } ?: kCMTimeInvalid.readValue()
        }
        val previous = lastDuration
        lastDuration = corrected ?: duration
        if (corrected != null && !durationMismatchLogged) {
            durationMismatchLogged = true
            Logger.i("AvPlayer", "stage=corrected_end container_ms=$duration expected_ms=$expectedDurationMs audio_track_ms=$audioTrackEndMs end_ms=$corrected")
        }
        if (announce && lastDuration > 0L && previous != lastDuration) {
            logPlaybackStage("playback_ready", "duration_ms=$lastDuration")
            listeners.toList().forEach { it.onDurationChanged(lastDuration) }
        }
    }

    private fun tick() {
        if (syncNativeBoundary()) return
        val item = playerItem ?: return
        if (stopped || !effectsReady || endHandled || seekPending || !playbackRequested && _playWhenReady) return
        if (item.status == AVPlayerItemStatusFailed) {
            if (!reportedFailure) {
                reportedFailure = true
                val error = item.error
                Logger.e(
                    "AvPlayer",
                    "item failed at ${currentPosition}ms: code=${error?.code} '${error?.localizedDescription}' userInfo=${error?.userInfo}",
                )
                // The URL may have expired between the format row being written and this play;
                // mark it stale so the retry resolves a fresh one.
                if (!tryRecover("item failed")) {
                    invalidateCurrentFormat()
                    reportFailure(error)
                }
            }
            return
        }
        updateDuration(item)
        lastBufferedPosition = bufferedEndMs(item)

        val control = player.timeControlStatus
        val playing = control == AVPlayerTimeControlStatusPlaying
        val position = currentPosition
        if (playing && position > 0L) lastKnownPositionMs = maxOf(lastKnownPositionMs, position)
        if (playing && position > progressPositionMs + 50L) itemHasPlayed = true
        if (playing && itemHasPlayed) {
            if (item.preferredForwardBufferDuration != 0.0) item.preferredForwardBufferDuration = 0.0
            preResolveNext()
            verifyPlaybackTiming(item)
            updateFadePolicy()
        }
        if (control != lastTimeControlStatus) {
            lastTimeControlStatus = control
            // Every commanded and uncommanded stop passes through here: an item that ends early,
            // a stall and a pause all show up as one line with the position it happened at.
            Logger.i(
                "AvPlayer",
                "time control ${timeControlName(control)} at ${position}ms/${lastDuration}ms " +
                    "(playWhenReady=$_playWhenReady, itemStatus=${item.status})",
            )
        }

        // A periodic observer also catches the corrected end if AVFoundation does not send its
        // notification (for example after a seek). All paths share the same one-shot transition.
        if (_playWhenReady && correctedEndMs?.let { position >= it } == true) {
            onEnded("Corrected endpoint watchdog")
            return
        }

        // Wall-clock progress, not tick counts: the time observer and the watchdog fire at
        // different rates, and a frozen clock may still claim `playing`. Any forward move, or a
        // large jump (seek), starts a fresh window.
        if (position > progressPositionMs + 250 || position < progressPositionMs - 1_500) {
            progressPositionMs = position
            progressMark = TimeSource.Monotonic.markNow()
        }
        val sinceProgressMs = progressMark.elapsedNow().inWholeMilliseconds
        val stallWindowMs = if (itemHasPlayed) STALL_AFTER_MS else STARTUP_STALL_AFTER_MS

        // Sound is wanted, the item is loaded, and the clock has stopped short of the end: that
        // is the "song stops halfway" state. AVPlayer waits instead of failing, so reload the
        // item at the same second with a freshly signed URL. An item that never started gets the
        // longer [STARTUP_STALL_AFTER_MS] window: buffering is not a dead stream.
        val stalled =
            _playWhenReady &&
                item.status == AVPlayerItemStatusReadyToPlay &&
                lastDuration > 0L &&
                position < lastDuration - STALL_MIN_REMAINING_MS &&
                sinceProgressMs >= stallWindowMs
        if (stalled) {
            healthyMark = null
            if (recoveryAttempts < MAX_STALL_RECOVERIES) {
                if (resolveJob?.isActive != true) tryRecover(if (itemHasPlayed) "stalled" else "never started")
            } else if (!stallReported) {
                // Out of retries and the clock still is not moving: report it so the queue moves on.
                stallReported = true
                Logger.e("AvPlayer", "still stalled at ${position}ms after $recoveryAttempts retries")
                invalidateCurrentFormat()
                reportFailure(null)
            }
        } else if (playing && sinceProgressMs < 1_000) {
            val mark = healthyMark ?: TimeSource.Monotonic.markNow().also { healthyMark = it }
            // Ten seconds of uninterrupted sound: the previous stall is behind us.
            if (mark.elapsedNow().inWholeMilliseconds >= HEALTHY_AFTER_MS) recoveryAttempts = 0
        } else if (!playing) {
            healthyMark = null
        }

        val state =
            if (item.status == AVPlayerItemStatusReadyToPlay &&
                (!_playWhenReady || itemHasPlayed || playing)
            ) PlayerConstants.STATE_READY else PlayerConstants.STATE_BUFFERING
        setState(state)
        notifyIsPlaying(playing)
        notifyLoading(_playWhenReady && state == PlayerConstants.STATE_BUFFERING)
    }

    /**
     * Puts the same track back on at the second it stopped, asking YouTube for a fresh URL first:
     * a stream that dies mid-play is usually a connection the CDN dropped, not a bad song. Used by
     * both the stall detector (the clock stopped on a READY item) and the failed-to-play-to-end
     * notification (the item is fine, the bytes are not), so the two report the same way.
     *
     * Returns false when the caller should give up and report the error: paused, stopping, another
     * resolve already running, already at the end, or [MAX_STALL_RECOVERIES] retries spent.
     */
    private fun tryRecover(reason: String): Boolean {
        if (stopped || !_playWhenReady || seekPending) return false
        if (resolveJob?.isActive == true) return false
        if (recoveryAttempts >= MAX_STALL_RECOVERIES) return false
        val at = maxOf(currentPosition, lastKnownPositionMs)
        if (lastDuration > 0L && at >= lastDuration - STALL_MIN_REMAINING_MS) return false
        val item = currentMediaItem ?: return false
        // Nothing was ever heard: the URL may simply be stale, and its client has not failed yet.
        val neverPlayed = !itemHasPlayed && at <= 0L
        invalidateWarmup()
        clearStartupMeasurement()
        recoveryAttempts++
        // If the previous stream recovers while we resolve a new one, it must not play past
        // the saved resume point. Otherwise the replacement audibly repeats that interval.
        player.pause()
        playbackRequested = false
        pendingPositionMs = at
        progressPositionMs = at
        progressMark = TimeSource.Monotonic.markNow()
        healthyMark = null
        Logger.i(
            "AvPlayer",
            "$reason at ${at}ms/${lastDuration}ms, reloading ${item.mediaId} (attempt $recoveryAttempts)",
        )
        // The lock screen is where a stall is most common, and iOS may suspend an app that has
        // stopped producing audio before the round trip finishes. Ask for the ~30 s a background
        // task guarantees, so the fresh URL can be resolved and playback restarted.
        val app = UIApplication.sharedApplication
        var backgroundTask: UIBackgroundTaskIdentifier? = null
        backgroundTask =
            app.beginBackgroundTaskWithExpirationHandler {
                backgroundTask?.let { app.endBackgroundTask(it) }
                backgroundTask = null
            }
        resolveJob =
            scope.launch {
                try {
                    // Invalidate (and await it) before resolving: otherwise the cached row is still
                    // fresh and resolveUri hands back the very URL that just died. A stream that
                    // never produced a sample only loses its URL: banning its client on the first
                    // retry would leave the next resolve with fewer clients, or none.
                    formatCacheKey(item)?.let { key ->
                        resolvedStreams.remove(key)
                        runCatching {
                            if (neverPlayed && recoveryAttempts == 1) {
                                streamRepository.expireFormat(key)
                            } else {
                                streamRepository.invalidateFormat(key)
                            }
                        }
                    }
                    val resolved =
                        try {
                            resolveUri(item)
                        } catch (c: CancellationException) {
                            throw c
                        } catch (t: Throwable) {
                            Logger.e("AvPlayer", "recovery failed to resolve ${item.mediaId}: ${t.message}")
                            null
                        }
                    if (resolved == null) {
                        failLoad(item, "Aucun flux lisible pour ${item.mediaId}")
                    } else {
                        playResolved(item, resolved)
                    }
                } finally {
                    val task = backgroundTask
                    backgroundTask = null
                    if (task != null) app.endBackgroundTask(task)
                }
            }
        return true
    }

    /** Tells the queue an item died early and that no retry is left; the handler pauses or skips. */
    private fun reportFailure(error: NSError?) {
        setState(PlayerConstants.STATE_IDLE)
        notifyIsPlaying(false)
        notifyLoading(false)
        listeners.toList().forEach {
            it.onPlayerError(
                PlayerError(
                    errorCode = (error?.code ?: 0L).toInt(),
                    errorCodeName = "ERROR_CODE_IO_NETWORK_CONNECTION_FAILED",
                    message = error?.localizedDescription ?: "Playback stopped before the end of the track",
                ),
            )
        }
    }

    /** AVFoundation gave up on the stream mid-track; recover, or report it once retries run out. */
    private fun onFailedToPlayToEnd() {
        if (tryRecover("failed to play to end")) return
        if (stopped || !_playWhenReady) return
        Logger.e("AvPlayer", "gave up after $recoveryAttempts retries for ${currentMediaItem?.mediaId}")
        invalidateCurrentFormat()
        reportFailure(null)
    }

    private fun invalidateCurrentFormat() {
        invalidateWarmup()
        val key = formatCacheKey(currentMediaItem) ?: return
        resolvedStreams.remove(key)
        scope.launch { runCatching { streamRepository.invalidateFormat(key) } }
    }

    private fun timeControlName(status: Long): String =
        when (status) {
            AVPlayerTimeControlStatusPaused -> "paused"
            AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate -> "waiting"
            AVPlayerTimeControlStatusPlaying -> "playing"
            else -> "status$status"
        }

    private fun bufferedEndMs(item: AVPlayerItem): Long {
        val range = (item.loadedTimeRanges.lastOrNull() as? NSValue)?.CMTimeRangeValue ?: return currentPosition
        val end = CMTimeGetSeconds(CMTimeRangeGetEnd(range))
        return if (end.isFinite() && end >= 0.0) (end * 1000).roundToLong() else currentPosition
    }

    private fun setState(state: Int) {
        if (state == currentState) return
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
        val slots = nextSlots()
        if (warmingSlot != null && warmingSlot != slots.firstOrNull()) invalidateWarmup()
        if (warmingSecondSlot != null && warmingSecondSlot != slots.getOrNull(1)) {
            secondWarmJob?.cancel()
            secondWarmJob = null
            warmingSecondSlot = null
        }
        if (blockedWarmSlot != slots.firstOrNull()) blockedWarmSlot = null
        listeners.toList().forEach { it.onTimelineChanged(items, "avplayer") }
    }

    private fun notifySeeked(positionMs: Long) {
        listeners.toList().forEach { it.onSeeked(positionMs) }
    }

    private fun applyRate() {
        val speed = _playbackParameters.speed.coerceIn(0.25f, 4f)
        if (effectsReady && !seekPending && sessionPrepared && playbackRequested && (player.timeControlStatus == AVPlayerTimeControlStatusPlaying || _playWhenReady)) {
            player.rate = speed
        }
    }

    private fun applyVolume() {
        val (outgoing, incoming) = linearAudioGains(fadeFraction, _volume * sleepFadeFactor)
        player.volume = outgoing * normalizationGain(activeStream)
        prepared?.takeIf { it.hasStandbyPlayer }?.let { deck ->
            deck.player.volume = if (fadeJob != null) incoming * normalizationGain(deck.resolved) else 0f
        }
    }

    private fun normalizationGain(stream: ResolvedStream?): Float {
        if (!normalizeLoudness) return 1f
        val signal = stream?.signal ?: return playbackLoudnessGain(stream?.loudnessDb, loudnessTargetOffset)
        val tag = if (albumReplayGain) signal.albumGainDb ?: signal.trackGainDb else signal.trackGainDb
        return tag?.let { taggedReplayGain(it, signal.samplePeak, loudnessTargetOffset) }
            ?: measuredTrackGain(signal.integratedLufs, signal.samplePeak, -14.0 + loudnessTargetOffset)
    }

    private companion object {
        const val SEEK_STEP_MS = 10_000L
        const val PREV_REWIND_MS = 3_000L
    }
}
