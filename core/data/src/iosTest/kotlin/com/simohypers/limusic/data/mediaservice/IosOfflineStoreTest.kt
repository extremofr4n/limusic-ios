@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.simohypers.limusic.data.mediaservice

import kotlin.test.*
import platform.Foundation.*
import okio.FileSystem
import okio.Path.Companion.toPath

/** Receipt integrity tests, not proof of AVAsset decoding/background-session behavior. */
class IosOfflineStoreTest {
    @Test fun generatedMediaDirectoryIsExcludedFromBackup() {
        val root = IosOfflineStore.file("backup_test_fixture", "part").parent!!
        val values = NSURL.fileURLWithPath(root.toString())
            .resourceValuesForKeys(listOf(NSURLIsExcludedFromBackupKey), null)
        val flag = values?.get(NSURLIsExcludedFromBackupKey)
        assertTrue(flag == true || (flag as? NSNumber)?.boolValue == true)
    }
    @Test fun interruptedPromotionAndRetriedTaskRecovery() {
        val id = "offline_recovery_test_fixture"
        IosOfflineStore.remove(id)
        try {
            IosOfflineStore.pending(id, 7, 15)
            assertEquals(15L, IosOfflineStore.expected(id, 7))
            IosOfflineStore.pending(id, 8, 15)
            assertNull(IosOfflineStore.expected(id, 7))
            assertEquals(15L, IosOfflineStore.expected(id, 8))
            FileSystem.SYSTEM.write(IosOfflineStore.file(id, "m4a")) { writeUtf8("fixture-payload") }
            // File move happened, receipt did not: crash recovery must not accept it.
            assertNull(IosOfflineStore.pathFor(id))
            IosOfflineStore.remove(id)
            assertNull(IosOfflineStore.expected(id, 8))
        } finally { IosOfflineStore.remove(id) }
    }
    @Test fun deletingLibraryCopyDoesNotUnlinkPlayingLease() {
        val id = "offline_playback_lease_fixture"
        IosOfflineStore.remove(id)
        var lease: String? = null
        try {
            val partial = IosOfflineStore.file(id, "part")
            FileSystem.SYSTEM.write(partial) { writeUtf8("fixture-payload") }
            IosOfflineStore.commit(id, partial)
            val held = assertNotNull(IosOfflineStore.acquire(id))
            lease = held
            IosOfflineStore.remove(id)
            assertNull(IosOfflineStore.pathFor(id))
            val path = held.toPath()
            assertEquals("fixture-payload", FileSystem.SYSTEM.read(path) { readUtf8() })
            IosOfflineStore.release(held)
            assertFalse(FileSystem.SYSTEM.exists(path))
            lease = null
        } finally { lease?.let(IosOfflineStore::release); IosOfflineStore.remove(id) }
    }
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
