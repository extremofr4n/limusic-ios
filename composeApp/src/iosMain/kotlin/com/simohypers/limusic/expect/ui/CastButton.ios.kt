@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    androidx.compose.ui.ExperimentalComposeUiApi::class,
)

package com.simohypers.limusic.expect.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.colorspace.connect
import androidx.compose.ui.viewinterop.UIKitInteropInteractionMode
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import kotlinx.cinterop.readValue
import platform.AVKit.AVRoutePickerView
import platform.CoreGraphics.CGRectZero
import platform.UIKit.UIColor

/**
 * System audio routing, not a Google Cast session. The picker routes the existing playback
 * session, so it must not replace the player, queue, or Now Playing command handlers.
 */
@Composable
actual fun PlatformCastButton(
    modifier: Modifier,
    tint: Color,
) {
    UIKitView(
        factory = { createAudioRoutePicker(tint) },
        modifier = modifier,
        update = { it.tintColor = tint.routePickerColor() },
        // Let UIKit handle the button tap and its localized accessibility rather than
        // delaying native touches for Compose gesture arbitration in the output sheet.
        properties = UIKitInteropProperties(
            interactionMode = UIKitInteropInteractionMode.NonCooperative,
            isNativeAccessibilityEnabled = true,
        ),
    )
}

// Availability means that the system picker can be presented, not that a receiver was found.
actual fun isPlatformCastAvailable(): Boolean = true

internal fun createAudioRoutePicker(tint: Color): AVRoutePickerView =
    AVRoutePickerView(frame = CGRectZero.readValue()).apply {
        prioritizesVideoDevices = false
        backgroundColor = UIColor.clearColor
        tintColor = tint.routePickerColor()
        // Keep Apple's activeTintColor/selected-state presentation and localized route list.
    }

internal fun Color.routePickerColor(): UIColor {
    // Convert the RGB components directly. Packing the result into an sRGB Compose Color
    // would round the converted RGB and the original alpha to 8 bits per component.
    val rgb = colorSpace.connect(ColorSpaces.Srgb).transform(red, green, blue)
    return UIColor(red = rgb[0].toDouble(), green = rgb[1].toDouble(),
        blue = rgb[2].toDouble(), alpha = alpha.toDouble())
}

@Composable
actual fun rememberCastReceivers(discover: Boolean): CastReceivers =
    remember {
        CastReceivers(
            receivers = emptyList(),
            connect = {},
            disconnect = {},
        )
    }
