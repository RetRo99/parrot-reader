package com.retro99.cloudaccount.ui

import com.retro99.sync.domain.SyncPhase
import com.retro99.sync.domain.SyncStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * The Parrot Cloud screen kept "N changes waiting" after a sync had emptied the outbox
 * (Parrot_B, 2026-10-15). The sync status is a StateFlow: a run that starts and ends between
 * two turns of the screen's collector reaches it as Completed alone, with no Running before it.
 */
class PendingReloadsTest {
    @Test
    fun `a sync seen only as Completed still reloads the pending count`() = runTest {
        val status = MutableStateFlow<SyncStatus>(SyncStatus.Completed(1, 0, 0, "10:00"))
        var reloads = 0
        backgroundScope.launch { status.withPendingReloads { reloads++ }.collect() }
        runCurrent()
        reloads = 0

        status.value = SyncStatus.Running(SyncPhase.UPLOADING_CHANGES)
        status.value = SyncStatus.Completed(1, 0, 0, "10:01")
        runCurrent()

        assertEquals(1, reloads)
    }

    @Test
    fun `progress during a run does not reload`() = runTest {
        val status = MutableStateFlow<SyncStatus>(SyncStatus.Running(SyncPhase.PREPARING))
        var reloads = 0
        backgroundScope.launch { status.withPendingReloads { reloads++ }.collect() }
        runCurrent()
        status.value = SyncStatus.Running(SyncPhase.UPLOADING_CHANGES, completedItems = 3, totalItems = 9)
        runCurrent()

        assertEquals(0, reloads)
    }
}
