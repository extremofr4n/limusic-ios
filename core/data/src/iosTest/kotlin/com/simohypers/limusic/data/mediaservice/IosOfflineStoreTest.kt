@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.simohypers.limusic.data.mediaservice

import kotlin.test.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import platform.Foundation.*
import okio.FileSystem
import okio.Path.Companion.toPath

/** Receipt integrity tests, not proof of AVAsset decoding/background-session behavior. */
class IosOfflineStoreTest {
    @Test fun foregroundArtworkAndStreamingProbeDoNotWaitForIntegrityRecovery() = runBlocking {
        val id = "offline_inventory_lock_fixture"
        val directory = NSTemporaryDirectory().toPath() / NSUUID().UUIDString
        val fs = FileSystem.SYSTEM
        fs.createDirectories(directory)
        fs.write(directory / "$id.m4a") { writeUtf8("fixture") }
        val verifying = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val timedOut = MutableStateFlow(false)
        val recovery = launch(Dispatchers.IO) {
            IosOfflineStore.migrateLegacy(id, directory) {
                verifying.complete(Unit)
                // Bound the wait even if a regression puts these readers behind the same lock.
                timedOut.value = runBlocking { withTimeoutOrNull(4_000) { release.await() } } == null
                false
            }
        }
        try {
            withTimeout(4_000) { verifying.await() }
            assertFalse(IosOfflineStore.hasCandidate("streamed_song_fixture"))
            assertNull(IosOfflineStore.artworkPathFor("https://example.invalid/artwork"))
            assertFalse(timedOut.value, "Foreground reads waited for the offline integrity lock")
        } finally {
            release.complete(Unit)
            recovery.join()
            IosOfflineStore.remove(id)
            fs.deleteRecursively(directory)
        }
    }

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
    @Test fun decodedTimingIsBoundToTheVerifiedFileAndCannotSurviveReplacement() {
        val id = "offline_timing_identity_fixture"
        val held = mutableListOf<String>()
        val fs = FileSystem.SYSTEM
        IosOfflineStore.remove(id)
        try {
            fun commit(payload: String) {
                val partial = IosOfflineStore.file(id, "part")
                fs.write(partial) { writeUtf8(payload) }
                IosOfflineStore.commit(id, partial)
            }
            commit("first file")
            val original = assertNotNull(IosOfflineStore.acquireForPlayback(id))
            held += original.path
            assertNull(original.decodedEndMs)
            val identity = assertNotNull(original.identity)
            IosOfflineStore.storeDecodedEndpoint(id, identity, 126_826)
            val cached = assertNotNull(IosOfflineStore.acquireForPlayback(id))
            held += cached.path
            assertEquals(126_826L, cached.decodedEndMs)

            commit("new file")
            IosOfflineStore.storeDecodedEndpoint(id, identity, 126_826)
            val replaced = assertNotNull(IosOfflineStore.acquireForPlayback(id))
            held += replaced.path
            assertNotEquals(identity, replaced.identity)
            assertNull(replaced.decodedEndMs)
            assertEquals("first file", fs.read(original.path.toPath()) { readUtf8() })
        } finally {
            held.forEach(IosOfflineStore::release)
            IosOfflineStore.remove(id)
        }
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
