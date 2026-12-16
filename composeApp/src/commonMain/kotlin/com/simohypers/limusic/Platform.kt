package com.simohypers.limusic

sealed class Platform {
    object Android : Platform()
    object iOS : Platform()
    object Desktop : Platform()

    fun osName(): String = when (this) {
        Android -> "android"
        iOS -> "iOS"
        Desktop -> "desktop"
    }
}

expect fun getPlatform(): Platform

/** Installed by the iOS host; the diagnostics screen is presented on the UI thread. */
internal var openPlaybackDurationDiagnostics: (() -> Unit)? = null

/** Phone maker, model and OS version, for the App log export. */
expect fun deviceSummary(): String
