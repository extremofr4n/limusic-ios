package com.simohypers.limusic.nowplaying

import com.simohypers.limusic.domain.manager.DataStoreManager
import com.simohypers.limusic.domain.mediaservice.SAVED_QUEUES_KEY
import com.simohypers.limusic.domain.mediaservice.readSavedQueues
import com.simohypers.limusic.common.Config
import com.simohypers.limusic.domain.data.entities.SongEntity
import com.simohypers.limusic.domain.data.model.browse.album.Track
import com.simohypers.limusic.domain.mediaservice.handler.MediaPlayerHandler
import com.simohypers.limusic.domain.mediaservice.handler.QueueData
import com.simohypers.limusic.domain.repository.AlbumRepository
import com.simohypers.limusic.domain.repository.LocalPlaylistRepository
import com.simohypers.limusic.domain.repository.PlaylistRepository
import com.simohypers.limusic.domain.repository.SongRepository
import com.simohypers.limusic.domain.utils.toTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.koin.mp.KoinPlatform

/** A public library identifier and display metadata for native selection surfaces. */
class ExternalLibraryItem(val identifier: String, val title: String, val subtitle: String)

suspend fun externalLibrary(category: String, query: String): List<ExternalLibraryItem> =
    withContext(Dispatchers.Main) {
        val koin = KoinPlatform.getKoin()
        val songs = koin.get<SongRepository>()
        val search = query.trim().take(120)
        val rows = when (category) {
            "favorites" -> songs.getLikedSongs().first().take(40).map(SongEntity::externalItem)
            "recent" -> songs.getPlayedSongs(40).map(SongEntity::externalItem)
            "downloaded" -> songs.getDownloadedSongs().first().orEmpty().take(40).map(SongEntity::externalItem)
            "albums" -> koin.get<AlbumRepository>().getLikedAlbums().first()
                .filter { it.title.contains(search, ignoreCase = true) }.take(40)
                .map { ExternalLibraryItem("album:${it.browseId}", it.title, it.artistName.orEmpty().joinToString(", ")) }
            "playlists" -> {
                val local = koin.get<LocalPlaylistRepository>().getAllLocalPlaylists().first()
                    .filter { it.title.contains(search, ignoreCase = true) }.take(40)
                    .map { ExternalLibraryItem("local:${it.id}", it.title, "") }
                local + koin.get<PlaylistRepository>().getLikedPlaylists().first()
                    .filter { !it.tracks.isNullOrEmpty() && it.title.contains(search, ignoreCase = true) }.take(40 - local.size)
                    .map { ExternalLibraryItem("playlist:${it.id}", it.title, it.author.orEmpty()) }
            }
            "artists" -> {
                val library = if (search.isBlank()) songs.getPlayedSongs(100) else songs.findLocalTracks(search, false)
                library.flatMap { it.artistName.orEmpty() }.filter { it.isNotBlank() && it.contains(search, ignoreCase = true) }
                    .distinct().take(40).map { ExternalLibraryItem("artist:$it", it, "") }
            }
            "search" -> if (search.isBlank()) emptyList() else songs.findLocalTracks(search, false)
                .take(40).map(SongEntity::externalItem)
            else -> emptyList()
        }
        rows
    }

suspend fun resolveExternalLibraryItem(identifier: String): ExternalLibraryItem? = withContext(Dispatchers.Main) {
    val kind = identifier.substringBefore(':')
    val value = identifier.substringAfter(':', "")
    if (kind == "song") {
        KoinPlatform.getKoin().get<SongRepository>().getSongById(value).first()?.externalItem()
    } else {
        val category = when (kind) {
            "local", "playlist" -> "playlists"
            "album" -> "albums"
            "artist" -> "artists"
            else -> return@withContext null
        }
        externalLibrary(category, value.takeIf { kind == "artist" }.orEmpty()).firstOrNull { it.identifier == identifier }
    }
}

suspend fun playExternalLibraryItem(identifier: String): Boolean = withContext(Dispatchers.Main) {
    val koin = KoinPlatform.getKoin()
    val songs = koin.get<SongRepository>()
    val kind = identifier.substringBefore(':')
    val value = identifier.substringAfter(':', "")
    val handler = koin.get<MediaPlayerHandler>()
    if (handler.followingRoom) return@withContext false
    val entries = when (kind) {
        "song" -> listOfNotNull(songs.getSongById(value).first())
        "artist" -> if (value.isBlank()) emptyList() else songs.findLocalTracks(value, false)
            .filter { song -> song.artistName.orEmpty().any { it.equals(value, ignoreCase = true) } }
        "album" -> orderedSongs(songs, koin.get<AlbumRepository>().getAlbum(value).first()?.tracks.orEmpty())
        "playlist" -> orderedSongs(songs, koin.get<PlaylistRepository>().getPlaylist(value).first()?.tracks.orEmpty())
        "local" -> value.toLongOrNull()?.let { koin.get<LocalPlaylistRepository>().getFullPlaylistTracks(it) }.orEmpty()
        "favorites" -> songs.getLikedSongs().first().take(500)
        else -> emptyList()
    }
    val tracks: List<Track> = entries.filter { it.isAvailable }.map(SongEntity::toTrack)
    val first = tracks.firstOrNull() ?: return@withContext false
    handler.setQueueData(QueueData.Data(
        listTracks = tracks,
        firstPlayedTrack = first,
        playlistName = resolveExternalLibraryItem(identifier)?.title ?: first.title,
        shuffle = kind == "favorites",
    ))
    handler.loadMediaItem(first, Config.PLAYLIST_CLICK, if (kind == "favorites") null else 0)
    true
}

suspend fun playExternalSavedQueue(name: String): Boolean = withContext(Dispatchers.Main) {
    if (name.isBlank()) return@withContext false
    val koin = KoinPlatform.getKoin()
    val handler = koin.get<MediaPlayerHandler>()
    val settings = koin.get<DataStoreManager>()
    val queue = readSavedQueues(settings.getString(SAVED_QUEUES_KEY).first())
        .singleOrNull { it.name.equals(name.trim(), ignoreCase = true) } ?: return@withContext false
    if (!handler.restoreNamedQueue(queue)) return@withContext false
    handler.player.playWhenReady = true
    true
}

private suspend fun orderedSongs(repository: SongRepository, ids: List<String>): List<SongEntity> {
    val boundedIds = ids.take(500)
    val tracks = repository.getSongsByListVideoId(boundedIds).first().associateBy { it.videoId }
    return boundedIds.mapNotNull(tracks::get)
}

private fun SongEntity.externalItem() =
    ExternalLibraryItem("song:$videoId", title, artistName.orEmpty().joinToString(", "))
