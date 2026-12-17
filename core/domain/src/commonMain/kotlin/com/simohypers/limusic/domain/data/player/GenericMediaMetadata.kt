package com.simohypers.limusic.domain.data.player

/**
 * Generic media metadata wrapper
 */
data class GenericMediaMetadata(
    val title: String? = null,
    val artist: String? = null,
    val albumTitle: String? = null,
    val artworkUri: String? = null,
    val description: String? = null,
    val catalogDurationSeconds: Int? = null,
) {
    companion object {
        val EMPTY = GenericMediaMetadata()
    }
}