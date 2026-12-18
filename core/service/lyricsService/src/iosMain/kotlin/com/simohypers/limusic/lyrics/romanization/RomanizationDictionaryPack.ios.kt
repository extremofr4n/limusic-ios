package com.simohypers.limusic.lyrics.romanization

/**
 * The dictionary pack on iOS: the Japanese lexicon is provided offline by the OS.
 *
 * [isReady] answers true so no caller ever offers a download that could not be used, and
 * [download] succeeds immediately for the same reason. No application dictionary download is needed. Matches the contract:
 * platforms where the analyzer is not available report ready.
 */
actual object RomanizationDictionaryPack {
    actual fun configure(directoryPath: String) = Unit

    actual fun isReady(): Boolean = true

    actual suspend fun download(): Result<Unit> = Result.success(Unit)
}
