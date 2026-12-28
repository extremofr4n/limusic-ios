package com.simohypers.limusic.common

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OfflineDownloadsTest {
    private val gb = 1024L * 1024 * 1024
    private val mb = 1024L * 1024

    @Test
    fun unsafeIdsAreRefused() {
        assertTrue(isSafeOfflineId("z7ImejeKrQE"))
        assertTrue(isSafeOfflineId("a_b-c"))
        assertTrue(isSafeOfflineId("x".repeat(128)))
        assertFalse(isSafeOfflineId(""))
        assertFalse(isSafeOfflineId("x".repeat(129)))
        assertFalse(isSafeOfflineId("../receipts"))
        assertFalse(isSafeOfflineId("songs/z7ImejeKrQE"))
        assertFalse(isSafeOfflineId("a b"))
        assertFalse(isSafeOfflineId("idé"))
        assertFalse(isSafeOfflineId("a.m4a"))
    }

    @Test
    fun aTrackMustFitBothTheLibraryAndTheDisk() {
        val empty = 0L
        assertTrue(canReserveOffline(bytes = 5 * mb, used = empty, reserved = 0L, free = 10 * gb))
        // Larger than one track is allowed to be.
        assertFalse(canReserveOffline(bytes = OFFLINE_FILE_LIMIT + 1, used = empty, reserved = 0L, free = 100 * gb))
        // Unknown length: never trusted.
        assertFalse(canReserveOffline(bytes = 0, used = empty, reserved = 0L, free = 10 * gb))
        assertFalse(canReserveOffline(bytes = -1, used = empty, reserved = 0L, free = 10 * gb))
    }

    @Test
    fun theLibraryCeilingAndTheFreeSpaceReserveAreBothEnforced() {
        val nearFull = OFFLINE_STORE_LIMIT - mb
        assertTrue(canReserveOffline(bytes = mb, used = nearFull, reserved = 0L, free = 10 * gb))
        assertFalse(canReserveOffline(bytes = mb + 1, used = nearFull, reserved = 0L, free = 10 * gb))
        // A download must not eat into the reserve the rest of the app needs.
        assertFalse(canReserveOffline(bytes = 5 * mb, used = 0, reserved = 0L, free = 5 * mb + OFFLINE_FREE_RESERVE - 1))
        assertTrue(canReserveOffline(bytes = 5 * mb, used = 0, reserved = 0L, free = 5 * mb + OFFLINE_FREE_RESERVE))
        // Nonsense inputs from a broken filesystem scan are refused, not arithmetic on.
        assertFalse(canReserveOffline(bytes = mb, used = -1, reserved = 0L, free = 10 * gb))
        assertFalse(canReserveOffline(bytes = mb, used = OFFLINE_STORE_LIMIT + 1, reserved = 0L, free = 10 * gb))
    }

    @Test
    fun theLimitsKeepTheirDocumentedOrder() {
        assertEquals(4 * gb, OFFLINE_STORE_LIMIT)
        assertEquals(512 * mb, OFFLINE_FILE_LIMIT)
        assertEquals(512 * mb, OFFLINE_FREE_RESERVE)
        assertTrue(OFFLINE_FILE_LIMIT < OFFLINE_STORE_LIMIT)
    }

    @Test
    fun theRangeQueryParamIsDroppedWithoutTouchingTheSignature() {
        assertEquals(
            "https://rr1.googlevideo.com/videoplayback?expire=1&sig=AB%3D%3D&cpn=x",
            withoutRangeParam("https://rr1.googlevideo.com/videoplayback?expire=1&sig=AB%3D%3D&cpn=x&range=0-7654321"),
        )
        assertEquals("https://h/v?a=1&b=2", withoutRangeParam("https://h/v?a=1&range=0-99&b=2"))
        assertEquals("https://h/v?b=2", withoutRangeParam("https://h/v?range=0-99&b=2"))
        assertEquals("https://h/v?a=1", withoutRangeParam("https://h/v?a=1"))
    }

    @Test
    fun contentRangeIsParsedAndMalformedHeadersAreRefused() {
        assertEquals(
            OfflineContentRange(first = 0, last = 4_194_303, total = 7_654_321),
            parseContentRange("bytes 0-4194303/7654321"),
        )
        assertEquals(
            OfflineContentRange(first = 4_194_304, last = 4_194_304, total = null),
            parseContentRange("bytes 4194304-4194304/*"),
        )
        assertNull(parseContentRange(null))
        assertNull(parseContentRange("bytes 0-4194303/*/x"))
        assertNull(parseContentRange("items 0-1/2"))
        assertNull(parseContentRange("bytes 5-4/10"))
        assertNull(parseContentRange("bytes 0-4/4"))
        assertNull(parseContentRange("bytes -1-4/10"))
        assertNull(parseContentRange("bytes 0-4/abc"))
    }

    @Test
    fun totalFromContentRangeReadsOnlyTheLength() {
        assertEquals(7_654_321L, totalFromContentRange("bytes 0-4194303/7654321"))
        assertNull(totalFromContentRange("bytes 0-4194303/*"))
        assertNull(totalFromContentRange(null))
    }
}
