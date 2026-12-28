package com.simohypers.limusic.common

/**
 * The URL without its `range=a-b` query parameter, left otherwise byte for byte as it was (the
 * signature is in there).
 *
 * googlevideo serves an unbounded stream slowly; the `Range` header is what selects a bounded
 * window, so the query parameter pinned by the stream resolver has to go first.
 */
fun withoutRangeParam(url: String): String = offlineRequestUrl(url)

/** The total in `bytes 0-4194303/7654321`, or null when absent or `*`. */
fun totalFromContentRange(value: String?): Long? =
    value?.substringAfterLast('/', "")?.trim()?.toLongOrNull()

/** A satisfied `Content-Range` header: `bytes first-last/total`, with `last` inclusive. */
data class OfflineContentRange(
    val first: Long,
    val last: Long,
    /** Null when the header carried `*` instead of a length. */
    val total: Long?,
)

/**
 * Parses a satisfied `Content-Range` value, or returns null when it is absent, malformed or uses
 * another unit. A malformed range is refused rather than guessed: appending the wrong offset
 * would produce a file that only reveals itself as corrupt when played.
 */
fun parseContentRange(value: String?): OfflineContentRange? {
    val header = value?.trim() ?: return null
    if (!header.startsWith("bytes ", ignoreCase = true)) return null
    val spec = header.substring("bytes ".length).trim()
    val dash = spec.indexOf('-')
    val slash = spec.indexOf('/')
    if (dash <= 0 || slash <= dash) return null
    val first = spec.substring(0, dash).toLongOrNull() ?: return null
    val last = spec.substring(dash + 1, slash).toLongOrNull() ?: return null
    if (first < 0 || last < first) return null
    val totalText = spec.substring(slash + 1).trim()
    val total =
        if (totalText == "*") {
            null
        } else {
            totalText.toLongOrNull()?.takeIf { it > last } ?: return null
        }
    return OfflineContentRange(first = first, last = last, total = total)
}
