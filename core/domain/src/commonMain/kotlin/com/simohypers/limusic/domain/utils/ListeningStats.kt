package com.simohypers.limusic.domain.utils

import com.simohypers.limusic.domain.data.entities.ListenTime
import com.simohypers.limusic.domain.data.entities.SongPlays
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

// Desktop's stats page (#396, stats.rs and stats.ts): how much, what and when, worked out from the
// listening log on every visit. Plays from linked devices that share history are in the log too.

enum class StatsRange { DAY, WEEK, MONTH, YEAR, ALL }

data class StatsBar(
    /** The day, or the 1st of the month for a monthly bar. */
    val date: LocalDate,
    val secs: Long,
)

data class TopArtist(
    val name: String,
    /** Their channel, when a credit links one. */
    val id: String?,
    /** The cover of their most-heard song in the window. */
    val thumbnail: String?,
    val plays: Long,
    val secs: Long,
)

data class TopAlbum(
    val id: String,
    val title: String,
    val artist: String,
    val thumbnail: String?,
    val plays: Long,
    val secs: Long,
)

data class ListeningStats(
    val secs: Long,
    /** The window of the same length just before. Null for all time, which has nothing before. */
    val prevSecs: Long?,
    val plays: Long,
    val songs: Int,
    /** Songs played for the first time ever in the window. */
    val newSongs: Int,
    val artists: Int,
    /** One per day of the window, or per month for a year and a long all time, zeros included. */
    val bars: List<StatsBar>,
    val monthly: Boolean,
    /** Seconds per weekday (0 = Sunday) and hour: `hours[day * 24 + hour]`. */
    val hours: List<Long>,
    val topSongs: List<SongPlays>,
    val topArtists: List<TopArtist>,
    val topAlbums: List<TopAlbum>,
    /** The oldest play on record; null means nothing has been recorded at all. */
    val firstAt: Long?,
    /** Days in a row with a play up to today (or yesterday: today isn't over), and the longest. */
    val streak: Int,
    val bestStreak: Int,
)

const val TOP_SONGS = 10
private const val TOP_ARTISTS = 8
private const val TOP_ALBUMS = 6

/** Past this a video is a stream, a VOD or a podcast: time listened, never a song or an artist. */
private const val LONGEST_VIDEO_SONG_SECS = 15 * 60

/** All time draws days until the history is about three months long, months after that. */
private const val DAILY_UP_TO = 92

/** Where [range] starts, unix secs: the last 7 or 30 days counting today, the last 12 months
 *  counting this one, or everything (0). */
@OptIn(ExperimentalTime::class)
fun rangeStart(
    range: StatsRange,
    today: LocalDate,
    zone: TimeZone,
): Long =
    when (range) {
        StatsRange.DAY -> today
        StatsRange.WEEK -> today.minus(6, DateTimeUnit.DAY)
        StatsRange.MONTH -> today.minus(29, DateTimeUnit.DAY)
        StatsRange.YEAR -> LocalDate(today.year, today.month, 1).minus(11, DateTimeUnit.MONTH)
        StatsRange.ALL -> null
    }?.atStartOfDayIn(zone)?.epochSeconds ?: 0

/**
 * The page for [range] at [now]: [times] is every play on record, [songs] the window's plays per
 * song (from [rangeStart]).
 */
