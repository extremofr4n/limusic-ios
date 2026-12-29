package com.simohypers.limusic.data.repository

import com.simohypers.limusic.common.Connectivity
import com.simohypers.limusic.common.IOS_CELLULAR_QUALITY
import com.simohypers.limusic.common.ITAG
import com.simohypers.limusic.common.MERGING_DATA_TYPE
import com.simohypers.limusic.common.QUALITY
import com.simohypers.limusic.common.STREAM_QUALITY
import com.simohypers.limusic.common.VIDEO_QUALITY
import com.simohypers.limusic.common.offlineRequestUrl
import com.simohypers.limusic.common.offlineSignedLength
import com.simohypers.limusic.data.db.datasource.LocalDataSource
import com.simohypers.limusic.data.mapping.toTrack
import com.simohypers.limusic.data.player.playsWebmOpus
import com.simohypers.limusic.domain.data.entities.NewFormatEntity
import com.simohypers.limusic.domain.data.model.browse.album.Track
import com.simohypers.limusic.domain.data.player.HlsAudioFallbacks
import com.simohypers.limusic.domain.data.player.LiveStreamRegistry
import com.simohypers.limusic.domain.data.player.PlaybackRefusals
import com.simohypers.limusic.domain.data.player.UnreachableStreams
import com.simohypers.limusic.domain.data.player.progressiveAacEndHintMs
import com.simohypers.limusic.domain.extension.isBefore
import com.simohypers.limusic.domain.extension.now
import com.simohypers.limusic.domain.extension.plusSeconds
import com.simohypers.limusic.domain.manager.DataStoreManager
import com.simohypers.limusic.domain.repository.IosPlaybackSource
import com.simohypers.limusic.domain.repository.OfflineAudioSource
import com.simohypers.limusic.domain.repository.PlaybackPing
import com.simohypers.limusic.domain.repository.StreamRepository
import com.simohypers.limusic.domain.utils.Resource
import com.simohypers.limusic.kotlinytmusicscraper.PlayerRefusedException
import com.simohypers.limusic.kotlinytmusicscraper.isHlsAudioFallback
import com.simohypers.limusic.kotlinytmusicscraper.isRateLimit
import com.simohypers.limusic.kotlinytmusicscraper.YouTube
import com.simohypers.limusic.kotlinytmusicscraper.models.response.PlayerResponse
import com.simohypers.limusic.logger.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.IOException

