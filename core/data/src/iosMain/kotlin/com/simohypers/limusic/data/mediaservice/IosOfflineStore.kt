@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.simohypers.limusic.data.mediaservice

import com.simohypers.limusic.common.*
import com.simohypers.limusic.data.io.iosDirectory
import com.simohypers.limusic.data.io.iosDocumentsDir
import platform.AVFoundation.*
import platform.CoreMedia.CMTimeGetSeconds
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okio.*
import okio.Path.Companion.toPath
import platform.Foundation.*

/** All callers run on background workers. Lock covers integrity checks, receipts and leases. */
internal object IosOfflineStore {
    private val lock = NSRecursiveLock()
    private val audioRevision = MutableStateFlow(0L)
    val playbackRevision = audioRevision.asStateFlow()
    private inline fun <T> guarded(block: () -> T): T {
        lock.lock()
        try { return block() } finally { lock.unlock() }
    }
    private val fs = FileSystem.SYSTEM
    private var artworkReady = false
    private var artworkIndex: Map<String, String> = emptyMap()
    private val legacyRoot by lazy { iosDocumentsDir().toPath() / "downloads" }
    private val root by lazy {
        val path = iosDirectory("offline-audio").toPath()
        check(NSURL.fileURLWithPath(path.toString()).setResourceValue(true,
            forKey = NSURLIsExcludedFromBackupKey, error = null))
        fs.createDirectories(path / "leases")
        // A new app process has no active AVPlayer leases from the previous process.
        fs.list(path / "leases").forEach { fs.delete(it, mustExist = false) }
        path
    }
    fun file(id: String, suffix: String): Path {
        require(isSafeOfflineId(id))
        return root / "$id.$suffix"
    }
    private fun digest(path: Path): String {
        val hashing = HashingSource.sha256(fs.source(path))
        hashing.buffer().use { it.readAll(blackholeSink()) }
        return hashing.hash.hex()
    }
    private fun reserved(excluding: String? = null): Long = fs.list(root)
        .filter { it.name.endsWith(".pending") && it.name != "$excluding.pending" }
        .sumOf { runCatching { fs.read(it) { readUtf8() }.split('|')[1].toLong() }.getOrDefault(0L) }
    private fun freeBytes(): Long = (NSFileManager.defaultManager
        .attributesOfFileSystemForPath(root.toString(), null)?.get(NSFileSystemFreeSize) as? NSNumber)
        ?.longLongValue ?: 0L
    fun pending(id: String, task: Long, bytes: Long) = guarded {
        require(canReserveOffline(bytes, size(), reserved(id), freeBytes())) { "Offline storage limit reached" }
        fs.write(file(id, "pending.tmp")) { writeUtf8("$task|$bytes") }
        fs.atomicMove(file(id, "pending.tmp"), file(id, "pending"))
    }
    fun expected(id: String, task: Long): Long? = guarded {
        runCatching {
            val fields = fs.read(file(id, "pending")) { readUtf8() }.split('|')
            fields[1].toLong().takeIf { ownsOfflineTransfer(fields[0].toLong(), task) }
        }.getOrNull()
    }
    fun commit(id: String, partial: Path) = guarded {
        val audio = file(id, "m4a")
        fs.atomicMove(partial, audio)
        audioRevision.value++
        writeReceipt(id, audio)
        fs.delete(file(id, "pending"), mustExist = false)
    }
    private fun writeReceipt(id: String, audio: Path) {
        val bytes = fs.metadata(audio).size ?: error("Missing file size")
        fs.write(file(id, "receipt.tmp")) { writeUtf8("$bytes|${digest(audio)}") }
        fs.atomicMove(file(id, "receipt.tmp"), file(id, "receipt"))
    }

    private fun verifiedPath(id: String): String? {
        if (!isSafeOfflineId(id)) return null
        return runCatching {
            val fields = fs.read(file(id, "receipt")) { readUtf8() }.split('|')
            val path = file(id, "m4a")
            require(fs.metadata(path).size == fields[0].toLong() && digest(path) == fields[1])
            path.toString()
        }.getOrNull()
    }
    fun pathFor(id: String): String? = guarded {
        if (!isSafeOfflineId(id)) return@guarded null
        migrateLegacy(id, legacyRoot)
        verifiedPath(id)
    }

    /** A possible local source. Acquisition still verifies the receipt before AVPlayer sees it. */
    fun hasCandidate(id: String): Boolean = guarded {
        if (!isSafeOfflineId(id)) return@guarded false
        migrateLegacy(id, legacyRoot)
        fs.exists(file(id, "receipt")) && fs.exists(file(id, "m4a"))
    }

    private fun legacyIds(directory: Path): List<String> =
        fs.listOrNull(directory).orEmpty().filter {
            it.name.endsWith(".m4a") && fs.metadata(it).isRegularFile &&
                fs.metadata(it).symlinkTarget == null
        }.map { it.name.removeSuffix(".m4a") }.filter(::isSafeOfflineId)

