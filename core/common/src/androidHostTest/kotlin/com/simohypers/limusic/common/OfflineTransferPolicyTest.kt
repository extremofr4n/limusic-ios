package com.simohypers.limusic.common

import kotlin.test.*

class OfflineTransferPolicyTest {
    @Test fun storageBudgetIncludesReservationsAndFreeSpace() {
        assertTrue(canReserveOffline(1024, 0, 0, OFFLINE_FREE_RESERVE + 1024))
        assertFalse(canReserveOffline(1024, 0, 0, OFFLINE_FREE_RESERVE))
        assertFalse(canReserveOffline(1024, OFFLINE_STORE_LIMIT - 512, 0, Long.MAX_VALUE))
        assertFalse(canReserveOffline(1024, 0, OFFLINE_STORE_LIMIT - 512, Long.MAX_VALUE))
        assertFalse(canReserveOffline(OFFLINE_FILE_LIMIT + 1, 0, 0, Long.MAX_VALUE))
        assertFalse(canReserveOffline(Long.MAX_VALUE, 0, 0, Long.MAX_VALUE))
        assertFalse(canReserveOffline(1, -1, 0, Long.MAX_VALUE))
    }
    @Test fun cancellationAndRetryInvalidateOldTaskCallbacks() {
        assertTrue(ownsOfflineTransfer(7, 7))
        assertFalse(ownsOfflineTransfer(null, 7)) // cancelled
        assertFalse(ownsOfflineTransfer(8, 7)) // retry uses a new native task
        assertTrue(ownsOfflineTransfer(8, 8))
        assertFalse(ownsOfflineTransfer(-1, -1))
    }
    @Test fun onlyExplicitResumeCanResumeSuspendedTasks() {
        assertFalse(shouldResumeOfflineTask(false, false)) // running: never restart
        assertFalse(shouldResumeOfflineTask(true, true))
        assertTrue(shouldResumeOfflineTask(false, true))
    }
    @Test fun onlyCompletePlayableResponsesCanCommit() {
        assertTrue(canCommitOfflineAudio(200, 4096, 4096, true))
        assertFalse(canCommitOfflineAudio(206, 4096, 4096, true))
        assertFalse(canCommitOfflineAudio(403, 4096, 4096, true))
        assertFalse(canCommitOfflineAudio(200, 4096, 4000, true))
        assertFalse(canCommitOfflineAudio(200, -1, 4096, true))
        assertFalse(canCommitOfflineAudio(200, 4096, 4096, false))
        assertFalse(canCommitOfflineAudio(200, 0, 0, true))
    }
    @Test fun identifiersCannotEscapeStorage() {
        assertTrue(isSafeOfflineId("Video_1-AbC"))
        listOf("../song", "a/b", "", "x\nreceipt", "a.b").forEach { assertFalse(isSafeOfflineId(it)) }
    }
}
