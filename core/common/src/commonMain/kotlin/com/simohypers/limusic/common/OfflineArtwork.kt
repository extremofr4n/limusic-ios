package com.simohypers.limusic.common

import kotlinx.coroutines.flow.MutableStateFlow

/** In-memory lookup for image loaders; rendering performs no file I/O. */
object OfflineArtwork {
    val paths = MutableStateFlow<Map<String, String>>(emptyMap())
}
