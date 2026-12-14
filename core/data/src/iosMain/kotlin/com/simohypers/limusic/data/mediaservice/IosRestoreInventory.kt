package com.simohypers.limusic.data.mediaservice

/** Restoration deliberately has no resolver, task factory or resume operation in its interface. */
internal interface RestorableTransfer {
    val videoId: String?
    val taskId: Long
    val suspended: Boolean
    fun cancel()
}
internal fun restoreTransferInventory(
    saved: List<RestorableTransfer>,
    owns: (String, Long) -> Boolean,
    retain: (RestorableTransfer) -> Unit,
) {
    saved.forEach { task ->
        val id = task.videoId
        if (id != null && com.simohypers.limusic.common.isSafeOfflineId(id) && owns(id, task.taskId))
            retain(task)
        else task.cancel()
    }
}
