package com.simohypers.limusic.data.mediaservice

import com.simohypers.limusic.common.isSafeOfflineId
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
    private val wanted = mutableSetOf<String>()
    private val generations = mutableMapOf<String, Long>()
    private val stateLock = Mutex()
    private val metadataAttempted = mutableSetOf<String>()
    private val metadataJobs = mutableMapOf<String, Job>()
    override val queue = IosBackgroundDownloads.queue.asStateFlow()
    init {
        IosBackgroundDownloads.onChange = { scope.launch { reconcile() } }
        scope.launch { IosBackgroundDownloads.restore {
            scope.launch {
                val leftovers = songs.getAllSongs(Int.MAX_VALUE).first().filter {
                    it.downloadState == DownloadState.STATE_PREPARING ||
                        it.downloadState == DownloadState.STATE_DOWNLOADING
                }
                reconcile()
                downloadTracks(leftovers)
            }
        } }
    }
    private suspend fun reconcile() = stateLock.withLock {
        val completed = IosOfflineStore.completed()
        val missing = songs.downloadedVideoIds().first() - completed.toSet()
        songs.updateDownloadStates(missing.toList(), DownloadState.STATE_NOT_DOWNLOADED)
        val active = IosBackgroundDownloads.activeIds()
        songs.reconcileDownloads((active + wanted).distinct(), completed)
        songs.updateDownloadStates(active, DownloadState.STATE_DOWNLOADING)
        for (id in completed) if (metadataAttempted.add(id)) {
            metadataJobs[id] = scope.launch {
                val song = songs.getSongById(id).first() ?: return@launch
                // Existing Room lyrics cache retains timestamps/offsets and already excludes
                // downloaded songs from unpinned-cache cleanup. Respect provider settings.
                try {
                    withTimeoutOrNull(20_000) {
                        lyrics.getLyrics(id, song.title, song.artistName.orEmpty().joinToString(", "),
                            song.albumName, song.durationSeconds, LyricsSource.order(settings.lyricsProviders.first()))
                    }
                    withTimeoutOrNull(20_000) { retainOfflineArtwork(id, song.thumbnails) }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { /* Optional metadata never invalidates completed audio. */ }
            }
        }
    }
    override suspend fun downloadTracks(songs: List<SongEntity>): List<String> = withContext(scope.coroutineContext) {
        val refused = mutableListOf<String>()
        this@IosDownloadHandler.songs.insertSongs(songs)
        for (song in songs.distinctBy { it.videoId }) {
            val id = song.videoId
            if (!isSafeOfflineId(id)) { refused += id; continue }
            if (id in wanted || id in IosBackgroundDownloads.activeIds() || IosOfflineStore.pathFor(id) != null) continue
            wanted += id
            val generation = (generations[id] ?: 0L) + 1
            generations[id] = generation
            this@IosDownloadHandler.songs.updateDownloadState(id, DownloadState.STATE_PREPARING)
            try {
                // The shared resolver honors downloadQuality and uses AAC renditions on iOS.
                val url = streams.getStream(settings, id, isDownloading = true, isVideo = false)
                    .filterNotNull().lastOrNull()
                val format = streams.getNewFormat(id).first()
                if (id !in wanted || generations[id] != generation) continue
                require(url?.startsWith("https://") == true && format?.mimeType?.contains("mp4") == true)
                val bytes = requireNotNull(format?.contentLength).also { require(it > 0) }
                IosBackgroundDownloads.enqueue(id, requireNotNull(url).substringBefore("&range="), bytes,
                    settings.downloadWifiOnly.first() == "TRUE")
                this@IosDownloadHandler.songs.updateDownloadState(id, DownloadState.STATE_DOWNLOADING)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (generations[id] == generation) {
                    refused += id
                    IosBackgroundDownloads.recordFailure()
                    this@IosDownloadHandler.songs.updateDownloadState(id, DownloadState.STATE_NOT_DOWNLOADED)
                }
            } finally { if (generations[id] == generation) wanted -= id }
        }
        reconcile()
        refused
    }
    override fun removeDownload(videoId: String) {
        scope.launch {
            if (!isSafeOfflineId(videoId)) return@launch
            wanted -= videoId
            metadataJobs.remove(videoId)?.cancel()
            metadataAttempted.remove(videoId)
            generations[videoId] = (generations[videoId] ?: 0L) + 1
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
            val ids = (wanted + IosBackgroundDownloads.activeIds() + IosOfflineStore.allIds()).toSet()
            wanted.clear()
            metadataJobs.values.forEach { it.cancel() }
            metadataJobs.clear()
            metadataAttempted.clear()
            ids.forEach { generations[it] = (generations[it] ?: 0L) + 1 }
            ids.forEach(IosBackgroundDownloads::remove)
            songs.forgetAllDownloads()
        }
    }
    override fun setPaused(paused: Boolean) { scope.launch { IosBackgroundDownloads.setPaused(paused) } }
    override fun resumeLeftovers() { scope.launch { IosBackgroundDownloads.restore() } }
}
