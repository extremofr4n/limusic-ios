package com.simohypers.limusic.expect

internal expect suspend fun shareDocument(name: String, bytes: ByteArray): Boolean
