package com.retro99.cloudaccount.ui

import com.retro99.cloudaccount.domain.CloudPendingChangeKind
import com.retro99.cloudaccount.domain.CloudPendingChanges
import com.retro99.cloudaccount.domain.shouldEnableSyncOnLink
import com.retro99.sync.domain.SyncPhase
import com.retro99.sync.domain.SyncStatus
import com.retro99.translations.StringRes
import resources.translations.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class ParrotCloudPresentationTest {
    @Test
    fun `changes waiting are the cards one status and a running sync keeps its own`() {
        assertTrue(showsWaitingTitle(SyncStatus.Idle(), 1))
        assertFalse(showsWaitingTitle(SyncStatus.Idle(), 0))
        assertFalse(showsWaitingTitle(SyncStatus.Running(SyncPhase.PREPARING), 3))
        assertFalse(showsWaitingTitle(SyncStatus.Offline(3), 3))
    }

    @Test
    fun `storage warning starts above ninety percent and ignores absent quota`() {
        assertFalse(isStorageAlmostFull(90, 100))
        assertTrue(isStorageAlmostFull(91, 100))
        assertTrue(isStorageAlmostFull(110, 100))
        assertFalse(isStorageAlmostFull(10, 0))
    }

    @Test
    fun `over the limit starts above the quota`() {
        assertFalse(isStorageOverLimit(100, 100))
        assertTrue(isStorageOverLimit(264, 25))
        assertFalse(isStorageOverLimit(10, 0))
    }

    @Test
    fun `sync starts on at link only when nothing waits to merge`() {
        assertTrue(shouldEnableSyncOnLink(CloudPendingChanges()))
        assertFalse(shouldEnableSyncOnLink(CloudPendingChanges(mapOf(CloudPendingChangeKind.BOOKS to 2))))
        assertFalse(shouldEnableSyncOnLink(CloudPendingChanges(conflictsByKind = mapOf(CloudPendingChangeKind.READING_POSITIONS to 1))))
    }

    @Test
    fun `delete requires exact confirmation`() {
        assertTrue(canConfirmDeletion("DELETE"))
        listOf("", "delete", " DELETE", "DELETE ").forEach { assertFalse(canConfirmDeletion(it)) }
    }

    @Test
    fun `progress is real and clamped`() {
        assertNull(syncProgress(SyncStatus.Running(SyncPhase.PREPARING)))
        assertNull(syncProgress(SyncStatus.Running(SyncPhase.PULLING, totalItems = 0)))
        assertEquals(0.25f, syncProgress(SyncStatus.Running(SyncPhase.APPLYING, completedItems = 3, totalItems = 12)))
        assertEquals(1f, syncProgress(SyncStatus.Running(SyncPhase.UPLOADING_FILES, bytesTransferred = 20, totalBytes = 10)))
    }

    @Test
    fun `last sync handles missing invalid future and real timestamps`() {
        val now = Instant.parse("2026-10-03T12:00:00Z")
        assertNull(elapsedSyncMinutes(null, now))
        assertNull(elapsedSyncMinutes("bad timestamp", now))
        assertEquals(5L, elapsedSyncMinutes("2026-10-03T11:55:00Z", now))
        assertEquals(0L, elapsedSyncMinutes("2026-10-04T11:55:00Z", now))
    }

    @Test
    fun `transport errors become safe plain categories`() {
        assertEquals(SyncFailureKind.Network, syncFailureKind("Failed to connect to private.server"))
        assertEquals(SyncFailureKind.Network, syncFailureKind("Fail to fetch"))
        assertEquals(SyncFailureKind.Network, syncFailureKind("TypeError: Failed to fetch"))
        assertEquals(SyncFailureKind.Timeout, syncFailureKind("request timed out"))
        assertEquals(SyncFailureKind.Quota, syncFailureKind("quota_exceeded"))
        assertEquals(SyncFailureKind.Authentication, syncFailureKind("JWT expired"))
        assertEquals(SyncFailureKind.Other, syncFailureKind("SQL private diagnostic"))
        assertEquals(SyncFailureKind.AccountSuspended, syncFailureKind("cloud_account_suspended\nCode: P0001\nHint: null"))
        assertEquals(SyncFailureKind.DailyLimit, syncFailureKind("sync_daily_quota_exceeded\nCode: P0001\nHint: null"))
        assertEquals(SyncFailureKind.StorageLimit, syncFailureKind("cloud_account_storage_limit\nCode: P0001\nHint: null"))
        assertTrue(isServerSyncRefusal("cloud_account_suspended\nCode: P0001"))
        assertTrue(isServerSyncRefusal("sync_daily_quota_exceeded\nCode: P0001"))
        assertTrue(isServerSyncRefusal("cloud_account_storage_limit\nCode: P0001"))
        assertFalse(isServerSyncRefusal("request timed out"))
        assertFalse(isServerSyncRefusal("SQL private diagnostic"))
    }

    @Test
    fun `server refusals have their own words on the phone and on the web`() {
        listOf(true, false).forEach { web ->
            assertEquals(StringRes.parrot_cloud_account_suspended, syncErrorMessage("cloud_account_suspended\nCode: P0001", web, bookStorageEnabled = true))
        }
        assertEquals(StringRes.parrot_cloud_sync_daily_limit_web, syncErrorMessage("sync_daily_quota_exceeded", web = true, bookStorageEnabled = true))
        assertEquals(StringRes.parrot_cloud_sync_daily_limit, syncErrorMessage("sync_daily_quota_exceeded", web = false, bookStorageEnabled = true))
        assertEquals(StringRes.parrot_cloud_sync_storage_limit_web, syncErrorMessage("cloud_account_storage_limit", web = true, bookStorageEnabled = true))
        assertEquals(StringRes.parrot_cloud_sync_storage_limit, syncErrorMessage("cloud_account_storage_limit", web = false, bookStorageEnabled = true))
        assertEquals(StringRes.parrot_cloud_sync_error_web, syncErrorMessage("SQL private diagnostic", web = true, bookStorageEnabled = true))
    }
}
