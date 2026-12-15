package com.simohypers.limusic.extension

import com.simohypers.limusic.domain.data.model.metadata.Lyrics

internal class LyricsTranslationCache {
    private data class Key(val language: String, val lines: List<String>)
    private val translations = linkedMapOf<Key, List<String>>()

    suspend fun resolve(
        language: String,
        source: List<String>,
        translate: suspend (String, List<String>) -> List<String>?,
    ): List<String>? {
        val key = Key(language, source)
        translations.remove(key)?.let { cached ->
            translations[key] = cached
            return cached
        }
        val result = translate(language, source) ?: return null
        if (result.size != source.size || result.sumOf { it.length } > 48_000) return null
        if (translations.size == 12) translations.remove(translations.keys.first())
        translations[key] = result
        return result
    }
}

internal fun alignTranslatedLyrics(original: Lyrics, result: List<String>): Lyrics? {
    val lines = original.lines ?: return null
    if (lines.size != result.size) return null
    return original.copy(
        lines = lines.zip(result) { line, words ->
            line.copy(words = words, syllables = null, background = null)
        },
        syncType = if (original.syncType == "RICH_SYNCED") "LINE_SYNCED" else original.syncType,
        simpMusicLyrics = null,
    )
}