    internal fun migrateLegacy(
        id: String,
        directory: Path,
        playable: (Path) -> Boolean = ::isPlayableOfflineAudio,
    ) = guarded {
        if (!isSafeOfflineId(id)) return@guarded
        val source = directory / "$id.m4a"
        val metadata = fs.metadataOrNull(source) ?: return@guarded
        if (!metadata.isRegularFile || metadata.symlinkTarget != null) return@guarded
        if (verifiedPath(id) == null) {
            if ((metadata.size ?: 0L) <= 0L || !playable(source)) return@guarded
            // The source stays in place until the receipt is durable. A retry can recover a
            // crash between the atomic promotion and writing the receipt without copying audio.
            val staging = file(id, "legacy-migration")
            try {
                fs.delete(staging, mustExist = false)
                check(NSFileManager.defaultManager.linkItemAtPath(source.toString(), staging.toString(), null))
                fs.atomicMove(staging, file(id, "m4a"))
                writeReceipt(id, file(id, "m4a"))
                check(verifiedPath(id) != null)
                audioRevision.value++
            } finally {
                fs.delete(staging, mustExist = false)
            }
        }
        // A valid canonical copy wins when both previous installations saved this song.
        fs.delete(source, mustExist = false)
    }

    internal fun isPlayableOfflineAudio(path: Path): Boolean {
        val asset = AVURLAsset(NSURL.fileURLWithPath(path.toString()), null)
        val duration = CMTimeGetSeconds(asset.duration)
        return asset.playable && asset.tracksWithMediaType(AVMediaTypeAudio).isNotEmpty() &&
            duration.isFinite() && duration > 0
    }

    /** Stable hard link survives removal/replacement of the library's canonical file. */
    fun acquire(id: String): String? = guarded {
        val source = pathFor(id) ?: return@guarded null
        val lease = root / "leases" / "${NSUUID().UUIDString}.m4a"
        if (NSFileManager.defaultManager.linkItemAtPath(source, lease.toString(), null))
            lease.toString() else null
    }
    fun release(path: String) = guarded {
        val lease = path.toPath()
        require(lease.parent == root / "leases")
        fs.delete(lease, mustExist = false)
    }
    fun completed(): List<String> = guarded {
        legacyIds(legacyRoot).forEach { migrateLegacy(it, legacyRoot) }
        fs.list(root).filter { it.name.endsWith(".receipt") }
            .map { it.name.removeSuffix(".receipt") }.filter { verifiedPath(it) != null }
    }
    fun allIds(): List<String> = guarded {
        val canonicalIds = fs.list(root).filter { !fs.metadata(it).isDirectory }
            .map { it.name.substringBefore('.') }.filter(::isSafeOfflineId)
        (canonicalIds + legacyIds(legacyRoot)).distinct()
    }
    fun size(): Long = guarded {
        (fs.list(root).filter { !fs.metadata(it).isDirectory } + fs.list(root / "leases"))
            .sumOf { fs.metadata(it).size ?: 0L }
    }
    fun remove(id: String) = guarded {
        require(isSafeOfflineId(id))
        audioRevision.value++
        fs.delete(legacyRoot / "$id.m4a", mustExist = false)
        listOf("legacy-migration", "pending", "pending.tmp", "receipt", "receipt.tmp", "part", "m4a", "art", "art.url", "art.tmp", "art.url.tmp")
            .forEach { fs.delete(file(id, it), mustExist = false) }
        refreshArtwork()
    }
    fun saveArtwork(id: String, url: String, source: Path) = guarded {
        val bytes = fs.metadata(source).size ?: 0L
        require(bytes in 1..(2L * 1024 * 1024) && canReserveOffline(bytes, size(), reserved(), freeBytes()))
        require(pathFor(id) != null) // Deletion while optional metadata was fetching wins.
        fs.copy(source, file(id, "art.tmp"))
        fs.atomicMove(file(id, "art.tmp"), file(id, "art"))
        fs.write(file(id, "art.url.tmp")) { writeUtf8(url) }
        fs.atomicMove(file(id, "art.url.tmp"), file(id, "art.url"))
        refreshArtwork()
    }
    fun artworkPathFor(url: String): String? = guarded {
        if (!artworkReady) refreshArtwork()
        artworkIndex[url]?.takeIf {
            val path = NSURL.URLWithString(it)?.path
            path != null && fs.exists(path.toPath())
        }
    }
    fun refreshArtwork() = guarded {
        artworkIndex = fs.list(root).filter { it.name.endsWith(".art.url") }.mapNotNull {
            val id = it.name.removeSuffix(".art.url")
            val art = file(id, "art")
            if (fs.exists(art)) fs.read(it) { readUtf8() } to (NSURL.fileURLWithPath(art.toString()).absoluteString ?: art.toString()) else null
        }.toMap()
        artworkReady = true
    }
}