@OptIn(ExperimentalTime::class)
fun listeningStats(
    range: StatsRange,
    times: List<ListenTime>,
    songs: List<SongPlays>,
    now: Instant,
    zone: TimeZone,
): ListeningStats {
    fun dateOf(secs: Long) = Instant.fromEpochSeconds(secs).toLocalDateTime(zone)
    val today = now.toLocalDateTime(zone).date
    val since = rangeStart(range, today, zone)
    val nowSecs = now.epochSeconds
    val window = times.filter { it.playedAt in since until nowSecs }

    val perDay = mutableMapOf<LocalDate, Long>()
    val hours = MutableList(7 * 24) { 0L }
    for (t in window) {
        val at = dateOf(t.playedAt)
        perDay[at.date] = (perDay[at.date] ?: 0) + t.secs
        hours[(at.dayOfWeek.isoDayNumber % 7) * 24 + at.hour] += t.secs
    }
    val first = if (range == StatsRange.ALL) perDay.keys.minOrNull() ?: today else dateOf(since).date
    val monthly = range == StatsRange.YEAR || (range == StatsRange.ALL && first.daysUntil(today) > DAILY_UP_TO)
    val bars =
        if (monthly) {
            val perMonth = perDay.entries.groupBy({ LocalDate(it.key.year, it.key.month, 1) }, { it.value })
            generateSequence(LocalDate(first.year, first.month, 1)) { it.plus(1, DateTimeUnit.MONTH) }
                .takeWhile { it <= today }
                .map { StatsBar(it, perMonth[it]?.sum() ?: 0) }
                .toList()
        } else {
            generateSequence(first) { it.plus(1, DateTimeUnit.DAY) }
                .takeWhile { it <= today }
                .map { StatsBar(it, perDay[it] ?: 0) }
                .toList()
        }

    // A linked device with its clock ahead can send plays dated tomorrow; they don't extend a streak.
    val (streak, best) = streaks(times.filter { it.playedAt < nowSecs }.map { dateOf(it.playedAt).date.toEpochDays().toLong() }.distinct().sorted(), today.toEpochDays().toLong())
    val shaped = shape(songs, since)
    return shaped.copy(
        prevSecs =
            if (range == StatsRange.ALL) {
                null
            } else {
                times.filter { it.playedAt >= since - (nowSecs - since) && it.playedAt < since }.sumOf { it.secs }
            },
        bars = bars,
        monthly = monthly,
        hours = hours,
        firstAt = times.minOfOrNull { it.playedAt },
        streak = streak,
        bestStreak = best,
    )
}

/** The window's songs as totals and top lists (desktop's `shape`); the calendar is filled in after. */
internal fun shape(
    rows: List<SongPlays>,
    since: Long,
): ListeningStats {
    val counted = rows.filter(::isSong)
    // Most heard first, so each artist and album takes its picture from the song heard most.
    val byTime = counted.sortedWith(compareByDescending<SongPlays> { it.secs }.thenByDescending { it.plays })
    val artists = tallyArtists(byTime)
    val albums = linkedMapOf<String, TopAlbum>()
    for (s in byTime) {
        val id = s.albumId?.takeIf { it.isNotBlank() } ?: continue
        val title = s.albumName?.takeIf { it.isNotBlank() } ?: continue
        val al = albums[id] ?: TopAlbum(id, title, credits(s).firstOrNull()?.second.orEmpty(), s.thumbnails, 0, 0)
        albums[id] = al.copy(plays = al.plays + s.plays, secs = al.secs + s.secs)
    }
    val bySecs = compareByDescending<TopArtist> { it.secs }.thenByDescending { it.plays }
    return ListeningStats(
        secs = rows.sumOf { it.secs },
        prevSecs = null,
        plays = rows.sumOf { it.plays },
        songs = counted.size,
        newSongs = counted.count { it.firstAt >= since },
        artists = artists.size,
        bars = emptyList(),
        monthly = false,
        hours = emptyList(),
        // Songs rank by plays, the way a chart counts them; artists and albums by time heard, so an
        // album of long tracks isn't beaten by a pile of short ones.
        topSongs = counted.sortedWith(compareByDescending<SongPlays> { it.plays }.thenByDescending { it.secs }).take(TOP_SONGS),
        topArtists = artists.sortedWith(bySecs).take(TOP_ARTISTS),
        topAlbums = albums.values.sortedWith(compareByDescending<TopAlbum> { it.secs }.thenByDescending { it.plays }).take(TOP_ALBUMS),
        firstAt = null,
        streak = 0,
        bestStreak = 0,
    )
}

