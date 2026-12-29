package com.simohypers.limusic.media3.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.simohypers.limusic.common.LOUDNESS_TARGET_LUFS as SharedLoudnessTargetLufs
import com.simohypers.limusic.common.YOUTUBE_LOUDNESS_REFERENCE_LUFS as SharedYoutubeLoudnessReferenceLufs
import com.simohypers.limusic.common.loudnessGain as sharedLoudnessGain
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.pow

/** Integrated loudness volume stabilization brings songs down to, YouTube's and Spotify's reference. */
const val LOUDNESS_TARGET_LUFS = SharedLoudnessTargetLufs

/** What YouTube's `loudnessDb` is relative to: `loudnessDb` 0 is a -7 LUFS master. */
const val YOUTUBE_LOUDNESS_REFERENCE_LUFS = SharedYoutubeLoudnessReferenceLufs

/**
 * Volume stabilization's gain for a song with YouTube's `loudnessDb`, as a linear factor: the song
 * is moved to YouTube's -14 LUFS reference, turned down when louder, left alone when quieter so it
 * never needs a limiter. No value, or one outside ±20 dB, leaves the song as it is.
 *
 * The formula is shared with the iOS player through `core/common` so both platforms level songs
 * identically.
 */
fun loudnessGain(loudnessDb: Float?): Float = sharedLoudnessGain(loudnessDb)

/**
 * Media3 [AudioProcessor] for Volume stabilization, one per player, so in a crossfade each song
 * keeps its own gain, the way each desktop deck carries its own `volume` filter. Android's
 * LoudnessEnhancer sat on the audio session every player shares, so the incoming song's gain hit
 * the outgoing one, and rebuilding it per song played a moment unstabilized (#79, #95).
 *
 * [gainFor] gives the linear gain, never above 1, for the song [song] says the output is on. Both
 * are read fresh on every buffer, so the setting and a late loudness value apply mid-song, ramped
 * over [RAMP_MS] so the step does not click. A new song, or a flush, takes its gain at once: at a
 * gapless join or a seek a ramp would play the start at the wrong level. PCM 16-bit only, like the
 * other processors in the chain.
 */
@UnstableApi
class LoudnessAudioProcessor(
    private val song: () -> String?,
    private val gainFor: (song: String?) -> Float,
) : BaseAudioProcessor() {
    private var channelCount = 0
    private var rampFrames = 1

    /** Whether [appliedSong] and [gain] hold anything yet; false after a flush. */
    private var started = false
    private var appliedSong: String? = null
    private var gain = 1f
    private var targetGain = 1f
    private var gainStep = 0f
    private var rampFramesLeft = 0

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        channelCount = inputAudioFormat.channelCount
        rampFrames = (inputAudioFormat.sampleRate * RAMP_MS / 1000).coerceAtLeast(1)
        return inputAudioFormat
    }

    // isActive() is not overridden, as in EqualizerAudioProcessor: active for PCM 16-bit, and a gain
    // of 1 takes the bulk-copy path, since activity is only reconsidered on configure.

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val id = song()
        val target = gainFor(id).let { if (it.isFinite()) it.coerceIn(0f, 1f) else 1f }
        if (!started || id != appliedSong) {
            started = true
            appliedSong = id
            gain = target
            targetGain = target
            rampFramesLeft = 0
        } else if (target != targetGain) {
            targetGain = target
            rampFramesLeft = rampFrames
            gainStep = (target - gain) / rampFrames
        }

        val output = replaceOutputBuffer(remaining)
        if (gain == 1f && rampFramesLeft == 0) {
            output.put(inputBuffer)
            output.flip()
            return
        }

        inputBuffer.order(ByteOrder.nativeOrder())
        val frameBytes = 2 * channelCount
        while (inputBuffer.remaining() >= frameBytes) {
            if (rampFramesLeft > 0) {
                gain = if (--rampFramesLeft == 0) targetGain else gain + gainStep
            }
            repeat(channelCount) {
                output.putShort((inputBuffer.short * gain).toInt().toShort())
            }
        }
        // Media3 hands over whole frames; this only honours the contract to consume it all.
        while (inputBuffer.hasRemaining()) {
            output.put(inputBuffer.get())
        }

        output.flip()
    }

    override fun onFlush() {
        started = false
    }

    override fun onReset() {
        started = false
        appliedSong = null
        gain = 1f
        targetGain = 1f
        rampFramesLeft = 0
        channelCount = 0
        rampFrames = 1
    }

    private companion object {
        const val RAMP_MS = 50
    }
}
