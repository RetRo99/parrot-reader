package com.retro99.base.ownvoice

import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Two phones of one account against a server with real compare-and-set (FakeCloud): what the person did last is what both
 * phones end with, whatever order the calls interleave in, through failures and app restarts.
 */
class OwnVoiceTwoPhonesTest {
    private val cloud = FakeCloud()
    private val a = Phone(cloud)
    private val b = Phone(cloud)
    private val row get() = cloud.rows[FakeCloud.A]

    /** Both phones sync until nothing moves; then they hold the same thing and the cloud holds it too. */
    private suspend fun settle() {
        repeat(3) { a.sync(); b.sync() }
        assertEquals(a.sample, b.sample, "both phones hold the same voice")
        assertEquals(row?.takeIf { !it.deleted }?.sha, a.sample, "the cloud names the voice the phones hold")
        assertEquals(false, a.store().state()?.dirty ?: false, "nothing is waiting on the first phone")
        assertEquals(false, b.store().state()?.dirty ?: false, "nothing is waiting on the second phone")
        assertEquals(setOfNotNull(a.sample), cloud.objects.keys.map { it.substringAfter('/') }.toSet(), "only the current sample is stored")
    }

    @AfterTest
    fun `the state never names a sample that is not stored`() = cloud.assertSound()

    // ---- what the person did last wins ----

    @Test
    fun `a recording reaches the other phone`() = runTest {
        val first = a.store().save(speech(1))
        settle()
        assertEquals(first.sha256, b.sample)
    }

    @Test
    fun `a delete made after a recording removes it everywhere`() = runTest {
        a.store().save(speech(1))
        settle()
        b.store().delete()
        settle()
        assertNull(a.sample)
        assertEquals(1, a.deletedDerived)
        assertEquals(true, row?.deleted)
        assertTrue(cloud.objects.isEmpty())
    }

    @Test
    fun `a recording made after a delete is kept everywhere`() = runTest {
        a.store().save(speech(1))
        settle()
        b.store().delete()
        settle()
        val again = a.store().save(speech(2))
        settle()
        assertEquals(again.sha256, b.sample)
    }

    @Test
    fun `a recording on a phone that has no state yet is kept over a delete it never saw`() = runTest {
        a.store().save(speech(1))
        a.sync()
        a.store().delete()
        a.sync() // the cloud: deleted, revision 2
        val fresh = b.store().save(speech(2)) // b has never synced
        settle()
        assertEquals(fresh.sha256, a.sample)
        assertEquals(0, b.deletedDerived)
    }

    @Test
    fun `a newer recording on another phone replaces this phone's synced one`() = runTest {
        a.store().save(speech(1))
        settle()
        val newer = b.store().save(speech(2))
        settle()
        assertEquals(newer.sha256, a.sample)
    }

    // ---- delete and record racing on two phones ----

    @Test
    fun `a delete and a recording at once - the recording reaches the server last and stands`() = runTest {
        a.store().save(speech(1))
        settle()
        a.store().delete()
        val recorded = b.store().save(speech(2))
        // b has uploaded its sample and is about to change the state when a's whole delete pass runs.
        cloud.before["setState"] = { a.sync() }
        b.sync()
        settle()
        assertEquals(recorded.sha256, a.sample)
        assertEquals(3L, row?.revision) // 1 the sample, 2 a's delete, 3 b's recording, and nothing else
    }

    @Test
    fun `a delete and a recording at once - the delete reaches the server last and stands`() = runTest {
        a.store().save(speech(1))
        settle()
        a.store().delete()
        b.store().save(speech(2))
        cloud.before["setState"] = { b.sync() } // b's whole push runs between a's read and its write
        a.sync()
        settle()
        assertNull(b.sample)
        assertEquals(true, row?.deleted)
        assertEquals(1, b.deletedDerived)
    }

