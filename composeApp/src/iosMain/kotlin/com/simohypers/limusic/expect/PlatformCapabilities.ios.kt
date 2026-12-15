package com.simohypers.limusic.expect

/**
 * iOS runs on AVPlayer. The equalizer is a native ten-band DSP attached to each item through an
 * `MTAudioProcessingTap`; downloads are app-level files played back from disk. Crossfade uses one standby deck.
 * iOS volume normalization uses track metadata and attenuation. The backup archive is Android-only.
 */
actual object PlatformCapabilities {
    actual val downloads: Boolean = true
    actual val equalizer: Boolean = true
    actual val crossfade: Boolean = true
    actual val volumeNormalization: Boolean = true
    actual val storageStats: Boolean = true
    actual val backupRestore: Boolean = false
    actual val systemEqualizer: Boolean = false
}