/** A song row that still exists, and not a video long enough to be a stream or a podcast. A video
 *  of unknown length is given the benefit of the doubt. */
private fun isSong(s: SongPlays): Boolean =
    s.title != null && (!MusicVideoType.isVideoSong(s.videoType) || (s.durationSeconds ?: 0) <= LONGEST_VIDEO_SONG_SECS)

/** Who a song counts toward: every artist its credit links (a collab counts for each), or else the
 *  lead name. */
private fun credits(s: SongPlays): List<Pair<String?, String>> {
    val names = s.artistName.orEmpty()
    val ids = s.artistId.orEmpty()
    val linked =
        names.indices.mapNotNull { i ->
            val id = ids.getOrNull(i)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            names[i].trim().takeIf { it.isNotEmpty() }?.let { id to it }
        }
    if (linked.isNotEmpty()) return linked
    return listOfNotNull(names.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.let { null to it })
}

/** One row per lowercased name, and per id, so a channel credited under two names is one artist. */
private fun tallyArtists(songs: List<SongPlays>): List<TopArtist> {
    val out = mutableListOf<TopArtist>()
    val row = mutableMapOf<String, Int>()
    for (s in songs) {
        for ((id, name) in credits(s)) {
            val key = name.lowercase()
            val i =
                (id?.let(row::get) ?: row[key]) ?: run {
                    out += TopArtist(name, null, s.thumbnails, 0, 0)
                    out.lastIndex
                }
            val a = out[i]
            out[i] = a.copy(plays = a.plays + s.plays, secs = a.secs + s.secs, id = a.id ?: id)
            row[key] = i
            out[i].id?.let { row[it] = i }
        }
    }
    return out
}

/** `(current, longest)` run of consecutive days in [days] (ascending day numbers). The current run
 *  survives until a whole day passes without a play. */
internal fun streaks(
    days: List<Long>,
    today: Long,
): Pair<Int, Int> {
    var run = 0
    var best = 0
    var last: Long? = null
    for (d in days) {
        run = if (last == d - 1) run + 1 else 1
        best = maxOf(best, run)
        last = d
    }
    return (if (last != null && last >= today - 1) run else 0) to best
}

/** Percent change against the window before, or null with nothing before to compare. */
fun change(
    secs: Long,
    prev: Long?,
): Int? = prev?.takeIf { it > 0 }?.let { kotlin.math.round((secs - it) * 100.0 / it).toInt() }

/** The weekday (0 = Sunday) and the hour with the most listening, each summed on its own, so one
 *  long Friday night doesn't decide both. Null with nothing heard. */
fun busiest(hours: List<Long>): Pair<Int, Int>? {
    if (hours.size < 7 * 24) return null
    val days = (0 until 7).map { d -> (0 until 24).sumOf { hours[d * 24 + it] } }
    val byHour = (0 until 24).map { h -> (0 until 7).sumOf { hours[it * 24 + h] } }
    if (days.none { it > 0 }) return null
    return days.indexOf(days.max()) to byHour.indexOf(byHour.max())
}

/** 0 for nothing, else 1-4 by the cell's share of the busiest one: the heatmap's five shades. */
fun heat(
    secs: Long,
    max: Long,
): Int = if (secs <= 0 || max <= 0) 0 else minOf(4, kotlin.math.ceil(secs * 4.0 / max).toInt())

enum class Daypart(
    val from: Int,
    val to: Int,
) {
    MORNING(5, 12),
    AFTERNOON(12, 17),
    EVENING(17, 22),
    NIGHT(22, 5),
}

/** The week's [hours] folded into seconds per part of the day. Night runs past midnight. */
fun dayparts(hours: List<Long>): Map<Daypart, Long> {
    val out = Daypart.entries.associateWith { 0L }.toMutableMap()
    hours.forEachIndexed { i, secs ->
        val h = i % 24
        val part = Daypart.entries.firstOrNull { h >= it.from && h < it.to } ?: Daypart.NIGHT
        out[part] = out.getValue(part) + secs
    }
    return out
}
