package com.simohypers.limusic.lyrics.romanization

import com.simohypers.limusic.domain.data.model.lyrics.RomanizationLanguage
import kotlin.test.*

class JapaneseRomanizationTest {
    @Test fun readableWordsPreserveOriginalText() {
        val words = JapaneseWordJoiner()
        words.append("", "私", "watashi")
        words.append("", "は", "ha")
        words.append("", "東京", "toukyou")
        words.append("", "へ", "he")
        words.append(" ", "Love", "Love")
        assertEquals("watashi wa toukyou e Love! 🎵", words.finish("! 🎵"))
    }
    @Test fun smallKanaAndHepburnConsonants() {
        assertEquals("matcha", KanaRomanizer.romanize("まっちゃ"))
        assertEquals("kitte", KanaRomanizer.romanize("キッテ"))
        assertEquals("shashin", KanaRomanizer.romanize("しゃしん"))
        assertEquals("shin'ya", KanaRomanizer.romanize("しんや"))
        assertEquals("shinyaku", KanaRomanizer.romanize("しにゃく"))
    }
    @Test fun normalizesNativeReadingsWithoutChangingOriginalGaps() {
        val words = JapaneseWordJoiner()
        words.append("", "私", "watakushi")
        words.append("", "は", "ha")
        words.append("", "東京", "tōkyō")
        words.append("", "生", "nama")
        words.append("", "ビール", "bi\u0304ru")
        words.append(" / ", "生ビール", "nama bi\u0304ru")
        words.append("、", "生", "nama")
        words.append(" ", "キャラメル", "kyarameru")
        words.append(" / ", "ラーメン", "ra\u0304men")
        words.append(" / ", "Māori", null)
        assertEquals(
            "watashi wa toukyou namabiiru / namabiiru、nama kyarameru / raamen / Māori! 🎵",
            words.finish("! 🎵"),
        )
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
        assertEquals(if (PlatformRomanizer.supportsChinese()) LineScript.HAN else LineScript.JAPANESE,
            romanizationScript("東京", setOf(ja, zh)))
        assertNull(LyricsRomanizer.romanize("hello", setOf(ja)))
        assertNull(LyricsRomanizer.romanize("東京", emptySet()))
    }
}
