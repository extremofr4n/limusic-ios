package com.simohypers.limusic.media3.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class LoudnessAudioProcessorTest {
    private var song: String? = "a"
    private var gain = 1f

    // Mono at 1 kHz: the 50 ms ramp is 50 frames.
    private val processor =
        LoudnessAudioProcessor({ song }) { gain }.apply {
            configure(AudioProcessor.AudioFormat(1_000, 1, C.ENCODING_PCM_16BIT))
            flush()
        }

    private fun play(samples: ShortArray): ShortArray {
        val input = ByteBuffer.allocateDirect(samples.size * 2).order(ByteOrder.nativeOrder())
        samples.forEach { input.putShort(it) }
        input.flip()
        processor.queueInput(input)
        val output = processor.output.order(ByteOrder.nativeOrder())
        return ShortArray(output.remaining() / 2) { output.short }
    }

    private fun play(
        value: Short,
        frames: Int,
    ) = play(ShortArray(frames) { value })

    @Test
    fun gainBringsLoudSongsDownToTheTargetAndNeverLifts() {
        assertEquals(1f, loudnessGain(null), 0f)
        assertEquals(1f, loudnessGain(25f), 0f)
        // loudnessDb 0 is a -7 LUFS master: 7 dB down to -14 LUFS.
        assertEquals(0.4467f, loudnessGain(0f), 0.001f)
        assertEquals(0.2239f, loudnessGain(6f), 0.001f)
        // Already at the target, or quieter: left alone.
        assertEquals(1f, loudnessGain(-7f), 0f)
        assertEquals(1f, loudnessGain(-12f), 0f)
    }

    @Test
    fun turnsDownAndPassesThrough() {
        gain = 0.5f
        assertEquals(listOf<Short>(5000, -5000), play(shortArrayOf(10000, -10000)).toList())
        processor.flush()
        gain = 1f
        assertEquals(listOf<Short>(12345, -321), play(shortArrayOf(12345, -321)).toList())
    }

    @Test
    fun aGainAboveOneIsIgnored() {
        gain = 2f
        assertEquals(listOf<Short>(30000, -30000), play(shortArrayOf(30000, -30000)).toList())
    }

    @Test
    fun theFirstBufferTakesItsGainAtOnce() {
        gain = 0.5f
        assertTrue(play(10000, 10).all { it == 5000.toShort() })
    }

    @Test
    fun aChangeWithinASongIsRamped() {
        play(10000, 10)
        gain = 0.5f
        val out = play(10000, 100)
        // Steps down evenly over 50 frames, then holds.
        assertTrue(out.take(50).zipWithNext().all { (a, b) -> b < a })
        assertTrue(out[0] > 9800)
        assertTrue(out.drop(49).all { it == 5000.toShort() })
    }

    @Test
    fun aNewSongTakesItsGainAtOnce() {
        play(10000, 10)
        song = "b"
        gain = 0.5f
        assertTrue(play(10000, 10).all { it == 5000.toShort() })
    }

    @Test
    fun aFlushTakesTheGainAtOnce() {
        play(10000, 10)
        gain = 0.5f
        processor.flush()
        assertTrue(play(10000, 10).all { it == 5000.toShort() })
    }
}