internal class StreamRepositoryImpl(
    private val localDataSource: LocalDataSource,
    private val youTube: YouTube,
) : StreamRepository {
    override suspend fun insertNewFormat(newFormat: NewFormatEntity) =
        withContext(Dispatchers.IO) {
            localDataSource.insertNewFormat(newFormat)
        }

    override fun getNewFormat(videoId: String): Flow<NewFormatEntity?> = flow { emit(localDataSource.getNewFormat(videoId)) }.flowOn(Dispatchers.IO)

    override suspend fun getFormatFlow(videoId: String) = localDataSource.getNewFormatAsFlow(videoId)

    override fun getExtractSource(
        videoId: String,
        streamUrl: String?,
    ): String? = youTube.getExtractSource(videoId, streamUrl)

    override fun getStream(
        dataStoreManager: DataStoreManager,
        videoId: String,
        isDownloading: Boolean,
        isVideo: Boolean,
        muxed: Boolean,
    ): Flow<String?> = resolveStream(dataStoreManager, videoId, isDownloading, isVideo, muxed).map { it?.url }

    override suspend fun resolveOfflineAudio(settings: DataStoreManager, videoId: String): OfflineAudioSource? =
        resolveStream(settings, videoId, isDownloading = true, isVideo = false, muxed = false, offlineAudio = true)
            .first()?.let { OfflineAudioSource(it.url, it.bytes, it.itag) }

    override suspend fun resolveIosPlayback(settings: DataStoreManager, videoId: String, isVideo: Boolean): IosPlaybackSource? =
        resolveStream(settings, videoId, isDownloading = false, isVideo = isVideo, muxed = false)
            .first()?.let { it.playback ?: IosPlaybackSource(it.url, null, it.itag, null, null) }

    private class Resolution(val url: String, val itag: Int = 0, val bytes: Long? = null, val playback: IosPlaybackSource? = null)

    private fun resolveStream(
        dataStoreManager: DataStoreManager,
        videoId: String,
        isDownloading: Boolean,
        isVideo: Boolean,
        muxed: Boolean,
        offlineAudio: Boolean = false,
    ): Flow<Resolution?> =
        flow {
            val itag =
                if (isDownloading) {
                    QUALITY.itagOf(dataStoreManager.downloadQuality.first())
                } else {
                    val cellular = if (!playsWebmOpus && !isVideo && Connectivity.state.value.cellular) {
                        dataStoreManager.getString(IOS_CELLULAR_QUALITY).first()?.takeIf { it.isNotBlank() }
                    } else null
                    STREAM_QUALITY.itagOf(cellular ?: dataStoreManager.quality.first())
                }
            val videoItag =
                if (offlineAudio || !playsWebmOpus && !isVideo && !muxed) {
                    // iOS audio selects an AAC rendition. Avoid reading unused video settings.
                    ITAG.VIDEO_360P
                } else if (!muxed) {
                    VIDEO_QUALITY.itags.getOrNull(
                        VIDEO_QUALITY.items.indexOf(
                            if (isDownloading) {
                                dataStoreManager.videoDownloadQuality.first()
                            } else {
                                dataStoreManager.videoQuality.first()
                            },
                        ),
                    )
                        ?: ITAG.VIDEO_360P
                } else {
                    ITAG.MUXED_360P
                }
            youTube
                .player(
                    videoId,
                    noLogIn = muxed,
                    preferredAudioLanguage = dataStoreManager.preferredAudioLanguage.first(),
                    lowAudioQuality = !isDownloading && itag == ITAG.AUDIO_OPUS_LOW,
                )
                .onSuccess { data ->
                    PlaybackRefusals.answered(videoId)
                    UnreachableStreams.clear(videoId)
                    val response = data.second
                    val isLive = response.videoDetails?.isLive == true
                    LiveStreamRegistry.recordLiveStatus(videoId, isLive)
                    if (isLive) {
                        // A live broadcast plays from its HLS playlist alone, so none of the itag
                        // choice below applies. Nothing about it goes into the format table either:
                        // the playlist URL is good for a few hours and the broadcast may be over by
                        // the next run, so every play resolves it afresh — and the players learn
                        // that it is live from LiveStreamRegistry, recorded just above.
                        val liveHlsUrl = response.streamingData?.hlsManifestUrl
                        Logger.i("Stream", "$videoId: live stream, HLS URL ${if (liveHlsUrl == null) "missing" else "found"}")
                        emit(liveHlsUrl?.takeUnless { offlineAudio }?.let { Resolution(it) })
                        return@onSuccess
                    }
                    val hlsAudio = response.isHlsAudioFallback
                    HlsAudioFallbacks.record(videoId, hlsAudio)
                    if (hlsAudio) {
                        // Every file of this song is cut off before its end (#802); its audio plays
                        // from HLS segments. Not stored as a format: the progressive resolver would
                        // read the playlist as a file. A download or a video picture has no use for it.
                        val usable = !isDownloading && !isVideo && !muxed
                        Logger.i("Stream", "$videoId: files cut off, ${if (usable) "audio from the HLS fallback" else "HLS fallback not used for a download or video"}")
                        emit(response.streamingData?.hlsManifestUrl?.takeIf { usable }?.let { Resolution(it) })
                        return@onSuccess
                    }
                    Logger.d(
                        "Stream",
                        response.streamingData
                            ?.formats
                            ?.map { it.itag }
                            .toString() + " " +
                            response.streamingData
                                ?.adaptiveFormats
                                ?.map { it.itag }
                                .toString(),
                    )
                    val formatList = mutableListOf<PlayerResponse.StreamingData.Format>()
                    formatList.addAll(
                        response.streamingData?.formats?.filter { it.url.isNullOrEmpty().not() } ?: emptyList(),
                    )
                    formatList.addAll(
                        response.streamingData?.adaptiveFormats?.filter { it.url.isNullOrEmpty().not() }
                            ?: emptyList(),
                    )
                    val videoFormat =
                        formatList.find { it.itag == videoItag }
                            ?: formatList.find { it.itag == ITAG.VIDEO_720P }
                            ?: formatList.find { it.itag == ITAG.VIDEO_360P }
                            ?: formatList.find { !it.isAudio && it.url.isNullOrEmpty().not() }
                    // The chosen itag, then its 256 kbps twin, then the best audio this response
                    // has. "High" is a Premium rendition: without Premium neither 256 kbps itag is
                    // there, and the old fallback below could land on a video-only stream.
                    // AVPlayer has no WebM demuxer, so it is offered the AAC twins first: the
                    // Opus streams it cannot open must never win the lookup.
                    val chosenItags =
                        if (playsWebmOpus) {
                            listOfNotNull(itag, ITAG.highQualityTwinOf(itag))
                        } else {
                            listOfNotNull(
                                ITAG.aacTwinOf(itag),
                                ITAG.AUDIO_AAC_HIGH,
                                ITAG.AUDIO_AAC_MEDIUM,
                                ITAG.AUDIO_AAC_LOW,
                            ).distinct()
                        }
                    val playableAudio = formatList.filter { it.isAudio && it.url.isNullOrEmpty().not() }
                    val audioFormat =
                        chosenItags.firstNotNullOfOrNull { wanted -> playableAudio.find { it.itag == wanted } }
                            ?: if (playsWebmOpus) {
                                playableAudio.maxByOrNull { it.bitrate }
                            } else {
                                playableAudio
                                    .filter { it.mimeType.startsWith("audio/mp4") }
                                    .maxByOrNull { it.bitrate }
                            }
                    if (offlineAudio) {
                        val audio = audioFormat?.takeIf { it.mimeType.substringBefore(';').trim() == "audio/mp4" }
                        val url = audio?.url?.takeIf { it.startsWith("https://") && !youTube.isManifestUrl(it) }
                        if (audio != null && url != null) {
                            val fullUrl = offlineRequestUrl(url)
                            val requestUrl = data.first?.let { fullUrl + (if ('?' in fullUrl) "&" else "?") + "cpn=$it" } ?: fullUrl
                            val bytes = audio.contentLength?.takeIf { it > 0 } ?: offlineSignedLength(fullUrl)
                            Logger.i("Offline", "rendition_selected id=$videoId itag=${audio.itag} size_known=${bytes != null}")
                            emit(Resolution(requestUrl, audio.itag, bytes))
                        } else emit(null)
                        return@onSuccess
                    }
                    var format =
                        if (isVideo) {
                            videoFormat
                        } else {
                            audioFormat
                        }
                    if (format == null) {
                        format = formatList.lastOrNull { it.url.isNullOrEmpty().not() }
                    }
                    if (muxed) {
                        format = formatList
                            .filter {
                                val url = it.url
                                url != null && youTube.isManifestUrl(url)
                            }.maxByOrNull { it.width ?: 0 } ?: formatList.find { it.itag == videoItag }
                    }
                    // One line per resolved stream and never the URL: a googlevideo URL carries the
                    // listener's IP address.
                    Logger.i(
                        "Stream",
                        "$videoId: ${if (isDownloading) "for download, " else ""}${data.third}, itag ${format?.itag} ${format?.mimeType?.substringBefore(';')}" +
                            (if (muxed) ", HLS" else "") +
                            ", expires in ${response.streamingData?.expiresInSeconds}s",
                    )
                    val catalogSeconds = response.videoDetails?.lengthSeconds?.toIntOrNull()?.takeIf { it > 0 }
                    val isProgressiveAac = !isVideo && !muxed && format?.isAudio == true &&
                        format.mimeType.substringBefore(';').trim() == "audio/mp4" &&
                        format.url?.let { !youTube.isManifestUrl(it) } == true
                    val extractorMs = format?.approxDurationMs?.toLongOrNull()?.takeIf { it > 0L }
                    val aacEnd = if (isProgressiveAac) {
                        progressiveAacEndHintMs(catalogSeconds, extractorMs)
                    } else null
                    val resolvedAt = now()
                    val expiresAt = response.streamingData?.expiresInSeconds?.toLong()?.takeIf { it > 0L }
                        ?.let { resolvedAt.plusSeconds(it) }
                    val loudnessDb = response.playerConfig?.audioConfig?.loudnessDb?.toFloat()
                    insertNewFormat(
                        NewFormatEntity(
                            videoId = if (VIDEO_QUALITY.itags.contains(format?.itag)) "${MERGING_DATA_TYPE.VIDEO}$videoId" else videoId,
                            itag = format?.itag ?: itag,
                            mimeType =
                                Regex("""([^;]+);\s*codecs=["']([^"']+)["']""")
                                    .find(
                                        format?.mimeType ?: "",
                                    )?.groupValues
                                    ?.getOrNull(1) ?: format?.mimeType ?: "",
                            codecs =
                                Regex("""([^;]+);\s*codecs=["']([^"']+)["']""")
                                    .find(
                                        format?.mimeType ?: "",
                                    )?.groupValues
                                    ?.getOrNull(2) ?: format?.mimeType ?: "",
                            bitrate = format?.bitrate,
                            sampleRate = format?.audioSampleRate,
                            contentLength = format?.contentLength,
                            loudnessDb = loudnessDb,
                            // Preserve the Android catalog value. For iOS cache misses in the catalog,
                            // round the rendition end up so a serialized row never trims the last sample.
                            lengthSeconds = if (!playsWebmOpus && aacEnd != null) {
                                ((aacEnd - 1) / 1000 + 1).takeIf { it <= Int.MAX_VALUE }?.toInt()
                            } else catalogSeconds,
                            playbackTrackingVideostatsPlaybackUrl =
                                response.playbackTracking?.videostatsPlaybackUrl?.baseUrl?.replace(
                                    "https://s.youtube.com",
                                    "https://music.youtube.com",
                                ),
                            playbackTrackingAtrUrl =
                                response.playbackTracking?.atrUrl?.baseUrl?.replace(
                                    "https://s.youtube.com",
                                    "https://music.youtube.com",
                                ),
                            playbackTrackingVideostatsWatchtimeUrl =
                                response.playbackTracking?.videostatsWatchtimeUrl?.baseUrl?.replace(
                                    "https://s.youtube.com",
                                    "https://music.youtube.com",
                                ),
                            cpn = data.first,
                            expiredTime = expiresAt ?: resolvedAt,
                            audioUrl = if (muxed) response.streamingData?.hlsManifestUrl else format?.url,
                            videoUrl = if (muxed) response.streamingData?.hlsManifestUrl else videoFormat?.url,
                        ),
                    )
                    val resolvedUrl = when {
                        muxed -> response.streamingData?.hlsManifestUrl
                        else -> format?.url?.let { url ->
                            val withCpn = data.first?.let { "$url&cpn=$it" } ?: url
                            if (youTube.isManifestUrl(url)) withCpn
                            else withCpn + "&range=0-${format.contentLength ?: 10000000}"
                        }
                    }
                    emit(resolvedUrl?.let { url ->
                        Resolution(url, playback = IosPlaybackSource(
                            url, aacEnd, format?.itag ?: 0, expiresAt, loudnessDb, extractorMs, catalogSeconds,
                            contentLength = format?.contentLength, mimeType = format?.mimeType,
                        ))
                    })
                }.onFailure {
                    // A skip cancelled the resolution: not an error, and nothing more to emit.
                    if (it is CancellationException) return@onFailure
                    // Nothing came back (DNS, a dead socket, a timeout): the network's fault, not the song's.
                    if (it is IOException) UnreachableStreams.mark(videoId) else UnreachableStreams.clear(videoId)
                    if (it is PlayerRefusedException) {
                        PlaybackRefusals.record(videoId, it.reason ?: it.status)
                        if (it.isBotCheck) PlaybackRefusals.block(it.reason ?: it.status)
                    } else {
                        if (it.isRateLimit) PlaybackRefusals.block(PlaybackRefusals.RATE_LIMITED)
                        if (!offlineAudio) Logger.w("StreamRepositoryImpl", "getStream: $it")
                    }
                    if (!offlineAudio) Logger.e("Stream", "Error for $videoId: $it")
                    else Logger.w("Offline", "extraction_failed id=$videoId network=${it is IOException} refused=${it is PlayerRefusedException}")
                    emit(null)
                }
        }.flowOn(Dispatchers.IO)

    override fun initPlayback(
        playback: String,
        cpn: String,
        playlistId: String?,
        params: Map<String, String>?,
    ): Flow<Int> =
        flow {
            youTube
                .initPlayback(playback, cpn, playlistId, params)
                .onSuccess { emit(it) }
                .onFailure {
                    Logger.e("InitPlayback", "Error: ${it.message}")
                    emit(0)
                }
        }.flowOn(Dispatchers.IO)


    override suspend fun takePlaybackPing(videoId: String): PlaybackPing? =
        withContext(Dispatchers.IO) {
            // A stream being resolved writes its block in a moment; audio from the cache or a
            // download writes none, and a row an earlier play spent stays spent.
            val row =
                withTimeoutOrNull(PING_ROW_WAIT_MS) {
                    localDataSource.getNewFormatAsFlow(videoId).filterNotNull().first {
                        it.playbackTrackingVideostatsPlaybackUrl != null && it.cpn != null && !it.expiredTime.isBefore(now())
                    }
                }
            if (row != null) {
                localDataSource.updateNewFormat(row.copy(playbackTrackingVideostatsPlaybackUrl = null, playbackTrackingVideostatsWatchtimeUrl = null))
                return@withContext PlaybackPing(row.playbackTrackingVideostatsPlaybackUrl!!, row.playbackTrackingVideostatsWatchtimeUrl, row.cpn!!)
            }
            if (PlaybackRefusals.blocked.value != null) return@withContext null
            val (cpn, tracking) =
                youTube.playbackTracking(videoId).getOrElse {
                    Logger.e("InitPlayback", "Fresh tracking failed: ${it.message}")
                    return@withContext null
                }
            val url = tracking?.videostatsPlaybackUrl?.baseUrl?.onMusicHost() ?: return@withContext null
            PlaybackPing(url, tracking.videostatsWatchtimeUrl?.baseUrl?.onMusicHost(), cpn)
        }

    override fun getFullMetadata(videoId: String): Flow<Resource<Track>> =
        flow {
            Logger.d("getFullMetadata", "videoId: $videoId")
            youTube
                .getFullMetadata(videoId)
                .onSuccess {
                    emit(Resource.Success(it.toTrack()))
                }.onFailure {
                    Logger.e("getFullMetadata", "Error: ${it.message}")
                    emit(Resource.Error(it.message ?: "Unknown error"))
                }
        }.flowOn(Dispatchers.IO)

    override fun is403Url(url: String) = flow { emit(youTube.is403Url(url)) }.flowOn(Dispatchers.IO)

    override suspend fun invalidateFormat(videoId: String) {
        // Every caller is a stream that just failed: the player's retry, or the cast receiver's.
        youTube.markStreamFailed(videoId.removePrefix(MERGING_DATA_TYPE.VIDEO))
        expireCachedFormat(videoId)
    }

    override suspend fun expireFormat(videoId: String) {
        // The URL is stale or wrong, but the client that served it is not on trial.
        expireCachedFormat(videoId)
    }

    private suspend fun expireCachedFormat(videoId: String) {
        withContext(Dispatchers.IO) {
            localDataSource.getNewFormat(videoId)?.let { format ->
                Logger.d("Stream", "Invalidating cached format for $videoId")
                localDataSource.updateNewFormat(
                    format.copy(expiredTime = now().plusSeconds(-1)),
                )
            }
        }
    }
}

private fun String.onMusicHost() = replace("https://s.youtube.com", "https://music.youtube.com")

/** How long a play waits for its stream's resolve to write a tracking block before fetching one. */
private const val PING_ROW_WAIT_MS = 10_000L
