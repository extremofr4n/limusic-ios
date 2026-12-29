@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.simohypers.limusic.data.mediaservice

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.AVFoundation.AVAssetResourceLoader
import platform.AVFoundation.AVAssetResourceLoaderDelegateProtocol
import platform.AVFoundation.AVAssetResourceLoadingRequest
import platform.Foundation.NSData
import platform.Foundation.create
import platform.darwin.NSObject

/**
 * Serves the HLS playlist bytes for AVFoundation's custom-scheme asset URL.
 *
 * AVFoundation only parses an HLS manifest when its URL carries the playlist extension and the
 * resource loader answers the content-information request with a playlist content type. The media
 * segments inside the manifest still point at the normal https googlevideo URL, so those requests
 * go straight to the network with the byte ranges listed in the playlist.
 */
internal class IosHlsPlaylistLoader(
    playlist: String,
) : NSObject(), AVAssetResourceLoaderDelegateProtocol {
    private val bytes: ByteArray = playlist.encodeToByteArray()

    @ObjCSignatureOverride
    override fun resourceLoader(
        resourceLoader: AVAssetResourceLoader,
        shouldWaitForLoadingOfRequestedResource: AVAssetResourceLoadingRequest,
    ): Boolean {
        val request = shouldWaitForLoadingOfRequestedResource
        request.contentInformationRequest?.let { info ->
            info.contentType = HLS_PLAYLIST_CONTENT_TYPE
            info.contentLength = bytes.size.toLong()
            info.byteRangeAccessSupported = true
        }
        request.dataRequest?.let { data ->
            val start = data.requestedOffset.coerceAtLeast(0L)
            val end =
                if (data.requestsAllDataToEndOfResource) {
                    bytes.size.toLong()
                } else {
                    val length = data.requestedLength.coerceAtLeast(0L)
                    minOf(bytes.size.toLong(), start + length)
                }
            if (start < end && start < bytes.size) {
                val from = start.toInt()
                val to = end.coerceAtMost(bytes.size.toLong()).toInt()
                val slice = if (from == 0 && to == bytes.size) bytes else bytes.copyOfRange(from, to)
                data.respondWithData(slice.toNSData())
            }
        }
        request.finishLoading()
        return true
    }

    private fun ByteArray.toNSData(): NSData =
        usePinned { pinned ->
            NSData.create(bytes = pinned.addressOf(0), length = size.toULong())
        }
}

private const val HLS_PLAYLIST_CONTENT_TYPE = "application/vnd.apple.mpegurl"
