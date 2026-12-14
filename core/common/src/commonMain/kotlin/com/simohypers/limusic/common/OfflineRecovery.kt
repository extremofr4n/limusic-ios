package com.simohypers.limusic.common

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Owned by the handler's serial dispatcher. No resolution is allowed before restoration. */
class OfflineRequestState {
    private var restored = false
    private var sequence = 0L
    private val pending = mutableMapOf<String, Long>()
    fun restorationFinished() { restored = true }
    fun pendingIds(): Set<String> = pending.keys.toSet()
    fun begin(id: String, active: Collection<String>, completed: Boolean): Long? {
        if (!restored || id in pending || id in active || completed) return null
        return (++sequence).also { pending[id] = it }
    }
    fun owns(id: String, generation: Long): Boolean = pending[id] == generation
    fun cancel(id: String) { pending.remove(id) }
    fun finish(id: String, generation: Long) { if (owns(id, generation)) pending.remove(id) }
}

data class OfflineMetadataResult(val lyrics: Boolean, val artwork: Boolean)

/** Three tries per missing component, 2s/10s backoff; successful components are never fetched again. */
suspend fun retryOfflineMetadata(
    lyrics: suspend () -> Boolean,
    artwork: suspend () -> Boolean,
    pause: suspend (Long) -> Unit = { delay(it) },
): OfflineMetadataResult {
    suspend fun attempt(fetch: suspend () -> Boolean): Boolean = try { fetch() }
    catch (cancelled: CancellationException) { throw cancelled }
    catch (_: Exception) { false }
    var lyricsDone = false
    var artworkDone = false
    for (index in 0..2) {
        if (!lyricsDone) lyricsDone = attempt(lyrics)
        if (!artworkDone) artworkDone = attempt(artwork)
        if (lyricsDone && artworkDone) break
        if (index < 2) pause(if (index == 0) 2_000 else 10_000)
    }
    return OfflineMetadataResult(lyricsDone, artworkDone)
}
