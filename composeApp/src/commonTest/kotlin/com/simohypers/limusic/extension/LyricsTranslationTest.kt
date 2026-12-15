package com.simohypers.limusic.extension

import com.simohypers.limusic.domain.data.model.metadata.Line
import com.simohypers.limusic.domain.data.model.metadata.Lyrics
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class LyricsTranslationTest {
    @Test fun retainsSourceTimingAndUsesLineSyncForTranslation() {
        val original = Lyrics(lines = listOf(Line("2000", "1200", listOf("two"), "<00:01.20>Words")), syncType = "RICH_SYNCED")
        val row = assertNotNull(alignTranslatedLyrics(original, listOf("Palavras")))
        assertEquals("LINE_SYNCED", row.syncType)
        assertEquals("1200", row.lines?.single()?.startTimeMs)
        assertEquals("2000", row.lines?.single()?.endTimeMs)
        assertNull(row.lines?.single()?.syllables)
        assertEquals("<00:01.20>Words", original.lines?.single()?.words)
        assertNull(alignTranslatedLyrics(original, emptyList()))
    }

    @Test fun cachesByLanguageAndSourceAndRetriesAProviderFailure() = runBlocking {
        var asks = 0
        val cache = LyricsTranslationCache()
        suspend fun translate(language: String, source: List<String>): List<String>? {
            asks++
            return if (asks == 1) null else source.map { "$language:$it" }
        }
        assertNull(cache.resolve("pt", listOf("words"), ::translate))
        assertEquals(listOf("pt:words"), cache.resolve("pt", listOf("words"), ::translate))
        assertEquals(listOf("pt:words"), cache.resolve("pt", listOf("words"), ::translate))
        assertEquals(listOf("ja:words"), cache.resolve("ja", listOf("words"), ::translate))
        assertEquals(listOf("pt:other"), cache.resolve("pt", listOf("other"), ::translate))
        assertEquals(4, asks)
    }
}
