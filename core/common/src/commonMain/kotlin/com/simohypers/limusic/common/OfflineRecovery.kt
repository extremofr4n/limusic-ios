package com.simohypers.limusic.common

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/** Owned by the handler's serial dispatcher. No resolution is allowed before restoration. */
class OfflineRequestState {
    private var restored = false
    private var sequence = 0L
    private val pending = mutableMapOf<String, Long>()
    fun restorationStarted() { restored = false }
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
