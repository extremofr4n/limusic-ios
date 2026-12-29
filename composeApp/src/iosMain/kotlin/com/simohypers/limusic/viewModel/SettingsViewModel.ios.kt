package com.simohypers.limusic.viewModel

import com.eygraber.uri.Uri
import com.simohypers.limusic.domain.repository.CacheRepository
import com.simohypers.limusic.domain.repository.CommonRepository
import com.simohypers.limusic.expect.documentsDirectory
import com.simohypers.limusic.expect.filePathOf
import com.simohypers.limusic.logger.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toPath
import platform.Foundation.NSBundle
import platform.Foundation.NSUserDefaults

/** Storage statistics need Android's StorageStatsManager; iOS reports nothing here yet. */
actual suspend fun calculateDataFraction(cacheRepository: CacheRepository): SettingsStorageSectionFraction? = null

/** Downloads live in the app's Documents directory on iOS; there is no user-picked folder. */
actual fun pickAudioFilesNative(uri: String?) = Unit

actual fun audioFilesFolderName(uri: String): String = filePathOf(uri).substringAfterLast('/')

/**
 * The backup archive is a zip of Android files (Room database, ExoPlayer cache, DataStore), none of
 * which exist in the same shape on iOS. Backup/restore lands with the rest of Phase 3; until then
 * this reports honestly instead of writing a broken archive.
 */
actual suspend fun restoreNative(
    commonRepository: CommonRepository,
    uri: Uri,
    getData: () -> Unit,
) {
    Logger.w("BackupRestore", "Restore is not implemented on iOS yet")
}

actual suspend fun readPickedFile(uri: Uri, maxBytes: Int?): ByteArray =
    withContext(Dispatchers.Default) {
        val path = filePathOf(uri.toString()).toPath()
        val files = FileSystem.SYSTEM
        if (maxBytes != null) require((files.metadata(path).size ?: Long.MAX_VALUE) <= maxBytes)
        files.read(path) {
            if (maxBytes == null) readByteArray()
            else {
                val measured = files.metadata(path).size ?: error("Unknown document size")
                require(measured <= maxBytes)
                readByteArray(measured).also { require(exhausted()) }
            }
        }
    }

actual suspend fun backupNative(
    commonRepository: CommonRepository,
    uri: Uri,
    backupDownloaded: Boolean,
) {
    Logger.w("BackupRestore", "Backup is not implemented on iOS yet")
}

actual fun getPackageName(): String = NSBundle.mainBundle.bundleIdentifier ?: "com.simohypers.limusic"

actual fun getFileDir(): String = documentsDirectory()

/** Compose resources follow AppleLanguages, so apply the chosen tag there as well. */
actual fun changeLanguageNative(code: String) {
    NSUserDefaults.standardUserDefaults.setObject(arrayListOf(code), "AppleLanguages")
    Logger.d("Language", "iOS app language set to $code")
}
