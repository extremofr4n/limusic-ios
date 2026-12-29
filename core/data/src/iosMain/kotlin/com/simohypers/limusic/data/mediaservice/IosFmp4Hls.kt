package com.simohypers.limusic.data.mediaservice

import com.simohypers.limusic.common.Fmp4HlsResult
import com.simohypers.limusic.common.buildFmp4HlsPlaylist
import com.simohypers.limusic.common.parseContentRange
import com.simohypers.limusic.common.withoutRangeParam
import com.simohypers.limusic.logger.Logger
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.io.readByteArray

/**
 * Prepares the HLS byte-range playlist for a long progressive fMP4 stream.
 *
 * Only the file's header (ftyp, moov and sidx) is fetched, with the same bounded `Range` request
 * the download engine uses; the playlist then points AVFoundation straight at the signed media
 * URL with exact `EXT-X-BYTERANGE` segments. AVFoundation fetches just the init segment and the
 * fragments around the playhead instead of scanning the entire file before READY.
 *
 * Returns null on any failure (network, unexpected layout) so the player can fall back to
 * [IosStreamResourceLoader], which already streams the same URL in bounded ranges.
 */
internal object IosFmp4Hls {
    private const val INITIAL_HEADER_BYTES = 64L * 1024L
    private const val MAX_HEADER_BYTES = 1024L * 1024L
    private const val READ_BUFFER_BYTES = 64L * 1024L
    private const val HLS_HEADER_RANGE = "Range"
    private const val HLS_HEADER_CONTENT_RANGE = "Content-Range"

    suspend fun preparePlaylist(url: String, totalLength: Long): String? {
        if (totalLength <= 0L) return null
        val mediaUrl = withoutRangeParam(url)
        if (mediaUrl.any { it == '"' || it == '\n' || it == '\r' }) return null

        val http = HttpClient(Darwin)
        try {
            var wanted = minOf(totalLength, INITIAL_HEADER_BYTES)
            val max = minOf(totalLength, MAX_HEADER_BYTES)
            while (wanted > 0L) {
                val header = fetchHeader(http, mediaUrl, wanted, totalLength) ?: return null
                when (val result = buildFmp4HlsPlaylist(header, totalLength, mediaUrl)) {
                    is Fmp4HlsResult.Playlist -> {
                        Logger.i(
                            "AvPlayer",
                            "fMP4 HLS playlist: ${result.segmentCount} segments, init=${result.initBytes}B, total=${totalLength}B",
                        )
                        return result.playlist
                    }

                    is Fmp4HlsResult.NeedMore -> {
                        val available = header.size.toLong()
                        if (result.bytesRequired <= available || wanted >= max) return null
                        wanted = minOf(max, maxOf(result.bytesRequired, maxOf(wanted * 2L, available * 2L)))
                    }

                    Fmp4HlsResult.Invalid -> return null
                }
            }
            return null
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            // Never log the exception text: a failed Ktor request can include the signed URL.
            Logger.w("AvPlayer", "fMP4 HLS header fetch failed, falling back to range loader")
            return null
        } finally {
            http.close()
        }
    }

    private suspend fun fetchHeader(
        http: HttpClient,
        url: String,
        wanted: Long,
        totalLength: Long,
    ): ByteArray? {
        val last = wanted - 1L
        var result: ByteArray? = null
        http
            .prepareGet(url) {
                header(HttpHeaders.UserAgent, STREAM_USER_AGENT)
                header(HttpHeaders.Accept, "*/*")
                header(HLS_HEADER_RANGE, "bytes=0-$last")
            }.execute { response ->
                val status = response.status.value
                val expected: Long =
                    when (status) {
                        206 -> {
                            val range =
                                parseContentRange(response.headers[HLS_HEADER_CONTENT_RANGE])
                                    ?: throw IllegalStateException("missing header Content-Range")
                            if (range.first != 0L) throw IllegalStateException("header did not start at 0")
                            if (range.last > last) throw IllegalStateException("header range exceeded request")
                            if (range.total != null && range.total != totalLength) {
                                throw IllegalStateException("length changed")
                            }
                            range.last + 1L
                        }

                        200 -> {
                            val declared = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
                            if (declared != null && declared != totalLength) {
                                throw IllegalStateException("length changed")
                            }
                            wanted
                        }

                        else -> throw IllegalStateException("header HTTP $status")
                    }
                if (expected <= 0L || expected > MAX_HEADER_BYTES) {
                    throw IllegalStateException("header out of bounds")
                }
                val out = ByteArray(expected.toInt())
                var filled = 0
                val channel = response.bodyAsChannel()
                while (filled < out.size && !channel.isClosedForRead) {
                    val packet = channel.readRemaining(minOf((out.size - filled).toLong(), READ_BUFFER_BYTES))
                    while (!packet.exhausted() && filled < out.size) {
                        val bytes = packet.readByteArray()
                        val take = minOf(bytes.size, out.size - filled)
                        bytes.copyInto(out, filled, 0, take)
                        filled += take
                    }
                }
                if (filled != out.size) throw IllegalStateException("header truncated")
                result = out
            }
        return result
    }
}
