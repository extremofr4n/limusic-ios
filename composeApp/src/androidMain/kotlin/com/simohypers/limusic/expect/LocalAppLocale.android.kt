package com.simohypers.limusic.expect

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import java.util.Locale

actual object LocalAppLocale {
    actual val current: String
        @Composable get() = LocalConfiguration.current.locales[0].toLanguageTag()

    @Composable
    actual fun Provider(
        value: String?,
        content: @Composable () -> Unit,
    ) {
        val context = LocalContext.current
        val configuration = LocalConfiguration.current
        val locale =
            remember(configuration, value) {
                value?.let { Locale.forLanguageTag(it.replace('_', '-')) }
                    ?: if (configuration.locales.isEmpty) Locale.getDefault() else configuration.locales[0]
            }
        val localizedConfiguration =
            remember(configuration, locale) {
                Locale.setDefault(locale)
                Configuration(configuration).apply { setLocale(locale) }
            }
        val newContext: Context? =
            remember(context, configuration, localizedConfiguration) {
                if (localizedConfiguration != configuration) {
                    object : ContextWrapper(context) {
                        private val localizedResources: Resources =
                            context.createConfigurationContext(localizedConfiguration).resources

                        override fun getResources(): Resources = localizedResources
                    }
                } else {
                    null
                }
            }
        if (newContext != null) {
            CompositionLocalProvider(
                LocalContext provides newContext,
                LocalConfiguration provides localizedConfiguration,
            ) {
                content()
            }
        } else {
            content()
        }
    }
}
