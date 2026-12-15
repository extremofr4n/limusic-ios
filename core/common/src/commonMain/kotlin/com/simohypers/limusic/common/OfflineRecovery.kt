package com.simohypers.limusic.common

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

const val OFFLINE_LYRICS_PREFERENCE = "ios_offline_lyrics"

/** Owned by the handler's serial dispatcher. No resolution is allowed before restoration. */
class OfflineRequestState {
    private var restored = false
    private var sequence = 0L
    private val pending = mutableMapOf<String, Long>()
    private val retried = mutableSetOf<String>()
    fun restorationStarted() { restored = false }
    fun restorationFinished() { restored = true }
    fun pendingIds(): Set<String> = pending.keys.toSet()
    fun next(active: Int, paused: Boolean): Pair<String, Long>? =
        if (!restored || paused || active >= 2) null
        else pending.entries.firstOrNull()?.let { it.key to it.value }
    fun retryAfterFailure(id: String, retryable: Boolean): Boolean = retryable && retried.add(id)
    fun clearRetry(id: String) { retried.remove(id) }
    fun begin(id: String, active: Collection<String>, completed: Boolean): Long? {
        if (!restored || id in pending || id in active || completed) return null
        return (++sequence).also { pending[id] = it }
    }
    /** The caller serializes admission with removal and reconciliation. */
    suspend fun admitBatch(
        ids: List<String>,
        active: Set<String>,
        completed: Set<String>,
        persist: suspend (List<String>) -> Unit,
    ): Map<String, Long> {
        val claims = linkedMapOf<String, Long>()
        for (id in ids) begin(id, active, id in completed)?.let { claims[id] = it }
        try {
            if (claims.isNotEmpty()) persist(claims.keys.toList())
            return claims
        } catch (failure: Exception) {
            claims.forEach { (id, generation) -> finish(id, generation) }
            throw failure
        }
    }
    fun owns(id: String, generation: Long): Boolean = pending[id] == generation
    fun cancel(id: String) { pending.remove(id); clearRetry(id) }
    fun finish(id: String, generation: Long) { if (owns(id, generation)) pending.remove(id) }
}

/** Pairs UIApplication handlers with serial URLSession delivery for one session. */
class OfflineBackgroundEvents {
    private val callbacks = mutableListOf<() -> Unit>()
    private var taskEvents = false
    private var drainWaitingForRegistration = false

    fun noteTaskEvent() {
        // A new delegate batch supersedes an unclaimed drain from a previous batch.
        drainWaitingForRegistration = false
        taskEvents = true
    }

    fun register(callback: () -> Unit): List<() -> Unit> {
        if (drainWaitingForRegistration) {
            drainWaitingForRegistration = false
            return listOf(callback)
        }
        callbacks += callback
        return emptyList()
    }

    fun drain(): List<() -> Unit> {
        // A duplicate drain without fresh delegate work must not complete the next handler.
        if (callbacks.isEmpty() && taskEvents) drainWaitingForRegistration = true
        taskEvents = false
        return callbacks.toList().also { callbacks.clear() }
    }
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

enum class OfflineRestorePhase { WAITING, RESTORING, READY, FAILED }

/** A retryable barrier. Only a successful inventory + reconciliation opens request creation. */
class OfflineRestorationController(private val requests: OfflineRequestState) {
    private val lock = kotlinx.coroutines.sync.Mutex()
    private val phase = kotlinx.coroutines.flow.MutableStateFlow(OfflineRestorePhase.WAITING)
    val state: kotlinx.coroutines.flow.StateFlow<OfflineRestorePhase> get() = phase
    fun invalidate() {
        requests.restorationStarted()
        phase.value = OfflineRestorePhase.FAILED
    }
    suspend fun awaitReady(): Boolean = state.first {
        it == OfflineRestorePhase.READY || it == OfflineRestorePhase.FAILED
    } == OfflineRestorePhase.READY

    suspend fun recover(
        inventory: suspend () -> Unit,
        reconcile: suspend () -> Unit,
        scheduleMetadata: suspend () -> Unit,
    ): Boolean {
        if (!lock.tryLock()) return false // Coalesce overlapping Resume; no duplicate recovery.
        requests.restorationStarted()
        phase.value = OfflineRestorePhase.RESTORING
        try {
            inventory()
            reconcile()
            scheduleMetadata() // Explicit trigger; never waits for a progress/onChange event.
            requests.restorationFinished()
            phase.value = OfflineRestorePhase.READY
            return true
        } catch (cancelled: CancellationException) {
            phase.value = OfflineRestorePhase.FAILED
            throw cancelled
        } catch (_: Exception) {
            phase.value = OfflineRestorePhase.FAILED
            return false
        } finally { lock.unlock() }
    }
}
