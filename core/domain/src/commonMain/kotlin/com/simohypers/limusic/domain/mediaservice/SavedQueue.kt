package com.simohypers.limusic.domain.mediaservice

import com.simohypers.limusic.domain.data.model.browse.album.Track
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class SavedQueue(
    val name: String,
    val tracks: List<Track>,
    val current: Int,
    val positionMs: Long,
    val repeatMode: Int,
    val shuffleOrder: List<Track>? = null,
    val dynamicShuffle: Boolean = false,
) {
    fun isValid(): Boolean = name.isNotBlank() && name.length <= 80 && current in tracks.indices &&
        tracks.size <= 2_000 && tracks.all { it.videoId.isNotBlank() } && positionMs >= 0 &&
        repeatMode in 0..2 && (shuffleOrder == null || shuffleOrder.size == tracks.size)
}

const val SAVED_QUEUES_KEY = "named_saved_queues_v1"
const val MAX_SAVED_QUEUES = 12

fun readSavedQueues(text: String?): List<SavedQueue> =
    if (text.isNullOrBlank() || text.length > 10_000_000) emptyList()
    else runCatching { Json.decodeFromString<List<SavedQueue>>(text) }.getOrNull().orEmpty()
        .filter(SavedQueue::isValid).take(MAX_SAVED_QUEUES)
