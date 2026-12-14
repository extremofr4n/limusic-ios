// SPDX-License-Identifier: GPL-3.0-only
package com.simohypers.limusic.common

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
