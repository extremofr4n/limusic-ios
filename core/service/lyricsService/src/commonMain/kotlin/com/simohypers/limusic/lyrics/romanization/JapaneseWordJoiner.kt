package com.simohypers.limusic.lyrics.romanization

/** Inserts word boundaries without discarding original gaps or punctuation. */
internal class JapaneseWordJoiner {
    private val result = StringBuilder()
    private var previousJapanese = false
    fun append(gap: String, surface: String, reading: String) {
        val japanese = surface.any { it.isKana() || it.isHan() }
        result.append(gap)
        if (gap.isEmpty() && (previousJapanese || japanese) &&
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
    }
    fun finish(tail: String): String = result.append(tail).toString()
}
