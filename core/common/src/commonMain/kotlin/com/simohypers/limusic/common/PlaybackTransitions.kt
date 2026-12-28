package com.simohypers.limusic.common

import kotlin.math.pow

/** Integrated loudness volume stabilization brings songs down to, YouTube's and Spotify's reference. */
const val LOUDNESS_TARGET_LUFS = -14f

/**
 * What YouTube's `loudnessDb` is relative to. Undocumented: measured with ffmpeg's `ebur128` on the
 * decoded audio of 20 tracks, every one at `loudnessDb - 7` LUFS within 0.07 dB.
 */
const val YOUTUBE_LOUDNESS_REFERENCE_LUFS = -7f

/**
 * Volume stabilization's gain for a song with YouTube's `loudnessDb`, as a linear factor: a song
 * louder than [LOUDNESS_TARGET_LUFS] is turned down to it, a quieter one is left as it is, as
 * YouTube does. With no peak data a lift could only be made safe by a limiter, so there is none.
 * No value, or one outside ±20 dB, leaves the song as it is.
 */
fun loudnessGain(loudnessDb: Float?): Float {
    if (loudnessDb == null || !loudnessDb.isFinite() || loudnessDb !in -20f..20f) return 1f
    val gainDb = LOUDNESS_TARGET_LUFS - (loudnessDb + YOUTUBE_LOUDNESS_REFERENCE_LUFS)
    return 10f.pow(minOf(gainDb, 0f) / 20f)
}

/** Linear crossfade levels for the outgoing and incoming tracks, both in `0f..1f`. */
data class CrossfadeGains(
    val outgoing: Float,
    val incoming: Float,
)

/**
 * Android's linear crossfade ramp: `outgoing = master * (1 - t)`, `incoming = master * t`.
 *
 * Not equal-power: that held the old song within 3 dB of full for the first half, so a long fade
 * sounded like both songs at once. Linear fades audibly from the start, for a ~3 dB dip midway.
 * Invalid inputs return silence instead of producing NaN volumes.
 */
fun linearCrossfadeGains(
    masterVolume: Float,
    progress: Float,
): CrossfadeGains {
    if (!masterVolume.isFinite() || !progress.isFinite()) return CrossfadeGains(0f, 0f)
    val master = masterVolume.coerceIn(0f, 1f)
    val t = progress.coerceIn(0f, 1f)
    return CrossfadeGains(master * (1f - t), master * t)
}

/** How often the crossfade ramp retouches both volumes, in wall-clock milliseconds. */
const val CROSSFADE_STEP_MS = 50L

/**
 * Whether a track transition may crossfade. Every blocker here is the same one Android checks:
 * the user switch, Listen Together's suppression, repeat-one (the track never ends), no next item,
 * a video playing as video on either side, a live broadcast on either side, or an album the user
 * asked to keep continuous.
 */
fun crossfadeEligible(
    crossfadeEnabled: Boolean,
    suppressed: Boolean,
    repeatOne: Boolean,
    hasNext: Boolean,
    currentIsVideo: Boolean,
    nextIsVideo: Boolean,
    currentIsLive: Boolean,
    nextIsLive: Boolean,
    withinAlbum: Boolean,
): Boolean =
    crossfadeEnabled &&
        !suppressed &&
        !repeatOne &&
        hasNext &&
        !currentIsVideo &&
        !nextIsVideo &&
        !currentIsLive &&
        !nextIsLive &&
        !withinAlbum

/**
 * True when both sides of a transition came from the loaded album and "skip album" is on.
 * Requiring both sides keeps the album's last track into an appended radio track crossfading.
 */
fun crossfadeSkipsAlbumTransition(
    skipCrossfadeInAlbum: Boolean,
    albumTrackIds: Set<String>,
    currentMediaId: String?,
    nextMediaId: String?,
): Boolean {
    if (!skipCrossfadeInAlbum || albumTrackIds.isEmpty()) return false
    if (currentMediaId == null || nextMediaId == null) return false
    return currentMediaId in albumTrackIds && nextMediaId in albumTrackIds
}

/**
 * Index the next fade would move into, wrapping to the top only under repeat-all and only when
 * there is more than one track. Null means the album ends here (or repeat-one owns the end).
 */
fun nextCrossfadeIndex(
    currentIndex: Int,
    itemCount: Int,
    repeatAll: Boolean,
): Int? {
    if (currentIndex !in 0 until itemCount) return null
    if (currentIndex + 1 < itemCount) return currentIndex + 1
    if (repeatAll && itemCount > 1) return 0
    return null
}

/**
 * How many wall-clock milliseconds remain before a fade is due, or null when it is not time yet.
 *
 * Mirrors Android's `fadeDue`: never longer than half the track, never before the last
 * `min(configuredDuration, duration / 2)` wall-clock milliseconds. [playbackSpeed] converts media
 * time to wall clock, as the player's clock does at 2x.
 */
fun crossfadeFadeDueMs(
    positionMs: Long,
    durationMs: Long,
    playbackSpeed: Float,
    configuredDurationMs: Long,
): Long? {
    if (durationMs <= 1_000L || positionMs < 0L) return null
    val speed = playbackSpeed.takeIf { it.isFinite() && it >= 0.1f } ?: 1f
    val posWall = (positionMs / speed).toLong()
    val durWall = (durationMs / speed).toLong()
    if (durWall <= 1_000L) return null
    val left = durWall - posWall
    val fade = minOf(configuredDurationMs.coerceAtLeast(0L), durWall / 2)
    return if (left <= fade) left.coerceAtLeast(0L) else null
}

/**
 * Caps a fade at half of the incoming track too: an overlap longer than half of it would still be
 * climbing as the new track reached its own end. An unknown incoming length keeps [fadeMs].
 */
fun crossfadeBoundedMs(
    fadeMs: Long,
    incomingDurationMs: Long,
    playbackSpeed: Float,
): Long {
    val requested = fadeMs.coerceAtLeast(0L)
    if (incomingDurationMs <= 0L) return requested
    val speed = playbackSpeed.takeIf { it.isFinite() && it >= 0.1f } ?: 1f
    val incomingWall = (incomingDurationMs / speed).toLong()
    return minOf(requested, (incomingWall / 2).coerceAtLeast(0L))
}

/** At least one step, so even a zero-length due fade hands control to the incoming track. */
fun crossfadeStepCount(
    fadeMs: Long,
    stepMs: Long = CROSSFADE_STEP_MS,
): Int {
    if (stepMs <= 0L) return 1
    return (fadeMs.coerceAtLeast(0L) / stepMs)
        .coerceAtLeast(1L)
        .coerceAtMost(Int.MAX_VALUE.toLong())
        .toInt()
}
