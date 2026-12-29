package com.simohypers.limusic.common

/**
 * A byte-range HLS playlist built from a progressive DASH-style fMP4 header.
 *
 * AVFoundation scans a long progressive fMP4 from start to end before it reports the item READY,
 * which turns a 30-minute DJ set into tens of seconds of silence even when every HTTP range is
 * answered instantly. The same file offered as an HLS playlist with `EXT-X-MAP` for the init
 * segment and `EXT-X-BYTERANGE` for each `sidx`-described fragment starts playing from a couple of
 * bounded ranges instead: HLS is lazy by design and only fetches the segments it needs.
 *
 * This file is pure Kotlin so the box walk and the arithmetic can be tested without a device; the
 * iOS side does the bounded HTTP fetch of the header and serves the resulting playlist to
 * AVFoundation through `AVAssetResourceLoader`.
 */
sealed interface Fmp4HlsResult {
    data class Playlist(
        val playlist: String,
        val segmentCount: Int,
        val initBytes: Long,
    ) : Fmp4HlsResult

    /** The fetched prefix ended before a box the parser still needs; fetch at least [bytesRequired]. */
    data class NeedMore(val bytesRequired: Long) : Fmp4HlsResult

    /** Not a layout this builder can describe; the caller falls back to the bounded range loader. */
    data object Invalid : Fmp4HlsResult
}

private const val FMP4_MAX_MEDIA_SEGMENTS = 65_535

/**
 * Builds an HLS byte-range VOD playlist for [mediaUrl] from [header], the first bytes of the file
 * (offset 0). [totalLength] is the full file size from the format row.
 *
 * Returns [Fmp4HlsResult.NeedMore] when the box being read extends past [header], so the caller can
 * fetch a larger bounded prefix; [Fmp4HlsResult.Invalid] for anything unexpected.
 */
fun buildFmp4HlsPlaylist(
    header: ByteArray,
    totalLength: Long,
    mediaUrl: String,
): Fmp4HlsResult {
    if (header.isEmpty() || totalLength <= 0L) return Fmp4HlsResult.Invalid
    if (mediaUrl.any { it == '"' || it == '\n' || it == '\r' }) return Fmp4HlsResult.Invalid

    var pos = 0L
    var sawFtyp = false
    var initEnd = 0L
    while (pos < totalLength) {
        if (pos + 8L > totalLength) return Fmp4HlsResult.Invalid
        if (pos + 8L > header.size) return Fmp4HlsResult.NeedMore(pos + 8L)

        val start = pos.toInt()
        val size32 = header.u32(start)
        val type = header.decodeToString(start + 4, start + 8)
        var boxHeader = 8L
        var size = size32
        if (size32 == 1L) {
            boxHeader = 16L
            if (pos + boxHeader > totalLength) return Fmp4HlsResult.Invalid
            if (pos + boxHeader > header.size) return Fmp4HlsResult.NeedMore(pos + boxHeader)
            val high = header.u32(start + 8)
            val low = header.u32(start + 12)
            if (high > 0x7FFF_FFFFL) return Fmp4HlsResult.Invalid
            size = (high shl 32) or low
        } else if (size32 == 0L) {
            // "extends to end of file": only meaningful for a single-box file, not an fMP4 header.
            return Fmp4HlsResult.Invalid
        }
        if (size < boxHeader || size > totalLength - pos) return Fmp4HlsResult.Invalid
        val end = pos + size

        when (type) {
            "moov" -> {
                if (end > header.size) return Fmp4HlsResult.NeedMore(end)
                initEnd = end
                pos = end
            }

            "sidx" -> {
                if (end > header.size) return Fmp4HlsResult.NeedMore(end)
                if (!sawFtyp || initEnd <= 0L) return Fmp4HlsResult.Invalid
                val sidx = parseSidx(header, start, end.toInt(), boxHeader) ?: return Fmp4HlsResult.Invalid
                return buildPlaylist(
                    initEnd = initEnd,
                    sidxEnd = end,
                    firstOffset = sidx.firstOffset,
                    entries = sidx.entries,
                    totalLength = totalLength,
                    mediaUrl = mediaUrl,
                )
            }

            "ftyp" -> {
                if (end > header.size) return Fmp4HlsResult.NeedMore(end)
                sawFtyp = true
                pos = end
            }

            // Boxes that legally precede or accompany the index. The init map only needs ftyp+moov.
            "free", "skip", "styp", "uuid", "meta", "udta" -> {
                if (end > header.size) return Fmp4HlsResult.NeedMore(end)
                pos = end
            }

            // Media boxes before any index: there is no sidx to describe the fragments.
            "moof", "mdat" -> return Fmp4HlsResult.Invalid

            else -> {
                if (end > header.size) return Fmp4HlsResult.NeedMore(end)
                pos = end
            }
        }
    }
    return Fmp4HlsResult.Invalid
}

private data class SidxEntry(
    val size: Long,
    val durationSeconds: Double,
)

private data class Sidx(
    val firstOffset: Long,
    val entries: List<SidxEntry>,
)

