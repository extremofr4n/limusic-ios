@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.simohypers.limusic.expect.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.colorspace.connect
import kotlinx.cinterop.DoubleVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import kotlin.test.Test
import kotlin.test.assertEquals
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
        val color = Color(0.25f, 0.5f, 0.75f, 0.5f)
        // The sRGB Color constructor packs the input into 8-bit channels before bridging.
        assertChannels(color.routePickerColor(), 64f / 255, 128f / 255, 191f / 255, 128f / 255)

        val wide = Color(0.3f, 0.4f, 0.6f, 0.5f, ColorSpaces.DisplayP3)
        val (red, green, blue) = ColorSpaces.DisplayP3.connect(ColorSpaces.Srgb)
            .transform(wide.red, wide.green, wide.blue)
        // Verify the transformed RGB at full precision and the original 10-bit alpha.
        assertChannels(wide.routePickerColor(), red, green, blue, 512f / 1023)
    }
}

private fun assertChannels(color: UIColor, red: Float, green: Float, blue: Float, alpha: Float) = memScoped {
    val actualRed = alloc<DoubleVar>()
    val actualGreen = alloc<DoubleVar>()
    val actualBlue = alloc<DoubleVar>()
    val actualAlpha = alloc<DoubleVar>()
    assertTrue(color.getRed(actualRed.ptr, actualGreen.ptr, actualBlue.ptr, actualAlpha.ptr),
        "UIColor must expose RGB components")
    assertEquals(red.toDouble(), actualRed.value, "red")
    assertEquals(green.toDouble(), actualGreen.value, "green")
    assertEquals(blue.toDouble(), actualBlue.value, "blue")
    assertEquals(alpha.toDouble(), actualAlpha.value, "alpha")
}

private fun onMain(block: () -> Unit) = runBlocking {
    withContext(Dispatchers.Main.immediate) {
        assertTrue(NSThread.isMainThread)
        block()
    }
}
