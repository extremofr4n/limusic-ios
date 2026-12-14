@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.simohypers.limusic.data.mediaservice

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.IO
import okio.Path.Companion.toPath
import platform.Foundation.*
import kotlin.coroutines.resume

/** Optional public-thumbnail retention. No cookies/auth headers or translation requests. */
internal suspend fun retainOfflineArtwork(id: String, thumbnail: String?) {
    val remote = thumbnail?.let { NSURL.URLWithString(it) } ?: return
    val host = remote.host.orEmpty().lowercase()
    if (remote.scheme != "https" || remote.user != null || remote.password != null ||
        listOf("ytimg.com", "ggpht.com", "googleusercontent.com").none { host == it || host.endsWith(".$it") }
    ) return
    suspendCancellableCoroutine<Unit> { continuation ->
        val task = NSURLSession.sharedSession.downloadTaskWithURL(remote) { location, response, error ->
            if (continuation.isActive) {
                runCatching {
                    check(!NSThread.isMainThread)
                    val http = response as? NSHTTPURLResponse
                    require(error == null && http?.statusCode == 200L && http?.MIMEType?.startsWith("image/") == true)
                    val source = requireNotNull(location?.path).toPath()
                    IosOfflineStore.saveArtwork(id, requireNotNull(thumbnail), source)
                }
                continuation.resume(Unit)
            }
        }
        continuation.invokeOnCancellation { task.cancel() }
        task.resume()
    }
}

/** Image-pipeline suspension waits for the initial disk index without blocking UI composition. */
suspend fun retainedOfflineArtwork(url: String): String? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    IosOfflineStore.artworkPathFor(url)
}
