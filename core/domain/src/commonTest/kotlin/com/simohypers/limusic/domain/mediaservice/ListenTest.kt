package com.simohypers.limusic.domain.mediaservice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ListenTest {
    /** Plays [from]..[to] in ticks [step] apart, real time matching, and returns every write. */
    private fun Listen.play(
        from: Double,
        to: Double,
        duration: Double = 200.0,
        step: Double = 0.25,
    ): List<Long> {
        val writes = mutableListOf<Long>()
        var pos = from
        while (pos <= to) {
            tick(pos, duration, wall = step, nowSecs = 1_000)?.let(writes::add)
            pos += step
        }
        return writes
    }

    @Test
    fun countsAtThirtySecondsHeardThenWritesEveryThirtyMore() {
        val l = Listen("a")
        assertEquals(listOf(30L, 60L, 90L), l.play(0.0, 100.0))
        assertEquals(1_000L, l.playedAt)
        assertEquals(100L, l.flush())
        // Nothing new since: no write.
        assertNull(l.flush())
    }

    @Test
    fun aShortSongCountsAtHalfItsLength() {
        val l = Listen("a")
        assertEquals(listOf(20L), l.play(0.0, 25.0, duration = 40.0))
    }

    @Test
    fun seeksAreNotListening() {
        val l = Listen("a")
        l.play(0.0, 10.0)
        // Jump to 2:00 (a seek, or a queue restored at launch): counts only once 30 s are heard.
        assertEquals(listOf(30L), l.play(120.0, 145.0))
        // A seek back is not heard either: 35 s so far, plus the one second played after it.
        l.play(50.0, 51.0)
        assertEquals(36L, l.flush())
    }

    @Test
    fun aPlayNeverCountedWritesNothing() {
        val l = Listen("a")
        l.play(0.0, 20.0)
        assertNull(l.flush())
        assertNull(l.playedAt)
    }

    @Test
    fun lateScreenOffTicksStillCount() {
        val l = Listen("a")
        // Three-second gaps between ticks, three seconds of track each.
        assertEquals(listOf(30L), l.play(0.0, 40.0, step = 3.0))
    }
    @Test
    fun fastPlaybackCountsRealTimeAndSeekDoesNotCount() {
        val listen = Listen("a")
        listen.tick(0.0, 60.0, 0.1, 1000, rate = 3.0)
        listen.tick(3.0, 60.0, 1.0, 1001, rate = 3.0)
        listen.discontinuity()
        listen.tick(48.0, 60.0, 0.1, 1001, rate = 3.0)
        listen.tick(51.0, 60.0, 1.0, 1002, rate = 3.0)
        assertEquals(2.0, listen.heard)
    }
}
