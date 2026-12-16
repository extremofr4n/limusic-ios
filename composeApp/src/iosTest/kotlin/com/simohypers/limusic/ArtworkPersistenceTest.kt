// SPDX-License-Identifier: GPL-3.0-only
package com.simohypers.limusic

import coil3.ImageLoader
import coil3.PlatformContext
import coil3.disk.DiskCache
import coil3.network.NetworkClient
import coil3.network.NetworkFetcher
import coil3.network.NetworkHeaders
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.network.NetworkResponseBody
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.simohypers.limusic.utils.NetworkFirstInterceptor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.Buffer
import okio.ByteString.Companion.decodeBase64
import okio.FileSystem
import okio.Path.Companion.toPath
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ArtworkPersistenceTest {
    @Test fun diskArtworkSurvivesAColdOfflineLoaderAndAChangedSignature() = runBlocking {
        val directory = NSTemporaryDirectory().toPath() / NSUUID().UUIDString
        val network = FixtureNetwork()
        val first = "https://i.ytimg.com/vi/fixture/small.png?expire=1&sig=old"
        val second = "https://i.ytimg.com/vi/fixture/small.png?expire=2&sig=new"
        try {
            withLoader(directory, network, { false }) { loader ->
                assertIs<SuccessResult>(loader.execute(request(first)))
                assertEquals(1, network.calls.value)
            }
            withLoader(directory, network, { false }) { loader ->
                assertIs<SuccessResult>(loader.execute(request(second)))
                assertEquals(1, network.calls.value, "A cache hit must stay entirely local")
            }
        } finally {
            FileSystem.SYSTEM.deleteRecursively(directory)
        }
    }

    @Test fun returningToForegroundCanLoadArtworkWhileItsRefreshIsStillBlocked() = runBlocking {
        val directory = NSTemporaryDirectory().toPath() / NSUUID().UUIDString
        val network = FixtureNetwork()
        val url = "https://i.ytimg.com/vi/fixture/small.png"
        try {
            withLoader(directory, network, { false }) { loader ->
                assertIs<SuccessResult>(loader.execute(request(url)))
            }
            network.blockRefresh = true
            withLoader(directory, network, { true }) { loader ->
                withTimeout(3_000) {
                    assertIs<SuccessResult>(loader.execute(request(url)))
                    network.refreshStarted.await()
                    assertIs<SuccessResult>(loader.execute(request(url)))
                    assertEquals(2, network.calls.value, "A second reader must not wait or start another request")
                }
            }
        } finally {
            FileSystem.SYSTEM.deleteRecursively(directory)
        }
    }

    private fun request(url: String) = ImageRequest.Builder(PlatformContext.INSTANCE).data(url).build()

    private suspend fun withLoader(directory: okio.Path, network: FixtureNetwork, mayRefresh: () -> Boolean, test: suspend (ImageLoader) -> Unit) {
        val cache = DiskCache.Builder().directory(directory).maxSizeBytes(1L shl 20).build()
        val refreshJob = Job()
        val refreshScope = CoroutineScope(refreshJob + Dispatchers.IO)
        lateinit var loader: ImageLoader
        loader = ImageLoader.Builder(PlatformContext.INSTANCE)
            .interceptorCoroutineContext(Dispatchers.IO)
            .diskCache(cache)
            .components {
                add(NetworkFirstInterceptor(mayRefresh = mayRefresh, cacheKey = ::publicArtworkCacheKey, refreshScope = refreshScope, imageLoader = { loader }))
                add(NetworkFetcher.Factory(networkClient = { ArtworkNetworkClient(network) }))
            }
            .build()
        try {
            test(loader)
        } finally {
            refreshJob.cancelAndJoin()
            loader.shutdown()
            cache.shutdown()
        }
    }

    private class FixtureNetwork : NetworkClient {
        val calls = MutableStateFlow(0)
        var blockRefresh = false
        val refreshStarted = CompletableDeferred<Unit>()
        override suspend fun <T> executeRequest(request: NetworkRequest, block: suspend (NetworkResponse) -> T): T {
            calls.value++
            if (blockRefresh) {
                refreshStarted.complete(Unit)
                // The test will shut down the loader, cancelling this request.
                kotlinx.coroutines.awaitCancellation()
            }
            val png = requireNotNull("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGOQmGAGAAGiAN+eFK5JAAAAAElFTkSuQmCC".decodeBase64())
            val headers = NetworkHeaders.Builder().apply { set("Content-Type", "image/png") }.build()
            return block(NetworkResponse(responseMillis = 1, headers = headers, body = NetworkResponseBody(Buffer().write(png))))
        }
    }
}
