package com.simohypers.limusic.expect

/** Integration candidate capabilities. Native/device acceptance is tracked in INTEGRATED-VALIDATION.md. */
actual object PlatformCapabilities {
    actual val downloads: Boolean = true
    actual val equalizer: Boolean = true
    actual val crossfade: Boolean = true
    actual val volumeNormalization: Boolean = false
    actual val storageStats: Boolean = true
    actual val backupRestore: Boolean = false
    actual val systemEqualizer: Boolean = false
}