    @Test
    fun `a delete's tidying up that removes a sample another phone has only uploaded makes that phone upload it again`() = runTest {
        a.store().save(speech(1))
        settle()
        a.store().delete()
        val recorded = b.store().save(speech(2))
        // b: uploaded, then a's delete pass (state change and tidying up, which removes b's not yet current sample), then b's state change.
        cloud.before["setState"] = { a.sync() }
        b.sync()
        assertEquals(listOf("upload", "upload"), cloud.log.filter { it == "upload" }.takeLast(2))
        assertEquals(recorded.sha256, row?.sha)
        cloud.assertSound()
        settle()
        assertEquals(recorded.sha256, a.sample)
    }

    @Test
    fun `two deletes at once are one delete`() = runTest {
        a.store().save(speech(1))
        settle()
        a.store().delete()
        b.store().delete()
        cloud.before["setState"] = { b.sync() }
        a.sync()
        settle()
        assertEquals(2L, row?.revision)
    }

    @Test
    fun `two recordings at once end as one voice on both phones`() = runTest {
        a.store().save(speech(1))
        val second = b.store().save(speech(2))
        cloud.before["setState"] = { a.sync() } // a's whole push runs first; b then conflicts and pushes over it
        b.sync()
        settle()
        assertEquals(second.sha256, a.sample)
    }

    // ---- uploads that stop half-way, answers that never arrive ----

    @Test
    fun `an upload interrupted half-way changes nothing and the recording goes up at the next pass`() = runTest {
        val recorded = a.store().save(speech(1))
        cloud.breakNextUpload = true
        assertFailsWith<IllegalStateException> { a.sync() }
        assertNull(row)
        assertTrue(cloud.objects.isEmpty())
        assertEquals(true, a.store().state()?.dirty)
        settle()
        assertEquals(recorded.sha256, b.sample)
    }

    @Test
    fun `an upload interrupted half-way does not disturb the voice the other phone has`() = runTest {
        val first = b.store().save(speech(1))
        settle()
        val second = a.store().save(speech(2))
        cloud.breakNextUpload = true
        assertFailsWith<IllegalStateException> { a.sync() }
        b.sync()
        assertEquals(first.sha256, b.sample)
        cloud.assertSound()
        settle()
        assertEquals(second.sha256, b.sample)
    }

    @Test
    fun `a recording whose state change failed and that was then deleted leaves nothing in the cloud`() = runTest {
        a.store().save(speech(1))
        cloud.failSetState = true
        assertFailsWith<IllegalStateException> { a.sync() } // the sample is uploaded, the state never names it
        cloud.failSetState = false
        assertEquals(1, cloud.objects.size)
        a.store().delete()
        settle()
        assertTrue(cloud.objects.isEmpty())
    }

    @Test
    fun `a delete whose answer was lost is not made a second time over a recording made since`() = runTest {
        a.store().save(speech(1))
        settle()
        a.store().delete()
        cloud.loseNextSetStateAnswer = true
        assertFailsWith<IllegalStateException> { a.sync() } // the delete is in the cloud (revision 2); a does not know
        assertEquals(true, a.store().state()?.dirty)
        b.sync()
        val again = b.store().save(speech(2)) // b saw the delete, and the person recorded again
        b.sync()
        a.sync() // a still believes its delete is waiting
        assertEquals(again.sha256, row?.sha, "the recording made after the delete")
        settle()
        assertEquals(again.sha256, a.sample)
        assertEquals(3L, row?.revision)
    }

    @Test
    fun `a recording whose answer was lost is not pushed a second time over a delete made since`() = runTest {
        a.store().save(speech(1))
        cloud.loseNextSetStateAnswer = true
        assertFailsWith<IllegalStateException> { a.sync() }
        b.sync()
        b.store().delete() // b took the recording, and the person deleted it
        b.sync()
        a.sync()
        settle()
        assertNull(a.sample)
        assertEquals(true, row?.deleted)
        assertEquals(2L, row?.revision)
        assertTrue(cloud.objects.isEmpty(), "the second upload of the deleted recording was removed again")
    }

    @Test
    fun `a recording whose answer was lost and that nobody changed since is simply synced`() = runTest {
        val recorded = a.store().save(speech(1))
        cloud.loseNextSetStateAnswer = true
        assertFailsWith<IllegalStateException> { a.sync() }
        cloud.log.clear()
        a.sync()
        assertEquals(listOf("read"), cloud.log) // no second state change: the cloud already holds it
        settle()
        assertEquals(recorded.sha256, b.sample)
        assertEquals(1L, row?.revision)
    }

