@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.simohypers.limusic.data.mediaservice

import com.simohypers.limusic.common.canCommitOfflineAudio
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
object IosBackgroundDownloads : NSObject(), NSURLSessionDownloadDelegateProtocol {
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
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var restoring = false
    private val readyCallbacks = mutableListOf<() -> Unit>()
    private val completions = mutableListOf<() -> Unit>()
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
        NSURLSession.sessionWithConfiguration(configuration, this, delegateQueue)
    }
    fun restore(ready: () -> Unit = {}) = state {
        readyCallbacks += ready
        if (restoring) return@state
        restoring = true
        session.getAllTasksWithCompletionHandler { saved ->
            worker.launch { state {
                try {
                    saved.orEmpty().filterIsInstance<NSURLSessionDownloadTask>().forEach { task ->
                        task.taskDescription?.let { id ->
                            if (isSafeOfflineId(id) && IosOfflineStore.expected(id, task.taskIdentifier.toLong()) != null) {
                                tasks[id] = task
                                progress.putIfAbsent(id, 0f)
                                if (task.state == NSURLSessionTaskStateSuspended) paused = true
                                // Observe running/suspended tasks. Restoration NEVER restarts them.
                            } else task.cancel()
                        }
                    }
                    IosOfflineStore.refreshArtwork()
                    publish()
                } finally {
                    restoring = false
                    val callbacks = readyCallbacks.toList()
                    readyCallbacks.clear()
                    callbacks.forEach { it() }
                }
            } }
        }
    }
    fun recordFailure() = state { failed++; publish() }
    fun receiveEvents(sessionId: String, callback: () -> Unit) {
        // UIApplication calls on main. Do not block it behind validation/store locks.
        worker.launch {
            if (sessionId != identifier) {
                NSOperationQueue.mainQueue.addOperationWithBlock { callback() }
            } else {
                state { completions += callback }
                restore()
            }
        }
    }
    fun enqueue(id: String, url: String, expected: Long, wifiOnly: Boolean) = state {
        if (tasks.containsKey(id) || IosOfflineStore.pathFor(id) != null) return@state
        val request = NSMutableURLRequest.requestWithURL(requireNotNull(NSURL.URLWithString(url)))
        request.allowsCellularAccess = !wifiOnly
        val task = session.downloadTaskWithRequest(request)
        task.taskDescription = id
        IosOfflineStore.pending(id, task.taskIdentifier.toLong(), expected)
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
    override fun URLSession(session: NSURLSession, downloadTask: NSURLSessionDownloadTask,
        didWriteData: Long, totalBytesWritten: Long, totalBytesExpectedToWrite: Long) = state {
        val id = downloadTask.taskDescription ?: return@state
        if (tasks[id] != downloadTask) return@state
        progress[id] = if (totalBytesExpectedToWrite > 0)
            (totalBytesWritten.toDouble() / totalBytesExpectedToWrite).toFloat().coerceIn(0f, 1f) else 0f
        publish(notify = false)
    }
    override fun URLSession(session: NSURLSession, downloadTask: NSURLSessionDownloadTask,
        didFinishDownloadingToURL: NSURL) = state {
        val id = downloadTask.taskDescription ?: return@state
        val expected = IosOfflineStore.expected(id, downloadTask.taskIdentifier.toLong()) ?: return@state
        val success = runCatching {
            val partial = IosOfflineStore.file(id, "part")
            val manager = NSFileManager.defaultManager
            manager.removeItemAtPath(partial.toString(), error = null)
            check(manager.moveItemAtURL(didFinishDownloadingToURL,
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
        if (success) done++ else { failed++; IosOfflineStore.remove(id) }
        tasks.remove(id)
        progress.remove(id)
        publish()
    }
    override fun URLSession(session: NSURLSession, task: NSURLSessionTask, didCompleteWithError: NSError?) = state {
        if (didCompleteWithError == null) return@state
        val id = task.taskDescription ?: return@state
        if (tasks[id] != task) return@state
        failed++
        tasks.remove(id)
        progress.remove(id)
        IosOfflineStore.remove(id)
        publish()
    }
    override fun URLSessionDidFinishEventsForBackgroundURLSession(session: NSURLSession) {
        val callbacks = state { completions.toList().also { completions.clear() } }
        // The serial delegate queue has drained validation/receipt work before this event.
        NSOperationQueue.mainQueue.addOperationWithBlock { callbacks.forEach { it() } }
    }
}
