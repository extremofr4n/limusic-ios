package com.simohypers.limusic.expect

/**
 * iOS runs on AVPlayer. The equalizer is a native ten-band DSP attached to each item through an
 * `MTAudioProcessingTap`; downloads are app-level files played back from disk. Crossfade uses one standby deck.
 * Volume levelling and the backup archive remain Android-only.
 */
actual object PlatformCapabilities {
    actual val downloads: Boolean = true
    actual val equalizer: Boolean = true
    actual val crossfade: Boolean = true
    actual val volumeNormalization: Boolean = false
    actual val storageStats: Boolean = true
    actual val backupRestore: Boolean = false
    actual val systemEqualizer: Boolean = false
}
