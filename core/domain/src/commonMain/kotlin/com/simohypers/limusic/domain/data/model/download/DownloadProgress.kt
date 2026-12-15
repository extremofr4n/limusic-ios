package com.simohypers.limusic.domain.data.model.download

import com.simohypers.limusic.domain.data.entities.SongEntity

/** How many of a list's songs are on the phone, and how many are still queued or downloading. */
data class DownloadCount(
    val downloaded: Int = 0,
    val active: Int = 0,
)

/**
 * A playlist or album's download: [kept] once the user asked for it, and how far its [total] songs
 * got. [refused] counts the songs YouTube would not play, which no retry will fetch, and
 * [refusedSongs] is their stored rows, for saying which ones.
 */
data class CollectionDownload(
    val kept: Boolean = false,
    val total: Int = 0,
    val downloaded: Int = 0,
    val active: Int = 0,
    val refused: Int = 0,
    val refusedSongs: List<SongEntity> = emptyList(),
    val activeProgress: Float = 0f,
) {
    val progress: Float get() = ((downloaded + activeProgress) / (total - refused).coerceAtLeast(1)).coerceIn(0f, 1f)
}

/**
 * What the downloader is working through: [done] and [failed] since the queue last ran dry,
 * [remaining] still to go, and [progress] (0 to 1) through all of them, counting the bytes of the
 * songs in flight. [waitingForWifi] while Wi-Fi only holds it back on another network, [offline]
 * while there is no working network at all; [blocked] is what YouTube said when it pushed back on
 * the IP, which paused everything.
 */
data class DownloadQueue(
    val done: Int = 0,
    val failed: Int = 0,
    val remaining: Int = 0,
    val progress: Float = 0f,
    val paused: Boolean = false,
    val waitingForWifi: Boolean = false,
    val offline: Boolean = false,
    val blocked: String? = null,
    /** iOS restoration failed; Resume retries the closed barrier before starting transfers. */
    val restorationFailed: Boolean = false,
    val latestFailure: DownloadFailure? = null,
    val trackProgress: Map<String, Float> = emptyMap(),
)

enum class DownloadFailure { SOURCE, NETWORK, SERVER, STORAGE, INTEGRITY }
