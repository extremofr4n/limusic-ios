package com.simohypers.limusic.domain.library

import com.simohypers.limusic.domain.data.entities.DownloadState
import com.simohypers.limusic.domain.data.entities.LocalPlaylistEntity
import com.simohypers.limusic.domain.data.entities.PlaylistEntity
import com.simohypers.limusic.domain.data.entities.SongEntity
import com.simohypers.limusic.domain.data.model.searchResult.playlists.PlaylistsResult
import com.simohypers.limusic.domain.data.type.PlaylistType
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class PlaylistFolder(val id: Long, val name: String, val members: Set<String> = emptySet())

@Serializable
enum class SmartRuleType { FAVORITE, ARTIST, ALBUM, MIN_PLAYS, NEVER_PLAYED, DOWNLOADED, MAX_SECONDS, ADDED_SINCE, MIN_LISTENING_MINUTES, PLAYED_WITHIN_DAYS }

@Serializable
data class SmartRule(val type: SmartRuleType, val value: String = "") {
    fun isValid(): Boolean = when (type) {
        SmartRuleType.ARTIST, SmartRuleType.ALBUM -> value.isNotBlank() && value.length <= 120
        SmartRuleType.MIN_PLAYS, SmartRuleType.MAX_SECONDS, SmartRuleType.MIN_LISTENING_MINUTES ->
            value.toIntOrNull()?.let { it in 1..1_000_000 } == true
        SmartRuleType.PLAYED_WITHIN_DAYS -> value.toIntOrNull()?.let { it in 1..3660 } == true
        SmartRuleType.ADDED_SINCE -> runCatching { LocalDateTime.parse("${value}T00:00:00") }.isSuccess
        else -> value.isBlank()
    }

    fun matches(song: SongEntity, history: SmartListeningHistory): Boolean = when (type) {
        SmartRuleType.FAVORITE -> song.liked
        SmartRuleType.ARTIST -> song.artistName.orEmpty().any { it.contains(value, ignoreCase = true) }
        SmartRuleType.ALBUM -> song.albumName?.contains(value, ignoreCase = true) == true
        SmartRuleType.MIN_PLAYS -> value.toLongOrNull()?.let { song.totalPlayTime >= it } == true
        SmartRuleType.NEVER_PLAYED -> song.totalPlayTime == 0L
        SmartRuleType.MIN_LISTENING_MINUTES -> value.toLongOrNull()?.let {
            (history.seconds[song.videoId] ?: 0L) >= it * 60L
        } == true
        SmartRuleType.PLAYED_WITHIN_DAYS -> value.toIntOrNull()?.let {
            song.videoId in history.recent[it].orEmpty()
        } == true
        SmartRuleType.DOWNLOADED -> song.downloadState == DownloadState.STATE_DOWNLOADED
        SmartRuleType.MAX_SECONDS -> value.toIntOrNull()?.let { song.durationSeconds in 1..it } == true
        SmartRuleType.ADDED_SINCE -> runCatching { LocalDateTime.parse("${value}T00:00:00") }
            .getOrNull()?.let { song.inLibrary >= it } == true
    }
}

@Serializable
enum class SmartSort { RECENT, MOST_PLAYED, TITLE, LISTENING_TIME }

data class SmartListeningHistory(val seconds: Map<String, Long> = emptyMap(), val recent: Map<Int, Set<String>> = emptyMap())

@Serializable
data class SmartPlaylist(
    val id: Long,
    val name: String,
    val rules: List<SmartRule>,
    val matchAny: Boolean = false,
    val sort: SmartSort = SmartSort.RECENT,
    val limit: Int = 50,
) {
    fun isValid() = name.isNotBlank() && name.length <= 80 && rules.size in 1..8 && rules.all(SmartRule::isValid) && limit in 1..500

    fun evaluate(songs: List<SongEntity>, history: SmartListeningHistory = SmartListeningHistory()): List<SongEntity> {
        if (!isValid()) return emptyList()
        val matches = songs.asSequence().filter { song ->
            if (matchAny) rules.any { it.matches(song, history) } else rules.all { it.matches(song, history) }
        }.distinctBy { it.videoId }
        val ordered = when (sort) {
            SmartSort.RECENT -> matches.sortedByDescending { it.inLibrary }
            SmartSort.MOST_PLAYED -> matches.sortedByDescending { it.totalPlayTime }
            SmartSort.TITLE -> matches.sortedBy { it.title.lowercase() }
            SmartSort.LISTENING_TIME -> matches.sortedByDescending { history.seconds[it.videoId] ?: 0L }
        }
        return ordered.take(limit).toList()
    }
}

@Serializable
data class LibraryOrganization(
    val version: Int = 1,
    val folders: List<PlaylistFolder> = emptyList(),
    val smartPlaylists: List<SmartPlaylist> = emptyList(),
) {
    fun movePlaylist(key: String, folderId: Long?): LibraryOrganization {
        if (folderId != null && folders.none { it.id == folderId }) return this
        return copy(folders = folders.map {
            it.copy(members = if (it.id == folderId) it.members + key else it.members - key)
        })
    }

    fun reorderFolder(id: Long, direction: Int): LibraryOrganization {
        val source = folders.indexOfFirst { it.id == id }
        val target = source + direction
        if (source < 0 || target !in folders.indices) return this
        return copy(folders = folders.toMutableList().apply { add(target, removeAt(source)) })
    }
}

const val LIBRARY_ORGANIZATION_KEY = "playlist_organization_v1"

fun readLibraryOrganization(encoded: String?): LibraryOrganization =
    encoded?.takeIf { it.length <= 300_000 }?.let {
        runCatching { Json.decodeFromString<LibraryOrganization>(it) }.getOrNull()
    }?.takeIf { it.version == 1 } ?: LibraryOrganization()

fun PlaylistType.organizationKey(): String? = when (this) {
    is LocalPlaylistEntity -> "local:$id"
    is PlaylistEntity -> "youtube:${id.removePrefix("VL")}"
    is PlaylistsResult -> "youtube:${browseId.removePrefix("VL")}"
    else -> null
}

fun PlaylistType.organizationName(): String? = when (this) {
    is LocalPlaylistEntity -> title
    is PlaylistEntity -> title
    is PlaylistsResult -> title
    else -> null
}
