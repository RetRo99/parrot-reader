package com.retro99.parrot

import com.retro99.sync.domain.SyncPhase
import com.retro99.sync.domain.SyncStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** [syncOnLocalChanges]: when a local edit starts a sync, and when it does not. */
@OptIn(ExperimentalCoroutinesApi::class)
class LocalChangeSyncTriggerTest {
    private val changes = MutableSharedFlow<Any?>()
    private val status = MutableStateFlow<SyncStatus>(SyncStatus.Idle())
    private val active = MutableStateFlow<Boolean?>(true)
    private val requests = mutableListOf<Long>()

    private fun TestScope.start() {
        backgroundScope.syncOnLocalChanges(changes, status, active, { testScheduler.currentTime }) {
            requests += testScheduler.currentTime
        }
        runCurrent()
    }

    @Test
    fun aLocalEditSyncsThreeSecondsAfterTheLastEdit() = runTest {
        start()

        changes.emit(Unit)
        advanceTimeBy(1_000)
        changes.emit(Unit)
        advanceTimeBy(2_999)
        assertEquals(emptyList(), requests)

        advanceTimeBy(2)
        runCurrent()
        assertEquals(listOf(4_000L), requests)
    }

    private val done = SyncStatus.Completed(pushedCount = 1, pulledCount = 1, pendingCount = 0, completedAt = "now")

    @Test
    fun anEditDuringASyncIsPushedAfterIt() = runTest {
        start()

        status.value = SyncStatus.Running(SyncPhase.APPLYING)
        runCurrent()
        changes.emit(Unit)
        advanceTimeBy(60_000)
        assertEquals(emptyList(), requests)

        status.value = done
        runCurrent()
        advanceTimeBy(ECHO_MS + 3_001)
        runCurrent()
        assertEquals(1, requests.size)
    }

    @Test
    fun anEditInsideTheEchoWindowIsPushedAfterIt() = runTest {
        start()

        status.value = SyncStatus.Running(SyncPhase.APPLYING)
        runCurrent()
        status.value = done
        runCurrent()
        advanceTimeBy(500)
        changes.emit(Unit)
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(1, requests.size)
    }

    @Test
    fun aSyncThatWritesNothingStartsNoSecondPass() = runTest {
        start()

        status.value = SyncStatus.Running(SyncPhase.APPLYING)
        runCurrent()
        status.value = done
        runCurrent()
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(emptyList(), requests)
    }

    @Test
    fun anEditKeptDuringASyncIsDroppedWhenSignedOutBeforeTheWindowEnds() = runTest {
        start()

        status.value = SyncStatus.Running(SyncPhase.APPLYING)
        runCurrent()
        changes.emit(Unit)
        status.value = done
        runCurrent()
        active.value = false
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(emptyList(), requests)
    }

    @Test
    fun nothingIsRequestedWhileSignedOut() = runTest {
        active.value = false
        start()

        changes.emit(Unit)
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(emptyList(), requests)
        coroutineContext.cancelChildren()
    }
}
