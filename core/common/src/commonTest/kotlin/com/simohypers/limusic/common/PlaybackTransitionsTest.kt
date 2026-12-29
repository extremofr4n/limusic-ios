package com.simohypers.limusic.common

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaybackTransitionsTest {
    private fun assertClose(
        expected: Float,
        actual: Float,
        tolerance: Float = 0.001f,
    ) {
        assertTrue(abs(expected - actual) <= tolerance, "expected $expected, got $actual")
    }

    @Test
    fun loudnessGainBringsLoudSongsDownToTheTargetAndNeverLifts() {
        assertEquals(1f, loudnessGain(null))
        assertEquals(1f, loudnessGain(25f))
        assertEquals(1f, loudnessGain(-25f))
        // loudnessDb 0 is a -7 LUFS master: 7 dB down to -14 LUFS.
        assertClose(0.4467f, loudnessGain(0f))
        assertClose(0.2239f, loudnessGain(6f))
        // Already at the target, or quieter: left alone.
        assertEquals(1f, loudnessGain(-7f))
        assertEquals(1f, loudnessGain(-12f))
        assertEquals(1f, loudnessGain(-18f))
    }

    @Test
    fun loudnessGainRejectsOutOfRangeAndNonFiniteValues() {
        assertEquals(1f, loudnessGain(Float.NaN))
        assertEquals(1f, loudnessGain(Float.POSITIVE_INFINITY))
        // +20 dB relative to -7 LUFS is +13 LUFS: attenuate by 27 dB to -14 LUFS.
        assertClose(0.0447f, loudnessGain(20f))
        assertEquals(1f, loudnessGain(-20f))
        assertEquals(1f, loudnessGain(20.01f))
        assertEquals(1f, loudnessGain(-20.01f))
    }

    @Test
    fun linearCrossfadeKeepsTheMasterAndTurnsOverLinearly() {
        val start = linearCrossfadeGains(0.8f, 0f)
        assertClose(0.8f, start.outgoing)
        assertClose(0f, start.incoming)

        val mid = linearCrossfadeGains(0.8f, 0.25f)
        assertClose(0.6f, mid.outgoing)
        assertClose(0.2f, mid.incoming)

        val end = linearCrossfadeGains(0.8f, 1f)
        assertClose(0f, end.outgoing)
        assertClose(0.8f, end.incoming)

        // Out-of-range progress, master and non-finite inputs are clamped, never NaN.
        assertClose(0.8f, linearCrossfadeGains(0.8f, 2f).incoming)
        assertEquals(CrossfadeGains(0f, 0f), linearCrossfadeGains(Float.NaN, 0.5f))
        assertEquals(CrossfadeGains(0f, 0f), linearCrossfadeGains(0.5f, Float.NaN))
    }

    @Test
    fun crossfadeEligibilityRequiresEveryCondition() {
        fun eligible(
            enabled: Boolean = true,
            suppressed: Boolean = false,
            repeatOne: Boolean = false,
            hasNext: Boolean = true,
            currentVideo: Boolean = false,
            nextVideo: Boolean = false,
            currentLive: Boolean = false,
            nextLive: Boolean = false,
            withinAlbum: Boolean = false,
        ) = crossfadeEligible(
            crossfadeEnabled = enabled,
            suppressed = suppressed,
            repeatOne = repeatOne,
            hasNext = hasNext,
            currentIsVideo = currentVideo,
            nextIsVideo = nextVideo,
            currentIsLive = currentLive,
            nextIsLive = nextLive,
            withinAlbum = withinAlbum,
        )

        assertTrue(eligible())
        assertFalse(eligible(enabled = false))
        assertFalse(eligible(suppressed = true))
        assertFalse(eligible(repeatOne = true))
        assertFalse(eligible(hasNext = false))
        assertFalse(eligible(currentVideo = true))
        assertFalse(eligible(nextVideo = true))
        assertFalse(eligible(currentLive = true))
        assertFalse(eligible(nextLive = true))
        assertFalse(eligible(withinAlbum = true))
    }

    @Test
    fun skipAlbumNeedsBothSidesInsideTheLoadedAlbum() {
        val album = setOf("a", "b")
        assertTrue(crossfadeSkipsAlbumTransition(true, album, "a", "b"))
        assertFalse(crossfadeSkipsAlbumTransition(true, album, "a", "radio"))
        assertFalse(crossfadeSkipsAlbumTransition(true, album, "radio", "a"))
        assertFalse(crossfadeSkipsAlbumTransition(false, album, "a", "b"))
        assertFalse(crossfadeSkipsAlbumTransition(true, emptySet(), "a", "b"))
        assertFalse(crossfadeSkipsAlbumTransition(true, album, null, "b"))
        assertFalse(crossfadeSkipsAlbumTransition(true, album, "a", null))
    }

    @Test
    fun nextCrossfadeIndexWrapsOnlyForRepeatAllWithMoreThanOneTrack() {
        assertEquals(1, nextCrossfadeIndex(0, 2, repeatAll = false))
        assertNull(nextCrossfadeIndex(1, 2, repeatAll = false))
        assertEquals(0, nextCrossfadeIndex(1, 2, repeatAll = true))
        assertNull(nextCrossfadeIndex(0, 1, repeatAll = true))
        assertNull(nextCrossfadeIndex(-1, 2, repeatAll = true))
        assertNull(nextCrossfadeIndex(2, 2, repeatAll = true))
    }

    @Test
    fun fadeDueStartsInsideTheConfiguredWindowAndCapsAtHalfTheTrack() {
        // 10s track, 5s fade: starts at 5s left, still due at the end.
        assertEquals(5_000L, crossfadeFadeDueMs(5_000L, 10_000L, 1f, 5_000L))
        assertEquals(4_000L, crossfadeFadeDueMs(6_000L, 10_000L, 1f, 5_000L))
        assertNull(crossfadeFadeDueMs(4_999L, 10_000L, 1f, 5_000L))

        // An 8s track caps the fade at 4s, so the fade spans the whole second half.
        assertEquals(4_000L, crossfadeFadeDueMs(4_000L, 8_000L, 1f, 5_000L))
        assertNull(crossfadeFadeDueMs(3_999L, 8_000L, 1f, 5_000L))

        // At 2x speed 20s of media is 10s of wall clock: the same 5s fade starts at 10s of media
        // (5s of wall clock left), not at 15s.
        assertNull(crossfadeFadeDueMs(9_000L, 20_000L, 2f, 5_000L))
        assertEquals(5_000L, crossfadeFadeDueMs(10_000L, 20_000L, 2f, 5_000L))
        assertNull(crossfadeFadeDueMs(14_999L, 20_000L, 1f, 5_000L))
        assertEquals(5_000L, crossfadeFadeDueMs(15_000L, 20_000L, 1f, 5_000L))

        // Short and invalid durations never fade.
        assertNull(crossfadeFadeDueMs(0L, 1_000L, 1f, 5_000L))
        assertNull(crossfadeFadeDueMs(-1L, 10_000L, 1f, 5_000L))
        assertEquals(5_000L, crossfadeFadeDueMs(5_000L, 10_000L, Float.NaN, 5_000L))
    }

    @Test
    fun boundedFadeStopsAtHalfOfAnIncomingTrack() {
        assertEquals(5_000L, crossfadeBoundedMs(5_000L, 16_000L, 1f))
        assertEquals(4_000L, crossfadeBoundedMs(5_000L, 8_000L, 1f))
        assertEquals(5_000L, crossfadeBoundedMs(5_000L, 0L, 1f))
        assertEquals(2_000L, crossfadeBoundedMs(5_000L, 8_000L, 2f))
        assertEquals(0L, crossfadeBoundedMs(-100L, 16_000L, 1f))
    }

    @Test
    fun stepCountNeverGoesBelowOneStep() {
        assertEquals(100, crossfadeStepCount(5_000L))
        assertEquals(1, crossfadeStepCount(0L))
        assertEquals(1, crossfadeStepCount(-100L))
        assertEquals(2, crossfadeStepCount(100L))
        assertEquals(1, crossfadeStepCount(5_000L, stepMs = 0L))
        assertEquals(1, crossfadeStepCount(5_000L, stepMs = -10L))
    }
}
