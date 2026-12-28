package com.simohypers.limusic.data.repository

import com.simohypers.limusic.data.db.datasource.LocalDataSource
import com.simohypers.limusic.data.extension.getFullDataFromDB
import com.simohypers.limusic.data.mapping.toListTrack
import com.simohypers.limusic.data.mapping.toTrack
import com.simohypers.limusic.data.mapping.toYouTubeWatchEndpoint
import com.simohypers.limusic.data.parser.parseLibraryPlaylist
import com.simohypers.limusic.data.parser.parseNextLibraryPlaylist
import com.simohypers.limusic.data.parser.parsePlaylistData
import com.simohypers.limusic.domain.data.entities.ArtistEntity
import com.simohypers.limusic.domain.data.entities.PlaylistEntity
import com.simohypers.limusic.domain.data.entities.SetVideoIdEntity
import com.simohypers.limusic.domain.data.entities.SongEntity
import com.simohypers.limusic.domain.data.entities.YourYouTubePlaylistList
import com.simohypers.limusic.domain.data.model.browse.album.Track
import com.simohypers.limusic.domain.data.model.browse.playlist.Author
import com.simohypers.limusic.domain.data.model.browse.playlist.PlaylistBrowse
import com.simohypers.limusic.domain.data.model.searchResult.playlists.PlaylistsResult
import com.simohypers.limusic.domain.data.model.searchResult.songs.Thumbnail
import com.simohypers.limusic.domain.data.type.PlaylistType
import com.simohypers.limusic.domain.extension.now
import com.simohypers.limusic.domain.manager.DataStoreManager
import com.simohypers.limusic.domain.repository.PlaylistRepository
import com.simohypers.limusic.domain.utils.PlaylistSort
import com.simohypers.limusic.domain.utils.Resource
import com.simohypers.limusic.domain.utils.isRadioMix
import com.simohypers.limusic.domain.utils.toTrack
import com.simohypers.limusic.kotlinytmusicscraper.YouTube
import com.simohypers.limusic.kotlinytmusicscraper.models.MusicShelfRenderer
import com.simohypers.limusic.kotlinytmusicscraper.models.SongItem
import com.simohypers.limusic.kotlinytmusicscraper.models.savedToLibrary
import com.simohypers.limusic.kotlinytmusicscraper.models.WatchEndpoint
import com.simohypers.limusic.kotlinytmusicscraper.pages.NextPage
import com.simohypers.limusic.kotlinytmusicscraper.parser.CollaborationRefusedException
import com.simohypers.limusic.kotlinytmusicscraper.parser.getPlaylistContinuation
import com.simohypers.limusic.kotlinytmusicscraper.parser.getPlaylistRadioEndpoint
import com.simohypers.limusic.kotlinytmusicscraper.parser.getPlaylistShuffleEndpoint
import com.simohypers.limusic.kotlinytmusicscraper.parser.params
import com.simohypers.limusic.kotlinytmusicscraper.parser.playlistSortMenu
import com.simohypers.limusic.logger.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDateTime

