package com.simohypers.limusic.data.mediaservice

import com.simohypers.limusic.common.isSafeOfflineId
import com.simohypers.limusic.data.io.iosDirectory
import okio.FileSystem
import okio.HashingSource
import okio.Path
import okio.Path.Companion.toPath
import okio.blackholeSink
import okio.buffer

/** Receipt is committed LAST. Partial files and files without a valid receipt never play offline. */
internal object IosOfflineStore {
    private val fs = FileSystem.SYSTEM
    private val root by lazy { iosDirectory("offline-audio").toPath() }
    fun file(id: String, suffix: String): Path {
        require(isSafeOfflineId(id))
        return root / "$id.$suffix"
    }
    private fun digest(path: Path): String {
        val hashing = HashingSource.sha256(fs.source(path))
        hashing.buffer().use { it.readAll(blackholeSink()) }
        return hashing.hash.hex()
    }
    fun pending(id: String, task: Long, bytes: Long) {
        fs.write(file(id, "pending")) { writeUtf8("$task|$bytes") }
    }
    fun expected(id: String, task: Long): Long? = runCatching {
        val fields = fs.read(file(id, "pending")) { readUtf8() }.split('|')
        fields[1].toLong().takeIf { fields[0].toLong() == task }
    }.getOrNull()
    fun commit(id: String, partial: Path) {
        val audio = file(id, "m4a")
        fs.atomicMove(partial, audio)
        val bytes = fs.metadata(audio).size ?: error("Missing file size")
        fs.write(file(id, "receipt.tmp")) { writeUtf8("$bytes|${digest(audio)}") }
        fs.atomicMove(file(id, "receipt.tmp"), file(id, "receipt"))
        fs.delete(file(id, "pending"), mustExist = false)
    }
    fun pathFor(id: String): String? {
        if (!isSafeOfflineId(id)) return null
        return runCatching {
            val fields = fs.read(file(id, "receipt")) { readUtf8() }.split('|')
            val path = file(id, "m4a")
            require(fs.metadata(path).size == fields[0].toLong() && digest(path) == fields[1])
            path.toString()
        }.getOrNull()
    }
    fun completed(): List<String> = fs.list(root).filter { it.name.endsWith(".receipt") }
        .map { it.name.removeSuffix(".receipt") }.filter { pathFor(it) != null }
    fun allIds(): List<String> = fs.list(root).map { it.name.substringBefore('.') }
        .filter(::isSafeOfflineId).distinct()
    fun size(): Long = fs.list(root).sumOf { fs.metadata(it).size ?: 0L }
    fun remove(id: String) {
        listOf("pending", "receipt", "receipt.tmp", "part", "m4a").forEach {
            fs.delete(file(id, it), mustExist = false)
        }
    }
}
