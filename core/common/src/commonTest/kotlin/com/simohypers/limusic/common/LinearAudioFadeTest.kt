package com.simohypers.limusic.common
import kotlin.test.*
class LinearAudioFadeTest {
    @Test fun linearConservationAndMonotonicity() {
        var previous = 0.8f to 0f
        repeat(101) { step ->
            val pair = linearAudioGains(step / 100.0, 0.8f)
            assertEquals(0.8f, pair.first + pair.second, 0.00001f)
            assertTrue(pair.first <= previous.first + 0.00001f)
            assertTrue(pair.second >= previous.second - 0.00001f)
            previous = pair
        }
    }
    @Test fun boundedInvalidAndMasterSleepGain() {
        assertEquals(0f to 0f, linearAudioGains(Double.NaN, 1f))
        assertEquals(1f to 0f, linearAudioGains(-1.0, 4f))
        assertEquals(0f to 0f, linearAudioGains(0.5, Float.NaN))
        val gain = linearAudioGains(0.5, 0.8f * 0.5f)
        assertEquals(0.2f, gain.first); assertEquals(0.2f, gain.second)
    }
    @Test fun shortTracksAndUnknownDurationCannotOverrun() {
        assertEquals(0L, boundedAudioFadeMs(5000, 0, 60000))
        assertEquals(500L, boundedAudioFadeMs(5000, 60000, 1000))
        assertEquals(5000L, boundedAudioFadeMs(5000, 60000, 60000))
        assertEquals(10000L, boundedAudioFadeMs(Int.MAX_VALUE, 60000, 60000))
    }
    @Test
    fun normalizationAttenuatesKnownLoudnessWithoutBoosting() {
        assertEquals(1f, playbackLoudnessGain(null, -6))
        assertEquals(1f, playbackLoudnessGain(Float.NaN, -6))
        assertEquals(1f, playbackLoudnessGain(-12f, -6))
        assertEquals(0.5f, playbackLoudnessGain(6f, 0), 0.01f)
        assertEquals(0.25f, playbackLoudnessGain(6f, -6), 0.01f)
    }
}
