package com.retro99.base.ownvoice

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

@OptIn(ExperimentalCoroutinesApi::class)
class OwnVoiceSyncRunTest {
    private val cloud = FakeCloud()
    private val phone = Phone(cloud)
    private val other = Phone(cloud)

    private fun OwnVoiceSampleStore.applyRemote(wav: ByteArray, revision: Long) = applyRemote(wav, revision, state())

    @Test
    fun `a new recording goes up as an object first and then a state`() = runTest {
        val wav = speech()
        val info = phone.store().save(wav)
        assertEquals(OwnVoiceSyncOutcome.Synced, phone.sync())
        assertEquals(listOf("read", "upload", "setState"), cloud.log)
        assertEquals(FakeCloud.Row(1, info.sha256, false), cloud.rows[FakeCloud.A])
        assertContentEquals(wav, cloud.objects["${FakeCloud.A}/${info.sha256}"])
        assertEquals(OwnVoiceLocalState(1, info.sha256, deleted = false, dirty = false), phone.store().state()?.copy(intent = ""))
    }

    @Test
    fun `a second pass changes nothing`() = runTest {
        phone.store().save(speech())
        phone.sync()
        cloud.log.clear()
        phone.sync()
        assertEquals(listOf("read"), cloud.log)
    }

    @Test
    fun `a new phone takes the cloud sample with the server revision`() = runTest {
        val wav = speech()
        phone.store().save(wav)
        phone.sync()
        assertEquals(OwnVoiceSyncOutcome.Synced, other.sync())
        assertContentEquals(wav, other.store().loadWav())
        assertEquals(1L, other.store().state()?.base)
    }

    @Test
    fun `a recording waiting on a phone that never synced replaces the cloud's and reaches the first phone`() = runTest {
        // No clock is read anywhere: a change that is still waiting is the newest thing its phone knows of, and the one
        // that reaches the server last stands.
        phone.store().save(speech(0))
        phone.sync()
        val second = other.store().save(speech(50)) // made before this phone ever synced: base 0
        other.sync()
        assertEquals(FakeCloud.Row(2, second.sha256, false), cloud.rows[FakeCloud.A])
        phone.sync()
        assertEquals(second.sha256, phone.sample)
        assertEquals(setOf("${FakeCloud.A}/${second.sha256}"), cloud.objects.keys)
    }

    @Test
    fun `two phones recording at once lose nothing silently and end the same`() = runTest {
        val a = speech(0)
        val b = speech(80)
        phone.store().save(a)
        other.store().save(b)
        cloud.before["setState"] = { other.sync() } // the other phone's whole pass runs between this one's read and write
        phone.sync()
        phone.sync()
        other.sync()
        assertContentEquals(phone.store().loadWav(), other.store().loadWav())
        assertEquals(cloud.rows[FakeCloud.A]?.sha, phone.store().info()?.sha256)
    }

    @Test
    fun `a recording made after another phone's delete is kept everywhere`() = runTest {
        phone.store().save(speech())
        phone.sync()
        other.sync()
        other.store().delete()
        other.sync() // the cloud now says: deleted, revision 2
        val again = phone.store().save(speech(20)) // recorded here before this phone saw the delete
        assertEquals(OwnVoiceSyncOutcome.Synced, phone.sync())
        assertEquals(again.sha256, phone.sample)
        assertEquals(0, phone.deletedDerived)
        assertEquals(FakeCloud.Row(3, again.sha256, false), cloud.rows[FakeCloud.A])
        other.sync()
        assertEquals(again.sha256, other.sample)
    }

    @Test
    fun `a delete on another phone between this phone's read and its write does not stop its recording`() = runTest {
        phone.store().save(speech())
        phone.sync()
        other.sync()
        val again = phone.store().save(speech(30)) // a new recording, waiting
        cloud.before["setState"] = { other.store().delete(); other.sync() } // the other phone deletes meanwhile: a conflict
        phone.sync()
        // The recording reaches the server after the delete, so it stands; the other phone takes it.
        assertEquals(FakeCloud.Row(3, again.sha256, false), cloud.rows[FakeCloud.A])
        other.sync()
        assertEquals(again.sha256, other.sample)
        cloud.assertSound()
    }

