package com.simohypers.limusic.lyrics.romanization

/** Inserts word boundaries without discarding original gaps or punctuation. */
internal class JapaneseWordJoiner {
    private val result = StringBuilder()
    private var previousJapanese = false
    private var previousNamaPrefix = false

    fun append(gap: String, surface: String, nativeReading: String?) {
        val japanese = surface.any { it.isKana() || it.isHan() }
        val reading = when {
            !japanese -> surface
            // Apple defaults to the formal pronoun. Use the everyday reading in lyrics
            // when the tokenizer identifies 私 as a word of its own.
            surface == "私" && nativeReading == "watakushi" -> "watashi"
            nativeReading != null -> {
                val normalized = normalizeLongVowels(nativeReading)
                if (surface.startsWith("生") && surface.length > 1 && surface[1] in 'ァ'..'ヶ' &&
                    normalized.startsWith("nama ")
                ) "nama" + normalized.removePrefix("nama ") else normalized
            }
            else -> KanaRomanizer.romanize(surface)
        }
        // 生 read as nama acts as a prefix for katakana loanwords (e.g. 生ビール).
        // The system can tokenize the prefix separately. Preserve any explicit gap.
        val continuesCompound = previousNamaPrefix && surface.isNotEmpty() && surface[0] in 'ァ'..'ヶ'
        result.append(gap)
        if (gap.isEmpty() && !continuesCompound && (previousJapanese || japanese) &&
            result.lastOrNull()?.isLetter() == true && reading.firstOrNull()?.isLetter() == true
        ) result.append(' ')
        // Only standalone tokenizer tokens following Japanese text are treated as particles;
        // do not rewrite は/へ inside words such as はし or へや.
        val spoken = if (previousJapanese && gap.all { it.isWhitespace() }) when (surface) {
            "は" -> "wa"
            "へ" -> "e"
            "を" -> "o"
            else -> reading
        } else reading
        result.append(spoken)
        previousJapanese = japanese
        previousNamaPrefix = surface == "生" && spoken == "nama"
    }
    fun finish(tail: String): String = result.append(tail).toString()
}

// Core Foundation can emit precomposed or decomposed macrons. Use the same
// explicit long vowels as the shared kana converter, only on the native reading.
private fun normalizeLongVowels(reading: String): String =
    reading.replace("ā", "aa").replace("a\u0304", "aa")
        .replace("ī", "ii").replace("i\u0304", "ii")
        .replace("ū", "uu").replace("u\u0304", "uu")
        .replace("ē", "ee").replace("e\u0304", "ee")
        .replace("ō", "ou").replace("o\u0304", "ou")
