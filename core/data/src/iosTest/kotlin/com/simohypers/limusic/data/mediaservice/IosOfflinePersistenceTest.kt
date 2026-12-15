@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package com.simohypers.limusic.data.mediaservice

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.simohypers.limusic.data.db.MusicDatabase
import com.simohypers.limusic.data.db.Converters
import com.simohypers.limusic.domain.data.entities.SongEntity
import com.simohypers.limusic.domain.data.entities.DownloadState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.runBlocking
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import com.simohypers.limusic.common.OfflineRequestState
import com.simohypers.limusic.domain.data.model.download.DownloadFailure
import okio.ByteString.Companion.decodeBase64
import okio.FileSystem
import okio.Path.Companion.toPath
import kotlin.test.*

/** Real native Room close/reopen, not an in-memory simulation of process recovery. */
class IosOfflinePersistenceTest {
    @Test fun queuedBatchSurvivesDatabaseCloseBeforeAnyTransferStarts() = runBlocking {
        val path = NSTemporaryDirectory() + NSUUID().UUIDString + ".sqlite"
        var database = open(path)
        try {
            database.getDatabaseDao().queueOfflineDownloads(listOf(song("durable_first"), song("durable_later")))
            database.close()
            database = open(path)
            val pending = database.getDatabaseDao().pendingOfflineDownloads()
            assertEquals(setOf("durable_first", "durable_later"), pending.map { it.videoId }.toSet())
            assertTrue(pending.all { it.downloadState == DownloadState.STATE_PREPARING })
        } finally {
            database.close()
            listOf(path, "$path-wal", "$path-shm").forEach {
                NSFileManager.defaultManager.removeItemAtPath(it, null)
            }
        }
    }

    @Test fun batchSurvivesRestartThenContinuesPastCancellationAndTruncation() = runBlocking {
        val files = FileSystem.SYSTEM
        val fixture = assertNotNull(AAC_FIXTURE.decodeBase64())
        val folder = NSTemporaryDirectory().toPath() / NSUUID().UUIDString
        files.createDirectories(folder)
        val path = (folder / "test.sqlite").toString()
        val (missing, cancelled, playable) = List(3) { "offline_${NSUUID().UUIDString}" }
        val ids = listOf(missing, cancelled, playable)
        var database = open(path)
        var lease: String? = null
        fun temporary() = (folder / "response.tmp").also { files.write(it) { write(fixture) } }
        try {
            database.getDatabaseDao().queueOfflineDownloads(ids.map(::song))
            database.close()
            database = open(path)
            val dao = database.getDatabaseDao()
            val requests = OfflineRequestState().apply { restorationFinished() }
            val pending = dao.pendingOfflineDownloads().map { it.videoId }.toSet()
            assertEquals(ids.toSet(), pending)
            requests.admitBatch(ids.filter { it in pending }, emptySet(), emptySet()) {}

            val first = assertNotNull(requests.next(active = 0, paused = false))
            assertEquals(missing, first.first)
            dao.updateDownloadState(DownloadState.STATE_DOWNLOADING, missing)
            IosOfflineStore.pending(missing, 1, fixture.size.toLong() + 1)
            assertEquals(DownloadFailure.INTEGRITY, IosOfflineStore.acceptDownload(
                missing, 1, fixture.size.toLong(), NSURL.fileURLWithPath(temporary().toString()),
            ))
            IosOfflineStore.discardTransfer(missing)
            dao.updateDownloadState(DownloadState.STATE_NOT_DOWNLOADED, missing)
            requests.finish(missing, first.second)
            assertNull(IosOfflineStore.pathFor(missing))

            val next = assertNotNull(requests.next(active = 0, paused = false))
            assertEquals(cancelled, next.first)
            IosOfflineStore.pending(cancelled, 2, fixture.size.toLong())
            requests.cancel(cancelled)
            IosOfflineStore.remove(cancelled)
            dao.updateDownloadState(DownloadState.STATE_NOT_DOWNLOADED, cancelled)
            assertNull(IosOfflineStore.expected(cancelled, 2))

            val final = assertNotNull(requests.next(active = 0, paused = false))
            assertEquals(playable, final.first)
            dao.updateDownloadState(DownloadState.STATE_DOWNLOADING, playable)
            IosOfflineStore.pending(playable, 3, 0)
            assertNull(IosOfflineStore.acceptDownload(
                playable, 3, fixture.size.toLong(), NSURL.fileURLWithPath(temporary().toString()),
            ))
            dao.updateDownloadState(DownloadState.STATE_DOWNLOADED, playable)
            requests.finish(playable, final.second)
            assertNull(requests.next(active = 0, paused = false))
            assertTrue(dao.pendingOfflineDownloads().isEmpty())
            assertEquals(DownloadState.STATE_DOWNLOADED, dao.getSong(playable)?.downloadState)
            assertNull(IosOfflineStore.expected(playable, 3))

            lease = assertNotNull(IosOfflineStore.acquire(playable))
            assertTrue(IosOfflineStore.isPlayableOfflineAudio(lease.toPath()))
            IosOfflineStore.remove(playable)
            assertEquals(fixture, files.read(lease.toPath()) { readByteString() })
        } finally {
            lease?.let(IosOfflineStore::release)
            ids.forEach(IosOfflineStore::remove)
            database.close()
            files.deleteRecursively(folder)
        }
    }