    @Test
    fun `a delete made here reaches the cloud and removes every stored sample`() = runTest {
        val info = phone.store().save(speech())
        phone.sync()
        phone.store().delete()
        assertEquals(OwnVoiceSyncOutcome.Synced, phone.sync())
        assertEquals(FakeCloud.Row(2, "", true), cloud.rows[FakeCloud.A])
        assertTrue(cloud.objects.isEmpty(), "objects left: ${cloud.objects.keys} (was ${info.sha256})")
        assertEquals(OwnVoiceLocalState(2, "", deleted = true, dirty = false), phone.store().state()?.copy(intent = ""))
    }

    @Test
    fun `a delete made here wins over a recording another phone made in the meantime`() = runTest {
        phone.store().save(speech())
        phone.sync()
        other.sync()
        other.store().save(speech(90))
        other.sync() // revision 2 holds the other phone's new recording
        phone.store().delete()
        phone.sync()
        assertTrue(cloud.rows[FakeCloud.A]!!.deleted)
        assertEquals(3L, cloud.rows[FakeCloud.A]!!.revision)
    }

    @Test
    fun `a delete in the cloud removes the local sample and everything made from it`() = runTest {
        phone.store().save(speech())
        phone.sync()
        other.sync()
        other.store().delete()
        other.sync()
        phone.sync()
        assertNull(phone.store().loadWav())
        assertEquals(1, phone.deletedDerived)
        assertEquals(2L, phone.store().state()?.base)
    }

    @Test
    fun `an old sample is removed after the new one is in place`() = runTest {
        val first = phone.store().save(speech(0))
        phone.sync()
        val second = phone.store().save(speech(60))
        phone.sync()
        assertEquals(setOf("${FakeCloud.A}/${second.sha256}"), cloud.objects.keys)
        assertTrue(first.sha256 != second.sha256)
    }

    @Test
    fun `the new object is stored before the old one goes`() = runTest {
        phone.store().save(speech(0))
        phone.sync()
        cloud.log.clear()
        phone.store().save(speech(60))
        phone.sync()
        assertEquals(listOf("read", "upload", "setState", "read", "delete"), cloud.log)
    }

    @Test
    fun `a failed cleanup does not fail a sync that worked`() = runTest {
        phone.store().save(speech())
        cloud.failCleanup = true
        assertEquals(OwnVoiceSyncOutcome.Synced, phone.sync())
        assertEquals(1L, cloud.rows[FakeCloud.A]?.revision)
    }

    @Test
    fun `an offline cloud leaves the phone's recording waiting and the error reaches the caller`() = runTest {
        phone.store().save(speech())
        cloud.failSetState = true
        assertFailsWith<IllegalStateException> { phone.sync() }
        assertTrue(phone.store().loadWav() != null)
        assertEquals(true, phone.store().state()?.dirty)
        assertNull(cloud.rows[FakeCloud.A])
        cloud.failSetState = false
        assertEquals(OwnVoiceSyncOutcome.Synced, phone.sync())
        assertEquals(1L, cloud.rows[FakeCloud.A]?.revision)
    }

    @Test
    fun `a failed upload never moves the state`() = runTest {
        phone.store().save(speech())
        cloud.failUpload = true
        assertFailsWith<IllegalStateException> { phone.sync() }
        assertNull(cloud.rows[FakeCloud.A])
    }

    @Test
    fun `signed out there is nothing to sync and it is not a failure`() = runTest {
        cloud.signedIn = null
        phone.store(null).save(speech())
        assertEquals(OwnVoiceSyncOutcome.SignedOut, phone.sync())
        assertTrue(cloud.log.isEmpty())
    }

    // ---- accounts ----

    @Test
    fun `a voice recorded under one account is never uploaded for another`() = runTest {
        val wav = speech()
        phone.store(FakeCloud.A).save(wav)
        cloud.signedIn = FakeCloud.B
        assertEquals(OwnVoiceSyncOutcome.Synced, phone.sync())
        assertNull(cloud.rows[FakeCloud.B])
        assertTrue(cloud.objects.isEmpty())
        assertNotNull(phone.store(FakeCloud.A).loadWav())
    }

    @Test
    fun `another account's delete never removes this account's sample`() = runTest {
        phone.store(FakeCloud.A).save(speech())
        cloud.rows[FakeCloud.B] = FakeCloud.Row(9, "", true)
        cloud.signedIn = FakeCloud.B
        phone.sync()
        assertNotNull(phone.store(FakeCloud.A).loadWav())
        assertEquals(0, phone.deletedDerived)
    }

