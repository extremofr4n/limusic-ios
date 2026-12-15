package com.simohypers.limusic.expect

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import platform.Foundation.NSUUID
import platform.UIKit.UIActivityViewController

internal actual suspend fun shareDocument(name: String, bytes: ByteArray): Boolean {
    val url = withContext(Dispatchers.IO) { writeSharedFile(bytes, "${NSUUID().UUIDString.take(8)}-$name") }
        ?: return false
    return withContext(Dispatchers.Main) {
        if (topViewController() == null) return@withContext false
        present(UIActivityViewController(activityItems = listOf(url), applicationActivities = null))
        true
    }
}
