@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.simohypers.limusic.data.mediaservice

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import com.simohypers.limusic.common.*
import com.simohypers.limusic.data.io.iosDirectory
import com.simohypers.limusic.data.io.iosDocumentsDir
import com.simohypers.limusic.domain.data.model.download.DownloadFailure
import com.simohypers.limusic.logger.Logger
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
    private val artworkLock = NSLock()
    private val audioRevision = MutableStateFlow(0L)
    val playbackRevision = audioRevision.asStateFlow()
    private inline fun <T> guarded(block: () -> T): T {
        lock.lock()
        try { return block() } finally { lock.unlock() }
    }
    private inline fun <T> withArtworkLock(block: () -> T): T {
        artworkLock.lock()
        try { return block() } finally { artworkLock.unlock() }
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
    private fun reserved(excluding: String? = null, active: Set<String>? = null): Long = fs.list(root)
        .filter { it.name.endsWith(".pending") && it.name != "$excluding.pending" &&
            (active == null || it.name.removeSuffix(".pending") in active) }
        .sumOf { runCatching { fs.read(it) { readUtf8() }.split('|')[1].toLong().reservation() }.getOrDefault(0L) }
    private fun freeBytes(): Long = (NSFileManager.defaultManager
        .attributesOfFileSystemForPath(root.toString(), null)?.get(NSFileSystemFreeSize) as? NSNumber)
        ?.longLongValue ?: 0L
    private fun Long.reservation(): Long = if (this == 0L) OFFLINE_FILE_LIMIT else this

    fun pending(id: String, task: Long, bytes: Long, active: Set<String>? = null) = guarded {
        require(canReserveOffline(bytes.reservation(), size(), reserved(id, active), freeBytes())) { "Offline storage limit reached" }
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
        writeReceipt(id, audio)
        fs.delete(file(id, "pending"), mustExist = false)
        audioRevision.value++
    }
    /** A download task's temporary URL has to be moved before its delegate returns. */
    fun acceptDownload(id: String, task: Long, responseLength: Long, location: NSURL): DownloadFailure? = guarded {
        val declared = expected(id, task) ?: return@guarded DownloadFailure.STORAGE
        // AVFoundation sees the actual M4A extension even though the file is uncommitted.
        val partial = file(id, "transfer.m4a")
        val actual = runCatching {
            val manager = NSFileManager.defaultManager
            fs.delete(partial, mustExist = false)
            check(manager.moveItemAtURL(location, NSURL.fileURLWithPath(partial.toString()), error = null))
            fs.metadata(partial).size ?: 0L
        }.getOrElse {
            Logger.w("Offline", "staging_failed id=$id task=$task")
            return@guarded DownloadFailure.STORAGE
        }
        val expected = offlineExpectedBytes(declared.takeIf { it > 0 }, responseLength)
        val playable = expected == actual && runCatching { isPlayableOfflineAudio(partial) }.getOrDefault(false)
        Logger.i("Offline", "validation id=$id task=$task bytes=$actual extracted_bytes=$declared response_bytes=$responseLength playable=$playable")
        if (expected == null || !canCommitOfflineAudio(200, expected, actual, playable)) {
            return@guarded DownloadFailure.INTEGRITY
        }
        try {
            commit(id, partial)
            Logger.i("Offline", "receipt_committed id=$id task=$task bytes=$actual")
            null
        } catch (_: Exception) {
            Logger.w("Offline", "receipt_failed id=$id task=$task")
            DownloadFailure.STORAGE
        }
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
    @Serializable
    private data class SignalReceipt(val version: Int = 1, val identity: String, val measurement: SignalMeasurement)

    fun analysisIdentity(id: String): String? = guarded {
        runCatching { fs.read(file(id, "receipt")) { readUtf8() } }.getOrNull()
    }

    fun signalMeasurement(id: String): SignalMeasurement? = guarded {
        val identity = analysisIdentity(id) ?: return@guarded null
        runCatching {
            val sidecar = file(id, "signal.json")
            require((fs.metadata(sidecar).size ?: 0L) in 1..8192)
            Json.decodeFromString<SignalReceipt>(fs.read(sidecar) { readUtf8() })
                .takeIf { it.version == 1 && it.identity == identity && it.measurement.isValid() }
                ?.measurement
        }.getOrNull()
    }

    fun storeSignalMeasurement(id: String, identity: String, measurement: SignalMeasurement) = guarded {
        if (analysisIdentity(id) != identity || !measurement.isValid()) return@guarded
        val temporary = file(id, "signal.tmp")
        try {
            fs.write(temporary) { writeUtf8(Json.encodeToString(SignalReceipt(identity = identity, measurement = measurement))) }
            fs.atomicMove(temporary, file(id, "signal.json"))
        } finally {
            fs.delete(temporary, mustExist = false)
        }
    }

    fun pathFor(id: String): String? = guarded {
        if (!isSafeOfflineId(id)) return@guarded null
        tryMigrateLegacy(id)
        verifiedPath(id)
    }

    /** A probe only. Keeping it outside the integrity lock lets streaming start during recovery.
     * Acquisition verifies the receipt and can migrate a legacy file before AVPlayer sees it.
     */
    fun hasCandidate(id: String): Boolean {
        if (!isSafeOfflineId(id)) return false
        return (fs.exists(file(id, "receipt")) && fs.exists(file(id, "m4a"))) || fs.exists(legacyRoot / "$id.m4a")
    }

    private fun legacyIds(directory: Path): List<String> =
        fs.listOrNull(directory).orEmpty().filter {
            it.name.endsWith(".m4a") && fs.metadataOrNull(it)?.let { file ->
                file.isRegularFile && file.symlinkTarget == null
            } == true
        }.map { it.name.removeSuffix(".m4a") }.filter(::isSafeOfflineId)

    private fun tryMigrateLegacy(id: String) {
        runCatching { migrateLegacy(id, legacyRoot) }.onFailure {
            Logger.w("Offline", "legacy_migration_failed id=$id type=${it::class.simpleName}")
        }
    }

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
    data class TimedLease(val path: String, val identity: String?, val decodedEndMs: Long?)

    /** The verified bytes, timing receipt and lease must all come from the same file revision. */
    fun acquireForPlayback(id: String): TimedLease? = guarded {
        val path = acquire(id) ?: return@guarded null
        val identity = analysisIdentity(id)
        val decodedEndMs = if (identity == null) null else runCatching {
            val sidecar = file(id, "timing")
            require((fs.metadata(sidecar).size ?: 0L) in 1..256)
            val fields = fs.read(sidecar) { readUtf8() }.split('\n')
            require(fields.size == 3 && fields[0] == "1" && fields[1] == identity)
            fields[2].toLong().takeIf { it in 1..3_600_000L }
        }.getOrNull()
        TimedLease(path, identity, decodedEndMs)
    }

    fun storeDecodedEndpoint(id: String, identity: String, endpointMs: Long) = guarded {
        if (endpointMs !in 1..3_600_000L || analysisIdentity(id) != identity) return@guarded
        val temporary = file(id, "timing.tmp")
        try {
            fs.write(temporary) { writeUtf8("1\n$identity\n$endpointMs") }
            fs.atomicMove(temporary, file(id, "timing"))
        } finally {
            fs.delete(temporary, mustExist = false)
        }
    }

    fun release(path: String) = guarded {
        val lease = path.toPath()
        require(lease.parent == root / "leases")
        fs.delete(lease, mustExist = false)
    }
    fun completed(): List<String> {
        legacyIds(legacyRoot).forEach(::tryMigrateLegacy)
        val ids = fs.list(root).filter { it.name.endsWith(".receipt") }.map { it.name.removeSuffix(".receipt") }
        // Verify each receipt under lock so it cannot change, but let playback take a lease
        // between tracks. Browsing and streamed selections do not need this lock at all.
        return ids.filter { id -> guarded { verifiedPath(id) != null } }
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
    /** Terminal cleanup removes only uncommitted transfer files, preserving legacy audio and artwork. */
    fun discardTransfer(id: String) = guarded {
        listOf("pending", "pending.tmp", "part", "transfer.m4a", "receipt.tmp")
            .forEach { fs.delete(file(id, it), mustExist = false) }
        if (!fs.exists(file(id, "receipt"))) fs.delete(file(id, "m4a"), mustExist = false)
    }

    fun remove(id: String) = guarded {
        require(isSafeOfflineId(id))
        audioRevision.value++
        fs.delete(legacyRoot / "$id.m4a", mustExist = false)
        listOf("legacy-migration", "pending", "pending.tmp", "receipt", "receipt.tmp", "part", "transfer.m4a", "m4a", "signal.json", "signal.tmp", "timing", "timing.tmp", "art", "art.url", "art.tmp", "art.url.tmp")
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
    fun artworkPathFor(url: String): String? = withArtworkLock {
        if (!artworkReady) updateArtworkIndex()
        artworkIndex[url]?.takeIf {
            val path = NSURL.URLWithString(it)?.path
            path != null && fs.exists(path.toPath())
        }
    }
    fun refreshArtwork() = withArtworkLock { updateArtworkIndex() }

    private fun updateArtworkIndex() {
        artworkIndex = fs.list(root).filter { it.name.endsWith(".art.url") }.mapNotNull {
            val id = it.name.removeSuffix(".art.url")
            if (!isSafeOfflineId(id)) return@mapNotNull null
            val art = file(id, "art")
            if (!fs.exists(art)) return@mapNotNull null
            runCatching { fs.read(it) { readUtf8() } }.getOrNull()?.let { url ->
                url to (NSURL.fileURLWithPath(art.toString()).absoluteString ?: art.toString())
            }
        }.toMap()
        artworkReady = true
    }
}
