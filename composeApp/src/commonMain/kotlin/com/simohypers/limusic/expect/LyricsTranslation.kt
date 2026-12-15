package com.simohypers.limusic.expect

internal expect suspend fun translateLyricsOnDevice(language: String, lines: List<String>): List<String>?