internal class PlaylistRepositoryImpl(
    private val dataStoreManager: DataStoreManager,
    private val localDataSource: LocalDataSource,
    private val youTube: YouTube,
    private val librarySync: LibrarySync,
) : PlaylistRepository {
    // YouTube's header only calls a playlist collaborative once someone has joined it (and can
    // omit the editable header on owned collaborative playlists), so the phone marks the ones it
    // opened. Only the collaboration, privacy and delete paths write the mark; a load only reads it.
    private fun collabKey(bareId: String) = "playlist_collab_$bareId"

    private suspend fun readCollabMarker(bareId: String): Boolean =
        dataStoreManager.getString(collabKey(bareId)).firstOrNull() == "1"

    private suspend fun writeCollabMarker(
        bareId: String,
        enabled: Boolean,
    ) = dataStoreManager.putString(collabKey(bareId), if (enabled) "1" else "")

    override fun getAllPlaylists(limit: Int): Flow<List<PlaylistEntity>> =
        flow {
            emit(localDataSource.getAllPlaylists(limit))
        }.flowOn(Dispatchers.IO)

    override fun getPlaylist(id: String): Flow<PlaylistEntity?> =
        flow {
            emit(localDataSource.getPlaylist(id))
        }.flowOn(Dispatchers.IO)

    override fun getLikedPlaylists(): Flow<List<PlaylistEntity>> =
        flow {
            emit(
                getFullDataFromDB { limit, offset ->
                    localDataSource.getLikedPlaylists(limit, offset)
                },
            )
        }.flowOn(Dispatchers.IO)

    override suspend fun insertPlaylist(playlistEntity: PlaylistEntity) =
        withContext(Dispatchers.IO) { localDataSource.insertPlaylist(playlistEntity) }

    override suspend fun insertAndReplacePlaylist(playlistEntity: PlaylistEntity) =
        withContext(Dispatchers.IO) {
            val oldPlaylist = getPlaylist(playlistEntity.id).firstOrNull()
            if (oldPlaylist != null) {
                localDataSource.insertAndReplacePlaylist(
                    playlistEntity.copy(
                        downloadState = oldPlaylist.downloadState,
                        liked = oldPlaylist.liked,
                    ),
                )
            } else {
                localDataSource.insertAndReplacePlaylist(playlistEntity)
            }
        }

    override suspend fun insertRadioPlaylist(playlistEntity: PlaylistEntity) =
        withContext(Dispatchers.IO) { localDataSource.insertRadioPlaylist(playlistEntity) }

    override suspend fun updatePlaylistLiked(
        playlistId: String,
        likeStatus: Int,
    ): Boolean =
        withContext(Dispatchers.Main) {
            val playlist = localDataSource.getPlaylist(playlistId)
            localDataSource.updatePlaylistLiked(likeStatus, playlistId)
            val key = LibrarySync.playlist(playlistId)
            if (!librarySync.loggedIn()) {
                librarySync.mark(key, likeStatus == 1)
                return@withContext true
            }
            val written = withContext(Dispatchers.IO) { youTube.likePlaylist(playlistId, likeStatus == 1) }
            if (written.isFailure) {
                Logger.w("PlaylistRepositoryImpl", "Playlist save on YouTube failed: ${written.exceptionOrNull()?.message}")
                localDataSource.updatePlaylistLiked(if (playlist?.liked == true) 1 else 0, playlistId)
                return@withContext false
            }
            librarySync.mark(key, false)
            true
        }

    override suspend fun mirrorPlaylistSaved(
        playlistId: String,
        saved: Boolean,
    ) = withContext(Dispatchers.Main) {
        if (!librarySync.loggedIn() || librarySync.isUnsynced(LibrarySync.playlist(playlistId))) return@withContext
        val playlist = localDataSource.getPlaylist(playlistId) ?: return@withContext
        if (playlist.liked != saved) localDataSource.updatePlaylistLiked(if (saved) 1 else 0, playlistId)
    }

    override suspend fun updatePlaylistInLibrary(
        inLibrary: LocalDateTime,
        playlistId: String,
    ) = withContext(Dispatchers.Main) {
        localDataSource.updatePlaylistInLibrary(
            inLibrary,
            playlistId,
        )
    }

    override suspend fun updatePlaylistDownloadState(
        playlistId: String,
        downloadState: Int,
    ) = withContext(Dispatchers.Main) {
        localDataSource.updatePlaylistDownloadState(
            downloadState,
            playlistId,
        )
    }

    override suspend fun refreshPlaylistInfo(browse: PlaylistBrowse) =
        withContext(Dispatchers.IO) {
            localDataSource.updatePlaylistInfo(
                browse.id,
                browse.title,
                browse.author.name,
                browse.description ?: "",
                browse.thumbnails.lastOrNull()?.url,
            )
        }

    override fun getAllDownloadedPlaylist(): Flow<List<PlaylistType>> =
        flow { emit(localDataSource.getAllDownloadedPlaylist()) }.flowOn(Dispatchers.IO)

    private suspend fun insertSetVideoId(setVideoId: SetVideoIdEntity) = withContext(Dispatchers.IO) { localDataSource.insertSetVideoId(setVideoId) }

    override fun getRadio(
        radioId: String,
        defaultDescription: String,
        radioString: String,
        viewString: String,
        originalTrack: SongEntity?,
        artist: ArtistEntity?,
    ): Flow<Resource<Pair<PlaylistBrowse, String?>>> =
        if (radioId.isRadioMix()) {
            getRDATRadioData(radioId, viewString)
        } else {
            flow {
                runCatching {
                    youTube
                        .next(endpoint = WatchEndpoint(playlistId = radioId))
                        .onSuccess { next ->
                            Logger.d("Radio", "Title: ${next.title}")
                            val data: ArrayList<SongItem> = arrayListOf()
                            data.addAll(next.items)
                            var continuation = next.continuation
                            Logger.d("Radio", "data: ${data.size}")
                            var count = 0
                            while (continuation != null && count < 3) {
                                youTube
                                    .next(
                                        endpoint = WatchEndpoint(playlistId = radioId),
                                        continuation = continuation,
                                    ).onSuccess { nextContinue ->
                                        data.addAll(nextContinue.items)
                                        continuation = nextContinue.continuation
                                        if (data.size >= 50) {
                                            count = 3
                                        }
                                        Logger.d("Radio", "data: ${data.size}")
                                        count++
                                    }.onFailure {
                                        count = 3
                                    }
                            }
                            val listTrackResult = data.toListTrack()
                            if (originalTrack != null) {
                                listTrackResult.add(0, originalTrack.toTrack())
                            }
                            Logger.d("Repository", "data: ${data.size}")
                            val playlistBrowse =
                                PlaylistBrowse(
                                    author = Author(id = "", name = "YouTube Music"),
                                    description =
                                    defaultDescription,
                                    duration = "",
                                    durationSeconds = 0,
                                    id = radioId,
                                    privacy = "PRIVATE",
                                    thumbnails =
                                        listOf(
                                            Thumbnail(
                                                544,
                                                originalTrack?.thumbnails ?: artist?.thumbnails ?: "",
                                                544,
                                            ),
                                        ),
                                    title = "${originalTrack?.title ?: artist?.name} $radioString",
                                    trackCount = listTrackResult.size,
                                    tracks = listTrackResult,
                                    year = now().year.toString(),
                                )
                            Logger.d("Repository", "playlistBrowse: $playlistBrowse")
                            emit(Resource.Success<Pair<PlaylistBrowse, String?>>(Pair(playlistBrowse, continuation)))
                        }.onFailure { exception ->
                            Logger.w("PlaylistRepositoryImpl", "getRadio: $exception")
                            emit(Resource.Error<Pair<PlaylistBrowse, String?>>(exception.message.toString()))
                        }
                }
            }.flowOn(Dispatchers.IO)
        }

    override fun getRDATRadioData(
        radioId: String,
        viewString: String,
    ): Flow<Resource<Pair<PlaylistBrowse, String?>>> =
        flow<Resource<Pair<PlaylistBrowse, String?>>> {
            runCatching {
                val id =
                    if (radioId.startsWith("VL")) {
                        radioId
                    } else {
                        "VL$radioId"
                    }
                youTube
                    .customQuery(browseId = id, setLogin = true)
                    .onSuccess { result ->
                        val listContent: ArrayList<MusicShelfRenderer.Content> = arrayListOf()
                        val data: List<MusicShelfRenderer.Content>? =
                            result.contents
                                ?.singleColumnBrowseResultsRenderer
                                ?.tabs
                                ?.get(
                                    0,
                                )?.tabRenderer
                                ?.content
                                ?.sectionListRenderer
                                ?.contents
                                ?.get(
                                    0,
                                )?.musicPlaylistShelfRenderer
                                ?.contents
                                ?: result.contents
                                    ?.twoColumnBrowseResultsRenderer
                                    ?.secondaryContents
                                    ?.sectionListRenderer
                                    ?.contents
                                    ?.get(0)
                                    ?.musicPlaylistShelfRenderer
                                    ?.contents
                        if (data != null) {
                            Logger.d("Data", "data: $data")
                            Logger.d("Data", "data size: ${data.size}")
                            listContent.addAll(data)
                        }
                        val header =
                            result.header?.musicDetailHeaderRenderer
                                ?: result.header?.musicEditablePlaylistDetailHeaderRenderer
                                ?: result.contents
                                    ?.twoColumnBrowseResultsRenderer
                                    ?.tabs
                                    ?.get(0)
                                    ?.tabRenderer
                                    ?.content
                                    ?.sectionListRenderer
                                    ?.contents
                                    ?.get(0)
                                    ?.musicResponsiveHeaderRenderer
                                ?: result.contents
                                    ?.twoColumnBrowseResultsRenderer
                                    ?.tabs
                                    ?.get(0)
                                    ?.tabRenderer
                                    ?.content
                                    ?.sectionListRenderer
                                    ?.contents
                                    ?.get(0)
                                    ?.musicEditablePlaylistDetailHeaderRenderer
                                    ?.header
                                    ?.musicResponsiveHeaderRenderer
                        Logger.d("Header", "header: $header")
                        val finalContinueParam =
                            result.getPlaylistContinuation()
                        Logger.d("Repository", "playlist data: ${listContent.size}")
                        Logger.d("Repository", "continueParam: $finalContinueParam")
//                        else {
//                            var listTrack = playlistBrowse.tracks.toMutableList()
                        Logger.d("Repository", "playlist final data: ${listContent.size}")
                        if (finalContinueParam != null) {
                            parsePlaylistData(header, listContent, radioId, viewString)?.let { playlist ->
                                librarySync.adoptLikes(playlist.tracks)
                                emit(
                                    Resource.Success(
                                        Pair(
                                            playlist.copy(
                                                author = Author("", "YouTube Music"),
                                            ),
                                            finalContinueParam,
                                        ),
                                    ),
                                )
                            } ?: emit(Resource.Error("Can't parse data"))
                        } else {
                            emit(Resource.Error("Continue param is null"))
                        }
                    }.onFailure { e ->
                        Logger.e("Playlist Data", e.message ?: "Error")
                        emit(Resource.Error(e.message.toString()))
                    }
            }
        }.flowOn(Dispatchers.IO)

    override fun getFullPlaylistData(
        playlistId: String,
        viewString: String,
    ): Flow<Resource<PlaylistBrowse>> =
        flow {
            runCatching {
                var id = ""
                id +=
                    if (!playlistId.startsWith("VL")) {
                        "VL$playlistId"
                    } else {
                        playlistId
                    }
                Logger.d("getPlaylistData", "playlist id: $id")
                youTube
                    .customQuery(browseId = id, setLogin = true)
                    .onSuccess { result ->
                        val listContent: ArrayList<Track> = arrayListOf()
                        val data: List<MusicShelfRenderer.Content>? =
                            result.contents
                                ?.singleColumnBrowseResultsRenderer
                                ?.tabs
                                ?.get(
                                    0,
                                )?.tabRenderer
                                ?.content
                                ?.sectionListRenderer
                                ?.contents
                                ?.get(
                                    0,
                                )?.musicPlaylistShelfRenderer
                                ?.contents
                                ?: result.contents
                                    ?.twoColumnBrowseResultsRenderer
                                    ?.secondaryContents
                                    ?.sectionListRenderer
                                    ?.contents
                                    ?.get(0)
                                    ?.musicPlaylistShelfRenderer
                                    ?.contents
                        if (data != null) {
                            Logger.d("getPlaylistData", "data: $data")
                            Logger.d("getPlaylistData", "data size: ${data.size}")
                        }
                        val header =
                            result.header?.musicDetailHeaderRenderer
                                ?: result.header?.musicEditablePlaylistDetailHeaderRenderer
                                ?: result.contents
                                    ?.twoColumnBrowseResultsRenderer
                                    ?.tabs
                                    ?.get(0)
                                    ?.tabRenderer
                                    ?.content
                                    ?.sectionListRenderer
                                    ?.contents
                                    ?.get(0)
                                    ?.musicResponsiveHeaderRenderer
                                ?: result.contents
                                    ?.twoColumnBrowseResultsRenderer
                                    ?.tabs
                                    ?.get(0)
                                    ?.tabRenderer
                                    ?.content
                                    ?.sectionListRenderer
                                    ?.contents
                                    ?.get(0)
                                    ?.musicEditablePlaylistDetailHeaderRenderer
                                    ?.header
                                    ?.musicResponsiveHeaderRenderer
                        Logger.d("getPlaylistData", "header: $header")
                        var continueParam =
                            result.getPlaylistContinuation()
                        var count = 0
                        Logger.d("getPlaylistData", "playlist data: ${listContent.size}")
                        Logger.d("getPlaylistData", "continueParam: $continueParam")
//                        else {
//                            var listTrack = playlistBrowse.tracks.toMutableList()
                        while (continueParam != null) {
                            youTube
                                .customQuery(
                                    browseId = null,
                                    continuation = continueParam,
                                    setLogin = true,
                                ).onSuccess { values ->
                                    Logger.d("getPlaylistData", "continue: $continueParam")
                                    Logger.d(
                                        "getPlaylistData",
                                        "values: ${values.onResponseReceivedActions}",
                                    )
                                    val dataMore: List<SongItem> =
                                        values.onResponseReceivedActions
                                            ?.firstOrNull()
                                            ?.appendContinuationItemsAction
                                            ?.continuationItems
                                            ?.apply {
                                                Logger.d("getPlaylistData", "dataMore: ${this.size}")
                                            }?.mapNotNull {
                                                NextPage.fromMusicResponsiveListItemRenderer(
                                                    it.musicResponsiveListItemRenderer ?: return@mapNotNull null,
                                                )
                                            } ?: emptyList()
                                    listContent.addAll(dataMore.map { it.toTrack() })
                                    continueParam =
                                        values.getPlaylistContinuation()
                                    count++
                                }.onFailure {
                                    Logger.e("getPlaylistData", "Error: ${it.message}")
                                    continueParam = null
                                    count++
                                }
                        }
                        Logger.d("getPlaylistData", "playlist final data: ${listContent.size}")
                        parsePlaylistData(header, data ?: emptyList(), playlistId, viewString)?.let { playlist ->
                            librarySync.adoptLikes(playlist.tracks + listContent)
                            emit(
                                Resource.Success<PlaylistBrowse>(
                                    playlist.copy(
                                        tracks =
                                            playlist.tracks.toMutableList().apply {
                                                addAll(listContent)
                                            },
                                        trackCount = (playlist.trackCount + listContent.size),
                                    ),
                                ),
                            )
                        } ?: emit(Resource.Error<PlaylistBrowse>("Error"))
                    }.onFailure { e ->
                        Logger.e("getPlaylistData", e.message ?: "Error")
                        emit(Resource.Error<PlaylistBrowse>(e.message.toString()))
                    }
            }
        }.flowOn(Dispatchers.IO)

    override fun getPlaylistData(
        playlistId: String,
        viewString: String,
        sort: PlaylistSort?,
        desc: Boolean,
    ): Flow<Resource<Pair<PlaylistBrowse, String?>>> =
        flow {
            runCatching {
                var id = ""
                id +=
                    if (!playlistId.startsWith("VL")) {
                        "VL$playlistId"
                    } else {
                        playlistId
                    }
                val bareId = playlistId.removePrefix("VL")
                Logger.d("getPlaylistData", "playlist id: $id")
                youTube
                    .customQuery(browseId = id, params = sort?.params(desc), setLogin = true)
                    .onSuccess { result ->
                        val listContent: ArrayList<Track> = arrayListOf()
                        val shelf =
                            result.contents
                                ?.singleColumnBrowseResultsRenderer
                                ?.tabs
                                ?.get(
                                    0,
                                )?.tabRenderer
                                ?.content
                                ?.sectionListRenderer
                                ?.contents
                                ?.get(
                                    0,
                                )?.musicPlaylistShelfRenderer
                                ?.takeIf { it.contents != null }
                                ?: result.contents
                                    ?.twoColumnBrowseResultsRenderer
                                    ?.secondaryContents
                                    ?.sectionListRenderer
                                    ?.contents
                                    ?.get(0)
                                    ?.musicPlaylistShelfRenderer
                        val data: List<MusicShelfRenderer.Content>? = shelf?.contents
                        if (data != null) {
                            Logger.d("getPlaylistData", "data: $data")
                            Logger.d("getPlaylistData", "data size: ${data.size}")
                        }
                        val header =
                            result.header?.musicDetailHeaderRenderer
                                ?: result.header?.musicEditablePlaylistDetailHeaderRenderer
                                ?: result.contents
                                    ?.twoColumnBrowseResultsRenderer
                                    ?.tabs
                                    ?.get(0)
                                    ?.tabRenderer
                                    ?.content
                                    ?.sectionListRenderer
                                    ?.contents
                                    ?.get(0)
                                    ?.musicResponsiveHeaderRenderer
                                ?: result.contents
                                    ?.twoColumnBrowseResultsRenderer
                                    ?.tabs
                                    ?.get(0)
                                    ?.tabRenderer
                                    ?.content
                                    ?.sectionListRenderer
                                    ?.contents
                                    ?.get(0)
                                    ?.musicEditablePlaylistDetailHeaderRenderer
                                    ?.header
                                    ?.musicResponsiveHeaderRenderer
                        Logger.d("getPlaylistData", "header: $header")
                        val continueParam =
                            result.getPlaylistContinuation()
                        val radioEndpoint =
                            result.getPlaylistRadioEndpoint()
                        val shuffleEndpoint =
                            result.getPlaylistShuffleEndpoint()
                        Logger.d("getPlaylistData", "Endpoint: $radioEndpoint $shuffleEndpoint")
                        // YouTube sends the editable header only for playlists you own, wherever the
                        // page was opened from, so it is what decides Edit and Delete.
                        val editableHeader =
                            result.header?.musicEditablePlaylistDetailHeaderRenderer
                                    ?: result.contents
                                        ?.twoColumnBrowseResultsRenderer
                                        ?.tabs
                                        ?.firstOrNull()
                                        ?.tabRenderer
                                        ?.content
                                        ?.sectionListRenderer
                                        ?.contents
                                        ?.firstOrNull()
                                        ?.musicEditablePlaylistDetailHeaderRenderer
                        val privacy = editableHeader?.editHeader?.musicPlaylistEditHeaderRenderer?.privacy
                        val saved =
                            result.contents
                                ?.twoColumnBrowseResultsRenderer
                                ?.tabs
                                ?.firstOrNull()
                                ?.tabRenderer
                                ?.content
                                ?.sectionListRenderer
                                ?.contents
                                ?.firstOrNull()
                                ?.musicResponsiveHeaderRenderer
                                ?.buttons
                                .savedToLibrary()
                        try {
                            // A private playlist takes no collaborators, so the mark doesn't count there.
                            val localCollab = privacy != "PRIVATE" && readCollabMarker(bareId)
                            parsePlaylistData(header, data ?: emptyList(), playlistId, viewString)?.let { playlist ->
                                librarySync.adoptLikes(playlist.tracks + listContent)
                                emit(
                                    Resource.Success<Pair<PlaylistBrowse, String?>>(
                                        Pair(
                                            playlist.copy(
                                                tracks =
                                                    playlist.tracks.toMutableList().apply {
                                                        addAll(listContent)
                                                    },
                                                trackCount = (playlist.trackCount + listContent.size),
                                                shuffleEndpoint = shuffleEndpoint?.toYouTubeWatchEndpoint(),
                                                radioEndpoint = radioEndpoint?.toYouTubeWatchEndpoint(),
                                                privacy = privacy ?: playlist.privacy,
                                                owned = editableHeader != null || localCollab,
                                                saved = saved,
                                                sortMenu = shelf?.header?.playlistSortMenu(),
                                                collaborative = playlist.collaborative || localCollab,
                                            ),
                                            continueParam,
                                        ),
                                    ),
                                )
                            } ?: emit(
                                Resource.Error<
                                    Pair<PlaylistBrowse, String?>,
                                >("Error"),
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Logger.w("PlaylistRepositoryImpl", "getPlaylistData: $e")
                            emit(
                                Resource.Error<
                                    Pair<PlaylistBrowse, String?>,
                                >(e.message.toString()),
                            )
                        }
                    }.onFailure { e ->
                        if (e is CancellationException) throw e
                        Logger.e("getPlaylistData", e.message ?: "Error")
                        emit(
                            Resource.Error<
                                Pair<PlaylistBrowse, String?>,
                            >(e.message.toString()),
                        )
                    }
            }
        }.flowOn(Dispatchers.IO)

    override suspend fun createYouTubePlaylist(title: String): String? =
        withContext(Dispatchers.IO) {
            youTube
                .createPlaylist(title, null)
                .onFailure { Logger.w("PlaylistRepositoryImpl", "Create playlist failed: ${it.message}") }
                .getOrNull()
                ?.playlistId
        }

    override fun getLibraryPlaylist(): Flow<List<PlaylistsResult>?> =
        flow {
            youTube
                .getLibraryPlaylists()
                .onSuccess { data ->
                    val input =
                        data.contents
                            ?.singleColumnBrowseResultsRenderer
                            ?.tabs
                            ?.get(
                                0,
                            )?.tabRenderer
                            ?.content
                            ?.sectionListRenderer
                            ?.contents
                            ?.get(
                                0,
                            )?.gridRenderer
                            ?.items
                    val listItem = mutableListOf<PlaylistsResult>()
                    if (input.isNullOrEmpty()) {
                        Logger.d("Library", "No playlists found")
                        emit(null)
                        return@onSuccess
                    }
                    listItem.addAll(
                        parseLibraryPlaylist(input),
                    )
                    var continuation =
                        data.contents
                            ?.singleColumnBrowseResultsRenderer
                            ?.tabs
                            ?.firstOrNull()
                            ?.tabRenderer
                            ?.content
                            ?.sectionListRenderer
                            ?.contents
                            ?.firstOrNull()
                            ?.gridRenderer
                            ?.continuations
                            ?.firstOrNull()
                            ?.nextContinuationData
                            ?.continuation
                    while (continuation != null) {
                        youTube
                            .nextYouTubePlaylists(continuation)
                            .onSuccess { nextData ->
                                continuation = nextData.second
                                Logger.d("Library", "continuation: $continuation")
                                val nextInput = nextData.first
                                listItem.addAll(
                                    parseNextLibraryPlaylist(nextInput),
                                )
                            }.onFailure { exception ->
                                Logger.w("PlaylistRepositoryImpl", "getLibraryPlaylist: $exception")
                                Logger.e("Library", "Error: ${exception.message}")
                                continuation = null
                            }
                    }
                    if (listItem.isNotEmpty()) {
                        emit(listItem)
                        val account = localDataSource.getUsedGoogleAccount()
                        val isNeeded =
                            dataStoreManager.keepYouTubePlaylistOffline.first() == DataStoreManager.TRUE &&
                                dataStoreManager.loggedIn.first() == DataStoreManager.TRUE && account != null
                        if (isNeeded) {
                            insertYourYouTubePlaylist(
                                YourYouTubePlaylistList(
                                    emailPageId = "${account.email}_${account.pageId ?: ""}",
                                    listBrowseIds = listItem.map { it.browseId },
                                ),
                            )
                        }
                    } else {
                        emit(null)
                    }
                }.onFailure { e ->
                    Logger.e("Library", "Error: ${e.message}")
                    val account = localDataSource.getUsedGoogleAccount()
                    val isNeeded =
                        dataStoreManager.keepYouTubePlaylistOffline.first() == DataStoreManager.TRUE &&
                            dataStoreManager.loggedIn.first() == DataStoreManager.TRUE && account != null
                    if (isNeeded) {
                        val list =
                            getYourYouTubePlaylistList("${account.email}_${account.pageId ?: ""}")
                                .lastOrNull()
                        if (list != null) {
                            emit(
                                list.listBrowseIds.mapNotNull { id ->
                                    getPlaylist(id).lastOrNull()?.let {
                                        PlaylistsResult(
                                            author = it.author ?: "",
                                            browseId = it.id,
                                            category = "",
                                            itemCount = "${ it.trackCount }",
                                            resultType = "",
                                            thumbnails =
                                                listOf(
                                                    Thumbnail(
                                                        width = 544,
                                                        url = it.thumbnails,
                                                        height = 544,
                                                    ),
                                                ),
                                            title = it.title,
                                        )
                                    }
                                },
                            )
                        } else {
                            emit(null)
                        }
                    } else {
                        emit(null)
                    }
                }
        }.flowOn(Dispatchers.IO)

    override fun getMixedForYou(): Flow<List<PlaylistsResult>?> =
        flow {
            youTube
                .getMixedForYou()
                .onSuccess { data ->
                    val input =
                        data.contents
                            ?.singleColumnBrowseResultsRenderer
                            ?.tabs
                            ?.get(
                                0,
                            )?.tabRenderer
                            ?.content
                            ?.sectionListRenderer
                            ?.contents
                            ?.get(
                                0,
                            )?.gridRenderer
                            ?.items
                    val listItem = mutableListOf<PlaylistsResult>()
                    if (input.isNullOrEmpty()) {
                        Logger.d("Mixed For You", "No playlists found")
                        emit(null)
                        return@onSuccess
                    }
                    listItem.addAll(
                        parseLibraryPlaylist(input),
                    )
                    var continuation =
                        data.contents
                            ?.singleColumnBrowseResultsRenderer
                            ?.tabs
                            ?.firstOrNull()
                            ?.tabRenderer
                            ?.content
                            ?.sectionListRenderer
                            ?.contents
                            ?.firstOrNull()
                            ?.gridRenderer
                            ?.continuations
                            ?.firstOrNull()
                            ?.nextContinuationData
                            ?.continuation
                    while (continuation != null) {
                        youTube
                            .nextYouTubePlaylists(continuation)
                            .onSuccess { nextData ->
                                continuation = nextData.second
                                Logger.d("Mixed For You", "continuation: $continuation")
                                val nextInput = nextData.first
                                listItem.addAll(
                                    parseNextLibraryPlaylist(nextInput),
                                )
                            }.onFailure { exception ->
                                Logger.w("PlaylistRepositoryImpl", "getMixedForYou: $exception")
                                Logger.e("Mixed For You", "Error: ${exception.message}")
                                continuation = null
                            }
                    }
                    if (listItem.isNotEmpty()) {
                        emit(listItem)
                    } else {
                        emit(null)
                    }
                }
        }.flowOn(Dispatchers.IO)

    override fun editYourYouTubePlaylist(
        playlistId: String,
        title: String?,
        description: String?,
        privacy: String?,
        cover: ByteArray?,
    ): Flow<Resource<String>> =
        flow {
            val details =
                if (title == null && description == null && privacy == null) {
                    Result.success(200)
                } else {
                    youTube.editPlaylist(playlistId, title, description, privacy)
                }
            val result =
                details.mapCatching { status ->
                    check(status in 200..299) { "HTTP $status" }
                    if (cover != null) {
                        val coverStatus = youTube.setPlaylistCustomThumbnail(playlistId, cover).getOrThrow()
                        check(coverStatus in 200..299) { "Cover: HTTP $coverStatus" }
                    }
                }
            result
                .onSuccess {
                    if (privacy == "PRIVATE") {
                        writeCollabMarker(playlistId.removePrefix("VL"), false)
                    }
                    emit(Resource.Success(""))
                }
                .onFailure { emit(Resource.Error<String>(it.message ?: "Unknown error")) }
        }.flowOn(Dispatchers.IO)

    private suspend fun restorePrivate(playlistId: String): Boolean =
        youTube
            .editPlaylist(playlistId, privacy = "PRIVATE")
            .mapCatching { status -> check(status in 200..299) { "HTTP $status" } }
            .isSuccess

    override suspend fun setPlaylistCollaboration(
        playlistId: String,
        enabled: Boolean,
        makeUnlisted: Boolean,
        rotating: Boolean,
    ): Resource<String> =
        withContext(Dispatchers.IO) {
            val bare = playlistId.removePrefix("VL")
            if (enabled) {
                if (makeUnlisted) {
                    val unlistedResult =
                        youTube
                            .editPlaylist(playlistId, privacy = "UNLISTED")
                            .mapCatching { status -> check(status in 200..299) { "HTTP $status" } }
                    unlistedResult.onFailure { error ->
                        val restored = withContext(NonCancellable) { restorePrivate(playlistId) }
                        if (error is CancellationException) throw error
                        return@withContext Resource.Error(
                            if (restored) error.message ?: "Unknown error" else PlaylistRepository.COLLAB_LEFT_UNLISTED,
                        )
                    }
                }
                try {
                    youTube
                        .enablePlaylistCollaboration(
                            playlistId,
                            waitForPrivacy = makeUnlisted,
                            rotating = rotating,
                        ).fold(
                            onSuccess = { link ->
                                writeCollabMarker(bare, true)
                                Resource.Success(link)
                            },
                            onFailure = { error ->
                                Resource.Error(
                                    when {
                                        makeUnlisted && !withContext(NonCancellable) { restorePrivate(playlistId) } ->
                                            PlaylistRepository.COLLAB_LEFT_UNLISTED
                                        error is CollaborationRefusedException -> PlaylistRepository.COLLAB_REFUSED
                                        else -> error.message ?: "Unknown error"
                                    },
                                )
                            },
                        )
                } catch (ce: CancellationException) {
                    if (makeUnlisted) {
                        withContext(NonCancellable) { restorePrivate(playlistId) }
                    }
                    throw ce
                }
            } else {
                youTube
                    .disablePlaylistCollaboration(playlistId)
                    .fold(
                        onSuccess = {
                            writeCollabMarker(bare, false)
                            Resource.Success("")
                        },
                        onFailure = { error ->
                            Resource.Error(error.message ?: "Unknown error")
                        },
                    )
            }
        }

    override suspend fun setPlaylistSort(
        playlistId: String,
        sort: PlaylistSort,
    ): Boolean =
        withContext(Dispatchers.IO) {
            youTube
                .setPlaylistSort(playlistId, sort)
                .mapCatching { status -> check(status in 200..299) { "HTTP $status" } }
                .onFailure { Logger.w("PlaylistRepositoryImpl", "Playlist sort on YouTube failed: ${it.message}") }
                .isSuccess
        }

    override suspend fun removePlaylistItems(
        playlistId: String,
        items: List<Pair<String, String>>,
    ): Boolean =
        withContext(Dispatchers.IO) {
            youTube
                .removePlaylistItems(playlistId, items)
                .onFailure { Logger.w("PlaylistRepositoryImpl", "Playlist removal on YouTube failed: ${it.message}") }
                .isSuccess
        }

    override fun deleteYourYouTubePlaylist(playlistId: String): Flow<Resource<String>> =
        flow {
            val deleted =
                youTube
                    .deletePlaylist(playlistId)
                    .mapCatching { status -> check(status in 200..299) { "HTTP $status" } }
            if (deleted.isFailure) {
                emit(Resource.Error<String>(deleted.exceptionOrNull()?.message ?: "Unknown error"))
                return@flow
            }
            // A phone copy synced to it, from when Sync kept both, goes too: Library hides it only
            // while its YouTube twin is listed, so it would come back the moment that one went.
            val bare = playlistId.removePrefix("VL")
            listOf(bare, "VL$bare").forEach { id ->
                localDataSource.getLocalPlaylistByYoutubePlaylistId(id)?.let { localDataSource.deleteLocalPlaylist(it.id) }
            }
            writeCollabMarker(bare, false)
            emit(Resource.Success(""))
        }.flowOn(Dispatchers.IO)

    override suspend fun insertYourYouTubePlaylist(yourYouTubePlaylist: YourYouTubePlaylistList) =
        withContext(Dispatchers.IO) {
            localDataSource.insertYourYouTubePlaylist(yourYouTubePlaylist)
        }

    override suspend fun deleteAllYourYouTubePlaylist() =
        withContext(Dispatchers.IO) {
            localDataSource.deleteAllYourYouTubePlaylist()
        }

    override fun getYourYouTubePlaylistList(emailPageId: String): Flow<YourYouTubePlaylistList?> =
        flow {
            emit(localDataSource.getYourYouTubePlaylistList(emailPageId))
        }.flowOn(Dispatchers.IO)

}