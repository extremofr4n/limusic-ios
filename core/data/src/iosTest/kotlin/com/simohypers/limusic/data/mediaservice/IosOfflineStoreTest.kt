package com.simohypers.limusic.data.mediaservice

import kotlin.test.*
import okio.FileSystem

/** Receipt integrity tests, not proof of AVAsset decoding/background-session behavior. */
class IosOfflineStoreTest {
    @Test fun partialFilesNeverResolveAndReceiptsDetectLaterCorruption() {
        val id = "offline_integrity_test_fixture"
        val fs = FileSystem.SYSTEM
        IosOfflineStore.remove(id)
        try {
            val partial = IosOfflineStore.file(id, "part")
            fs.write(partial) { writeUtf8("fixture-payload") }
            assertNull(IosOfflineStore.pathFor(id))
            IosOfflineStore.commit(id, partial)
            assertNotNull(IosOfflineStore.pathFor(id))
            fs.write(IosOfflineStore.file(id, "m4a")) { writeUtf8("corrupt-payload") }
            assertNull(IosOfflineStore.pathFor(id))
        } finally { IosOfflineStore.remove(id) }
        assertNull(IosOfflineStore.pathFor(id))
    }
}
