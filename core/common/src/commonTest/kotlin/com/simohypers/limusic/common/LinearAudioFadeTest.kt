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
        assertEquals(0.891f, playbackLoudnessGain(-12f, -6), 0.01f)
        assertEquals(0.224f, playbackLoudnessGain(6f, 0), 0.01f)
        assertEquals(0.112f, playbackLoudnessGain(6f, -6), 0.01f)
    }
    @Test
    fun measuredOverlapUsesBoundariesAndLoudnessWithoutExceedingBudget() {
        assertTrue(silenceAwareFadeMs(1.0, 3.0, 0.0) > silenceAwareFadeMs(0.0, 0.0, 0.0))
        assertTrue(silenceAwareFadeMs(0.0, 0.0, 10.0) < silenceAwareFadeMs(0.0, 0.0, 0.0))
        assertEquals(7000L, silenceAwareFadeMs(90.0, 90.0, 0.0))
        assertEquals(0L, silenceAwareFadeMs(Double.NaN, 0.0, 0.0))
    }

    @Test
    fun measuredGainStaysBelowUnityAndUsesTheSamplePeak() {
        assertEquals(1f, measuredTrackGain(-25.0, 0.5, -14.0))
        assertEquals(0.89f, measuredTrackGain(-25.0, 1.0, -14.0), 0.0001f)
        assertEquals(0.5012f, measuredTrackGain(-8.0, 0.5, -14.0), 0.0001f)
        assertEquals(1f, measuredTrackGain(Double.NaN, 0.5, -14.0))
        assertEquals(0.5012f, taggedReplayGain(-3.0, 0.5, -3), 0.0001f)
        assertEquals(1f, taggedReplayGain(12.0, 0.5, 0))
    }
}