    private fun open(path: String) = Room.databaseBuilder<MusicDatabase>(name = path)
            .addTypeConverter(Converters()).setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO).build()
    private fun song(id: String) = SongEntity(videoId = id, duration = "1:00", durationSeconds = 60,
            isAvailable = true, isExplicit = false, likeStatus = "INDIFFERENT", title = id,
            videoType = "MUSIC_VIDEO_TYPE_ATV", category = null, resultType = null)
}

// Generated 150 ms AAC tone for local AVFoundation validation.
private const val AAC_FIXTURE =
    "AAAAHGZ0eXBNNEEgAAACAE00QSBpc29taXNvMgAAAw5tb292AAAAbG12aGQAAAAAAAAAAAAAAAAAAAPoAAAAlwABAAABAAAAAAAA" +
    "AAAAAAAAAQAAAAAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAACAAACOXRy" +
    "YWsAAABcdGtoZAAAAAMAAAAAAAAAAAAAAAEAAAAAAAAAlwAAAAAAAAAAAAAAAQEAAAAAAQAAAAAAAAAAAAAAAAAAAAEAAAAAAAAA" +
    "AAAAAAAAAEAAAAAAAAAAAAAAAAAAACRlZHRzAAAAHGVsc3QAAAAAAAAAAQAAAJYAAAQAAAEAAAAAAbFtZGlhAAAAIG1kaGQAAAAA" +
    "AAAAAAAAAAAAAFYiAAAQ7FXEAAAAAAAtaGRscgAAAAAAAAAAc291bgAAAAAAAAAAAAAAAFNvdW5kSGFuZGxlcgAAAAFcbWluZgAA" +
    "ABBzbWhkAAAAAAAAAAAAAAAkZGluZgAAABxkcmVmAAAAAAAAAAEAAAAMdXJsIAAAAAEAAAEgc3RibAAAAGpzdHNkAAAAAAAAAAEA" +
    "AABabXA0YQAAAAAAAAABAAAAAAAAAAAAAQAQAAAAAFYiAAAAAAA2ZXNkcwAAAAADgICAJQABAASAgIAXQBUAAAAAAHWMAAB1jAWA" +
    "gIAFE4hW5QAGgICAAQIAAAAgc3R0cwAAAAAAAAACAAAABAAABAAAAAABAAAA7AAAABxzdHNjAAAAAAAAAAEAAAABAAAABQAAAAEA" +
    "AAAoc3RzegAAAAAAAAAAAAAABQAAANsAAADBAAAApQAAAJ0AAAAFAAAAFHN0Y28AAAAAAAAAAQAAAzoAAAAac2dwZAEAAAByb2xs" +
    "AAAAAgAAAAH//wAAABxzYmdwAAAAAHJvbGwAAAABAAAABQAAAAEAAABhdWR0YQAAAFltZXRhAAAAAAAAACFoZGxyAAAAAAAAAABt" +
    "ZGlyYXBwbAAAAAAAAAAAAAAAACxpbHN0AAAAJKl0b28AAAAcZGF0YQAAAAEAAAAATGF2ZjYxLjcuMTAzAAAACGZyZWUAAALrbWRh" +
    "dN4CAExhdmM2MS4xOS4xMDEAAmiqVNLuM/TjznHrnx/jVyZqd2kkkm5ERFgbNcViZ6dCBCFjpF+kdu5THTsliePw363yWa6VmOXV" +
    "2tTtirMlWZJ9bRrZqqMrjJSlUpNKVSk0DA2lgYGBgYGBgYGBgYGBgYGBgYGBgYGBgYGBgYGBgYGBpZZZZZZZZZZZZZZZZZZZZZZZ" +
    "ZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZZeAESmtrK" +
    "da7Je2S70ibJev/6f/3+OtXeo6rn5//rf+/11xd61NP7//1f/n79cXrXDzf/H/9X/7fHWtTqXLDt7SYZBgYGBgYGBgYGBp6/UxXs" +
    "JxbAjIxiNRFRrio+kVH0io+m7iVBvpr4xGX9NeWKg27WPlxKhZvpu+kNUTDM+m4JqEQMYA5uNT8kb0pgJtRGZFGyKN6KN6IPRRAP" +
    "MiijDzIogp5iAhRg88mtKAn4yA10Jip55555/lzcyn5xMoTTAcABFpu2inWuyXtku9T/+l/8/XWtXNOe7+f/7//v9dcXrWpd/9P/" +
    "6f/z9+uL1rqWDL51j4ptxOeTeTK7rJwqDBJUGCQkGCQkqDAwSElXBlBNoSsGoBM1M/tpC5wcH6cjERiioKKgoqIoqC+UVFERfL5U" +
    "URDLl10EjjEo1GuICcTa1thSH+KDwGMwEEI+GKXS7ajXdD3Q90PVvUGeeoCXljne3UHeY9wBGJuyiXtkfbJd6g+f/2P/t8ca1L4l" +
    "3/H/9//q601q9Xef/Xr4vWpq7eFhL/Ay7ix70xTFMhne+U73yne+U/P8p1c7PlCoc4+QnV9Of5fKGYbvoPlPUAOcz2yd84AoBkls" +
    "VzaSyanMOdgEMDUITZmiET8zQfMgfENuYP8UD7/IDt/TOBo/pIA+Pzh8SQIZKU5rM7D8QaMnP7vt5w3wARiBtHA="
