package com.simohypers.limusic.viewModel

import com.simohypers.limusic.domain.utils.YearlyRecap
import com.simohypers.limusic.domain.utils.calendarYearBounds
import com.simohypers.limusic.domain.utils.yearlyRecap
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.viewModelScope
import com.simohypers.limusic.common.Config
import com.simohypers.limusic.domain.data.model.browse.album.Track
import com.simohypers.limusic.domain.mediaservice.handler.PlaylistType
import com.simohypers.limusic.domain.mediaservice.handler.QueueData
import com.simohypers.limusic.domain.repository.SongRepository
import com.simohypers.limusic.domain.utils.ListeningStats
import com.simohypers.limusic.domain.utils.StatsRange
import com.simohypers.limusic.domain.utils.listeningStats
import com.simohypers.limusic.domain.utils.rangeStart
import com.simohypers.limusic.domain.utils.toTrack
import com.simohypers.limusic.viewModel.base.BaseViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import limusic.composeapp.generated.resources.Res
import limusic.composeapp.generated.resources.stats_top_songs
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

data class StatsUi(
    /** The range [stats] answers; the chips move on the tap, the numbers when this lands. */
    val range: StatsRange,
    val stats: ListeningStats,
    /** [ListeningStats.topSongs] as playable rows, in their order. */
    val topTracks: List<Track>,
)

/**
 * Desktop's stats page (#396). Worked out again on each range switch and each write to the
 * listening log, so a song playing, or plays arriving from a linked device, show up while it's open.
 */
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTime::class)
class StatsViewModel(
    private val songRepository: SongRepository,
) : BaseViewModel() {
    private val _range = MutableStateFlow(lastRange)
    val range: StateFlow<StatsRange> = _range

    val ui: StateFlow<StatsUi?> =
        combine(_range, songRepository.listenTimes()) { r, times -> r to times }
            .mapLatest { (r, times) ->
                val zone = TimeZone.currentSystemDefault()
                val now = Clock.System.now()
                val since = rangeStart(r, now.toLocalDateTime(zone).date, zone)
                val stats = listeningStats(r, times, songRepository.getSongPlaysSince(since), now, zone)
                val ids = stats.topSongs.map { it.videoId }
                val rows = songRepository.getSongsByListVideoId(ids).first().associateBy { it.videoId }
                StatsUi(r, stats, ids.mapNotNull { rows[it]?.toTrack() })
            }.flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val recap = MutableStateFlow<YearlyRecap?>(null)
    private var recapJob: Job? = null

    fun loadRecap(year: Int) {
        recapJob?.cancel()
        recap.value = null
        recapJob = viewModelScope.launch {
            recap.value = withContext(Dispatchers.Default) {
                val zone = TimeZone.currentSystemDefault()
                val now = Clock.System.now()
                val (start, end) = calendarYearBounds(year, zone)
                yearlyRecap(year, zone, songRepository.listenTimes().first(),
                    songRepository.getSongPlaysSince(start, minOf(end, now.epochSeconds)), now)
            }
        }
    }

    fun setRange(range: StatsRange) {
        lastRange = range
        _range.value = range
    }

    fun play(
        tracks: List<Track>,
        start: Int,
    ) {
        val first = tracks.getOrNull(start) ?: return
        setQueueData(
            QueueData.Data(
                listTracks = ArrayList(tracks),
                firstPlayedTrack = first,
                playlistId = null,
                playlistName = getString(Res.string.stats_top_songs),
                playlistType = PlaylistType.RADIO,
                continuation = null,
            ),
        )
        loadMediaItem(first, Config.PLAYLIST_CLICK, start)
    }

    private companion object {
        // Desktop keeps the range picked last while the app runs.
        var lastRange = StatsRange.WEEK
    }
}
