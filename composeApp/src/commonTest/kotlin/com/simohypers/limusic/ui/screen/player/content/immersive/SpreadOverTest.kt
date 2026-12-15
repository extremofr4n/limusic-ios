package com.simohypers.limusic.ui.screen.player.content.immersive

import com.simohypers.limusic.extension.ParsedRichSyncLine
import com.simohypers.limusic.extension.WordTiming
import com.simohypers.limusic.ui.component.lyrics.endOf
import kotlin.test.Test
import kotlin.test.assertEquals

class SpreadOverTest {
    private val line = ParsedRichSyncLine(listOf(WordTiming("夜に", 1_000), WordTiming("駆ける", 1_400)), 900, 2_000)

    @Test
    fun aReadingWithoutMatchingSegmentationPreservesTimedSourceWords() {
        val spread = line.withAlignedReading(" yoru  ni kakeru")
        assertEquals(listOf("夜に" to 1_000L, "駆ける" to 1_400L), spread.words.map { it.text to it.startTimeMs })
        assertEquals(900, spread.lineStartTimeMs)
        assertEquals(2_000, spread.lineEndTimeMs)
    }

    @Test
    fun noLineEndGivesTheLastWordItsFallback() {
        val open = line.copy(lineEndTimeMs = Long.MAX_VALUE)
        val aligned = open.withAlignedReading("yoruni kakeru")
        assertEquals(listOf("yoruni" to 1_000L, "kakeru" to 1_400L), aligned.words.map { it.text to it.startTimeMs })
        assertEquals(2_000, aligned.endOf(1))
    }
}
