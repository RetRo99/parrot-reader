package com.retro99.base.ownvoice

import kotlin.test.Test
import kotlin.test.assertEquals

/** When a failed sync is retried in the background (QA-BUG -9): the decision as plain logic. */
class OwnVoiceBackgroundSyncTest {
    private fun state(dirty: Boolean, deleted: Boolean = false) = OwnVoiceLocalState(base = 3, sha256 = "ab", deleted = deleted, dirty = dirty, intent = "i")

    @Test
    fun `a change waiting for the cloud schedules a retry`() {
        assertEquals(true, shouldScheduleOwnVoiceSync(enabled = true, signedIn = true, local = state(dirty = true)))
        assertEquals(true, shouldScheduleOwnVoiceSync(enabled = true, signedIn = true, local = state(dirty = true, deleted = true)))
    }

    @Test
    fun `nothing waiting schedules nothing`() {
        assertEquals(false, shouldScheduleOwnVoiceSync(enabled = true, signedIn = true, local = state(dirty = false)))
        assertEquals(false, shouldScheduleOwnVoiceSync(enabled = true, signedIn = true, local = null))
    }

    @Test
    fun `a build with the feature off never schedules anything`() =
        assertEquals(false, shouldScheduleOwnVoiceSync(enabled = false, signedIn = true, local = state(dirty = true)))

    @Test
    fun `a signed out phone schedules nothing because there is no cloud to reach`() =
        assertEquals(false, shouldScheduleOwnVoiceSync(enabled = true, signedIn = false, local = state(dirty = true)))

    @Test
    fun `a pass that synced or has nothing to do is finished`() {
        assertEquals(true, ownVoiceSyncFinished(OwnVoiceSyncOutcome.Synced))
        assertEquals(true, ownVoiceSyncFinished(OwnVoiceSyncOutcome.SignedOut))
        assertEquals(true, ownVoiceSyncFinished(OwnVoiceSyncOutcome.RejectedDownload))
    }

    @Test
    fun `a busy pass and a failed one run again later`() {
        assertEquals(false, ownVoiceSyncFinished(OwnVoiceSyncOutcome.Busy))
        assertEquals(false, ownVoiceSyncFinished(null))
    }
}
