package com.simohypers.limusic.data.repository

import com.simohypers.limusic.common.Config.DOWNLOAD_CACHE
import com.simohypers.limusic.data.mediaservice.IosOfflineStore
import com.simohypers.limusic.domain.mediaservice.handler.DownloadHandler
import com.simohypers.limusic.domain.repository.CacheRepository
import kotlinx.coroutines.*

/** Reports retained audio only; AVPlayer streaming buffers are not a persistent cache. */
internal class IosCacheRepository(private val downloads: DownloadHandler) : CacheRepository {
    override suspend fun getCacheSize(cacheName: String): Long =
        withContext(Dispatchers.IO) { if (cacheName == DOWNLOAD_CACHE) IosOfflineStore.size() else 0L }
    override fun clearCache(cacheName: String) {
        if (cacheName == DOWNLOAD_CACHE) downloads.removeAllDownloads()
    }
    override suspend fun getAllCacheKeys(cacheName: String): List<String> =
        withContext(Dispatchers.IO) { if (cacheName == DOWNLOAD_CACHE) IosOfflineStore.completed() else emptyList() }
}