    @Test
    fun `a delete whose tidying up failed is tidied by the next pass of any phone`() = runTest {
        a.store().save(speech(1))
        settle()
        a.store().delete()
        cloud.failCleanup = true
        a.sync() // the delete is in the cloud; its sample could not be removed
        cloud.failCleanup = false
        assertEquals(1, cloud.objects.size)
        b.sync() // b only takes the delete, and tidies up after itself
        assertTrue(cloud.objects.isEmpty())
    }

    @Test
    fun `a sample replaced and tidied away while this phone downloads it is followed by the new one in the same pass`() = runTest {
        a.store().save(speech(1))
        a.sync()
        val newer = a.store().save(speech(2))
        cloud.before["download"] = { a.sync() } // b read the state; a replaces the sample before b fetches it
        assertEquals(OwnVoiceSyncOutcome.Synced, b.sync())
        assertEquals(newer.sha256, b.sample)
    }

    // ---- the person changes the voice while a pass runs ----

    @Test
    fun `a delete during this phone's upload is pushed in the same pass and reaches the other phone`() = runTest {
        a.store().save(speech(1))
        cloud.before["setState"] = { a.store().delete() }
        a.sync()
        assertEquals(true, row?.deleted)
        settle()
        assertNull(b.sample)
    }

    @Test
    fun `a recording made while the cloud's sample downloads is not overwritten by it`() = runTest {
        a.store().save(speech(1))
        a.sync()
        lateinit var mine: OwnVoiceSampleInfo
        cloud.before["download"] = { mine = b.store().save(speech(2)) }
        b.sync()
        assertEquals(mine.sha256, b.sample)
        settle()
        assertEquals(mine.sha256, a.sample)
    }

    @Test
    fun `a recording made while the cloud's delete arrives is not removed by it`() = runTest {
        a.store().save(speech(1))
        settle()
        a.store().delete()
        a.sync()
        lateinit var mine: OwnVoiceSampleInfo
        cloud.before["read"] = { mine = b.store().save(speech(2)) }
        b.sync()
        assertEquals(mine.sha256, b.sample)
        assertEquals(0, b.deletedDerived)
        settle()
        assertEquals(mine.sha256, a.sample)
    }

    // ---- app restarts between steps ----

    @Test
    fun `a recording waits through a restart`() = runTest {
        val recorded = a.store().save(speech(1))
        a.restart()
        settle()
        assertEquals(recorded.sha256, b.sample)
    }

    @Test
    fun `a delete waits through a restart`() = runTest {
        a.store().save(speech(1))
        settle()
        a.store().delete()
        a.restart()
        b.restart()
        settle()
        assertNull(b.sample)
    }

    @Test
    fun `a restart after the upload and before the state change loses nothing`() = runTest {
        val recorded = a.store().save(speech(1))
        cloud.failSetState = true
        assertFailsWith<IllegalStateException> { a.sync() }
        cloud.failSetState = false
        a.restart()
        settle()
        assertEquals(recorded.sha256, b.sample)
    }

    @Test
    fun `a restart after a lost answer does not repeat the change`() = runTest {
        a.store().save(speech(1))
        settle()
        a.store().delete()
        cloud.loseNextSetStateAnswer = true
        assertFailsWith<IllegalStateException> { a.sync() }
        a.restart()
        b.sync()
        val again = b.store().save(speech(2))
        b.sync()
        b.restart()
        settle()
        assertEquals(again.sha256, a.sample)
    }

    @Test
    fun `restarts between every step of a long history end with the last thing the person did`() = runTest {
        a.store().save(speech(1)); a.restart(); a.sync(); b.restart(); b.sync()
        b.store().delete(); b.restart(); b.sync(); a.restart(); a.sync()
        a.store().save(speech(2)); a.restart(); a.sync()
        val last = b.store().save(speech(3)); b.restart() // b has not seen speech(2): its recording is still the newer change
        settle()
        assertEquals(last.sha256, a.sample)
    }
}
