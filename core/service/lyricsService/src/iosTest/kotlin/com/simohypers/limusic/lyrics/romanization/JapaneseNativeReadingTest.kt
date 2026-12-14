package com.simohypers.limusic.lyrics.romanization

import com.simohypers.limusic.domain.data.model.lyrics.RomanizationLanguage
import kotlin.test.*

/** Accuracy gates for the OS lexicon; never change readings merely to make CI green. */
class JapaneseNativeReadingTest {
    private fun reading(text: String): String = assertNotNull(
        LyricsRomanizer.romanize(text, setOf(RomanizationLanguage.JAPANESE)),
    ).replace("ō", "ou").replace("ū", "uu").replace("ā", "aa")
        .replace("ī", "ii").replace("ē", "ee")

    @Test fun wordsAndParticles() {
        assertEquals("watashi wa toukyou e iku", reading("私は東京へ行く"))
        assertEquals("hon o yomu", reading("本を読む"))
        assertEquals("hashi", reading("はし"))
        assertEquals("heya", reading("へや"))
        assertNotNull(LyricsRomanizer.romanize("東京", setOf(
            RomanizationLanguage.JAPANESE, RomanizationLanguage.CHINESE)))
    }
    @Test fun contextDependentKanjiReadings() {
        assertEquals("gakusei", reading("学生"))
        assertEquals("umareru", reading("生まれる"))
        assertEquals("namabiiru", reading("生ビール"))
    }
    @Test fun kanaAndMixedLanguage() {
        assertEquals("matcha", reading("まっちゃ"))
        assertEquals("raamen", reading("ラーメン"))
        assertTrue(assertNotNull(PlatformRomanizer.japanese("Love 東京! 2026 🎵"))
            .let { it.startsWith("Love ") && it.endsWith("! 2026 🎵") })
    }
}
