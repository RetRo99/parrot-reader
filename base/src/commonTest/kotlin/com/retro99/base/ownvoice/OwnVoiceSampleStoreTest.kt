package com.retro99.base.ownvoice

import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OwnVoiceSampleStoreTest {
    private val fs = FakeFileSystem()
    private val dir = "/files/ownvoice/voice/a".toPath()
    private val store = OwnVoiceSampleStore(fs, dir)

    /** The state without its intent (a random id), for comparing. */
    private fun state() = store.state()?.copy(intent = "")

    @Test
    fun `an empty store has no sample`() {
        assertNull(store.info())
        assertNull(store.loadWav())
        assertNull(store.state())
    }

    @Test
    fun `a new recording is kept and waits for the cloud`() {
        val wav = ByteArray(300) { it.toByte() }
        val info = store.save(wav)
        assertEquals(64, info.sha256.length)
        assertEquals(info, store.info())
        assertContentEquals(wav, store.loadWav())
        assertEquals(OwnVoiceLocalState(base = 0, sha256 = info.sha256, deleted = false, dirty = true), state())
    }

    @Test
    fun `recording again keeps the server revision this phone is based on`() {
        store.applyRemote(ByteArray(10) { 1 }, revision = 7, expected = null)
        val second = store.save(ByteArray(10) { 2 })
        assertEquals(OwnVoiceLocalState(7, second.sha256, deleted = false, dirty = true), state())
        assertContentEquals(ByteArray(10) { 2 }, store.loadWav())
    }

    @Test
    fun `different sounds have different hashes`() =
        assertNotEquals(store.save(ByteArray(10) { 1 }).sha256, store.save(ByteArray(10) { 2 }).sha256)

    @Test
    fun `delete removes the sample and leaves a tombstone that waits for the cloud`() {
        store.applyRemote(ByteArray(10), revision = 3, expected = null)
        store.delete()
        assertNull(store.info())
        assertNull(store.loadWav())
        assertFalse(fs.exists(dir / "sample.wav"))
        assertEquals(OwnVoiceLocalState(3, "", deleted = true, dirty = true), state())
    }

    @Test
    fun `the cloud's delete is a tombstone at the server's revision with nothing waiting`() {
        store.applyRemote(ByteArray(10), revision = 3, expected = null)
        store.applyRemoteDelete(revision = 9, expected = store.state())
        assertEquals(OwnVoiceLocalState(9, "", deleted = true, dirty = false), state())
        assertNull(store.loadWav())
    }

    @Test
    fun `recording after a delete brings a sample back`() {
        store.applyRemote(ByteArray(10), revision = 3, expected = null)
        store.delete()
        val info = store.save(ByteArray(10) { 4 })
        assertEquals(OwnVoiceLocalState(3, info.sha256, deleted = false, dirty = true), state())
    }

    @Test
    fun `marking synced records the server revision and clears the wait`() {
        val info = store.save(ByteArray(10))
        store.markSynced(5, store.state()!!.intent)
        assertEquals(OwnVoiceLocalState(5, info.sha256, deleted = false, dirty = false), state())
    }

    @Test
    fun `delete with nothing saved is harmless`() {
        store.delete()
        assertNull(state())
    }

    @Test
    fun `a second delete of an already deleted voice changes nothing`() {
        store.applyRemoteDelete(4, expected = null)
        store.delete()
        assertEquals(OwnVoiceLocalState(4, "", deleted = true, dirty = false), state())
    }

    @Test
    fun `a sample file without its json is treated as no sample`() {
        fs.createDirectories(dir)
        fs.write(dir / "sample.wav") { write(ByteArray(10)) }
        assertNull(store.info())
        assertNull(store.loadWav())
    }

    @Test
    fun `a corrupt json is treated as no sample`() {
        store.save(ByteArray(10))
        fs.write(dir / "sample.json") { writeUtf8("{ not json") }
        assertNull(store.info())
    }

    @Test
    fun `a sample whose bytes no longer match the hash is treated as no sample`() {
        store.save(ByteArray(10))
        fs.write(dir / "sample.wav") { write(ByteArray(10) { 9 }) }
        assertNull(store.loadWav())
    }

    @Test
    fun `no temporary file is left behind`() {
        store.save(ByteArray(10))
        assertTrue(fs.list(dir).all { it.name == "sample.wav" || it.name == "sample.json" })
    }

    @Test
    fun `each account has its own folder and a signed out phone has its own`() {
        val stores = OwnVoiceAccountStores(fs, "/files/ownvoice".toPath())
        stores.forAccount("11111111-aaaa-bbbb-cccc-000000000001").save(ByteArray(10) { 1 })
        assertNull(stores.forAccount("22222222-aaaa-bbbb-cccc-000000000002").info())
        assertNull(stores.forAccount(null).info())
        assertTrue(stores.forAccount("11111111-aaaa-bbbb-cccc-000000000001").info() != null)
    }

    @Test
    fun `an account id that is not a plain id cannot leave the folder`() {
        val stores = OwnVoiceAccountStores(fs, "/files/ownvoice".toPath())
        stores.forAccount("../../evil").save(ByteArray(10))
        assertTrue(stores.forAccount(null).info() != null)
        assertTrue(fs.list("/files".toPath()).map { it.name } == listOf("ownvoice"))
    }

    // ---- round 4: intents ----

    @Test
    fun `every recording and every delete made here is a new intent`() {
        store.save(ByteArray(10) { 1 })
        val first = store.state()!!.intent
        store.save(ByteArray(10) { 1 }) // the same bytes again are still a new change
        val second = store.state()!!.intent
        store.delete()
        val third = store.state()!!.intent
        assertEquals(3, setOf(first, second, third).size)
        assertTrue(Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}").matches(first), first)
    }

    @Test
    fun `the intent survives a restart`() {
        store.save(ByteArray(10))
        assertEquals(store.state(), OwnVoiceSampleStore(fs, dir).state())
    }

    @Test
    fun `marking synced is refused when the person changed the voice since the push`() {
        store.save(ByteArray(10) { 1 })
        val pushed = store.state()!!.intent
        val second = store.save(ByteArray(10) { 2 })
        assertFalse(store.markSynced(5, pushed))
        assertEquals(OwnVoiceLocalState(0, second.sha256, deleted = false, dirty = true), state())
    }

    @Test
    fun `a cloud sample is not written over a recording made since the pass looked`() {
        val seen = store.state() // nothing yet
        val mine = store.save(ByteArray(10) { 1 })
        assertFalse(store.applyRemote(ByteArray(10) { 9 }, revision = 4, expected = seen))
        assertEquals(mine, store.info())
        assertTrue(store.state()!!.dirty)
    }

    @Test
    fun `a cloud delete does not remove a recording made since the pass looked`() {
        store.applyRemote(ByteArray(10), revision = 3, expected = null)
        val seen = store.state()
        val mine = store.save(ByteArray(10) { 1 })
        assertFalse(store.applyRemoteDelete(revision = 4, expected = seen))
        assertEquals(mine, store.info())
    }

    @Test
    fun `the snapshot's hash is the hash of the bytes it holds`() {
        val wav = ByteArray(300) { it.toByte() }
        store.save(wav)
        val snapshot = store.snapshot()!!
        assertEquals(sha256Hex(snapshot.wav), snapshot.sha256)
        assertEquals(store.state()!!.intent, snapshot.intent)
        fs.write(dir / "sample.wav") { write(ByteArray(10) { 9 }) } // bytes that are not the saved hash's
        assertNull(store.snapshot())
    }

    @Test
    fun `a state file from before intents gets one that is the same on every read`() {
        fs.createDirectories(dir)
        fs.write(dir / "sample.json") { writeUtf8("""{"base":3,"deleted":true,"dirty":true,"sha256":""}""") }
        val state = store.state()!!
        assertEquals(OwnVoiceLocalState(3, "", deleted = true, dirty = true), state.copy(intent = ""))
        assertEquals(36, state.intent.length)
        assertEquals(state.intent, store.state()!!.intent)
    }

    // ---- round 5: a crash between two steps never loses a change or leaves a state pointing at a missing sample ----

    private val failing = FailingFileSystem(fs)
    private val crashing = OwnVoiceSampleStore(failing, dir)

    /** What a restart finds: the same files, read by a new store. */
    private fun afterRestart() = OwnVoiceSampleStore(fs, dir)

    private fun assertConsistent(label: String) {
        val restarted = afterRestart()
        val state = restarted.state()
        if (state == null || state.deleted) return
        val snapshot = restarted.snapshot()
        assertTrue(snapshot != null, "$label: the state names a sample that cannot be read")
        assertEquals(state.sha256, snapshot.sha256, label)
    }

    @Test
    fun `a delete cut off before the sample is removed is still a delete after a restart`() {
        store.applyRemote(ByteArray(10), revision = 3, expected = null)
        failing.failWhen = { op, name -> op == "delete" && name == "sample.wav" }
        runCatching { crashing.delete() }
        val state = afterRestart().state()!!
        assertTrue(state.deleted && state.dirty, "the delete was lost: $state")
        assertNull(afterRestart().info())
    }

    @Test
    fun `a delete whose tombstone cannot be written leaves the sample alone`() {
        val info = store.save(ByteArray(10))
        failing.failWhen = { op, name -> op != "delete" && name.startsWith("sample.json") }
        runCatching { crashing.delete() }
        assertEquals(info, afterRestart().info(), "the sample was removed without a tombstone")
        assertConsistent("delete without tombstone")
    }

    @Test
    fun `a recording cut off before its state is renamed is the old voice or the new one`() {
        store.save(ByteArray(10) { 1 })
        failing.failWhen = { op, name -> op == "move" && name == "sample.json" }
        runCatching { crashing.save(ByteArray(10) { 2 }) }
        assertConsistent("save cut off before the json rename")
    }

    @Test
    fun `a recording cut off while its files are written is the old voice`() {
        val old = store.save(ByteArray(10) { 1 })
        for (target in listOf("sample.wav", "sample.json")) {
            failing.failWhen = { op, name -> op == "write" && name.startsWith(target) }
            runCatching { crashing.save(ByteArray(10) { 2 }) }
            assertEquals(old, afterRestart().info(), "writing $target")
            assertConsistent("save cut off writing $target")
        }
    }

    @Test
    fun `a first recording cut off leaves no voice or the whole voice`() {
        failing.failWhen = { op, name -> op == "move" && name == "sample.json" }
        runCatching { crashing.save(ByteArray(10) { 2 }) }
        assertConsistent("first save cut off")
    }

    @Test
    fun `a cloud sample cut off before its state is renamed is the old voice or the new one`() {
        store.save(ByteArray(10) { 1 })
        failing.failWhen = { op, name -> op == "move" && name == "sample.json" }
        runCatching { crashing.applyRemote(ByteArray(10) { 3 }, revision = 5, expected = store.state()) }
        assertConsistent("applyRemote cut off")
    }
}
