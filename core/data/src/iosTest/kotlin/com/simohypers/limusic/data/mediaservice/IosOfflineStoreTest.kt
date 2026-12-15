@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.simohypers.limusic.data.mediaservice

import kotlin.test.*
import platform.Foundation.*
import okio.FileSystem
import okio.Path.Companion.toPath

/** Receipt integrity tests, not proof of AVAsset decoding/background-session behavior. */
class IosOfflineStoreTest {
    @Test fun migratedLegacyDownloadSurvivesInterruptedPromotionAndReplays() {
        val id = "legacy_download_fixture"
        val fs = FileSystem.SYSTEM
        val directory = NSTemporaryDirectory().toPath() / NSUUID().UUIDString
        val source = directory / "$id.m4a"
        IosOfflineStore.remove(id)
        fs.createDirectories(directory)
        try {
            fs.write(source) { writeUtf8("original-audio") }
            fs.write(IosOfflineStore.file(id, "m4a")) { writeUtf8("interrupted-promotion") }
            IosOfflineStore.migrateLegacy(id, directory) { false }
            assertTrue(fs.exists(source))
            assertNull(IosOfflineStore.pathFor(id))
            IosOfflineStore.migrateLegacy(id, directory) { it == source }
            assertFalse(fs.exists(source))
            val canonical = assertNotNull(IosOfflineStore.pathFor(id)).toPath()
            IosOfflineStore.migrateLegacy(id, directory) { error("Already committed") }
            assertEquals("original-audio", fs.read(canonical) { readUtf8() })
        } finally {
            IosOfflineStore.remove(id)
            fs.deleteRecursively(directory)
        }
    }

    @Test fun independentPlaybackLeasesCleanUpExactlyOnce() {
        val id = "offline_two_leases_fixture"
        val fs = FileSystem.SYSTEM
        val held = mutableListOf<String>()
        IosOfflineStore.remove(id)
        try {
            val partial = IosOfflineStore.file(id, "part")
            fs.write(partial) { writeUtf8("fixture-payload") }
            IosOfflineStore.commit(id, partial)
            repeat(2) { held += assertNotNull(IosOfflineStore.acquire(id)) }
            assertNotEquals(held[0], held[1])
            IosOfflineStore.remove(id)
            IosOfflineStore.release(held[0])
            IosOfflineStore.release(held[0]) // Idempotent cleanup, including cancellation.
            assertFalse(fs.exists(held[0].toPath()))
            assertTrue(fs.exists(held[1].toPath()))
            IosOfflineStore.release(held[1])
            assertFalse(fs.exists(held[1].toPath()))
        } finally { held.forEach(IosOfflineStore::release); IosOfflineStore.remove(id) }
    }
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
