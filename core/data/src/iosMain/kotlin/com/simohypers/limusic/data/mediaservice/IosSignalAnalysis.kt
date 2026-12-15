package com.simohypers.limusic.data.mediaservice

import com.simohypers.limusic.logger.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.Serializable
import kotlin.concurrent.Volatile
import kotlin.coroutines.resume

@Serializable
internal data class SignalMeasurement(
    val integratedLufs: Double,
    val samplePeak: Double,
    val leadingSeconds: Double,
    val trailingSeconds: Double,
    val trackGainDb: Double? = null,
    val albumGainDb: Double? = null,
) {
    fun isValid(): Boolean = integratedLufs in -70.0..12.0 && samplePeak in 0.0001..2.0 &&
        leadingSeconds in 0.0..1800.0 && trailingSeconds in 0.0..1800.0
}

typealias SignalAnalyzer = (String, (Double, Double, Double, Double, Double, Double) -> Unit) -> Unit

object IosSignalAnalysis {
    @Volatile private var analyzer: SignalAnalyzer? = null
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val slot = Mutex()

    fun install(analyzer: SignalAnalyzer) {
        this.analyzer = analyzer
    }

    /** Analysis is limited to one independent lease. Playback and download completion never await it. */
    internal fun request(id: String) {
        val analyze = analyzer ?: return
        if (!slot.tryLock()) return
        worker.launch {
            var lease: String? = null
            try {
                val identity = IosOfflineStore.analysisIdentity(id) ?: return@launch
                if (IosOfflineStore.signalMeasurement(id) != null) return@launch
                val path = IosOfflineStore.acquire(id) ?: return@launch
                lease = path
                val report = suspendCancellableCoroutine { continuation ->
                    analyze(path) { lufs, peak, leading, trailing, track, album ->
                        if (continuation.isActive) continuation.resume(SignalMeasurement(
                            lufs, peak, leading, trailing, track.takeIf { it in -36.0..36.0 }, album.takeIf { it in -36.0..36.0 },
                        ))
                    }
                }
                if (report.isValid()) IosOfflineStore.storeSignalMeasurement(id, identity, report)
            } catch (failure: Exception) {
                Logger.w("OfflineAudio", "analysis_unavailable type=${failure::class.simpleName}")
            } finally {
                runCatching { lease?.let(IosOfflineStore::release) }
                slot.unlock()
            }
        }
    }
}
