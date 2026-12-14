package com.simohypers.limusic.common

import kotlin.test.*

class OfflineTransferPolicyTest {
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
