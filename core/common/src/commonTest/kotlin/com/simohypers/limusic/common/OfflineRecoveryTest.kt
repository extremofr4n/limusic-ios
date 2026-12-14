package com.simohypers.limusic.common

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class OfflineRecoveryTest {
    @Test fun wholeBatchIsDurableBeforeAnyClaimIsReturned() = runBlocking {
        val state = OfflineRequestState().apply { restorationFinished() }
        val persisted = mutableListOf<String>()
        val ids = listOf("first", "later", "later", "running", "completed")
        val claims = state.admitBatch(ids, setOf("running"), setOf("completed")) {
            assertEquals(setOf("first", "later"), state.pendingIds())
            persisted.addAll(it)
        }
        assertEquals(listOf("first", "later"), claims.keys.toList())

        // A restart after only the first transfer begins still sees the later song in the queue.
        val relaunched = OfflineRequestState().apply { restorationFinished() }
        val remaining = relaunched.admitBatch(persisted, setOf("first"), emptySet()) {}
        assertEquals(setOf("later"), remaining.keys)
    }

    @Test fun failedPersistenceReleasesUnacknowledgedBatch() {
        val state = OfflineRequestState().apply { restorationFinished() }
        assertFailsWith<IllegalStateException> {
            runBlocking {
                state.admitBatch(listOf("one", "two"), emptySet(), emptySet()) { error("Room write failed") }
            }
        }
        assertTrue(state.pendingIds().isEmpty())
    }

    @Test fun registeredBackgroundCompletionIsDrainedOnce() {
        val events = OfflineBackgroundEvents()
        var completions = 0
        assertTrue(events.register { completions++ }.isEmpty())
        events.noteTaskEvent()
        events.drain().forEach { it() }
        events.drain().forEach { it() }
        assertEquals(1, completions)
    }

    @Test fun deliveryCanFinishBeforeRegistrationWithoutCompletingTheNextCycle() {
        val events = OfflineBackgroundEvents()
        val otherSession = OfflineBackgroundEvents()
        val completed = mutableListOf<String>()
        events.noteTaskEvent()
        assertTrue(events.drain().isEmpty())
        events.register { completed += "first" }.forEach { it() }
        assertTrue(events.drain().isEmpty())
        assertTrue(events.register { completed += "second" }.isEmpty())
        assertTrue(otherSession.register { completed += "other" }.isEmpty())
        assertEquals(listOf("first"), completed)
        events.noteTaskEvent()
        events.drain().forEach { it() }
        assertEquals(listOf("first", "second"), completed)
        otherSession.drain().forEach { it() }
        assertEquals(listOf("first", "second", "other"), completed)

        events.noteTaskEvent()
        assertTrue(events.drain().isEmpty())
        events.noteTaskEvent()
        assertTrue(events.register { completed += "fresh" }.isEmpty())
        events.drain().forEach { it() }
        assertEquals(listOf("first", "second", "other", "fresh"), completed)
    }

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
