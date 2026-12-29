package com.simohypers.limusic.common

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class Fmp4HlsPlaylistTest {
    private val mediaUrl = "https://example.test/audio?x=1&y=2"

    @Test
    fun buildsAByteRangePlaylistFromSidx() {
        val header = headerWithSidx(
            entries = listOf(SidxSpec(size = 100, durationTicks = 5_000), SidxSpec(size = 200, durationTicks = 4_000)),
            timescale = 1_000,
        )
        val total = 92L + 300L
        val result = buildFmp4HlsPlaylist(header.toByteArray(), total, mediaUrl)
        val playlist = assertIs<Fmp4HlsResult.Playlist>(result)
        assertEquals(2, playlist.segmentCount)
        assertEquals(36L, playlist.initBytes)
        val expected =
            """
            #EXTM3U
            #EXT-X-VERSION:7
            #EXT-X-PLAYLIST-TYPE:VOD
            #EXT-X-TARGETDURATION:5
            #EXT-X-MAP:URI="$mediaUrl",BYTERANGE="36@0"
            #EXTINF:5.000000,
            #EXT-X-BYTERANGE:100@92
            $mediaUrl
            #EXTINF:4.000000,
            #EXT-X-BYTERANGE:200@192
            $mediaUrl
            #EXT-X-ENDLIST
            """.trimIndent() + "\n"
        assertEquals(expected, playlist.playlist)
    }

    @Test
    fun asksForMoreBytesWhenTheHeaderIsTruncated() {
        val header = headerWithSidx(
            entries = listOf(SidxSpec(size = 100, durationTicks = 5_000)),
            timescale = 1_000,
        )
        val withoutSidx = header.subList(0, 36)
        assertEquals(Fmp4HlsResult.NeedMore(44L), buildFmp4HlsPlaylist(withoutSidx.toByteArray(), 180L, mediaUrl))
        // The sidx box header is there, its body is cut mid-way: the whole box is needed.
        val partialSidx = header.subList(0, 56)
        assertEquals(Fmp4HlsResult.NeedMore(80L), buildFmp4HlsPlaylist(partialSidx.toByteArray(), 180L, mediaUrl))
    }

    @Test
    fun honoursFirstOffsetAndVersionOneFields() {
        val header = headerWithSidx(
            entries = listOf(SidxSpec(size = 100, durationTicks = 44_100), SidxSpec(size = 50, durationTicks = 22_050)),
            timescale = 44_100,
            version = 1,
            firstOffset = 8,
        )
        val sidxEnd = header.size.toLong()
        val total = sidxEnd + 8 + 150
        val playlist = assertIs<Fmp4HlsResult.Playlist>(buildFmp4HlsPlaylist(header.toByteArray(), total, mediaUrl))
        assertEquals(2, playlist.segmentCount)
        assertTrue(playlist.playlist.contains("#EXT-X-BYTERANGE:100@${sidxEnd + 8}\n"))
        assertTrue(playlist.playlist.contains("#EXT-X-BYTERANGE:50@${sidxEnd + 108}\n"))
        assertTrue(playlist.playlist.contains("#EXTINF:1.000000,\n"))
        assertTrue(playlist.playlist.contains("#EXTINF:0.500000,\n"))
        assertTrue(playlist.playlist.contains("#EXT-X-TARGETDURATION:1\n"))
    }

    @Test
    fun roundsFractionalDurationsAndTargetDuration() {
        val header = headerWithSidx(
            entries = listOf(SidxSpec(size = 100, durationTicks = 9_984_580), SidxSpec(size = 100, durationTicks = 1_369_977)),
            timescale = 1_000_000,
        )
        val playlist = assertIs<Fmp4HlsResult.Playlist>(buildFmp4HlsPlaylist(header.toByteArray(), 292L, mediaUrl))
        assertTrue(playlist.playlist.contains("#EXT-X-TARGETDURATION:10\n"))
        assertTrue(playlist.playlist.contains("#EXTINF:9.984580,\n"))
        assertTrue(playlist.playlist.contains("#EXTINF:1.369977,\n"))
    }

    @Test
    fun readsAnExtendedSizeMoov() {
        val ftyp = box("ftyp", ascii("dash").plus(List(4) { 0 }))
        val moov = boxWithSize64("moov", listOf(0, 0, 0, 0))
        val initEnd = ftyp.size + moov.size
        val sidx = sidxBox(listOf(SidxSpec(size = 100, durationTicks = 1_000)), 1_000)
        val header = ftyp + moov + sidx
        val total = header.size.toLong() + 100L
        val playlist = assertIs<Fmp4HlsResult.Playlist>(buildFmp4HlsPlaylist(header.toByteArray(), total, mediaUrl))
        assertTrue(playlist.playlist.contains("#EXT-X-MAP:URI=\"$mediaUrl\",BYTERANGE=\"$initEnd@0\"\n"))
        assertTrue(playlist.playlist.contains("#EXT-X-BYTERANGE:100@${initEnd + sidx.size}\n"))
    }

    @Test
    fun refusesLayoutsItCannotDescribeFaithfully() {
        val good = headerWithSidx(
            entries = listOf(SidxSpec(size = 100, durationTicks = 5_000)),
            timescale = 1_000,
        ).toByteArray()
        // Wrong URL characters would break the quoted URI attribute.
        assertEquals(Fmp4HlsResult.Invalid, buildFmp4HlsPlaylist(good, 192L, "https://example.test/\"a\""))
        // Segment past the declared file length.
        assertEquals(Fmp4HlsResult.Invalid, buildFmp4HlsPlaylist(good, 150L, mediaUrl))
        // Zero timescale would divide by zero.
        val zeroTimescale = headerWithSidx(listOf(SidxSpec(100, 5_000)), timescale = 0).toByteArray()
        assertEquals(Fmp4HlsResult.Invalid, buildFmp4HlsPlaylist(zeroTimescale, 192L, mediaUrl))
        // Hierarchical sidx references cannot become byte-range media segments.
        val hierarchical = headerWithSidx(listOf(SidxSpec(100, 5_000, referenceType = 1)), timescale = 1_000).toByteArray()
        assertEquals(Fmp4HlsResult.Invalid, buildFmp4HlsPlaylist(hierarchical, 192L, mediaUrl))
        // A sidx before the init segment has nothing to point the map at.
        val sidxFirst = sidxBox(listOf(SidxSpec(100, 5_000)), 1_000) + good.toList().subList(0, 36)
        assertEquals(Fmp4HlsResult.Invalid, buildFmp4HlsPlaylist(sidxFirst.toByteArray(), 192L, mediaUrl))
        // No header at all.
        assertEquals(Fmp4HlsResult.Invalid, buildFmp4HlsPlaylist(ByteArray(0), 192L, mediaUrl))
        assertEquals(Fmp4HlsResult.Invalid, buildFmp4HlsPlaylist(good, 0L, mediaUrl))
        // The first fragment starting past the end of the file.
        val farOffset = headerWithSidx(listOf(SidxSpec(100, 5_000)), timescale = 1_000, firstOffset = 10_000).toByteArray()
        assertEquals(Fmp4HlsResult.Invalid, buildFmp4HlsPlaylist(farOffset, 192L, mediaUrl))
    }

    private data class SidxSpec(
        val size: Int,
        val durationTicks: Int,
        val referenceType: Int = 0,
    )

    private fun headerWithSidx(
        entries: List<SidxSpec>,
        timescale: Int,
        version: Int = 0,
        firstOffset: Int = 0,
    ): List<Byte> {
        val ftyp = box("ftyp", ascii("dash") + List(4) { 0 })
        val moov = box("moov", List(12) { 0 })
        val sidx = sidxBox(entries, timescale, version, firstOffset)
        return ftyp + moov + sidx
    }

    private fun sidxBox(
        entries: List<SidxSpec>,
        timescale: Int,
        version: Int = 0,
        firstOffset: Int = 0,
    ): List<Byte> {
        val body = mutableListOf<Byte>()
        body.add(version.toByte())
        body.addAll(listOf(0, 0, 0)) // flags
        body.be32(1) // reference_ID
        body.be32(timescale.toLong())
        if (version == 1) {
            body.be64(0L) // earliest_presentation_time
            body.be64(firstOffset.toLong())
        } else {
            body.be32(0) // earliest_presentation_time
            body.be32(firstOffset.toLong())
        }
        body.be16(0) // reserved
        body.be16(entries.size)
        for (entry in entries) {
            val word1 = ((entry.referenceType and 1).toLong() shl 31) or (entry.size.toLong() and 0x7FFF_FFFFL)
            body.be32(word1)
            body.be32(entry.durationTicks.toLong())
            body.be32(0) // starts_with_SAP + SAP_type + SAP_delta_time
        }
        return box("sidx", body)
    }

    private fun box(type: String, body: List<Byte>): List<Byte> {
        val out = mutableListOf<Byte>()
        out.be32((8 + body.size).toLong())
        out.addAll(ascii(type))
        out.addAll(body)
        return out
    }

    private fun boxWithSize64(type: String, body: List<Byte>): List<Byte> {
        val out = mutableListOf<Byte>()
        out.be32(1)
        out.addAll(ascii(type))
        out.be64((16 + body.size).toLong())
        out.addAll(body)
        return out
    }

    private fun ascii(s: String): List<Byte> = s.map { it.code.toByte() }

    private fun MutableList<Byte>.be16(v: Int) {
        add(((v ushr 8) and 0xFF).toByte())
        add((v and 0xFF).toByte())
    }

    private fun MutableList<Byte>.be32(v: Long) {
        add(((v ushr 24) and 0xFF).toByte())
        add(((v ushr 16) and 0xFF).toByte())
        add(((v ushr 8) and 0xFF).toByte())
        add((v and 0xFF).toByte())
    }

    private fun MutableList<Byte>.be64(v: Long) {
        be32(v ushr 32)
        be32(v and 0xFFFF_FFFFL)
    }
}
