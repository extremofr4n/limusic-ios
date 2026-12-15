@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.simohypers.limusic.data.mediaservice

import com.simohypers.limusic.common.OfflineRequestState
import kotlin.test.*
import platform.Foundation.NSSelectorFromString

/** Native unit fixture for relaunched inventories, NOT a real OS process-kill test. */
class IosRestoreInventoryTest {
    @Test fun backgroundSessionDelegateExposesFoundationCallbacks() {
        val delegate = IosBackgroundDownloads.SessionDelegate()
        val selectors = listOf(
            "URLSession:downloadTask:didWriteData:totalBytesWritten:totalBytesExpectedToWrite:",
            "URLSession:downloadTask:didFinishDownloadingToURL:",
            "URLSession:task:didCompleteWithError:",
            "URLSessionDidFinishEventsForBackgroundURLSession:",
        )
        selectors.forEach { selector ->
            assertTrue(delegate.respondsToSelector(NSSelectorFromString(selector)), selector)
        }
    }

    private class Saved(override val videoId: String, override val taskId: Long,
        override val suspended: Boolean) : RestorableTransfer {
        var cancellations = 0
        override fun cancel() { cancellations++ }
    }
    @Test fun activeAndSuspendedRelaunchNeverCreateOrResolveDuplicates() {
        val running = Saved("running_song", 7, false)
        val suspended = Saved("suspended_song", 8, true)
        val nativeIndex = mutableMapOf<String, RestorableTransfer>()
        val requests = OfflineRequestState()
        var resolutions = 0
        var transfers = 0
        fun request(id: String) {
            requests.begin(id, nativeIndex.keys, false)?.let { resolutions++; transfers++ }
        }
        request("running_song") // Before first inventory: must wait.
        repeat(2) {
            restoreTransferInventory(listOf(running, suspended), owns = { _, _ -> true },
                retain = { nativeIndex[requireNotNull(it.videoId)] = it })
            requests.restorationFinished()
            request("running_song")
            request("suspended_song")
        }
        assertEquals(0, resolutions)
        assertEquals(0, transfers)
        assertFalse(requireNotNull(nativeIndex["running_song"]).suspended)
        assertTrue(requireNotNull(nativeIndex["suspended_song"]).suspended)
        assertEquals(0, running.cancellations)
        assertEquals(0, suspended.cancellations)
        request("missing_song") // Prove the fixture can actually start new work.
        assertEquals(1, resolutions)
        assertEquals(1, transfers)
    }
    @Test fun supersededDurableTaskIsRejectedWithoutReplacingCurrentTask() {
        val old = Saved("retry_song", 7, false)
        val current = Saved("retry_song", 8, true)
        val retained = mutableListOf<RestorableTransfer>()
        restoreTransferInventory(listOf(old, current), owns = { _, task -> task == 8L }, retain = { retained += it })
        assertEquals(listOf<RestorableTransfer>(current), retained)
        assertEquals(1, old.cancellations)
        assertEquals(0, current.cancellations)
    }
}