private data class Segment(
    val offset: Long,
    val size: Long,
    val durationSeconds: Double,
)

private fun parseSidx(
    header: ByteArray,
    start: Int,
    end: Int,
    boxHeader: Long,
): Sidx? {
    // Full box: version(1) flags(3), reference_ID(4), timescale(4), earliest(4|8), first_offset(4|8),
    // reserved(2), reference_count(2), then reference_count * 12 bytes.
    var p = start + boxHeader.toInt()
    if (p + 4 > end) return null
    val version = header.u8(p)
    if (version != 0 && version != 1) return null
    p += 4
    if (p + 8 > end) return null
    val timescale = header.u32(p + 4)
    if (timescale <= 0L) return null
    p += 8
    val wide = version == 1
    val timeField = if (wide) 8 else 4
    if (p + timeField > end) return null
    p += timeField // earliest_presentation_time
    if (p + timeField > end) return null
    val firstOffset =
        if (wide) {
            val high = header.u32(p)
            val low = header.u32(p + 4)
            if (high > 0x7FFF_FFFFL) return null
            (high shl 32) or low
        } else {
            header.u32(p)
        }
    p += timeField
    if (p + 4 > end) return null
    p += 2 // reserved
    val count = header.u16(p)
    p += 2
    if (count <= 0 || count > FMP4_MAX_MEDIA_SEGMENTS) return null
    if (p.toLong() + count.toLong() * 12L > end.toLong()) return null

    val entries = ArrayList<SidxEntry>(count)
    for (i in 0 until count) {
        val word1 = header.u32(p)
        val durationTicks = header.u32(p + 4)
        p += 12
        val referenceType = (word1 ushr 31) and 1L
        val size = word1 and 0x7FFF_FFFFL
        if (referenceType != 0L || size <= 0L) return null
        val durationSeconds = durationTicks.toDouble() / timescale.toDouble()
        if (!(durationSeconds > 0.0) || !durationSeconds.isFinite()) return null
        entries += SidxEntry(size = size, durationSeconds = durationSeconds)
    }
    return Sidx(firstOffset = firstOffset, entries = entries)
}

private fun buildPlaylist(
    initEnd: Long,
    sidxEnd: Long,
    firstOffset: Long,
    entries: List<SidxEntry>,
    totalLength: Long,
    mediaUrl: String,
): Fmp4HlsResult {
    if (entries.isEmpty()) return Fmp4HlsResult.Invalid
    var cursor = sidxEnd + firstOffset
    if (cursor < sidxEnd || cursor > totalLength) return Fmp4HlsResult.Invalid

    val segments = ArrayList<Segment>(entries.size)
    var maxMicros = 0L
    for (entry in entries) {
        val next = cursor + entry.size
        if (next < cursor || next > totalLength) return Fmp4HlsResult.Invalid
        val micros = durationMicros(entry.durationSeconds)
        if (micros > maxMicros) maxMicros = micros
        segments += Segment(offset = cursor, size = entry.size, durationSeconds = entry.durationSeconds)
        cursor = next
    }

    val targetDuration = ((maxMicros + 999_999L) / 1_000_000L).coerceAtLeast(1L)
    val out = StringBuilder(segments.size * 96 + 256)
    out.append("#EXTM3U\n")
    out.append("#EXT-X-VERSION:7\n")
    out.append("#EXT-X-PLAYLIST-TYPE:VOD\n")
    out.append("#EXT-X-TARGETDURATION:").append(targetDuration).append('\n')
    out.append("#EXT-X-MAP:URI=\"").append(mediaUrl).append("\",BYTERANGE=\"").append(initEnd).append("@0\"\n")
    for (segment in segments) {
        out.append("#EXTINF:").append(formatSeconds(segment.durationSeconds)).append(",\n")
        out.append("#EXT-X-BYTERANGE:").append(segment.size).append('@').append(segment.offset).append('\n')
        out.append(mediaUrl).append('\n')
    }
    out.append("#EXT-X-ENDLIST\n")
    return Fmp4HlsResult.Playlist(
        playlist = out.toString(),
        segmentCount = segments.size,
        initBytes = initEnd,
    )
}

private fun durationMicros(seconds: Double): Long =
    (seconds * 1_000_000.0 + 0.5).toLong().coerceAtLeast(1L)

/** Fixed six-decimal EXTINF, locale-independent and never scientific notation. */
private fun formatSeconds(seconds: Double): String {
    val micros = durationMicros(seconds)
    val whole = micros / 1_000_000L
    val frac = (micros % 1_000_000L).toString().padStart(6, '0')
    return "$whole.$frac"
}

private fun ByteArray.u8(off: Int): Int = this[off].toInt() and 0xFF

private fun ByteArray.u16(off: Int): Int = (u8(off) shl 8) or u8(off + 1)

private fun ByteArray.u32(off: Int): Long =
    (u8(off).toLong() shl 24) or
        (u8(off + 1).toLong() shl 16) or
        (u8(off + 2).toLong() shl 8) or
        u8(off + 3).toLong()
