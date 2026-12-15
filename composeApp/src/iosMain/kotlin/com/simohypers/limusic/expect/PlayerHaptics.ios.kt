package com.simohypers.limusic.expect

import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlin.time.Duration.Companion.milliseconds
import platform.UIKit.UIImpactFeedbackGenerator
import platform.UIKit.UIImpactFeedbackStyle
import platform.UIKit.UINotificationFeedbackGenerator
import platform.UIKit.UINotificationFeedbackType
import platform.UIKit.UISelectionFeedbackGenerator

private var lastFeedback: TimeMark? = null
private val impact by lazy { UIImpactFeedbackGenerator(style = UIImpactFeedbackStyle.UIImpactFeedbackStyleLight) }
private val selectionChange by lazy { UISelectionFeedbackGenerator() }

// UI callers run on the main thread. A burst of transport taps shares one feedback pulse.
private fun canEmit(): Boolean {
    if (lastFeedback?.elapsedNow()?.let { it < 100.milliseconds } == true) return false
    lastFeedback = TimeSource.Monotonic.markNow()
    return true
}

internal actual fun playControlHaptic(selection: Boolean) {
    if (!canEmit()) return
    if (selection) selectionChange.selectionChanged() else impact.impactOccurred()
}


private val notification by lazy { UINotificationFeedbackGenerator() }

internal actual fun playOutcomeHaptic(success: Boolean) {
    if (!canEmit()) return
    val style = if (success) UINotificationFeedbackType.UINotificationFeedbackTypeSuccess
    else UINotificationFeedbackType.UINotificationFeedbackTypeError
    notification.notificationOccurred(style)
}
