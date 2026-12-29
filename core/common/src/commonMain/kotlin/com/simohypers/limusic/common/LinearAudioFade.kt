// SPDX-License-Identifier: GPL-3.0-only
package com.simohypers.limusic.common

import kotlin.math.pow

/** Matches Android's linear (1-t,t) ramp; master/sleep gains are applied to both decks. */
fun linearAudioGains(fraction: Double, master: Float): Pair<Float, Float> {
    if (!fraction.isFinite() || !master.isFinite()) return 0f to 0f
    val t = fraction.coerceIn(0.0, 1.0).toFloat()
    val gain = master.coerceIn(0f, 1f)
    return gain * (1f - t) to gain * t
}

fun boundedAudioFadeMs(requested: Int, outgoingMs: Long, incomingMs: Long): Long =
    if (outgoingMs <= 0 || incomingMs <= 0) 0 else
        minOf(requested.coerceIn(1_000, 10_000).toLong(), outgoingMs / 2, incomingMs / 2)


/** YouTube supplies loudness relative to its reference. Attenuation preserves headroom. */
fun playbackLoudnessGain(relativeLoudnessDb: Float?, targetOffsetDb: Int): Float {
    if (relativeLoudnessDb == null || relativeLoudnessDb !in -20f..20f) return 1f
    val changeDb = (LOUDNESS_TARGET_LUFS + targetOffsetDb.coerceIn(-12, 0) - (relativeLoudnessDb + YOUTUBE_LOUDNESS_REFERENCE_LUFS)).coerceIn(-24f, 0f)
    return 10f.pow(changeDb / 20f)
}


/** Adapts the overlap to measured boundary silence and loudness. No tempo or beat alignment. */
fun silenceAwareFadeMs(
    leadingSeconds: Double,
    trailingSeconds: Double,
    loudnessDifference: Double,
): Long {
    if (!leadingSeconds.isFinite() || !trailingSeconds.isFinite() || !loudnessDifference.isFinite()) return 0
    val quietMs = (leadingSeconds.coerceIn(0.0, 3.0) + trailingSeconds.coerceIn(0.0, 4.0)) * 1000
    val bodyMs = if (loudnessDifference < 5.0) 2300 else 900
    return (quietMs + bodyMs).toLong().coerceIn(800, 7000)
}

/** A conservative integrated-loudness gain. Positive gain is deferred to a true-peak limiter. */
fun measuredTrackGain(lufs: Double, samplePeak: Double, targetLufs: Double): Float {
    if (lufs !in -70.0..12.0 || samplePeak !in 0.0001..2.0 || !targetLufs.isFinite()) return 1f
    val db = (targetLufs - lufs).coerceIn(-36.0, 0.0)
    val peakLimit = 0.89 / samplePeak
    return minOf(kotlin.math.exp(db * kotlin.math.ln(10.0) / 20.0), peakLimit).toFloat().coerceIn(0f, 1f)
}


/** ReplayGain tags already encode the gain relative to their mastering reference. */
fun taggedReplayGain(gainDb: Double, samplePeak: Double, targetOffset: Int): Float {
    if (gainDb !in -36.0..36.0 || samplePeak !in 0.0001..2.0) return 1f
    val attenuation = (gainDb + targetOffset.coerceIn(-12, 0)).coerceIn(-36.0, 0.0)
    return minOf(kotlin.math.exp(attenuation * kotlin.math.ln(10.0) / 20.0), 0.89 / samplePeak).toFloat().coerceIn(0f, 1f)
}
