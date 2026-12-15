package com.simohypers.limusic.domain.data.model.importdata

import com.simohypers.limusic.domain.data.model.browse.album.Track
import kotlinx.serialization.json.Json

enum class PlaylistExportFormat(val extension: String) {
    JSON("json"), M3U("m3u8"), CSV("csv"),
}

private val publicVideoId = Regex("[A-Za-z0-9_-]{11}")

fun exportPlaylist(name: String, tracks: List<Track>, format: PlaylistExportFormat): String {
    val safeTracks = tracks.filter { it.videoId.matches(publicVideoId) }
    val playlistName = name.singleLine()
    return when (format) {
        PlaylistExportFormat.JSON -> Json.encodeToString(
            ImportData(
                songs = safeTracks.distinctBy { it.videoId }.map { track ->
                    ImportSong(
                        videoId = track.videoId,
                        title = track.title,
                        artistName = track.artists?.map { it.name },
                        albumName = track.album?.name,
                        duration = track.duration.orEmpty(),
                        durationSeconds = track.durationSeconds ?: 0,
                        isExplicit = track.isExplicit,
                        videoType = track.videoType.orEmpty(),
                    )
                },
                playlists = listOf(ImportPlaylist(title = playlistName, videoIds = safeTracks.map { it.videoId })),
            ),
        )
        PlaylistExportFormat.M3U -> buildString {
            appendLine("#EXTM3U")
            appendLine("#PLAYLIST:$playlistName")
            for (track in safeTracks) {
                val artists = track.artists.orEmpty().joinToString(", ") { it.name.singleLine() }
                val label = listOf(artists, track.title.singleLine()).filter { it.isNotBlank() }.joinToString(" - ")
                appendLine("#EXTINF:${track.durationSeconds ?: -1},$label")
                appendLine(track.publicUrl())
            }
        }
        PlaylistExportFormat.CSV -> buildString {
            appendLine("playlist,position,title,artist,album,duration_seconds,id,url")
            safeTracks.forEachIndexed { index, track ->
                appendLine(listOf(
                    playlistName, (index + 1).toString(), track.title,
                    track.artists.orEmpty().joinToString(", ") { it.name },
                    track.album?.name.orEmpty(), track.durationSeconds?.toString().orEmpty(),
                    track.videoId, track.publicUrl(),
                ).joinToString(",") { value ->
                    val safe = if (value.trimStart().firstOrNull() in listOf('=', '+', '-', '@')) "'$value" else value
                    "\"${safe.singleLine().replace("\"", "\"\"")}\""
                })
            }
        }
    }
}

private fun Track.publicUrl() = "https://music.youtube.com/watch?v=$videoId"

private fun String.singleLine() = map { if (it.isISOControl()) ' ' else it }.joinToString("").trim()
