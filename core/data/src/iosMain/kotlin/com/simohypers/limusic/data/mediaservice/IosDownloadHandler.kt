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
        var leftovers = emptyList<SongEntity>()
        val ready = restoration.recover(
            inventory = {
                check(withTimeoutOrNull(30_000) { restoreInventory(); true } == true) { "Offline restoration timed out" }
            },
            reconcile = {
                leftovers = songs.getAllSongs(Int.MAX_VALUE).first().filter {
                    it.downloadState == DownloadState.STATE_PREPARING ||
                        it.downloadState == DownloadState.STATE_DOWNLOADING
                }
                reconcile()
            },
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
            reconcile() // Catch completions gated during the initial inventory.
            if (resumeTransfers) IosBackgroundDownloads.setPaused(false)
            val pending = deferredRequests.values.toList()
            deferredRequests.clear()
            downloadTracks((leftovers + pending).distinctBy { it.videoId })
        } catch (cancelled: CancellationException) {
            restoration.invalidate()
            throw cancelled
        } catch (_: Exception) { restoration.invalidate() }
    }
    private suspend fun reconcile() = stateLock.withLock {
        val completed = IosOfflineStore.completed()
        val missing = songs.downloadedVideoIds().first() - completed.toSet()
        songs.updateDownloadStates(missing.toList(), DownloadState.STATE_NOT_DOWNLOADED)
        val active = IosBackgroundDownloads.activeIds()
        songs.reconcileDownloads((active + requests.pendingIds()).distinct(), completed)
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
        if (!restoration.awaitReady()) {
            songs.filter { isSafeOfflineId(it.videoId) }.forEach { deferredRequests[it.videoId] = it }
            return@withContext emptyList() // Infrastructure failure is not a YouTube refusal.
        }
        // Failed restoration leaves the barrier closed; Resume retries in-memory requests too.
        val refused = mutableListOf<String>()
        this@IosDownloadHandler.songs.insertSongs(songs)
        for (song in songs.distinctBy { it.videoId }) {
            val id = song.videoId
            if (!isSafeOfflineId(id)) { refused += id; continue }
            val generation = requests.begin(id, IosBackgroundDownloads.activeIds(),
                IosOfflineStore.pathFor(id) != null) ?: continue
            this@IosDownloadHandler.songs.updateDownloadState(id, DownloadState.STATE_PREPARING)
            try {
                // The shared resolver honors downloadQuality and uses AAC renditions on iOS.
                val url = streams.getStream(settings, id, isDownloading = true, isVideo = false)
                    .filterNotNull().lastOrNull()
                val format = streams.getNewFormat(id).first()
                if (!requests.owns(id, generation)) continue
                require(url?.startsWith("https://") == true && format?.mimeType?.contains("mp4") == true)
                val bytes = requireNotNull(format?.contentLength).also { require(it > 0) }
                val wifiOnly = settings.downloadWifiOnly.first() == "TRUE"
                if (!restoration.awaitReady() || !requests.owns(id, generation)) continue
                IosBackgroundDownloads.enqueue(id, requireNotNull(url).substringBefore("&range="), bytes, wifiOnly)
                this@IosDownloadHandler.songs.updateDownloadState(id, DownloadState.STATE_DOWNLOADING)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (requests.owns(id, generation)) {
                    refused += id
                    IosBackgroundDownloads.recordFailure()
                    this@IosDownloadHandler.songs.updateDownloadState(id, DownloadState.STATE_NOT_DOWNLOADED)
                }
            } finally { requests.finish(id, generation) }
        }
        reconcile()
        refused
    }
    override fun removeDownload(videoId: String) {
        scope.launch {
            if (!isSafeOfflineId(videoId)) return@launch
            deferredRequests.remove(videoId)
            requests.cancel(videoId)
            metadataJobs.remove(videoId)?.cancel()
            metadataAttempted.remove(videoId)
            metadataFailed.remove(videoId)
            IosBackgroundDownloads.remove(videoId)
            songs.updateDownloadState(videoId, DownloadState.STATE_NOT_DOWNLOADED)
        }
    }
    override suspend fun releaseDownloads(videoIds: List<String>) {
        val kept = songs.keptVideoIds()
        videoIds.filterNot { it in kept }.forEach(::removeDownload)
    }
    override fun removeAllDownloads() {
        scope.launch {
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
