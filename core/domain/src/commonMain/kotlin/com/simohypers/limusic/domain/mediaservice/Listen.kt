package com.simohypers.limusic.domain.mediaservice

/**
 * One play's row in the listening log, after desktop's `hear` (#396): how long [videoId] was really
 * heard, and when it counts as a play. One per play, like [WatchTime]: the handler feeds it position
 * ticks while playing and writes `(videoId, playedAt, seconds)` whenever a call returns seconds.
 *
 * Unlike desktop, which counts once the playhead passes the line, it counts once that much has been
 * heard: the phone restores its queue on every launch, and resuming a song past half way would
 * otherwise count it again each time.
 */
class Listen(
    val videoId: String,
) {
    /** Unix seconds when it counted as a play, the key its row is written under. Null until then. */
    var playedAt: Long? = null
        private set

    var heard = 0.0
        private set
    private var saved = 0.0
    private var last: Double? = null

    /**
     * A position tick while playing, [wall] real seconds after the previous one. Returns the seconds
     * to write, at the moment it counts and then every 30 s heard.
     */
    fun tick(
        pos: Double,
        duration: Double,
        wall: Double,
        nowSecs: Long,
        rate: Double = 1.0,
    ): Long? {
        last?.let {
            val step = pos - it
            val speed = rate.takeIf { it.isFinite() && it > 0 } ?: 1.0
            // Real audible time excludes stalls and discontinuities, even above double speed.
            if (wall > 0 && step > 0 && step <= 0.5 + wall * speed * 1.25) {
                heard += (step / speed).coerceAtMost(wall)
            }
        }
        last = pos
        if (playedAt == null) {
            if (heard < threshold(duration)) return null
            playedAt = nowSecs
            return save()
        }
        return if (heard - saved >= 30.0) save() else null
    }

    fun discontinuity() { last = null }

    /** Paused, or the play is over: the seconds to write, if it counts and has heard more since. */
    fun flush(): Long? = if (playedAt != null && heard > saved) save() else null

    private fun save(): Long {
        saved = heard
        return heard.toLong()
    }
}

/** Desktop's `history_threshold`: half the song, at most 30 s; 30 s while the length is unknown. */
internal fun threshold(duration: Double): Double = if (duration > 1.0) minOf(duration / 2.0, 30.0) else 30.0
