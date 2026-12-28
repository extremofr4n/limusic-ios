package com.simohypers.limusic.expect

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import platform.Foundation.NSLocale
import platform.Foundation.NSUserDefaults
import platform.Foundation.preferredLanguages

actual object LocalAppLocale {
    private const val LANG_KEY = "AppleLanguages"

    private val LocalLocale = staticCompositionLocalOf { NSLocale.preferredLanguages.first() as String }

    actual val current: String
        @Composable get() = LocalLocale.current

    @Composable
    actual fun Provider(
        value: String?,
        content: @Composable () -> Unit,
    ) {
        val locale =
            remember(value) {
                if (value == null) {
                    NSUserDefaults.standardUserDefaults.removeObjectForKey(LANG_KEY)
                } else {
                    NSUserDefaults.standardUserDefaults.setObject(arrayListOf(value), LANG_KEY)
                }
                NSLocale.preferredLanguages.first() as String
            }
        CompositionLocalProvider(LocalLocale provides locale) {
            content()
        }
    }
}
