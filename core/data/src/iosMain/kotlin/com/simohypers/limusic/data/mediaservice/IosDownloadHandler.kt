package com.simohypers.limusic.data.mediaservice

import com.simohypers.limusic.common.isSafeOfflineId
import com.simohypers.limusic.common.OfflineRequestState
import com.simohypers.limusic.common.OfflineRestorationController
import com.simohypers.limusic.common.OfflineRestorePhase
import com.simohypers.limusic.domain.data.model.download.DownloadQueue
import com.simohypers.limusic.common.retryOfflineMetadata
import com.simohypers.limusic.domain.data.entities.DownloadState
import com.simohypers.limusic.domain.data.entities.SongEntity
import com.simohypers.limusic.domain.manager.DataStoreManager
import com.simohypers.limusic.domain.mediaservice.handler.DownloadHandler
import com.simohypers.limusic.domain.repository.SongRepository
import com.simohypers.limusic.domain.repository.LyricsCanvasRepository
import com.simohypers.limusic.domain.data.model.lyrics.LyricsSource
import com.simohypers.limusic.domain.repository.StreamRepository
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
    private val deferredRequests = mutableMapOf<String, SongEntity>()
    private val stateLock = Mutex()
    private val metadataAttempted = mutableSetOf<String>()
    private val metadataFailed = mutableSetOf<String>()
    private val metadataJobs = mutableMapOf<String, Job>()
    override val queue = combine(IosBackgroundDownloads.queue, restoration.state) { queue, phase ->
        queue.copy(restorationFailed = phase == OfflineRestorePhase.FAILED,
            paused = queue.paused || phase != OfflineRestorePhase.READY)
    }.stateIn(scope, SharingStarted.Eagerly, DownloadQueue(paused = true))
    init {
        IosBackgroundDownloads.onChange = {
            scope.launch { if (restoration.state.value == OfflineRestorePhase.READY) reconcile() }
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
            val claims = stateLock.withLock {
                if (restoration.state.value != OfflineRestorePhase.READY) return
                if (resumeTransfers) IosBackgroundDownloads.setPaused(false)
                val pending = songs.pendingOfflineDownloads() + deferredRequests.values
                admit(pending.filter { isSafeOfflineId(it.videoId) }).also { deferredRequests.clear() }
            }
            resolve(claims, mutableListOf())
        } catch (cancelled: CancellationException) {
            restoration.invalidate()
            throw cancelled
        } catch (_: Exception) { restoration.invalidate() }
    }
    private suspend fun reconcile(recoverInterrupted: Boolean = false) = stateLock.withLock {
        val completed = IosOfflineStore.completed()
        val missing = songs.downloadedVideoIds().first() - completed.toSet()
        songs.updateDownloadStates(missing.toList(), DownloadState.STATE_NOT_DOWNLOADED)
        val active = IosBackgroundDownloads.activeIds()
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
                        val order = LyricsSource.order(settings.lyricsProviders.first())
                        if (order.none { it.second }) true else withTimeoutOrNull(20_000) {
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
        val claims = stateLock.withLock {
            if (restoration.state.value != OfflineRestorePhase.READY) {
                // Persist user intent BEFORE the inventory barrier. A failed restoration or
                // process exit must not lose requests accepted by the existing collection UI.
                // This writes Room only: it never resolves streams or creates native transfers.
                val pending = valid.filter { IosOfflineStore.pathFor(it.videoId) == null }
                this@IosDownloadHandler.songs.queueOfflineDownloads(pending)
                pending.forEach { deferredRequests[it.videoId] = it }
                return@withContext invalid.map { it.videoId }
            }
            admit(valid)
        }
        val refused = invalid.mapTo(mutableListOf()) { it.videoId }
        resolve(claims, refused)
        refused
    }

    private suspend fun admit(batch: List<SongEntity>): Map<String, Long> {
        val byId = batch.associateBy { it.videoId }
        val active = IosBackgroundDownloads.activeIds().toSet()
        val completed = byId.keys.filterTo(mutableSetOf()) { IosOfflineStore.pathFor(it) != null }
        return requests.admitBatch(byId.keys.toList(), active, completed) { ids ->
            songs.queueOfflineDownloads(ids.map(byId::getValue))
        }
    }

    private suspend fun resolve(claims: Map<String, Long>, refused: MutableList<String>) {
        try {
            for ((id, generation) in claims) {
                if (!restoration.awaitReady()) break
                if (!requests.owns(id, generation)) continue
                resolveTrack(id, generation, refused)
            }
        } finally {
            // Unstarted claims remain durably queued if resolution is interrupted.
            withContext(NonCancellable) {
                stateLock.withLock {
                    claims.forEach { (id, generation) -> requests.finish(id, generation) }
                }
            }
        }
        reconcile()
    }

    private suspend fun resolveTrack(id: String, generation: Long, refused: MutableList<String>) {
        try {
            // The shared resolver honors downloadQuality and uses AAC renditions on iOS.
            val url = streams.getStream(settings, id, isDownloading = true, isVideo = false)
                .filterNotNull().lastOrNull()
            val format = streams.getNewFormat(id).first()
            require(url?.startsWith("https://") == true && format?.mimeType?.contains("mp4") == true)
            val bytes = requireNotNull(format?.contentLength).also { require(it > 0) }
            val wifiOnly = settings.downloadWifiOnly.first() == "TRUE"
            if (!restoration.awaitReady()) return
            stateLock.withLock {
                if (restoration.state.value != OfflineRestorePhase.READY || !requests.owns(id, generation)) return
                IosBackgroundDownloads.enqueue(id, requireNotNull(url).substringBefore("&range="), bytes, wifiOnly)
                songs.updateDownloadState(id, DownloadState.STATE_DOWNLOADING)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            stateLock.withLock {
                if (restoration.state.value == OfflineRestorePhase.READY && requests.owns(id, generation) &&
                    id !in IosBackgroundDownloads.activeIds() && IosOfflineStore.pathFor(id) == null
                ) {
                    refused += id
                    IosBackgroundDownloads.recordFailure()
                    songs.updateDownloadState(id, DownloadState.STATE_NOT_DOWNLOADED)
                }
            }
        }
    }
    override fun removeDownload(videoId: String) {
        scope.launch {
            if (!isSafeOfflineId(videoId)) return@launch
            stateLock.withLock {
                deferredRequests.remove(videoId)
                requests.cancel(videoId)
                metadataJobs.remove(videoId)?.cancel()
                metadataAttempted.remove(videoId)
                metadataFailed.remove(videoId)
                IosBackgroundDownloads.remove(videoId)
                songs.updateDownloadState(videoId, DownloadState.STATE_NOT_DOWNLOADED)
            }
        }
    }
    override suspend fun releaseDownloads(videoIds: List<String>) {
        val kept = songs.keptVideoIds()
        videoIds.filterNot { it in kept }.forEach(::removeDownload)
    }
    override fun removeAllDownloads() {
        scope.launch {
            stateLock.withLock {
                val ids = (requests.pendingIds() + IosBackgroundDownloads.activeIds() + IosOfflineStore.allIds()).toSet()
                deferredRequests.clear()
                requests.pendingIds().forEach(requests::cancel)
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
