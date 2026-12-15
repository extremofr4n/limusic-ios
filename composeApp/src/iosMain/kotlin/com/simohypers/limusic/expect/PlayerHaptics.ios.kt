package com.simohypers.limusic.expect

import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlin.time.Duration.Companion.milliseconds
import platform.UIKit.UIImpactFeedbackGenerator
import platform.UIKit.UIImpactFeedbackStyle
import platform.UIKit.UISelectionFeedbackGenerator

private var lastFeedback: TimeMark? = null
private val impact by lazy { UIImpactFeedbackGenerator(style = UIImpactFeedbackStyle.UIImpactFeedbackStyleLight) }
private val selectionChange by lazy { UISelectionFeedbackGenerator() }

// UI callers run on the main thread. A burst of transport taps shares one feedback pulse.
internal actual fun playControlHaptic(selection: Boolean) {
    if (lastFeedback?.elapsedNow()?.let { it < 100.milliseconds } == true) return
    lastFeedback = TimeSource.Monotonic.markNow()
    if (selection) selectionChange.selectionChanged() else impact.impactOccurred()
}
