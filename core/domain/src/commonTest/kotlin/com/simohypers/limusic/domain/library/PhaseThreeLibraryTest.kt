package com.simohypers.limusic.domain.library

import com.simohypers.limusic.domain.data.entities.DownloadState
import com.simohypers.limusic.domain.data.entities.ListenTime
import com.simohypers.limusic.domain.data.entities.SongEntity
import com.simohypers.limusic.domain.data.model.importdata.ImportData
import com.simohypers.limusic.domain.data.model.importdata.PlaylistExportFormat
import com.simohypers.limusic.domain.data.model.importdata.exportPlaylist
import com.simohypers.limusic.domain.data.model.settings.PortablePreferences
import com.simohypers.limusic.domain.mediaservice.SavedQueue
import com.simohypers.limusic.domain.mediaservice.readSavedQueues
import com.simohypers.limusic.domain.utils.calendarYearBounds
import com.simohypers.limusic.domain.utils.toTrack
import com.simohypers.limusic.domain.utils.yearlyRecap
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class PhaseThreeLibraryTest {
    @Test
    fun portableBackupsRejectUnexpectedKeysAndInvalidNumbers() {
        val safe = mapOf("crossfade_duration" to "4500", "playback_speed" to "1.25", "ios_automix" to "true")
        val encoded = PortablePreferences.encode(safe + ("lastfm_session_key" to "secret-placement"))
        assertFalse(encoded.contains("secret-placement"))
        assertEquals(safe, assertNotNull(PortablePreferences.decode(encoded)).values)
        assertNull(PortablePreferences.decode("""{"values":{"crossfade_duration":"60000"}}"""))
        assertNull(PortablePreferences.decode("""{"values":{"playback_speed":"NaN"}}"""))
        assertNull(PortablePreferences.decode("""{"values":{"lastfm_session_key":"secret-placement"}}"""))
        assertNull(PortablePreferences.decode("""{"version":99,"values":{"playback_speed":"1.0"}}"""))
    }

    @Test
    fun playlistFormatsPreserveOrderAndUsePublicIds() {
        val first = song("sampleid_01", "日本語").toTrack()
        val second = song("sampleid_02", "=SUM(A1)").toTrack()
        val input = listOf(first, second, first)
        val json = exportPlaylist("Playlist", input, PlaylistExportFormat.JSON)
        val decoded = Json.decodeFromString<ImportData>(json)
        assertEquals(input.map { it.videoId }, decoded.playlists.single().videoIds)
        assertEquals(listOf(first.title, second.title), decoded.songs.map { it.title })
        val m3u = exportPlaylist("Playlist", input, PlaylistExportFormat.M3U)
        assertEquals(input.map { "https://music.youtube.com/watch?v=${it.videoId}" },
            m3u.lineSequence().filter { it.startsWith("https:") }.toList())
        val csv = exportPlaylist("Playlist", input, PlaylistExportFormat.CSV)
        assertTrue(csv.contains("\"'=SUM(A1)\""))
    }

    @Test
    fun folderMovesAreExclusiveAndRuleCombinationsKeepUniqueTracks() {
        val layout = LibraryOrganization(folders = listOf(PlaylistFolder(1, "First"), PlaylistFolder(2, "Second")))
            .movePlaylist("local:7", 1).movePlaylist("local:7", 2)
        assertTrue(layout.folders.first().members.isEmpty())
        assertEquals(setOf("local:7"), layout.reorderFolder(2, -1).folders.first().members)
        assertTrue(layout.movePlaylist("local:7", null).folders.all { it.members.isEmpty() })
        val liked = song("sampleid_01", "Liked").copy(liked = true)
        val offline = song("sampleid_02", "Offline").copy(downloadState = DownloadState.STATE_DOWNLOADED)
        val both = song("sampleid_03", "Both").copy(liked = true, downloadState = DownloadState.STATE_DOWNLOADED)
        val rules = listOf(SmartRule(SmartRuleType.FAVORITE), SmartRule(SmartRuleType.DOWNLOADED))
        val playlist = SmartPlaylist(1, "My list", rules)
        assertEquals(listOf(both), playlist.evaluate(listOf(liked, offline, both, both)))
        assertEquals(3, playlist.copy(matchAny = true).evaluate(listOf(liked, offline, both, both)).size)
        val historyRules = listOf(SmartRule(SmartRuleType.MIN_LISTENING_MINUTES, "2"), SmartRule(SmartRuleType.PLAYED_WITHIN_DAYS, "7"))
        val history = SmartListeningHistory(mapOf(both.videoId to 120, liked.videoId to 500), mapOf(7 to setOf(both.videoId)))
        assertEquals(listOf(both), playlist.copy(rules = historyRules).evaluate(listOf(liked, both), history))
    }

    @Test
    fun queueRoundTripPreservesCurrentTrackAndPosition() {
        val tracks = listOf(song("sampleid_01", "One").toTrack(), song("sampleid_02", "Two").toTrack())
        val queue = SavedQueue("Saved", tracks, current = 1, positionMs = 25_500, repeatMode = 2,
            shuffleOrder = tracks.reversed())
        assertEquals(listOf(queue), readSavedQueues(Json.encodeToString(listOf(queue))))
        assertTrue(readSavedQueues(Json.encodeToString(listOf(queue.copy(current = 3)))).isEmpty())
    }

    @Test
    fun calendarRecapUsesTheSelectedYearAndRejectsFuturePlays() {
        val zone = TimeZone.UTC
        val (start, end) = calendarYearBounds(2025, zone)
        val plays = listOf(ListenTime(start - 1, 150), ListenTime(start, 60), ListenTime(start + 300, 30),
            ListenTime(start + 1_000, 500), ListenTime(end, 400))
        val recap = yearlyRecap(2025, zone, plays, emptyList(), Instant.fromEpochSeconds(start + 900))
        assertEquals(90L, recap.seconds)
        assertEquals(150L, recap.previousSeconds)
        assertEquals(90L, recap.months.first())
        assertEquals(0, recap.mostActiveHour)
    }

    private fun song(id: String, title: String) = SongEntity(videoId = id, title = title, duration = "2:00",
        durationSeconds = 120, isAvailable = true, isExplicit = false, likeStatus = "INDIFFERENT",
        category = null, resultType = null, videoType = "MUSIC_VIDEO_TYPE_ATV")
}
