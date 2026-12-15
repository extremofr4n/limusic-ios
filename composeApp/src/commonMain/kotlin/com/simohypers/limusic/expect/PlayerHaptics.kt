package com.simohypers.limusic.expect

internal const val PLAYER_HAPTICS_KEY = "ios_player_haptics"

internal expect fun playControlHaptic(selection: Boolean)


internal expect fun playOutcomeHaptic(success: Boolean)
