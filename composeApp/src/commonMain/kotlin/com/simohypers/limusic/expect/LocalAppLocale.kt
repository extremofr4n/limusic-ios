package com.simohypers.limusic.expect

import androidx.compose.runtime.Composable

/**
 * Compose resources read the platform locale. Android's AppCompatDelegate sets it from the app
 * language; iOS has no per-app locale switch, so resources follow `AppleLanguages`, which this
 * provider writes from the stored app language. Exposing the resulting locale lets the root
 * recreate its resources when the user picks another language.
 */
expect object LocalAppLocale {
    val current: String @Composable get

    @Composable
    fun Provider(value: String?, content: @Composable () -> Unit)
}
