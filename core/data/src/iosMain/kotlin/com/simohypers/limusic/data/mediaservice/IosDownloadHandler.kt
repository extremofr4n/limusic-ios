package com.simohypers.limusic.data.mediaservice

import com.simohypers.limusic.common.OFFLINE_LYRICS_PREFERENCE
import com.simohypers.limusic.common.isSafeOfflineId
import com.simohypers.limusic.common.Connectivity
import com.simohypers.limusic.common.OfflineRequestState
import com.simohypers.limusic.common.OfflineRestorationController
import com.simohypers.limusic.common.OfflineRestorePhase
import com.simohypers.limusic.domain.data.model.download.DownloadQueue
import com.simohypers.limusic.domain.data.model.download.DownloadFailure
import com.simohypers.limusic.domain.data.player.PlaybackRefusals
import com.simohypers.limusic.domain.data.player.UnreachableStreams
import com.simohypers.limusic.logger.Logger
import kotlinx.coroutines.channels.Channel
import com.simohypers.limusic.common.retryOfflineMetadata
import com.simohypers.limusic.domain.data.entities.DownloadState
import com.simohypers.limusic.domain.data.entities.SongEntity
import com.simohypers.limusic.domain.manager.DataStoreManager
import com.simohypers.limusic.domain.mediaservice.handler.DownloadHandler
import com.simohypers.limusic.domain.repository.SongRepository
import com.simohypers.limusic.domain.repository.LyricsCanvasRepository
import com.simohypers.limusic.domain.data.model.lyrics.LyricsSource
import com.simohypers.limusic.domain.repository.StreamRepository
import com.simohypers.limusic.domain.repository.OfflineAudioSource
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Adapts the native background transport to the existing song/collection UI contracts. */
internal class IosDownloadHandler(
    private val songs: SongRepository,
    private val streams: StreamRepository,
    private val settings: DataStoreManager,
    private val lyrics: LyricsCanvasRepository,
) : DownloadHandler {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1) +
        CoroutineExceptionHandler { _, _ ->
            com.simohypers.limusic.logger.Logger.e("Offline", "Could not reconcile local download state")
        })
    private val requests = OfflineRequestState()
    private val restoration = OfflineRestorationController(requests)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val queued = MutableStateFlow(0)
    private val deferredRequests = mutableMapOf<String, SongEntity>()
    private var resolution: Pair<String, Deferred<OfflineAudioSource?>>? = null
    private val stateLock = Mutex()
    private val metadataAttempted = mutableSetOf<String>()
    private val metadataFailed = mutableSetOf<String>()
    private val metadataJobs = mutableMapOf<String, Job>()
    override val queue = combine(IosBackgroundDownloads.queue, restoration.state, queued, Connectivity.state) { queue, phase, waiting, connection ->
        val accounted = queue.done + queue.failed + queue.remaining
        val total = accounted + waiting
        queue.copy(restorationFailed = phase == OfflineRestorePhase.FAILED,
            remaining = queue.remaining + waiting,
            progress = if (total == 0) 0f else queue.progress * accounted / total,
            offline = !connection.hasNetwork,
            paused = queue.paused || phase != OfflineRestorePhase.READY)
    }.stateIn(scope, SharingStarted.Eagerly, DownloadQueue(paused = true))

    init {
        IosBackgroundDownloads.onChange = { wake.trySend(Unit) }
        scope.launch {
            for (event in wake) {
                if (restoration.state.value != OfflineRestorePhase.READY) continue
                try {
                    reconcile()
                    drain()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    Logger.e("Offline", "queue_worker_failed type=${failure::class.simpleName}")
                    restoration.invalidate()
                }
            }
        }
        scope.launch {
            Connectivity.state.map { it.hasNetwork }.distinctUntilChanged().collect { connected ->
                Logger.i("Offline", "network_changed connected=$connected")
                if (connected) wake.trySend(Unit)
            }
        }
        scope.launch { recover(explicitResume = false, resumeTransfers = false) }
    }
    private suspend fun restoreInventory() = suspendCancellableCoroutine<Unit> { continuation ->
        IosBackgroundDownloads.restore { success ->
            if (continuation.isActive) continuation.resumeWith(
                if (success) Result.success(Unit) else Result.failure(IllegalStateException("Offline restoration failed")))
        }
    }
    private suspend fun recover(explicitResume: Boolean, resumeTransfers: Boolean) {
        val ready = restoration.recover(
            inventory = {
                check(withTimeoutOrNull(30_000) { restoreInventory(); true } == true) { "Offline restoration timed out" }
            },
            reconcile = { reconcile(recoverInterrupted = true) },
            scheduleMetadata = {
                if (explicitResume) {
                    metadataAttempted.removeAll(metadataFailed)
                    metadataFailed.clear()
                }
                // Directly starts eligible metadata jobs after inventory, even with no progress event.
                reconcile()
            },
        )
        if (!ready) return
        try {
            stateLock.withLock {
                if (restoration.state.value != OfflineRestorePhase.READY) return
                if (resumeTransfers) IosBackgroundDownloads.setPaused(false)
                val pending = songs.pendingOfflineDownloads() + deferredRequests.values
                admit(pending.filter { isSafeOfflineId(it.videoId) })
                deferredRequests.clear()
                publishWaiting()
                Logger.i("Offline", "queue_restored pending=${queued.value}")
            }
            wake.trySend(Unit)
        } catch (cancelled: CancellationException) {
            restoration.invalidate()
            throw cancelled
        } catch (failure: Exception) {
            Logger.e("Offline", "queue_restore_failed type=${failure::class.simpleName}")
            restoration.invalidate()
        }
    }
    private suspend fun reconcile(recoverInterrupted: Boolean = false) = stateLock.withLock {
        val changes = IosBackgroundDownloads.takeChanges()
        val completed = if (recoverInterrupted) IosOfflineStore.completed() else changes.committed.toList()
        if (recoverInterrupted) {
            val missing = songs.downloadedVideoIds().first() - completed.toSet()
            songs.updateDownloadStates(missing.toList(), DownloadState.STATE_NOT_DOWNLOADED)
        }
        val active = changes.active
        val completedSet = completed.toSet()
        completedSet.forEach(requests::clearRetry)
        for (failure in changes.failures) {
            val id = failure.id
            if (id in active || id in completedSet) continue
            val row = songs.getSongById(id).first() ?: continue
            if (row.downloadState != DownloadState.STATE_DOWNLOADING) continue
            if (requests.retryAfterFailure(id, failure.retryable)) {
                if (restoration.state.value == OfflineRestorePhase.READY) admit(listOf(row))
                else songs.queueOfflineDownloads(listOf(row))
                Logger.i("Offline", "transfer_retry_queued id=$id reason=${failure.reason}")
            } else {
                requests.clearRetry(id)
                songs.updateDownloadState(id, DownloadState.STATE_NOT_DOWNLOADED)
                IosBackgroundDownloads.recordFailure(failure.reason)
                Logger.w("Offline", "transfer_terminal id=$id reason=${failure.reason}")
            }
        }
        if (recoverInterrupted) {
            val retained = active.toSet() + completed
            val interrupted = songs.pendingOfflineDownloads().filter {
                it.downloadState == DownloadState.STATE_DOWNLOADING &&
                    isSafeOfflineId(it.videoId) && it.videoId !in retained
            }
            songs.queueOfflineDownloads(interrupted)
        }
        songs.reconcileDownloads(active, completed, preserveQueued = true)
        songs.updateDownloadStates(active, DownloadState.STATE_DOWNLOADING)
        for (id in completed) if (metadataAttempted.add(id)) {
            metadataJobs[id] = scope.launch {
                val song = songs.getSongById(id).first() ?: return@launch
                // Each component has its own success state. Optional failures retry without
                // repeating successful work or changing the audio download state.
                val retained = retryOfflineMetadata(
                    lyrics = {
                        val keepLyrics = settings.getString(OFFLINE_LYRICS_PREFERENCE).first() != "false"
                        val order = LyricsSource.order(settings.lyricsProviders.first())
                        if (!keepLyrics || order.none { it.second }) true else withTimeoutOrNull(20_000) {
                            lyrics.getLyrics(id, song.title, song.artistName.orEmpty().joinToString(", "),
                                song.albumName, song.durationSeconds, order) != null
                        } ?: false
                    },
                    artwork = { withTimeoutOrNull(20_000) { retainOfflineArtwork(id, song.thumbnails) } ?: false },
                )
                if (!retained.lyrics || !retained.artwork) metadataFailed += id
                else metadataFailed -= id
            }
        }
    }
    override suspend fun downloadTracks(songs: List<SongEntity>): List<String> = withContext(scope.coroutineContext) {
        val (valid, invalid) = songs.distinctBy { it.videoId }.partition { isSafeOfflineId(it.videoId) }
        try {
            stateLock.withLock {
                if (restoration.state.value != OfflineRestorePhase.READY) {
                    // Persist intent even if the native inventory is temporarily unavailable.
                    val pending = valid.filter { IosOfflineStore.pathFor(it.videoId) == null }
                    this@IosDownloadHandler.songs.queueOfflineDownloads(pending)
                    pending.forEach { deferredRequests[it.videoId] = it }
                    publishWaiting()
                } else admit(valid)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Logger.e("Offline", "queue_admission_failed type=${failure::class.simpleName}")
            IosBackgroundDownloads.recordFailure(DownloadFailure.STORAGE)
        }
        if (invalid.isNotEmpty()) IosBackgroundDownloads.recordFailure(DownloadFailure.SOURCE)
        wake.trySend(Unit)
        invalid.map { it.videoId }
    }

    private fun publishWaiting() {
        queued.value = (requests.pendingIds() + deferredRequests.keys).size
    }

    private suspend fun admit(batch: List<SongEntity>) {
        val byId = batch.associateBy { it.videoId }
        val active = IosBackgroundDownloads.activeIds().toSet()
        val completed = byId.keys.filterTo(mutableSetOf()) { IosOfflineStore.pathFor(it) != null }
        val claims = requests.admitBatch(byId.keys.toList(), active, completed) { ids ->
            songs.queueOfflineDownloads(ids.map(byId::getValue))
        }
        publishWaiting()
        if (claims.isNotEmpty()) Logger.i("Offline", "queue_admitted count=${claims.size} waiting=${queued.value}")
    }

    private suspend fun drain() {
        while (true) {
            val next = stateLock.withLock {
                if (!Connectivity.state.value.hasNetwork) return
                requests.next(IosBackgroundDownloads.activeIds().size, IosBackgroundDownloads.queue.value.paused)
                    ?: return
            }
            val (id, generation) = next
            if (!resolveTrack(id, generation)) return
            stateLock.withLock {
                requests.finish(id, generation)
                publishWaiting()
            }
            // A transfer can fail immediately after resume. Reconcile its terminal event
            // before selecting another track, including its one fresh-URL retry if eligible.
            reconcile()
        }
    }

    private suspend fun resolveTrack(id: String, generation: Long): Boolean {
        Logger.i("Offline", "extraction_started id=$id generation=$generation")
        var stage = DownloadFailure.SOURCE
        try {
            val job = stateLock.withLock {
                if (!requests.owns(id, generation)) return true
                scope.async { withTimeoutOrNull(45_000) { streams.resolveOfflineAudio(settings, id) } }
                    .also { resolution = id to it }
            }
            val source = try {
                job.await()
            } catch (cancelled: CancellationException) {
                currentCoroutineContext().ensureActive()
                if (job.isCancelled) return true
                throw cancelled
            } finally {
                withContext(NonCancellable) {
                    stateLock.withLock { if (resolution?.second == job) resolution = null }
                }
            }
            if (source == null) {
                // A disconnection during extraction leaves the persisted head queued.
                if (!Connectivity.state.value.hasNetwork) return false
                stage = if (id in UnreachableStreams) DownloadFailure.NETWORK else DownloadFailure.SOURCE
                error("No progressive AAC source")
            }
            Logger.i("Offline", "extraction_ready id=$id generation=$generation itag=${source.itag}")
            val wifiOnly = settings.downloadWifiOnly.first() == "TRUE"
            stateLock.withLock {
                if (!requests.owns(id, generation)) return true
                if (restoration.state.value != OfflineRestorePhase.READY) return false
                stage = DownloadFailure.STORAGE
                // Publish DOWNLOADING before resume, so even an immediate native failure sees
                // the correct row. A failed enqueue rolls the row back below.
                songs.updateDownloadState(id, DownloadState.STATE_DOWNLOADING)
                IosBackgroundDownloads.enqueue(id, source.url, source.expectedBytes, wifiOnly)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            stateLock.withLock {
                if (restoration.state.value != OfflineRestorePhase.READY) return false
                if (requests.owns(id, generation) && id !in IosBackgroundDownloads.activeIds()
                ) {
                    if (stage == DownloadFailure.SOURCE && PlaybackRefusals.reasonFor(id) != null) {
                        PlaybackRefusals.rememberDownloadRefusals(listOf(id))
                    }
                    requests.clearRetry(id)
                    songs.updateDownloadState(id, DownloadState.STATE_NOT_DOWNLOADED)
                    IosBackgroundDownloads.recordFailure(stage)
                    Logger.w("Offline", "request_terminal id=$id reason=$stage type=${failure::class.simpleName}")
                }
            }
        }
        return true
    }
    override fun removeDownload(videoId: String) {
        scope.launch { removeTrack(videoId) }
    }

    private suspend fun removeTrack(videoId: String) {
        if (!isSafeOfflineId(videoId)) return
        stateLock.withLock {
            deferredRequests.remove(videoId)
            requests.cancel(videoId)
            if (resolution?.first == videoId) resolution?.second?.cancel()
            publishWaiting()
            metadataJobs.remove(videoId)?.cancel()
            metadataAttempted.remove(videoId)
            metadataFailed.remove(videoId)
            IosBackgroundDownloads.remove(videoId)
            songs.updateDownloadState(videoId, DownloadState.STATE_NOT_DOWNLOADED)
        }
    }

    override suspend fun releaseDownloads(videoIds: List<String>) = withContext(scope.coroutineContext) {
        val kept = songs.keptVideoIds()
        videoIds.filterNot { it in kept }.forEach { removeTrack(it) }
    }
    override fun removeAllDownloads() {
        scope.launch {
            stateLock.withLock {
                val ids = (requests.pendingIds() + IosBackgroundDownloads.activeIds() + IosOfflineStore.allIds()).toSet()
                deferredRequests.clear()
                requests.pendingIds().forEach(requests::cancel)
                resolution?.second?.cancel()
                publishWaiting()
                metadataJobs.values.forEach { it.cancel() }
                metadataJobs.clear()
                metadataAttempted.clear()
                metadataFailed.clear()
                ids.forEach(IosBackgroundDownloads::remove)
                songs.forgetAllDownloads()
            }
        }
    }
    override fun setPaused(paused: Boolean) {
        scope.launch {
            if (paused) IosBackgroundDownloads.setPaused(true)
            else recover(explicitResume = true, resumeTransfers = true)
        }
    }
    override fun resumeLeftovers() {
        scope.launch { recover(explicitResume = true, resumeTransfers = false) }
    }
}
