package com.simohypers.limusic.domain.utils

import com.simohypers.limusic.domain.data.entities.ListenTime
import com.simohypers.limusic.domain.data.entities.SongPlays
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

data class YearlyRecap(
    val year: Int,
    val seconds: Long,
    val plays: Long,
    val tracks: Int,
    val artists: Int,
    val topTrack: String?,
    val topArtist: String?,
    val topAlbum: String?,
    val months: List<Long>,
    val longestDay: LocalDate?,
    val mostActiveHour: Int?,
    val previousSeconds: Long?,
)

fun calendarYearBounds(year: Int, zone: TimeZone): Pair<Long, Long> =
    LocalDate(year, 1, 1).atStartOfDayIn(zone).epochSeconds to
        LocalDate(year + 1, 1, 1).atStartOfDayIn(zone).epochSeconds

fun yearlyRecap(year: Int, zone: TimeZone, times: List<ListenTime>, songs: List<SongPlays>, now: Instant): YearlyRecap {
    val (start, end) = calendarYearBounds(year, zone)
    val (previousStart) = calendarYearBounds(year - 1, zone)
    val window = times.filter { it.playedAt in start until minOf(end, now.epochSeconds) && it.secs > 0 }
    val months = MutableList(12) { 0L }
    val hours = MutableList(24) { 0L }
    val days = mutableMapOf<LocalDate, Long>()
    window.forEach { entry ->
        val local = Instant.fromEpochSeconds(entry.playedAt).toLocalDateTime(zone)
        months[local.month.number - 1] += entry.secs
        hours[local.hour] += entry.secs
        days[local.date] = days.getOrElse(local.date) { 0 } + entry.secs
    }
    val aggregates = shape(songs, start)
    val previous = times.filter { it.playedAt in previousStart until start && it.secs > 0 }
    return YearlyRecap(
        year, window.sumOf { it.secs }, aggregates.plays, aggregates.songs, aggregates.artists,
        aggregates.topSongs.firstOrNull()?.title, aggregates.topArtists.firstOrNull()?.name, aggregates.topAlbums.firstOrNull()?.title,
        months, days.maxByOrNull { it.value }?.key,
        hours.indices.maxByOrNull { hours[it] }?.takeIf { hours[it] > 0 },
        previous.takeIf { it.isNotEmpty() }?.sumOf { it.secs },
    )
}
