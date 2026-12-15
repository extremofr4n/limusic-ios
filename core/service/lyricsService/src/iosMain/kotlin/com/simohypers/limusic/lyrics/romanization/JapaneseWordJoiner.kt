package com.simohypers.limusic.lyrics.romanization

/**
 * Rebuilds a romanized line token by token without losing what the tokenizer skipped.
 *
 * Two details matter. Latin readings of adjacent Japanese tokens would otherwise run together
 * ("kyouha" from 今日は), so a space is inserted at a boundary that was not in the original; and the
 * particles は, へ and を are read *wa*, *e* and *o* when they stand alone, which the system
 * transcription sometimes leaves as their dictionary spelling. Both only apply at token
 * boundaries, so はし is still *hashi* and へや is still *heya*.
 */
internal class JapaneseWordJoiner {
    private val result = StringBuilder()
    private var previousJapanese = false
    private var previousNamaPrefix = false

    fun append(
        gap: String,
        surface: String,
        nativeReading: String?,
    ) {
        val japanese = surface.any { it.isKana() || it.isHan() }
        val reading = when {
            !japanese -> surface
            nativeReading == null -> KanaRomanizer.romanize(surface)
            surface == "私" && nativeReading == "watakushi" -> "watashi"
            else -> normalizeLongVowels(nativeReading)
        }
        val joinsNama = gap.isEmpty() && surface.isNotEmpty() && surface.first() in 'ァ'..'ヶ' && previousNamaPrefix
        result.append(gap)
        if (gap.isEmpty() && !joinsNama &&
            (previousJapanese || japanese) &&
            result.lastOrNull()?.isLetter() == true &&
            reading.firstOrNull()?.isLetter() == true
        ) {
            result.append(' ')
        }
        val spoken =
            if (previousJapanese && gap.all { it.isWhitespace() }) {
                when (surface) {
                    "は" -> "wa"
                    "へ" -> "e"
                    "を" -> "o"
                    else -> reading
                }
            } else {
                reading
            }
        val namaCompound = surface.startsWith("生") && surface.getOrNull(1)?.let { it in 'ァ'..'ヶ' } == true
        result.append(if (namaCompound && spoken.startsWith("nama ")) "nama" + spoken.removePrefix("nama ") else spoken)
        previousNamaPrefix = surface == "生" && spoken == "nama"
        previousJapanese = japanese
    }

    fun finish(tail: String): String = result.append(tail).toString()
}

private fun normalizeLongVowels(reading: String): String =
    reading.replace("ā", "aa").replace("a\u0304", "aa")
        .replace("ī", "ii").replace("i\u0304", "ii")
        .replace("ū", "uu").replace("u\u0304", "uu")
        .replace("ē", "ee").replace("e\u0304", "ee")
        .replace("ō", "ou").replace("o\u0304", "ou")
