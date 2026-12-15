package com.simohypers.limusic.expect

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

interface LyricsTranslationCompletion {
    fun completed(lines: List<String>?)
}

interface LyricsTranslationHost {
    fun translate(language: String, lines: List<String>, completion: LyricsTranslationCompletion)
}

private var translator: LyricsTranslationHost? = null

fun installLyricsTranslator(host: LyricsTranslationHost) {
    translator = host
}

internal actual suspend fun translateLyricsOnDevice(language: String, lines: List<String>): List<String>? {
    val host = translator ?: return null
    return withTimeoutOrNull(45_000) {
        suspendCancellableCoroutine { continuation ->
            host.translate(language, lines, object : LyricsTranslationCompletion {
                override fun completed(lines: List<String>?) {
                    if (continuation.isActive) continuation.resume(lines)
                }
            })
        }
    }
}