    @Test
    fun `switching back finds the first account's sample and syncs it`() = runTest {
        val info = phone.store(FakeCloud.A).save(speech())
        cloud.signedIn = FakeCloud.B
        phone.sync()
        cloud.signedIn = FakeCloud.A
        phone.sync()
        assertEquals(info.sha256, cloud.rows[FakeCloud.A]?.sha)
    }

    @Test
    fun `an account switch in the middle of a pass uploads nothing to the new account`() = runTest {
        phone.store(FakeCloud.A).save(speech())
        cloud.switchAccountAfterRead = FakeCloud.B // signed in as A at the start, B after the first read
        assertFailsWith<IllegalStateException> { phone.sync() }
        assertTrue(cloud.objects.keys.none { it.startsWith(FakeCloud.B) })
        assertNull(cloud.rows[FakeCloud.B])
        assertNotNull(phone.store(FakeCloud.A).loadWav())
    }

    // ---- downloads ----

    private fun cloudHas(wav: ByteArray, claimedSha: String = sha256Hex(wav), revision: Long = 4) {
        cloud.rows[FakeCloud.A] = FakeCloud.Row(revision, claimedSha, false)
        cloud.objects["${FakeCloud.A}/$claimedSha"] = wav
    }

    @Test
    fun `a good download is kept`() = runTest {
        val wav = speech()
        cloudHas(wav)
        assertEquals(OwnVoiceSyncOutcome.Synced, phone.sync())
        assertContentEquals(wav, phone.store().loadWav())
    }

    @Test
    fun `a download whose bytes are not the hash the state names is refused and the voice stays`() = runTest {
        val mine = speech(0)
        phone.store().applyRemote(mine, revision = 2)
        cloudHas(speech(70), claimedSha = "f".repeat(64))
        assertEquals(OwnVoiceSyncOutcome.RejectedDownload, phone.sync())
        assertContentEquals(mine, phone.store().loadWav())
        assertEquals(2L, phone.store().state()?.base)
    }

    @Test
    fun `a download with an empty data chunk is refused`() = runTest {
        cloudHas(pcm16ToWav(ShortArray(0)))
        assertEquals(OwnVoiceSyncOutcome.RejectedDownload, phone.sync())
        assertNull(phone.store().loadWav())
    }

    @Test
    fun `a download that is not a wav is refused`() = runTest {
        cloudHas(ByteArray(2000) { 5 })
        assertEquals(OwnVoiceSyncOutcome.RejectedDownload, phone.sync())
        assertNull(phone.store().loadWav())
    }

    @Test
    fun `a download too short to use is refused`() = runTest {
        cloudHas(pcm16ToWav(ShortArray(16_000) { 9000 }))
        assertEquals(OwnVoiceSyncOutcome.RejectedDownload, phone.sync())
        assertNull(phone.store().loadWav())
    }

    @Test
    fun `a silent download is refused`() = runTest {
        cloudHas(pcm16ToWav(ShortArray(16_000 * 5)))
        assertEquals(OwnVoiceSyncOutcome.RejectedDownload, phone.sync())
        assertNull(phone.store().loadWav())
    }

    @Test
    fun `a clipped download is refused`() = runTest {
        cloudHas(pcm16ToWav(ShortArray(16_000 * 5) { if (it % 2 == 0) 32_700 else -32_700 }))
        assertEquals(OwnVoiceSyncOutcome.RejectedDownload, phone.sync())
        assertNull(phone.store().loadWav())
    }

    @Test
    fun `a download that is missing from storage keeps the current voice`() = runTest {
        phone.store().applyRemote(speech(0), revision = 1)
        cloud.rows[FakeCloud.A] = FakeCloud.Row(5, "e".repeat(64), false)
        assertEquals(OwnVoiceSyncOutcome.RejectedDownload, phone.sync())
        assertNotNull(phone.store().loadWav())
    }

    // ---- round 4: the review's findings ----

    @Test
    fun `a recording made on a phone that never synced is kept when the cloud holds another phone's delete`() = runTest {
        other.store().save(speech(0))
        other.sync()
        other.store().delete()
        other.sync() // the cloud: deleted, revision 2
        val info = phone.store().save(speech(40)) // this phone has seen nothing: base 0
        assertEquals(OwnVoiceSyncOutcome.Synced, phone.sync())
        assertEquals(info.sha256, phone.store().info()?.sha256, "the new recording on the phone")
        assertEquals(FakeCloud.Row(3, info.sha256, false), cloud.rows[FakeCloud.A])
        other.sync()
        assertEquals(info.sha256, other.store().info()?.sha256, "the new recording on the other phone")
    }

