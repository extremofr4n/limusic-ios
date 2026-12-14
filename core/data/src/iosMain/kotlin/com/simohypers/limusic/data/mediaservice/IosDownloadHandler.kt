package com.simohypers.limusic.data.mediaservice

import com.simohypers.limusic.common.isSafeOfflineId
import com.simohypers.limusic.common.OfflineRequestState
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
    private val restored = CompletableDeferred<Unit>()
    private val stateLock = Mutex()
    private val metadataAttempted = mutableSetOf<String>()
    private val metadataFailed = mutableSetOf<String>()
    private val metadataJobs = mutableMapOf<String, Job>()
    override val queue = IosBackgroundDownloads.queue.asStateFlow()
    init {
        IosBackgroundDownloads.onChange = {
            scope.launch { if (restored.isCompleted && !restored.isCancelled) reconcile() }
        }
        scope.launch { IosBackgroundDownloads.restore {
            scope.launch {
                try {
                val leftovers = songs.getAllSongs(Int.MAX_VALUE).first().filter {
                    it.downloadState == DownloadState.STATE_PREPARING ||
                        it.downloadState == DownloadState.STATE_DOWNLOADING
                }
                reconcile()
                requests.restorationFinished()
                restored.complete(Unit)
                // Catch completion events that arrived while initial reconciliation was gated.
                reconcile()
                downloadTracks(leftovers)
                } catch (error: Exception) {
                    restored.completeExceptionally(error)
                    throw error
                }
            }
        } }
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
        restored.await() // No public request may race the first URLSession task inventory.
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
                IosBackgroundDownloads.enqueue(id, requireNotNull(url).substringBefore("&range="), bytes,
                    settings.downloadWifiOnly.first() == "TRUE")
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
            requests.pendingIds().forEach(requests::cancel)
            metadataJobs.values.forEach { it.cancel() }
            metadataJobs.clear()
            metadataAttempted.clear()
            metadataFailed.clear()
            ids.forEach(IosBackgroundDownloads::remove)
            songs.forgetAllDownloads()
        }
    }
    override fun setPaused(paused: Boolean) { scope.launch { IosBackgroundDownloads.setPaused(paused) } }
    override fun resumeLeftovers() {
        scope.launch {
            // Explicit foreground Resume starts one new bounded cycle for exhausted metadata.
            metadataAttempted.removeAll(metadataFailed)
            metadataFailed.clear()
            IosBackgroundDownloads.restore()
        }
    }
}
