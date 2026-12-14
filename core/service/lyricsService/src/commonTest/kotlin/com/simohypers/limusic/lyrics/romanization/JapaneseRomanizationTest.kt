package com.simohypers.limusic.lyrics.romanization

import com.simohypers.limusic.domain.data.model.lyrics.RomanizationLanguage
import kotlin.test.*

class JapaneseRomanizationTest {
    @Test fun smallKanaAndHepburnConsonants() {
        assertEquals("matcha", KanaRomanizer.romanize("まっちゃ"))
        assertEquals("kitte", KanaRomanizer.romanize("キッテ"))
        assertEquals("shashin", KanaRomanizer.romanize("しゃしん"))
        assertEquals("shin'ya", KanaRomanizer.romanize("しんや"))
        assertEquals("shinyaku", KanaRomanizer.romanize("しにゃく"))
    }
    @Test fun longVowelsAndMixedTextStayReadable() {
        // Existing Android convention uses explicit vowels, not mandatory macrons.
        assertEquals("raamen", KanaRomanizer.romanize("ラーメン"))
        assertEquals("toukyou", KanaRomanizer.romanize("とうきょう"))
        assertEquals("Love ai! 2026 🎵", KanaRomanizer.romanize("Love あい! 2026 🎵"))
    }
    @Test fun hanOnlyLinesRespectLanguageSelection() {
        val ja = RomanizationLanguage.JAPANESE
        val zh = RomanizationLanguage.CHINESE
        assertEquals(LineScript.JAPANESE, romanizationScript("東京", setOf(ja)))
        assertEquals(LineScript.HAN, romanizationScript("東京", setOf(zh)))
        assertEquals(LineScript.HAN, romanizationScript("東京", setOf(ja, zh)))
        assertNull(LyricsRomanizer.romanize("hello", setOf(ja)))
        assertNull(LyricsRomanizer.romanize("東京", emptySet()))
    }
}
