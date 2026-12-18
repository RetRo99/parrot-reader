package com.retro99.cloudaccount.ui

import com.retro99.cloudaccount.domain.CloudPendingChangeKind
import com.retro99.cloudaccount.domain.CloudPendingChanges
import com.retro99.sync.domain.SyncStatus
import com.retro99.sync.domain.SyncPhase
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CloudPendingPresentationTest {
    @Test
    fun `waiting changes prevent all synced status`() {
        assertFalse(isCloudAccountSynced(true, "2026-10-13T00:00:00Z", SyncStatus.Idle(), changes(1)))
        assertTrue(isCloudAccountSynced(true, "2026-10-13T00:00:00Z", SyncStatus.Idle(), CloudPendingChanges()))
    }

    @Test
    fun `preserved conflicts do not prevent synced status when no changes are uploadable`() {
        assertTrue(isCloudAccountSynced(
            true,
            "2026-10-13T00:00:00Z",
            SyncStatus.Idle(pendingCount = 1),
            CloudPendingChanges(),
        ))
    }

    @Test
    fun `a change refused for good is not all synced`() {
        assertFalse(isCloudAccountSynced(true, "2026-10-13T00:00:00Z", SyncStatus.Idle(), CloudPendingChanges(refusedForGoodCount = 1)))
    }

    @Test
    fun `not enabled or active sync is not all synced`() {
        assertFalse(isCloudAccountSynced(false, "2026-10-13T00:00:00Z", SyncStatus.Idle(), CloudPendingChanges()))
        assertFalse(isCloudAccountSynced(true, "2026-10-13T00:00:00Z", SyncStatus.Running(SyncPhase.PREPARING), CloudPendingChanges()))
    }

    private fun changes(count: Int) = CloudPendingChanges(
        uploadableByKind = mapOf(CloudPendingChangeKind.SETTINGS to count),
    )
}