    @Test
    fun `a delete made during a slow upload still reaches the cloud`() = runTest {
        phone.store().save(speech())
        cloud.before["setState"] = { phone.store().delete() } // the person deletes while the pass is between upload and state
        phone.sync()
        phone.sync()
        assertEquals(true, cloud.rows[FakeCloud.A]?.deleted, "the cloud says deleted")
        assertTrue(cloud.objects.isEmpty(), "samples left in the cloud: ${cloud.objects.size}")
        assertNull(phone.store().info())
    }

    @Test
    fun `a recording made again during a slow upload is the one that ends in the cloud`() = runTest {
        phone.store().save(speech(0))
        val second = speech(60)
        cloud.before["setState"] = { phone.store().save(second) }
        phone.sync()
        phone.sync()
        assertEquals(sha256Hex(second), cloud.rows[FakeCloud.A]?.sha, "the cloud's sample")
        assertEquals(sha256Hex(second), phone.store().info()?.sha256, "the phone's sample")
        assertEquals(false, phone.store().state()?.dirty)
    }

    @Test
    fun `two passes for one account never run at the same time`() = runTest {
        phone.store().save(speech())
        val gate = CompletableDeferred<Unit>()
        cloud.uploadGate = gate
        val first = launch { phone.sync() }
        runCurrent()
        val second = launch { phone.sync() }
        runCurrent()
        assertEquals(listOf("read"), cloud.log, "cloud calls while the first pass is still uploading")
        gate.complete(Unit)
        first.join()
        second.join()
        assertEquals(1L, cloud.rows[FakeCloud.A]?.revision)
    }

    @Test
    fun `a recording made again at any moment of a pass never stores bytes under another recording's hash`() = runTest {
        for (moment in 1..12) {
            val cloud = FakeCloud()
            val fs = ReadHookFileSystem(FakeFileSystem())
            val phone = Phone(cloud, fs)
            phone.store().save(speech(0))
            fs.countdown = moment
            fs.onRead = { phone.store().save(speech(60)) }
            runCatching { phone.sync() }.exceptionOrNull()?.let { fail("a re-record at file read $moment of the pass: ${it.message}") }
            fs.onRead = null
            phone.sync()
            phone.sync()
            assertEquals(phone.store().info()?.sha256, cloud.rows[FakeCloud.A]?.sha, "the cloud's sample after a re-record at file read $moment")
        }
    }

    @Test
    fun `tidying up after a push never removes the sample another phone made current meanwhile`() = runTest {
        phone.store().save(speech(0))
        phone.sync()
        phone.store().save(speech(60))
        val theirs = speech(90)
        // Between this phone's state change and its tidying up, the other phone catches up, records and pushes.
        cloud.before["list"] = {
            other.sync()
            other.store().save(theirs)
            other.sync()
        }
        phone.sync()
        val current = cloud.rows[FakeCloud.A]!!
        assertEquals(sha256Hex(theirs), current.sha, "the other phone's recording is current")
        assertTrue("${FakeCloud.A}/${current.sha}" in cloud.objects.keys, "the state names a sample that is not stored any more (${cloud.objects.size} stored)")
        assertEquals(0, cloud.refusedDeletes, "this phone asked the server to remove the current sample")
    }

    @Test
    fun `a sample made current after this phone read the state again is kept by the server`() = runTest {
        phone.store().save(speech(0))
        phone.sync()
        phone.store().save(speech(60))
        val theirs = speech(90)
        // The narrowest gap: the other phone's upload is listed, and its state change lands after this phone's second read.
        cloud.before["list"] = {
            other.sync()
            other.store().save(theirs)
            cloud.uploadSample(FakeCloud.A, sha256Hex(theirs), theirs) // listed by this phone, not current yet
            cloud.before["delete"] = { other.sync() } // then it is made current, and this phone still asks for it to go
        }
        phone.sync()
        assertEquals(sha256Hex(theirs), cloud.rows[FakeCloud.A]?.sha)
        assertEquals(1, cloud.refusedDeletes)
        cloud.assertSound()
    }
}
