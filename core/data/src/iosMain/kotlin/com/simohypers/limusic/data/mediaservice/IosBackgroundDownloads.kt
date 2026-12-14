@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.simohypers.limusic.data.mediaservice

import com.simohypers.limusic.common.canCommitOfflineAudio
import com.simohypers.limusic.domain.data.model.download.DownloadQueue
import kotlinx.coroutines.flow.MutableStateFlow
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
    private var completion: (() -> Unit)? = null
    val queue = MutableStateFlow(DownloadQueue())
    var onChange: (() -> Unit)? = null
    private val session by lazy {
        val configuration = NSURLSessionConfiguration.backgroundSessionConfigurationWithIdentifier(identifier)
        configuration.sessionSendsLaunchEvents = true
        configuration.HTTPMaximumConnectionsPerHost = 2
        NSURLSession.sessionWithConfiguration(configuration, this, NSOperationQueue.mainQueue)
    }
    fun restore(ready: () -> Unit = {}) {
        session.getAllTasksWithCompletionHandler { saved ->
            saved.orEmpty().filterIsInstance<NSURLSessionDownloadTask>().forEach { task ->
                task.taskDescription?.let { id ->
                    if (isSafeOfflineId(id) && IosOfflineStore.expected(id, task.taskIdentifier.toLong()) != null) {
                        tasks[id] = task
                        progress[id] = 0f
                        if (paused) task.suspend() else task.resume()
                    } else task.cancel()
                }
            }
            publish()
            ready()
        }
    }
    fun recordFailure() { failed++; publish() }
    fun receiveEvents(sessionId: String, callback: () -> Unit) {
        if (sessionId != identifier) { callback(); return }
        completion = callback
        restore()
    }
    fun enqueue(id: String, url: String, expected: Long, wifiOnly: Boolean) {
        if (tasks.containsKey(id) || IosOfflineStore.pathFor(id) != null) return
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
    fun remove(id: String) {
        tasks.remove(id)?.cancel()
        progress.remove(id)
        IosOfflineStore.remove(id)
        publish()
    }
    fun setPaused(value: Boolean) {
        paused = value
        tasks.values.forEach { if (value) it.suspend() else it.resume() }
        publish()
    }
    fun activeIds(): List<String> = tasks.keys.toList()
    private fun publish() {
        val total = done + failed + tasks.size
        queue.value = DownloadQueue(done, failed, tasks.size,
            if (total == 0) 0f else (done + progress.values.sum()) / total, paused = paused)
        onChange?.invoke()
    }
    override fun URLSession(session: NSURLSession, downloadTask: NSURLSessionDownloadTask,
        didWriteData: Long, totalBytesWritten: Long, totalBytesExpectedToWrite: Long) {
        val id = downloadTask.taskDescription ?: return
        if (tasks[id] != downloadTask) return
        progress[id] = if (totalBytesExpectedToWrite > 0)
            (totalBytesWritten.toDouble() / totalBytesExpectedToWrite).toFloat().coerceIn(0f, 1f) else 0f
        publish()
    }
    override fun URLSession(session: NSURLSession, downloadTask: NSURLSessionDownloadTask,
        didFinishDownloadingToURL: NSURL) {
        val id = downloadTask.taskDescription ?: return
        val expected = IosOfflineStore.expected(id, downloadTask.taskIdentifier.toLong()) ?: return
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
    override fun URLSession(session: NSURLSession, task: NSURLSessionTask, didCompleteWithError: NSError?) {
        if (didCompleteWithError == null) return
        val id = task.taskDescription ?: return
        if (tasks[id] != task) return
        failed++
        tasks.remove(id)
        progress.remove(id)
        IosOfflineStore.remove(id)
        publish()
    }
    override fun URLSessionDidFinishEventsForBackgroundURLSession(session: NSURLSession) {
        completion?.also { completion = null; it() }
    }
}
