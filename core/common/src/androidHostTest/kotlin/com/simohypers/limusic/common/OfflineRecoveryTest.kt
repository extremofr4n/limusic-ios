package com.simohypers.limusic.common

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class OfflineRecoveryTest {
    @Test fun restorationBarrierAndDuplicateResolution() {
        val state = OfflineRequestState()
        assertNull(state.begin("song", emptySet(), false))
        state.restorationFinished()
        assertNull(state.begin("running", setOf("running", "suspended"), false))
        assertNull(state.begin("suspended", setOf("running", "suspended"), false))
        assertNull(state.begin("completed", emptySet(), true))
        val first = assertNotNull(state.begin("song", emptySet(), false))
        assertNull(state.begin("song", emptySet(), false))
        state.finish("song", first)
        assertTrue(state.pendingIds().isEmpty())
    }
    @Test fun cancellationAndStaleFinishCannotAdvanceRetry() {
        val state = OfflineRequestState().apply { restorationFinished() }
        val old = assertNotNull(state.begin("song", emptySet(), false))
        state.cancel("song")
        assertFalse(state.owns("song", old))
        val retry = assertNotNull(state.begin("song", emptySet(), false))
        state.finish("song", old)
        assertTrue(state.owns("song", retry))
        assertNotEquals(old, retry)
        state.finish("song", retry)
        assertTrue(state.pendingIds().isEmpty())
    }
    @Test fun metadataRetriesOnlyFailedComponentWithBoundedBackoff() = runBlocking {
        var lyrics = 0
        var artwork = 0
        val delays = mutableListOf<Long>()
        val result = retryOfflineMetadata(
            lyrics = { lyrics++; true }, artwork = { ++artwork == 3 }, pause = { delays += it },
        )
        assertEquals(OfflineMetadataResult(true, true), result)
        assertEquals(1, lyrics)
        assertEquals(3, artwork)
        assertEquals(listOf(2_000L, 10_000L), delays)
    }
    @Test fun persistentMetadataFailureStopsAndExceptionsDoNotBlockOtherComponent() = runBlocking {
        var lyrics = 0
        var artwork = 0
        val delays = mutableListOf<Long>()
        val result = retryOfflineMetadata(
            lyrics = { lyrics++; error("offline") }, artwork = { artwork++; true }, pause = { delays += it },
        )
        assertEquals(OfflineMetadataResult(false, true), result)
        assertEquals(3, lyrics)
        assertEquals(1, artwork)
        assertEquals(2, delays.size)
    }
    @Test fun metadataCancellationDoesNotRetry() {
        var calls = 0
        assertFailsWith<CancellationException> {
            runBlocking {
                retryOfflineMetadata(lyrics = { calls++; throw CancellationException("deleted") },
                    artwork = { fail("artwork must not run after deletion") },
                    pause = { fail("cancelled work must not retry") })
            }
        }
        assertEquals(1, calls)
    }
}
