@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.simohypers.limusic.data.mediaservice

import com.simohypers.limusic.common.canCommitOfflineAudio
import com.simohypers.limusic.common.OfflineBackgroundEvents
import com.simohypers.limusic.domain.data.model.download.DownloadQueue
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import com.simohypers.limusic.common.shouldResumeOfflineTask
import kotlin.concurrent.Volatile
import platform.AVFoundation.*
import platform.CoreMedia.CMTimeGetSeconds
import com.simohypers.limusic.common.isSafeOfflineId
import platform.Foundation.*
import platform.darwin.NSObject

/** One stable background session. taskDescription stores only the video ID, never credentials. */
object IosBackgroundDownloads {
    const val identifier = "com.simohypers.limusic.offline-audio"
    private val tasks = mutableMapOf<String, NSURLSessionDownloadTask>()
    private val progress = mutableMapOf<String, Float>()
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
        try { session.getAllTasksWithCompletionHandler { saved ->
            worker.launch { state {
                val success = try {
                    class SessionTransfer(val native: NSURLSessionDownloadTask) : RestorableTransfer {
                        override val videoId get() = native.taskDescription
                        override val taskId get() = native.taskIdentifier.toLong()
                        override val suspended get() = native.state == NSURLSessionTaskStateSuspended
                        override fun cancel() { native.cancel() }
                    }
                    val inventory = saved.orEmpty().filterIsInstance<NSURLSessionDownloadTask>().map { SessionTransfer(it) }
                    restoreTransferInventory(inventory,
                        owns = { id, task -> IosOfflineStore.expected(id, task) != null },
                        retain = { transfer ->
                            val id = requireNotNull(transfer.videoId)
                            tasks[id] = (transfer as SessionTransfer).native
                            if (id !in progress) progress[id] = 0f
                            if (transfer.suspended) paused = true
                        },
                    )
                    IosOfflineStore.refreshArtwork()
                    publish()
                    true
                } catch (_: Exception) {
                    com.simohypers.limusic.logger.Logger.e("Offline", "Native inventory restoration failed")
                    false
                }
                finishRestoration(success)
            } }
        } } catch (_: Exception) { finishRestoration(false) }
    }
    private fun finishRestoration(success: Boolean) {
        restoring = false
        val callbacks = readyCallbacks.toList()
        readyCallbacks.clear()
        callbacks.forEach { it(success) }
    }
    fun recordFailure() = state { failed++; publish() }
    fun receiveEvents(sessionId: String, callback: () -> Unit) {
        if (sessionId != identifier) {
            finishEvents(listOf(callback))
            return
        }
        // Install the handler synchronously without taking the validation/store lock.
        finishEvents(completionState { completions.register(callback) })
        worker.launch { restore() }
    }
    fun enqueue(id: String, url: String, expected: Long, wifiOnly: Boolean) = state {
        if (tasks.containsKey(id) || IosOfflineStore.pathFor(id) != null) return@state
        val request = NSMutableURLRequest.requestWithURL(requireNotNull(NSURL.URLWithString(url)))
        request.setAllowsCellularAccess(!wifiOnly)
        val task = session.downloadTaskWithRequest(request)
        task.taskDescription = id
        try { IosOfflineStore.pending(id, task.taskIdentifier.toLong(), expected) }
        catch (error: Exception) { task.cancel(); throw error }
        tasks[id] = task
        progress[id] = 0f
        if (!paused) task.resume()
        publish()
    }
    fun remove(id: String) = state {
        tasks.remove(id)?.cancel()
        progress.remove(id)
        IosOfflineStore.remove(id)
        publish()
    }
    fun setPaused(value: Boolean) = state {
        paused = value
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
            if (total == 0) 0f else (done + progress.values.sum()) / total, paused = paused)
        if (notify) onChange?.invoke()
    }
    private fun updateProgress(downloadTask: NSURLSessionDownloadTask,
        totalBytesWritten: Long, totalBytesExpectedToWrite: Long) = nativeEvent {
        val id = downloadTask.taskDescription ?: return@nativeEvent
        if (tasks[id] != downloadTask) return@nativeEvent
        progress[id] = if (totalBytesExpectedToWrite > 0)
            (totalBytesWritten.toDouble() / totalBytesExpectedToWrite).toFloat().coerceIn(0f, 1f) else 0f
        publish(notify = false)
    }
    private fun finishDownload(downloadTask: NSURLSessionDownloadTask, location: NSURL) = nativeEvent {
        val id = downloadTask.taskDescription ?: return@nativeEvent
        val expected = IosOfflineStore.expected(id, downloadTask.taskIdentifier.toLong())
        if (expected == null) {
            if (tasks[id] == downloadTask) {
                tasks.remove(id); progress.remove(id); failed++; publish()
            }
            return@nativeEvent
        }
        val success = runCatching {
            val partial = IosOfflineStore.file(id, "part")
            val manager = NSFileManager.defaultManager
            manager.removeItemAtPath(partial.toString(), error = null)
            check(manager.moveItemAtURL(location,
                NSURL.fileURLWithPath(partial.toString()), error = null))
            val response = downloadTask.response as? NSHTTPURLResponse
            val actual = okio.FileSystem.SYSTEM.metadata(partial).size ?: 0L
            val asset = AVURLAsset(NSURL.fileURLWithPath(partial.toString()), null)
            val duration = CMTimeGetSeconds(asset.duration)
            val playable = asset.playable && asset.tracksWithMediaType(AVMediaTypeAudio).isNotEmpty() &&
                duration.isFinite() && duration > 0
            check(canCommitOfflineAudio(response?.statusCode?.toInt() ?: 0, expected, actual, playable))
            // The durable task ID is authoritative even if delivery precedes getAllTasks
            // on a background relaunch. Cancellation/retry removes or replaces this record.
            check(IosOfflineStore.expected(id, downloadTask.taskIdentifier.toLong()) == expected)
            IosOfflineStore.commit(id, partial)
        }.isSuccess
        if (success) done++ else {
            failed++
            runCatching { IosOfflineStore.remove(id) }.onFailure {
                com.simohypers.limusic.logger.Logger.e("Offline", "Failed transfer cleanup remains pending")
            }
        }
        tasks.remove(id)
        progress.remove(id)
        publish()
    }
    private fun completeTask(task: NSURLSessionTask, error: NSError?) = nativeEvent {
        completionState { completions.noteTaskEvent() }
        if (error == null) return@nativeEvent
        val id = task.taskDescription ?: return@nativeEvent
        if (tasks[id] != task) return@nativeEvent
        failed++
        tasks.remove(id)
        progress.remove(id)
        IosOfflineStore.remove(id)
        publish()
    }
    private fun finishDelivery() {
        // The serial delegate queue has drained validation/receipt work before this event.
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
