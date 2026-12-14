package com.simohypers.limusic.common

import kotlinx.coroutines.*
import kotlin.test.*

class OfflineRestorationControllerTest {
    @Test fun explicitResumeSchedulesFreshBoundedMetadataWithoutProgressEvent() = runBlocking {
        val requests = OfflineRequestState()
        val controller = OfflineRestorationController(requests)
        val order = mutableListOf<String>()
        var cycles = 0
        var artworkFetches = 0
        suspend fun resume() = controller.recover(
            inventory = { order += "inventory" },
            reconcile = { order += "reconcile" },
            scheduleMetadata = {
                order += "metadata"
                cycles++
                retryOfflineMetadata(lyrics = { true }, artwork = { artworkFetches++; false }, pause = {})
            },
        )
        assertTrue(resume())
        assertEquals(3, artworkFetches)
        assertTrue(resume())
        assertEquals(2, cycles)
        assertEquals(6, artworkFetches)
        assertEquals(listOf("inventory", "reconcile", "metadata", "inventory", "reconcile", "metadata"), order)
    }
    @Test fun initialFailureIsObservableAndResumeRecoversWithoutBypass() = runBlocking {
        val requests = OfflineRequestState()
        val controller = OfflineRestorationController(requests)
        var metadata = 0
        assertFalse(controller.recover(inventory = { error("disk unavailable") },
            reconcile = { fail("cannot reconcile before inventory") }, scheduleMetadata = { metadata++ }))
        assertEquals(OfflineRestorePhase.FAILED, controller.state.value)
        assertFalse(controller.awaitReady())
        assertNull(requests.begin("song", emptySet(), false))
        assertEquals(0, metadata)
        assertTrue(controller.recover(inventory = {}, reconcile = {}, scheduleMetadata = { metadata++ }))
        assertTrue(controller.awaitReady())
        assertEquals(1, metadata)
        assertNull(requests.begin("running", setOf("running"), false))
        assertNotNull(requests.begin("song", emptySet(), false))
        assertNull(requests.begin("song", emptySet(), false))
    }
    @Test fun reconciliationFailureDoesNotOpenBarrierOrScheduleMetadata() = runBlocking {
        val requests = OfflineRequestState()
        val controller = OfflineRestorationController(requests)
        assertFalse(controller.recover(inventory = {}, reconcile = { error("Room unavailable") },
            scheduleMetadata = { fail("must not schedule on failed reconciliation") }))
        assertEquals(OfflineRestorePhase.FAILED, controller.state.value)
        assertNull(requests.begin("song", emptySet(), false))
        assertTrue(controller.recover(inventory = {}, reconcile = {}, scheduleMetadata = {}))
        assertEquals(OfflineRestorePhase.READY, controller.state.value)
    }
    @Test fun overlappingResumeCoalescesInsteadOfRestoringTwice() = runBlocking {
        val requests = OfflineRequestState()
        val controller = OfflineRestorationController(requests)
        val released = CompletableDeferred<Unit>()
        var inventories = 0
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            assertTrue(controller.recover(inventory = { inventories++; released.await() },
                reconcile = {}, scheduleMetadata = {}))
        }
        assertEquals(OfflineRestorePhase.RESTORING, controller.state.value)
        assertNull(requests.begin("song", emptySet(), false))
        assertFalse(controller.recover(inventory = { fail("duplicate inventory") },
            reconcile = { fail("duplicate reconciliation") }, scheduleMetadata = { fail("duplicate metadata") }))
        released.complete(Unit)
        first.join()
        assertEquals(1, inventories)
        assertTrue(controller.awaitReady())
    }
    @Test fun lateStorageFailureClosesPreviouslyReadyBarrier() = runBlocking {
        val requests = OfflineRequestState()
        val controller = OfflineRestorationController(requests)
        assertTrue(controller.recover(inventory = {}, reconcile = {}, scheduleMetadata = {}))
        controller.invalidate()
        assertEquals(OfflineRestorePhase.FAILED, controller.state.value)
        assertFalse(controller.awaitReady())
        assertNull(requests.begin("song", emptySet(), false))
        assertTrue(controller.recover(inventory = {}, reconcile = {}, scheduleMetadata = {}))
    }
}
