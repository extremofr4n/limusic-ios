package com.simohypers.limusic.domain.utils

import com.simohypers.limusic.domain.data.entities.ListenTime
import com.simohypers.limusic.domain.data.entities.SongPlays
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
class ListeningStatsTest {
    private val utc = TimeZone.UTC

    private fun song(
        id: String,
        plays: Long,
        secs: Long,
        first: Long = 0,
        artists: List<Pair<String, String>> = listOf("X" to "UCx"),
        video: Boolean = false,
        duration: Int = 200,
    ) = SongPlays(
        videoId = id,
        plays = plays,
        secs = secs,
        firstAt = first,
        title = id,
        artistName = artists.map { it.first },
        artistId = artists.map { it.second },
        albumName = "Album",
        albumId = "MPREa",
        durationSeconds = duration,
        thumbnails = null,
        videoType = if (video) "MUSIC_VIDEO_TYPE_OMV" else "MUSIC_VIDEO_TYPE_ATV",
    )

    @Test
    fun collabsCountForEachArtistAndLongVideosAreOnlyTime() {
        val s =
            shape(
                listOf(
                    song("a", 2, 400, first = 50, artists = listOf("X" to "UCx", "Y" to "UCy")),
                    song("b", 5, 100, first = 100),
                    song("c", 1, 50, first = 150, artists = listOf("x" to "")),
                    song("vod", 3, 30_000, video = true, duration = 3 * 3600, artists = listOf("Streamer" to "UCs")),
                    song("gone", 1, 9).copy(title = null),
                ),
                since = 100,
            )
        assertEquals(Triple(12L, 30_559L, 3), Triple(s.plays, s.secs, s.songs), "every second counts, songs don't")
        assertEquals(2, s.newSongs)
        val x = s.topArtists.first()
        assertEquals(Triple("X", "UCx", 8L), Triple(x.name, x.id, x.plays), "a, b and c (same name, any case)")
        assertEquals(listOf("X", "Y"), s.topArtists.map { it.name }, "the VOD's channel is nobody")
        assertEquals("b", s.topSongs.first().videoId, "songs rank by plays")
        assertEquals(550L, s.topAlbums.single().secs, "the VOD is not on the album")
    }

    @Test
    fun aStreakLivesUntilAWholeDayIsMissed() {
        assertEquals(0 to 0, streaks(emptyList(), 100))
        assertEquals(2 to 3, streaks(listOf(1, 2, 3, 10, 11), 11))
        assertEquals(2 to 3, streaks(listOf(1, 2, 3, 10, 11), 12))
        assertEquals(0 to 3, streaks(listOf(1, 2, 3, 10, 11), 13))
    }

    @Test
    fun theCalendarFillsGapsAndHoursLandInTheirWeekday() {
        val day = { d: LocalDate -> d.atStartOfDayIn(utc).epochSeconds }
        // Sunday 6 Dec 2026 at 23:30, and Monday 7 Dec at 00:10.
        val sun = day(LocalDate(2026, 12, 6)) + 23 * 3600 + 1800
        val mon = day(LocalDate(2026, 12, 7)) + 600
        val times = listOf(ListenTime(day(LocalDate(2026, 11, 1)), 60), ListenTime(sun, 100), ListenTime(mon, 40))
        val now = Instant.fromEpochSeconds(mon + 3600)
        val daily = listeningStats(StatsRange.DAY, times, emptyList(), now, utc)
        assertEquals(1, daily.bars.size)
        val week = listeningStats(StatsRange.WEEK, times, emptyList(), now, utc)
        assertEquals(listOf(0L, 0L, 0L, 0L, 0L, 100L, 40L), week.bars.map { it.secs })
        assertEquals(100L, week.hours[0 * 24 + 23])
        assertEquals(40L, week.hours[1 * 24 + 0])
        assertEquals(0L, week.prevSecs, "1 Nov is before the 7 days before")
        assertEquals(2 to 2, week.streak to week.bestStreak)
        val year = listeningStats(StatsRange.YEAR, times, emptyList(), now, utc)
        assertEquals(12, year.bars.size)
        assertEquals(LocalDate(2026, 1, 1), year.bars.first().date)
        assertEquals(listOf(60L, 140L), year.bars.takeLast(2).map { it.secs })
        assertEquals(null, listeningStats(StatsRange.ALL, times, emptyList(), now, utc).prevSecs)
    }

    @Test
    fun busiestDayAndHourAreCountedApart() {
        val hours = MutableList(168) { 0L }
        hours[5 * 24 + 23] = 500 // one long Friday night
        hours[1 * 24 + 9] = 300
        hours[2 * 24 + 9] = 300
        assertEquals(5 to 9, busiest(hours), "Friday has the most, but 9 AM has more than 11 PM")
        assertEquals(500L, dayparts(hours).getValue(Daypart.NIGHT))
        assertEquals(600L, dayparts(hours).getValue(Daypart.MORNING))
        assertEquals(null, busiest(MutableList(168) { 0L }))
        assertEquals(-50, change(50, 100))
        assertEquals(null, change(50, 0))
    }

    @Test
    fun heatShadesByShareOfTheBusiestCell() {
        assertEquals(listOf(0, 1, 1, 2, 3, 4, 4), listOf(0L, 1L, 25L, 26L, 75L, 100L, 150L).map { heat(it, 100) })
        assertEquals(0, heat(10, 0))
    }
}
