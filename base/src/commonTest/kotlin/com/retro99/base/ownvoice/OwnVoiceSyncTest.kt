package com.retro99.base.ownvoice

import kotlin.test.Test
import kotlin.test.assertEquals

class OwnVoiceSyncTest {
    private fun local(base: Long, sha: String = "h", deleted: Boolean = false, dirty: Boolean = false) =
        OwnVoiceLocalState(base, if (deleted) "" else sha, deleted, dirty)

    private fun remote(revision: Long, sha: String = "h", deleted: Boolean = false) =
        OwnVoiceRemoteState(revision, if (deleted) "" else sha, deleted)

    private fun decide(l: OwnVoiceLocalState?, r: OwnVoiceRemoteState?) = decideOwnVoiceSync(l, r)

    @Test fun `nothing anywhere does nothing`() = assertEquals(OwnVoiceSyncAction.Nothing, decide(null, null))

    @Test fun `a cloud sample this phone lacks is downloaded`() = assertEquals(OwnVoiceSyncAction.Download, decide(null, remote(5)))

    @Test fun `a cloud delete this phone never had does nothing`() = assertEquals(OwnVoiceSyncAction.Nothing, decide(null, remote(5, deleted = true)))

    @Test fun `a new recording on a phone with an empty cloud is pushed against revision 0`() =
        assertEquals(OwnVoiceSyncAction.PushSample(0), decide(local(0, dirty = true), null))

    @Test fun `a new recording is pushed against the revision the server has`() =
        assertEquals(OwnVoiceSyncAction.PushSample(4), decide(local(4, "new", dirty = true), remote(4, "old")))

    @Test fun `a recording waiting here is pushed over a sample this phone has never seen`() =
        assertEquals(OwnVoiceSyncAction.PushSample(6), decide(local(2, "mine", dirty = true), remote(6, "theirs")))

    @Test fun `a recording waiting here that the cloud already holds only moves the base`() =
        assertEquals(OwnVoiceSyncAction.MarkSynced(6), decide(local(2, "mine", dirty = true), remote(6, "mine")))

    @Test fun `the cloud's newer sample replaces a clean local one`() =
        assertEquals(OwnVoiceSyncAction.Download, decide(local(2, "old"), remote(6, "new")))

    @Test fun `the same sample at a newer revision only moves the base`() =
        assertEquals(OwnVoiceSyncAction.MarkSynced(6), decide(local(2, "same"), remote(6, "same")))

    @Test fun `up to date does nothing`() = assertEquals(OwnVoiceSyncAction.Nothing, decide(local(5), remote(5)))

    @Test fun `a newer cloud delete removes a clean local sample`() =
        assertEquals(OwnVoiceSyncAction.DeleteLocal, decide(local(5), remote(9, deleted = true)))

    @Test fun `a recording waiting here is pushed over a newer cloud delete`() =
        assertEquals(OwnVoiceSyncAction.PushSample(9), decide(local(5, "mine", dirty = true), remote(9, deleted = true)))

    @Test fun `a delete made here is pushed over whatever the cloud holds`() {
        assertEquals(OwnVoiceSyncAction.PushDelete(9), decide(local(5, deleted = true, dirty = true), remote(9, "theirs")))
        assertEquals(OwnVoiceSyncAction.PushDelete(5), decide(local(5, deleted = true, dirty = true), remote(5)))
    }

    @Test fun `a delete made here that the cloud already has only moves the base`() =
        assertEquals(OwnVoiceSyncAction.MarkSynced(9), decide(local(5, deleted = true, dirty = true), remote(9, deleted = true)))

    @Test fun `a delete made here for a cloud that never had a voice is pushed against 0`() =
        assertEquals(OwnVoiceSyncAction.PushDelete(0), decide(local(0, deleted = true, dirty = true), null))

    @Test fun `a clean local delete and an unchanged cloud do nothing`() =
        assertEquals(OwnVoiceSyncAction.Nothing, decide(local(5, deleted = true), remote(5, deleted = true)))

    @Test fun `a recording on another phone after this phone's delete is downloaded`() =
        assertEquals(OwnVoiceSyncAction.Download, decide(local(5, deleted = true), remote(8, "theirs")))

    @Test fun `a phone with nothing waiting never writes - not even to a cloud that lost its row`() =
        assertEquals(OwnVoiceSyncAction.Nothing, decide(local(5), null))

    @Test fun `the base decides nothing for a waiting change`() {
        for (base in listOf(0L, 3L, 7L, 99L)) {
            assertEquals(OwnVoiceSyncAction.PushSample(7), decide(local(base, "mine", dirty = true), remote(7, "theirs")))
            assertEquals(OwnVoiceSyncAction.PushDelete(7), decide(local(base, deleted = true, dirty = true), remote(7, "theirs")))
        }
    }

    @Test fun `a clean local tombstone with no cloud row does nothing`() =
        assertEquals(OwnVoiceSyncAction.Nothing, decide(local(5, deleted = true), null))

    // ---- round 4 ----

    @Test fun `a recording made here is pushed over a delete this phone has never seen`() =
        assertEquals(OwnVoiceSyncAction.PushSample(7), decide(local(0, "mine", dirty = true), remote(7, deleted = true)))
}
