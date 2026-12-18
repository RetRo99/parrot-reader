package com.retro99.cloudaccount.ui

import com.retro99.cloudaccount.domain.CloudPendingChangeKind
import com.retro99.cloudaccount.domain.CloudPendingChanges
import com.retro99.sync.domain.SyncResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class SignOutSyncFeedbackTest {
    @Test
    fun `completed empty sync reports everything synced`() {
        assertEquals(
            SignOutSyncFeedback.Synced,
            signOutSyncFeedback(SyncResult.Completed(2, 0, 0), CloudPendingChanges()),
        )
    }

    @Test
    fun `offline sync reports offline and retains the pending count`() {
        assertEquals(
            SignOutSyncFeedback.Offline,
            signOutSyncFeedback(SyncResult.Offline(3), changes(3)),
        )
    }

    @Test
    fun `failed sync reports failure and completed pass with remaining changes reports remaining`() {
        assertEquals(
            SignOutSyncFeedback.Failed,
            signOutSyncFeedback(SyncResult.Failed("failed"), changes(2)),
        )
        assertEquals(
            SignOutSyncFeedback.Remaining,
            signOutSyncFeedback(SyncResult.Completed(1, 0, 1), changes(1)),
        )
    }

    @Test
    fun `a change that can never send is reported as lost on sign out not as still waiting`() {
        assertEquals(
            SignOutSyncFeedback.WillBeLost,
            signOutSyncFeedback(
                SyncResult.Completed(0, 0, 0),
                CloudPendingChanges(parkedByKind = mapOf(CloudPendingChangeKind.SAVED_ITEMS to 1)),
            ),
        )
    }

    @Test
    fun `queued changes still waiting win over parked ones after a completed sync`() {
        assertEquals(
            SignOutSyncFeedback.Remaining,
            signOutSyncFeedback(
                SyncResult.Completed(0, 0, 1),
                CloudPendingChanges(
                    uploadableByKind = mapOf(CloudPendingChangeKind.SAVED_ITEMS to 1),
                    parkedByKind = mapOf(CloudPendingChangeKind.SAVED_ITEMS to 1),
                ),
            ),
        )
    }

    @Test
    fun `preserved conflicts are not reported as uploadable remaining changes`() {
        assertEquals(
            SignOutSyncFeedback.Conflicts,
            signOutSyncFeedback(
                SyncResult.Completed(0, 0, 0),
                CloudPendingChanges(conflictsByKind = mapOf(CloudPendingChangeKind.READING_POSITIONS to 10)),
            ),
        )
    }

    @Test
    fun `still waiting counts only the queued changes never the ones that cannot send`() {
        val pending = CloudPendingChanges(
            uploadableByKind = mapOf(CloudPendingChangeKind.SAVED_ITEMS to 2),
            parkedByKind = mapOf(CloudPendingChangeKind.BOOKS to 3),
        )

        assertEquals(2, signOutFeedbackCount(SignOutSyncFeedback.Offline, pending))
        assertEquals(2, signOutFeedbackCount(SignOutSyncFeedback.Failed, pending))
        assertEquals(2, signOutFeedbackCount(SignOutSyncFeedback.Remaining, pending))
        assertEquals(3, signOutFeedbackCount(SignOutSyncFeedback.WillBeLost, pending))
        assertEquals(5, pending.signOutLossCount)
    }

    @Test
    fun `offline or failed with only changes that cannot send shows the lost message not still waiting zero`() {
        val onlyParked = CloudPendingChanges(parkedByKind = mapOf(CloudPendingChangeKind.BOOKS to 1))

        assertEquals(SignOutSyncFeedback.WillBeLostUnsent, SignOutSyncFeedback.Offline.shownFor(onlyParked))
        assertEquals(SignOutSyncFeedback.WillBeLostUnsent, SignOutSyncFeedback.Failed.shownFor(onlyParked))
        assertEquals(SignOutSyncFeedback.Offline, SignOutSyncFeedback.Offline.shownFor(changes(1)))
        assertEquals(SignOutSyncFeedback.Offline, SignOutSyncFeedback.Offline.shownFor(CloudPendingChanges()))
    }

    @Test
    fun `offline with only unsendable rows does not say the sync finished`() {
        val onlyParked = CloudPendingChanges(parkedByKind = mapOf(CloudPendingChangeKind.BOOKS to 2))

        // WillBeLost is the message that begins "Sync finished.": only a completed pass may show it.
        assertNotEquals(SignOutSyncFeedback.WillBeLost, SignOutSyncFeedback.Offline.shownFor(onlyParked))
        assertNotEquals(SignOutSyncFeedback.WillBeLost, SignOutSyncFeedback.Failed.shownFor(onlyParked))
        assertEquals(
            SignOutSyncFeedback.WillBeLost,
            signOutSyncFeedback(SyncResult.Completed(0, 0, 0), onlyParked).shownFor(onlyParked),
        )
        assertEquals(2, signOutFeedbackCount(SignOutSyncFeedback.WillBeLostUnsent, onlyParked))
    }

    @Test
    fun `offline with one due reopen row shows still waiting one`() {
        // The data layer counts a due reopen row as waiting (uploadable), so it is not turned into the lost message.
        val dueReopen = CloudPendingChanges(uploadableByKind = mapOf(CloudPendingChangeKind.BOOKS to 1))
        val shown = signOutSyncFeedback(SyncResult.Offline(1), dueReopen).shownFor(dueReopen)

        assertEquals(SignOutSyncFeedback.Offline, shown)
        assertEquals(1, signOutFeedbackCount(shown, dueReopen))
        assertEquals(1, dueReopen.signOutLossCount)
    }

    private fun changes(count: Int) = CloudPendingChanges(
        uploadableByKind = mapOf(CloudPendingChangeKind.READING_POSITIONS to count),
    )
}
