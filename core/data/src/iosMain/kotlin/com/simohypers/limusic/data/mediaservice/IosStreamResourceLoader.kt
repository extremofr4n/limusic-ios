@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.simohypers.limusic.data.mediaservice

import com.simohypers.limusic.common.parseContentRange
import com.simohypers.limusic.logger.Logger
import com.simohypers.limusic.logger.logSummary
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readRemaining
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.io.readByteArray
import platform.AVFoundation.AVAssetResourceLoader
import platform.AVFoundation.AVAssetResourceLoaderDelegateProtocol
import platform.AVFoundation.AVAssetResourceLoadingRequest
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSLocalizedDescriptionKey
import platform.Foundation.NSURLErrorBadServerResponse
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.create
import platform.UniformTypeIdentifiers.UTType
import platform.darwin.NSObject

/**
 * Serves a long googlevideo track to AVFoundation through `AVAssetResourceLoader`.
 *
 * googlevideo throttles an open-ended GET (or an open-ended HTTP `Range`) on a long file to roughly
 * real time, which leaves a long DJ set's `AVPlayerItem` stuck at `Unknown` forever while a normal
 * four-minute song downloads without trouble. The download engine already avoids this by asking
 * for bounded 4 MiB ranges (see `IosDownloadHandler`); this loader makes AVPlayer do the same:
 * AVFoundation's byte requests are answered from bounded `Range` requests, forwarded as they
 * arrive, and each request's job is cancelled when AVFoundation cancels it (a seek, a new item).
 */
internal class IosStreamResourceLoader(
    private val url: String,
    private val totalLength: Long,
    private val mimeType: String?,
) : NSObject(), AVAssetResourceLoaderDelegateProtocol {
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val http = HttpClient(Darwin)
    private val jobs = mutableMapOf<AVAssetResourceLoadingRequest, Job>()

    @ObjCSignatureOverride
    override fun resourceLoader(
        resourceLoader: AVAssetResourceLoader,
        shouldWaitForLoadingOfRequestedResource: AVAssetResourceLoadingRequest,
    ): Boolean {
        val request = shouldWaitForLoadingOfRequestedResource
        request.dataRequest?.let { data ->
            Logger.d(
                "AvPlayer",
                "range request offset=${data.requestedOffset} length=${data.requestedLength} allToEnd=${data.requestsAllDataToEndOfResource}",
            )
        }
        val job = scope.launch { serve(request) }
        jobs[request] = job
        job.invokeOnCompletion { jobs.remove(request) }
        return true
    }

    @ObjCSignatureOverride
    override fun resourceLoader(
        resourceLoader: AVAssetResourceLoader,
        didCancelLoadingRequest: AVAssetResourceLoadingRequest,
    ) {
        jobs.remove(didCancelLoadingRequest)?.cancel()
    }

    fun close() {
        jobs.values.toList().forEach { it.cancel() }
        jobs.clear()
        http.close()
        scope.cancel()
    }

    private suspend fun serve(request: AVAssetResourceLoadingRequest) {
        try {
            request.contentInformationRequest?.let { info ->
                info.contentType = contentTypeFor(mimeType)
                info.contentLength = totalLength
                info.byteRangeAccessSupported = true
            }
            val data = request.dataRequest
            if (data != null) {
                val start = data.requestedOffset.coerceAtLeast(0L)
                val endExclusive =
                    if (data.requestsAllDataToEndOfResource) {
                        totalLength
                    } else {
                        minOf(totalLength, start + data.requestedLength)
                    }
                Logger.d("AvPlayer", "range serve $start..$endExclusive of ${totalLength}B")
                var position = start
                while (position < endExclusive) {
                    if (request.isCancelled()) return
                    val chunkEndExclusive = minOf(position + STREAM_CHUNK_BYTES, endExclusive)
                    fetchRange(position, chunkEndExclusive - 1L) { bytes ->
                        if (request.isCancelled()) throw CancellationException("stream request cancelled")
                        if (bytes.isNotEmpty()) data.respondWithData(bytes.toNSData())
                    }
                    position = chunkEndExclusive
                }
                Logger.d("AvPlayer", "range served $start..$endExclusive of ${totalLength}B")
            }
            if (!request.isCancelled()) request.finishLoading()
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            val summary = t.logSummary()
            Logger.w("AvPlayer", "stream range failed: $summary")
            if (!request.isCancelled()) {
                request.finishLoadingWithError(
                    NSError.errorWithDomain(
                        NSURLErrorDomain,
                        NSURLErrorBadServerResponse,
                        mapOf<Any?, Any?>(NSLocalizedDescriptionKey to summary),
                    ),
                )
            }
        }
    }

    private suspend fun fetchRange(
        first: Long,
        last: Long,
        onBytes: suspend (ByteArray) -> Unit,
    ) {
        http
            .prepareGet(url) {
                header(HttpHeaders.UserAgent, STREAM_USER_AGENT)
                header(HttpHeaders.Accept, "*/*")
                header(HEADER_RANGE, "bytes=$first-$last")
            }.execute { response ->
                val status = response.status.value
                val expected: Long =
                    when (status) {
                        206 -> {
                            val range =
                                parseContentRange(response.headers[HEADER_CONTENT_RANGE])
                                    ?: throw IllegalStateException("missing Content-Range")
                            if (range.first != first || range.last > last) {
                                throw IllegalStateException("unexpected range ${range.first}-${range.last} for $first-$last")
                            }
                            val rangeTotal = range.total
                            if (rangeTotal != null && rangeTotal != totalLength) {
                                throw IllegalStateException("length changed from $totalLength to $rangeTotal")
                            }
                            range.last - range.first + 1L
                        }
                        200 -> {
                            if (first != 0L) throw IllegalStateException("server ignored range at $first")
                            val declared = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
                            if (declared != null && declared != totalLength) {
                                throw IllegalStateException("length changed from $totalLength to $declared")
                            }
                            minOf(last + 1L, declared ?: (last + 1L))
                        }
                        else -> throw IllegalStateException("HTTP $status")
                    }
                var remaining = expected
                val channel = response.bodyAsChannel()
                while (remaining > 0L && !channel.isClosedForRead) {
                    val packet = channel.readRemaining(minOf(remaining, STREAM_BUFFER_BYTES))
                    while (!packet.exhausted() && remaining > 0L) {
                        val bytes = packet.readByteArray()
                        val take = minOf(bytes.size.toLong(), remaining).toInt()
                        val payload = if (take == bytes.size) bytes else bytes.copyOfRange(0, take)
                        remaining -= take
                        onBytes(payload)
                    }
                }
                if (remaining != 0L) throw IllegalStateException("range truncated: $remaining bytes missing")
            }
    }

    private fun contentTypeFor(type: String?): String =
        type?.let { UTType.typeWithMIMEType(it)?.identifier } ?: "public.mpeg-4-audio"

    private fun ByteArray.toNSData(): NSData =
        usePinned { pinned ->
            NSData.create(bytes = pinned.addressOf(0), length = size.toULong())
        }
}

// Top level: Kotlin/Native rejects fields in the companion of an Objective-C subclass.
private const val STREAM_BUFFER_BYTES = 64L * 1024L
private const val STREAM_CHUNK_BYTES = 4L * 1024L * 1024L
private const val HEADER_RANGE = "Range"
private const val HEADER_CONTENT_RANGE = "Content-Range"
internal const val STREAM_USER_AGENT =
    "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) " +
        "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"
