@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.simohypers.limusic.data.mediaservice

import com.simohypers.limusic.common.OFFLINE_FILE_LIMIT
import com.simohypers.limusic.common.offlineTransferProgress
import com.simohypers.limusic.domain.data.model.download.DownloadFailure
import com.simohypers.limusic.logger.Logger
import com.simohypers.limusic.common.OfflineBackgroundEvents
import com.simohypers.limusic.domain.data.model.download.DownloadQueue
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import com.simohypers.limusic.common.shouldResumeOfflineTask
import kotlin.concurrent.Volatile
import com.simohypers.limusic.common.isSafeOfflineId
import platform.Foundation.*
import platform.darwin.NSObject

/** One stable background session. taskDescription stores only the video ID, never credentials. */
object IosBackgroundDownloads {
    const val identifier = "com.simohypers.limusic.offline-audio"
    private val tasks = mutableMapOf<String, NSURLSessionDownloadTask>()
    private val progress = mutableMapOf<String, Float>()
    internal data class Failure(val id: String, val reason: DownloadFailure, val retryable: Boolean)
    internal data class Changes(val active: List<String>, val committed: Set<String>, val failures: List<Failure>)
    private val transferFailures = mutableListOf<Failure>()
    private val committed = mutableSetOf<String>()
    private var latestFailure: DownloadFailure? = null
    private var done = 0
    private var failed = 0
    private var paused = false
    private val lock = NSRecursiveLock()
    private inline fun <T> state(block: () -> T): T {
        lock.lock()
        try { return block() } finally { lock.unlock() }
    }
    private inline fun nativeEvent(block: () -> Unit) {
        try { state(block) } catch (_: Exception) {
            com.simohypers.limusic.logger.Logger.e("Offline", "Native transfer event could not be persisted")
        }
    }
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO +
        CoroutineExceptionHandler { _, _ ->
            com.simohypers.limusic.logger.Logger.e("Offline", "Could not restore native transfer state")
        })
    private var restoring = false
    private var inventoryGeneration = 0L
    private var inventoryTimeout: Job? = null
    private val readyCallbacks = mutableListOf<(Boolean) -> Unit>()
    private val completionLock = NSLock()
    private val completions = OfflineBackgroundEvents()
    private inline fun <T> completionState(block: () -> T): T {
        completionLock.lock()
        try { return block() } finally { completionLock.unlock() }
    }
    private fun finishEvents(callbacks: List<() -> Unit>) {
        if (callbacks.isNotEmpty()) {
            NSOperationQueue.mainQueue.addOperationWithBlock { callbacks.forEach { it() } }
        }
    }
    private val active = MutableStateFlow<List<String>>(emptyList())
    val queue = MutableStateFlow(DownloadQueue())
    @Volatile var onChange: (() -> Unit)? = null
    private val session by lazy {
        val configuration = NSURLSessionConfiguration.backgroundSessionConfigurationWithIdentifier(identifier)
        configuration.sessionSendsLaunchEvents = true
        configuration.HTTPMaximumConnectionsPerHost = 2
        configuration.discretionary = false
        configuration.timeoutIntervalForRequest = 60.0
        configuration.timeoutIntervalForResource = 900.0
        Logger.i("Offline", "session_created id=$identifier")
        val delegateQueue = NSOperationQueue().apply {
            name = "Limusic offline validation"
            maxConcurrentOperationCount = 1
        }
        NSURLSession.sessionWithConfiguration(configuration, SessionDelegate(), delegateQueue)
    }
    fun restore(ready: (Boolean) -> Unit = {}) = state {
        readyCallbacks += ready
        if (restoring) return@state
        restoring = true
        val generation = ++inventoryGeneration
        inventoryTimeout = worker.launch {
            delay(25_000)
            state {
                if (restoring && generation == inventoryGeneration) {
                    Logger.w("Offline", "inventory_timeout")
                    finishRestoration(false)
                }
            }
        }
        Logger.i("Offline", "inventory_requested")
        val previouslyKnown = tasks.toMap()
        try { session.getAllTasksWithCompletionHandler { saved ->
            worker.launch { state inventory@{
                if (!restoring || generation != inventoryGeneration) return@inventory
                val success = try {
                    class SessionTransfer(val native: NSURLSessionDownloadTask) : RestorableTransfer {
                        override val videoId get() = native.taskDescription
                        override val taskId get() = native.taskIdentifier.toLong()
                        override val suspended get() = native.state == NSURLSessionTaskStateSuspended
                        override fun cancel() { native.cancel() }
                    }
                    val inventory = saved.orEmpty().filterIsInstance<NSURLSessionDownloadTask>()
                        .filter { it.state != NSURLSessionTaskStateCompleted && it.state != NSURLSessionTaskStateCanceling }
                        .map { SessionTransfer(it) }
                    val nativeTaskIds = inventory.map { it.taskId }.toSet()
                    previouslyKnown.forEach { (id, task) ->
                        if (tasks[id] == task && task.taskIdentifier.toLong() !in nativeTaskIds) {
                            tasks.remove(id)
                            progress.remove(id)
                            Logger.w("Offline", "inventory_missing id=$id task=${task.taskIdentifier}")
                        }
                    }
                    restoreTransferInventory(inventory,
                        owns = { id, task -> IosOfflineStore.expected(id, task) != null },
                        retain = { transfer ->
                            val id = requireNotNull(transfer.videoId)
                            val task = (transfer as SessionTransfer).native
                            tasks[id] = task
                            val expected = task.countOfBytesExpectedToReceive.takeIf { it > 0 }
                                ?: IosOfflineStore.expected(id, transfer.taskId) ?: 0L
                            progress[id] = offlineTransferProgress(task.countOfBytesReceived, expected)
                            if (transfer.suspended) paused = true
                        },
                    )
                    IosOfflineStore.refreshArtwork()
                    Logger.i("Offline", "inventory_ready native=${inventory.size} retained=${tasks.size}")
                    publish()
                    true
                } catch (failure: Exception) {
                    Logger.e("Offline", "inventory_failed type=${failure::class.simpleName}")
                    false
                }
                finishRestoration(success)
            } }
        } } catch (_: Exception) { finishRestoration(false) }
    }
    private fun finishRestoration(success: Boolean) {
        restoring = false
        inventoryTimeout?.cancel()
        inventoryTimeout = null
        val callbacks = readyCallbacks.toList()
        readyCallbacks.clear()
        callbacks.forEach { it(success) }
    }
    internal fun takeChanges(): Changes = state {
        Changes(tasks.keys.toList(), committed.toSet(), transferFailures.toList()).also {
            transferFailures.clear()
            committed.clear()
        }
    }

    internal fun recordFailure(reason: DownloadFailure) = state {
        failed++
        latestFailure = reason
        publish()
    }
    fun receiveEvents(sessionId: String, callback: () -> Unit) {
        if (sessionId != identifier) {
            finishEvents(listOf(callback))
            return
        }
        Logger.i("Offline", "background_events_received")
        // Install the handler synchronously without taking the validation/store lock.
        finishEvents(completionState { completions.register(callback) })
        worker.launch { restore() }
    }
    internal fun enqueue(id: String, url: String, expected: Long?, wifiOnly: Boolean) = state {
        if (tasks.containsKey(id) || IosOfflineStore.pathFor(id) != null) return@state
        val request = NSMutableURLRequest.requestWithURL(requireNotNull(NSURL.URLWithString(url)))
        request.setAllowsCellularAccess(!wifiOnly)
        request.setValue(DOWNLOAD_USER_AGENT, forHTTPHeaderField = "User-Agent")
        request.setValue("*/*", forHTTPHeaderField = "Accept")
        request.setValue("identity", forHTTPHeaderField = "Accept-Encoding")
        val task = session.downloadTaskWithRequest(request)
        task.taskDescription = id
        try { IosOfflineStore.pending(id, task.taskIdentifier.toLong(), expected ?: 0L, tasks.keys) }
        catch (error: Exception) { task.cancel(); throw error }
        tasks[id] = task
        progress[id] = 0f
        if (!paused) task.resume()
        Logger.i("Offline", "task_scheduled id=$id task=${task.taskIdentifier} wifi_only=$wifiOnly size_known=${expected != null} resumed=${!paused}")
        publish()
    }
    fun remove(id: String) = state {
        tasks.remove(id)?.cancel()
        progress.remove(id)
        transferFailures.removeAll { it.id == id }
        committed.remove(id)
        Logger.i("Offline", "user_removed id=$id")
        try { IosOfflineStore.remove(id) } finally { publish() }
    }
    fun setPaused(value: Boolean) = state {
        paused = value
        Logger.i("Offline", "pause_changed paused=$value active=${tasks.size}")
        tasks.values.forEach {
            if (value && it.state == NSURLSessionTaskStateRunning) it.suspend()
            else if (shouldResumeOfflineTask(value, it.state == NSURLSessionTaskStateSuspended)) it.resume()
        }
        publish()
    }
    fun activeIds(): List<String> = active.value
    private fun publish(notify: Boolean = true) {
        active.value = tasks.keys.toList()
        val total = done + failed + tasks.size
        queue.value = DownloadQueue(done, failed, tasks.size,
            if (total == 0) 0f else (done + failed + progress.values.sum()) / total, paused = paused, latestFailure = latestFailure, trackProgress = progress.toMap())
        if (notify) onChange?.invoke()
    }
    private fun updateProgress(downloadTask: NSURLSessionDownloadTask,
        totalBytesWritten: Long, totalBytesExpectedToWrite: Long) = nativeEvent {
        val id = downloadTask.taskDescription ?: return@nativeEvent
        if (tasks[id] != downloadTask) return@nativeEvent
        if (totalBytesWritten > OFFLINE_FILE_LIMIT) {
            downloadTask.cancel()
            failTransfer(id, DownloadFailure.STORAGE, retryable = false)
            return@nativeEvent
        }
        val expected = totalBytesExpectedToWrite.takeIf { it > 0 }
            ?: IosOfflineStore.expected(id, downloadTask.taskIdentifier.toLong())?.takeIf { it > 0 }
        val previous = progress[id] ?: 0f
        val current = offlineTransferProgress(totalBytesWritten, expected ?: 0L)
        if ((previous == 0f && current > 0f) || (previous * 4).toInt() != (current * 4).toInt()) {
            Logger.i("Offline", "transfer_progress id=$id bytes=$totalBytesWritten percent=${(current * 100).toInt()} size_known=${expected != null}")
        }
        progress[id] = current
        publish(notify = false)
    }

    private fun finishDownload(downloadTask: NSURLSessionDownloadTask, location: NSURL) = nativeEvent {
        val id = downloadTask.taskDescription ?: return@nativeEvent
        val taskId = downloadTask.taskIdentifier.toLong()
        val declared = IosOfflineStore.expected(id, taskId)
        if (declared == null) {
            if (tasks[id] == downloadTask) failTransfer(id, DownloadFailure.STORAGE, retryable = false)
            return@nativeEvent
        }
        val response = downloadTask.response as? NSHTTPURLResponse
        val status = response?.statusCode?.toInt() ?: 0
        if (status != 200) {
            Logger.w("Offline", "http_rejected id=$id task=$taskId status=$status")
            failTransfer(id, DownloadFailure.SERVER, retryable = status in setOf(206, 401, 403, 408, 410) || status in 500..599)
            return@nativeEvent
        }
        val failure = IosOfflineStore.acceptDownload(id, taskId, response?.expectedContentLength ?: -1, location)
        if (failure != null) {
            failTransfer(id, failure, retryable = false)
            return@nativeEvent
        }
        done++
        committed += id
        tasks.remove(id)
        progress.remove(id)
        publish()
    }

    private fun failTransfer(id: String, reason: DownloadFailure, retryable: Boolean) {
        tasks.remove(id)
        progress.remove(id)
        runCatching { IosOfflineStore.discardTransfer(id) }.onFailure {
            Logger.w("Offline", "transfer_cleanup_failed id=$id")
        }
        transferFailures += Failure(id, reason, retryable)
        publish()
    }

    private fun completeTask(task: NSURLSessionTask, error: NSError?) = nativeEvent {
        completionState { completions.noteTaskEvent() }
        val id = task.taskDescription ?: return@nativeEvent
        val taskId = task.taskIdentifier.toLong()
        if (tasks[id] != task && IosOfflineStore.expected(id, taskId) == null) return@nativeEvent
        if (error == null) {
            Logger.w("Offline", "completion_without_file id=$id task=$taskId")
            failTransfer(id, DownloadFailure.INTEGRITY, retryable = false)
        } else {
            val urlError = error.domain == NSURLErrorDomain
            val code = error.code.toInt()
            // NSError descriptions and userInfo can contain the signed URL.
            Logger.w("Offline", "transport_failed id=$id task=$taskId url_error=$urlError code=$code")
            val storage = urlError && code in -3007..-3000
            val retryable = urlError && code in setOf(-1001, -1005)
            failTransfer(id, if (storage) DownloadFailure.STORAGE else DownloadFailure.NETWORK, retryable)
        }
    }

    private const val DOWNLOAD_USER_AGENT =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) " +
            "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1"

    private fun finishDelivery() {
        // The serial delegate queue has drained validation/receipt work before this event.
        Logger.i("Offline", "background_events_drained")
        finishEvents(completionState { completions.drain() })
    }

    // NSURLSession retains this delegate. Use a regular Objective-C instance so the
    // Kotlin singleton can be initialized without allocating an Obj-C subclass.
    internal class SessionDelegate : NSObject(), NSURLSessionDownloadDelegateProtocol {
        override fun URLSession(
            session: NSURLSession,
            downloadTask: NSURLSessionDownloadTask,
            didWriteData: Long,
            totalBytesWritten: Long,
            totalBytesExpectedToWrite: Long,
        ) = updateProgress(downloadTask, totalBytesWritten, totalBytesExpectedToWrite)

        override fun URLSession(session: NSURLSession, downloadTask: NSURLSessionDownloadTask,
            didFinishDownloadingToURL: NSURL) = finishDownload(downloadTask, didFinishDownloadingToURL)

        override fun URLSession(session: NSURLSession, task: NSURLSessionTask, didCompleteWithError: NSError?) =
            completeTask(task, didCompleteWithError)

        override fun URLSessionDidFinishEventsForBackgroundURLSession(session: NSURLSession) = finishDelivery()
    }
}
