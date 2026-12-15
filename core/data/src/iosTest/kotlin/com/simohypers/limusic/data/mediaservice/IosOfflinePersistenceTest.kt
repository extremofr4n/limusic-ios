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
import kotlin.test.*

/** Real native Room close/reopen, not an in-memory simulation of process recovery. */
class IosOfflinePersistenceTest {
    @Test fun queuedBatchSurvivesDatabaseCloseBeforeAnyTransferStarts() = runBlocking {
        val path = NSTemporaryDirectory() + NSUUID().UUIDString + ".sqlite"
        fun open() = Room.databaseBuilder<MusicDatabase>(name = path)
            .addTypeConverter(Converters()).setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO).build()
        fun song(id: String) = SongEntity(videoId = id, duration = "1:00", durationSeconds = 60,
            isAvailable = true, isExplicit = false, likeStatus = "INDIFFERENT", title = id,
            videoType = "MUSIC_VIDEO_TYPE_ATV", category = null, resultType = null)
        var database = open()
        try {
            database.getDatabaseDao().queueOfflineDownloads(listOf(song("durable_first"), song("durable_later")))
            database.close()
            database = open()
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
}
