package com.simohypers.limusic.common

import kotlinx.coroutines.runBlocking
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
    @Test fun fullDownloadKeepsSignedParametersAndUsesAuthoritativeLength() {
        val url = "https://media.example/audio?range=0-9&sig=a%2Bb%25&clen=4096&cpn=abc&range=0-99"
        val whole = offlineRequestUrl(url)
        assertEquals("https://media.example/audio?sig=a%2Bb%25&clen=4096&cpn=abc", whole)
        assertEquals(4096L, offlineSignedLength(whole))
        assertEquals("https://media.example/audio", offlineRequestUrl("https://media.example/audio?range=0-9"))
        assertNull(offlineSignedLength("https://media.example/audio?clen=0"))
        assertEquals(4096L, offlineExpectedBytes(null, 4096))
        assertEquals(4096L, offlineExpectedBytes(4096, -1))
        assertNull(offlineExpectedBytes(4096, 2048))
        assertNull(offlineExpectedBytes(null, -1))
        assertNull(offlineExpectedBytes(null, OFFLINE_FILE_LIMIT + 1))
        assertEquals(0f, offlineTransferProgress(1024, -1))
        assertEquals(0.25f, offlineTransferProgress(1024, 4096))
        assertEquals(1f, offlineTransferProgress(8192, 4096))
    }

    @Test fun playlistContinuesPastFailureAndRetryWithBoundedConcurrency() = runBlocking {
        val queue = OfflineRequestState()
        val ids = listOf("failed", "cancelled", "played")
        assertNull(queue.next(active = 0, paused = false))
        queue.restorationFinished()
        assertEquals(ids, queue.admitBatch(ids, emptySet(), emptySet()) { assertEquals(ids, it) }.keys.toList())
        assertNull(queue.next(active = 2, paused = false))
        assertNull(queue.next(active = 0, paused = true))
        val failed = assertNotNull(queue.next(active = 1, paused = false))
        assertEquals("failed", failed.first)
        queue.finish(failed.first, failed.second)
        assertTrue(queue.retryAfterFailure(failed.first, retryable = true))
        assertNotNull(queue.begin(failed.first, emptySet(), completed = false))
        assertFalse(queue.retryAfterFailure(failed.first, retryable = true))
        queue.cancel("cancelled")
        val played = assertNotNull(queue.next(active = 1, paused = false))
        assertEquals("played", played.first)
        queue.finish(played.first, played.second)
        val retried = assertNotNull(queue.next(active = 1, paused = false))
        assertEquals(failed.first, retried.first)
        assertNotEquals(failed.second, retried.second)
        assertFalse(queue.owns(failed.first, failed.second))
        queue.finish(retried.first, retried.second)
        assertNull(queue.next(active = 0, paused = false))
    }

    @Test fun identifiersCannotEscapeStorage() {
        assertTrue(isSafeOfflineId("Video_1-AbC"))
        listOf("../song", "a/b", "", "x\nreceipt", "a.b").forEach { assertFalse(isSafeOfflineId(it)) }
    }
}
