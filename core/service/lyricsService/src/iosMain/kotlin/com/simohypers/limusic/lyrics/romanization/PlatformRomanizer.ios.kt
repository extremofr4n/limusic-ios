@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.simohypers.limusic.lyrics.romanization

import kotlinx.cinterop.*
import platform.CoreFoundation.*

/** Offline system Japanese lexicon; never substitute Chinese transliteration for kanji. */
internal actual object PlatformRomanizer {
    actual fun japanese(line: String): String? = runCatching { japaneseReading(line) }.getOrNull()
    actual fun chinese(line: String): String? = null
}

private fun japaneseReading(line: String): String? = memScoped {
    val text = CFStringCreateWithCString(null, line.cstr.ptr, kCFStringEncodingUTF8) ?: return@memScoped null
    try {
        val localeName = CFStringCreateWithCString(null, "ja_JP".cstr.ptr, kCFStringEncodingUTF8)
            ?: return@memScoped null
        val locale = try { CFLocaleCreate(null, localeName) } finally { CFRelease(localeName) }
            ?: return@memScoped null
        try {
            val tokenizer = CFStringTokenizerCreate(
                null, text, CFRangeMake(0, CFStringGetLength(text)),
                kCFStringTokenizerUnitWord.toULong(), locale,
            ) ?: return@memScoped null
            try {
                val result = StringBuilder()
                var end = 0
                while (CFStringTokenizerAdvanceToNextToken(tokenizer) != 0uL) {
                    val range = CFStringTokenizerGetCurrentTokenRange(tokenizer)
                    val start = range.useContents { location.toInt() }
                    val nextEnd = range.useContents { (location + length).toInt() }
                    // CFRange and Kotlin substring both use UTF-16 offsets. Preserve gaps,
                    // punctuation, emoji and Latin text rather than rewriting the lyric sheet.
                    result.append(KanaRomanizer.romanize(line.substring(end, start)))
                    val surface = line.substring(start, nextEnd)
                    val reading = if (surface.any { it.isHan() || it.isKana() }) {
                        val attribute = CFStringTokenizerCopyCurrentTokenAttribute(
                            tokenizer, kCFStringTokenizerAttributeLatinTranscription,
                        )
                        if (attribute == null) null else try {
                            if (CFGetTypeID(attribute) == CFStringGetTypeID()) {
                                val size = CFStringGetMaximumSizeForEncoding(
                                    CFStringGetLength(attribute.reinterpret()), kCFStringEncodingUTF8,
                                ) + 1
                                val buffer = allocArray<ByteVar>(size)
                                if (CFStringGetCString(attribute.reinterpret(), buffer, size, kCFStringEncodingUTF8))
                                    buffer.toKString() else null
                            } else null
                        } finally { CFRelease(attribute) }
                    } else null
                    result.append(reading ?: KanaRomanizer.romanize(surface))
                    end = nextEnd
                }
                result.append(KanaRomanizer.romanize(line.substring(end)))
                result.toString().takeIf { it.isNotBlank() }
            } finally { CFRelease(tokenizer) }
        } finally { CFRelease(locale) }
    } finally { CFRelease(text) }
}
