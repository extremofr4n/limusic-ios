@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.simohypers.limusic.expect.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import platform.UIKit.UIColor
import platform.Foundation.NSThread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/** Native integration checks; requires an Apple simulator/device test runner. */
class AudioRoutePickerTest {
    @Test
    fun audioPickerUsesTransparentBackgroundAndThemeTint() = onMain {
        val tint = Color(0.2f, 0.4f, 0.6f, 0.8f)
        val picker = createAudioRoutePicker(tint)
        assertFalse(picker.prioritizesVideoDevices)
        assertTrue(picker.backgroundColor!!.isEqual(UIColor.clearColor))
        assertTrue(picker.tintColor.isEqual(tint.routePickerColor()))
    }

    @Test
    fun themeColorConversionPreservesAlpha() = onMain {
        // Exercise the UIColor bridge independently of a route/receiver being available.
        val color = Color(0.25f, 0.5f, 0.75f, 0.5f).routePickerColor()
        assertTrue(color.isEqual(UIColor(red = 0.25, green = 0.5, blue = 0.75, alpha = 0.5)))
        val wide = Color(0.3f, 0.4f, 0.6f, 0.5f, ColorSpaces.DisplayP3)
        val srgb = wide.convert(ColorSpaces.Srgb)
        assertTrue(wide.routePickerColor().isEqual(UIColor(
            red = srgb.red.toDouble(), green = srgb.green.toDouble(),
            blue = srgb.blue.toDouble(), alpha = srgb.alpha.toDouble(),
        )))
    }
}

private fun onMain(block: () -> Unit) = runBlocking {
    withContext(Dispatchers.Main.immediate) {
        assertTrue(NSThread.isMainThread)
        block()
    }
}
